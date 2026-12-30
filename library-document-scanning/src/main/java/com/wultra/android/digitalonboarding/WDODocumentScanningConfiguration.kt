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

import androidx.annotation.ColorInt
import androidx.annotation.StringRes
import com.wultra.android.digitalonboarding.networking.model.ConfigurationDocuments

/**
 * Configuration for [VerificationService.scanDocument].
 *
 * All settings are provider-neutral so host apps do not need direct vendor SDK imports.
 */
class WDODocumentScanningConfiguration(
    val sdkSettings: SdkSettings = SdkSettings(),
    val sessionSettings: SessionSettings = SessionSettings(),
    val uxSettings: UxSettings = UxSettings(),
    val uiSettings: UiSettings = UiSettings(),
    val cameraSettings: CameraSettings = CameraSettings(),
    /** Document requirements from the current process configuration, used to check issuing countries. */
    val documents: ConfigurationDocuments? = null
) {
    /** Timeout settings for SDK resource downloads. */
    class RequestTimeout(
        val connectionTimeoutMillis: Long,
        val writeTimeoutMillis: Long,
        val readTimeoutMillis: Long
    )

    /** SDK initialization settings. The license key is retrieved internally by WDO. */
    class SdkSettings(
        val licensee: String? = null,
        val downloadResources: Boolean = true,
        val resourceDownloadUrl: String? = null,
        val localResourcesFolder: String? = null,
        val resourceRequestTimeout: RequestTimeout? = null,
        val checkForOtaUpdates: Boolean = false,
        val strictOtaUpdates: Boolean = false,
        val otaDownloadUrl: String? = null,
        val otaLocalFolder: String? = null,
        val otaRequestTimeout: RequestTimeout? = null,
        val microblinkProxyUrl: String? = null
    )

    /** Source of images passed to the scanning session. */
    enum class InputImageSource {
        VIDEO,
        PHOTO
    }

    /** Single-side or automatic multi-side scanning mode. */
    enum class ScanningMode {
        SINGLE,
        AUTOMATIC
    }

    /** Cropping strategy for captured input images. */
    enum class InputImageCropType {
        NOT_CROPPED,
        UNKNOWN,
        CROPPED
    }

    /** Sensitivity level for quality checks such as blur, glare, and tilt. */
    enum class SensitivityLevel {
        OFF,
        LOW,
        MID,
        HIGH
    }

    /** Strategy for selecting the best input image frame. */
    enum class InputImageSelectionStrategy {
        SINGLE_IMAGE,
        OPTIMIZE_FOR_SPEED,
        BALANCED,
        OPTIMIZE_FOR_QUALITY
    }

    /** Document capture and image-quality settings. */
    class DocumentCaptureSettings(
        val cropType: InputImageCropType? = null,
        val unsupportedDocumentsAllowed: Boolean? = null,
        val secondSideWithNoExtractableDataSkipped: Boolean? = null,
        val passportDataPageScanOnly: Boolean? = null,
        val faceImagePresenceMandatory: Boolean? = null,
        val inputImageMargin: Float? = null,
        val dotsPerInch: Int? = null,
        val extensionFactor: Float? = null,
        /** Sensitivity of captured-image quality detection, not a camera preview effect. */
        val blurSensitivityLevel: SensitivityLevel? = null,
        val rejectBlurredImages: Boolean? = null,
        val glareSensitivityLevel: SensitivityLevel? = null,
        val rejectGlareImages: Boolean? = null,
        val tiltSensitivityLevel: SensitivityLevel? = null,
        val rejectPoorLightingImages: Boolean? = null,
        val rejectHandOcclusionImages: Boolean? = null,
        val inputImageSelectionStrategy: InputImageSelectionStrategy? = null
    )

    /** Barcode extraction settings. */
    class BarcodeSettings(
        val presenceMandatory: Boolean? = null,
        val pdf417Enabled: Boolean? = null,
        val qrEnabled: Boolean? = null,
        val upceEnabled: Boolean? = null,
        val upcaEnabled: Boolean? = null,
        val code128Enabled: Boolean? = null,
        val code39Enabled: Boolean? = null,
        val ean8Enabled: Boolean? = null,
        val ean13Enabled: Boolean? = null,
        val itfEnabled: Boolean? = null,
        val dataMatrixEnabled: Boolean? = null,
        val aztecEnabled: Boolean? = null
    )

    /** Machine Readable Zone (MRZ) extraction settings. */
    class MrzSettings(
        val presenceMandatory: Boolean? = null
    )

    /** Visual Inspection Zone (VIZ) extraction settings. */
    class VizSettings(
        val presenceMandatory: Boolean? = null,
        val characterValidationEnabled: Boolean? = null,
        val resultAggregationEnabled: Boolean? = null
    )

    /** Module-level scanning settings. */
    class ScanningSettings(
        val documentCapture: DocumentCaptureSettings = DocumentCaptureSettings(),
        val barcode: BarcodeSettings = BarcodeSettings(),
        val mrz: MrzSettings = MrzSettings(),
        val viz: VizSettings = VizSettings(),
        val maxAllowedMismatchesPerField: Int? = null
    ) {
        init {
            require(maxAllowedMismatchesPerField == null || maxAllowedMismatchesPerField >= 0) {
                "maxAllowedMismatchesPerField must be non-negative."
            }
        }
    }

    /** Session-level scanning settings. */
    class SessionSettings(
        val inputImageSource: InputImageSource = InputImageSource.VIDEO,
        val scanningMode: ScanningMode = ScanningMode.AUTOMATIC,
        val scanningSettings: ScanningSettings = ScanningSettings()
    )

    /** UX behavior settings for the camera scanning screen. */
    class UxSettings(
        val stepTimeoutDurationMillis: Long? = null,
        val inactivityTimeoutDurationMillis: Long? = null,
        val allowHapticFeedback: Boolean = true,
        val allowScanSound: Boolean = false,
        val passportOnly: Boolean = false,
        val helpTooltipShowDelayMillis: Long? = null,
        val helpTooltipHideDelayMillis: Long? = null
    )

    /** Color overrides for the scanner UI. */
    class UiColors(
        @ColorInt val helpButtonBackground: Int,
        @ColorInt val helpButton: Int,
        @ColorInt val helpTooltipBackground: Int,
        @ColorInt val helpTooltipText: Int
    )

    /** String resource overrides for scanning instructions. */
    class ScanningStrings(
        @StringRes val instructionsFirstSide: Int,
        @StringRes val instructionsSecondSide: Int,
        @StringRes val instructionsFlip: Int,
        @StringRes val instructionsNotFullyVisible: Int,
        @StringRes val instructionsTilted: Int,
        @StringRes val instructionsScanningWrongSide: Int,
        @StringRes val instructionsBlurDetected: Int,
        @StringRes val instructionsMoveFarther: Int,
        @StringRes val instructionsMoveCloser: Int,
        @StringRes val snackbarFlashlightWarning: Int
    )

    /** String resource overrides for accessibility labels. */
    class AccessibilityStrings(
        @StringRes val scanCompleted: Int,
        @StringRes val firstSideScanned: Int,
        @StringRes val previousPage: Int,
        @StringRes val nextPage: Int,
        @StringRes val showHelpScreens: Int,
        @StringRes val turnFlashlightOff: Int,
        @StringRes val turnFlashlightOn: Int,
        @StringRes val exitScanning: Int,
        @StringRes val flashlightOff: Int,
        @StringRes val flashlightOn: Int
    )

    /** UI customization for the scanner screen. */
    class UiSettings(
        val uiColors: UiColors? = null,
        val scanningStrings: ScanningStrings? = null,
        val accessibilityStrings: AccessibilityStrings? = null,
        val showOnboardingDialog: Boolean = false,
        val showHelpButton: Boolean = true,
        /** Opaque color that replaces the live camera preview without stopping capture. */
        @ColorInt val cameraPreviewMaskColor: Int? = null,
        val statusBar: SystemBarStyle? = null,
        val navigationBar: SystemBarStyle? = null
    ) {
        init {
            require(cameraPreviewMaskColor == null || cameraPreviewMaskColor ushr 24 == 0xff) {
                "cameraPreviewMaskColor must be opaque."
            }
        }
    }

    /** Appearance of an Android system bar in the scanner activity. */
    class SystemBarStyle(
        @ColorInt val backgroundColor: Int,
        val lightIcons: Boolean
    )

    /** Camera lens facing. */
    enum class CameraLensFacing {
        BACK,
        FRONT
    }

    /** Desired camera resolution. */
    enum class CameraResolution {
        RESOLUTION_720P,
        RESOLUTION_1080P,
        RESOLUTION_2160P,
        RESOLUTION_4320P
    }

    /** Desired camera aspect ratio. */
    enum class CameraAspectRatio {
        RATIO_16_9,
        RATIO_4_3
    }

    /** Camera settings for the scanning screen. */
    class CameraSettings(
        val lensFacing: CameraLensFacing = CameraLensFacing.BACK,
        val desiredResolution: CameraResolution = CameraResolution.RESOLUTION_2160P,
        val desiredAspectRatio: CameraAspectRatio? = null
    )
}
