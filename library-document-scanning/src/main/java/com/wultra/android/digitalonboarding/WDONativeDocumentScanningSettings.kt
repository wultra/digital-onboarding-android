/*
 * Copyright 2026 Wultra s.r.o.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at http://www.apache.org/licenses/LICENSE-2.0
 */

package com.wultra.android.digitalonboarding

import com.microblink.blinkid.core.session.BlinkIdSessionSettings
import com.microblink.blinkid.ux.UiSettings
import com.microblink.blinkid.ux.camera.CameraSettings
import com.microblink.blinkid.ux.settings.BlinkIdUxSettings

/**
 * Advanced customization for the `nativeSettings` overload of [VerificationService.scanDocument].
 *
 * Each transform receives the corresponding WDO configuration mapped to BlinkID. Return a
 * modified copy to retain any defaults you do not want to change. These types follow the BlinkID
 * version used by WDO and are not provider-neutral.
 */
class WDONativeDocumentScanningSettings(
    /** Session and scanner modules. Document capture and input image return must remain enabled. */
    val session: (BlinkIdSessionSettings) -> BlinkIdSessionSettings = { it },
    /** Scanner behavior, including document class filtering and result redaction. */
    val ux: (BlinkIdUxSettings) -> BlinkIdUxSettings = { it },
    /** Scanner colors, Material color scheme, typography, strings, and help dialogs. */
    val ui: (UiSettings) -> UiSettings = { it },
    val camera: (CameraSettings) -> CameraSettings = { it }
) {
    internal fun customizeSession(settings: BlinkIdSessionSettings): BlinkIdSessionSettings =
        session(settings).also {
            require(it.scanningSettings.documentCaptureModule?.inputImageReturnEnabled == true) {
                "Document capture and input image return must remain enabled for upload."
            }
        }
}
