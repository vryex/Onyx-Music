package com.metrolist.music.ui.player

import com.metrolist.music.constants.SonetPlayerLayout

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.metrolist.music.ui.utils.resize

/** Coordinates are relative to the artwork pane, so dragging the sheet doesn't restart the flight. */
@Stable
internal class PlayerArtworkPlacement {
    private var container: LayoutCoordinates? = null
    private var target: LayoutCoordinates? = null
    var bounds by mutableStateOf(Rect.Zero)
        private set

    fun placeContainer(coordinates: LayoutCoordinates) {
        container = coordinates
        update()
    }

    fun placeTarget(coordinates: LayoutCoordinates) {
        target = coordinates
        update()
    }

    private fun update() {
        val source = container ?: return
        val destination = target ?: return
        if (source.isAttached && destination.isAttached) {
            bounds = source.localBoundingBoxOf(destination, clipBounds = false)
        }
    }
}

@Composable
internal fun PlayerArtwork(
    url: String,
    placeholder: Painter?,
    mix: State<Float>,
    placement: PlayerArtworkPlacement,
    layout: SonetPlayerLayout,
    visibleInCoverMode: Boolean,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val artwork = remember(context, url) {
        ImageRequest.Builder(context).data(url.resize(960, 960)).crossfade(180).build()
    }
    BoxWithConstraints(modifier.onGloballyPositioned(placement::placeContainer)) {
        val inset = when (layout) {
            SonetPlayerLayout.CLASSIC -> 64.dp
            SonetPlayerLayout.IMMERSIVE -> 32.dp
            SonetPlayerLayout.ESSENTIAL -> 116.dp
        }
        val coverSize = minOf(maxWidth - inset, maxHeight - 16.dp, 440.dp).coerceAtLeast(0.dp)
        val coverLeft = (maxWidth - coverSize) / 2
        val coverTop = (maxHeight - coverSize) / 2
        AsyncImage(
            model = artwork,
            placeholder = placeholder,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.align(AbsoluteAlignment.TopLeft).size(coverSize).graphicsLayer {
                val progress = mix.value
                val target = placement.bounds
                val hasTarget = size.width > 0f && target.width > 0f
                val left = coverLeft.toPx()
                val top = coverTop.toPx()
                val scale = if (hasTarget) 1f + (target.width / size.width - 1f) * progress else 1f
                scaleX = scale
                scaleY = scale
                translationX = if (hasTarget) left + (target.left - left) * progress else left
                translationY = if (hasTarget) top + (target.top - top) * progress else top
                transformOrigin = TransformOrigin(0f, 0f)
                alpha = when {
                    !hasTarget && progress > 0f -> 0f
                    visibleInCoverMode -> 1f
                    else -> progress
                }
                val targetRadius = 9.dp / scale.coerceAtLeast(0.001f)
                shape = RoundedCornerShape(10.dp + (targetRadius - 10.dp) * progress)
                clip = true
            },
        )
    }
}
