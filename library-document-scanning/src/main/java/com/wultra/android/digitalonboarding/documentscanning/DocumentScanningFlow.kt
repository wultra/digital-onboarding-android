/*
 * Copyright 2026 Wultra s.r.o.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at http://www.apache.org/licenses/LICENSE-2.0
 */

package com.wultra.android.digitalonboarding.documentscanning

import com.wultra.android.digitalonboarding.DocumentFile
import com.wultra.android.digitalonboarding.DocumentSide
import com.wultra.android.digitalonboarding.VerificationService
import com.wultra.android.digitalonboarding.VerificationService.DocumentScanSelection
import com.wultra.android.digitalonboarding.WDOCustomIntegrationApi
import com.wultra.android.digitalonboarding.networking.model.ConfigurationDocuments
import com.wultra.android.digitalonboarding.WDODocumentScanDecision
import com.wultra.android.digitalonboarding.WDODocumentScanningException
import com.wultra.android.digitalonboarding.WDODocumentScanningStatus
import com.wultra.android.digitalonboarding.WDOResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal data class CapturedSide(val side: DocumentSide, val jpeg: ByteArray)

internal data class CapturedDocument<R>(
    val result: R,
    val recognizedType: String?,
    val sides: List<CapturedSide>,
    val recognizedCountry: String? = null
)

internal interface DocumentScanningBackend {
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

internal interface DocumentScanningSession<R> {
    suspend fun scan(): CapturedDocument<R>?
    suspend fun close()
}

internal class DocumentScanningFlow<R>(
    private val backend: DocumentScanningBackend,
    private val documents: ConfigurationDocuments? = null,
    private val createSession: suspend (String, String) -> DocumentScanningSession<R>
) {
    suspend fun run(
        onDocumentScanned: (suspend (R) -> WDODocumentScanDecision)?,
        progress: ((WDODocumentScanningStatus) -> Unit)?
    ): VerificationService.Success {
        @OptIn(WDOCustomIntegrationApi::class)
        fun fail(reason: WDODocumentScanningException.Reason, cause: Throwable? = null): Nothing {
            val resolvedReason = if (cause is VerificationService.Fail && cause.isMissingStatus) {
                WDODocumentScanningException.Reason.INVALID_STATE
            } else {
                reason
            }
            val error = WDODocumentScanningException(resolvedReason, cause)
            progress?.invoke(WDODocumentScanningStatus.Error(error))
            throw error
        }

        fun cancel(): Nothing {
            progress?.invoke(WDODocumentScanningStatus.UserCancel)
            throw WDODocumentScanningException(WDODocumentScanningException.Reason.USER_CANCELLED)
        }

        if (!backend.acquire()) fail(WDODocumentScanningException.Reason.ALREADY_IN_PROGRESS)
        try {
            val snapshot = backend.snapshot() ?: fail(WDODocumentScanningException.Reason.INVALID_STATE)
            val document = snapshot.document ?: fail(WDODocumentScanningException.Reason.MISSING_DOCUMENT_TO_SCAN)
            val expectedType = normalizeDocumentType(document.type)
            val matchingDocuments = documents?.groups?.asSequence()
                ?.flatMap { it.items.asSequence() }
                ?.filter { normalizeDocumentType(it.type) == expectedType }
                ?.toList()
                .orEmpty()
            fun checkSelection() {
                if (backend.snapshot() !== snapshot) {
                    fail(WDODocumentScanningException.Reason.INVALID_STATE)
                }
            }

            progress?.invoke(WDODocumentScanningStatus.RetrievingLicense)
            currentCoroutineContext().ensureActive()
            checkSelection()
            val initialized = try {
                // The callback API cannot cancel a request after it has been dispatched.
                withContext(NonCancellable) { backend.initialize(snapshot) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                fail(WDODocumentScanningException.Reason.LICENSE_RETRIEVAL_FAILED, e)
            }
            currentCoroutineContext().ensureActive()
            val license = initialized.success?.takeIf { it.isNotBlank() }
                ?: fail(WDODocumentScanningException.Reason.LICENSE_RETRIEVAL_FAILED, initialized.failure)
            progress?.invoke(WDODocumentScanningStatus.InitializingSDK)
            currentCoroutineContext().ensureActive()
            checkSelection()
            val session = try {
                createSession(license, document.type)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Vendor exceptions can contain license or session details; do not chain them into public errors.
                fail(
                    WDODocumentScanningException.Reason.SDK_INITIALIZATION_FAILED,
                    IllegalStateException("Could not initialize the document scanning SDK.")
                )
            }
            val capture = try {
                progress?.invoke(WDODocumentScanningStatus.Scanning)
                currentCoroutineContext().ensureActive()
                checkSelection()
                try {
                    session.scan()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: WDODocumentScanningException) {
                    progress?.invoke(WDODocumentScanningStatus.Error(e))
                    throw e
                } catch (_: Exception) {
                    fail(
                        WDODocumentScanningException.Reason.VENDOR_ERROR,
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
            if (expectedType in comparableDocumentTypes &&
                capture.recognizedType != null &&
                normalizeDocumentType(capture.recognizedType) != expectedType
            ) {
                fail(WDODocumentScanningException.Reason.DOCUMENT_MISMATCH)
            }
            val recognizedCountry = capture.recognizedCountry
            val requiresBackSide = if (recognizedCountry.isNullOrEmpty()) {
                matchingDocuments.isNotEmpty() && matchingDocuments.all { it.sideCount >= 2 }
            } else {
                val countryRequirements = matchingDocuments.filter {
                    it.country.isNullOrEmpty() || it.country.equals(recognizedCountry, ignoreCase = true)
                }
                if (matchingDocuments.isNotEmpty() && countryRequirements.isEmpty()) {
                    fail(WDODocumentScanningException.Reason.COUNTRY_MISMATCH)
                }
                countryRequirements.any { it.sideCount >= 2 }
            }
            val capturedSides = capture.sides.map { it.side }.toSet()
            if (capture.sides.isEmpty() ||
                capture.sides.any { it.jpeg.isEmpty() } ||
                DocumentSide.FRONT !in capturedSides ||
                (requiresBackSide && DocumentSide.BACK !in capturedSides)
            ) {
                fail(WDODocumentScanningException.Reason.MISSING_CAPTURED_IMAGES)
            }
            if (onDocumentScanned?.invoke(capture.result) == WDODocumentScanDecision.CANCEL) cancel()
            currentCoroutineContext().ensureActive()
            checkSelection()
            val files = capture.sides.map { DocumentFile(document, it.jpeg, side = it.side) }
            progress?.invoke(WDODocumentScanningStatus.UploadingDocuments(0.0))
            currentCoroutineContext().ensureActive()
            checkSelection()
            val uploaded = try {
                // The callback API cannot cancel an upload after it has been dispatched.
                withContext(NonCancellable) {
                    backend.submit(snapshot, files) {
                        progress?.invoke(WDODocumentScanningStatus.UploadingDocuments(it))
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                fail(WDODocumentScanningException.Reason.DOCUMENT_UPLOAD_FAILED, e)
            }
            currentCoroutineContext().ensureActive()
            val result = uploaded.success ?: fail(WDODocumentScanningException.Reason.DOCUMENT_UPLOAD_FAILED, uploaded.failure)
            progress?.invoke(WDODocumentScanningStatus.Finished)
            return result
        } finally {
            backend.release()
        }
    }
}

private val comparableDocumentTypes = setOf("ID_CARD", "PASSPORT", "DRIVING_LICENSE")

internal fun normalizeDocumentType(type: String): String = when (type) {
    "DRIVING_LICENCE" -> "DRIVING_LICENSE"
    else -> type
}
