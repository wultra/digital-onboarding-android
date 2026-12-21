/*
 * Copyright 2026 Wultra s.r.o.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at http://www.apache.org/licenses/LICENSE-2.0
 */

package com.wultra.android.digitalonboarding.documentscanning

import com.wultra.android.digitalonboarding.WDODocumentScanningConfiguration.DocumentCaptureSettings
import com.wultra.android.digitalonboarding.WDODocumentScanningConfiguration.ScanningSettings
import org.junit.Assert.assertThrows
import org.junit.Test

class DocumentScanningConfigurationTest {
    @Test
    fun `negative mismatch limits are rejected before scanning`() {
        assertThrows(IllegalArgumentException::class.java) {
            ScanningSettings(maxAllowedMismatchesPerField = -1)
        }
    }

    @Test
    fun `disabling required input images is rejected before scanning`() {
        assertThrows(IllegalArgumentException::class.java) {
            DocumentCaptureSettings(returnInputImages = false)
        }
    }
}
