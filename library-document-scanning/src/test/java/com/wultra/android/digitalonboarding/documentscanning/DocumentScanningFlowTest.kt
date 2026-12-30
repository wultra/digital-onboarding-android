/*
 * Copyright 2026 Wultra s.r.o.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at http://www.apache.org/licenses/LICENSE-2.0
 */

package com.wultra.android.digitalonboarding.documentscanning

import com.microblink.blinkid.core.result.classinfo.DocumentTypeId
import com.wultra.android.digitalonboarding.DocumentFile
import com.wultra.android.digitalonboarding.DocumentSide
import com.wultra.android.digitalonboarding.ProcessingItem
import com.wultra.android.digitalonboarding.ScannedDocument
import com.wultra.android.digitalonboarding.VerificationService
import com.wultra.android.digitalonboarding.VerificationService.ActivationMissingStatusException
import com.wultra.android.digitalonboarding.VerificationService.DocumentScanSelection
import com.wultra.android.digitalonboarding.VerificationStateProcessingData
import com.wultra.android.digitalonboarding.WDODocumentScanDecision
import com.wultra.android.digitalonboarding.WDODocumentScanningConfiguration
import com.wultra.android.digitalonboarding.WDODocumentScanningException
import com.wultra.android.digitalonboarding.WDODocumentScanningStatus
import com.wultra.android.digitalonboarding.WDOResult
import com.wultra.android.digitalonboarding.networking.model.ConfigurationDocument
import com.wultra.android.digitalonboarding.networking.model.ConfigurationDocumentGroup
import com.wultra.android.digitalonboarding.networking.model.ConfigurationDocuments
import com.wultra.android.powerauth.networking.error.ApiError
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class DocumentScanningFlowTest {
    private class Backend : DocumentScanningBackend {
        var acquired = false
        var allowAcquire = true
        var snapshot: DocumentScanSelection? = DocumentScanSelection("process", ScannedDocument("PASSPORT"))
        var submitted: List<DocumentFile>? = null
        var submissions = 0
        var licenseFailure: Exception? = null
        var uploadFailure: Exception? = null
        var licenseRejection: VerificationService.Fail? = null
        var uploadRejection: VerificationService.Fail? = null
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
            licenseRejection?.let { return WDOResult.failure(it) }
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
            uploadRejection?.let { return WDOResult.failure(it) }
            submitted = files
            return WDOResult.success(VerificationService.Success(VerificationStateProcessingData(ProcessingItem.DOCUMENT_UPLOAD)))
        }
    }

    private class Session : DocumentScanningSession<String> {
        var captured: CapturedDocument<String>? = CapturedDocument(
            "result",
            "PASSPORT",
            listOf(CapturedSide(DocumentSide.FRONT, byteArrayOf(1)))
        )
        var scanFailure: Exception? = null
        var closed = false

        override suspend fun scan(): CapturedDocument<String>? {
            scanFailure?.let { throw it }
            return captured
        }
        override suspend fun close() { closed = true }
    }

    private suspend fun expectFailure(
        reason: WDODocumentScanningException.Reason,
        block: suspend () -> Unit
    ): WDODocumentScanningException {
        try {
            block()
            throw AssertionError("Expected $reason")
        } catch (e: WDODocumentScanningException) {
            assertEquals(reason, e.reason)
            return e
        }
    }

    @Test
    fun `successful scan uploads and releases session`() = runTest {
        val backend = Backend()
        val session = Session()
        val statuses = mutableListOf<WDODocumentScanningStatus>()
        val flow = DocumentScanningFlow(backend) { _, _ -> session }

        flow.run({ WDODocumentScanDecision.SUBMIT }, statuses::add)

        assertEquals("PASSPORT", backend.submitted?.single()?.type)
        assertEquals(DocumentSide.FRONT, backend.submitted?.single()?.side)
        assertTrue(session.closed)
        assertFalse(backend.acquired)
        assertTrue(statuses.last() is WDODocumentScanningStatus.Finished)
    }

    @Test
    fun `OCR review waits for confirmation before uploading and returns the next state`() = runTest {
        val backend = Backend()
        val session = Session()
        val flow = DocumentScanningFlow(backend) { _, _ -> session }
        val decision = CompletableDeferred<WDODocumentScanDecision>()

        val scan = async(start = CoroutineStart.UNDISPATCHED) {
            flow.run(
                onDocumentScanned = { result ->
                    assertEquals("result", result)
                    decision.await()
                },
                progress = null
            )
        }

        assertTrue(session.closed)
        assertEquals(0, backend.submissions)
        decision.complete(WDODocumentScanDecision.SUBMIT)

        val state = scan.await().state as VerificationStateProcessingData
        assertEquals(1, backend.submissions)
        assertEquals(ProcessingItem.DOCUMENT_UPLOAD, state.processingItem)
    }

    @Test
    fun `already running does not release another integration`() = runTest {
        val backend = Backend().apply { acquired = true }
        val flow = DocumentScanningFlow(backend) { _, _ -> Session() }
        expectFailure(WDODocumentScanningException.Reason.ALREADY_IN_PROGRESS) { flow.run(null, null) }
        assertTrue(backend.acquired)
    }

    @Test
    fun `missing selected document releases guard`() = runTest {
        val backend = Backend().apply { snapshot = DocumentScanSelection("process", null) }
        val flow = DocumentScanningFlow(backend) { _, _ -> Session() }
        expectFailure(WDODocumentScanningException.Reason.MISSING_DOCUMENT_TO_SCAN) { flow.run(null, null) }
        assertFalse(backend.acquired)
    }

    @Test
    fun `invalid state is rejected before fetching the license`() = runTest {
        val backend = Backend().apply { snapshot = null }
        val flow = DocumentScanningFlow(backend) { _, _ -> Session() }
        expectFailure(WDODocumentScanningException.Reason.INVALID_STATE) { flow.run(null, null) }
        assertFalse(backend.acquired)
    }

    @Test
    fun `invalid host state is reported without uploading and releases session`() = runTest {
        val backend = Backend()
        val failure = WDODocumentScanningException(WDODocumentScanningException.Reason.INVALID_STATE)
        val session = Session().apply { scanFailure = failure }
        val statuses = mutableListOf<WDODocumentScanningStatus>()
        val flow = DocumentScanningFlow(backend) { _, _ -> session }

        assertSame(failure, expectFailure(failure.reason) { flow.run(null, statuses::add) })
        assertSame(failure, (statuses.last() as WDODocumentScanningStatus.Error).error)
        assertEquals(0, backend.submissions)
        assertTrue(session.closed)
        assertFalse(backend.acquired)
    }

    @Test
    fun `license and upload failures are reported`() = runTest {
        val backend = Backend().apply { licenseFailure = IllegalStateException() }
        val flow = DocumentScanningFlow(backend) { _, _ -> Session() }
        expectFailure(WDODocumentScanningException.Reason.LICENSE_RETRIEVAL_FAILED) { flow.run(null, null) }
        backend.licenseFailure = null
        backend.uploadFailure = IllegalStateException()
        expectFailure(WDODocumentScanningException.Reason.DOCUMENT_UPLOAD_FAILED) { flow.run(null, null) }
        assertFalse(backend.acquired)
    }

    @Test
    fun `missing status returned from license lookup is reported as invalid state`() = runTest {
        val missingStatus = VerificationService.Fail(ApiError(ActivationMissingStatusException))
        val backend = Backend().apply { licenseRejection = missingStatus }
        val statuses = mutableListOf<WDODocumentScanningStatus>()
        val flow = DocumentScanningFlow<String>(backend) { _, _ -> error("Must not start a stale scan") }

        val failure = expectFailure(WDODocumentScanningException.Reason.INVALID_STATE) {
            flow.run(null, statuses::add)
        }

        assertSame(missingStatus, failure.originalError)
        assertSame(failure, (statuses.last() as WDODocumentScanningStatus.Error).error)
        assertEquals(0, backend.submissions)
        assertFalse(backend.acquired)
    }

    @Test
    fun `missing status returned from submission is reported as invalid state`() = runTest {
        val missingStatus = VerificationService.Fail(ApiError(ActivationMissingStatusException))
        val backend = Backend().apply { uploadRejection = missingStatus }
        val statuses = mutableListOf<WDODocumentScanningStatus>()
        val flow = DocumentScanningFlow(backend) { _, _ -> Session() }

        val failure = expectFailure(WDODocumentScanningException.Reason.INVALID_STATE) {
            flow.run(null, statuses::add)
        }

        assertSame(missingStatus, failure.originalError)
        assertSame(failure, (statuses.last() as WDODocumentScanningStatus.Error).error)
        assertEquals(1, backend.submissions)
        assertNull(backend.submitted)
        assertFalse(backend.acquired)
    }

    @Test
    fun `cancel and mismatched documents are never uploaded`() = runTest {
        val backend = Backend()
        val session = Session()
        val flow = DocumentScanningFlow(backend) { _, _ -> session }
        expectFailure(WDODocumentScanningException.Reason.USER_CANCELLED) {
            flow.run({ WDODocumentScanDecision.CANCEL }, null)
        }
        session.captured = CapturedDocument("result", "ID_CARD", listOf(CapturedSide(DocumentSide.FRONT, byteArrayOf(1))))
        expectFailure(WDODocumentScanningException.Reason.DOCUMENT_MISMATCH) { flow.run(null, null) }
        session.captured = null
        expectFailure(WDODocumentScanningException.Reason.USER_CANCELLED) { flow.run(null, null) }
        assertEquals(null, backend.submitted)
        assertFalse(backend.acquired)
    }

    @Test
    fun `unknown recognized type and alternate driving licence spelling are allowed`() = runTest {
        val backend = Backend().apply {
            snapshot = DocumentScanSelection("process", ScannedDocument("DRIVING_LICENCE"))
        }
        val session = Session().apply {
            captured = CapturedDocument("result", "DRIVING_LICENSE", listOf(CapturedSide(DocumentSide.FRONT, byteArrayOf(1))))
        }
        DocumentScanningFlow(backend) { _, _ -> session }.run(null, null)
        assertEquals("DRIVING_LICENCE", backend.submitted?.single()?.type)

        backend.submitted = null
        session.captured = CapturedDocument("result", null, listOf(CapturedSide(DocumentSide.FRONT, byteArrayOf(2))))
        DocumentScanningFlow(backend) { _, _ -> session }.run(null, null)
        assertEquals("DRIVING_LICENCE", backend.submitted?.single()?.type)
    }

    @Test
    fun `custom document type retains configured country and sides without a type comparison`() = runTest {
        val type = "CUSTOM_PASSPORT"
        val backend = Backend().apply { snapshot = DocumentScanSelection("process", ScannedDocument(type)) }
        val requirements = ConfigurationDocuments(1, listOf(ConfigurationDocumentGroup(1, listOf(ConfigurationDocument(type, 2, "CZE")))))
        val session = Session()
        val capture = checkNotNull(session.captured)
        val flow = DocumentScanningFlow(backend, requirements) { _, _ -> session }

        session.captured = capture.copy(recognizedCountry = "SVK")
        expectFailure(WDODocumentScanningException.Reason.COUNTRY_MISMATCH) { flow.run(null, null) }

        session.captured = capture.copy(recognizedCountry = "CZE")
        expectFailure(WDODocumentScanningException.Reason.MISSING_CAPTURED_IMAGES) { flow.run(null, null) }
        assertEquals(0, backend.submissions)

        session.captured = capture.copy(
            recognizedCountry = "CZE",
            sides = capture.sides + CapturedSide(DocumentSide.BACK, byteArrayOf(2))
        )
        flow.run(null, null)
        assertEquals(listOf(type, type), backend.submitted?.map { it.type })
    }

    @Test
    fun `wrong issuing country is rejected before OCR review or upload`() = runTest {
        val backend = Backend()
        val session = Session()
        session.captured = session.captured?.copy(recognizedCountry = "SVK")
        val flow = DocumentScanningFlow(backend, passportRequirements("CZE", "DEU")) { _, _ -> session }

        expectFailure(WDODocumentScanningException.Reason.COUNTRY_MISMATCH) {
            flow.run({ error("Mismatched scan must not reach OCR review") }, null)
        }
        assertEquals(0, backend.submissions)
        assertFalse(backend.acquired)
    }

    @Test
    fun `issuing country comparison ignores case and skips missing codes`() = runTest {
        for ((configured, recognized) in listOf("CZE" to "cze", "CZE" to null, null to "SVK")) {
            val backend = Backend()
            val session = Session()
            session.captured = session.captured?.copy(recognizedCountry = recognized)

            DocumentScanningFlow(backend, passportRequirements(configured)) { _, _ -> session }.run(null, null)

            assertEquals(1, backend.submissions)
        }
    }

    @Test
    fun `later groups can allow a different issuing country or any country`() = runTest {
        for (alternate in listOf("SVK", null)) {
            val backend = Backend()
            val session = Session()
            session.captured = session.captured?.copy(recognizedCountry = "svk")

            DocumentScanningFlow(backend, passportRequirements("CZE", alternate)) { _, _ -> session }.run(null, null)

            assertEquals(1, backend.submissions)
        }
    }

    private fun passportRequirements(vararg countries: String?) = ConfigurationDocuments(
        totalRequiredDocumentsCount = 1,
        groups = countries.map { ConfigurationDocumentGroup(1, listOf(ConfigurationDocument("PASSPORT", 1, it))) }
    )

    @Test
    fun `front-only capture follows side requirements for the recognized country`() = runTest {
        for (oneSidedCountry in listOf("SVK", null)) {
            val requirements = ConfigurationDocuments(
                totalRequiredDocumentsCount = 1,
                groups = listOf(
                    ConfigurationDocumentGroup(1, listOf(ConfigurationDocument("ID_CARD", 2, "CZE"))),
                    ConfigurationDocumentGroup(1, listOf(ConfigurationDocument("ID_CARD", 1, oneSidedCountry)))
                )
            )
            val backend = Backend().apply { snapshot = DocumentScanSelection("process", ScannedDocument("ID_CARD")) }
            val frontOnly = CapturedDocument(
                "result",
                "ID_CARD",
                listOf(CapturedSide(DocumentSide.FRONT, byteArrayOf(1))),
                recognizedCountry = "cze"
            )
            val session = Session().apply { captured = frontOnly }
            val flow = DocumentScanningFlow(backend, requirements) { _, _ -> session }

            expectFailure(WDODocumentScanningException.Reason.MISSING_CAPTURED_IMAGES) {
                flow.run({ error("Incomplete Czech ID must not reach OCR review") }, null)
            }
            assertEquals(0, backend.submissions)

            session.captured = frontOnly.copy(recognizedCountry = "SVK")
            flow.run(null, null)
            assertEquals(1, backend.submissions)
        }
    }

    @Test
    fun `multi-side re-upload preserves the original server ID for each side`() = runTest {
        val document = ScanTestDocuments.rejectedIdCard("original-front", "original-back")
        val backend = Backend().apply {
            snapshot = DocumentScanSelection("process", document)
        }
        val session = Session().apply {
            captured = CapturedDocument(
                "result",
                "ID_CARD",
                listOf(
                    CapturedSide(DocumentSide.FRONT, byteArrayOf(1)),
                    CapturedSide(DocumentSide.BACK, byteArrayOf(2))
                )
            )
        }
        DocumentScanningFlow(backend) { _, _ -> session }.run(null, null)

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
    fun `process change in callback prevents upload`() = runTest {
        val backend = Backend()
        val flow = DocumentScanningFlow(backend) { _, _ -> Session() }
        expectFailure(WDODocumentScanningException.Reason.INVALID_STATE) {
            flow.run({
                backend.snapshot = DocumentScanSelection("other", ScannedDocument("PASSPORT"))
                WDODocumentScanDecision.SUBMIT
            }, null)
        }
        assertEquals(null, backend.submitted)
    }

    @Test
    fun `replacement selection of same document type prevents upload`() = runTest {
        val backend = Backend()
        val flow = DocumentScanningFlow(backend) { _, _ -> Session() }

        expectFailure(WDODocumentScanningException.Reason.INVALID_STATE) {
            flow.run(null) { status ->
                if (status is WDODocumentScanningStatus.UploadingDocuments) {
                    backend.snapshot = DocumentScanSelection("process", ScannedDocument("PASSPORT"))
                }
            }
        }
        assertEquals(0, backend.submissions)
        assertFalse(backend.acquired)
    }

    @Test
    fun `missing images or missing front side never reach OCR review or upload`() = runTest {
        val backend = Backend()
        val emptySession = Session().apply { captured = CapturedDocument("result", null, emptyList()) }
        expectFailure(WDODocumentScanningException.Reason.MISSING_CAPTURED_IMAGES) {
            DocumentScanningFlow(backend) { _, _ -> emptySession }
                .run({ error("A scan without images must not reach OCR review") }, null)
        }
        assertTrue(emptySession.closed)

        val backOnlySession = Session().apply {
            captured = CapturedDocument("result", null, listOf(CapturedSide(DocumentSide.BACK, byteArrayOf(1))))
        }
        expectFailure(WDODocumentScanningException.Reason.MISSING_CAPTURED_IMAGES) {
            DocumentScanningFlow(backend) { _, _ -> backOnlySession }
                .run({ error("A scan without front image must not reach OCR review") }, null)
        }
        assertEquals(null, backend.submitted)
        assertTrue(backOnlySession.closed)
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
            captured = CapturedDocument("result", "DRIVING_LICENSE", listOf(CapturedSide(DocumentSide.FRONT, byteArrayOf(1))))
        }
        expectFailure(WDODocumentScanningException.Reason.MISSING_CAPTURED_IMAGES) {
            DocumentScanningFlow(backend, requirements) { _, _ -> frontOnlySession }
                .run({ error("Incomplete two-sided scan must not reach OCR review") }, null)
        }
        assertEquals(0, backend.submissions)

        val twoSideSession = Session().apply {
            captured = CapturedDocument(
                "result",
                "DRIVING_LICENSE",
                listOf(
                    CapturedSide(DocumentSide.FRONT, byteArrayOf(1)),
                    CapturedSide(DocumentSide.BACK, byteArrayOf(2))
                )
            )
        }
        DocumentScanningFlow(backend, requirements) { _, _ -> twoSideSession }.run(null, null)
        assertEquals(1, backend.submissions)
        assertEquals(2, backend.submitted?.size)
    }

    @Test
    fun `cancellation during submission holds guard until backend completes`() = runTest {
        val pendingSubmission = CompletableDeferred<Unit>()
        val backend = Backend().apply { this.pendingSubmission = pendingSubmission }
        val statuses = mutableListOf<WDODocumentScanningStatus>()
        val flow = DocumentScanningFlow(backend) { _, _ -> Session() }

        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            flow.run(null, statuses::add)
        }
        assertEquals(1, backend.submissions)

        job.cancel()
        expectFailure(WDODocumentScanningException.Reason.ALREADY_IN_PROGRESS) { flow.run(null, null) }
        assertTrue(backend.acquired)
        assertFalse(job.isCompleted)

        pendingSubmission.complete(Unit)
        job.join()
        assertTrue(job.isCancelled)
        assertFalse(backend.acquired)
        assertFalse(statuses.contains(WDODocumentScanningStatus.Finished))
    }

    @Test
    fun `vendor errors do not leak raw vendor exceptions`() = runTest {
        val backend = Backend()
        val secret = RuntimeException("secret-license-token")
        val initError = expectFailure(WDODocumentScanningException.Reason.SDK_INITIALIZATION_FAILED) {
            DocumentScanningFlow<String>(backend) { _, _ -> throw secret }.run(null, null)
        }
        assertFalse(initError.originalError === secret)
        assertFalse(initError.originalError?.message.orEmpty().contains("secret-license-token"))

        val session = Session().apply { scanFailure = secret }
        val scanError = expectFailure(WDODocumentScanningException.Reason.VENDOR_ERROR) {
            DocumentScanningFlow(backend) { _, _ -> session }.run(null, null)
        }
        assertFalse(scanError.originalError === secret)
        assertTrue(session.closed)
    }

    @Test
    fun `default configuration enables input images and maps BlinkID document types`() {
        val config = WDODocumentScanningConfiguration()
        val mapped = config.sessionSettings.toBlinkIdSessionSettings()
        assertTrue(mapped.scanningSettings.documentCaptureModule?.inputImageReturnEnabled == true)
        assertEquals("PASSPORT", DocumentTypeId.Passport.toWdoDocumentType())
        assertEquals("ID_CARD", DocumentTypeId.Id.toWdoDocumentType())
        assertEquals("DRIVING_LICENSE", DocumentTypeId.Dl.toWdoDocumentType())
        assertNull(DocumentTypeId.None.toWdoDocumentType())
        assertNull(DocumentTypeId.HealthInsuranceCard.toWdoDocumentType())
    }
}
