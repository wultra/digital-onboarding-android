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

import android.graphics.Bitmap
import android.graphics.drawable.Drawable

/**
 * Presence-check configuration. Null option values retain the provider's defaults.
 *
 * Certificate values are base64-encoded SHA-256 subject public key information hashes.
 *
 * @param url Streaming URL used when the server does not supply one. Null uses the SDK default.
 */
class WDOPresenceCheckConfiguration(
    val url: String? = null,
    val options: Options = Options()
) {
    class Options(
        var title: String? = null,
        var titleTextColor: Int? = null,
        var headerBackgroundColor: Int? = null,
        var filter: Filter? = null,
        var surroundColor: Int? = null,
        var font: Font? = null,
        var logo: Icon? = null,
        var enableScreenshots: Boolean? = null,
        var closeButton: CloseButton? = null,
        var promptTextColor: Int? = null,
        var promptBackgroundColor: Int? = null,
        var promptRoundedCorners: Boolean? = null,
        var disableExteriorEffects: Boolean? = null,
        var certificates: List<String>? = null,
        var timeoutSecs: Int? = null,
        var genuinePresenceAssurance: GenuinePresenceAssurance = GenuinePresenceAssurance(),
        var livenessAssurance: LivenessAssurance = LivenessAssurance()
    )

    sealed class Filter {
        class Natural(val style: NaturalStyle = NaturalStyle.CLEAR) : Filter()
        class LineDrawing(
            val style: LineDrawingStyle,
            val foregroundColor: Int,
            val backgroundColor: Int
        ) : Filter()
    }

    enum class NaturalStyle { CLEAR, BLUR }
    enum class LineDrawingStyle { CLASSIC, SHADED, VIBRANT }

    sealed class Font {
        class Path(val path: String) : Font()
        class Resource(val resourceId: Int) : Font()
    }

    sealed class Icon {
        class BitmapIcon(val bitmap: Bitmap) : Icon()
        class DrawableIcon(val drawable: Drawable) : Icon()
        class Resource(val resourceId: Int) : Icon()
    }

    class CloseButton(
        var icon: Icon? = null,
        var colorTint: Int? = null
    )

    class GenuinePresenceAssurance(
        var readyOvalStrokeColor: Int? = null,
        var notReadyOvalStrokeColor: Int? = null,
        var controlYPosition: Boolean? = null,
        var controlXPosition: Boolean? = null,
        var scanningPrompts: Boolean? = null,
        var vibrationEnabled: Boolean? = null,
        var soundEnabled: Boolean? = null,
        var colorEnabled: Boolean? = null
    )

    class LivenessAssurance(
        var ovalStrokeColor: Int? = null,
        var completedOvalStrokeColor: Int? = null
    )
}
