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
import com.wultra.android.digitalonboarding.ProcessingItem
import com.wultra.android.digitalonboarding.ScannedDocument
import com.wultra.android.digitalonboarding.VerificationService
import com.wultra.android.digitalonboarding.VerificationService.DocumentScanSelection
import com.wultra.android.digitalonboarding.VerificationStateProcessingData
import com.wultra.android.digitalonboarding.WDODocumentVerifyException
import com.wultra.android.digitalonboarding.WDODocumentVerifyStatus
import com.wultra.android.digitalonboarding.WDOResult
import com.wultra.android.digitalonboarding.networking.model.ConfigurationDocument
import com.wultra.android.digitalonboarding.networking.model.ConfigurationDocumentGroup
import com.wultra.android.digitalonboarding.networking.model.ConfigurationDocuments
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class DocumentVerifyFlowTest {
    private class Backend : DocumentVerifyBackend {
        var acquired = false
        var allowAcquire = true
        var snapshot: DocumentScanSelection? = DocumentScanSelection("process", ScannedDocument("PASSPORT"))
        var submitted: List<DocumentFile>? = null
        var submissions = 0
        var licenseFailure: Exception? = null
        var uploadFailure: Exception? = null
        var pendingInit: CompletableDeferred<Unit>? = null
        var pendingSubmission: CompletableDeferred<Unit>? = null

        override fun acquire(): Boolean {
            if (!allowAcquire || acquired) return false
            acquired = true
            return true
        }

        override fun release() {
            check(acquired)
            acquired = false
        }

        override fun snapshot(): DocumentScanSelection? = snapshot

        override suspend fun initialize(selection: DocumentScanSelection): WDOResult<String, VerificationService.Fail> {
            pendingInit?.await()
            licenseFailure?.let { throw it }
            return WDOResult.success("license")
        }

        override suspend fun submit(
            selection: DocumentScanSelection,
            files: List<DocumentFile>,
            progress: (Double) -> Unit
        ): WDOResult<VerificationService.Success, VerificationService.Fail> {
            submissions++
            pendingSubmission?.await()
            uploadFailure?.let { throw it }
            submitted = files
            return WDOResult.success(VerificationService.Success(VerificationStateProcessingData(ProcessingItem.DOCUMENT_UPLOAD)))
        }
    }

    private class Session : DocumentVerifySession {
        var captured: CapturedVerifyDocument? = CapturedVerifyDocument(
            listOf(CapturedVerifySide(DocumentSide.FRONT, byteArrayOf(1)))
        )
        var scanFailure: Exception? = null
        var closed = false

        override suspend fun scan(): CapturedVerifyDocument? {
            scanFailure?.let { throw it }
            return captured
        }

        override suspend fun close() {
            closed = true
        }
    }

    private suspend fun expectFailure(
        reason: WDODocumentVerifyException.Reason,
        block: suspend () -> Unit
    ): WDODocumentVerifyException {
        try {
            block()
            throw AssertionError("Expected $reason")
        } catch (e: WDODocumentVerifyException) {
            assertEquals(reason, e.reason)
            return e
        }
    }

    @Test
    fun `successful scan uploads and releases session`() = runTest {
        val backend = Backend()
        val session = Session()
        val statuses = mutableListOf<WDODocumentVerifyStatus>()
        val flow = DocumentVerifyFlow(backend) { _ -> session }

        val result = flow.run(statuses::add)

        assertEquals(ProcessingItem.DOCUMENT_UPLOAD, (result.state as VerificationStateProcessingData).processingItem)
        assertEquals("PASSPORT", backend.submitted?.single()?.type)
        assertEquals(DocumentSide.FRONT, backend.submitted?.single()?.side)
        assertTrue(session.closed)
        assertFalse(backend.acquired)
        assertTrue(statuses.last() is WDODocumentVerifyStatus.Finished)
    }

    @Test
    fun `already running does not release another integration`() = runTest {
        val backend = Backend().apply { acquired = true }
        val flow = DocumentVerifyFlow(backend) { _ -> Session() }
        expectFailure(WDODocumentVerifyException.Reason.ALREADY_IN_PROGRESS) { flow.run(null) }
        assertTrue(backend.acquired)
    }

    @Test
    fun `missing selected document releases guard`() = runTest {
        val backend = Backend().apply { snapshot = DocumentScanSelection("process", null) }
        val flow = DocumentVerifyFlow(backend) { _ -> Session() }
        expectFailure(WDODocumentVerifyException.Reason.MISSING_DOCUMENT_TO_SCAN) { flow.run(null) }
        assertFalse(backend.acquired)
    }

    @Test
    fun `invalid state is rejected before fetching the license`() = runTest {
        val backend = Backend().apply { snapshot = null }
        val flow = DocumentVerifyFlow(backend) { _ -> Session() }
        expectFailure(WDODocumentVerifyException.Reason.INVALID_STATE) { flow.run(null) }
        assertFalse(backend.acquired)
    }

    @Test
    fun `invalid host state is reported without uploading and releases session`() = runTest {
        val backend = Backend()
        val failure = WDODocumentVerifyException(WDODocumentVerifyException.Reason.INVALID_STATE)
        val session = Session().apply { scanFailure = failure }
        val statuses = mutableListOf<WDODocumentVerifyStatus>()
        val flow = DocumentVerifyFlow(backend) { _ -> session }

        assertSame(failure, expectFailure(failure.reason) { flow.run(statuses::add) })
        assertSame(failure, (statuses.last() as WDODocumentVerifyStatus.Error).error)
        assertEquals(0, backend.submissions)
        assertTrue(session.closed)
        assertFalse(backend.acquired)
    }

    @Test
    fun `license and upload failures are reported`() = runTest {
        val backend = Backend().apply { licenseFailure = IllegalStateException() }
        val flow = DocumentVerifyFlow(backend) { _ -> Session() }
        expectFailure(WDODocumentVerifyException.Reason.LICENSE_RETRIEVAL_FAILED) { flow.run(null) }
        backend.licenseFailure = null
        backend.uploadFailure = IllegalStateException()
        expectFailure(WDODocumentVerifyException.Reason.DOCUMENT_UPLOAD_FAILED) { flow.run(null) }
        assertFalse(backend.acquired)
    }

    @Test
    fun `user cancel is never uploaded`() = runTest {
        val backend = Backend()
        val session = Session().apply { captured = null }
        val statuses = mutableListOf<WDODocumentVerifyStatus>()
        val flow = DocumentVerifyFlow(backend) { _ -> session }

        expectFailure(WDODocumentVerifyException.Reason.USER_CANCELLED) { flow.run(statuses::add) }
        assertEquals(null, backend.submitted)
        assertTrue(statuses.last() is WDODocumentVerifyStatus.UserCancel)
        assertTrue(session.closed)
        assertFalse(backend.acquired)
    }

    @Test
    fun `multi-side re-upload preserves the original server ID for each side`() = runTest {
        val document = VerifyTestDocuments.rejectedIdCard("original-front", "original-back")
        val backend = Backend().apply {
            snapshot = DocumentScanSelection("process", document)
        }
        val session = Session().apply {
            captured = CapturedVerifyDocument(
                listOf(
                    CapturedVerifySide(DocumentSide.FRONT, byteArrayOf(1)),
                    CapturedVerifySide(DocumentSide.BACK, byteArrayOf(2))
                )
            )
        }
        DocumentVerifyFlow(backend) { _ -> session }.run(null)

        val submitted = backend.submitted.orEmpty()
        assertEquals(2, submitted.size)
        assertEquals("ID_CARD", submitted[0].type)
        assertEquals(DocumentSide.FRONT, submitted[0].side)
        assertEquals("original-front", submitted[0].originalDocumentId)
        assertEquals("ID_CARD", submitted[1].type)
        assertEquals(DocumentSide.BACK, submitted[1].side)
        assertEquals("original-back", submitted[1].originalDocumentId)
    }

    @Test
    fun `replacement selection of same document type prevents upload`() = runTest {
        val backend = Backend()
        val flow = DocumentVerifyFlow(backend) { _ -> Session() }

        expectFailure(WDODocumentVerifyException.Reason.INVALID_STATE) {
            flow.run { status ->
                if (status is WDODocumentVerifyStatus.UploadingDocuments) {
                    backend.snapshot = DocumentScanSelection("process", ScannedDocument("PASSPORT"))
                }
            }
        }
        assertEquals(0, backend.submissions)
        assertFalse(backend.acquired)
    }

    @Test
    fun `missing images or missing front side are rejected without upload`() = runTest {
        val backend = Backend()
        val emptySession = Session().apply { captured = CapturedVerifyDocument(emptyList()) }
        expectFailure(WDODocumentVerifyException.Reason.MISSING_CAPTURED_IMAGES) {
            DocumentVerifyFlow(backend) { _ -> emptySession }.run(null)
        }
        assertTrue(emptySession.closed)

        val backOnlySession = Session().apply {
            captured = CapturedVerifyDocument(listOf(CapturedVerifySide(DocumentSide.BACK, byteArrayOf(1))))
        }
        expectFailure(WDODocumentVerifyException.Reason.MISSING_CAPTURED_IMAGES) {
            DocumentVerifyFlow(backend) { _ -> backOnlySession }.run(null)
        }
        assertEquals(null, backend.submitted)
        assertFalse(backend.acquired)
    }

    @Test
    fun `two-sided configured document requires back side and normalizes driving licence spelling`() = runTest {
        val requirements = ConfigurationDocuments(
            totalRequiredDocumentsCount = 1,
            groups = listOf(
                ConfigurationDocumentGroup(
                    1,
                    listOf(
                        ConfigurationDocument("PASSPORT", 1, null),
                        ConfigurationDocument("DRIVING_LICENSE", 2, null)
                    )
                )
            )
        )
        val backend = Backend().apply {
            snapshot = DocumentScanSelection("process", ScannedDocument("DRIVING_LICENCE"))
        }
        val frontOnlySession = Session().apply {
            captured = CapturedVerifyDocument(listOf(CapturedVerifySide(DocumentSide.FRONT, byteArrayOf(1))))
        }
        expectFailure(WDODocumentVerifyException.Reason.MISSING_CAPTURED_IMAGES) {
            DocumentVerifyFlow(backend, requirements) { _ -> frontOnlySession }.run(null)
        }
        assertEquals(0, backend.submissions)

        val twoSideSession = Session().apply {
            captured = CapturedVerifyDocument(
                listOf(
                    CapturedVerifySide(DocumentSide.FRONT, byteArrayOf(1)),
                    CapturedVerifySide(DocumentSide.BACK, byteArrayOf(2))
                )
            )
        }
        DocumentVerifyFlow(backend, requirements) { _ -> twoSideSession }.run(null)
        assertEquals(1, backend.submissions)
        assertEquals(2, backend.submitted?.size)
    }

    @Test
    fun `cancellation during submission holds guard until backend completes`() = runTest {
        val pendingSubmission = CompletableDeferred<Unit>()
        val backend = Backend().apply { this.pendingSubmission = pendingSubmission }
        val statuses = mutableListOf<WDODocumentVerifyStatus>()
        val flow = DocumentVerifyFlow(backend) { _ -> Session() }

        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            flow.run(statuses::add)
        }
        assertEquals(1, backend.submissions)

        job.cancel()
        expectFailure(WDODocumentVerifyException.Reason.ALREADY_IN_PROGRESS) { flow.run(null) }
        assertTrue(backend.acquired)
        assertFalse(job.isCompleted)

        pendingSubmission.complete(Unit)
        job.join()
        assertTrue(job.isCancelled)
        assertFalse(backend.acquired)
        assertFalse(statuses.contains(WDODocumentVerifyStatus.Finished))
    }

    @Test
    fun `vendor errors do not leak raw vendor exceptions`() = runTest {
        val backend = Backend()
        val secret = RuntimeException("secret-license-token")
        val initError = expectFailure(WDODocumentVerifyException.Reason.SDK_INITIALIZATION_FAILED) {
            DocumentVerifyFlow(backend) { _ -> throw secret }.run(null)
        }
        assertFalse(initError.originalError === secret)
        assertFalse(initError.originalError?.message.orEmpty().contains("secret-license-token"))

        val session = Session().apply { scanFailure = secret }
        val scanError = expectFailure(WDODocumentVerifyException.Reason.VENDOR_ERROR) {
            DocumentVerifyFlow(backend) { _ -> session }.run(null)
        }
        assertFalse(scanError.originalError === secret)
        assertTrue(session.closed)
    }
}
