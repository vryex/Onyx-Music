/**
 * Sonet customization of the original open-source Metrolist project.
 * Keep original author notices and the GPL-3.0 license in the source tree.
 */
package com.metrolist.music.ui.screens.settings

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import com.metrolist.music.ui.component.SonetTopBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import com.metrolist.music.BuildConfig
import com.metrolist.music.LocalPlayerAwareWindowInsets
import com.metrolist.music.R
import com.metrolist.music.ui.component.IconButton
import com.metrolist.music.ui.component.Material3SettingsGroup
import com.metrolist.music.ui.component.Material3SettingsItem
import com.metrolist.music.ui.utils.backToMain

/** Sonet-specific credits. Created by Vryex. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AboutScreen(navController: NavController) {
    val links = LocalUriHandler.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .windowInsetsPadding(
                LocalPlayerAwareWindowInsets.current.only(
                    WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom
                )
            )
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(
            Modifier.windowInsetsPadding(
                LocalPlayerAwareWindowInsets.current.only(WindowInsetsSides.Top)
            )
        )
        Spacer(Modifier.height(20.dp))
        Column(
            modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = Color(0xFF1B1B1F),
                modifier = Modifier.size(64.dp),
            ) {
                Icon(painterResource(R.drawable.sonet_mark), null,
                    tint = Color.White, modifier = Modifier.padding(16.dp))
            }
            Text("Sonet", style = MaterialTheme.typography.headlineLarge)
            Text(
                BuildConfig.VERSION_NAME,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(20.dp))
        SonetCreditProfile(
            name = "Vryex",
            role = "Creador de Sonet",
            linkLabel = "@vryex_",
            linkIcon = R.drawable.instagram,
            onOpenLink = { links.openUri("https://www.instagram.com/vryex_/") },
            featured = true,
        )
        Spacer(Modifier.height(12.dp))
        SonetCreditProfile(
            name = "TheSupR1",
            role = stringResource(R.string.credits_collaborator),
            linkLabel = "TheSupR1",
            linkIcon = R.drawable.github,
            onOpenLink = { links.openUri("https://github.com/TheSupR1") },
        )
        Spacer(Modifier.height(30.dp))
        Material3SettingsGroup(
            title = stringResource(R.string.community_and_info),
            items = listOf(
                Material3SettingsItem(
                    icon = painterResource(R.drawable.github),
                    title = { Text("Metrolist") },
                    description = { Text("GPL-3.0") },
                    onClick = { links.openUri("https://github.com/MetrolistGroup/Metrolist/blob/main/LICENSE") },
                ),
                Material3SettingsItem(
                    icon = painterResource(R.drawable.github),
                    title = { Text("Backdrop · Kyant") },
                    description = { Text("Apache-2.0") },
                    onClick = { links.openUri("https://github.com/Kyant0/AndroidLiquidGlass/blob/main/LICENSE") },
                ),
            )
        )
        Spacer(Modifier.height(32.dp))
    }
    SonetTopBar(
        title = { Text(stringResource(R.string.about)) },
        navigationIcon = {
            IconButton(
                onClick = navController::navigateUp,
                onLongClick = navController::backToMain
            ) {
                Icon(
                    painterResource(R.drawable.arrow_back),
                    contentDescription = null,
                )
            }
        }
    )
}

@Composable
private fun SonetCreditProfile(
    name: String,
    role: String,
    linkLabel: String,
    linkIcon: Int,
    onOpenLink: () -> Unit,
    featured: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier.fillMaxWidth(),
        onClick = onOpenLink,
        shape = RoundedCornerShape(12.dp),
        color = colors.surfaceContainer,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = 72.dp).padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Surface(
                modifier = Modifier.size(if (featured) 48.dp else 40.dp),
                shape = CircleShape,
                color = colors.surfaceContainerHighest,
            ) {
                if (featured) {
                    Image(
                        painterResource(R.drawable.vryex_profile), contentDescription = null,
                        contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Icon(painterResource(linkIcon), null, Modifier.padding(10.dp))
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(role, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                if (featured) Text(linkLabel, style = MaterialTheme.typography.labelSmall, color = colors.primary)
            }
            Icon(painterResource(R.drawable.arrow_forward), null, Modifier.size(18.dp), tint = colors.onSurfaceVariant)
        }
    }
}
