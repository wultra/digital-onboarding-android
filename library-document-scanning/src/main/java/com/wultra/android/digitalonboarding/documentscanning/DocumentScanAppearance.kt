/*
 * Copyright 2026 Wultra s.r.o.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at http://www.apache.org/licenses/LICENSE-2.0
 */

package com.wultra.android.digitalonboarding.documentscanning

import android.graphics.Color.TRANSPARENT
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.Window
import androidx.annotation.ColorInt
import androidx.camera.view.PreviewView
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.core.view.WindowCompat
import androidx.core.view.children
import androidx.core.view.doOnAttach
import androidx.core.view.doOnDetach
import com.wultra.android.digitalonboarding.WDODocumentScanningConfiguration.UiSettings

@Suppress("DEPRECATION")
internal fun Window.applyScannerSystemBars(settings: UiSettings) {
    if (settings.statusBar == null && settings.navigationBar == null) return

    WindowCompat.setDecorFitsSystemWindows(this, false)
    val controller = WindowCompat.getInsetsController(this, decorView)
    settings.statusBar?.let {
        statusBarColor = TRANSPARENT
        controller.isAppearanceLightStatusBars = !it.lightIcons
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) isStatusBarContrastEnforced = false
    }
    settings.navigationBar?.let {
        navigationBarColor = TRANSPARENT
        navigationBarDividerColor = TRANSPARENT
        controller.isAppearanceLightNavigationBars = !it.lightIcons
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) isNavigationBarContrastEnforced = false
    }
}

@Composable
internal fun ScannerSystemBarBackgrounds(settings: UiSettings, content: @Composable () -> Unit) {
    val statusBar = settings.statusBar
    val navigationBar = settings.navigationBar
    if (statusBar == null && navigationBar == null) {
        content()
        return
    }

    val statusInsets = WindowInsets.statusBars
    val navigationInsets = WindowInsets.navigationBars
    Box(
        Modifier
            .fillMaxSize()
            .drawBehind {
                statusBar?.let { drawInsetBackground(statusInsets, Color(it.backgroundColor)) }
                navigationBar?.let { drawInsetBackground(navigationInsets, Color(it.backgroundColor)) }
            }
            .windowInsetsPadding(WindowInsets.systemBars)
    ) {
        content()
    }
}

private fun DrawScope.drawInsetBackground(insets: WindowInsets, color: Color) {
    val top = insets.getTop(this).toFloat()
    val bottom = insets.getBottom(this).toFloat()
    val left = insets.getLeft(this, layoutDirection).toFloat()
    val right = insets.getRight(this, layoutDirection).toFloat()
    if (top > 0) drawRect(color, size = Size(size.width, top))
    if (bottom > 0) drawRect(color, Offset(0f, size.height - bottom), Size(size.width, bottom))
    if (left > 0) drawRect(color, size = Size(left, size.height))
    if (right > 0) drawRect(color, Offset(size.width - right, 0f), Size(right, size.height))
}

internal fun ViewGroup.maskCameraPreview(@ColorInt color: Int) {
    // Apply before the first frame and reapply if BlinkID recreates its CameraX preview.
    doOnAttach {
        val listener = ViewTreeObserver.OnPreDrawListener {
            applyPreviewForeground(color)
            true
        }
        val observer = viewTreeObserver
        observer.addOnPreDrawListener(listener)
        doOnDetach {
            if (observer.isAlive) observer.removeOnPreDrawListener(listener)
        }
    }
}

private fun ViewGroup.applyPreviewForeground(@ColorInt color: Int) {
    if (this is PreviewView) {
        if ((foreground as? ColorDrawable)?.color != color) foreground = ColorDrawable(color)
    } else {
        children.filterIsInstance<ViewGroup>().forEach { it.applyPreviewForeground(color) }
    }
}
