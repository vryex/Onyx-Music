/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */
package com.metrolist.music.ui.component

import androidx.compose.ui.unit.Dp
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.metrolist.music.ui.utils.recommendationArtworkUrl
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import com.metrolist.music.ui.theme.rememberHomeArtistTint
import com.metrolist.music.ui.theme.rememberArtworkColor
import androidx.compose.ui.graphics.lerp
import com.metrolist.music.ui.utils.resize
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.metrolist.innertube.models.YTItem
import com.metrolist.music.R
import com.metrolist.music.constants.ThumbnailCornerRadius
import com.metrolist.music.ui.theme.onyxGlass
import com.metrolist.music.ui.theme.onArtworkColor
import com.metrolist.music.ui.theme.rememberArtworkTones

/** Onyx Liquid shared tokens: one radius for cards/controls, one for artwork. */
val OnyxRadius = 24.dp
val OnyxThumbnailRadius = ThumbnailCornerRadius

/** Cover accent with its legible on-color, using the player luminance rule. */
@Composable
fun rememberOnyxAccent(artworkUrl: String?): Pair<Color, Color> {
    val tones by rememberArtworkTones(artworkUrl?.resize(224, 224))
    return tones.accent to onArtworkColor(tones.accent)
}

@Composable
fun LiquidIconButton(
    icon: Int,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    emphasized: Boolean = false,
    enabled: Boolean = true,
    containerColor: Color? = null,
    contentColor: Color? = null,
    plain: Boolean = false,
    showBorder: Boolean = true,
    iconSize: androidx.compose.ui.unit.Dp = if (emphasized) 28.dp else 22.dp,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.96f else 1f, tween(130), label = "controlPress")
    val shape = RoundedCornerShape(24.dp)
    val accent = MaterialTheme.colorScheme.primary
    val surface = if (emphasized) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.surface
    Box(
        modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                alpha = if (enabled) 1f else 0.35f
            }
            .clip(shape)
            .then(
                if (plain && !emphasized) Modifier else Modifier
                    .background(containerColor ?: surface)
                    .then(
                        if (showBorder) Modifier.border(1.dp, accent.copy(alpha = if (emphasized) 0.55f else 0.18f), shape)
                        else Modifier,
                    ),
            )
            .clickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                enabled = enabled,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painterResource(icon), description,
            tint = contentColor ?: MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.size(iconSize),
        )
    }
}

@Composable
private fun ObservatoryStars(modifier: Modifier = Modifier) {
    val tint = MaterialTheme.colorScheme.primary
    Canvas(modifier) {
        val stars = listOf(
            .06f to .27f, .14f to .73f, .22f to .13f, .31f to .56f,
            .41f to .09f, .52f to .85f, .64f to .18f, .72f to .64f,
            .81f to .11f, .9f to .47f, .96f to .8f,
        )
        stars.forEachIndexed { index, (x, y) ->
            drawCircle(tint.copy(alpha = if (index % 3 == 0) .65f else .28f),
                radius = if (index % 3 == 0) 1.3.dp.toPx() else .7.dp.toPx(),
                center = Offset(size.width * x, size.height * y))
        }
    }
}

@Composable
fun SonetCollectionPlayButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(modifier.heightIn(min = 48.dp), contentAlignment = Alignment.Center) {
        Box(
            Modifier.size(48.dp).clickable(role = Role.Button, onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier.size(42.dp).clip(CircleShape).background(MaterialTheme.colorScheme.onSurface),
                contentAlignment = Alignment.Center,
            ) {
                Icon(painterResource(R.drawable.play), stringResource(R.string.play),
                    Modifier.size(23.dp), tint = MaterialTheme.colorScheme.surface)
            }
        }
    }
}

@Composable
fun OnyxHomeHero(
    title: String?,
    artist: String?,
    artwork: String?,
    onPlay: () -> Unit,
    onExplore: () -> Unit,
    modifier: Modifier = Modifier,
    height: Dp = 164.dp,
) {
    var fallbackArt by remember(artwork) { mutableStateOf(false) }
    val artTone by rememberArtworkColor(artwork?.resize(224, 224))
        Box(
        modifier = modifier.height(height)
            .clip(RoundedCornerShape(12.dp))
            .background(artTone)
            .clickable(role = Role.Button, onClick = onExplore),
    ) {
        AsyncImage(
            model = if (fallbackArt) artwork else artwork?.recommendationArtworkUrl(),
            contentDescription = title,
            onError = { fallbackArt = true },
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(
                    0f to Color.Transparent,
                    .45f to Color.Transparent,
                    1f to Color.Black.copy(alpha = .90f),
                ),
            ),
        )
        Row(
            modifier = Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(18.dp),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(
                Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    title.orEmpty(), color = Color.White, style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold, maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    artist.orEmpty(), color = Color.White.copy(alpha = .76f),
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            Box(
                Modifier.size(48.dp).clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.22f))
                    .clickable(role = Role.Button, onClick = onPlay),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painterResource(R.drawable.play), contentDescription = stringResource(R.string.play),
                    tint = Color.White, modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

@Composable
fun OnyxQuickAccessItem(item: YTItem, isPinned: Boolean, modifier: Modifier = Modifier,
    isActive: Boolean = false, isPlaying: Boolean = false) {
    val artistTint = if (item is com.metrolist.innertube.models.ArtistItem) rememberHomeArtistTint(item.thumbnail) else null
    Row(modifier.clip(RoundedCornerShape(OnyxRadius))
        .then(
            if (artistTint != null) Modifier.background(artistTint)
            else Modifier.background(MaterialTheme.colorScheme.surface)
        )
        .padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
        ItemThumbnail(item.thumbnail, isActive, isPlaying, RoundedCornerShape(OnyxThumbnailRadius), Modifier.size(56.dp))
        Text(item.title, Modifier.weight(1f).padding(horizontal = 12.dp),
            style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (isPinned) Icon(painterResource(R.drawable.ic_push_pin), null, Modifier.size(16.dp),
            tint = MaterialTheme.colorScheme.primary)
    }
}

@Composable
fun OnyxCollectionCard(title: String, subtitle: String, icon: Int, onClick: (() -> Unit)? = null, modifier: Modifier = Modifier) {
    Column(
        modifier.onyxGlass(RoundedCornerShape(OnyxRadius), showBorder = false)
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(42.dp).onyxGlass(RoundedCornerShape(24.dp), emphasized = true, showBorder = false), contentAlignment = Alignment.Center) {
                Icon(painterResource(icon), null, Modifier.size(22.dp))
            }
            Icon(painterResource(R.drawable.arrow_forward), null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
fun OnyxPlayerHeader(onCollapse: () -> Unit, onEqualizer: () -> Unit, modifier: Modifier = Modifier, onVideo: (() -> Unit)? = null, videoSelected: Boolean = false, showCast: Boolean = false, playbackSource: String? = null, contentColor: Color = Color.White) {
    Row(modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        LiquidIconButton(R.drawable.expand_more, stringResource(R.string.onyx_minimize_player), onCollapse, contentColor = contentColor, plain = true)
        Column(Modifier.weight(1f).padding(horizontal = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            if (!playbackSource.isNullOrBlank()) {
                Text(stringResource(R.string.sonet_playback_from, playbackSource),
                    style = MaterialTheme.typography.labelSmall, color = contentColor.copy(alpha = 0.64f),
                    maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (showCast) CastButton(tintColor = contentColor)
            if (onVideo != null) LiquidIconButton(R.drawable.slow_motion_video, stringResource(R.string.onyx_video), onVideo,
                modifier = Modifier.alpha(if (videoSelected) 1f else .55f).semantics { selected = videoSelected }, contentColor = contentColor, plain = true)
            LiquidIconButton(R.drawable.equalizer, stringResource(R.string.equalizer), onEqualizer, contentColor = contentColor, plain = true)
        }
    }
}
