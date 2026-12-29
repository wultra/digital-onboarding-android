/*
 * Copyright 2026 Wultra s.r.o.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions
 * and limitations under the License.
 */

package com.wultra.android.digitalonboarding.liveness

import com.wultra.android.digitalonboarding.ProcessingItem
import com.wultra.android.digitalonboarding.VerificationService
import com.wultra.android.digitalonboarding.VerificationStateProcessingData
import com.wultra.android.digitalonboarding.WDOPresenceCheckConfiguration
import com.wultra.android.digitalonboarding.WDOPresenceCheckException
import com.wultra.android.digitalonboarding.WDOPresenceCheckStatus
import com.wultra.android.digitalonboarding.WDOResult
import com.wultra.android.powerauth.networking.error.ApiError
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class PresenceCheckFlowTest {
    private val presenceCheckProcess = FakePresenceCheckProcess()
    private val session = FakeSession()
    private val events = mutableListOf<WDOPresenceCheckStatus>()
    private var streamingUrl: String? = null
    private val flow = PresenceCheckFlow(presenceCheckProcess) { url, _, _ ->
        streamingUrl = url
        session
    }

    @Test
    fun successReportsProgressAndSubmitsOnce() = runTest {
        session.events = flowOf(
            PresenceCheckEvent.Starting,
            PresenceCheckEvent.Ready,
            PresenceCheckEvent.Processing(0.5, "processing"),
            PresenceCheckEvent.Success
        )
        val result = flow.run(WDOPresenceCheckConfiguration(), events::add)
        assertSame(presenceCheckProcess.success, result)
        assertEquals(1, presenceCheckProcess.submissions)
        assertEquals("wss://eu3.rp.secure.iproov.me/ws", streamingUrl)
        assertEquals(
            listOf(
                WDOPresenceCheckStatus.RetrievingToken,
                WDOPresenceCheckStatus.Starting,
                WDOPresenceCheckStatus.Ready,
                WDOPresenceCheckStatus.Processing(0.5, "processing"),
                WDOPresenceCheckStatus.UploadingConfirmation,
                WDOPresenceCheckStatus.Finished
            ),
            events
        )
        assertFalse(presenceCheckProcess.acquired)
        assertFalse(session.cancelled)
    }

    @Test
    fun usesConfiguredStreamingUrl() = runTest {
        flow.run(WDOPresenceCheckConfiguration(url = "wss://example.com/ws"), events::add)
        assertEquals("wss://example.com/ws", streamingUrl)
    }

    @Test
    fun serverStreamingUrlOverridesConfiguration() = runTest {
        presenceCheckProcess.initResult = WDOResult.success(mapOf("iProovVerificationToken" to "token", "url" to "wss://server.example/ws"))
        flow.run(WDOPresenceCheckConfiguration(url = "wss://app.example/ws"), events::add)
        assertEquals("wss://server.example/ws", streamingUrl)
    }

    @Test
    fun nullServerStreamingUrlFallsBackToConfigurationAndDefault() = runTest {
        @Suppress("UNCHECKED_CAST")
        val attributes = hashMapOf<String, Any?>("iProovVerificationToken" to "token", "url" to null) as Map<String, Any>
        presenceCheckProcess.initResult = WDOResult.success(attributes)
        flow.run(WDOPresenceCheckConfiguration(url = "wss://app.example/ws"), events::add)
        assertEquals("wss://app.example/ws", streamingUrl)

        flow.run(WDOPresenceCheckConfiguration(), events::add)
        assertEquals("wss://eu3.rp.secure.iproov.me/ws", streamingUrl)
    }

    @Test
    fun invalidServerStreamingUrlDoesNotFallBackToConfiguration() = runTest {
        val configuration = WDOPresenceCheckConfiguration(url = "wss://app.example/ws")
        for (url in listOf("", "https://server.example/ws", "wss:///path", 42)) {
            presenceCheckProcess.initResult = WDOResult.success(mapOf("iProovVerificationToken" to "token", "url" to url))
            expectFailure(WDOPresenceCheckException.Reason.INVALID_STREAMING_URL, configuration)
        }
        assertEquals(null, streamingUrl)
        assertEquals(0, presenceCheckProcess.submissions)
    }

    @Test
    fun validatesStateTokenAndUrl() = runTest {
        presenceCheckProcess.processId = null
        expectFailure(WDOPresenceCheckException.Reason.INVALID_STATE)
        presenceCheckProcess.processId = "process"
        presenceCheckProcess.initResult = WDOResult.success(emptyMap())
        expectFailure(WDOPresenceCheckException.Reason.MISSING_VERIFICATION_TOKEN)
        presenceCheckProcess.initResult = WDOResult.success(mapOf("iProovVerificationToken" to " "))
        expectFailure(WDOPresenceCheckException.Reason.MISSING_VERIFICATION_TOKEN)
        presenceCheckProcess.initResult = WDOResult.success(mapOf("iProovVerificationToken" to "token"))
        for (url in listOf("https://example.com", "wss:///path", "not a url")) {
            expectFailure(WDOPresenceCheckException.Reason.INVALID_STREAMING_URL, WDOPresenceCheckConfiguration(url))
        }
        assertEquals(0, presenceCheckProcess.submissions)
        assertFalse(presenceCheckProcess.acquired)
    }

    @Test
    fun reportsInitializationAndSubmissionFailures() = runTest {
        val cause = VerificationService.Fail(ApiError(IllegalStateException("failure")))
        presenceCheckProcess.initResult = WDOResult.failure(cause)
        assertSame(cause, expectFailure(WDOPresenceCheckException.Reason.TOKEN_RETRIEVAL_FAILED).originalError)
        presenceCheckProcess.initResult = WDOResult.success(mapOf("iProovVerificationToken" to "token"))
        presenceCheckProcess.submitResult = WDOResult.failure(cause)
        assertSame(cause, expectFailure(WDOPresenceCheckException.Reason.CONFIRMATION_UPLOAD_FAILED).originalError)
        assertFalse(presenceCheckProcess.acquired)
    }

    @Test
    fun reportsSynchronousBackendFailures() = runTest {
        val cause = IllegalStateException("backend")
        presenceCheckProcess.initException = cause
        val initCause = expectFailure(WDOPresenceCheckException.Reason.TOKEN_RETRIEVAL_FAILED).originalError
        assertSame(cause, initCause?.cause ?: initCause)
        presenceCheckProcess.initException = null
        presenceCheckProcess.submitException = cause
        val submitCause = expectFailure(WDOPresenceCheckException.Reason.CONFIRMATION_UPLOAD_FAILED).originalError
        assertSame(cause, submitCause?.cause ?: submitCause)
        assertFalse(presenceCheckProcess.acquired)
    }

    @Test
    fun rejectedCancelledAndVendorFailureNeverSubmit() = runTest {
        session.events = flowOf(PresenceCheckEvent.Rejected)
        expectFailure(WDOPresenceCheckException.Reason.REJECTED)
        session.events = flowOf(PresenceCheckEvent.Cancelled)
        expectFailure(WDOPresenceCheckException.Reason.USER_CANCELLED)
        assertTrue(events.contains(WDOPresenceCheckStatus.UserCancel))
        session.events = flowOf(PresenceCheckEvent.Error)
        val cause = expectFailure(WDOPresenceCheckException.Reason.VENDOR_ERROR).originalError
        assertEquals("The provider reported a presence-check session error.", cause?.message)
        assertEquals(null, cause?.cause)
        assertEquals(0, presenceCheckProcess.submissions)
    }

    @Test
    fun concurrentOperationIsRejectedAndCancellationReleasesGuard() = runTest {
        session.events = flow {
            emit(PresenceCheckEvent.Starting)
            awaitCancellation()
        }
        val job = launch(start = CoroutineStart.UNDISPATCHED) { flow.run(WDOPresenceCheckConfiguration(), events::add) }
        assertTrue(presenceCheckProcess.acquired)
        expectFailure(WDOPresenceCheckException.Reason.ALREADY_IN_PROGRESS)
        job.cancelAndJoin()
        assertTrue(session.cancelled)
        assertFalse(presenceCheckProcess.acquired)
        assertEquals(0, presenceCheckProcess.submissions)
    }

    @Test
    fun changedProcessBeforeSubmissionIsNotSubmitted() = runTest {
        session.events = flow {
            presenceCheckProcess.processId = "different"
            emit(PresenceCheckEvent.Success)
        }
        expectFailure(WDOPresenceCheckException.Reason.INVALID_STATE)
        assertEquals(0, presenceCheckProcess.submissions)
        assertFalse(presenceCheckProcess.acquired)
    }

    @Test
    fun restartedAttemptWithSameProcessIdDoesNotSubmitOldCapture() = runTest {
        session.events = flow {
            presenceCheckProcess.attempt = FakeAttempt("process")
            emit(PresenceCheckEvent.Success)
        }
        expectFailure(WDOPresenceCheckException.Reason.INVALID_STATE)
        assertEquals(0, presenceCheckProcess.submissions)
        assertFalse(presenceCheckProcess.acquired)

        session.events = flowOf(PresenceCheckEvent.Success)
        flow.run(WDOPresenceCheckConfiguration(), events::add)
        assertEquals(1, presenceCheckProcess.submissions)
    }

    @Test
    fun reportsInvalidStateWhenServiceRejectsAttemptAtInitOrSubmit() = runTest {
        val stale = VerificationService.Fail(ApiError(VerificationService.ActivationMissingStatusException))
        val validInit = presenceCheckProcess.initResult
        presenceCheckProcess.initResult = WDOResult.failure(stale)
        expectFailure(WDOPresenceCheckException.Reason.INVALID_STATE)
        assertEquals(0, presenceCheckProcess.submissions)

        presenceCheckProcess.initResult = validInit
        presenceCheckProcess.submitResult = WDOResult.failure(stale)
        expectFailure(WDOPresenceCheckException.Reason.INVALID_STATE)
        assertFalse(events.contains(WDOPresenceCheckStatus.Finished))
    }

    @Test
    fun processChangeDuringUploadNotificationPreventsSubmission() = runTest {
        try {
            flow.run(WDOPresenceCheckConfiguration()) {
                if (it == WDOPresenceCheckStatus.UploadingConfirmation) presenceCheckProcess.processId = "different"
            }
            fail("Expected invalid state")
        } catch (e: WDOPresenceCheckException) {
            assertEquals(WDOPresenceCheckException.Reason.INVALID_STATE, e.reason)
        }
        assertEquals(0, presenceCheckProcess.submissions)
        assertFalse(presenceCheckProcess.acquired)
    }

    @Test
    fun coroutineCancellationBeforeSubmissionDoesNotSubmit() = runTest {
        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            val context = currentCoroutineContext()
            flow.run(WDOPresenceCheckConfiguration()) {
                if (it == WDOPresenceCheckStatus.UploadingConfirmation) {
                    context.cancel()
                }
            }
        }
        job.join()
        assertTrue(job.isCancelled)
        assertEquals(0, presenceCheckProcess.submissions)
        assertFalse(presenceCheckProcess.acquired)
    }

    @Test
    fun cancellationDuringSubmissionHoldsGuardUntilBackendCompletes() = runTest {
        val pendingSubmission = CompletableDeferred<Unit>()
        presenceCheckProcess.pendingSubmission = pendingSubmission
        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            flow.run(WDOPresenceCheckConfiguration(), events::add)
        }
        assertEquals(1, presenceCheckProcess.submissions)

        job.cancel()
        expectFailure(WDOPresenceCheckException.Reason.ALREADY_IN_PROGRESS)
        assertTrue(presenceCheckProcess.acquired)
        assertFalse(job.isCompleted)

        pendingSubmission.complete(Unit)
        job.join()
        assertTrue(job.isCancelled)
        assertFalse(presenceCheckProcess.acquired)
        assertFalse(events.contains(WDOPresenceCheckStatus.Finished))
    }

    private suspend fun expectFailure(
        reason: WDOPresenceCheckException.Reason,
        configuration: WDOPresenceCheckConfiguration = WDOPresenceCheckConfiguration()
    ): WDOPresenceCheckException {
        try {
            flow.run(configuration, events::add)
            fail("Expected $reason")
            throw AssertionError()
        } catch (e: WDOPresenceCheckException) {
            assertEquals(reason, e.reason)
            return e
        }
    }

    private class FakeSession : PresenceCheckSession {
        override var events: Flow<PresenceCheckEvent> = flowOf(PresenceCheckEvent.Success)
        var cancelled = false
        override fun cancel() { cancelled = true }
    }

    private data class FakeAttempt(val processId: String)

    private class FakePresenceCheckProcess : PresenceCheckProcess<FakeAttempt> {
        var acquired = false
        var attempt: FakeAttempt? = FakeAttempt("process")
        var processId: String?
            get() = attempt?.processId
            set(value) { attempt = value?.let(::FakeAttempt) }
        var submissions = 0
        var initException: Exception? = null
        var submitException: Exception? = null
        var pendingSubmission: CompletableDeferred<Unit>? = null
        val success = VerificationService.Success(VerificationStateProcessingData(ProcessingItem.VERIFYING_PRESENCE))
        var initResult: WDOResult<Map<String, Any>, VerificationService.Fail> =
            WDOResult.success(mapOf("iProovVerificationToken" to "token"))
        var submitResult: WDOResult<VerificationService.Success, VerificationService.Fail> = WDOResult.success(success)

        override fun acquire(): Boolean {
            if (acquired) return false
            acquired = true
            return true
        }
        override fun release() { acquired = false }
        override fun currentAttempt(): FakeAttempt? = attempt
        override suspend fun initialize(attempt: FakeAttempt): WDOResult<Map<String, Any>, VerificationService.Fail> {
            initException?.let { throw it }
            return initResult
        }
        override suspend fun submit(attempt: FakeAttempt): WDOResult<VerificationService.Success, VerificationService.Fail> {
            submissions++
            submitException?.let { throw it }
            pendingSubmission?.await()
            return submitResult
        }
    }
}
