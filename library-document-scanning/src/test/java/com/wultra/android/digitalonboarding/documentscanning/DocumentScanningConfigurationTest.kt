/*
 * Copyright 2026 Wultra s.r.o.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at http://www.apache.org/licenses/LICENSE-2.0
 */

package com.wultra.android.digitalonboarding.documentscanning

import com.microblink.blinkid.core.result.DateResult
import com.microblink.blinkid.core.settings.SensitivityLevel
import com.microblink.blinkid.ux.theme.BlinkIdSdkStrings
import com.wultra.android.digitalonboarding.WDONativeDocumentScanningSettings
import com.wultra.android.digitalonboarding.WDODocumentScanningConfiguration
import com.wultra.android.digitalonboarding.WDODocumentScanningConfiguration.DocumentCaptureSettings
import com.wultra.android.digitalonboarding.WDODocumentScanningConfiguration.ScanningSettings
import com.wultra.android.digitalonboarding.WDODocumentScanningConfiguration.SessionSettings
import com.wultra.android.digitalonboarding.WDODocumentScanningConfiguration.UiSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class DocumentScanningConfigurationTest {
    @Test
    fun `negative mismatch limits are rejected before scanning`() {
        assertThrows(IllegalArgumentException::class.java) {
            ScanningSettings(maxAllowedMismatchesPerField = -1)
        }
    }

    @Test
    fun `scanner always requests upload images and supports a mandatory face`() {
        val settings = ScanningSettings(
            documentCapture = DocumentCaptureSettings(faceImagePresenceMandatory = true),
            maxAllowedMismatchesPerField = 0
        ).toBlinkIdScanningSettings()

        val capture = requireNotNull(settings.documentCaptureModule)
        assertTrue(capture.inputImageReturnEnabled)
        assertTrue(capture.faceImagePresenceMandatory)
        assertTrue(capture.faceImageExtractionEnabled)
        assertEquals(0u, settings.maxAllowedMismatchesPerField)
    }

    @Test
    fun `native settings can enable signature extraction without dropping WDO capture options`() {
        val settings = SessionSettings(
            scanningSettings = ScanningSettings(
                documentCapture = DocumentCaptureSettings(
                    blurSensitivityLevel = WDODocumentScanningConfiguration.SensitivityLevel.HIGH,
                    rejectBlurredImages = true
                )
            )
        ).toBlinkIdSessionSettings()
        val overrides = WDONativeDocumentScanningSettings(
            session = {
                it.copy(
                    scanningSettings = it.scanningSettings.copy(
                        vizModule = requireNotNull(it.scanningSettings.vizModule)
                            .copy(signatureImageExtractionEnabled = true)
                    )
                )
            }
        )

        val scanning = overrides.customizeSession(settings).scanningSettings
        val capture = requireNotNull(scanning.documentCaptureModule)
        assertTrue(requireNotNull(scanning.vizModule).signatureImageExtractionEnabled)
        assertTrue(capture.inputImageReturnEnabled)
        assertEquals(SensitivityLevel.High, capture.blurSensitivityLevel)
        assertEquals(true, capture.imageWithBlurRejected)
    }

    @Test
    fun `native settings cannot remove the images required for upload`() {
        val settings = SessionSettings().toBlinkIdSessionSettings()
        val overrides = WDONativeDocumentScanningSettings(
            session = { it.copy(scanningSettings = it.scanningSettings.copy(documentCaptureModule = null)) }
        )

        assertThrows(IllegalArgumentException::class.java) { overrides.customizeSession(settings) }
    }

    @Test
    fun `camera preview mask cannot be translucent`() {
        assertThrows(IllegalArgumentException::class.java) { UiSettings(cameraPreviewMaskColor = 0x7f000000) }
    }

    @Test
    fun `localization uses BlinkID strings and preserves vendor-only defaults`() {
        val settings = UiSettings(
            scanningStrings = WDODocumentScanningConfiguration.ScanningStrings(
                instructionsFirstSide = 100,
                instructionsSecondSide = 101,
                instructionsFlip = 102,
                instructionsNotFullyVisible = 103,
                instructionsTilted = 104,
                instructionsScanningWrongSide = 105,
                instructionsBlurDetected = 106,
                instructionsMoveFarther = 107,
                instructionsMoveCloser = 108,
                snackbarFlashlightWarning = 109
            )
        ).toBlinkIdUiSettings()

        val strings = settings.sdkStrings as BlinkIdSdkStrings
        assertEquals(106, strings.blinkIdScanningStrings.instructionsBlurDetected)
        assertEquals(
            BlinkIdSdkStrings.Default.blinkIdScanningStrings.instructionsGlareDetected,
            strings.blinkIdScanningStrings.instructionsGlareDetected
        )
    }

    @Test
    fun `missing OCR date is omitted but raw unreadable text is retained`() {
        assertNull(DateResult<String>(null, null, null, " ", false, false).toWdoDate())
        val rawDate = requireNotNull(DateResult<String>(null, null, null, "XX1200", false, false).toWdoDate())
        assertEquals("XX1200", rawDate.originalString)
    }
}
