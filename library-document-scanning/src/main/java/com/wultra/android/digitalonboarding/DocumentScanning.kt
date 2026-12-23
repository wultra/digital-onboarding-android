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
import android.graphics.BitmapFactory
import android.graphics.Matrix
import androidx.activity.ComponentActivity
import androidx.annotation.MainThread
import com.microblink.blinkidverify.core.BlinkIdVerifySdk
import com.microblink.blinkidverify.core.data.model.result.BlinkIdVerifyCaptureResult
import com.microblink.blinkidverify.core.data.model.result.EncodedImage
import com.microblink.blinkidverify.core.image.ImageRotation
import com.microblink.blinkidverify.core.image.toDegrees
import com.wultra.android.digitalonboarding.VerificationService.DocumentScanSelection
import com.wultra.android.digitalonboarding.documentscanning.ActiveScanSession
import com.wultra.android.digitalonboarding.documentscanning.CapturedDocument
import com.wultra.android.digitalonboarding.documentscanning.CapturedSide
import com.wultra.android.digitalonboarding.documentscanning.DocumentScanSessionStore
import com.wultra.android.digitalonboarding.documentscanning.DocumentScanningBackend
import com.wultra.android.digitalonboarding.documentscanning.DocumentScanningFlow
import com.wultra.android.digitalonboarding.documentscanning.DocumentScanningSession
import com.wultra.android.digitalonboarding.documentscanning.WDODocumentScanActivity
import com.wultra.android.digitalonboarding.documentscanning.toVerifyCameraSettings
import com.wultra.android.digitalonboarding.documentscanning.toVerifySdkSettings
import com.wultra.android.digitalonboarding.documentscanning.toVerifySessionSettings
import com.wultra.android.digitalonboarding.documentscanning.toVerifyUiSettings
import com.wultra.android.digitalonboarding.documentscanning.toVerifyUxSettings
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
 * @param configuration Scanner configuration.
 * @param progressCallback Optional progress listener.
 * @throws WDODocumentScanningException if the scan or upload cannot complete.
 */
@MainThread
@OptIn(WDOCustomIntegrationApi::class)
suspend fun VerificationService.scanDocument(
    activity: ComponentActivity,
    configuration: WDODocumentScanningConfiguration = WDODocumentScanningConfiguration(),
    progressCallback: ((WDODocumentScanningStatus) -> Unit)? = null
): VerificationService.Success {
    val backend = VerificationServiceDocumentScanningBackend(this)
    val appContext = integrationAppContext
    return DocumentScanningFlow(backend, configuration.documents) { licenseKey ->
        val sdkSettings = configuration.sdkSettings.toVerifySdkSettings(licenseKey)
        val sdk = BlinkIdVerifySdk.initializeSdk(appContext, sdkSettings).getOrThrow()
        BlinkIdVerifyDocumentScanningSession(
            activity = activity,
            sdk = sdk,
            configuration = configuration
        )
    }.run(progressCallback)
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

private class BlinkIdVerifyDocumentScanningSession(
    private val activity: ComponentActivity,
    private val sdk: BlinkIdVerifySdk,
    private val configuration: WDODocumentScanningConfiguration
) : DocumentScanningSession {
    override suspend fun scan(): CapturedDocument? {
        val deferred = CompletableDeferred<BlinkIdVerifyCaptureResult?>()
        val activeSession = ActiveScanSession(
            sdk = sdk,
            sessionSettings = configuration.sessionSettings.toVerifySessionSettings(),
            uxSettings = configuration.uxSettings.toVerifyUxSettings(),
            uiSettings = configuration.uiSettings.toVerifyUiSettings(),
            cameraSettings = configuration.cameraSettings.toVerifyCameraSettings(),
            result = deferred
        )
        val sessionId = DocumentScanSessionStore.put(activeSession)
        val captureResult = try {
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
            extractCapturedSides(captureResult)
        }
        return CapturedDocument(sides = sides)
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
}

internal fun extractCapturedSides(
    result: BlinkIdVerifyCaptureResult,
    rotateJpeg: (ByteArray, Int) -> ByteArray = ::rotateJpegBytes
): List<CapturedSide> = extractCapturedSides(
    frontCameraFrame = result.frontCameraFrame,
    backCameraFrame = result.backCameraFrame,
    rotateJpeg = rotateJpeg
)

internal fun extractCapturedSides(
    frontCameraFrame: EncodedImage?,
    backCameraFrame: EncodedImage?,
    rotateJpeg: (ByteArray, Int) -> ByteArray = ::rotateJpegBytes
): List<CapturedSide> {
    val frames = listOf(
        frontCameraFrame to DocumentSide.FRONT,
        backCameraFrame to DocumentSide.BACK
    )
    return frames.mapNotNull { (frame, side) ->
        frame ?: return@mapNotNull null
        CapturedSide(side, normalizeEncodedImage(frame, rotateJpeg))
    }
}

private fun normalizeEncodedImage(
    image: EncodedImage,
    rotateJpeg: (ByteArray, Int) -> ByteArray
): ByteArray {
    if (image.jpegBytes.isEmpty()) return ByteArray(0)
    if (image.orientation == ImageRotation.Rotation0) return image.jpegBytes
    return rotateJpeg(image.jpegBytes, image.orientation.toDegrees())
}

private fun rotateJpegBytes(jpegBytes: ByteArray, degrees: Int): ByteArray {
    val source = BitmapFactory.decodeByteArray(jpegBytes, 0, jpegBytes.size) ?: return ByteArray(0)
    val rotated = try {
        val matrix = Matrix().apply { postRotate(degrees.toFloat()) }
        Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
    } finally {
        source.recycle()
    }
    return try {
        val output = ByteArrayOutputStream()
        if (rotated.compress(Bitmap.CompressFormat.JPEG, JPEG_COMPRESSION_QUALITY, output)) {
            output.toByteArray()
        } else {
            ByteArray(0)
        }
    } finally {
        rotated.recycle()
    }
}
