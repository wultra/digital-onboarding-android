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

@file:Suppress("unused")

package com.wultra.android.digitalonboarding

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.annotation.MainThread
import com.wultra.android.digitalonboarding.VerificationStatusNextStep.Value
import com.wultra.android.digitalonboarding.log.WDOLogger
import com.wultra.android.digitalonboarding.networking.model.ConsentApproveResponse
import com.wultra.android.digitalonboarding.networking.model.ConsentTextResponse
import com.wultra.android.digitalonboarding.networking.CustomerOnboardingApi
import com.wultra.android.digitalonboarding.networking.CustomerVerificationApi
import com.wultra.android.digitalonboarding.networking.model.Document
import com.wultra.android.digitalonboarding.networking.model.DocumentStatus
import com.wultra.android.digitalonboarding.networking.model.DefaultReVerificationData
import com.wultra.android.digitalonboarding.networking.model.DocumentSubmitResponse
import com.wultra.android.digitalonboarding.networking.model.DocumentsStatusResponse
import com.wultra.android.digitalonboarding.networking.model.FinishActivationResponse
import com.wultra.android.digitalonboarding.networking.model.IdentityVerificationStatus
import com.wultra.android.digitalonboarding.networking.model.PresenceCheckResponse
import com.wultra.android.digitalonboarding.networking.model.ResendOtpResponse
import com.wultra.android.digitalonboarding.networking.model.SDKInitResponse
import com.wultra.android.digitalonboarding.networking.model.StartOnboardingResponse
import com.wultra.android.digitalonboarding.networking.model.VerificationPhase
import com.wultra.android.digitalonboarding.networking.model.VerificationStatusResponse
import com.wultra.android.digitalonboarding.networking.model.VerifyOtpResponse
import com.wultra.android.powerauth.networking.IApiCallResponseListener
import com.wultra.android.powerauth.networking.data.StatusResponse
import com.wultra.android.powerauth.networking.error.ApiError
import com.wultra.android.powerauth.networking.error.ApiErrorCode
import io.getlime.security.powerauth.sdk.PowerAuthActivationStatus
import io.getlime.security.powerauth.core.Password
import io.getlime.security.powerauth.networking.response.CreateActivationResult
import io.getlime.security.powerauth.networking.response.IActivationStatusListener
import io.getlime.security.powerauth.networking.response.IBeginPasswordChangeListener
import io.getlime.security.powerauth.networking.response.ICreateActivationListener
import io.getlime.security.powerauth.networking.response.IPersistActivationListener
import io.getlime.security.powerauth.sdk.PowerAuthActivation
import io.getlime.security.powerauth.sdk.PowerAuthActivationState
import io.getlime.security.powerauth.sdk.PowerAuthPasswordChangeData
import io.getlime.security.powerauth.sdk.PowerAuthSDK
import okhttp3.OkHttpClient
import java.util.concurrent.ForkJoinPool
import java.util.concurrent.atomic.AtomicBoolean

typealias VerificationResult = WDOResult<VerificationService.Success, VerificationService.Fail>
typealias VerificationStatusResult = WDOResult<VerificationService.StatusResult, VerificationService.Fail>

/**
 * User response for the consent.
 */
enum class ConsentResponse {
    /** User approved the consent. */
    APPROVED,
    /** User declined the consent. */
    DECLINED,
    /** Consent is not required. */
    NOT_REQUIRED
}

/**
 * Digital Onboarding Verification Service
 *
 * @property appContext Application context
 * @property powerAuthSDK Configured PowerAuthSDK instance. This instance needs to be with valid activation, otherwise you'll get errors.
 * @constructor Creates the instance
 *
 * @param identityServerUrl Base URL for service requests. Usually ending with `enrollment-onboarding-server`.
 * @param okHttpClient HTTP client for server communication.
 */
class VerificationService(
    internal val identityServerUrl: String,
    okHttpClient: OkHttpClient,
    private val appContext: Context,
    private val powerAuthSDK: PowerAuthSDK
) {
    /**
     * Accept language for the outgoing requests headers.
     * The default value is "en".
     *
     * Standard RFC "Accept-Language" https://tools.ietf.org/html/rfc7231#section-5.3.5
     * Response texts are based on this setting. For example, when "de" is set,
     * the server will return error texts and other in German (if available).
     */
    var acceptLanguage: String
        set(value) { api.acceptLanguage = value }
        get() { return api.acceptLanguage }

    /** Listener that will be notified about PowerAuth and Activation changes */
    @Volatile
    var listener: VerificationServiceListener? = null

    /** PRIVATE PROPERTIES & CLASSES */

    private val integrationInProgress = AtomicBoolean(false)
    internal val processId: String?
        get() = stateStore.snapshot.process?.id

    /** Application context for optional integration modules. */
    @WDOCustomIntegrationApi
    val integrationAppContext: Context
        get() = appContext.applicationContext

    /** Opaque handle for a presence-check attempt, scoped to this service. */
    class PresenceCheckAttempt internal constructor(internal val processId: String)

    /** The currently eligible attempt, or null until the server reports `PRESENCE_CHECK`. */
    @WDOCustomIntegrationApi
    fun integrationPresenceCheckAttempt(): PresenceCheckAttempt? = stateStore.snapshot.presenceCheckAttempt

    /** Capture the current selection and pass the same instance to the scoped scanning APIs. */
    @WDOCustomIntegrationApi
    fun integrationDocumentScanSnapshot(): DocumentScanSelection? = stateStore.snapshot.documentScan

    /** The process and next pending document at the start of a scan. */
    class DocumentScanSelection(val processId: String, val document: ScannedDocument?)

    /** Acquire the exclusive guard shared by optional integration modules. */
    @WDOCustomIntegrationApi
    fun tryAcquireIntegration(): Boolean = integrationInProgress.compareAndSet(false, true)

    /** Release the exclusive guard acquired by this service. */
    @WDOCustomIntegrationApi
    fun releaseIntegration() {
        check(integrationInProgress.compareAndSet(true, false)) { "No integration is in progress." }
    }

    internal val api = CustomerVerificationApi(identityServerUrl, okHttpClient, powerAuthSDK, appContext)
    private val onboardingApi = CustomerOnboardingApi(identityServerUrl, okHttpClient, powerAuthSDK, appContext)
    private val storage = Storage(appContext, "wdo-verif-encrypted")
    private val stateStore = VerificationStateStore(storage::getValue, storage::setValue)
    private val stateEvents = Handler(Looper.getMainLooper())

    /**
     * Type of the process.
     *
     * The value is available after a successful status call.
     */
    fun processType(): String? {
        return stateStore.snapshot.process?.serverData?.processType
    }

    /**
     * Status of the verification. Overlapping calls share the same refresh.
     *
     * @param callback Callback with the result.
     */
    fun status(callback: (VerificationStatusResult) -> Unit) {
        stateEvents.post { stateStore.joinPoll(callback)?.let(::fetchStatus) }
    }

    private fun fetchStatus(poll: VerificationStateStore.Poll) {
        api.getStatus(object: IApiCallResponseListener<VerificationStatusResponse> {
            override fun onSuccess(result: VerificationStatusResponse) {
                stateEvents.post { handleStatus(poll, result) }
            }

            override fun onFailure(error: ApiError) {
                WDOLogger.e("Status failed : ${error.e}")
                stateEvents.post { failPoll(poll, error) }
            }
        })
    }

    private fun handleStatus(poll: VerificationStateStore.Poll, result: VerificationStatusResponse) {
        val processId = result.responseObject.processId
        val nextStep = try {
            stateStore.applyStatus(poll, result.responseObject) ?: return
        } catch (error: NotImplementedError) {
            WDOLogger.e("Cannot resolve verification status: ${error.message}")
            finishPoll(poll, WDOResult.failure(Fail(ApiError(error))))
            return
        }

        val response = result.responseObject
        val serverData = ProcessServerData(processId, response.processType)
        WDOLogger.i("Response status: ${response.status.name}:${response.phase?.name}. NextStep: ${nextStep.value.name}")
        if (nextStep.value == Value.DOCUMENT_SCAN) {
            api.documentsStatus(
                processId,
                object : IApiCallResponseListener<DocumentsStatusResponse> {
                    override fun onSuccess(result: DocumentsStatusResponse) {
                        stateEvents.post {
                            val state = stateStore.applyDocuments(poll, processId, result.responseObject.documents)
                                ?: return@post
                            finishPoll(poll, WDOResult.success(StatusResult(state, serverData)))
                        }
                    }

                    override fun onFailure(error: ApiError) {
                        WDOLogger.e("Document status failed : ${error.e}")
                        stateEvents.post { failPoll(poll, error) }
                    }
                }
            )
            return
        }
        val state = stateFromStatus(nextStep, response.rejectReason)
        finishPoll(poll, WDOResult.success(StatusResult(state, serverData)))
    }

    private fun stateFromStatus(nextStep: VerificationStatusNextStep, rejectReason: String?): VerificationStateData =
        when (nextStep.value) {
            Value.INTRO -> VerificationStateIntroData(nextStep.consentRequired)
            Value.DOCUMENT_SCAN -> error("Document scan state requires document status.")
            Value.PRESENCE_CHECK -> VerificationStatePresenceCheckData
            Value.STATUS_CHECK -> VerificationStateProcessingData(
                ProcessingItem.from(nextStep.statusCheckReason ?: VerificationStatusNextStep.StatusCheckReason.UNKNOWN)
            )
            Value.OTP -> VerificationStateOtpData(remainingAttempts = null)
            Value.ACTIVATION_FINISH -> VerificationStateActivationFinishData
            Value.FAILED -> VerificationStateFailedData
            Value.REJECTED -> VerificationStateEndstateData(EndstateReason.REJECTED, rejectReason)
            Value.SUCCESS -> VerificationStateSuccessData
        }

    /**
     * Starts a Re-KYC (re-verification) process for an already active PowerAuth instance.
     *
     * This automatically fetches the verification status after a successful start, same as `status()` would,
     * so the returned result can be used directly to display the next state (usually `INTRO`).
     *
     * @param T Type that represents the custom additional data payload.
     * @param additionalData Custom additional data object passed to the server together with the Re-KYC start
     *                        request (analogous to `credentials` in `ActivationService.start`).
     * @param processType The process type identification. If not specified, the default process type will be used.
     * @param callback Callback with the verification status result.
     */
    fun <T> startReVerification(additionalData: T, processType: String? = null, callback: (VerificationStatusResult) -> Unit) {
        stateEvents.post { requestReVerification(additionalData, processType, callback) }
    }

    private fun <T> requestReVerification(additionalData: T, processType: String?, callback: (VerificationStatusResult) -> Unit) {
        val request = stateStore.beginReVerification()
        val expected = stateStore.snapshot
        WDOLogger.d("Starting re-verification, processType: ${processType ?: "default"}")
        api.startReVerification(
            additionalData,
            processType,
            object : IApiCallResponseListener<StartOnboardingResponse> {
                override fun onSuccess(result: StartOnboardingResponse) {
                    WDOLogger.i("Re-verification started successfully.")
                    WDOLogger.d(" - processId: ${result.responseObject.processId}")
                    stateEvents.post {
                        when {
                            !stateStore.isSameActivation(request) -> {
                                WDOLogger.w("Ignoring re-verification start after verification was reset.")
                                callback(WDOResult.failure(Fail(ApiError(ActivationMissingStatusException))))
                            }
                            stateStore.prepareReVerification(request, result.responseObject.processId) -> refreshStatus(callback)
                            else -> stateStore.joinPoll(callback)?.let(::fetchStatus)
                        }
                    }
                }
                override fun onFailure(error: ApiError) {
                    WDOLogger.e("Re-verification start failed : ${error.e}")
                    stateEvents.post { failReVerification(request, expected, error, callback) }
                }
            }
        )
    }

    /**
     * Starts a Re-KYC (re-verification) process for an already active PowerAuth instance, using a default
     * additional data payload (`{ "source": "re-verification" }`).
     *
     * @param processType The process type identification. If not specified, the default process type will be used.
     * @param callback Callback with the verification status result.
     */
    fun startReVerification(processType: String? = null, callback: (VerificationStatusResult) -> Unit) {
        startReVerification(DefaultReVerificationData(), processType, callback)
    }

    /**
     * Returns consent text for the user to approve.
     *
     * @param callback Callback with the result.
     */
    fun getConsent(callback: (WDOResult<String, Fail>) -> Unit) {
        val processId = guardProcessId(callback, stateStore.snapshot) ?: return
        api.getConsentText(
            processId,
            object : IApiCallResponseListener<ConsentTextResponse> {
                override fun onSuccess(result: ConsentTextResponse) {
                    WDOLogger.i("getConsent success")
                    callback(WDOResult.success(result.responseObject.consentText))
                }

                override fun onFailure(error: ApiError) {
                    WDOLogger.e("getConsent failed : ${error.e}")
                    callback(WDOResult.failure(Fail(reason = error)))
                }
            },
        )
    }

    /**
     * Starts the verification process with the user's consent.
     *
     * @param consentApprovedByUser User response for the consent.
     * @param callback Callback with the result.
     */
    fun start(consentApprovedByUser: ConsentResponse, callback: (VerificationResult) -> Unit) {
        val expected = stateStore.snapshot
        val processId = guardProcessId(callback, expected) ?: return

        when (consentApprovedByUser) {
            ConsentResponse.APPROVED -> {
                WDOLogger.i("User approved consent - resolving on the server")
                api.resolveConsent(
                    processId,
                    true,
                    object : IApiCallResponseListener<ConsentApproveResponse> {
                        override fun onSuccess(result: ConsentApproveResponse) {
                            WDOLogger.i("Consent granted - starting the verification process.")
                            startProcess(expected, processId, callback)
                        }
                        override fun onFailure(error: ApiError) {
                            WDOLogger.e("Consent approve failed : ${error.e}")
                            markCompleted(error, callback, expected)
                        }
                    },
                )
            }
            ConsentResponse.DECLINED -> {
                WDOLogger.i("User declined consent - returning to intro state")
                api.resolveConsent(
                    processId,
                    false,
                    object : IApiCallResponseListener<ConsentApproveResponse> {
                        override fun onSuccess(result: ConsentApproveResponse) {
                            WDOLogger.i("Consent declined success.")
                            completeTransition(expected, VerificationStateIntroData(expected.process?.consentRequired ?: true), callback)
                        }
                        override fun onFailure(error: ApiError) {
                            WDOLogger.e("Consent decline failed : ${error.e}")
                            markCompleted(error, callback, expected)
                        }
                    },
                )
            }
            ConsentResponse.NOT_REQUIRED -> {
                WDOLogger.i("Consent not required - start verification process immediately")
                startProcess(expected, processId, callback)
            }
        }
    }

    /**
     * Returns a token for the document scanning SDK, when needed.
     *
     * @param challenge SDK generated challenge for the server
     * @param callback Callback with the token for the SDK.
     */
    @WDOCustomIntegrationApi
    fun documentsInitSDK(challenge: String, callback: (WDOResult<String, Fail>) -> Unit) {

        val expected = stateStore.snapshot
        val processId = guardProcessId(callback, expected) ?: return
        initDocumentSDK(expected, processId, challenge, callback)
    }

    /** Initialize the document SDK for the selection captured by an integration. */
    @WDOCustomIntegrationApi
    fun documentsInitSDKForSelection(selection: DocumentScanSelection, challenge: String, callback: (WDOResult<String, Fail>) -> Unit) {
        stateEvents.post {
            val expected = stateStore.snapshot
            if (guardDocumentScanSelection(expected, selection, callback)) {
                initDocumentSDK(expected, selection.processId, challenge, callback, selection)
            }
        }
    }

    private fun initDocumentSDK(
        expected: VerificationStateStore.Snapshot,
        processId: String,
        challenge: String,
        callback: (WDOResult<String, Fail>) -> Unit,
        selection: DocumentScanSelection? = null,
    ) {
        api.initScanSDK(
            processId,
            challenge,
            object : IApiCallResponseListener<SDKInitResponse> {
                override fun onSuccess(result: SDKInitResponse) {
                    WDOLogger.i("documentsInitSDK success")
                    markCompleted(result.responseObject.attributes.responseToken, callback)
                }

                override fun onFailure(error: ApiError) {
                    WDOLogger.e("documentsInitSDK failed : ${error.e}")
                    markCompleted(error, callback, expected, selection = selection)
                }
            },
        )
    }

    /**
     * Set document types to scan
     *
     * @param types Types of documents to scan.
     * @param callback Callback with the result.
     */
    fun documentsSetSelectedTypes(types: List<DocumentType>, callback: (VerificationResult) -> Unit) {
        val expected = stateStore.snapshot
        guardProcessId(callback, expected) ?: return
        stateEvents.post {
            val process = VerificationScanProcess(types)
            if (!stateStore.selectScan(expected, process)) {
                WDOLogger.w("Cannot select documents for a previous verification process.")
                callback(WDOResult.failure(Fail(ApiError(ActivationMissingStatusException))))
                return@post
            }
            WDOLogger.i("Setting documents to scan: ${types.joinToString(",") { it }}")
            stateStore.refreshActivePoll()?.let(::fetchStatus)
            markCompleted(VerificationStateScanDocumentData(process), callback)
        }
    }

    /**
     * Upload document files to the server.
     *
     * @param files Document files.
     * @param progressCallback Upload progress callback. (Not working at the moment)
     * @param callback Callback with the result.
     */
    @WDOCustomIntegrationApi
    fun documentsSubmit(files: List<DocumentFile>, progressCallback: (Double) -> Unit, callback: (VerificationResult) -> Unit) {
        val expected = stateStore.snapshot
        val processId = guardProcessId(callback, expected) ?: return
        enqueueDocumentSubmission(expected, processId, files, callback)
    }

    /** Submit scanned documents for the selection captured by an integration. */
    @WDOCustomIntegrationApi
    fun documentsSubmitForSelection(selection: DocumentScanSelection, files: List<DocumentFile>, progressCallback: (Double) -> Unit, callback: (VerificationResult) -> Unit) {
        val expected = stateStore.snapshot
        if (!guardDocumentScanSelection(expected, selection, callback)) return
        enqueueDocumentSubmission(expected, selection.processId, files, callback, selection)
    }

    private fun <T> guardDocumentScanSelection(expected: VerificationStateStore.Snapshot, selection: DocumentScanSelection, callback: (WDOResult<T, Fail>) -> Unit): Boolean {
        if (selection.document != null && expected.documentScan === selection) return true
        WDOLogger.w("Ignoring a document scan for a selection that is no longer eligible.")
        callback(WDOResult.failure(Fail(ApiError(ActivationMissingStatusException))))
        return false
    }

    private fun enqueueDocumentSubmission(
        expected: VerificationStateStore.Snapshot,
        processId: String,
        files: List<DocumentFile>,
        callback: (VerificationResult) -> Unit,
        selection: DocumentScanSelection? = null,
    ) {
        val selectedFiles = files.map { file ->
            DocumentFile(
                data = file.data.copyOf(),
                dataSignature = file.dataSignature,
                type = file.type,
                side = file.side,
                originalDocumentId = file.originalDocumentId,
            )
        }
        stateEvents.post {
            if (!stateStore.isCurrentScan(expected, selection)) {
                WDOLogger.w("Cannot submit documents for a previous process or selection.")
                callback(WDOResult.failure(Fail(ApiError(ActivationMissingStatusException))))
            } else {
                submitDocuments(expected, processId, selectedFiles, callback, selection)
            }
        }
    }

    private fun submitDocuments(
        expected: VerificationStateStore.Snapshot,
        processId: String,
        files: List<DocumentFile>,
        callback: (VerificationResult) -> Unit,
        selection: DocumentScanSelection?,
    ) {
        val resolvedFiles = stateStore.readScan(processId)?.let { cached ->
            files.map { file ->
                if (file.originalDocumentId != null) {
                    file // if the file already has originalDocumentId, we can use it as is
                } else {
                    val serverId = cached.documents
                        .firstOrNull { it.type == file.type }
                        ?.originalDocumentIdFor(file.side)

                    // In this case, the originalDocumentId is not available in the file object, but we can find it in the cached process
                    // by matching the document type and side.
                    // This allows us to reuse the scanned document without forcing the user to scan it again.
                    if (serverId != null) {
                        WDOLogger.d("Document ${file.type} is missing originalDocumentId, using cached ID $serverId.")
                        DocumentFile(
                            data = file.data,
                            dataSignature = file.dataSignature,
                            type = file.type,
                            side = file.side,
                            originalDocumentId = serverId,
                        )
                    } else {
                        // The file is not cached, we have to upload it as a new
                        file
                    }
                }
            }
        } ?: files

        ForkJoinPool.commonPool().execute {
            val requestData = try {
                DocumentPayloadBuilder.build(processId, resolvedFiles)
            } catch (error: Throwable) {
                WDOLogger.e("Failed to create document payload: ${error.message}")
                markCompleted(ApiError(error), callback, expected, selection = selection)
                return@execute
            }
            stateEvents.post {
                if (!stateStore.isCurrentScan(expected, selection)) {
                    WDOLogger.w("Cannot submit encoded documents for a previous process or selection.")
                    callback(WDOResult.failure(Fail(ApiError(ActivationMissingStatusException))))
                    return@post
                }
                try {
                    if (selection != null) stateStore.beginDocumentScanUpload()
                    api.submitDocuments(
                        requestData,
                        object : IApiCallResponseListener<DocumentSubmitResponse> {
                            override fun onSuccess(result: DocumentSubmitResponse) {
                                WDOLogger.i("document submitted")
                                completeTransition(
                                    expected,
                                    VerificationStateProcessingData(ProcessingItem.DOCUMENT_UPLOAD),
                                    callback,
                                    requireCurrentScan = true,
                                    selection = selection,
                                )
                            }

                            override fun onFailure(error: ApiError) {
                                WDOLogger.e("documentsSubmit failed : ${error.e}")
                                markCompleted(error, callback, expected, selection = selection)
                            }
                        }
                    )
                } catch (error: Exception) {
                    WDOLogger.e("Failed to submit documents: ${error.message}")
                    markCompleted(ApiError(error), callback, expected, selection = selection)
                }
            }
        }
    }

    /**
     * Starts presence check. This returns attributes that are needed to start presence check SDK.
     *
     * @param callback Callback with the result.
     */
    @WDOCustomIntegrationApi
    fun presenceCheckInit(callback: (WDOResult<Map<String, Any>, Fail>) -> Unit) {

        val expected = stateStore.snapshot
        val processId = guardProcessId(callback, expected) ?: return
        initPresenceCheck(expected, processId, callback)
    }

    /** Initialize presence checking for the attempt captured by an integration. */
    @MainThread
    @WDOCustomIntegrationApi
    fun presenceCheckInitForAttempt(attempt: PresenceCheckAttempt, callback: (WDOResult<Map<String, Any>, Fail>) -> Unit) {
        val expected = stateStore.snapshot
        if (!guardPresenceCheckAttempt(expected, attempt, callback)) return
        initPresenceCheck(expected, attempt.processId, callback, attempt)
    }

    private fun initPresenceCheck(
        expected: VerificationStateStore.Snapshot,
        processId: String,
        callback: (WDOResult<Map<String, Any>, Fail>) -> Unit,
        attempt: PresenceCheckAttempt? = null,
    ) {
        api.presenceCheckInit(
            processId,
            object : IApiCallResponseListener<PresenceCheckResponse> {
                override fun onSuccess(result: PresenceCheckResponse) {
                    WDOLogger.i("presenceCheckInit success")
                    markCompleted(result.responseObject.attributes, callback)
                }

                override fun onFailure(error: ApiError) {
                    WDOLogger.e("presenceCheckInit failed : ${error.e}")
                    markCompleted(error, callback, expected, attempt)
                }
            }
        )
    }

    /**
     * Marks that presence check was performed.
     *
     * @param callback Callback with the result.
     */
    @WDOCustomIntegrationApi
    fun presenceCheckSubmit(callback: (VerificationResult) -> Unit) {

        val expected = stateStore.snapshot
        val processId = guardProcessId(callback, expected) ?: return
        submitPresenceCheck(expected, processId, callback)
    }

    /** Submit presence checking for the attempt captured by an integration. */
    @MainThread
    @WDOCustomIntegrationApi
    fun presenceCheckSubmitForAttempt(attempt: PresenceCheckAttempt, callback: (VerificationResult) -> Unit) {
        val expected = stateStore.snapshot
        if (!guardPresenceCheckAttempt(expected, attempt, callback)) return
        submitPresenceCheck(expected, attempt.processId, callback, attempt)
    }

    private fun submitPresenceCheck(
        expected: VerificationStateStore.Snapshot,
        processId: String,
        callback: (VerificationResult) -> Unit,
        attempt: PresenceCheckAttempt? = null,
    ) {
        api.presenceCheckSubmit(
            processId,
            object : IApiCallResponseListener<StatusResponse> {
                override fun onSuccess(result: StatusResponse) {
                    WDOLogger.i("presenceCheckSubmit success")
                    val state = VerificationStateProcessingData(ProcessingItem.VERIFYING_PRESENCE)
                    if (attempt == null) {
                        completeTransition(expected, state, callback)
                    } else {
                        stateEvents.post {
                            if (stateStore.completePresenceCheck(attempt)) {
                                stateStore.refreshPoll()?.let(::fetchStatus)
                                markCompleted(state, callback)
                            } else {
                                val progression = stateStore.takeProgressedPresenceCheck(attempt)
                                if (progression != null) {
                                    val currentState = stateFromStatus(progression.nextStep, progression.rejectReason)
                                    markCompleted(Success(currentState), callback)
                                    return@post
                                }
                                rejectStalePresenceCheck(callback)
                            }
                        }
                    }
                }

                override fun onFailure(error: ApiError) {
                    WDOLogger.e("presenceCheckSubmit failed : ${error.e}")
                    markCompleted(error, callback, expected, attempt)
                }
            }
        )
    }

    private fun <T> guardPresenceCheckAttempt(expected: VerificationStateStore.Snapshot, attempt: PresenceCheckAttempt, callback: (WDOResult<T, Fail>) -> Unit): Boolean {
        if (expected.presenceCheckAttempt === attempt) return true
        rejectStalePresenceCheck(callback)
        return false
    }

    private fun <T> rejectStalePresenceCheck(callback: (WDOResult<T, Fail>) -> Unit) {
        WDOLogger.w("Ignoring a presence check from an attempt that is no longer current.")
        callback(WDOResult.failure(Fail(ApiError(ActivationMissingStatusException))))
    }

    /**
     * Restarts verification. When successfully called, an intro screen should be presented.
     *
     * @param callback Callback with the result.
     */
    fun restartVerification(callback: (VerificationResult) -> Unit) {
        val expected = stateStore.snapshot
        val processId = guardProcessId(callback, expected) ?: return
        if (Looper.myLooper() == stateEvents.looper) {
            restartVerification(expected, processId, callback)
        } else {
            stateEvents.post { restartVerification(expected, processId, callback) }
        }
    }

    private fun restartVerification(expected: VerificationStateStore.Snapshot, processId: String, callback: (VerificationResult) -> Unit) {
        if (!stateStore.isCurrent(expected)) {
            WDOLogger.w("Ignoring restart for a previous verification process.")
            callback(WDOResult.failure(Fail(ApiError(ActivationMissingStatusException))))
            return
        }
        stateStore.beginRestart(processId)
        var dispatched = false
        try {
            api.cleanup(
                processId,
                object : IApiCallResponseListener<StatusResponse> {
                    override fun onSuccess(result: StatusResponse) {
                        WDOLogger.i("restartVerification success")
                        stateEvents.post {
                            stateStore.endRestart(processId)
                            if (stateStore.advance(expected, clearScan = true) || stateStore.isCurrent(expected)) {
                                refreshStatus { result ->
                                    result.onSuccess { callback(WDOResult.success(Success(it.state))) }
                                        .onFailure { callback(WDOResult.failure(it)) }
                                }
                            } else {
                                WDOLogger.w("Ignoring restart completion for a previous verification process.")
                                callback(WDOResult.failure(Fail(ApiError(ActivationMissingStatusException))))
                            }
                        }
                    }

                    override fun onFailure(error: ApiError) {
                        WDOLogger.e("restartVerification failed : ${error.e}")
                        stateEvents.post {
                            stateStore.endRestart(processId)
                            markCompleted(error, callback, expected)
                        }
                    }
                }
            )
            dispatched = true
        } finally {
            if (!dispatched) stateStore.endRestart(processId)
        }
    }

    /**
     * Cancels the whole activation/verification. After this it no longer calls any API endpoint
     * and PowerAuth activation should be removed.
     *
     * @param callback Callback with the result.
     */
    fun cancelWholeProcess(callback: (WDOResult<Unit, Fail>) -> Unit) {

        val expected = stateStore.snapshot
        val processId = guardProcessId(callback, expected) ?: return

        onboardingApi.cancel(
            processId,
            object : IApiCallResponseListener<StatusResponse> {
                override fun onSuccess(result: StatusResponse) {
                    WDOLogger.i("cancelWholeProcess success")
                    stateEvents.post {
                        if (stateStore.retireProcess(expected)) {
                            failPendingPolls(ActivationMissingStatusException)
                        }
                        callback(WDOResult.success(Unit))
                    }
                }

                override fun onFailure(error: ApiError) {
                    WDOLogger.e("cancelWholeProcess failed : ${error.e}")
                    callback(WDOResult.failure(Fail(error)))
                }
            }
        )
    }

    /**
     * Verify OTP that the user entered as a last step of the verification.
     *
     * @param otp User entered OTP.
     * @param callback Callback with the result.
     */
    fun verifyOTP(otp: String, callback: (VerificationResult) -> Unit) {

        val expected = stateStore.snapshot
        val processId = guardProcessId(callback, expected) ?: return

        api.verifyOtp(
            processId,
            otp,
            object : IApiCallResponseListener<VerifyOtpResponse> {
                override fun onSuccess(result: VerifyOtpResponse) {
                    if (result.responseObject.verified) {
                        WDOLogger.i("verifyOTP success")
                        completeTransition(
                            expected,
                            VerificationStateProcessingData(ProcessingItem.OTHER),
                            callback,
                        )
                    } else {
                        WDOLogger.e("verifyOTP failed. remainingAttempts: ${result.responseObject.remainingAttempts}, expired: ${result.responseObject.expired}")
                        if (result.responseObject.remainingAttempts > 0 && !result.responseObject.expired) {
                            WDOLogger.i("There are remaining OTP attempts, returning the OTP Status")
                            completeTransition(
                                expected,
                                VerificationStateOtpData(
                                    remainingAttempts = result.responseObject.remainingAttempts,
                                ),
                                callback,
                            )
                        } else {
                            WDOLogger.i("OTP cannot be tried again - returning an OTPFailedException.")
                            markCompleted(ApiError(OTPFailedException), callback, expected)
                        }
                    }
                }

                override fun onFailure(error: ApiError) {
                    WDOLogger.e("verifyOTP failed : ${error.e}")
                    markCompleted(error, callback, expected)
                }
            },
        )
    }

    /**
     * Requests OTP resend.
     *
     * @param callback Callback with the result.
     */
    fun resendOTP(callback: (WDOResult<Unit, Fail>) -> Unit) {

        val expected = stateStore.snapshot
        val processId = guardProcessId(callback, expected) ?: return

        api.resendOtp(
            processId,
            object : IApiCallResponseListener<ResendOtpResponse> {
                override fun onSuccess(result: ResendOtpResponse) {
                    WDOLogger.i("resendOTP success")
                    callback(WDOResult.success(Unit))
                }

                override fun onFailure(error: ApiError) {
                    WDOLogger.e("verifyOTP failed : ${error.e}")
                    markCompleted(error, callback, expected)
                }
            },
        )
    }

    /**
     * Finishes verification by creating a new PowerAuth activation on a given `newPowerAuthInstance`.
     *
     * Needs to be called when `ACTIVATION_FINISH` next step is returned from the `status()` call.
     *
     * The method verifies that the provided `newPassword` is the same as used in the original activation
     * (if `validatePassword` is set to `true`), then it calls the server API to finish
     * the verification and obtain the activation code for the new activation. Finally, it creates
     * a new activation on the `newPowerAuthInstance` using the obtained activation code and persists it
     * with the provided `newPassword`.
     *
     * After successful completion, the original PowerAuth instance becomes invalid (`REMOVED` state) and cannot be used anymore.
     *
     * @param newPowerAuthInstance PowerAuth instance where to create new activation. This instance must not have an existing activation.
     * @param newActivationName Name of the new activation to be created on `newPowerAuthInstance`.
     * @param newPassword Password to protect the new activation.
     * @param validatePassword If set to `true`, the method verifies that the provided `newPassword` matches the password of the original activation.
     * @param userIdentification Optional user identification object to be sent to the server during the finish activation process.
     */
    fun finishActivation(
        newPowerAuthInstance: PowerAuthSDK,
        newActivationName: String,
        newPassword: Password,
        validatePassword: Boolean,
        userIdentification: Any?,
        callback: (VerificationResult) -> Unit
    ) {

        val expected = stateStore.snapshot
        val processId = guardProcessId(callback, expected) ?: return

        // Validate password if required
        validatePasswordIfRequired(validatePassword, newPassword) { error ->

            if (error != null) {
                // Password validation failed
                WDOLogger.e("finishActivation - password validation failed : ${error.message}")
                markCompleted(ApiError(error), callback, expected)
                return@validatePasswordIfRequired
            }

            if (!newPowerAuthInstance.canStartActivation()) {
                WDOLogger.e("finishActivation - cannot activate, the `newPowerAuthInstance` is not in a state that allows it")
                markCompleted(ApiError(Exception("Cannot start activation on given PowerAuth object.")), callback, expected)
                return@validatePasswordIfRequired
            }

            // Proceed with finish activation API call
            api.finishActivation(
                processId,
                userIdentification,
                object: IApiCallResponseListener<FinishActivationResponse> {

                    override fun onSuccess(result: FinishActivationResponse) { // onSuccess:finishActivation

                        WDOLogger.i("finishActivation success")

                        // Create new activation on the new PowerAuth instance with obtained activation code
                        val activation = PowerAuthActivation.Builder.activation(
                            result.responseObject.activationCode,
                            newActivationName
                        )

                        // Helper to clear the created activation in case of failure
                        val clearPaInstanceIfNeeded = {
                            if (!newPowerAuthInstance.canStartActivation()) {
                                newPowerAuthInstance.removeActivationLocal(appContext)
                            }
                        }

                        // create activation
                        newPowerAuthInstance.createActivation(
                            activation.build(),
                            object : ICreateActivationListener {

                                override fun onActivationCreateSucceed(result: CreateActivationResult) {
                                    // New activation created, now persist it with the provided password
                                    newPowerAuthInstance.persistActivationWithPassword(
                                        appContext,
                                        newPassword,
                                        object : IPersistActivationListener {
                                            override fun onPersistActivationSucceeded() {
                                                stateEvents.post {
                                                    if (stateStore.retireProcess(expected)) {
                                                        failPendingPolls(ActivationNotActiveException)
                                                        markCompleted(VerificationStateSuccessData, callback)
                                                    } else {
                                                        callback(WDOResult.success(Success(VerificationStateSuccessData)))
                                                    }
                                                }
                                            }

                                            override fun onPersistActivationFailed(t: Throwable) {
                                                // Failed to persist new activation, clean up
                                                clearPaInstanceIfNeeded()
                                                WDOLogger.e("Failed to persist PowerAuth activation. $t")
                                                stateEvents.post { callback(WDOResult.failure(Fail(ApiError(t)))) }
                                            }

                                            override fun onPersistActivationCancelled(userCancel: Boolean) {
                                                // Failed to persist new activation, clean up
                                                clearPaInstanceIfNeeded()
                                                val error = Exception("Failed to persist PowerAuth activation: cancelled by user: $userCancel")
                                                WDOLogger.e(error.message ?: "Failed to persist PowerAuth activation")
                                                stateEvents.post { callback(WDOResult.failure(Fail(ApiError(error)))) }
                                            }
                                        }
                                    )
                                }

                                override fun onActivationCreateFailed(t: Throwable) {
                                    // Failed to create new activation, clean up
                                    clearPaInstanceIfNeeded()
                                    WDOLogger.e("finishActivation failed - failed to create activation : $t")
                                    stateEvents.post { callback(WDOResult.failure(Fail(ApiError(t)))) }
                                }
                            }
                        )
                    }

                    override fun onFailure(error: ApiError) { // onFailure:finishActivation
                        // Finish activation API call failed
                        WDOLogger.e("finishActivation failed : ${error.e}")
                        markCompleted(error, callback, expected)
                    }
                }
            )
        }
    }

    /**
     * Validates password if required. If not required, calls callback immediately.
     *
     * @param required Whether the password validation is required.
     * @param password Password to validate.
     * @param callback Callback with the error, if any.
     */
    private fun validatePasswordIfRequired(
        required: Boolean,
        password: Password,
        callback: (Throwable?) -> Unit,
    ) {
        if (!required) {
            // Password validation isn't required
            callback(null)
        } else {
            // TODO: Since PowerAuth SDK 2.0 the `validatePassword` method is removed, we are using `beginPasswordChange` instead.
            // This is a workaround to validate the password without changing it. Backend should implement new endpoint for password validation.
            powerAuthSDK.beginPasswordChange(
                appContext,
                password,
                object : IBeginPasswordChangeListener {
                    override fun onBeginPasswordChangeSucceed(passwordChangeData: PowerAuthPasswordChangeData) {
                        callback(null)
                    }
                    override fun onBeginPasswordChangeFailed(t: Throwable) {
                        WDOLogger.i("Password validation failed.")
                        callback(t)
                    }
                }
            )
        }
    }

    // Public Helper Classes

    /**
     * Success result with next state that should be presented
     *
     * @property state State of the verification for app to display
     */
    data class Success(val state: VerificationStateData)

    /** Server-side process data returned alongside the verification state. */
    data class ProcessServerData(
        /** Unique identifier of the verification process. */
        val processId: String,
        /** Configured type of the verification process. */
        val processType: String,
    )

    /** Result of the `status` call with current state and server process data. */
    data class StatusResult(
        /** State of the verification for app to display. */
        val state: VerificationStateData,
        /** Server-side data associated with this verification process. */
        val serverData: ProcessServerData,
    )

    /**
     * Error result with cause of the error and state that should be presented (optional).
     *
     * Note that state will be filled only when the error indicates state change.
     *
     * @property reason Cause of the error.
     * @property state State of the verification for app to display.
     */
    class Fail internal constructor(
        val reason: ApiError,
        /** State of the verification for app to display */
        val state: VerificationStateData?,
    ): Exception() {
        /**
         * @param reason Cause of the error.
         */
        constructor(reason: ApiError): this(reason, stateFor(reason))

        /** The operation no longer has current verification status. */
        @WDOCustomIntegrationApi
        val isMissingStatus: Boolean get() = reason.e === ActivationMissingStatusException

        internal fun withoutState(): Fail = if (state == null) this else Fail(reason, null)

        private companion object {
            fun stateFor(reason: ApiError): VerificationStateData? = when (reason.error) {
                ApiErrorCode.ONBOARDING_FAILED -> VerificationStateEndstateData(EndstateReason.OTHER, rejectReason = null)
                ApiErrorCode.IDENTITY_VERIFICATION_FAILED -> VerificationStateFailedData
                ApiErrorCode.ONBOARDING_PROCESS_LIMIT_REACHED -> VerificationStateEndstateData(EndstateReason.LIMIT_REACHED, rejectReason = null)
                ApiErrorCode.IDENTITY_PRESENCE_CHECK_LIMIT_REACHED, ApiErrorCode.IDENTITY_VERIFICATION_LIMIT_REACHED -> VerificationStateFailedData
                else -> null
            }
        }
    }
    /** PowerAuth instance cannot start the activation. */
    object ActivationNotActiveException: Exception("PowerAuth instance is not in the active state.")
    /** Verification status needs to be fetched first */
    object ActivationMissingStatusException: Exception("Verification status needs to be fetched first.")
    /** OTP failed to verify. Refresh status to retrieve the current status */
    object OTPFailedException: Exception("OTP failed to verify.")

    // Private helper methods

    // Starts the verification process on backend.
    private fun startProcess(expected: VerificationStateStore.Snapshot, processId: String, callback: (VerificationResult) -> Unit) {
        stateEvents.post {
            if (!stateStore.canPublishFailureState(expected)) {
                WDOLogger.w("Cannot start a previous verification process.")
                callback(WDOResult.failure(Fail(ApiError(ActivationMissingStatusException))))
                return@post
            }
            api.start(
                processId,
                object : IApiCallResponseListener<StatusResponse> {
                    override fun onSuccess(result: StatusResponse) {
                        WDOLogger.i("Verification process start success")
                        completeTransition(
                            expected,
                            VerificationStateDocumentsToScanSelectData,
                            callback,
                            clearScan = true,
                            nextStatus = IdentityVerificationStatus.IN_PROGRESS,
                            nextPhase = VerificationPhase.DOCUMENT_UPLOAD,
                        )
                    }
                    override fun onFailure(error: ApiError) {
                        WDOLogger.e("Verification process start failed : ${error.e}")
                        markCompleted(error, callback, expected)
                    }
                },
            )
        }
    }

    private fun <T>guardProcessId(callback: (WDOResult<T, Fail>) -> Unit, snapshot: VerificationStateStore.Snapshot): String? {

        val processId = snapshot.process?.id
        if (processId == null) {
            WDOLogger.e("ProcessId is required for the requested method but not available. This mean that the process was not started or status was not fetched yet.")
            callback(WDOResult.failure(Fail(ApiError(ActivationMissingStatusException))))
            return null
        }
        return processId
    }

    private fun refreshStatus(callback: (VerificationStatusResult) -> Unit) {
        val replacement = stateStore.refreshPoll()
        val newPoll = stateStore.joinPoll(callback)
        (replacement ?: newPoll)?.let(::fetchStatus)
    }

    private fun finishPoll(poll: VerificationStateStore.Poll, result: VerificationStatusResult) {
        val callbacks = stateStore.takeCallbacks(poll)
        if (callbacks.isEmpty()) return
        result.onSuccess {
            stateStore.recordDocumentScanProgress(it.state)
            listener?.verificationStatusChanged(this, it.state)
        }
            .onFailure { failure -> failure.state?.let { listener?.verificationStatusChanged(this, it) } }
        callbacks.forEach { it(result) }
    }

    private fun failPendingPolls(error: Exception) {
        val callbacks = stateStore.takePendingCallbacks()
        val result: VerificationStatusResult = WDOResult.failure(Fail(ApiError(error)))
        callbacks.forEach { it(result) }
    }

    private fun failPoll(poll: VerificationStateStore.Poll, error: ApiError) {
        val callbacks = stateStore.takeCallbacks(poll)
        if (callbacks.isEmpty()) return
        val expected = stateStore.snapshot
        resolveFailure(error) { failure, inactiveActivation ->
            stateEvents.post {
                if (inactiveActivation != null && stateStore.retireActivation(expected)) {
                    listener?.powerAuthActivationStatusChanged(this, inactiveActivation)
                    failPendingPolls(ActivationNotActiveException)
                    val result: VerificationStatusResult = WDOResult.failure(failure)
                    callbacks.forEach { it(result) }
                    return@post
                }
                val current = stateStore.canPublishPollFailure(poll, expected)
                if (current) {
                    failure.state?.let {
                        stateStore.clearIntegrationEligibility()
                        listener?.verificationStatusChanged(this, it)
                    }
                }
                val result: VerificationStatusResult = WDOResult.failure(if (current) failure else Fail(error, state = null))
                callbacks.forEach { it(result) }
            }
        }
    }

    private fun failReVerification(
        request: VerificationStateStore.ReVerificationRequest,
        expected: VerificationStateStore.Snapshot,
        error: ApiError,
        callback: (VerificationStatusResult) -> Unit,
    ) {
        if (!stateStore.isCurrent(request) || !stateStore.isCurrent(expected)) {
            callback(WDOResult.failure(Fail(error, state = null)))
            return
        }
        resolveFailure(error) { resolvedFailure, inactiveActivation ->
            stateEvents.post {
                if (inactiveActivation != null && stateStore.isCurrent(request) && stateStore.retireActivation(expected)) {
                    listener?.powerAuthActivationStatusChanged(this, inactiveActivation)
                    failPendingPolls(ActivationNotActiveException)
                    callback(WDOResult.failure(resolvedFailure))
                    return@post
                }
                val current = stateStore.isCurrent(request) && stateStore.isCurrent(expected)
                val publishState = current && stateStore.canPublishFailureState(expected)
                if (publishState) {
                    resolvedFailure.state?.let {
                        stateStore.clearIntegrationEligibility()
                        stateStore.refreshPoll()?.let(::fetchStatus)
                        listener?.verificationStatusChanged(this, it)
                    }
                }
                val deliveredFailure = when {
                    publishState -> resolvedFailure
                    current -> resolvedFailure.withoutState()
                    else -> Fail(error, state = null)
                }
                callback(WDOResult.failure(deliveredFailure))
            }
        }
    }

    private fun completeTransition(
        expected: VerificationStateStore.Snapshot,
        state: VerificationStateData,
        callback: (VerificationResult) -> Unit,
        clearScan: Boolean = false,
        requireCurrentScan: Boolean = clearScan,
        nextStatus: IdentityVerificationStatus? = null,
        nextPhase: VerificationPhase? = null,
        selection: DocumentScanSelection? = null,
    ) {
        stateEvents.post {
            if (selection != null && !stateStore.isCurrentScan(expected, selection)) {
                stateStore.takeDocumentScanProgress(selection)?.let { currentState ->
                    markCompleted(Success(currentState), callback)
                    return@post
                }
            }
            if (!guardScanCompletion(expected, selection, callback)) return@post
            if (stateStore.advance(expected, clearScan, requireCurrentScan = requireCurrentScan, nextStatus = nextStatus, nextPhase = nextPhase)) {
                stateStore.refreshPoll()?.let(::fetchStatus)
                markCompleted(state, callback)
            } else if (stateStore.isCurrent(expected)) {
                refreshStatus { result ->
                    result.onSuccess { callback(WDOResult.success(Success(it.state))) }
                        .onFailure { callback(WDOResult.failure(it)) }
                }
            } else {
                WDOLogger.w("Ignoring completion for a previous verification process.")
                callback(WDOResult.failure(Fail(ApiError(ActivationMissingStatusException))))
            }
        }
    }

    private fun <T> guardScanCompletion(
        expected: VerificationStateStore.Snapshot,
        selection: DocumentScanSelection?,
        callback: (WDOResult<T, Fail>) -> Unit,
    ): Boolean {
        if (selection == null || stateStore.isCurrentScan(expected, selection)) return true
        WDOLogger.w("Ignoring completion for a previous document scan selection.")
        callback(WDOResult.failure(Fail(ApiError(ActivationMissingStatusException))))
        return false
    }

    private fun <T>markCompleted(
        error: ApiError,
        callback: (WDOResult<T, Fail>) -> Unit,
        expected: VerificationStateStore.Snapshot,
        presenceCheckAttempt: PresenceCheckAttempt? = null,
        selection: DocumentScanSelection? = null,
    ) {
        fun guardRequest(): Boolean =
            guardScanCompletion(expected, selection, callback) &&
                (presenceCheckAttempt == null || guardPresenceCheckAttempt(stateStore.snapshot, presenceCheckAttempt, callback))

        stateEvents.post {
            if (!guardRequest()) return@post
            if (!stateStore.isCurrent(expected)) {
                WDOLogger.d("Ignoring state changes from an error for a previous verification process.")
                callback(WDOResult.failure(Fail(ApiError(ActivationMissingStatusException))))
                return@post
            }
            resolveFailure(error) { failure, inactiveActivation ->
                stateEvents.post {
                    if (inactiveActivation != null || guardRequest()) {
                        deliverFailure(expected, failure, callback, inactiveActivation)
                    }
                }
            }
        }
    }

    private fun resolveFailure(error: ApiError, complete: (Fail, PowerAuthActivationStatus?) -> Unit) {
        if (!error.isOffline() || error.error == ApiErrorCode.POWERAUTH_AUTH_FAIL) {
            WDOLogger.e("Fetching activation status to determine if activation was not removed on the server")
            powerAuthSDK.fetchActivationStatusWithCallback(
                appContext,
                object : IActivationStatusListener {
                    override fun onActivationStatusSucceed(status: PowerAuthActivationStatus) {
                        if (status.state != PowerAuthActivationState.ACTIVE) {
                            WDOLogger.e("PowerAuth status not active.")
                            complete(Fail(ApiError(ActivationNotActiveException)), status)
                        } else {
                            complete(Fail(error), null)
                        }
                    }

                    override fun onActivationStatusFailed(t: Throwable) {
                        WDOLogger.e("Failed to retrieve PowerAuth status")
                        complete(Fail(ApiError(t)), null)
                    }
                }
            )
        } else {
            complete(Fail(error), null)
        }
    }

    private fun <T>markCompleted(result: T, callback: (WDOResult<T, Fail>) -> Unit) {
        callback(WDOResult.success(result))
    }

    private fun <T>deliverFailure(
        expected: VerificationStateStore.Snapshot,
        failure: Fail,
        callback: (WDOResult<T, Fail>) -> Unit,
        inactiveActivation: PowerAuthActivationStatus? = null,
    ) {
        if (inactiveActivation != null) {
            if (stateStore.retireActivation(expected)) {
                listener?.powerAuthActivationStatusChanged(this, inactiveActivation)
                failPendingPolls(ActivationNotActiveException)
                callback(WDOResult.failure(failure))
            } else {
                WDOLogger.d("Ignoring an inactive activation failure for a previous activation.")
                callback(WDOResult.failure(Fail(ApiError(ActivationMissingStatusException))))
            }
            return
        }
        if (!stateStore.isCurrent(expected)) {
            WDOLogger.d("Ignoring a failure for a previous verification process.")
            callback(WDOResult.failure(Fail(ApiError(ActivationMissingStatusException))))
            return
        }
        val publishState = stateStore.canPublishFailureState(expected)
        if (publishState) {
            failure.state?.let {
                stateStore.clearIntegrationEligibility()
                stateStore.refreshPoll()?.let(::fetchStatus)
                listener?.verificationStatusChanged(this, it)
            }
        }
        callback(WDOResult.failure(if (publishState) failure else failure.withoutState()))
    }

    private fun markCompleted(state: VerificationStateData, callback: (VerificationResult) -> Unit) {
        val result = Success(state)
        listener?.verificationStatusChanged(this, state)
        callback(VerificationResult.success(result))
    }
}

/**
 * Listener of the Onboarding Verification Service that can listen to Verification Status and PowerAuth Status changes.
 */
interface VerificationServiceListener {

    /**
     * Called when PowerAuth activation status changed.
     *
     * Note that this happens only when an error is returned in some of the Verification endpoints,
     * and this error indicates PowerAuth status change.
     *
     * @param service Origin service
     * @param status Status
     */
    fun powerAuthActivationStatusChanged(service: VerificationService, status: PowerAuthActivationStatus?)

    /**
     * Called when the state of the verification has changed.
     *
     * @param service Origin service
     * @param status Status
     */
    fun verificationStatusChanged(service: VerificationService, status: VerificationStateData)
}

internal enum class DocumentAction {
    PROCEED,
    ERROR,
    WAIT
}

internal fun Document.action(): DocumentAction {
    return when (status) {
        DocumentStatus.ACCEPTED -> DocumentAction.PROCEED
        DocumentStatus.UPLOAD_IN_PROGRESS, DocumentStatus.IN_PROGRESS, DocumentStatus.VERIFICATION_PENDING, DocumentStatus.VERIFICATION_IN_PROGRESS -> DocumentAction.WAIT
        DocumentStatus.REJECTED, DocumentStatus.FAILED -> DocumentAction.ERROR
    }
}
