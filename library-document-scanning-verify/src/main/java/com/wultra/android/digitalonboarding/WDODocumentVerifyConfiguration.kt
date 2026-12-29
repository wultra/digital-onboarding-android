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

/** Configuration for [VerificationService.scanDocumentVerify]. */
class WDODocumentVerifyConfiguration(
    val sdkSettings: SdkSettings = SdkSettings(),
    val sessionSettings: SessionSettings = SessionSettings(),
    val uxSettings: UxSettings = UxSettings(),
    val uiSettings: UiSettings = UiSettings(),
    val cameraSettings: CameraSettings = CameraSettings(),
    /** Document requirements from the current process configuration, used to validate expected sides. */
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
        val microblinkProxyUrl: String? = null
    )

    /** Source of images passed to the scanning session. */
    enum class InputImageSource {
        VIDEO,
        PHOTO
    }

    /** Strictness level for image quality checks. */
    enum class MatchLevel {
        DISABLED,
        LEVEL_1,
        LEVEL_2,
        LEVEL_3,
        LEVEL_4,
        LEVEL_5,
        LEVEL_6,
        LEVEL_7,
        LEVEL_8,
        LEVEL_9,
        LEVEL_10
    }

    /** Determines how image quality issues affect capture acceptance. */
    enum class ImageQualityInterpretation {
        IGNORE,
        CONSERVATIVE,
        HIGH_ASSURANCE,
        HIGH_CONVERSION,
        VERY_HIGH_CONVERSION
    }

    /** Image quality constraints applied during capture. */
    class ImageQualitySettings(
        val blurMatchLevel: MatchLevel? = null,
        val glareMatchLevel: MatchLevel? = null,
        val lightingMatchLevel: MatchLevel? = null,
        val sharpnessMatchLevel: MatchLevel? = null,
        val handOcclusionMatchLevel: MatchLevel? = null,
        val dpiMatchLevel: MatchLevel? = null,
        val tiltMatchLevel: MatchLevel? = null,
        val imageQualityInterpretation: ImageQualityInterpretation? = null
    )

    /** Capture behavior settings for the scanning session. */
    class ScanningSettings(
        val scanUnsupportedBack: Boolean? = null,
        val scanPassportDataPageOnly: Boolean? = null,
        val imageQualitySettings: ImageQualitySettings? = null
    )

    /** Session-level scanning settings. */
    class SessionSettings(
        val inputImageSource: InputImageSource = InputImageSource.VIDEO,
        val scanningSettings: ScanningSettings = ScanningSettings()
    )

    /** UX behavior settings for the camera scanning screen. */
    class UxSettings(
        val stepTimeoutDurationMillis: Long? = null,
        val inactivityTimeoutDurationMillis: Long? = null,
        val allowHapticFeedback: Boolean = true,
        val allowScanSound: Boolean = false,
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
        val showHelpButton: Boolean = true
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
