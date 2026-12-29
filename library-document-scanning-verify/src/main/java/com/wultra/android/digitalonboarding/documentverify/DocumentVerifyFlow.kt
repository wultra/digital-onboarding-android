/*
 * Copyright 2026 Wultra s.r.o.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at http://www.apache.org/licenses/LICENSE-2.0
 */

package com.wultra.android.digitalonboarding.documentverify

import com.wultra.android.digitalonboarding.DocumentFile
import com.wultra.android.digitalonboarding.DocumentSide
import com.wultra.android.digitalonboarding.VerificationService
import com.wultra.android.digitalonboarding.VerificationService.DocumentScanSelection
import com.wultra.android.digitalonboarding.WDODocumentVerifyException
import com.wultra.android.digitalonboarding.WDODocumentVerifyStatus
import com.wultra.android.digitalonboarding.WDOResult
import com.wultra.android.digitalonboarding.networking.model.ConfigurationDocuments
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal data class CapturedVerifySide(val side: DocumentSide, val jpeg: ByteArray)

internal data class CapturedVerifyDocument(
    val sides: List<CapturedVerifySide>
)

internal interface DocumentVerifyBackend {
    fun acquire(): Boolean
    fun release()
    fun snapshot(): DocumentScanSelection?
    suspend fun initialize(selection: DocumentScanSelection): WDOResult<String, VerificationService.Fail>
    suspend fun submit(
        selection: DocumentScanSelection,
        files: List<DocumentFile>,
        progress: (Double) -> Unit
    ): WDOResult<VerificationService.Success, VerificationService.Fail>
}

internal interface DocumentVerifySession {
    suspend fun scan(): CapturedVerifyDocument?
    suspend fun close()
}

internal class DocumentVerifyFlow(
    private val backend: DocumentVerifyBackend,
    private val documents: ConfigurationDocuments? = null,
    private val createSession: suspend (String) -> DocumentVerifySession
) {
    suspend fun run(
        progress: ((WDODocumentVerifyStatus) -> Unit)?
    ): VerificationService.Success {
        fun fail(reason: WDODocumentVerifyException.Reason, cause: Throwable? = null): Nothing {
            val error = WDODocumentVerifyException(reason, cause)
            progress?.invoke(WDODocumentVerifyStatus.Error(error))
            throw error
        }

        fun cancel(): Nothing {
            progress?.invoke(WDODocumentVerifyStatus.UserCancel)
            throw WDODocumentVerifyException(WDODocumentVerifyException.Reason.USER_CANCELLED)
        }

        if (!backend.acquire()) fail(WDODocumentVerifyException.Reason.ALREADY_IN_PROGRESS)
        try {
            val snapshot = backend.snapshot() ?: fail(WDODocumentVerifyException.Reason.INVALID_STATE)
            val document = snapshot.document ?: fail(WDODocumentVerifyException.Reason.MISSING_DOCUMENT_TO_SCAN)
            val expectedType = normalizeVerifyDocumentType(document.type)
            val configuredSideCounts = documents?.groups?.asSequence()
                ?.flatMap { it.items.asSequence() }
                ?.filter { normalizeVerifyDocumentType(it.type) == expectedType }
                ?.map { it.sideCount }
                ?.toList()
                .orEmpty()
            val requiresBackSide = configuredSideCounts.isNotEmpty() && configuredSideCounts.all { it >= 2 }

            fun checkSelection() {
                if (backend.snapshot() !== snapshot) {
                    fail(WDODocumentVerifyException.Reason.INVALID_STATE)
                }
            }

            progress?.invoke(WDODocumentVerifyStatus.RetrievingLicense)
            currentCoroutineContext().ensureActive()
            checkSelection()
            val initialized = try {
                // The callback API cannot cancel a request after it has been dispatched.
                withContext(NonCancellable) { backend.initialize(snapshot) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                fail(WDODocumentVerifyException.Reason.LICENSE_RETRIEVAL_FAILED, e)
            }
            currentCoroutineContext().ensureActive()
            val license = initialized.success?.takeIf { it.isNotBlank() }
                ?: fail(WDODocumentVerifyException.Reason.LICENSE_RETRIEVAL_FAILED, initialized.failure)
            progress?.invoke(WDODocumentVerifyStatus.InitializingSDK)
            currentCoroutineContext().ensureActive()
            checkSelection()
            val session = try {
                createSession(license)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Vendor exceptions can contain license or session details; do not chain them into public errors.
                fail(
                    WDODocumentVerifyException.Reason.SDK_INITIALIZATION_FAILED,
                    IllegalStateException("Could not initialize the document scanning SDK.")
                )
            }
            val capture = try {
                progress?.invoke(WDODocumentVerifyStatus.Scanning)
                currentCoroutineContext().ensureActive()
                checkSelection()
                try {
                    session.scan()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: WDODocumentVerifyException) {
                    progress?.invoke(WDODocumentVerifyStatus.Error(e))
                    throw e
                } catch (_: Exception) {
                    fail(
                        WDODocumentVerifyException.Reason.VENDOR_ERROR,
                        IllegalStateException("The provider reported a document scanning error.")
                    )
                } ?: cancel()
            } finally {
                withContext(NonCancellable) {
                    session.close()
                }
            }

            currentCoroutineContext().ensureActive()
            checkSelection()
            val capturedSides = capture.sides.map { it.side }.toSet()
            if (capture.sides.isEmpty() ||
                capture.sides.any { it.jpeg.isEmpty() } ||
                DocumentSide.FRONT !in capturedSides ||
                (requiresBackSide && DocumentSide.BACK !in capturedSides)
            ) {
                fail(WDODocumentVerifyException.Reason.MISSING_CAPTURED_IMAGES)
            }
            val files = capture.sides.map { DocumentFile(document, it.jpeg, side = it.side) }
            progress?.invoke(WDODocumentVerifyStatus.UploadingDocuments(0.0))
            currentCoroutineContext().ensureActive()
            checkSelection()
            val uploaded = try {
                // The callback API cannot cancel an upload after it has been dispatched.
                withContext(NonCancellable) {
                    backend.submit(snapshot, files) {
                        progress?.invoke(WDODocumentVerifyStatus.UploadingDocuments(it))
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                fail(WDODocumentVerifyException.Reason.DOCUMENT_UPLOAD_FAILED, e)
            }
            currentCoroutineContext().ensureActive()
            val result = uploaded.success ?: fail(WDODocumentVerifyException.Reason.DOCUMENT_UPLOAD_FAILED, uploaded.failure)
            progress?.invoke(WDODocumentVerifyStatus.Finished)
            return result
        } finally {
            backend.release()
        }
    }
}

internal fun normalizeVerifyDocumentType(type: String): String = when (type) {
    "DRIVING_LICENCE" -> "DRIVING_LICENSE"
    else -> type
}
