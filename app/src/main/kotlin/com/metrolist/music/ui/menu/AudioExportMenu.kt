/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.music.ui.menu

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.border
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.metrolist.music.LocalDownloadUtil
import com.metrolist.music.R
import com.metrolist.music.constants.AudioExportFormatKey
import com.metrolist.music.models.MediaMetadata
import com.metrolist.music.playback.AudioExportError
import com.metrolist.music.playback.AudioExportException
import com.metrolist.music.playback.AudioExportFormat
import com.metrolist.music.playback.AudioExportFormatChoice
import com.metrolist.music.playback.PreparedAudioExport
import com.metrolist.music.playback.isMp3ExportAvailable
import com.metrolist.music.playback.resolveExportOutputFormat
import com.metrolist.music.playback.suggestedAudioFileName
import com.metrolist.music.ui.component.DefaultDialog
import com.metrolist.music.ui.component.Material3MenuItemData
import com.metrolist.music.ui.utils.resize
import com.metrolist.music.utils.rememberEnumPreference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class AudioExportPhase {
    PREPARING,
    READY,
    EXPORTING,
    DONE,
    FAILED,
}

/** The shared "Save audio as file" menu entry, used by every song menu. */
fun audioExportMenuItem(
    mediaMetadata: MediaMetadata,
    onShowExportDialog: () -> Unit,
): Material3MenuItemData =
    Material3MenuItemData(
        title = { Text(text = stringResource(R.string.save_audio_as_file)) },
        description = { Text(text = stringResource(R.string.save_audio_as_file_desc)) },
        icon = {
            androidx.compose.material3.Icon(
                painter = androidx.compose.ui.res.painterResource(R.drawable.download),
                contentDescription = null,
            )
        },
        onClick = onShowExportDialog,
    )

/**
 * Dialog that prepares the audio, lets the user pick Downloads or another
 * location, shows progress with a cancel option, and on success offers
 * "Open file". A failed or cancelled export deletes the partial output
 * inside [com.metrolist.music.playback.DownloadUtil]; this dialog only
 * reports the outcome, and never claims success for an empty file.
 */
@Composable
fun AudioExportDialog(
    mediaMetadata: MediaMetadata,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val downloadUtil = LocalDownloadUtil.current
    val coroutineScope = rememberCoroutineScope()
    var phase by remember { mutableStateOf(AudioExportPhase.PREPARING) }
    var prepared by remember { mutableStateOf<PreparedAudioExport?>(null) }
    var failure by remember { mutableStateOf<AudioExportError?>(null) }
    var savedUri by remember { mutableStateOf<Uri?>(null) }
    var exportJob by remember { mutableStateOf<Job?>(null) }
    val audioExports by downloadUtil.audioExports
        .collectAsStateWithLifecycle(initialValue = emptyMap())
    val exportState = audioExports[mediaMetadata.id]
    // The user's saved format choice, remembered across exports. MP3
    // uses the LAME encoder bundled in the app, so it is available on
    // every phone; it is only shown disabled when the native library
    // fails to load, in which case the export falls back to M4A.
    var formatChoice by rememberEnumPreference(
        AudioExportFormatKey,
        AudioExportFormatChoice.M4A,
    )
    var mp3Available by remember { mutableStateOf(true) }
    // Loading the native library touches disk: do it off the main
    // thread, once, instead of during composition.
    LaunchedEffect(Unit) {
        mp3Available = withContext(Dispatchers.Default) { isMp3ExportAvailable() }
    }
    val effectiveChoice =
        if (formatChoice == AudioExportFormatChoice.MP3 && !mp3Available) {
            AudioExportFormatChoice.M4A
        } else {
            formatChoice
        }

    /** The format the file will actually be saved in, for the current choice. */
    fun currentOutputFormat(): AudioExportFormat? =
        exportState?.outputFormat
            ?: prepared?.format?.let { resolveExportOutputFormat(it, effectiveChoice) }

    fun startExportToUri(uri: Uri) {
        phase = AudioExportPhase.EXPORTING
        exportJob = coroutineScope.launch {
            val result = downloadUtil.exportAudioToUri(mediaMetadata, uri, prepared)
            result.onSuccess {
                savedUri = it
                phase = AudioExportPhase.DONE
            }.onFailure { error ->
                failure = (error as? AudioExportException)?.error ?: AudioExportError.UNKNOWN
                phase = AudioExportPhase.FAILED
            }
        }
    }

    fun startExportToDownloads() {
        phase = AudioExportPhase.EXPORTING
        exportJob = coroutineScope.launch {
            val result = downloadUtil.exportAudioToDownloads(mediaMetadata)
            result.onSuccess {
                savedUri = it
                phase = AudioExportPhase.DONE
            }.onFailure { error ->
                failure = (error as? AudioExportException)?.error ?: AudioExportError.UNKNOWN
                phase = AudioExportPhase.FAILED
            }
        }
    }

    val chooseLocationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        val uri = result.data?.data
        if (uri != null) {
            startExportToUri(uri)
        } else {
            phase = AudioExportPhase.READY
        }
    }

    fun chooseLocation() {
        val current = prepared ?: return
        // The file picker is shown the format the file will actually be
        // saved in: a WebM song saved as M4A gets a .m4a name, as MP3 a
        // .mp3 name, and as Original it keeps its .webm.
        val outputFormat = resolveExportOutputFormat(current.format, effectiveChoice)
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = outputFormat.mimeType
            putExtra(
                Intent.EXTRA_TITLE,
                suggestedAudioFileName(
                    artists = mediaMetadata.artists.map { it.name },
                    title = mediaMetadata.title,
                    format = outputFormat,
                ),
            )
        }
        try {
            chooseLocationLauncher.launch(intent)
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(context, R.string.audio_save_unknown_error, Toast.LENGTH_SHORT).show()
            phase = AudioExportPhase.READY
        }
    }

    fun openSavedFile() {
        val uri = savedUri ?: return
        val mime = currentOutputFormat()?.mimeType ?: "audio/*"
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mime)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try {
            context.startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(context, R.string.audio_save_unknown_error, Toast.LENGTH_SHORT).show()
        }
    }

    LaunchedEffect(mediaMetadata.id) {
        val result = downloadUtil.prepareAudioExport(mediaMetadata)
        result.onSuccess {
            prepared = it
            phase = AudioExportPhase.READY
        }.onFailure { error ->
            failure = (error as? AudioExportException)?.error ?: AudioExportError.UNKNOWN
            phase = AudioExportPhase.FAILED
        }
    }

    DefaultDialog(
        onDismiss = {
            if (phase != AudioExportPhase.EXPORTING) onDismiss()
        },
        title = {
            Text(
                text = stringResource(
                    when (phase) {
                        AudioExportPhase.DONE -> R.string.audio_saved
                        AudioExportPhase.FAILED -> R.string.audio_save_failed
                        else -> R.string.save_audio_as_file
                    },
                ),
            )
        },
        buttons = {
            when (phase) {
                AudioExportPhase.PREPARING -> {
                    TextButton(onClick = onDismiss) {
                        Text(text = stringResource(R.string.cancel))
                    }
                }
                AudioExportPhase.READY -> {
                    TextButton(onClick = onDismiss) {
                        Text(text = stringResource(R.string.cancel))
                    }
                }
                AudioExportPhase.EXPORTING -> {
                    TextButton(
                        onClick = {
                            exportJob?.cancel()
                            failure = AudioExportError.CANCELLED
                            phase = AudioExportPhase.FAILED
                        },
                    ) {
                        Text(text = stringResource(R.string.cancel))
                    }
                }
                AudioExportPhase.DONE -> {
                    TextButton(onClick = onDismiss) {
                        Text(text = stringResource(R.string.cancel))
                    }
                    TextButton(onClick = { openSavedFile() }) {
                        Text(text = stringResource(R.string.open_file))
                    }
                }
                AudioExportPhase.FAILED -> {
                    TextButton(onClick = onDismiss) {
                        Text(text = stringResource(R.string.cancel))
                    }
                    TextButton(
                        onClick = {
                            phase = AudioExportPhase.PREPARING
                            failure = null
                            coroutineScope.launch {
                                val result = downloadUtil.prepareAudioExport(mediaMetadata)
                                result.onSuccess {
                                    prepared = it
                                    phase = AudioExportPhase.READY
                                }.onFailure { error ->
                                    failure = (error as? AudioExportException)?.error
                                        ?: AudioExportError.UNKNOWN
                                    phase = AudioExportPhase.FAILED
                                }
                            }
                        },
                    ) {
                        Text(text = stringResource(R.string.retry))
                    }
                }
            }
        },
    ) {
        val colors = MaterialTheme.colorScheme
        val availableHeight = LocalConfiguration.current.screenHeightDp.dp
        Column(
            modifier = Modifier.fillMaxWidth().heightIn(max = availableHeight * 0.64f)
                .verticalScroll(rememberScrollState()),
        ) {
            if (phase == AudioExportPhase.READY || phase == AudioExportPhase.EXPORTING) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    AsyncImage(
                        mediaMetadata.thumbnailUrl?.resize(144, 144), null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.size(56.dp).clip(RoundedCornerShape(8.dp))
                            .background(colors.surfaceContainerHigh),
                    )
                    Column(Modifier.weight(1f)) {
                        Text(
                            mediaMetadata.title, style = MaterialTheme.typography.titleMedium,
                            maxLines = 2, overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            mediaMetadata.artists.joinToString { it.name },
                            style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            when (phase) {
                AudioExportPhase.PREPARING -> {
                    CircularProgressIndicator(modifier = Modifier.size(24.dp))
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(text = stringResource(R.string.preparing_audio))
                }
                AudioExportPhase.READY -> {
                    val current = prepared
                    if (current != null) {
                        val outputFormat = resolveExportOutputFormat(current.format, effectiveChoice)
                        Text(
                            text = stringResource(R.string.audio_export_format),
                            style = MaterialTheme.typography.titleSmall,
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        AudioExportFormatChoice.entries.forEach { choice ->
                            val selected = effectiveChoice == choice
                            val rowShape = RoundedCornerShape(10.dp)
                            val enabled =
                                choice != AudioExportFormatChoice.MP3 || mp3Available
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 3.dp)
                                    .clip(rowShape)
                                    .background(colors.surfaceContainerHigh)
                                    .border(1.dp, if (selected) colors.primary else colors.outlineVariant, rowShape)
                                    .selectable(selected, enabled = enabled, role = Role.RadioButton) { formatChoice = choice }
                                    .heightIn(min = 48.dp)
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                            ) {
                                RadioButton(
                                    selected = selected,
                                    onClick = null,
                                    enabled = enabled,
                                )
                                Column(
                                    modifier = Modifier.padding(start = 12.dp),
                                ) {
                                    Text(
                                        text = stringResource(
                                            when (choice) {
                                                AudioExportFormatChoice.ORIGINAL ->
                                                    R.string.audio_format_original
                                                AudioExportFormatChoice.M4A ->
                                                    R.string.audio_format_m4a
                                                AudioExportFormatChoice.MP3 ->
                                                    R.string.audio_format_mp3
                                            },
                                        ),
                                    )
                                    Text(
                                        text = stringResource(
                                            when {
                                                choice == AudioExportFormatChoice.MP3 && !mp3Available ->
                                                    R.string.audio_format_mp3_unavailable
                                                choice == AudioExportFormatChoice.ORIGINAL ->
                                                    R.string.audio_format_original_desc
                                                choice == AudioExportFormatChoice.M4A ->
                                                    R.string.audio_format_m4a_desc
                                                else -> R.string.audio_format_mp3_desc
                                            },
                                        ),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = suggestedAudioFileName(
                                artists = mediaMetadata.artists.map { it.name },
                                title = mediaMetadata.title,
                                format = outputFormat,
                            ),
                        )
                        current.contentLength?.let { total ->
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(text = "${total / 1_048_576} MB · .${outputFormat.extension}")
                        }
                        Spacer(Modifier.height(16.dp))
                        Button(
                            onClick = { startExportToDownloads() },
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        ) {
                            Text(text = stringResource(R.string.save_to_downloads))
                        }
                        TextButton(onClick = { chooseLocation() }, modifier = Modifier.fillMaxWidth()) {
                            Text(text = stringResource(R.string.choose_location))
                        }
                    }
                }
                AudioExportPhase.EXPORTING -> {
                    val state = exportState
                    val total = state?.totalBytes
                    val copied = state?.bytesCopied ?: 0L
                    if (total != null && total > 0L) {
                        val fraction = (copied.toFloat() / total.toFloat()).coerceIn(0f, 1f)
                        Row(
                            Modifier.fillMaxWidth().padding(bottom = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(stringResource(R.string.exporting_audio), Modifier.weight(1f))
                            Text("${(fraction * 100).toInt()}%", style = MaterialTheme.typography.titleMedium)
                        }
                        LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
                    } else {
                        CircularProgressIndicator(modifier = Modifier.size(24.dp))
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(text = stringResource(R.string.exporting_audio))
                    }
                }
                AudioExportPhase.DONE -> {
                    val outputFormat = currentOutputFormat()
                    if (outputFormat != null) {
                        Text(
                            text = suggestedAudioFileName(
                                artists = mediaMetadata.artists.map { it.name },
                                title = mediaMetadata.title,
                                format = outputFormat,
                            ),
                        )
                    }
                    if (exportState?.mp3FallbackToM4a == true) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = stringResource(R.string.audio_format_mp3_fallback),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                AudioExportPhase.FAILED -> {
                    Text(
                        text = stringResource(
                            when (failure) {
                                AudioExportError.NOT_AVAILABLE -> R.string.audio_not_available
                                AudioExportError.NETWORK -> R.string.audio_save_network_error
                                AudioExportError.NO_SPACE -> R.string.audio_save_no_space
                                AudioExportError.CANCELLED -> R.string.audio_save_cancelled
                                else -> R.string.audio_save_unknown_error
                            },
                        ),
                    )
                }
            }
        }
    }
}
