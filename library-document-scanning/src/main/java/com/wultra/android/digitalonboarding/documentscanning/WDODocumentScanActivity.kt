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

package com.wultra.android.digitalonboarding.documentscanning

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager.LayoutParams.FLAG_SECURE
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.viewinterop.AndroidView
import com.microblink.blinkid.core.BlinkIdSdk
import com.microblink.blinkid.core.session.BlinkIdScanningResult
import com.microblink.blinkid.core.session.BlinkIdSessionSettings
import com.microblink.blinkid.ux.BlinkIdCameraScanningScreen
import com.microblink.blinkid.ux.UiSettings
import com.microblink.blinkid.ux.camera.CameraSettings
import com.microblink.blinkid.ux.settings.BlinkIdUxSettings
import com.wultra.android.digitalonboarding.WDODocumentCaptureUi
import com.wultra.android.digitalonboarding.WDODocumentScanningConfiguration
import com.wultra.android.digitalonboarding.WDODocumentScanningException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.DisposableHandle
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

internal class ActiveScanSession(
    val sdk: BlinkIdSdk,
    val sessionSettings: BlinkIdSessionSettings,
    val uxSettings: BlinkIdUxSettings,
    val uiSettings: UiSettings,
    val cameraSettings: CameraSettings,
    val hostUiSettings: WDODocumentScanningConfiguration.UiSettings,
    val captureUi: WDODocumentCaptureUi?,
    val result: CompletableDeferred<BlinkIdScanningResult?>
)

internal object DocumentScanSessionStore {
    private val sessions = ConcurrentHashMap<String, ActiveScanSession>()

    fun put(session: ActiveScanSession): String {
        val id = UUID.randomUUID().toString()
        sessions[id] = session
        return id
    }

    fun get(sessionId: String): ActiveScanSession? = sessions[sessionId]

    fun remove(sessionId: String): ActiveScanSession? = sessions.remove(sessionId)
}

/**
 * Internal Compose host Activity for BlinkID camera scanning.
 *
 * Survives configuration changes without terminating the active scan session; completes the
 * session with `null` when finished without a scan result (e.g., Back press or cancellation).
 */
internal class WDODocumentScanActivity : ComponentActivity() {
    private var sessionId: String? = null
    private var completionHandle: DisposableHandle? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (intent.getBooleanExtra(EXTRA_SECURE_WINDOW, false)) {
            window.addFlags(FLAG_SECURE)
        }
        val id = intent.getStringExtra(EXTRA_SESSION_ID)
        val session = id?.let(DocumentScanSessionStore::get)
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
        val hostUi = session.hostUiSettings
        val customRoot = session.captureUi?.let {
            try {
                createCaptureView(session, it)
            } catch (e: RuntimeException) {
                session.result.completeExceptionally(
                    WDODocumentScanningException(WDODocumentScanningException.Reason.CAPTURE_UI_ERROR, e)
                )
                return
            }
        }
        if (session.result.isCompleted) return

        window.applyScannerSystemBars(hostUi)
        if (customRoot == null) {
            hostUi.cameraPreviewMaskColor?.let {
                findViewById<ViewGroup>(android.R.id.content).maskCameraPreview(it)
            }
        }
        setContent {
            ScannerSystemBarBackgrounds(hostUi) {
                if (customRoot == null) {
                    Scanner(session)
                } else {
                    AndroidView(factory = { customRoot }, modifier = Modifier.fillMaxSize())
                }
            }
        }
    }

    private fun createCaptureView(session: ActiveScanSession, captureUi: WDODocumentCaptureUi): View {
        val scanner: View = ComposeView(this).apply {
            session.hostUiSettings.cameraPreviewMaskColor?.let { maskCameraPreview(it) }
            setContent { Scanner(session) }
        }
        val root = captureUi.createView(this, scanner) {
            if (sessionId != null && !isFinishing) session.result.complete(null)
        }
        require(root.parent == null) { "Capture UI must return an unattached root view." }
        require(generateSequence(scanner) { it.parent as? View }.any { it === root }) {
            "Capture UI must include the SDK scanner view."
        }
        return root
    }

    @Composable
    private fun Scanner(session: ActiveScanSession) {
        BlinkIdCameraScanningScreen(
            blinkIdSdk = session.sdk,
            uxSettings = session.uxSettings,
            uiSettings = session.uiSettings,
            cameraSettings = session.cameraSettings,
            sessionSettings = session.sessionSettings,
            onScanningSuccess = { session.result.complete(it) },
            onScanningCanceled = { session.result.complete(null) }
        )
    }

    override fun onDestroy() {
        completionHandle?.dispose()
        completionHandle = null
        if (isFinishing) {
            sessionId?.let(DocumentScanSessionStore::get)?.result?.complete(null)
        }
        sessionId = null
        super.onDestroy()
    }

    companion object {
        private const val EXTRA_SESSION_ID = "com.wultra.android.digitalonboarding.documentscanning.SESSION_ID"
        private const val EXTRA_SECURE_WINDOW = "com.wultra.android.digitalonboarding.documentscanning.SECURE_WINDOW"

        fun createIntent(activity: ComponentActivity, sessionId: String): Intent =
            Intent(activity, WDODocumentScanActivity::class.java)
                .putExtra(EXTRA_SESSION_ID, sessionId)
                .putExtra(EXTRA_SECURE_WINDOW, (activity.window.attributes.flags and FLAG_SECURE) != 0)
    }
}
