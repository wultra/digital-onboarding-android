/*
 * Copyright 2026 Wultra s.r.o.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at http://www.apache.org/licenses/LICENSE-2.0
 */

package com.wultra.android.digitalonboarding.documentscanning

import com.microblink.blinkid.core.result.DateResult
import com.wultra.android.digitalonboarding.WDODocumentScanningConfiguration.DocumentCaptureSettings
import com.wultra.android.digitalonboarding.WDODocumentScanningConfiguration.ScanningSettings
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
    fun `missing OCR date is omitted but raw unreadable text is retained`() {
        assertNull(DateResult<String>(null, null, null, " ", false, false).toWdoDate())
        val rawDate = requireNotNull(DateResult<String>(null, null, null, "XX1200", false, false).toWdoDate())
        assertEquals("XX1200", rawDate.originalString)
    }
}
