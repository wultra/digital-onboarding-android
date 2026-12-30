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

import com.wultra.android.digitalonboarding.log.WDOLogger
import com.wultra.android.digitalonboarding.networking.model.Document
import com.wultra.android.digitalonboarding.networking.model.IdentityVerificationStatus
import com.wultra.android.digitalonboarding.networking.model.VerificationPhase
import com.wultra.android.digitalonboarding.networking.model.VerificationStatusResponseData

// Mutations and cache access are confined to the service's main-thread event queue.
internal class VerificationStateStore(
    private val read: (String) -> String?,
    private val write: (String, String?) -> Unit,
) {
    data class Process(
        val serverData: VerificationService.ProcessServerData,
        val consentRequired: Boolean,
        val status: IdentityVerificationStatus,
        val phase: VerificationPhase?,
    ) {
        val id: String get() = serverData.processId
    }

    data class Snapshot(
        val generation: Long = 0,
        val scanGeneration: Long = 0,
        val restartGeneration: Long = 0,
        val process: Process? = null,
        val activationGeneration: Long = 0,
        val presenceCheckAttempt: VerificationService.PresenceCheckAttempt? = null,
        val progressedPresenceCheck: ProgressedPresenceCheck? = null,
        val documentScan: VerificationService.DocumentScanSelection? = null,
        val progressedDocumentScan: ProgressedDocumentScan? = null,
    )

    data class ProgressedPresenceCheck(
        val attempt: VerificationService.PresenceCheckAttempt,
        val nextStep: VerificationStatusNextStep,
        val rejectReason: String?,
    )

    data class ProgressedDocumentScan(
        val selection: VerificationService.DocumentScanSelection,
        val state: VerificationStateData? = null,
    )

    class Poll(val revision: Long)

    data class ReVerificationRequest(val id: Long, val activationGeneration: Long)

    @Volatile
    var snapshot = Snapshot()
        private set

    private var poll: Poll? = null
    private var pollRevision = 0L
    private var reVerificationRequestId = 0L
    private val pendingRestarts = mutableMapOf<String, Int>()
    private val callbacks = mutableListOf<(VerificationStatusResult) -> Unit>()

    fun joinPoll(callback: (VerificationStatusResult) -> Unit): Poll? {
        callbacks.add(callback)
        if (poll != null) return null
        return Poll(++pollRevision).also { poll = it }
    }

    fun isCurrent(poll: Poll): Boolean = this.poll === poll

    fun isCurrent(expected: Snapshot): Boolean = snapshot.generation == expected.generation

    fun isCurrentScan(expected: Snapshot, selection: VerificationService.DocumentScanSelection? = null): Boolean {
        val current = snapshot
        return canPublishFailureState(current, expected) &&
            current.scanGeneration == expected.scanGeneration &&
            (selection == null || selection === current.documentScan)
    }

    fun canPublishFailureState(expected: Snapshot): Boolean = canPublishFailureState(snapshot, expected)

    fun refreshPoll(): Poll? {
        ++pollRevision
        if (poll != null) poll = Poll(pollRevision)
        return poll
    }

    fun refreshActivePoll(): Poll? = if (poll != null) refreshPoll() else null

    fun canPublishPollFailure(poll: Poll, expected: Snapshot): Boolean {
        val current = snapshot
        return poll.revision == pollRevision &&
            canPublishFailureState(current, expected) &&
            current.activationGeneration == expected.activationGeneration
    }

    private fun canPublishFailureState(current: Snapshot, expected: Snapshot): Boolean =
        current.generation == expected.generation && current.restartGeneration == expected.restartGeneration

    fun takeCallbacks(poll: Poll): List<(VerificationStatusResult) -> Unit> {
        if (!isCurrent(poll)) return emptyList()
        this.poll = null
        return callbacks.toList().also { callbacks.clear() }
    }

    fun takePendingCallbacks(): List<(VerificationStatusResult) -> Unit> =
        poll?.let(::takeCallbacks).orEmpty()

    fun applyStatus(poll: Poll, response: VerificationStatusResponseData): VerificationStatusNextStep? {
        if (!isCurrent(poll)) return null
        val nextStep = VerificationStatusNextStep.fromStatusResponse(response)
        val process = Process(
            VerificationService.ProcessServerData(response.processId, response.processType),
            response.consentRequired ?: true,
            response.status,
            response.phase,
        )
        val clearedScan = when (response.status) {
            IdentityVerificationStatus.FAILED,
            IdentityVerificationStatus.REJECTED,
            IdentityVerificationStatus.NOT_INITIALIZED,
            IdentityVerificationStatus.ACCEPTED -> clearScanIfPresent(process.id)
            else -> false
        }
        val previousProcess = snapshot.process
        val processChanged = previousProcess?.id != process.id
        val stateChanged = !processChanged &&
            (previousProcess.status != process.status || previousProcess.phase != process.phase)
        val generation = snapshot.generation + if (processChanged) 1 else 0
        val scanGeneration = snapshot.scanGeneration + if (processChanged || clearedScan) 1 else 0
        val restartGeneration = snapshot.restartGeneration + if (processChanged || clearedScan || stateChanged) 1 else 0
        val presenceCheckAttempt = if (nextStep.value == VerificationStatusNextStep.Value.PRESENCE_CHECK && process.id !in pendingRestarts) {
            val initializingPresence = previousProcess?.phase == VerificationPhase.PRESENCE_CHECK &&
                previousProcess.status == IdentityVerificationStatus.NOT_INITIALIZED &&
                process.status == IdentityVerificationStatus.IN_PROGRESS
            snapshot.presenceCheckAttempt?.takeUnless { processChanged || (stateChanged && !initializingPresence) }
                ?: VerificationService.PresenceCheckAttempt(process.id)
        } else {
            null
        }
        val progressedPresenceCheck = if (!processChanged && process.id !in pendingRestarts && response.isAfterPresenceCapture()) {
            (snapshot.presenceCheckAttempt ?: snapshot.progressedPresenceCheck?.attempt)?.let {
                ProgressedPresenceCheck(it, nextStep, response.rejectReason)
            }
        } else {
            null
        }
        val keepDocumentScan = nextStep.value == VerificationStatusNextStep.Value.DOCUMENT_SCAN &&
            !processChanged && !clearedScan && !stateChanged
        val progressedDocumentScan = if (!processChanged && process.id !in pendingRestarts && process.phase != null) {
            snapshot.progressedDocumentScan ?: snapshot.documentScan
                ?.takeIf { it.document != null && nextStep.value != VerificationStatusNextStep.Value.DOCUMENT_SCAN }
                ?.let(::ProgressedDocumentScan)
        } else {
            null
        }
        snapshot = snapshot.copy(
            generation = generation,
            scanGeneration = scanGeneration,
            restartGeneration = restartGeneration,
            process = process,
            presenceCheckAttempt = presenceCheckAttempt,
            progressedPresenceCheck = progressedPresenceCheck,
            documentScan = snapshot.documentScan.takeIf { keepDocumentScan },
            progressedDocumentScan = progressedDocumentScan,
        )
        return nextStep
    }

    fun beginRestart(processId: String) {
        pendingRestarts[processId] = (pendingRestarts[processId] ?: 0) + 1
        clearIntegrationEligibility()
    }

    fun endRestart(processId: String) {
        val remaining = checkNotNull(pendingRestarts[processId]) - 1
        if (remaining == 0) pendingRestarts.remove(processId) else pendingRestarts[processId] = remaining
    }

    fun beginReVerification(): ReVerificationRequest =
        ReVerificationRequest(++reVerificationRequestId, snapshot.activationGeneration)

    fun isCurrent(request: ReVerificationRequest): Boolean =
        request.id == reVerificationRequestId && isSameActivation(request)

    fun isSameActivation(request: ReVerificationRequest): Boolean = request.activationGeneration == snapshot.activationGeneration

    fun prepareReVerification(request: ReVerificationRequest, newProcessId: String): Boolean {
        if (!isCurrent(request)) return false
        if (snapshot.process?.id != newProcessId) {
            snapshot = snapshot.copy(
                generation = snapshot.generation + 1,
                scanGeneration = snapshot.scanGeneration + 1,
                restartGeneration = snapshot.restartGeneration + 1,
                process = null,
                presenceCheckAttempt = null,
                progressedPresenceCheck = null,
                documentScan = null,
                progressedDocumentScan = null,
            )
        } else {
            clearIntegrationEligibility()
        }
        return true
    }

    fun advance(
        expected: Snapshot,
        clearScan: Boolean = false,
        reset: Boolean = false,
        requireCurrentScan: Boolean = clearScan,
        nextStatus: IdentityVerificationStatus? = null,
        nextPhase: VerificationPhase? = null,
    ): Boolean {
        val current = if (requireCurrentScan) isCurrentScan(expected) else canPublishFailureState(expected)
        if (!current) return false
        val process = snapshot.process
        if (clearScan && process != null) writeScan(process.id, null)
        if (reset) {
            snapshot = Snapshot(
                generation = snapshot.generation + 1,
                scanGeneration = snapshot.scanGeneration + 1,
                restartGeneration = snapshot.restartGeneration + 1,
                activationGeneration = snapshot.activationGeneration + 1,
            )
        } else {
            val updatedProcess = if (process != null && (nextStatus != null || nextPhase != null)) {
                process.copy(
                    status = nextStatus ?: process.status,
                    phase = nextPhase ?: process.phase,
                )
            } else {
                process
            }
            val stateChanged = updatedProcess != process
            if (clearScan || stateChanged) {
                snapshot = snapshot.copy(
                    scanGeneration = snapshot.scanGeneration + if (clearScan) 1 else 0,
                    restartGeneration = snapshot.restartGeneration + 1,
                    process = updatedProcess,
                    presenceCheckAttempt = null,
                    progressedPresenceCheck = null,
                    documentScan = null,
                    progressedDocumentScan = null,
                )
            } else {
                clearIntegrationEligibility()
            }
        }
        return true
    }

    private fun clearPresenceEligibility() {
        if (snapshot.presenceCheckAttempt != null || snapshot.progressedPresenceCheck != null) {
            snapshot = snapshot.copy(presenceCheckAttempt = null, progressedPresenceCheck = null)
        }
    }

    fun clearIntegrationEligibility() {
        if (snapshot.presenceCheckAttempt != null || snapshot.progressedPresenceCheck != null ||
            snapshot.documentScan != null || snapshot.progressedDocumentScan != null
        ) {
            snapshot = snapshot.copy(
                presenceCheckAttempt = null,
                progressedPresenceCheck = null,
                documentScan = null,
                progressedDocumentScan = null,
            )
        }
    }

    fun completePresenceCheck(attempt: VerificationService.PresenceCheckAttempt): Boolean {
        if (snapshot.presenceCheckAttempt !== attempt) return false
        clearIntegrationEligibility()
        return true
    }

    fun takeProgressedPresenceCheck(attempt: VerificationService.PresenceCheckAttempt): ProgressedPresenceCheck? {
        val progression = snapshot.progressedPresenceCheck?.takeIf { it.attempt === attempt } ?: return null
        clearPresenceEligibility()
        return progression
    }

    private fun VerificationStatusResponseData.isAfterPresenceCapture(): Boolean = when (phase) {
        VerificationPhase.PRESENCE_CHECK ->
            status == IdentityVerificationStatus.VERIFICATION_PENDING ||
                status == IdentityVerificationStatus.FAILED || status == IdentityVerificationStatus.REJECTED
        VerificationPhase.DOCUMENT_VERIFICATION_FINAL,
        VerificationPhase.OTP_VERIFICATION,
        VerificationPhase.ONBOARDING_APPROVAL,
        VerificationPhase.ACTIVATION_FINISH,
        VerificationPhase.COMPLETED -> true
        else -> false
    }

    fun retireProcess(expected: Snapshot): Boolean {
        val expectedProcessId = expected.process?.id ?: return false
        val current = snapshot
        if (current.activationGeneration != expected.activationGeneration || current.process?.id != expectedProcessId) return false
        return advance(current, clearScan = true, reset = true)
    }

    fun retireActivation(expected: Snapshot): Boolean {
        val current = snapshot
        if (current.activationGeneration != expected.activationGeneration) return false
        return advance(current, clearScan = true, reset = true)
    }

    fun selectScan(expected: Snapshot, process: VerificationScanProcess): Boolean {
        if (!isCurrentScan(expected)) return false
        val processId = expected.process?.id ?: return false
        writeScan(processId, process)
        val selection = if (isDocumentScanEligible(snapshot.process)) {
            VerificationService.DocumentScanSelection(processId, process.nextDocumentToScan())
        } else {
            null
        }
        snapshot = snapshot.copy(
            scanGeneration = snapshot.scanGeneration + 1,
            documentScan = selection,
            progressedDocumentScan = null,
        )
        return true
    }

    fun applyDocuments(poll: Poll, processId: String, documents: List<Document>): VerificationStateData? {
        if (!isCurrent(poll) || snapshot.process?.id != processId) return null
        val cached = readScan(processId)
        if (cached == null) {
            snapshot = snapshot.copy(documentScan = null, progressedDocumentScan = null)
            if (documents.isEmpty()) return VerificationStateDocumentsToScanSelectData
            WDOLogger.w("Unexpected document state - configuration/cache error.")
            return VerificationStateFailedData
        }
        cached.feed(documents)
        writeScan(processId, cached)
        val state = when {
            documents.any { it.action() == DocumentAction.ERROR || !it.errors.isNullOrEmpty() } ->
                VerificationStateScanDocumentData(cached)
            documents.isNotEmpty() && documents.all { it.action() == DocumentAction.PROCEED } -> {
                if (cached.nextDocumentToScan() != null) {
                    VerificationStateScanDocumentData(cached)
                } else {
                    VerificationStateProcessingData(ProcessingItem.DOCUMENT_VERIFICATION)
                }
            }
            documents.any { it.action() == DocumentAction.WAIT } ->
                VerificationStateProcessingData(ProcessingItem.DOCUMENT_VERIFICATION)
            documents.isEmpty() -> VerificationStateScanDocumentData(cached)
            else -> {
                WDOLogger.w("Unexpected document state - configuration error.")
                VerificationStateFailedData
            }
        }
        val selection = if (state is VerificationStateScanDocumentData && isDocumentScanEligible(snapshot.process)) {
            val document = cached.nextDocumentToScan()
            val previous = snapshot.documentScan
            if (previous != null && previous.processId == processId &&
                previous.document?.type == document?.type &&
                previous.document?.sides?.groupingBy { it }?.eachCount() == document?.sides?.groupingBy { it }?.eachCount()
            ) {
                previous
            } else {
                VerificationService.DocumentScanSelection(processId, document)
            }
        } else {
            null
        }
        val previous = snapshot.documentScan
        val progressed = snapshot.progressedDocumentScan ?: previous
            ?.takeIf { it !== selection && documents.any { doc -> doc.type == it.document?.type && doc.action() != DocumentAction.ERROR } }
            ?.let(::ProgressedDocumentScan)
        snapshot = snapshot.copy(documentScan = selection, progressedDocumentScan = progressed)
        return state
    }

    fun recordDocumentScanProgress(state: VerificationStateData) {
        val progressed = snapshot.progressedDocumentScan ?: return
        snapshot = snapshot.copy(progressedDocumentScan = progressed.copy(state = state))
    }

    fun beginDocumentScanUpload() {
        if (snapshot.progressedDocumentScan != null) snapshot = snapshot.copy(progressedDocumentScan = null)
    }

    fun takeDocumentScanProgress(selection: VerificationService.DocumentScanSelection): VerificationStateData? {
        val progressed = snapshot.progressedDocumentScan?.takeIf { it.selection === selection } ?: return null
        val state = progressed.state ?: return null
        snapshot = snapshot.copy(progressedDocumentScan = null)
        return state
    }

    private fun isDocumentScanEligible(process: Process?): Boolean =
        process != null && process.id !in pendingRestarts &&
            process.phase == VerificationPhase.DOCUMENT_UPLOAD && process.status == IdentityVerificationStatus.IN_PROGRESS

    fun readScan(processId: String): VerificationScanProcess? {
        val cacheData = read("wdocp_$processId") ?: return null
        return runCatching { VerificationScanProcess(cacheData) }
            .onFailure { WDOLogger.e("Failed to decode scan process cache: $it") }
            .getOrNull()
    }

    fun writeScan(processId: String, process: VerificationScanProcess?) {
        write("wdocp_$processId", process?.dataForCache())
    }

    private fun clearScanIfPresent(processId: String): Boolean {
        if (read("wdocp_$processId") == null) return false
        writeScan(processId, null)
        return true
    }
}
