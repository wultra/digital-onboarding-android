/*
 * Copyright 2023 Wultra s.r.o.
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

package com.wultra.android.digitalonboarding

/** State which should be presented to the user */
enum class VerificationState {

    /** Show verification introduction screen */
    INTRO,
    /** Show document selection to the user */
    DOCUMENTS_TO_SCAN_SELECT,
    /**
     * User should scan documents. With an optional provider module, call
     * `scanDocument` or `scanDocumentVerify`; custom integrations can use the opt-in low-level APIs.
     */
    SCAN_DOCUMENT,
    /** The system is processing data */
    PROCESSING,
    /**
     * User should be presented with a presence check. With an optional provider module, call
     * `startPresenceCheck`; custom integrations can use the opt-in low-level APIs.
     */
    PRESENCE_CHECK,
    /** User should enter OTP */
    OTP,
    /**
     * Show "finish activation" with PIN prompt screen.
     *
     * The next step should be calling the `finishActivation` with user entered PIN.
     */
    ACTIVATION_FINISH,
    /** Verification failed and can be restarted */
    FAILED,
    /** Verification is canceled and user needs to start again with an activation */
    ENDSTATE,
    /** Verification was successfully ended */
    SUCCESS
}

abstract class VerificationStateData(
    /** State of the verification process */
    val state: VerificationState
)

class VerificationStateIntroData(
    /** If the user consent is required before scanning documents.
     *  For native platforms we are considering as mandatory by default.
     */
    val consentRequired: Boolean = true
): VerificationStateData(VerificationState.INTRO)
object VerificationStateDocumentsToScanSelectData: VerificationStateData(VerificationState.DOCUMENTS_TO_SCAN_SELECT)
object VerificationStatePresenceCheckData: VerificationStateData(VerificationState.PRESENCE_CHECK)
object VerificationStateActivationFinishData: VerificationStateData(VerificationState.ACTIVATION_FINISH)
object VerificationStateSuccessData: VerificationStateData(VerificationState.SUCCESS)
object VerificationStateFailedData: VerificationStateData(VerificationState.FAILED)

class VerificationStateScanDocumentData(
    /** Data for the `SCAN_DOCUMENT` state */
    val scanDocumentProcess: VerificationScanProcess
): VerificationStateData(VerificationState.SCAN_DOCUMENT)

class VerificationStateProcessingData(
    /** Reason for the `PROCESSING` state */
    val processingItem: ProcessingItem
): VerificationStateData(VerificationState.PROCESSING)

class VerificationStateOtpData(
    /** Remaining attempts for the `OTP` state */
    val remainingAttempts: Int?,
): VerificationStateData(VerificationState.OTP)

class VerificationStateEndstateData(
    /** Endstate reason for the `ENDSTATE` state. */
    val endstateReason: EndstateReason,
    /** Reject reason provided by server when `endstateReason` is `REJECTED`. */
    val rejectReason: String?
): VerificationStateData(VerificationState.ENDSTATE)

enum class ProcessingItem {
    /** Reason cannot be specified */
    OTHER,
    /** Documents are being uploaded to internal systems. */
    DOCUMENT_UPLOAD,
    /** Documents are being verified */
    DOCUMENT_VERIFICATION,
    /** Documents were accepted and we're waiting for a process change */
    DOCUMENT_ACCEPTED,
    /** Uploaded documents are being cross-checked for duplicate or conflicting identity data. */
    DOCUMENT_CROSS_VERIFICATION,
    /** Verifying presence of the user in front of the phone (selfie verification). */
    VERIFYING_PRESENCE,
    /** Waiting for onboarding approval, usually manual approval in a backoffice system. */
    ONBOARDING_APPROVAL,
    /** Client data provided are being verified by the system. */
    CLIENT_VERIFICATION,
    /** Client data were accepted and we're waiting for a process change */
    CLIENT_ACCEPTED;

    internal companion object {
        fun from(reason: VerificationStatusNextStep.StatusCheckReason): ProcessingItem {
            return when (reason) {
                VerificationStatusNextStep.StatusCheckReason.UNKNOWN -> OTHER
                VerificationStatusNextStep.StatusCheckReason.DOCUMENT_UPLOAD -> DOCUMENT_UPLOAD
                VerificationStatusNextStep.StatusCheckReason.DOCUMENT_VERIFICATION -> DOCUMENT_VERIFICATION
                VerificationStatusNextStep.StatusCheckReason.DOCUMENTS_ACCEPTED -> DOCUMENT_ACCEPTED
                VerificationStatusNextStep.StatusCheckReason.DOCUMENT_VERIFICATION_FINAL -> DOCUMENT_CROSS_VERIFICATION
                VerificationStatusNextStep.StatusCheckReason.CLIENT_VERIFICATION -> CLIENT_VERIFICATION
                VerificationStatusNextStep.StatusCheckReason.CLIENT_ACCEPTED -> CLIENT_ACCEPTED
                VerificationStatusNextStep.StatusCheckReason.VERIFYING_PRESENCE -> VERIFYING_PRESENCE
                VerificationStatusNextStep.StatusCheckReason.ONBOARDING_APPROVAL -> ONBOARDING_APPROVAL
            }
        }
    }
}

enum class EndstateReason {
    /** The verification was rejected */
    REJECTED,
    /** Limit of repeat tries was reached */
    LIMIT_REACHED,
    /** Other reason */
    OTHER
}
