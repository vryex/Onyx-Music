/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.music.ui.theme

import android.os.Build
import android.view.WindowManager
import androidx.compose.foundation.background
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogWindowProvider
import com.kyant.backdrop.backdrops.LayerBackdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.metrolist.music.constants.SonetGlassIntensityKey
import com.metrolist.music.constants.SonetRefractionKey
import com.metrolist.music.utils.rememberPreference
import java.util.function.Consumer

@Stable
internal data class SonetGlass(
    val backdrop: LayerBackdrop? = null,
    val intensity: Int = 0,
    val refraction: Boolean = false,
)

internal val LocalSonetGlass = staticCompositionLocalOf { SonetGlass() }

@Composable
internal fun rememberSonetGlass(intensityOverride: Int? = null): SonetGlass {
    val strength by rememberPreference(SonetGlassIntensityKey, 2)
    val refraction by rememberPreference(SonetRefractionKey, true)
    val view = LocalView.current
    val intensity = (intensityOverride ?: strength).coerceIn(0, 3)
    val backdrop = if (intensity > 0 && Build.VERSION.SDK_INT >= 31 && view.isHardwareAccelerated) {
        rememberLayerBackdrop()
    } else null
    return remember(backdrop, intensity, refraction) { SonetGlass(backdrop, intensity, refraction) }
}

internal fun Modifier.sonetGlassSource(glass: SonetGlass): Modifier =
    glass.backdrop?.let { layerBackdrop(it) } ?: this

@Composable
internal fun Modifier.sonetGlass(
    shape: Shape,
    tint: Color,
): Modifier {
    val glass = LocalSonetGlass.current
    val backdrop = glass.backdrop ?: return clip(shape).background(tint)
    val blurRadius = with(LocalDensity.current) { (7 + glass.intensity * 3).dp.toPx() }
    val lensHeight = with(LocalDensity.current) { (8 + glass.intensity * 2).dp.toPx() }
    val surfaceAlpha = 0.53f + 0.05f * glass.intensity
    return drawBackdrop(
        backdrop = backdrop,
        shape = { shape },
        effects = {
            blur(blurRadius)
            if (glass.refraction && Build.VERSION.SDK_INT >= 33) {
                lens(refractionHeight = lensHeight, refractionAmount = lensHeight * 0.65f)
            }
        },
        highlight = null,
        shadow = null,
        onDrawSurface = { drawRect(tint.copy(alpha = surfaceAlpha)) },
    ).clip(shape)
}

/** Dialog content is hosted in another window, so it cannot sample the Compose layer. */
@Composable
internal fun sonetDialogColor(surface: Color): Color {
    val glass = LocalSonetGlass.current
    val window = (LocalView.current.parent as? DialogWindowProvider)?.window
    val blurRadius = with(LocalDensity.current) { (7 + glass.intensity * 3).dp.roundToPx() }
    var enabled by remember(window) { mutableStateOf(false) }
    if (Build.VERSION.SDK_INT >= 31 && window != null && glass.intensity > 0) {
        DisposableEffect(window, blurRadius) {
            val windowManager = window.windowManager
            val listener = Consumer<Boolean> { supported ->
                enabled = supported
                val params = window.attributes
                params.blurBehindRadius = if (supported) blurRadius else 0
                window.attributes = params
                if (supported) window.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
                else window.clearFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
            }
            windowManager.addCrossWindowBlurEnabledListener(listener)
            onDispose {
                windowManager.removeCrossWindowBlurEnabledListener(listener)
                listener.accept(false)
            }
        }
        if (enabled) return surface.copy(alpha = 0.77f)
    }
    return surface
}
