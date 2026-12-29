/*
 * Copyright 2026 Wultra s.r.o.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at http://www.apache.org/licenses/LICENSE-2.0
 */

package com.wultra.android.digitalonboarding

import android.content.Context
import android.view.View
import androidx.annotation.MainThread

/** Builds an app-supplied screen around the SDK-managed document scanner. */
fun interface WDODocumentCaptureUi {
    /**
     * Return a new, unattached root view containing [scannerView], or return [scannerView] itself.
     * Keep the scanner visible and attached for the duration of capture; it handles camera
     * permissions, preview, scan guidance, and capture. Use [cancel] to abandon the scan.
     *
     * Called on the main thread with the capture activity's [context] each time the activity
     * is created, including after configuration changes. Do not retain the views or callbacks
     * after the activity is destroyed.
     */
    @MainThread
    fun createView(context: Context, scannerView: View, cancel: () -> Unit): View
}
