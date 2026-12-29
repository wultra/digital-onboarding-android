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

package com.wultra.android.digitalonboarding.documentverify

import android.content.Intent
import android.os.Bundle
import android.view.WindowManager.LayoutParams.FLAG_SECURE
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import com.microblink.blinkidverify.core.BlinkIdVerifySdk
import com.microblink.blinkidverify.core.capture.session.BlinkIdVerifySessionSettings
import com.microblink.blinkidverify.core.data.model.result.BlinkIdVerifyCaptureResult
import com.microblink.blinkidverify.ux.UiSettings
import com.microblink.blinkidverify.ux.VerifyCameraScanningScreen
import com.microblink.blinkidverify.ux.camera.CameraSettings
import com.microblink.blinkidverify.ux.capture.settings.VerifyUxSettings
import com.microblink.blinkidverify.ux.consent.BlinkIdVerifyConsentUxConfig
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.DisposableHandle
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

internal class ActiveVerifySession(
    val sdk: BlinkIdVerifySdk,
    val sessionSettings: BlinkIdVerifySessionSettings,
    val uxSettings: VerifyUxSettings,
    val uiSettings: UiSettings,
    val cameraSettings: CameraSettings,
    val result: CompletableDeferred<BlinkIdVerifyCaptureResult?>
)

internal object DocumentVerifySessionStore {
    private val sessions = ConcurrentHashMap<String, ActiveVerifySession>()

    fun put(session: ActiveVerifySession): String {
        val id = UUID.randomUUID().toString()
        sessions[id] = session
        return id
    }

    fun get(sessionId: String): ActiveVerifySession? = sessions[sessionId]

    fun remove(sessionId: String): ActiveVerifySession? = sessions.remove(sessionId)
}

/**
 * Internal Compose host Activity for BlinkID Verify camera scanning.
 *
 * Survives configuration changes without terminating the active scan session; completes the
 * session with `null` when finished without a scan result (e.g., Back press or cancellation).
 */
internal class WDODocumentVerifyActivity : ComponentActivity() {
    private var sessionId: String? = null
    private var completionHandle: DisposableHandle? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (intent.getBooleanExtra(EXTRA_SECURE_WINDOW, false)) {
            window.addFlags(FLAG_SECURE)
        }
        val id = intent.getStringExtra(EXTRA_SESSION_ID)
        val session = id?.let(DocumentVerifySessionStore::get)
        if (session == null || session.result.isCompleted) {
            finish()
            return
        }
        sessionId = id
        completionHandle = session.result.invokeOnCompletion {
            runOnUiThread {
                if (!isFinishing && !isDestroyed) {
                    finish()
                }
            }
        }
        setContent {
            VerifyCameraScanningScreen(
                blinkIdVerifySdk = session.sdk,
                uxSettings = session.uxSettings,
                uiSettings = session.uiSettings,
                cameraSettings = session.cameraSettings,
                sessionSettings = session.sessionSettings,
                consentUxConfig = BlinkIdVerifyConsentUxConfig.NoConsentNeeded,
                onCaptureSuccess = { session.result.complete(it) },
                onCaptureCanceled = { session.result.complete(null) }
            )
        }
    }

    override fun onDestroy() {
        completionHandle?.dispose()
        completionHandle = null
        if (isFinishing) {
            sessionId?.let(DocumentVerifySessionStore::get)?.result?.complete(null)
        }
        super.onDestroy()
    }

    companion object {
        private const val EXTRA_SESSION_ID = "com.wultra.android.digitalonboarding.documentverify.SESSION_ID"
        private const val EXTRA_SECURE_WINDOW = "com.wultra.android.digitalonboarding.documentverify.SECURE_WINDOW"

        fun createIntent(activity: ComponentActivity, sessionId: String): Intent =
            Intent(activity, WDODocumentVerifyActivity::class.java)
                .putExtra(EXTRA_SESSION_ID, sessionId)
                .putExtra(EXTRA_SECURE_WINDOW, (activity.window.attributes.flags and FLAG_SECURE) != 0)
    }
}
