package com.metrolist.music.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp

@Composable
fun SonetLyricsBackdrop(artwork: String?, modifier: Modifier = Modifier) {
    val tones by rememberArtworkTones(artwork)
    val background = remember(tones.surface) {
        Brush.verticalGradient(
            0f to lerp(tones.surface, Color.Black, 0.43f),
            0.55f to lerp(tones.surface, Color.Black, 0.64f),
            1f to MidnightCanvas,
        )
    }
    Spacer(modifier.background(background))
}
