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
import com.wultra.android.digitalonboarding.documentverify.ActiveVerifySession
import com.wultra.android.digitalonboarding.documentverify.CapturedVerifyDocument
import com.wultra.android.digitalonboarding.documentverify.CapturedVerifySide
import com.wultra.android.digitalonboarding.documentverify.DocumentVerifyBackend
import com.wultra.android.digitalonboarding.documentverify.DocumentVerifyFlow
import com.wultra.android.digitalonboarding.documentverify.DocumentVerifySession
import com.wultra.android.digitalonboarding.documentverify.DocumentVerifySessionStore
import com.wultra.android.digitalonboarding.documentverify.WDODocumentVerifyActivity
import com.wultra.android.digitalonboarding.documentverify.toVerifyCameraSettings
import com.wultra.android.digitalonboarding.documentverify.toVerifySdkSettings
import com.wultra.android.digitalonboarding.documentverify.toVerifySessionSettings
import com.wultra.android.digitalonboarding.documentverify.toVerifyUiSettings
import com.wultra.android.digitalonboarding.documentverify.toVerifyUxSettings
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
 * Runs a BlinkID Verify document scan for the next pending document and uploads the captured sides.
 *
 * Fetch [VerificationService.status] and select document types first, then invoke this function
 * when the returned state is `SCAN_DOCUMENT`. The coroutine must be called on the main thread.
 * If verification advances or the app replaces the selection during capture, the scan is not uploaded.
 *
 * @param activity Host activity used to launch the internal scanning screen.
 * @param configuration Scanner configuration.
 * @param progressCallback Optional progress listener.
 * @throws WDODocumentVerifyException if the scan or upload cannot complete.
 */
@MainThread
@OptIn(WDOCustomIntegrationApi::class)
suspend fun VerificationService.scanDocumentVerify(
    activity: ComponentActivity,
    configuration: WDODocumentVerifyConfiguration = WDODocumentVerifyConfiguration(),
    progressCallback: ((WDODocumentVerifyStatus) -> Unit)? = null
): VerificationService.Success {
    val backend = VerificationServiceDocumentVerifyBackend(this)
    val appContext = integrationAppContext
    return DocumentVerifyFlow(backend, configuration.documents) { licenseKey ->
        val sdkSettings = configuration.sdkSettings.toVerifySdkSettings(licenseKey)
        val sdk = BlinkIdVerifySdk.initializeSdk(appContext, sdkSettings).getOrThrow()
        BlinkIdVerifyDocumentSession(
            activity = activity,
            sdk = sdk,
            configuration = configuration
        )
    }.run(progressCallback)
}

@OptIn(WDOCustomIntegrationApi::class)
private class VerificationServiceDocumentVerifyBackend(
    private val service: VerificationService
) : DocumentVerifyBackend {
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

private class BlinkIdVerifyDocumentSession(
    private val activity: ComponentActivity,
    private val sdk: BlinkIdVerifySdk,
    private val configuration: WDODocumentVerifyConfiguration
) : DocumentVerifySession {
    override suspend fun scan(): CapturedVerifyDocument? {
        val deferred = CompletableDeferred<BlinkIdVerifyCaptureResult?>()
        val activeSession = ActiveVerifySession(
            sdk = sdk,
            sessionSettings = configuration.sessionSettings.toVerifySessionSettings(),
            uxSettings = configuration.uxSettings.toVerifyUxSettings(),
            uiSettings = configuration.uiSettings.toVerifyUiSettings(),
            cameraSettings = configuration.cameraSettings.toVerifyCameraSettings(),
            result = deferred
        )
        val sessionId = DocumentVerifySessionStore.put(activeSession)
        val captureResult = try {
            withContext(Dispatchers.Main.immediate) {
                if (activity.isFinishing || activity.isDestroyed) {
                    throw WDODocumentVerifyException(WDODocumentVerifyException.Reason.INVALID_STATE)
                }
                activity.startActivity(WDODocumentVerifyActivity.createIntent(activity, sessionId))
            }
            deferred.await()
        } finally {
            DocumentVerifySessionStore.remove(sessionId)
            deferred.cancel()
        } ?: return null

        val sides = withContext(Dispatchers.Default) {
            extractCapturedVerifySides(captureResult)
        }
        return CapturedVerifyDocument(sides = sides)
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

internal fun extractCapturedVerifySides(
    result: BlinkIdVerifyCaptureResult,
    rotateJpeg: (ByteArray, Int) -> ByteArray = ::rotateVerifyJpegBytes
): List<CapturedVerifySide> = extractCapturedVerifySides(
    frontCameraFrame = result.frontCameraFrame,
    backCameraFrame = result.backCameraFrame,
    rotateJpeg = rotateJpeg
)

internal fun extractCapturedVerifySides(
    frontCameraFrame: EncodedImage?,
    backCameraFrame: EncodedImage?,
    rotateJpeg: (ByteArray, Int) -> ByteArray = ::rotateVerifyJpegBytes
): List<CapturedVerifySide> {
    val frames = listOf(
        frontCameraFrame to DocumentSide.FRONT,
        backCameraFrame to DocumentSide.BACK
    )
    return frames.mapNotNull { (frame, side) ->
        frame ?: return@mapNotNull null
        CapturedVerifySide(side, normalizeVerifyEncodedImage(frame, rotateJpeg))
    }
}

private fun normalizeVerifyEncodedImage(
    image: EncodedImage,
    rotateJpeg: (ByteArray, Int) -> ByteArray
): ByteArray {
    if (image.jpegBytes.isEmpty()) return ByteArray(0)
    if (image.orientation == ImageRotation.Rotation0) return image.jpegBytes
    return rotateJpeg(image.jpegBytes, image.orientation.toDegrees())
}

private fun rotateVerifyJpegBytes(jpegBytes: ByteArray, degrees: Int): ByteArray {
    if (degrees % 360 == 0) return jpegBytes
    val source = BitmapFactory.decodeByteArray(jpegBytes, 0, jpegBytes.size) ?: return ByteArray(0)
    val rotated = try {
        val matrix = Matrix().apply { postRotate(degrees.toFloat()) }
        Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
    } catch (e: Throwable) {
        source.recycle()
        throw e
    }
    if (rotated !== source) {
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
