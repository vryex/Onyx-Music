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
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.metrolist.music.LocalDownloadUtil
import com.metrolist.music.R
import com.metrolist.music.models.MediaMetadata
import com.metrolist.music.playback.AudioExportError
import com.metrolist.music.playback.AudioExportException
import com.metrolist.music.playback.PreparedAudioExport
import com.metrolist.music.playback.resolveExportOutputFormat
import com.metrolist.music.playback.suggestedAudioFileName
import com.metrolist.music.ui.component.DefaultDialog
import com.metrolist.music.ui.component.Material3MenuItemData
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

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
        // saved in: a WebM song is transcoded to M4A, so the suggested
        // name ends in .m4a instead of .webm.
        val outputFormat = resolveExportOutputFormat(current.format)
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
        val mime = prepared?.format?.let(::resolveExportOutputFormat)?.mimeType ?: "audio/*"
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
                    TextButton(onClick = { chooseLocation() }) {
                        Text(text = stringResource(R.string.choose_location))
                    }
                    TextButton(onClick = { startExportToDownloads() }) {
                        Text(text = stringResource(R.string.save_to_downloads))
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
        Column(modifier = Modifier.fillMaxWidth()) {
            when (phase) {
                AudioExportPhase.PREPARING -> {
                    CircularProgressIndicator(modifier = Modifier.size(24.dp))
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(text = stringResource(R.string.preparing_audio))
                }
                AudioExportPhase.READY -> {
                    val current = prepared
                    if (current != null) {
                        val outputFormat = resolveExportOutputFormat(current.format)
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
                    }
                }
                AudioExportPhase.EXPORTING -> {
                    val state = exportState
                    val total = state?.totalBytes
                    val copied = state?.bytesCopied ?: 0L
                    if (total != null && total > 0L) {
                        LinearProgressIndicator(
                            progress = { (copied.toFloat() / total.toFloat()).coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(text = "${(copied * 100L / total)}%")
                    } else {
                        CircularProgressIndicator(modifier = Modifier.size(24.dp))
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(text = stringResource(R.string.exporting_audio))
                    }
                }
                AudioExportPhase.DONE -> {
                    val current = prepared
                    if (current != null) {
                        Text(
                            text = suggestedAudioFileName(
                                artists = mediaMetadata.artists.map { it.name },
                                title = mediaMetadata.title,
                                format = resolveExportOutputFormat(current.format),
                            ),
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
