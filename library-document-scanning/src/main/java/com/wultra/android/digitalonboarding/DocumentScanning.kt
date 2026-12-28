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

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.annotation.MainThread
import com.microblink.blinkid.core.BlinkIdSdk
import com.microblink.blinkid.core.result.ScanningSide
import com.microblink.blinkid.core.session.BlinkIdScanningResult
import com.wultra.android.digitalonboarding.documentscanning.ActiveScanSession
import com.wultra.android.digitalonboarding.documentscanning.CapturedDocument
import com.wultra.android.digitalonboarding.documentscanning.CapturedSide
import com.wultra.android.digitalonboarding.documentscanning.DocumentScanSessionStore
import com.wultra.android.digitalonboarding.VerificationService.DocumentScanSelection
import com.wultra.android.digitalonboarding.documentscanning.DocumentScanningBackend
import com.wultra.android.digitalonboarding.documentscanning.DocumentScanningFlow
import com.wultra.android.digitalonboarding.documentscanning.DocumentScanningSession
import com.wultra.android.digitalonboarding.documentscanning.WDODocumentScanActivity
import com.wultra.android.digitalonboarding.documentscanning.toBlinkIdCameraSettings
import com.wultra.android.digitalonboarding.documentscanning.toBlinkIdSdkSettings
import com.wultra.android.digitalonboarding.documentscanning.toBlinkIdSessionSettings
import com.wultra.android.digitalonboarding.documentscanning.toBlinkIdUiSettings
import com.wultra.android.digitalonboarding.documentscanning.toBlinkIdUxSettings
import com.wultra.android.digitalonboarding.documentscanning.toWdoDocumentType
import com.wultra.android.digitalonboarding.documentscanning.toWdoResult
import com.wultra.android.digitalonboarding.log.WDOLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import kotlin.coroutines.resume

private const val JPEG_COMPRESSION_QUALITY = 90

/**
 * Runs a document scan for the next pending document and uploads the captured sides.
 *
 * Fetch [VerificationService.status] and select document types first, then invoke this function
 * when the returned state is `SCAN_DOCUMENT`. The coroutine must be called on the main thread.
 * If verification advances or the app replaces the selection during capture, the scan is not uploaded.
 *
 * @param activity Host activity used to launch the internal scanning screen.
 * @param configuration Provider-neutral scanner configuration.
 * @param onDocumentScanned Optional hook invoked with extracted OCR data before upload. Return
 * [WDODocumentScanDecision.SUBMIT] to upload or [WDODocumentScanDecision.CANCEL] to abort.
 * @param progressCallback Optional progress listener.
 * @throws WDODocumentScanningException if the scan or upload cannot complete.
 */
@MainThread
suspend fun VerificationService.scanDocument(
    activity: ComponentActivity,
    configuration: WDODocumentScanningConfiguration = WDODocumentScanningConfiguration(),
    onDocumentScanned: (suspend (WDODocumentScanResult) -> WDODocumentScanDecision)? = null,
    progressCallback: ((WDODocumentScanningStatus) -> Unit)? = null
): VerificationService.Success =
    scanDocumentInternal(activity, configuration, null, null, onDocumentScanned, progressCallback)

/**
 * Runs [scanDocument] with an app-supplied [captureUi] around the SDK-managed scanner.
 * Licensing, capture, validation, OCR review, and upload work the same as on the built-in screen.
 */
@MainThread
suspend fun VerificationService.scanDocument(
    activity: ComponentActivity,
    captureUi: WDODocumentCaptureUi,
    configuration: WDODocumentScanningConfiguration = WDODocumentScanningConfiguration(),
    onDocumentScanned: (suspend (WDODocumentScanResult) -> WDODocumentScanDecision)? = null,
    progressCallback: ((WDODocumentScanningStatus) -> Unit)? = null
): VerificationService.Success =
    scanDocumentInternal(activity, configuration, null, captureUi, onDocumentScanned, progressCallback)

/**
 * Runs a document scan with native settings overrides for the built-in scanner.
 *
 * Add the matching BlinkID UX dependency to the app's compile classpath to use this API.
 * The SDK still owns licensing, capturing the images needed for upload, and handling the scan result.
 */
@MainThread
suspend fun VerificationService.scanDocument(
    activity: ComponentActivity,
    nativeSettings: WDONativeDocumentScanningSettings,
    configuration: WDODocumentScanningConfiguration = WDODocumentScanningConfiguration(),
    onDocumentScanned: (suspend (WDODocumentScanResult) -> WDODocumentScanDecision)? = null,
    progressCallback: ((WDODocumentScanningStatus) -> Unit)? = null
): VerificationService.Success =
    scanDocumentInternal(activity, configuration, nativeSettings, null, onDocumentScanned, progressCallback)

@OptIn(WDOCustomIntegrationApi::class)
private suspend fun VerificationService.scanDocumentInternal(
    activity: ComponentActivity,
    configuration: WDODocumentScanningConfiguration,
    nativeSettings: WDONativeDocumentScanningSettings?,
    captureUi: WDODocumentCaptureUi?,
    onDocumentScanned: (suspend (WDODocumentScanResult) -> WDODocumentScanDecision)?,
    progressCallback: ((WDODocumentScanningStatus) -> Unit)?
): VerificationService.Success {
    val backend = VerificationServiceDocumentScanningBackend(this)
    val appContext = integrationAppContext
    return DocumentScanningFlow(backend, configuration.documents) { licenseKey, requestedDocumentType ->
        val sdkSettings = configuration.sdkSettings.toBlinkIdSdkSettings(licenseKey)
        val sdk = BlinkIdSdk.initializeSdk(appContext, sdkSettings).getOrThrow()
        BlinkIdDocumentScanningSession(
            activity = activity,
            sdk = sdk,
            configuration = configuration,
            nativeSettings = nativeSettings,
            captureUi = captureUi,
            requestedDocumentType = requestedDocumentType
        )
    }.run(onDocumentScanned, progressCallback)
}

@OptIn(WDOCustomIntegrationApi::class)
private class VerificationServiceDocumentScanningBackend(
    private val service: VerificationService
) : DocumentScanningBackend {
    override fun acquire(): Boolean = service.tryAcquireIntegration()
    override fun release() = service.releaseIntegration()

    override fun snapshot(): DocumentScanSelection? = service.integrationDocumentScanSnapshot()

    override suspend fun initialize(selection: DocumentScanSelection): WDOResult<String, VerificationService.Fail> =
        suspendCancellableCoroutine { continuation ->
            service.documentsInitSDKForSelection(selection, challenge = "") { result ->
                if (continuation.isActive) continuation.resume(result)
            }
        }

    override suspend fun submit(
        selection: DocumentScanSelection,
        files: List<DocumentFile>,
        progress: (Double) -> Unit
    ): WDOResult<VerificationService.Success, VerificationService.Fail> =
        suspendCancellableCoroutine { continuation ->
            service.documentsSubmitForSelection(selection, files, progress) { result ->
                if (continuation.isActive) continuation.resume(result)
            }
        }
}

private class BlinkIdDocumentScanningSession(
    private val activity: ComponentActivity,
    private val sdk: BlinkIdSdk,
    private val configuration: WDODocumentScanningConfiguration,
    private val nativeSettings: WDONativeDocumentScanningSettings?,
    private val captureUi: WDODocumentCaptureUi?,
    private val requestedDocumentType: DocumentType
) : DocumentScanningSession<WDODocumentScanResult> {
    override suspend fun scan(): CapturedDocument<WDODocumentScanResult>? {
        val deferred = CompletableDeferred<BlinkIdScanningResult?>()
        val sessionSettings = configuration.sessionSettings.toBlinkIdSessionSettings()
        val uxSettings = configuration.uxSettings.toBlinkIdUxSettings()
        val uiSettings = configuration.uiSettings.toBlinkIdUiSettings()
        val cameraSettings = configuration.cameraSettings.toBlinkIdCameraSettings()
        val activeSession = ActiveScanSession(
            sdk = sdk,
            sessionSettings = nativeSettings?.customizeSession(sessionSettings) ?: sessionSettings,
            uxSettings = nativeSettings?.ux?.invoke(uxSettings) ?: uxSettings,
            uiSettings = nativeSettings?.ui?.invoke(uiSettings) ?: uiSettings,
            cameraSettings = nativeSettings?.camera?.invoke(cameraSettings) ?: cameraSettings,
            hostUiSettings = configuration.uiSettings,
            captureUi = captureUi,
            result = deferred
        )
        val sessionId = DocumentScanSessionStore.put(activeSession)
        val scanResult = try {
            withContext(Dispatchers.Main.immediate) {
                if (activity.isFinishing || activity.isDestroyed) {
                    throw WDODocumentScanningException(WDODocumentScanningException.Reason.INVALID_STATE)
                }
                activity.startActivity(WDODocumentScanActivity.createIntent(activity, sessionId))
            }
            deferred.await()
        } finally {
            DocumentScanSessionStore.remove(sessionId)
            deferred.cancel()
        } ?: return null

        val sides = withContext(Dispatchers.Default) {
            extractCapturedSides(scanResult)
        }
        val recognizedType = scanResult.documentClassInfo?.documentType?.id?.toWdoDocumentType()
        return CapturedDocument(
            result = scanResult.toWdoResult(requestedDocumentType),
            recognizedType = recognizedType,
            sides = sides,
            recognizedCountry = scanResult.documentClassInfo?.isoAlpha3CountryCode
        )
    }

    @OptIn(WDOCustomIntegrationApi::class)
    override suspend fun close() {
        withContext(Dispatchers.IO) {
            try {
                sdk.close()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                WDOLogger.integrationWarning("Could not close the document scanning SDK.")
            }
        }
    }

    private fun extractCapturedSides(result: BlinkIdScanningResult): List<CapturedSide> {
        val mappings = listOf(
            ScanningSide.First to DocumentSide.FRONT,
            ScanningSide.Second to DocumentSide.BACK
        )
        return mappings.mapNotNull { (scanningSide, documentSide) ->
            val bitmap = result.inputImage(scanningSide)?.bitmap ?: return@mapNotNull null
            CapturedSide(documentSide, encodeJpeg(bitmap))
        }
    }

    private fun encodeJpeg(bitmap: Bitmap): ByteArray {
        val output = ByteArrayOutputStream()
        return if (bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_COMPRESSION_QUALITY, output)) {
            output.toByteArray()
        } else {
            ByteArray(0)
        }
    }
}
