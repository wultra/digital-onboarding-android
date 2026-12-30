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

package com.wultra.android.digitalonboarding

import androidx.annotation.MainThread
import com.iproov.sdk.api.IProov
import com.wultra.android.digitalonboarding.VerificationService.PresenceCheckAttempt
import com.wultra.android.digitalonboarding.liveness.PresenceCheckProcess
import com.wultra.android.digitalonboarding.liveness.PresenceCheckEvent
import com.wultra.android.digitalonboarding.liveness.PresenceCheckFlow
import com.wultra.android.digitalonboarding.liveness.PresenceCheckSession
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onSubscription
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * Runs a presence check and submits confirmation after successful capture.
 *
 * Fetch [VerificationService.status] first and invoke this function when the returned state is
 * `PRESENCE_CHECK`. A successful capture is not proof of identity: continue checking server status.
 * The coroutine must be called on the main thread.
 *
 * @throws WDOPresenceCheckException if the check cannot complete.
 */
@MainThread
@OptIn(WDOCustomIntegrationApi::class)
suspend fun VerificationService.startPresenceCheck(
    configuration: WDOPresenceCheckConfiguration = WDOPresenceCheckConfiguration(),
    progressCallback: ((WDOPresenceCheckStatus) -> Unit)? = null
): VerificationService.Success {
    val presenceCheckProcess = VerificationServicePresenceCheckProcess(this)
    return PresenceCheckFlow(presenceCheckProcess) { url, token, options ->
        SdkPresenceCheckSession(IProov.createSession(integrationAppContext, url, token, options.toSdkOptions()))
    }.run(configuration, progressCallback)
}

@OptIn(WDOCustomIntegrationApi::class)
private class VerificationServicePresenceCheckProcess(private val service: VerificationService) : PresenceCheckProcess<PresenceCheckAttempt> {
    override fun acquire(): Boolean = service.tryAcquireIntegration()
    override fun release() = service.releaseIntegration()
    override fun currentAttempt(): PresenceCheckAttempt? = service.integrationPresenceCheckAttempt()

    override suspend fun initialize(attempt: PresenceCheckAttempt): WDOResult<Map<String, Any>, VerificationService.Fail> =
        suspendCancellableCoroutine { continuation ->
            service.presenceCheckInitForAttempt(attempt) { result ->
                if (continuation.isActive) continuation.resume(result)
            }
        }

    override suspend fun submit(attempt: PresenceCheckAttempt): WDOResult<VerificationService.Success, VerificationService.Fail> =
        suspendCancellableCoroutine { continuation ->
            service.presenceCheckSubmitForAttempt(attempt) { result ->
                if (continuation.isActive) continuation.resume(result)
            }
        }
}

private class SdkPresenceCheckSession(private val session: IProov.Session) : PresenceCheckSession {
    override val events: Flow<PresenceCheckEvent> = session.state
        .onSubscription { session.start() }
        .map { state ->
            when (state) {
                is IProov.State.Starting, is IProov.State.Connecting -> PresenceCheckEvent.Starting
                is IProov.State.Connected -> PresenceCheckEvent.Ready
                is IProov.State.Processing -> PresenceCheckEvent.Processing(state.progress, state.message)
                is IProov.State.Success -> PresenceCheckEvent.Success
                is IProov.State.Failure -> PresenceCheckEvent.Rejected
                is IProov.State.Canceled -> PresenceCheckEvent.Cancelled
                is IProov.State.Error -> PresenceCheckEvent.Error
            }
        }

    override fun cancel() = session.cancel()
}

private fun WDOPresenceCheckConfiguration.Options.toSdkOptions(): IProov.Options = IProov.Options().also { target ->
    title?.let { target.title = it }
    titleTextColor?.let { target.titleTextColor = it }
    headerBackgroundColor?.let { target.headerBackgroundColor = it }
    filter?.let {
        target.filter = when (it) {
            is WDOPresenceCheckConfiguration.Filter.Natural -> IProov.Options.Filter.NaturalFilter(
                IProov.NaturalStyle.valueOf(it.style.name)
            )
            is WDOPresenceCheckConfiguration.Filter.LineDrawing -> IProov.Options.Filter.LineDrawingFilter(
                IProov.LineDrawingStyle.valueOf(it.style.name), it.foregroundColor, it.backgroundColor
            )
        }
    }
    surroundColor?.let { target.surroundColor = it }
    font?.let {
        target.font = when (it) {
            is WDOPresenceCheckConfiguration.Font.Path -> IProov.Options.Font.PathFont(it.path)
            is WDOPresenceCheckConfiguration.Font.Resource -> IProov.Options.Font.ResourceFont(it.resourceId)
        }
    }
    logo?.let { target.logo = it.toSdkIcon() }
    enableScreenshots?.let { target.enableScreenshots = it }
    closeButton?.let {
        it.icon?.let { icon -> target.closeButton.icon = icon.toSdkIcon() }
        it.colorTint?.let { tint -> target.closeButton.colorTint = tint }
    }
    promptTextColor?.let { target.promptTextColor = it }
    promptBackgroundColor?.let { target.promptBackgroundColor = it }
    promptRoundedCorners?.let { target.promptRoundedCorners = it }
    disableExteriorEffects?.let { target.disableExteriorEffects = it }
    certificates?.let { target.certificates = it.map(IProov.Options::Certificate) }
    timeoutSecs?.let { target.timeoutSecs = it }
    genuinePresenceAssurance.let { source ->
        target.genuinePresenceAssurance.let { value ->
            source.readyOvalStrokeColor?.let { value.readyOvalStrokeColor = it }
            source.notReadyOvalStrokeColor?.let { value.notReadyOvalStrokeColor = it }
            source.controlYPosition?.let { value.controlYPosition = it }
            source.controlXPosition?.let { value.controlXPosition = it }
            source.scanningPrompts?.let { value.scanningPrompts = it }
            source.vibrationEnabled?.let { value.accessibility.isVibrationEnabled = it }
            source.soundEnabled?.let { value.accessibility.isSoundEnabled = it }
            source.colorEnabled?.let { value.accessibility.isColorEnabled = it }
        }
    }
    livenessAssurance.let { source ->
        source.ovalStrokeColor?.let { target.livenessAssurance.ovalStrokeColor = it }
        source.completedOvalStrokeColor?.let { target.livenessAssurance.completedOvalStrokeColor = it }
    }
}

private fun WDOPresenceCheckConfiguration.Icon.toSdkIcon(): IProov.Options.Icon = when (this) {
    is WDOPresenceCheckConfiguration.Icon.BitmapIcon -> IProov.Options.Icon.BitmapIcon(bitmap)
    is WDOPresenceCheckConfiguration.Icon.DrawableIcon -> IProov.Options.Icon.DrawableIcon(drawable)
    is WDOPresenceCheckConfiguration.Icon.Resource -> IProov.Options.Icon.ResourceIcon(resourceId)
}
