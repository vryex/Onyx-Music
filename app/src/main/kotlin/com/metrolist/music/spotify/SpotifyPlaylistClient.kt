package com.metrolist.music.spotify

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal data class SpotifyHttpResponse(val code: Int, val body: String, val retryAfter: String? = null)

internal data class SpotifyPlaylist(
    val id: String,
    val name: String,
    val tracks: List<SpotifyTrack>,
    val skipped: Int,
)

/**
 * Reads a public Spotify playlist without any account: the playlist
 * embed page (`open.spotify.com/embed/playlist/<id>`) is a public
 * page whose server-rendered data already lists the tracks (title,
 * artists, duration), so no OAuth login, no user token and no client
 * secret are needed. That is the whole point of the playlist-link
 * import: nothing of the user's Spotify account is touched, and the
 * import only ever asks Spotify for one public page.
 *
 * Limits, by design of the embed page: only public playlists are
 * visible (a private or removed playlist answers with an error page
 * that has no track list), and the page lists at most the first 100
 * tracks of a very long playlist.
 */
internal class SpotifyPlaylistClient(
    private val transport: suspend (Request) -> SpotifyHttpResponse = SpotifyHttpTransport()::execute,
    private val wait: suspend (Long) -> Unit = { delay(it) },
) {
    suspend fun loadPlaylist(playlistId: String): SpotifyPlaylist = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url("https://open.spotify.com/embed/playlist/$playlistId")
            .header(
                "User-Agent",
                "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Safari/537.36",
            )
            .header("Accept-Language", "en")
            .build()
        parseSpotifyPlaylist(playlistId, fetchHtml(request))
    }

    private suspend fun fetchHtml(request: Request): String {
        repeat(4) { attempt ->
            currentCoroutineContext().ensureActive()
            try {
                val response = transport(request)
                when {
                    response.code in 200..299 -> return response.body
                    response.code == 404 -> throw SpotifyImportException(SpotifyFailure.PLAYLIST_NOT_FOUND)
                    response.code == 429 -> {
                        val seconds = response.retryAfter?.toLongOrNull() ?: 2L
                        if (attempt == 3 || seconds > 60) throw SpotifyImportException(SpotifyFailure.RATE_LIMIT)
                        wait(seconds.coerceIn(1, 60) * 1000)
                    }
                    response.code in 500..599 && attempt < 3 -> wait((attempt + 1) * 1500L)
                    else -> throw SpotifyImportException(SpotifyFailure.RESPONSE)
                }
            } catch (error: SpotifyImportException) {
                throw error
            } catch (_: IOException) {
                currentCoroutineContext().ensureActive()
                if (attempt == 3) throw SpotifyImportException(SpotifyFailure.NETWORK)
                wait((attempt + 1) * 1000L)
            }
        }
        throw SpotifyImportException(SpotifyFailure.NETWORK)
    }
}

/**
 * Parses the embed page's server-rendered track list out of its
 * `__NEXT_DATA__` JSON: `props.pageProps.state.data.entity` carries
 * the playlist name and a `trackList` of `{title, subtitle, duration}`
 * entries, where `subtitle` is the artists joined with ", " and
 * `duration` is milliseconds. Pure so it is unit-testable on the JVM.
 */
internal fun parseSpotifyPlaylist(playlistId: String, html: String): SpotifyPlaylist {
    val scriptStart = html.indexOf("<script id=\"__NEXT_DATA__\"")
    if (scriptStart < 0) throw SpotifyImportException(SpotifyFailure.PLAYLIST_NOT_FOUND)
    val jsonStart = html.indexOf('>', scriptStart) + 1
    val jsonEnd = html.indexOf("</script>", jsonStart)
    if (jsonStart <= 0 || jsonEnd < 0) throw SpotifyImportException(SpotifyFailure.PLAYLIST_NOT_FOUND)
    val entity = runCatching {
        Json.parseToJsonElement(html.substring(jsonStart, jsonEnd)).jsonObject["props"]?.jsonObject
            ?.get("pageProps")?.jsonObject?.get("state")?.jsonObject?.get("data")?.jsonObject
            ?.get("entity")?.jsonObject
    }.getOrNull() ?: throw SpotifyImportException(SpotifyFailure.PLAYLIST_NOT_FOUND)
    val name = entity["name"]?.jsonPrimitive?.contentOrNull?.takeIf(String::isNotBlank)
        ?: throw SpotifyImportException(SpotifyFailure.PLAYLIST_NOT_FOUND)
    val trackList = entity["trackList"]?.jsonArray
        ?: throw SpotifyImportException(SpotifyFailure.PLAYLIST_NOT_FOUND)
    var skipped = 0
    val tracks = LinkedHashSet<SpotifyTrack>()
    for (item in trackList) {
        val entry = item as? JsonObject ?: run { skipped++; continue }
        val title = entry["title"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val artists = entry["subtitle"]?.jsonPrimitive?.contentOrNull.orEmpty()
            .split(",").map { it.trim() }.filter { it.isNotEmpty() }
        val durationSeconds = entry["duration"]?.jsonPrimitive?.longOrNull?.div(1000)?.toInt()
        if (title.isBlank() || artists.isEmpty() || durationSeconds == null || durationSeconds <= 0) {
            skipped++
            continue
        }
        if (!tracks.add(SpotifyTrack(title, artists, durationSeconds))) skipped++
    }
    if (tracks.isEmpty()) throw SpotifyImportException(SpotifyFailure.EMPTY_LIBRARY)
    return SpotifyPlaylist(playlistId, name, tracks.toList(), skipped)
}

private class SpotifyHttpTransport {
    private val http = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS).callTimeout(40, TimeUnit.SECONDS)
        .followRedirects(false).followSslRedirects(false).build()

    suspend fun execute(request: Request): SpotifyHttpResponse = suspendCancellableCoroutine { continuation ->
        val call = http.newCall(request)
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (continuation.isActive) continuation.resumeWithException(e)
            }

            override fun onResponse(call: Call, response: Response) {
                try {
                    response.use {
                        val value = SpotifyHttpResponse(it.code, it.body.string(), it.header("Retry-After"))
                        if (continuation.isActive) continuation.resume(value)
                    }
                } catch (error: IOException) {
                    if (continuation.isActive) continuation.resumeWithException(error)
                }
            }
        })
    }
}
