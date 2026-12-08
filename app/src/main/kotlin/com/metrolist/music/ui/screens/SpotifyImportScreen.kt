package com.metrolist.music.ui.screens

import android.Manifest
import android.os.Build
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import androidx.core.app.NotificationManagerCompat
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.navigation.NavController
import com.metrolist.music.LocalPlayerAwareWindowInsets
import com.metrolist.music.R
import com.metrolist.music.spotify.SpotifyMatchFailure
import com.metrolist.music.spotify.SpotifyFailure
import com.metrolist.music.viewmodels.SpotifyImportViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SpotifyImportScreen(navController: NavController, viewModel: SpotifyImportViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsState()
    val connectionFailures by com.metrolist.music.utils.YouTubeConnectionDiagnostics.failures.collectAsState()
    val likedCount by viewModel.likedCount.collectAsState()
    val context = LocalContext.current
    var link by rememberSaveable { mutableStateOf(state.playlistLink) }
    var notificationDenied by rememberSaveable { mutableStateOf(false) }
    val configuration = LocalConfiguration.current
    val localeTag = configuration.locales[0].toLanguageTag()
    LaunchedEffect(localeTag) { viewModel.setLocale(localeTag) }
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        notificationDenied = !granted
        viewModel.import()
    }
    val startImport: () -> Unit = {
        notificationDenied = !NotificationManagerCompat.from(context).areNotificationsEnabled()
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else viewModel.import()
    }
    val colors = MaterialTheme.colorScheme
    Scaffold(contentWindowInsets = WindowInsets(0, 0, 0, 0),
        modifier = Modifier.semantics { testTagsAsResourceId = true }.testTag("sonet_spotify_import"), topBar = {
            TopAppBar(title = { Text(stringResource(R.string.spotify_import_title)) }, navigationIcon = {
                IconButton(onClick = { navController.navigateUp() }) {
                    Icon(painterResource(R.drawable.arrow_back), stringResource(R.string.spotify_import_back))
                }
            })
        }) { padding ->
        LazyColumn(modifier = Modifier.padding(padding)
            .windowInsetsPadding(LocalPlayerAwareWindowInsets.current.only(WindowInsetsSides.Bottom)),
            contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            item(key = "spotify_description") {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(
                        Modifier.size(56.dp).clip(RoundedCornerShape(14.dp)).background(colors.primaryContainer),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(painterResource(R.drawable.library_music), null, Modifier.size(28.dp), tint = colors.primary)
                    }
                    Text(
                        stringResource(if (state.validSongs > 0) R.string.spotify_import_title else R.string.spotify_import_description),
                        style = if (state.validSongs > 0) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.titleLarge,
                    )
                    Text(
                        stringResource(R.string.spotify_import_background_help),
                        style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant,
                    )
                }
            }
            if (notificationDenied) item { Text(stringResource(R.string.spotify_import_notification_denied), modifier = Modifier.testTag("sonet_spotify_notification_denied")) }
            item { OutlinedTextField(value = link, onValueChange = { link = it },
                modifier = Modifier.fillMaxWidth().testTag("sonet_spotify_playlist_link"),
                label = { Text(stringResource(R.string.spotify_import_playlist_hint)) },
                singleLine = true, enabled = !state.busy, shape = RoundedCornerShape(12.dp)) }
            item { Button(shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("sonet_spotify_load_playlist"),
                enabled = !state.busy && link.isNotBlank(), onClick = { viewModel.loadPlaylist(link) }) {
                Text(stringResource(R.string.spotify_import_load_playlist))
            } }
            if (state.validSongs > 0) {
                item {
                    Column(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                            .background(colors.surfaceContainer).padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(state.playlistName, style = MaterialTheme.typography.headlineSmall)
                        Text(
                            stringResource(R.string.spotify_import_preview, state.validSongs, state.skippedRows),
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.onSurfaceVariant,
                        )
                        if (!state.busy) state.preview.forEach { title ->
                            HorizontalDivider()
                            Row(
                                Modifier.fillMaxWidth().heightIn(min = 40.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Icon(painterResource(R.drawable.music_note), null, Modifier.size(18.dp), tint = colors.onSurfaceVariant)
                                Text(title, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                }
                item { Button(shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(if (state.resumable) "sonet_spotify_resume" else "sonet_spotify_import_button"), enabled = !state.busy && state.pendingSongs != 0, onClick = startImport) {
                    Text(stringResource(if (state.resumable) R.string.spotify_import_resume else if (state.complete || state.cancelled || state.error != null) R.string.spotify_import_retry else R.string.spotify_import_start))
                } }
            }
            if (state.busy) item { Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (!state.loading && state.progress.total > 0) {
                    val fraction = (state.progress.processed.toFloat() / state.progress.total).coerceIn(0f, 1f)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("${state.progress.processed} / ${state.progress.total}", style = MaterialTheme.typography.titleMedium)
                        Text("${(fraction * 100).toInt()}%", style = MaterialTheme.typography.titleMedium)
                    }
                    LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
                } else LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                Text(stringResource(if (state.loading) R.string.spotify_import_playlist_loading else R.string.spotify_import_running))
                if (state.backgroundImport) TextButton(modifier = Modifier.testTag("sonet_spotify_pause"), onClick = viewModel::pause) {
                    Text(stringResource(R.string.spotify_import_pause))
                }
                TextButton(modifier = Modifier.testTag("sonet_spotify_cancel"), onClick = viewModel::cancel) { Text(stringResource(R.string.spotify_import_cancel)) }
            } }
            if (state.progress.total > 0) item { Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(stringResource(R.string.spotify_import_progress, state.progress.processed, state.progress.total, state.progress.imported, state.progress.already, state.pendingSongs ?: state.progress.unmatched.size),
                    modifier = Modifier.testTag("sonet_spotify_progress"))
                if (state.progress.scanned > state.progress.processed) Text(
                    stringResource(R.string.spotify_import_scanned, state.progress.scanned, state.progress.total),
                    modifier = Modifier.testTag("sonet_spotify_scanned"))
            } }
            if (state.progress.imported + state.progress.already > 0) item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.spotify_import_liked_count, likedCount))
                    TextButton(onClick = { navController.navigate("auto_playlist/liked") }) {
                        Text(stringResource(R.string.liked_songs))
                    }
                }
            }
            if (state.complete) item { Text(stringResource(if (state.pendingSongs == 0) R.string.spotify_import_complete else R.string.spotify_import_pending_complete)) }
            if (state.pendingSongs != null && state.pendingSongs!! > 0 && !state.busy) item {
                Text(stringResource(R.string.spotify_import_pending_count, state.pendingSongs!!))
            }
            if (state.resumable) item { Text(stringResource(R.string.spotify_import_paused)) }
            if (state.cancelled) item { Text(stringResource(R.string.spotify_import_cancelled)) }
            state.error?.let { error -> item { Text(stringResource(when (error) {
                SpotifyFailure.NETWORK -> R.string.spotify_import_network
                SpotifyFailure.RESPONSE -> R.string.spotify_import_error
                SpotifyFailure.FORBIDDEN -> if (connectionFailures["import"] != null) R.string.youtube_import_rejected else R.string.spotify_import_forbidden
                SpotifyFailure.RATE_LIMIT -> if (connectionFailures["import"] != null) R.string.youtube_import_rate_limit else R.string.spotify_import_rate_limit
                SpotifyFailure.EMPTY_LIBRARY -> R.string.spotify_import_empty_library
                SpotifyFailure.INVALID_LINK -> R.string.spotify_import_invalid_link
                SpotifyFailure.PLAYLIST_NOT_FOUND -> R.string.spotify_import_playlist_unavailable
                else -> R.string.spotify_import_error
            })) } }
            if (state.error in setOf(SpotifyFailure.NETWORK, SpotifyFailure.RESPONSE, SpotifyFailure.FORBIDDEN, SpotifyFailure.RATE_LIMIT)) {
                connectionFailures["import"]?.let { code -> item {
                    Text(stringResource(R.string.youtube_connection_detail, code), modifier = Modifier.testTag("sonet_connection_detail"))
                } }
            }
            if (state.progress.unmatched.isNotEmpty()) {
                item { Text(stringResource(R.string.spotify_import_unmatched)) }
                items(state.progress.unmatchedTracks) { track ->
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("${track.title} — ${track.artists.joinToString()}")
                        state.progress.unmatchedReasons[track]?.let { reason ->
                            Text(stringResource(when (reason) {
                                SpotifyMatchFailure.NO_RESULTS -> R.string.spotify_match_no_results
                                SpotifyMatchFailure.TITLE -> R.string.spotify_match_title
                                SpotifyMatchFailure.ARTIST -> R.string.spotify_match_artist
                                SpotifyMatchFailure.CREDITS -> R.string.spotify_match_credits
                                SpotifyMatchFailure.VERSION -> R.string.spotify_match_version
                                SpotifyMatchFailure.DURATION -> R.string.spotify_match_duration
                            }))
                        }
                    }
                }
            }
        }
    }
}
