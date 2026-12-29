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

import com.wultra.android.digitalonboarding.VerificationService
import com.wultra.android.digitalonboarding.WDOCustomIntegrationApi
import com.wultra.android.digitalonboarding.WDOPresenceCheckConfiguration
import com.wultra.android.digitalonboarding.WDOPresenceCheckException
import com.wultra.android.digitalonboarding.WDOPresenceCheckStatus
import com.wultra.android.digitalonboarding.WDOResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.net.URI
import java.net.URISyntaxException

internal interface PresenceCheckProcess<Attempt : Any> {
    fun acquire(): Boolean
    fun release()
    fun currentAttempt(): Attempt?
    suspend fun initialize(attempt: Attempt): WDOResult<Map<String, Any>, VerificationService.Fail>
    suspend fun submit(attempt: Attempt): WDOResult<VerificationService.Success, VerificationService.Fail>
}

internal interface PresenceCheckSession {
    val events: Flow<PresenceCheckEvent>
    fun cancel()
}

internal sealed class PresenceCheckEvent {
    object Starting : PresenceCheckEvent()
    object Ready : PresenceCheckEvent()
    data class Processing(val progress: Double, val message: String?) : PresenceCheckEvent()
    object Success : PresenceCheckEvent()
    object Rejected : PresenceCheckEvent()
    object Cancelled : PresenceCheckEvent()
    object Error : PresenceCheckEvent()
}

private const val DEFAULT_STREAMING_URL = "wss://eu3.rp.secure.iproov.me/ws"

@OptIn(WDOCustomIntegrationApi::class)
internal class PresenceCheckFlow<Attempt : Any>(
    private val presenceCheckProcess: PresenceCheckProcess<Attempt>,
    private val createSession: (String, String, WDOPresenceCheckConfiguration.Options) -> PresenceCheckSession
) {
    suspend fun run(
        configuration: WDOPresenceCheckConfiguration,
        progress: ((WDOPresenceCheckStatus) -> Unit)?
    ): VerificationService.Success {
        fun fail(reason: WDOPresenceCheckException.Reason, cause: Throwable? = null): Nothing {
            val error = WDOPresenceCheckException(reason, cause)
            progress?.invoke(WDOPresenceCheckStatus.Error(error))
            throw error
        }

        fun vendorFailure(message: String): Nothing {
            // Vendor exceptions can contain session details; do not chain them into public errors.
            fail(WDOPresenceCheckException.Reason.VENDOR_ERROR, IllegalStateException(message))
        }

        fun backendFailure(reason: WDOPresenceCheckException.Reason, failure: VerificationService.Fail?): Nothing {
            if (failure?.isMissingStatus == true) {
                fail(WDOPresenceCheckException.Reason.INVALID_STATE)
            }
            fail(reason, failure)
        }

        if (!presenceCheckProcess.acquire()) {
            fail(WDOPresenceCheckException.Reason.ALREADY_IN_PROGRESS)
        }
        try {
            val attempt = presenceCheckProcess.currentAttempt() ?: fail(WDOPresenceCheckException.Reason.INVALID_STATE)
            fun requireCurrentAttempt() {
                if (presenceCheckProcess.currentAttempt() !== attempt) fail(WDOPresenceCheckException.Reason.INVALID_STATE)
            }
            progress?.invoke(WDOPresenceCheckStatus.RetrievingToken)
            currentCoroutineContext().ensureActive()
            requireCurrentAttempt()
            val initialized = try {
                // The callback API cannot cancel a request after it has been dispatched.
                withContext(NonCancellable) { presenceCheckProcess.initialize(attempt) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                fail(WDOPresenceCheckException.Reason.TOKEN_RETRIEVAL_FAILED, e)
            }
            currentCoroutineContext().ensureActive()
            val attributes = initialized.success ?: backendFailure(
                WDOPresenceCheckException.Reason.TOKEN_RETRIEVAL_FAILED,
                initialized.failure
            )
            val token = (attributes["iProovVerificationToken"] as? String)
                ?.takeIf { it.isNotBlank() } ?: fail(WDOPresenceCheckException.Reason.MISSING_VERIFICATION_TOKEN)
            val serverUrl = attributes["url"]
            val url = if (serverUrl != null) {
                serverUrl as? String ?: fail(WDOPresenceCheckException.Reason.INVALID_STREAMING_URL)
            } else {
                configuration.url ?: DEFAULT_STREAMING_URL
            }
            val uri = try {
                URI(url)
            } catch (_: URISyntaxException) {
                fail(WDOPresenceCheckException.Reason.INVALID_STREAMING_URL)
            }
            if (!uri.scheme.equals("wss", ignoreCase = true) || uri.host.isNullOrBlank()) {
                fail(WDOPresenceCheckException.Reason.INVALID_STREAMING_URL)
            }
            currentCoroutineContext().ensureActive()
            requireCurrentAttempt()
            val session = try {
                createSession(url, token, configuration.options)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                vendorFailure("Could not create the presence-check session.")
            }
            var terminal = false
            try {
                session.events.catch { cause ->
                    if (cause is CancellationException) throw cause
                    vendorFailure("Could not start or observe the presence-check session.")
                }.first { event ->
                    when (event) {
                        PresenceCheckEvent.Starting -> progress?.invoke(WDOPresenceCheckStatus.Starting)
                        PresenceCheckEvent.Ready -> progress?.invoke(WDOPresenceCheckStatus.Ready)
                        is PresenceCheckEvent.Processing ->
                            progress?.invoke(WDOPresenceCheckStatus.Processing(event.progress, event.message))
                        PresenceCheckEvent.Success -> {
                            terminal = true
                            return@first true
                        }
                        PresenceCheckEvent.Rejected -> {
                            terminal = true
                            fail(WDOPresenceCheckException.Reason.REJECTED)
                        }
                        PresenceCheckEvent.Cancelled -> {
                            terminal = true
                            progress?.invoke(WDOPresenceCheckStatus.UserCancel)
                            throw WDOPresenceCheckException(WDOPresenceCheckException.Reason.USER_CANCELLED)
                        }
                        PresenceCheckEvent.Error -> {
                            terminal = true
                            vendorFailure("The provider reported a presence-check session error.")
                        }
                    }
                    false
                }
            } finally {
                if (!terminal) session.cancel()
            }

            currentCoroutineContext().ensureActive()
            requireCurrentAttempt()
            progress?.invoke(WDOPresenceCheckStatus.UploadingConfirmation)
            currentCoroutineContext().ensureActive()
            requireCurrentAttempt()
            val submitted = try {
                withContext(NonCancellable) { presenceCheckProcess.submit(attempt) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                fail(WDOPresenceCheckException.Reason.CONFIRMATION_UPLOAD_FAILED, e)
            }
            currentCoroutineContext().ensureActive()
            val result = submitted.success ?: backendFailure(
                WDOPresenceCheckException.Reason.CONFIRMATION_UPLOAD_FAILED,
                submitted.failure
            )
            progress?.invoke(WDOPresenceCheckStatus.Finished)
            return result
        } finally {
            presenceCheckProcess.release()
        }
    }
}
