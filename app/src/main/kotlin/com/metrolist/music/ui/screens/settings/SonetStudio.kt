/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.music.ui.screens.settings

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.annotation.StringRes
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.metrolist.music.LocalPlayerConnection
import com.metrolist.music.R
import com.metrolist.music.constants.DarkModeKey
import com.metrolist.music.constants.DefaultLyricsTextSize
import com.metrolist.music.constants.DynamicThemeKey
import com.metrolist.music.constants.LyricsTextSizeKey
import com.metrolist.music.constants.PlayerBackgroundStyle
import com.metrolist.music.constants.PlayerBackgroundStyleKey
import com.metrolist.music.constants.PureBlackKey
import com.metrolist.music.constants.SelectedThemeColorKey
import com.metrolist.music.constants.SonetElasticMotionKey
import com.metrolist.music.constants.SonetGlassIntensityKey
import com.metrolist.music.constants.SonetLyricsBlurKey
import com.metrolist.music.constants.SonetPlayerLayout
import com.metrolist.music.constants.SonetPlayerLayoutKey
import com.metrolist.music.constants.SonetRefractionKey
import com.metrolist.music.ui.component.EnumDialog
import com.metrolist.music.ui.theme.LocalSonetGlass
import com.metrolist.music.ui.theme.rememberSonetGlass
import com.metrolist.music.ui.theme.rememberArtworkTones
import com.metrolist.music.ui.theme.sonetGlass
import com.metrolist.music.ui.theme.sonetGlassSource
import com.metrolist.music.utils.rememberEnumPreference
import com.metrolist.music.utils.rememberPreference
import com.metrolist.music.utils.safeDataStoreEdit
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@Composable
internal fun SonetStudio() {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val (intensity, setIntensity) = rememberPreference(SonetGlassIntensityKey, 2)
    val (refraction, setRefraction) = rememberPreference(SonetRefractionKey, true)
    val (elastic, setElastic) = rememberPreference(SonetElasticMotionKey, true)
    val (dynamic, setDynamic) = rememberPreference(DynamicThemeKey, true)
    val (background, setBackground) = rememberEnumPreference(PlayerBackgroundStyleKey, PlayerBackgroundStyle.GRADIENT)
    val (layout, setLayout) = rememberEnumPreference(SonetPlayerLayoutKey, SonetPlayerLayout.CLASSIC)
    val amoled by rememberPreference(PureBlackKey, true)
    val (lyricsBlur, setLyricsBlur) = rememberPreference(SonetLyricsBlurKey, 0f)
    val (lyricsSize, setLyricsSize) = rememberPreference(LyricsTextSizeKey, DefaultLyricsTextSize)
    var layoutPicker by remember { mutableStateOf(false) }
    var previewLyrics by remember { mutableStateOf(false) }
    var previewGlass by remember { mutableStateOf<Float?>(null) }
    var previewBlur by remember { mutableStateOf<Float?>(null) }
    var previewSize by remember { mutableStateOf<Float?>(null) }

    if (layoutPicker) {
        EnumDialog(
            onDismiss = { layoutPicker = false },
            title = stringResource(R.string.sonet_studio_layout),
            current = layout,
            values = SonetPlayerLayout.entries,
            valueText = { stringResource(it.label) },
            onSelect = {
                setLayout(it)
                layoutPicker = false
            },
        )
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.sonet_studio), style = MaterialTheme.typography.headlineMedium)
        Text(stringResource(R.string.sonet_customize_experience), style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        StudioPreview(
            layout, background, dynamic, elastic, previewLyrics,
            previewGlass?.roundToInt(), previewBlur ?: lyricsBlur, previewSize ?: lyricsSize,
        ) { previewLyrics = !previewLyrics }

        StudioRow(title = stringResource(R.string.sonet_appearance)) {
            Switch(amoled, {
                coroutineScope.launch {
                    context.safeDataStoreEdit { prefs ->
                        prefs[PureBlackKey] = it
                        if (it) prefs[DarkModeKey] = DarkMode.ON.name
                    }
                }
            })
        }
        var expandGlass by remember { mutableStateOf(false) }
        StudioRow(
            title = stringResource(R.string.sonet_studio_glass),
            modifier = Modifier.clickable { expandGlass = !expandGlass },
        ) {
            Text("${intensity.coerceIn(0, 3)} / 3", color = MaterialTheme.colorScheme.onSurfaceVariant)
            Icon(painterResource(if (expandGlass) R.drawable.expand_more else R.drawable.navigate_next), null,
                modifier = Modifier.size(18.dp))
        }
        StudioRow(
            title = stringResource(R.string.sonet_studio_layout),
            modifier = Modifier.clickable { layoutPicker = true },
        ) {
            Text(stringResource(layout.label), color = MaterialTheme.colorScheme.onSurfaceVariant)
            Icon(painterResource(R.drawable.navigate_next), null, modifier = Modifier.size(18.dp))
        }
        StudioSwitch(R.string.sonet_studio_elastic, elastic, setElastic)
        StudioSwitch(R.string.sonet_studio_dynamic_colors, dynamic, setDynamic)
        if (expandGlass) {
            StudioSlider(R.string.sonet_studio_glass, intensity.toFloat(), 0f..3f, 2, { setIntensity(it.roundToInt()) }) {
                previewGlass = it
            }
            StudioSwitch(R.string.sonet_studio_refraction, refraction, setRefraction, enabled = intensity > 0)
            StudioSwitch(
                R.string.sonet_studio_dynamic_background,
                background == PlayerBackgroundStyle.GRADIENT || background == PlayerBackgroundStyle.BLUR,
                { setBackground(if (it) PlayerBackgroundStyle.GRADIENT else PlayerBackgroundStyle.PURE_BLACK) },
            )
        }
        Text(stringResource(R.string.lyrics), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 12.dp))
        StudioSlider(R.string.sonet_studio_lyrics_blur, lyricsBlur, 0f..3f, 5, setLyricsBlur) {
            previewBlur = it
            if (it != null) previewLyrics = true
        }
        StudioSlider(R.string.sonet_studio_lyrics_size, lyricsSize, 18f..46f, 13, setLyricsSize) {
            previewSize = it
            if (it != null) previewLyrics = true
        }
        TextButton(
            modifier = Modifier.align(Alignment.Start),
            onClick = {
                coroutineScope.launch {
                    context.safeDataStoreEdit {
                        it.remove(SonetGlassIntensityKey)
                        it.remove(SonetRefractionKey)
                        it.remove(SonetElasticMotionKey)
                        it.remove(SonetPlayerLayoutKey)
                        it.remove(SonetLyricsBlurKey)
                        it.remove(LyricsTextSizeKey)
                        it.remove(PlayerBackgroundStyleKey)
                        it.remove(DynamicThemeKey)
                        it.remove(SelectedThemeColorKey)
                        it.remove(PureBlackKey)
                        it.remove(DarkModeKey)
                    }
                }
            },
        ) {
            Text(stringResource(R.string.sonet_studio_reset))
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    }
}

@Composable
private fun StudioPreview(
    layout: SonetPlayerLayout,
    background: PlayerBackgroundStyle,
    dynamic: Boolean,
    elastic: Boolean,
    lyrics: Boolean,
    intensityOverride: Int?,
    blur: Float,
    textSize: Float,
    onToggle: () -> Unit,
) {
    val song = LocalPlayerConnection.current?.mediaMetadata?.collectAsStateWithLifecycle()?.value
    val tones by rememberArtworkTones(song?.thumbnailUrl)
    val theme = MaterialTheme.colorScheme
    val accent = if (dynamic && song != null) tones.accent else Color(0xFF9E85C0)
    val canvas = if (background == PlayerBackgroundStyle.DEFAULT) theme.background else Color.Black
    val wash = when (background) {
        PlayerBackgroundStyle.GRADIENT, PlayerBackgroundStyle.BLUR -> accent.copy(alpha = 0.32f)
        else -> canvas
    }
    val coverSize by animateFloatAsState(
        if (lyrics) 0.30f else when (layout) {
            SonetPlayerLayout.CLASSIC -> 0.72f
            SonetPlayerLayout.IMMERSIVE -> 0.91f
            SonetPlayerLayout.ESSENTIAL -> 0.57f
        },
        if (elastic) spring(dampingRatio = 0.8f) else tween(220),
        label = "studioArtworkSize",
    )
    val glass = rememberSonetGlass(intensityOverride)
    val shape = RoundedCornerShape(12.dp)
    Box(Modifier.fillMaxWidth().height(156.dp).clip(shape).clickable(onClick = onToggle)) {
        Box(
            Modifier.fillMaxSize().sonetGlassSource(glass)
                .background(Brush.verticalGradient(listOf(wash, canvas)))
                .then(if (song?.thumbnailUrl == null) Modifier.drawWithCache {
                    val arc = Path().apply {
                        moveTo(0f, size.height * .93f)
                        cubicTo(size.width * .27f, size.height * .34f, size.width * .64f, size.height * .39f, size.width, 0f)
                    }
                    val glow = Brush.linearGradient(listOf(Color.Transparent, accent.copy(alpha = .68f), Color.Transparent),
                        start = Offset(0f, size.height), end = Offset(size.width, 0f))
                    onDrawBehind {
                        drawRect(Brush.radialGradient(listOf(accent.copy(alpha = .66f), canvas),
                            center = Offset(size.width * .72f, 0f), radius = size.width * .83f))
                        drawPath(arc, glow, style = Stroke(width = 34.dp.toPx()))
                        drawPath(arc, glow, style = Stroke(width = 1.dp.toPx()))
                    }
                } else Modifier),
        ) {
            if (song?.thumbnailUrl != null) {
                AsyncImage(song.thumbnailUrl, null,
                    Modifier.align(Alignment.Center).fillMaxWidth(if (lyrics) .44f else coverSize.coerceIn(.48f, 1f))
                        .height(156.dp).clip(shape),
                    contentScale = ContentScale.Crop)
            }
            if (lyrics) {
                val font = MaterialTheme.typography.titleLarge.fontSize * (textSize.coerceIn(18f, 46f) / 28f)
                Column(Modifier.align(Alignment.CenterEnd).fillMaxWidth(0.56f).padding(end = 14.dp)) {
                    Text(stringResource(R.string.sonet_studio_preview_active), color = Color.White, fontSize = font)
                    Text(stringResource(R.string.sonet_studio_preview_inactive), color = Color.White.copy(alpha = 0.48f),
                        modifier = Modifier.blur(blur.coerceIn(0f, 3f).dp), fontSize = font)
                }
            }
        }
        CompositionLocalProvider(LocalSonetGlass provides glass) {
            Box(
                Modifier.align(Alignment.BottomEnd).padding(10.dp).size(48.dp).sonetGlass(CircleShape, theme.surfaceContainerHigh),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painterResource(if (lyrics) R.drawable.play else R.drawable.lyrics),
                    contentDescription = stringResource(if (lyrics) R.string.sonet_studio_preview else R.string.lyrics),
                )
            }
        }
    }
}

@Composable
private fun StudioSwitch(@StringRes label: Int, value: Boolean, onChange: (Boolean) -> Unit, enabled: Boolean = true) {
    StudioRow(
        stringResource(label),
        Modifier.toggleable(value, enabled = enabled, role = Role.Switch, onValueChange = onChange),
    ) {
        Switch(value, onCheckedChange = null, enabled = enabled)
    }
}

@Composable
private fun StudioRow(title: String, modifier: Modifier = Modifier, control: @Composable () -> Unit) {
    Column {
        Row(modifier.fillMaxWidth().height(48.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(title, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
            control()
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    }
}

@Composable
private fun StudioSlider(
    @StringRes label: Int,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    steps: Int,
    onChange: (Float) -> Unit,
    onEdit: (Float?) -> Unit = {},
) {
    var dragValue by remember { mutableStateOf<Float?>(null) }
    Column {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(stringResource(label), style = MaterialTheme.typography.bodyLarge)
            Text(
                ((dragValue ?: value) / range.endInclusive * 100).roundToInt().toString() + "%",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Slider(
            value = (dragValue ?: value).coerceIn(range.start, range.endInclusive),
            onValueChange = {
                dragValue = it
                onEdit(it)
            },
            onValueChangeFinished = {
                dragValue?.let(onChange)
                dragValue = null
                onEdit(null)
            },
            valueRange = range,
            steps = steps,
        )
    }
}

private val SonetPlayerLayout.label: Int
    get() = when (this) {
        SonetPlayerLayout.CLASSIC -> R.string.sonet_studio_classic
        SonetPlayerLayout.IMMERSIVE -> R.string.sonet_studio_immersive
        SonetPlayerLayout.ESSENTIAL -> R.string.sonet_studio_essential
    }
