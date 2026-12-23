/*
 * Copyright 2026 Wultra s.r.o.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at http://www.apache.org/licenses/LICENSE-2.0
 */

package com.wultra.android.digitalonboarding.documentscanning

import com.microblink.blinkidverify.core.data.model.enums.ImageQualityInterpretation
import com.microblink.blinkidverify.core.data.model.enums.MatchLevel
import com.microblink.blinkidverify.core.data.model.result.EncodedImage
import com.microblink.blinkidverify.core.image.ImageRotation
import com.microblink.blinkidverify.core.session.InputImageSource
import com.microblink.blinkidverify.ux.camera.CameraLensFacing
import com.microblink.blinkidverify.ux.camera.DesiredAspectRatio
import com.microblink.blinkidverify.ux.camera.Resolution
import com.wultra.android.digitalonboarding.DocumentSide
import com.wultra.android.digitalonboarding.WDODocumentScanningConfiguration
import com.wultra.android.digitalonboarding.WDODocumentScanningConfiguration.CameraAspectRatio
import com.wultra.android.digitalonboarding.WDODocumentScanningConfiguration.CameraSettings
import com.wultra.android.digitalonboarding.WDODocumentScanningConfiguration.ImageQualitySettings
import com.wultra.android.digitalonboarding.WDODocumentScanningConfiguration.RequestTimeout
import com.wultra.android.digitalonboarding.WDODocumentScanningConfiguration.ScanningSettings
import com.wultra.android.digitalonboarding.WDODocumentScanningConfiguration.SdkSettings
import com.wultra.android.digitalonboarding.WDODocumentScanningConfiguration.SessionSettings
import com.wultra.android.digitalonboarding.WDODocumentScanningConfiguration.UxSettings
import com.wultra.android.digitalonboarding.extractCapturedSides
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Duration.Companion.milliseconds

class DocumentScanningConfigurationTest {
    @Test
    fun `sdk settings preserve license key and custom overrides`() {
        val mapped = SdkSettings(
            licensee = "wultra",
            downloadResources = false,
            resourceDownloadUrl = "https://example.invalid/resources",
            localResourcesFolder = "verify-res",
            resourceRequestTimeout = RequestTimeout(1000, 2000, 3000),
            microblinkProxyUrl = "https://proxy.example.invalid"
        ).toVerifySdkSettings("test-license-key")

        assertEquals("test-license-key", mapped.licenseKey)
        assertEquals("wultra", mapped.licensee)
        assertFalse(mapped.downloadResources)
        assertEquals("https://example.invalid/resources", mapped.resourceDownloadUrl)
        assertEquals("verify-res", mapped.resourceLocalFolder)
        assertEquals(1000.milliseconds, mapped.resourceRequestTimeout.connectionTimeout)
        assertEquals(2000.milliseconds, mapped.resourceRequestTimeout.writeTimeout)
        assertEquals(3000.milliseconds, mapped.resourceRequestTimeout.readTimeout)
        assertEquals("https://proxy.example.invalid", mapped.microblinkProxyUrl)
    }

    @Test
    fun `session and image quality settings map to BlinkID Verify settings`() {
        val mapped = SessionSettings(
            inputImageSource = WDODocumentScanningConfiguration.InputImageSource.PHOTO,
            scanningSettings = ScanningSettings(
                scanUnsupportedBack = true,
                scanPassportDataPageOnly = false,
                imageQualitySettings = ImageQualitySettings(
                    blurMatchLevel = WDODocumentScanningConfiguration.MatchLevel.LEVEL_7,
                    glareMatchLevel = WDODocumentScanningConfiguration.MatchLevel.DISABLED,
                    lightingMatchLevel = WDODocumentScanningConfiguration.MatchLevel.LEVEL_3,
                    sharpnessMatchLevel = WDODocumentScanningConfiguration.MatchLevel.LEVEL_5,
                    handOcclusionMatchLevel = WDODocumentScanningConfiguration.MatchLevel.LEVEL_9,
                    dpiMatchLevel = WDODocumentScanningConfiguration.MatchLevel.LEVEL_2,
                    tiltMatchLevel = WDODocumentScanningConfiguration.MatchLevel.LEVEL_10,
                    imageQualityInterpretation = WDODocumentScanningConfiguration.ImageQualityInterpretation.HIGH_ASSURANCE
                )
            )
        ).toVerifySessionSettings()

        assertEquals(InputImageSource.Photo, mapped.inputImageSource)
        assertEquals(true, mapped.scanningSettings.scanUnsupportedBack)
        assertEquals(false, mapped.scanningSettings.scanPassportDataPageOnly)
        val quality = requireNotNull(mapped.scanningSettings.imageQualitySettings)
        assertEquals(MatchLevel.Level7, quality.blurMatchLevel)
        assertEquals(MatchLevel.Disabled, quality.glareMatchLevel)
        assertEquals(MatchLevel.Level3, quality.lightingMatchLevel)
        assertEquals(MatchLevel.Level5, quality.sharpnessMatchLevel)
        assertEquals(MatchLevel.Level9, quality.handOcclusionMatchLevel)
        assertEquals(MatchLevel.Level2, quality.dpiMatchLevel)
        assertEquals(MatchLevel.Level10, quality.tiltMatchLevel)
        assertEquals(ImageQualityInterpretation.HighAssurance, quality.imageQualityInterpretation)
    }

    @Test
    fun `default session settings map cleanly with null overrides`() {
        val mapped = WDODocumentScanningConfiguration().sessionSettings.toVerifySessionSettings()
        assertEquals(InputImageSource.Video, mapped.inputImageSource)
        assertNull(mapped.scanningSettings.scanUnsupportedBack)
        assertNull(mapped.scanningSettings.scanPassportDataPageOnly)
        assertNull(mapped.scanningSettings.imageQualitySettings)
    }

    @Test
    fun `ux and camera settings map configured values`() {
        val ux = UxSettings(
            stepTimeoutDurationMillis = 12_000,
            inactivityTimeoutDurationMillis = 25_000,
            allowHapticFeedback = false,
            allowScanSound = true,
            helpTooltipShowDelayMillis = 4_000,
            helpTooltipHideDelayMillis = 6_000
        ).toVerifyUxSettings()

        assertEquals(12_000.milliseconds, ux.stepTimeoutDuration)
        assertEquals(25_000.milliseconds, ux.inactivityTimeoutDuration)
        assertFalse(ux.allowHapticFeedback)
        assertTrue(ux.allowScanSound)
        assertEquals(4_000.milliseconds, ux.helpTooltipShowDelay)
        assertEquals(6_000.milliseconds, ux.helpTooltipHideDelay)

        val camera = CameraSettings(
            lensFacing = WDODocumentScanningConfiguration.CameraLensFacing.FRONT,
            desiredResolution = WDODocumentScanningConfiguration.CameraResolution.RESOLUTION_1080P,
            desiredAspectRatio = CameraAspectRatio.RATIO_4_3
        ).toVerifyCameraSettings()

        assertEquals(CameraLensFacing.LensFacingFront, camera.lensFacing)
        assertEquals(Resolution.Resolution1080p, camera.desiredResolution)
        assertEquals(DesiredAspectRatio.RATIO_4_3, camera.desiredAspectRatio)
    }

    @Test
    fun `extractCapturedSides keeps upright JPEGs unchanged and rotates non-zero orientations`() {
        val frontBytes = byteArrayOf(1, 2, 3)
        val backBytes = byteArrayOf(4, 5, 6)
        val rotations = mutableListOf<Int>()

        val sides = extractCapturedSides(
            frontCameraFrame = EncodedImage(frontBytes, ImageRotation.Rotation0),
            backCameraFrame = EncodedImage(backBytes, ImageRotation.Rotation90)
        ) { bytes, degrees ->
            rotations.add(degrees)
            bytes.reversedArray()
        }

        assertEquals(2, sides.size)
        assertEquals(DocumentSide.FRONT, sides[0].side)
        assertArrayEquals(frontBytes, sides[0].jpeg)
        assertEquals(DocumentSide.BACK, sides[1].side)
        assertArrayEquals(byteArrayOf(6, 5, 4), sides[1].jpeg)
        assertEquals(listOf(90), rotations)
    }

    @Test
    fun `extractCapturedSides omits missing back frame and skips rotation for empty payloads`() {
        var rotationCalls = 0

        val sides = extractCapturedSides(
            frontCameraFrame = EncodedImage(ByteArray(0), ImageRotation.Rotation180),
            backCameraFrame = null
        ) { bytes, _ ->
            rotationCalls++
            bytes
        }

        assertEquals(1, sides.size)
        assertEquals(DocumentSide.FRONT, sides[0].side)
        assertTrue(sides[0].jpeg.isEmpty())
        assertEquals(0, rotationCalls)
    }
}
