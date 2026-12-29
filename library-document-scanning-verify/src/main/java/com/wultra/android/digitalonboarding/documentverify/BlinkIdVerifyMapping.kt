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

import androidx.compose.ui.graphics.Color
import com.microblink.blinkidverify.core.BlinkIdVerifySdkSettings
import com.microblink.blinkidverify.core.capture.session.BlinkIdVerifyScanningSettings
import com.microblink.blinkidverify.core.capture.session.BlinkIdVerifySessionSettings
import com.microblink.blinkidverify.core.capture.session.ImageQualitySettings
import com.microblink.blinkidverify.core.data.model.enums.ImageQualityInterpretation
import com.microblink.blinkidverify.core.data.model.enums.MatchLevel
import com.microblink.blinkidverify.core.network.RequestTimeout
import com.microblink.blinkidverify.core.session.InputImageSource
import com.microblink.blinkidverify.ux.UiSettings
import com.microblink.blinkidverify.ux.camera.CameraLensFacing
import com.microblink.blinkidverify.ux.camera.CameraSettings
import com.microblink.blinkidverify.ux.camera.DesiredAspectRatio
import com.microblink.blinkidverify.ux.camera.Resolution
import com.microblink.blinkidverify.ux.capture.settings.VerifyUxSettings
import com.microblink.blinkidverify.ux.theme.AccessibilityStrings
import com.microblink.blinkidverify.ux.theme.ScanningStrings
import com.microblink.blinkidverify.ux.theme.SdkStrings
import com.microblink.blinkidverify.ux.theme.UiColors
import com.wultra.android.digitalonboarding.WDODocumentVerifyConfiguration
import kotlin.time.Duration.Companion.milliseconds

internal fun WDODocumentVerifyConfiguration.SdkSettings.toVerifySdkSettings(
    licenseKey: String
): BlinkIdVerifySdkSettings {
    val defaultSettings = BlinkIdVerifySdkSettings(licenseKey = licenseKey)
    return defaultSettings.copy(
        licensee = licensee,
        downloadResources = downloadResources,
        resourceDownloadUrl = resourceDownloadUrl ?: defaultSettings.resourceDownloadUrl,
        resourceLocalFolder = localResourcesFolder ?: defaultSettings.resourceLocalFolder,
        resourceRequestTimeout = resourceRequestTimeout?.toVerifyRequestTimeout() ?: defaultSettings.resourceRequestTimeout,
        microblinkProxyUrl = microblinkProxyUrl
    )
}

internal fun WDODocumentVerifyConfiguration.RequestTimeout.toVerifyRequestTimeout(): RequestTimeout =
    RequestTimeout(
        connectionTimeout = connectionTimeoutMillis.milliseconds,
        writeTimeout = writeTimeoutMillis.milliseconds,
        readTimeout = readTimeoutMillis.milliseconds
    )

internal fun WDODocumentVerifyConfiguration.SessionSettings.toVerifySessionSettings(): BlinkIdVerifySessionSettings {
    val mappedInputSource = when (inputImageSource) {
        WDODocumentVerifyConfiguration.InputImageSource.VIDEO -> InputImageSource.Video
        WDODocumentVerifyConfiguration.InputImageSource.PHOTO -> InputImageSource.Photo
    }
    return BlinkIdVerifySessionSettings(
        inputImageSource = mappedInputSource,
        scanningSettings = scanningSettings.toVerifyScanningSettings()
    )
}

internal fun WDODocumentVerifyConfiguration.ScanningSettings.toVerifyScanningSettings(): BlinkIdVerifyScanningSettings {
    return BlinkIdVerifyScanningSettings(
        scanUnsupportedBack = scanUnsupportedBack,
        scanPassportDataPageOnly = scanPassportDataPageOnly,
        imageQualitySettings = imageQualitySettings?.toVerifyImageQualitySettings()
    )
}

internal fun WDODocumentVerifyConfiguration.ImageQualitySettings.toVerifyImageQualitySettings(): ImageQualitySettings =
    ImageQualitySettings(
        blurMatchLevel = blurMatchLevel?.toVerifyMatchLevel(),
        glareMatchLevel = glareMatchLevel?.toVerifyMatchLevel(),
        lightingMatchLevel = lightingMatchLevel?.toVerifyMatchLevel(),
        sharpnessMatchLevel = sharpnessMatchLevel?.toVerifyMatchLevel(),
        handOcclusionMatchLevel = handOcclusionMatchLevel?.toVerifyMatchLevel(),
        dpiMatchLevel = dpiMatchLevel?.toVerifyMatchLevel(),
        tiltMatchLevel = tiltMatchLevel?.toVerifyMatchLevel(),
        imageQualityInterpretation = imageQualityInterpretation?.toVerifyImageQualityInterpretation()
    )

internal fun WDODocumentVerifyConfiguration.UxSettings.toVerifyUxSettings(): VerifyUxSettings {
    val defaultUx = VerifyUxSettings()
    return defaultUx.copy(
        stepTimeoutDuration = stepTimeoutDurationMillis?.milliseconds ?: defaultUx.stepTimeoutDuration,
        inactivityTimeoutDuration = inactivityTimeoutDurationMillis?.milliseconds ?: defaultUx.inactivityTimeoutDuration,
        allowHapticFeedback = allowHapticFeedback,
        allowScanSound = allowScanSound,
        helpTooltipShowDelay = helpTooltipShowDelayMillis?.milliseconds ?: defaultUx.helpTooltipShowDelay,
        helpTooltipHideDelay = helpTooltipHideDelayMillis?.milliseconds ?: defaultUx.helpTooltipHideDelay
    )
}

internal fun WDODocumentVerifyConfiguration.UiSettings.toVerifyUiSettings(): UiSettings {
    val defaultUi = UiSettings()
    val mappedColors = uiColors?.let {
        UiColors(
            helpButtonBackground = Color(it.helpButtonBackground),
            helpButton = Color(it.helpButton),
            helpTooltipBackground = Color(it.helpTooltipBackground),
            helpTooltipText = Color(it.helpTooltipText)
        )
    }
    val mappedStrings = if (scanningStrings != null || accessibilityStrings != null) {
        val defaultStrings = SdkStrings.Default
        val mappedScanning = scanningStrings?.let { s ->
            ScanningStrings(
                instructionsFirstSide = s.instructionsFirstSide,
                instructionsSecondSide = s.instructionsSecondSide,
                instructionsFlip = s.instructionsFlip,
                instructionsNotFullyVisible = s.instructionsNotFullyVisible,
                instructionsTilted = s.instructionsTilted,
                instructionsScanningWrongSide = s.instructionsScanningWrongSide,
                instructionsBlurDetected = s.instructionsBlurDetected,
                instructionsMoveFarther = s.instructionsMoveFarther,
                instructionsMoveCloser = s.instructionsMoveCloser,
                snackbarFlashlightWarning = s.snackbarFlashlightWarning
            )
        } ?: defaultStrings.scanningStrings
        val mappedAccessibility = accessibilityStrings?.let { a ->
            AccessibilityStrings(
                scanCompleted = a.scanCompleted,
                firstSideScanned = a.firstSideScanned,
                previousPage = a.previousPage,
                nextPage = a.nextPage,
                showHelpScreens = a.showHelpScreens,
                turnFlashlightOff = a.turnFlashlightOff,
                turnFlashlightOn = a.turnFlashlightOn,
                exitScanning = a.exitScanning,
                flashlightOff = a.flashlightOff,
                flashlightOn = a.flashlightOn
            )
        } ?: defaultStrings.accessibilityStrings
        SdkStrings(mappedScanning, mappedAccessibility)
    } else {
        null
    }
    return defaultUi.copy(
        uiColors = mappedColors ?: defaultUi.uiColors,
        sdkStrings = mappedStrings ?: defaultUi.sdkStrings,
        showOnboardingDialog = showOnboardingDialog,
        showHelpButton = showHelpButton
    )
}

internal fun WDODocumentVerifyConfiguration.CameraSettings.toVerifyCameraSettings(): CameraSettings {
    val defaultCamera = CameraSettings()
    val mappedLens = when (lensFacing) {
        WDODocumentVerifyConfiguration.CameraLensFacing.BACK -> CameraLensFacing.LensFacingBack
        WDODocumentVerifyConfiguration.CameraLensFacing.FRONT -> CameraLensFacing.LensFacingFront
    }
    val mappedResolution = when (desiredResolution) {
        WDODocumentVerifyConfiguration.CameraResolution.RESOLUTION_720P -> Resolution.Resolution720p
        WDODocumentVerifyConfiguration.CameraResolution.RESOLUTION_1080P -> Resolution.Resolution1080p
        WDODocumentVerifyConfiguration.CameraResolution.RESOLUTION_2160P -> Resolution.Resolution2160p
        WDODocumentVerifyConfiguration.CameraResolution.RESOLUTION_4320P -> Resolution.Resolution4320p
    }
    val mappedAspectRatio = desiredAspectRatio?.let {
        when (it) {
            WDODocumentVerifyConfiguration.CameraAspectRatio.RATIO_16_9 -> DesiredAspectRatio.RATIO_16_9
            WDODocumentVerifyConfiguration.CameraAspectRatio.RATIO_4_3 -> DesiredAspectRatio.RATIO_4_3
        }
    } ?: defaultCamera.desiredAspectRatio
    return defaultCamera.copy(
        lensFacing = mappedLens,
        desiredResolution = mappedResolution,
        desiredAspectRatio = mappedAspectRatio
    )
}

private fun WDODocumentVerifyConfiguration.MatchLevel.toVerifyMatchLevel(): MatchLevel = when (this) {
    WDODocumentVerifyConfiguration.MatchLevel.DISABLED -> MatchLevel.Disabled
    WDODocumentVerifyConfiguration.MatchLevel.LEVEL_1 -> MatchLevel.Level1
    WDODocumentVerifyConfiguration.MatchLevel.LEVEL_2 -> MatchLevel.Level2
    WDODocumentVerifyConfiguration.MatchLevel.LEVEL_3 -> MatchLevel.Level3
    WDODocumentVerifyConfiguration.MatchLevel.LEVEL_4 -> MatchLevel.Level4
    WDODocumentVerifyConfiguration.MatchLevel.LEVEL_5 -> MatchLevel.Level5
    WDODocumentVerifyConfiguration.MatchLevel.LEVEL_6 -> MatchLevel.Level6
    WDODocumentVerifyConfiguration.MatchLevel.LEVEL_7 -> MatchLevel.Level7
    WDODocumentVerifyConfiguration.MatchLevel.LEVEL_8 -> MatchLevel.Level8
    WDODocumentVerifyConfiguration.MatchLevel.LEVEL_9 -> MatchLevel.Level9
    WDODocumentVerifyConfiguration.MatchLevel.LEVEL_10 -> MatchLevel.Level10
}

private fun WDODocumentVerifyConfiguration.ImageQualityInterpretation.toVerifyImageQualityInterpretation(): ImageQualityInterpretation =
    when (this) {
        WDODocumentVerifyConfiguration.ImageQualityInterpretation.IGNORE -> ImageQualityInterpretation.Ignore
        WDODocumentVerifyConfiguration.ImageQualityInterpretation.CONSERVATIVE -> ImageQualityInterpretation.Conservative
        WDODocumentVerifyConfiguration.ImageQualityInterpretation.HIGH_ASSURANCE -> ImageQualityInterpretation.HighAssurance
        WDODocumentVerifyConfiguration.ImageQualityInterpretation.HIGH_CONVERSION -> ImageQualityInterpretation.HighConversion
        WDODocumentVerifyConfiguration.ImageQualityInterpretation.VERY_HIGH_CONVERSION -> ImageQualityInterpretation.VeryHighConversion
    }
