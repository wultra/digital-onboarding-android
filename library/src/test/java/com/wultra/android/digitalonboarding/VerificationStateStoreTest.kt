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
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.wultra.android.digitalonboarding

import com.wultra.android.digitalonboarding.networking.model.Document
import com.wultra.android.digitalonboarding.networking.model.DocumentFileSide
import com.wultra.android.digitalonboarding.networking.model.DocumentStatus
import com.wultra.android.digitalonboarding.networking.model.IdentityVerificationStatus
import com.wultra.android.digitalonboarding.networking.model.VerificationPhase
import com.wultra.android.digitalonboarding.networking.model.VerificationStatusResponseData
import com.wultra.android.powerauth.networking.data.StatusResponse
import com.wultra.android.powerauth.networking.error.ApiError
import com.wultra.android.powerauth.networking.error.ApiErrorCode
import com.wultra.android.powerauth.networking.error.ApiHttpException
import com.wultra.android.powerauth.networking.error.ErrorResponse
import com.wultra.android.powerauth.networking.error.ErrorResponseObject
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class VerificationStateStoreTest {
    private val cache = mutableMapOf<String, String?>()
    private val store = VerificationStateStore(cache::get) { key, value -> cache[key] = value }

    @Test
    fun lateTerminalStatusAndCancellationDoNotClearNewProcessCache() {
        val oldPoll = checkNotNull(store.joinPoll { })
        store.applyStatus(oldPoll, response("old"))
        val oldProcess = store.snapshot

        assertTrue(store.prepareReVerification(store.beginReVerification(), "new"))
        val newPoll = checkNotNull(store.refreshPoll())
        store.applyStatus(newPoll, response("new"))
        store.writeScan("new", scan("new-front"))

        assertNull(store.applyStatus(oldPoll, response("old", VerificationPhase.COMPLETED, IdentityVerificationStatus.REJECTED)))
        assertFalse(store.advance(oldProcess, clearScan = true, reset = true))
        assertEquals("new", store.snapshot.process?.id)
        assertEquals("new-front", cachedFront("new"))
    }

    @Test
    fun olderDocumentResponseCannotOverwriteNewScanForSameProcess() {
        val oldPoll = checkNotNull(store.joinPoll { })
        store.applyStatus(oldPoll, response("process"))
        store.writeScan("process", scan("old-front"))

        val newPoll = checkNotNull(store.refreshPoll())
        store.applyStatus(newPoll, response("process"))
        store.applyDocuments(newPoll, "process", listOf(document("new-front")))

        assertNull(store.applyDocuments(oldPoll, "process", listOf(document("late-front"))))
        assertEquals("new-front", cachedFront("process"))
    }

    @Test
    fun replacementPollCompletesAllJoinedCallersOnlyOnce() {
        val results = mutableListOf<String?>()
        val oldPoll = checkNotNull(store.joinPoll { results += it.success?.serverData?.processId })
        assertNull(store.joinPoll { results += it.success?.serverData?.processId })
        store.applyStatus(oldPoll, response("old"))
        val replacement = checkNotNull(store.refreshPoll())
        store.applyStatus(replacement, response("new"))
        store.writeScan("old", scan("old-front"))
        store.writeScan("new", scan("new-front"))

        assertNull(store.applyDocuments(oldPoll, "old", listOf(document("late-front"))))
        assertNull(store.applyDocuments(replacement, "old", listOf(document("wrong-process-front"))))
        assertEquals("old-front", cachedFront("old"))
        assertEquals("new-front", cachedFront("new"))
        assertTrue(store.takeCallbacks(oldPoll).isEmpty())
        val data = checkNotNull(store.snapshot.process).serverData
        val result: VerificationStatusResult = WDOResult.success(
            VerificationService.StatusResult(VerificationStateDocumentsToScanSelectData, data)
        )
        store.takeCallbacks(replacement).forEach { it(result) }
        assertTrue(store.takeCallbacks(replacement).isEmpty())
        assertEquals(listOf("new", "new"), results)
    }

    @Test
    fun cancellingCurrentProcessRemovesItsCacheAndRejectsLateResponses() {
        val poll = checkNotNull(store.joinPoll { })
        store.applyStatus(poll, response("cancelled"))
        val beforeCancel = store.snapshot
        val beforeCancelRequest = store.beginReVerification()
        store.writeScan("cancelled", scan("cancelled-front"))
        store.writeScan("other", scan("other-front"))

        assertTrue(store.advance(beforeCancel, clearScan = true, reset = true))
        assertEquals(1, store.takePendingCallbacks().size)
        assertNull(store.applyStatus(poll, response("cancelled")))
        assertFalse(store.prepareReVerification(beforeCancelRequest, "late-re-kyc"))
        assertNull(store.snapshot.process)
        assertNull(store.readScan("cancelled"))
        assertEquals("other-front", cachedFront("other"))
    }

    @Test
    fun unmappedStatusDoesNotReplaceCurrentProcessOrClearCache() {
        val poll = checkNotNull(store.joinPoll { })
        store.applyStatus(poll, response("process"))
        store.writeScan("process", scan("front"))
        val current = store.snapshot

        assertThrows(NotImplementedError::class.java) {
            store.applyStatus(poll, response("process", VerificationPhase.DOCUMENT_UPLOAD, IdentityVerificationStatus.REJECTED))
        }
        assertEquals(current, store.snapshot)
        assertEquals("front", cachedFront("process"))
    }

    @Test
    fun restartAndSelectionFenceLateCacheCleanupForTheSameProcess() {
        val poll = checkNotNull(store.joinPoll { })
        store.applyStatus(poll, response("process"))
        val beforeRestart = store.snapshot
        assertTrue(store.advance(beforeRestart, clearScan = true))
        val replacement = checkNotNull(store.refreshPoll())
        store.applyStatus(replacement, response("process", null, IdentityVerificationStatus.NOT_INITIALIZED))

        val beforeSelection = store.snapshot
        assertTrue(store.selectScan(beforeSelection, scan("new-front")))

        assertFalse(store.advance(beforeRestart, clearScan = true))
        assertFalse(store.advance(beforeSelection, clearScan = true))
        assertEquals("new-front", cachedFront("process"))
        assertEquals(beforeRestart.activationGeneration, store.snapshot.activationGeneration)
    }

    @Test
    fun newPollDoesNotJoinFailureWhileActivationStatusIsBeingResolved() {
        val failed = checkNotNull(store.joinPoll { })
        val expected = store.snapshot
        assertEquals(1, store.takeCallbacks(failed).size)
        assertTrue(store.canPublishPollFailure(failed, expected))

        val fresh = checkNotNull(store.joinPoll { })

        assertFalse(store.canPublishPollFailure(failed, expected))
        assertTrue(store.takeCallbacks(failed).isEmpty())
        assertEquals(1, store.takeCallbacks(fresh).size)
    }

    @Test
    fun lateReVerificationSuccessCannotResetTheLatestProcess() {
        val firstRequest = store.beginReVerification()
        val secondRequest = store.beginReVerification()
        val poll = checkNotNull(store.joinPoll { })
        assertTrue(store.prepareReVerification(secondRequest, "new"))
        val replacement = checkNotNull(store.refreshPoll())
        store.applyStatus(replacement, response("new"))

        assertFalse(store.prepareReVerification(firstRequest, "old"))
        assertNull(store.applyStatus(poll, response("old")))
        assertEquals("new", store.snapshot.process?.id)
    }

    @Test
    fun latestReVerificationClearsAnInterveningStatusSnapshotForAnotherProcess() {
        val poll = checkNotNull(store.joinPoll { })
        store.applyStatus(poll, response("initial"))
        val request = store.beginReVerification()
        val replacement = checkNotNull(store.refreshPoll())
        store.applyStatus(replacement, response("intervening"))

        assertTrue(store.prepareReVerification(request, "requested"))
        assertNull(store.snapshot.process)
    }

    @Test
    fun processRetirementClearsCacheEvenAfterItsScanGenerationChanges() {
        val poll = checkNotNull(store.joinPoll { })
        store.applyStatus(poll, response("process"))
        val beforeSelect = store.snapshot
        assertTrue(store.selectScan(beforeSelect, scan("front")))

        assertTrue(store.retireProcess(beforeSelect))
        assertNull(store.snapshot.process)
        assertNull(store.readScan("process"))
    }

    @Test
    fun processRetirementDoesNotRetireAnotherProcessOrReplacementActivation() {
        val poll = checkNotNull(store.joinPoll { })
        store.applyStatus(poll, response("original"))
        val original = store.snapshot

        assertTrue(store.prepareReVerification(store.beginReVerification(), "reverified"))
        val reVerifiedPoll = checkNotNull(store.refreshPoll())
        store.applyStatus(reVerifiedPoll, response("reverified"))
        store.writeScan("reverified", scan("reverified-front"))
        assertFalse(store.retireProcess(original))
        assertEquals("reverified", store.snapshot.process?.id)
        assertEquals("reverified-front", cachedFront("reverified"))

        val beforeReset = store.snapshot
        assertTrue(store.advance(beforeReset, reset = true))
        val replacement = checkNotNull(store.refreshPoll())
        store.applyStatus(replacement, response("replacement"))
        store.writeScan("replacement", scan("replacement-front"))

        assertFalse(store.retireProcess(beforeReset))
        assertFalse(store.retireProcess(VerificationStateStore.Snapshot(activationGeneration = store.snapshot.activationGeneration)))
        assertEquals("replacement", store.snapshot.process?.id)
        assertEquals("replacement-front", cachedFront("replacement"))
    }

    @Test
    fun scanSelectionFencesScanOperationsWithoutInvalidatingSameProcessOrFailedPollResolution() {
        val activePoll = checkNotNull(store.joinPoll { })
        store.applyStatus(activePoll, response("process"))
        val expected = store.snapshot
        val replaced = checkNotNull(store.refreshActivePoll())
        assertFalse(store.isCurrent(activePoll))
        assertTrue(store.isCurrent(replaced))
        assertEquals(1, store.takeCallbacks(replaced).size)

        assertTrue(store.selectScan(expected, scan("front")))
        assertNull(store.refreshActivePoll())

        assertTrue(store.isCurrent(expected))
        assertFalse(store.isCurrentScan(expected))
        assertFalse(store.advance(expected, requireCurrentScan = true))
        assertTrue(store.canPublishPollFailure(replaced, expected))
        assertTrue(store.retireActivation(expected))
        assertNull(store.snapshot.process)
        assertNull(store.readScan("process"))
    }

    @Test
    fun inactiveActivationRetirementIsFencedByActivationGeneration() {
        val poll = checkNotNull(store.joinPoll { })
        store.applyStatus(poll, response("first"))
        val firstActivation = store.snapshot
        assertTrue(store.selectScan(firstActivation, scan("first-front")))

        assertTrue(store.retireActivation(firstActivation))
        assertEquals(1, store.takePendingCallbacks().size)
        assertNull(store.snapshot.process)
        assertNull(store.readScan("first"))

        val replacement = checkNotNull(store.joinPoll { })
        store.applyStatus(replacement, response("second"))
        store.writeScan("second", scan("second-front"))

        assertFalse(store.retireActivation(firstActivation))
        assertEquals("second", store.snapshot.process?.id)
        assertEquals("second-front", cachedFront("second"))
    }

    @Test
    fun redundantNotInitializedPollDoesNotInvalidatePendingStartOrRestart() {
        val initialPoll = checkNotNull(store.joinPoll { })
        store.applyStatus(initialPoll, response("process", null, IdentityVerificationStatus.NOT_INITIALIZED))
        val pendingStart = store.snapshot
        store.takeCallbacks(initialPoll)

        val redundantPoll = checkNotNull(store.joinPoll { })
        store.applyStatus(redundantPoll, response("process", null, IdentityVerificationStatus.NOT_INITIALIZED))
        store.takeCallbacks(redundantPoll)

        assertTrue(store.isCurrentScan(pendingStart))
        assertTrue(store.advance(pendingStart, clearScan = true))

        val beforeSelection = store.snapshot
        assertTrue(store.selectScan(beforeSelection, scan("selected-front")))
        val afterSelection = store.snapshot

        val resetPoll = checkNotNull(store.joinPoll { })
        store.applyStatus(resetPoll, response("process", null, IdentityVerificationStatus.NOT_INITIALIZED))
        assertFalse(store.isCurrentScan(afterSelection))
        assertNull(store.readScan("process"))
    }

    @Test
    fun restartInvalidatesStaleFailureStatePublicationWithoutChangingProcessGeneration() {
        val poll = checkNotNull(store.joinPoll { })
        store.applyStatus(poll, response("process"))
        val beforeSelect = store.snapshot
        assertTrue(store.selectScan(beforeSelect, scan("front")))
        assertTrue(store.canPublishFailureState(beforeSelect))

        val beforeRestart = store.snapshot
        assertTrue(store.advance(beforeRestart, clearScan = true))

        assertTrue(store.isCurrent(beforeSelect))
        assertTrue(store.isCurrent(beforeRestart))
        assertFalse(store.canPublishFailureState(beforeSelect))
        assertFalse(store.canPublishFailureState(beforeRestart))
        assertFalse(store.advance(beforeSelect, requireCurrentScan = false))
        assertFalse(store.advance(beforeRestart, requireCurrentScan = false))
        assertTrue(store.canPublishFailureState(store.snapshot))
        assertTrue(store.advance(store.snapshot, requireCurrentScan = false))
    }

    @Test
    fun statusCleanupInvalidatesPreCleanupTransitionsWithoutChangingProcess() {
        val poll = checkNotNull(store.joinPoll { })
        store.applyStatus(poll, response("process"))
        assertTrue(store.selectScan(store.snapshot, scan("front")))
        val beforeCleanup = store.snapshot
        store.takeCallbacks(poll)

        val cleanupPoll = checkNotNull(store.joinPoll { })
        store.applyStatus(cleanupPoll, response("process", null, IdentityVerificationStatus.NOT_INITIALIZED))

        assertTrue(store.isCurrent(beforeCleanup))
        assertFalse(store.canPublishFailureState(beforeCleanup))
        assertFalse(store.advance(beforeCleanup, clearScan = true))
        assertFalse(store.advance(beforeCleanup, requireCurrentScan = false))
        assertNull(store.readScan("process"))
    }

    @Test
    fun newerPollRevisionDoesNotBlockRetiringConfirmedInactiveActivation() {
        val failedPoll = checkNotNull(store.joinPoll { })
        store.applyStatus(failedPoll, response("process"))
        store.writeScan("process", scan("front"))
        val expected = store.snapshot
        assertEquals(1, store.takeCallbacks(failedPoll).size)

        val newerPoll = checkNotNull(store.joinPoll { })
        assertFalse(store.canPublishPollFailure(failedPoll, expected))
        assertTrue(store.retireActivation(expected))
        assertEquals(1, store.takePendingCallbacks().size)
        assertNull(store.applyStatus(newerPoll, response("process")))
        assertNull(store.snapshot.process)
        assertNull(store.readScan("process"))
    }

    @Test
    fun serverPhaseChangeFencesPendingTransitionsEvenWhenScanCacheIsEmpty() {
        val otpPoll = checkNotNull(store.joinPoll { })
        store.applyStatus(otpPoll, response("process", VerificationPhase.OTP_VERIFICATION, IdentityVerificationStatus.VERIFICATION_PENDING))
        val pendingOtp = store.snapshot
        store.takeCallbacks(otpPoll)

        val redundantPoll = checkNotNull(store.joinPoll { })
        store.applyStatus(redundantPoll, response("process", VerificationPhase.OTP_VERIFICATION, IdentityVerificationStatus.VERIFICATION_PENDING))
        store.takeCallbacks(redundantPoll)

        assertTrue(store.canPublishFailureState(pendingOtp))
        assertTrue(store.advance(pendingOtp, requireCurrentScan = false))

        val completedPoll = checkNotNull(store.joinPoll { })
        store.applyStatus(completedPoll, response("process", VerificationPhase.COMPLETED, IdentityVerificationStatus.ACCEPTED))

        assertTrue(store.isCurrent(pendingOtp))
        assertFalse(store.canPublishFailureState(pendingOtp))
        assertFalse(store.isCurrentScan(pendingOtp))
        assertFalse(store.selectScan(pendingOtp, scan("late-front")))
        assertNull(store.readScan("process"))
        assertFalse(store.advance(pendingOtp, requireCurrentScan = false))
    }

    @Test
    fun confirmingDocumentUploadPollAfterStartPreservesCurrentScan() {
        val introPoll = checkNotNull(store.joinPoll { })
        store.applyStatus(introPoll, response("process", null, IdentityVerificationStatus.NOT_INITIALIZED))
        val introSnapshot = store.snapshot
        store.takeCallbacks(introPoll)

        assertTrue(
            store.advance(
                introSnapshot,
                clearScan = true,
                nextStatus = IdentityVerificationStatus.IN_PROGRESS,
                nextPhase = VerificationPhase.DOCUMENT_UPLOAD,
            )
        )
        assertTrue(store.selectScan(store.snapshot, scan("front")))
        val beforeEncode = store.snapshot

        val confirmingPoll = checkNotNull(store.joinPoll { })
        store.applyStatus(confirmingPoll, response("process", VerificationPhase.DOCUMENT_UPLOAD, IdentityVerificationStatus.IN_PROGRESS))
        store.takeCallbacks(confirmingPoll)

        assertTrue(store.isCurrentScan(beforeEncode))
        assertEquals("front", cachedFront("process"))

        val completedPoll = checkNotNull(store.joinPoll { })
        store.applyStatus(completedPoll, response("process", VerificationPhase.COMPLETED, IdentityVerificationStatus.ACCEPTED))

        assertFalse(store.isCurrentScan(beforeEncode))
        assertNull(store.readScan("process"))
    }

    @Test
    fun supersededFailOmitsDerivedStateWhilePreservingReason() {
        val httpResponse = Response.Builder()
            .request(Request.Builder().url("https://example.com/status").build())
            .protocol(Protocol.HTTP_1_1)
            .code(400)
            .message("Bad Request")
            .build()
        val error = ApiError(
            ApiHttpException(
                httpResponse,
                ErrorResponse(
                    ErrorResponseObject(ApiErrorCode.IDENTITY_VERIFICATION_FAILED.message, "Verification failed"),
                    StatusResponse.Status.ERROR,
                ),
            )
        )
        val currentFail = VerificationService.Fail(error)
        val supersededFail = currentFail.withoutState()

        assertEquals(VerificationStateFailedData, currentFail.state)
        assertNull(supersededFail.state)
        assertEquals(error, supersededFail.reason)
        assertNull(VerificationService.Fail(error, state = null).state)
    }

    @Test
    fun latePollCannotRestorePresenceEligibilityAfterRestart() {
        val oldPoll = checkNotNull(store.joinPoll { })
        val presence = response("process", VerificationPhase.PRESENCE_CHECK)
        store.applyStatus(oldPoll, presence)
        val originalAttempt = checkNotNull(store.snapshot.presenceCheckAttempt)

        assertTrue(store.advance(store.snapshot, clearScan = true))
        val replacement = checkNotNull(store.refreshPoll())
        assertNull(store.applyStatus(oldPoll, presence))
        assertNull(store.snapshot.presenceCheckAttempt)

        store.applyStatus(replacement, presence)
        val replacementAttempt = checkNotNull(store.snapshot.presenceCheckAttempt)
        assertEquals(originalAttempt.processId, replacementAttempt.processId)
        assertTrue(originalAttempt !== replacementAttempt)
    }

    @Test
    fun presenceInitializationPollKeepsCurrentAttemptButReturningToNotInitializedReplacesIt() {
        fun applyPresenceStatus(status: IdentityVerificationStatus) {
            val poll = checkNotNull(store.joinPoll { })
            store.applyStatus(poll, response("process", VerificationPhase.PRESENCE_CHECK, status))
            store.takeCallbacks(poll)
        }

        applyPresenceStatus(IdentityVerificationStatus.NOT_INITIALIZED)
        val originalAttempt = checkNotNull(store.snapshot.presenceCheckAttempt)

        applyPresenceStatus(IdentityVerificationStatus.IN_PROGRESS)
        assertSame(originalAttempt, store.snapshot.presenceCheckAttempt)

        applyPresenceStatus(IdentityVerificationStatus.NOT_INITIALIZED)
        val replacementAttempt = checkNotNull(store.snapshot.presenceCheckAttempt)
        assertEquals(originalAttempt.processId, replacementAttempt.processId)
        assertTrue(originalAttempt !== replacementAttempt)
    }

    @Test
    fun latePresenceCompletionCannotConsumeAnAttemptDuringOrAfterRestart() {
        fun applyPresenceStatus(status: IdentityVerificationStatus) {
            val poll = checkNotNull(store.joinPoll { })
            store.applyStatus(poll, response("process", VerificationPhase.PRESENCE_CHECK, status))
            store.takeCallbacks(poll)
        }

        for (status in listOf(IdentityVerificationStatus.IN_PROGRESS, IdentityVerificationStatus.VERIFICATION_PENDING)) {
            applyPresenceStatus(IdentityVerificationStatus.NOT_INITIALIZED)
            val originalAttempt = checkNotNull(store.snapshot.presenceCheckAttempt)
            applyPresenceStatus(status)
            store.beginRestart("process")
            assertFalse(store.completePresenceCheck(originalAttempt))
            assertNull(store.takeProgressedPresenceCheck(originalAttempt))

            store.endRestart("process")
            applyPresenceStatus(IdentityVerificationStatus.IN_PROGRESS)
            val replacementAttempt = checkNotNull(store.snapshot.presenceCheckAttempt)
            assertEquals(originalAttempt.processId, replacementAttempt.processId)
            assertFalse(store.completePresenceCheck(originalAttempt))
            assertSame(replacementAttempt, store.snapshot.presenceCheckAttempt)
            assertTrue(store.completePresenceCheck(replacementAttempt))
            assertNull(store.snapshot.presenceCheckAttempt)
        }
    }

    @Test
    fun latePresenceCompletionReturnsLatestProgressWithoutRestoringCaptureEligibility() {
        fun applyStatus(phase: VerificationPhase, status: IdentityVerificationStatus) {
            val poll = checkNotNull(store.joinPoll { })
            store.applyStatus(poll, response("process", phase, status))
            store.takeCallbacks(poll)
        }

        applyStatus(VerificationPhase.PRESENCE_CHECK, IdentityVerificationStatus.IN_PROGRESS)
        val attempt = checkNotNull(store.snapshot.presenceCheckAttempt)

        applyStatus(VerificationPhase.PRESENCE_CHECK, IdentityVerificationStatus.VERIFICATION_PENDING)
        assertNull(store.snapshot.presenceCheckAttempt)
        applyStatus(VerificationPhase.OTP_VERIFICATION, IdentityVerificationStatus.VERIFICATION_PENDING)

        val progression = checkNotNull(store.takeProgressedPresenceCheck(attempt))
        assertEquals(VerificationStatusNextStep.Value.OTP, progression.nextStep.value)
        assertNull(store.takeProgressedPresenceCheck(attempt))
        assertNull(store.snapshot.presenceCheckAttempt)
    }

    @Test
    fun pollsCannotRestorePresenceAttemptWhileRestartIsPending() {
        val presence = response("process", VerificationPhase.PRESENCE_CHECK)
        fun applyPresenceStatus() {
            val poll = checkNotNull(store.joinPoll { })
            store.applyStatus(poll, presence)
            store.takeCallbacks(poll)
        }
        applyPresenceStatus()
        val originalAttempt = checkNotNull(store.snapshot.presenceCheckAttempt)
        applyPresenceStatus()
        assertSame(originalAttempt, store.snapshot.presenceCheckAttempt)

        store.beginRestart("process")
        store.beginRestart("process")
        applyPresenceStatus()
        assertNull(store.snapshot.presenceCheckAttempt)

        store.endRestart("process")
        applyPresenceStatus()
        assertNull(store.snapshot.presenceCheckAttempt)

        store.endRestart("process")
        applyPresenceStatus()
        val replacementAttempt = checkNotNull(store.snapshot.presenceCheckAttempt)
        assertEquals(originalAttempt.processId, replacementAttempt.processId)
        assertTrue(originalAttempt !== replacementAttempt)
    }

    @Test
    fun lateDocumentsCannotRestoreScanEligibilityAfterRestart() {
        val oldPoll = checkNotNull(store.joinPoll { })
        store.applyStatus(oldPoll, response("process"))
        assertTrue(store.selectScan(store.snapshot, VerificationScanProcess(listOf("ID_CARD"))))
        assertEquals("ID_CARD", store.snapshot.documentScan?.document?.type)

        assertTrue(store.advance(store.snapshot, clearScan = true))
        val replacement = checkNotNull(store.refreshPoll())
        assertNull(store.applyDocuments(oldPoll, "process", emptyList()))
        assertNull(store.snapshot.documentScan)

        store.applyStatus(replacement, response("process"))
        store.writeScan("process", VerificationScanProcess(listOf("PASSPORT")))
        store.applyDocuments(replacement, "process", emptyList())
        assertEquals("process", store.snapshot.documentScan?.processId)
        assertEquals("PASSPORT", store.snapshot.documentScan?.document?.type)
    }

    @Test
    fun selectingDocumentTypesOutsideUploadOnlyUpdatesCache() {
        val states = listOf(
            null to IdentityVerificationStatus.NOT_INITIALIZED,
            VerificationPhase.PRESENCE_CHECK to IdentityVerificationStatus.IN_PROGRESS,
            VerificationPhase.OTP_VERIFICATION to IdentityVerificationStatus.VERIFICATION_PENDING,
            VerificationPhase.DOCUMENT_UPLOAD to IdentityVerificationStatus.VERIFICATION_PENDING,
        )
        for ((phase, status) in states) {
            val poll = checkNotNull(store.joinPoll { })
            store.applyStatus(poll, response("process", phase, status))
            store.takeCallbacks(poll)
            val presenceAttempt = store.snapshot.presenceCheckAttempt
            if (phase == VerificationPhase.PRESENCE_CHECK) checkNotNull(presenceAttempt)

            assertTrue(store.selectScan(store.snapshot, VerificationScanProcess(listOf("ID_CARD"))))

            assertEquals("ID_CARD", store.readScan("process")?.nextDocumentToScan()?.type)
            assertNull(store.snapshot.documentScan)
            assertSame(presenceAttempt, store.snapshot.presenceCheckAttempt)
        }
    }

    @Test
    fun unchangedStatusRefreshKeepsSelectionUntilServerAdvancesToNextDocument() {
        val poll = checkNotNull(store.joinPoll { })
        store.applyStatus(poll, response("process"))
        assertTrue(store.selectScan(store.snapshot, VerificationScanProcess(listOf("ID_CARD", "PASSPORT"))))
        val expected = store.snapshot
        val selection = checkNotNull(expected.documentScan)

        val refresh = checkNotNull(store.refreshPoll())
        store.applyStatus(refresh, response("process"))
        assertTrue(store.isCurrentScan(expected, selection))
        store.applyDocuments(refresh, "process", emptyList())
        assertTrue(store.isCurrentScan(expected, selection))

        val advanced = checkNotNull(store.applyDocuments(refresh, "process", listOf(document("accepted-front"))))
        store.recordDocumentScanProgress(advanced)
        val nextSelection = checkNotNull(store.snapshot.documentScan)
        assertEquals("PASSPORT", nextSelection.document?.type)
        assertTrue(store.isCurrentScan(expected))
        assertFalse(store.isCurrentScan(expected, selection))
        assertSame(advanced, store.takeDocumentScanProgress(selection))
        assertSame(nextSelection, store.snapshot.documentScan)
        assertNull(store.takeDocumentScanProgress(selection))
    }

    @Test
    fun serverProgressCanCompleteAnUploadUnlessTheSelectionWasExplicitlyInvalidated() {
        for (invalidate in listOf("none", "reselect", "restart")) {
            val poll = checkNotNull(store.joinPoll { })
            store.applyStatus(poll, response("process"))
            assertTrue(store.selectScan(store.snapshot, VerificationScanProcess(listOf("ID_CARD"))))
            val selection = checkNotNull(store.snapshot.documentScan)
            store.applyStatus(poll, response("process", VerificationPhase.DOCUMENT_UPLOAD, IdentityVerificationStatus.VERIFICATION_PENDING))
            val advanced = VerificationStateProcessingData(ProcessingItem.DOCUMENT_VERIFICATION)
            store.recordDocumentScanProgress(advanced)
            assertNull(store.snapshot.documentScan)

            when (invalidate) {
                "reselect" -> assertTrue(store.selectScan(store.snapshot, VerificationScanProcess(listOf("ID_CARD"))))
                "restart" -> {
                    store.beginRestart("process")
                    store.endRestart("process")
                }
            }
            assertSame(advanced.takeIf { invalidate == "none" }, store.takeDocumentScanProgress(selection))
            store.takeCallbacks(poll)
        }
    }

    @Test
    fun reorderingRetrySidesKeepsSelectionUntilAnIdOrUploadStateChanges() {
        val poll = checkNotNull(store.joinPoll { })
        store.applyStatus(poll, response("process"))
        assertTrue(store.selectScan(store.snapshot, VerificationScanProcess(listOf("ID_CARD"))))

        val front = Document("front.jpg", "front", "ID_CARD", DocumentFileSide.FRONT, DocumentStatus.REJECTED, listOf("retry"))
        val back = Document("back.jpg", "back", "ID_CARD", DocumentFileSide.BACK, DocumentStatus.ACCEPTED, null)
        store.applyDocuments(poll, "process", listOf(front, back))
        val expected = store.snapshot
        val original = checkNotNull(expected.documentScan)

        val refresh = checkNotNull(store.refreshPoll())
        store.applyStatus(refresh, response("process"))
        store.applyDocuments(refresh, "process", listOf(back, front))
        assertSame(original, store.snapshot.documentScan)
        assertTrue(store.isCurrentScan(expected, original))

        val replacedBack = Document("back.jpg", "new-back", "ID_CARD", DocumentFileSide.BACK, DocumentStatus.ACCEPTED, null)
        store.applyDocuments(refresh, "process", listOf(replacedBack, front))
        val replacement = checkNotNull(store.snapshot.documentScan)
        assertFalse(store.isCurrentScan(expected, original))
        assertEquals("new-back", replacement.document?.originalDocumentIdFor(DocumentSide.BACK))

        val rejectedBack = Document("back.jpg", "new-back", "ID_CARD", DocumentFileSide.BACK, DocumentStatus.REJECTED, listOf("retry"))
        store.applyDocuments(refresh, "process", listOf(rejectedBack, front))
        assertFalse(store.isCurrentScan(store.snapshot, replacement))
    }

    @Test
    fun reselectingSameDocumentTypeInvalidatesTheOriginalSelection() {
        val poll = checkNotNull(store.joinPoll { })
        store.applyStatus(poll, response("process"))
        assertTrue(store.selectScan(store.snapshot, VerificationScanProcess(listOf("ID_CARD"))))
        val request = store.snapshot
        val original = checkNotNull(request.documentScan)
        assertTrue(store.isCurrentScan(request, original))

        assertTrue(store.selectScan(store.snapshot, VerificationScanProcess(listOf("ID_CARD"))))
        assertTrue(store.isCurrent(request))
        assertTrue(store.canPublishFailureState(request))
        assertFalse(store.isCurrentScan(request, original))
        assertFalse(store.isCurrentScan(store.snapshot, original))
    }

    private fun cachedFront(processId: String): String? =
        store.readScan(processId)?.documents?.single()?.originalDocumentIdFor(DocumentSide.FRONT)

    private fun scan(front: String) = VerificationScanProcess(listOf("ID_CARD")).apply {
        feed(listOf(document(front)))
    }

    private fun document(id: String) =
        Document("front.jpg", id, "ID_CARD", DocumentFileSide.FRONT, DocumentStatus.ACCEPTED, null)

    private fun response(
        id: String,
        phase: VerificationPhase? = VerificationPhase.DOCUMENT_UPLOAD,
        status: IdentityVerificationStatus = IdentityVerificationStatus.IN_PROGRESS,
    ) = VerificationStatusResponseData(id, "onboarding", null, status, phase, null)
}
