package com.metrolist.music.spotify

import com.metrolist.music.utils.YouTubeConnectionDiagnostics
import com.metrolist.innertubex.InnerTubeHttpException
import java.io.IOException
import com.metrolist.innertube.YouTube
import com.metrolist.innertube.models.SongItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive

internal data class SpotifySearchPage(val songs: List<SongItem>, val continuation: String? = null)
internal interface SpotifySongSearch {
    suspend fun search(query: String, videos: Boolean = false): SpotifySearchPage
    suspend fun continuation(token: String): SpotifySearchPage
}

internal class YouTubeSpotifySongSearch : SpotifySongSearch {
    override suspend fun search(query: String, videos: Boolean): SpotifySearchPage {
        SpotifyRequestPacer.shared.awaitTurn()
        val result = YouTube.search(query, if (videos) YouTube.SearchFilter.FILTER_VIDEO else YouTube.SearchFilter.FILTER_SONG).getOrThrow()
        return SpotifySearchPage(result.items.filterIsInstance<SongItem>(), result.continuation)
    }
    override suspend fun continuation(token: String): SpotifySearchPage {
        SpotifyRequestPacer.shared.awaitTurn()
        val result = YouTube.searchContinuation(token).getOrThrow()
        return SpotifySearchPage(result.items.filterIsInstance<SongItem>(), result.continuation)
    }
}

internal data class SpotifyResolution(val song: SongItem? = null, val failure: SpotifyMatchFailure? = null)

internal class SpotifyTrackResolver(
    private val search: SpotifySongSearch = YouTubeSpotifySongSearch(),
    private val wait: suspend (Long) -> Unit = { delay(it) },
) {
    suspend fun resolve(track: SpotifyTrack): SongItem? = resolveDetailed(track).song

    suspend fun resolveDetailed(track: SpotifyTrack, quickOnly: Boolean = false): SpotifyResolution {
        if (track.artists.isEmpty() || track.title.isBlank()) return SpotifyResolution(failure = SpotifyMatchFailure.TITLE)
        val failures = mutableSetOf<SpotifyMatchFailure>()
        val visited = mutableSetOf<String>()
        var requests = 0
        fun best(page: SpotifySearchPage, videos: Boolean): SongItem? = page.songs
            .asSequence().filterNot { it.isEpisode }.distinctBy { it.id }
            .mapNotNull { song ->
                val match = SpotifyImportRules.evaluate(track, song.title, song.artists.map { it.name }, song.duration,
                    videos || song.isVideoSong, song.album?.name)
                match.failure?.let(failures::add)
                match.score?.let { song to it }
            }
            .sortedWith(compareByDescending<Pair<SongItem, Int>> { it.second }.thenBy { it.first.id })
            .firstOrNull()?.first
        suspend fun query(value: String, videos: Boolean): SpotifySearchPage? {
            if (requests >= MAX_REQUESTS || !visited.add("$videos:$value")) return null
            requests++
            return retry { search.search(value, videos) }
        }
        suspend fun following(page: SpotifySearchPage?, videos: Boolean): SongItem? {
            var token = page?.continuation
            repeat(1) {
                val next = token ?: return null
                if (requests >= MAX_REQUESTS || !visited.add("continuation:$next")) return null
                requests++
                val more = retry { search.continuation(next) }
                best(more, videos)?.let { return it }
                token = more.continuation
            }
            return null
        }
        val original = "${track.title} ${track.artists.first()}"
        val cleaned = SpotifyImportRules.cleanedQuery(track)
        val first = query(original, false)
        first?.let { best(it, false) }?.let { return SpotifyResolution(song = it) }
        val secondary = if (SpotifyImportRules.normalized(cleaned) != SpotifyImportRules.normalized(original)) query(cleaned, false) else null
        secondary?.let { best(it, false) }?.let { return SpotifyResolution(song = it) }
        if (quickOnly) return SpotifyResolution(failure = failures.maxByOrNull { it.ordinal } ?: SpotifyMatchFailure.NO_RESULTS)
        for (page in listOfNotNull(secondary, first)) {
            following(page, false)?.let { return SpotifyResolution(song = it) }
        }
        val video = query(cleaned, true)
        video?.let { best(it, true) }?.let { return SpotifyResolution(song = it) }
        following(video, true)?.let { return SpotifyResolution(song = it) }
        val title = SpotifyImportRules.cleanedTitle(track)
        val variants = listOf("$title ${track.artists.joinToString(" ")}", "${track.artists.first()} - $title", "\"$title\" ${track.artists.first()}")
            .filter { SpotifyImportRules.normalized(it) !in setOf(SpotifyImportRules.normalized(original), SpotifyImportRules.normalized(cleaned)) || it.contains('"') }
            .distinct()
        for (variant in variants) {
            val page = query(variant, false) ?: continue
            best(page, false)?.let { return SpotifyResolution(song = it) }
            following(page, false)?.let { return SpotifyResolution(song = it) }
        }
        return SpotifyResolution(failure = failures.maxByOrNull { it.ordinal } ?: SpotifyMatchFailure.NO_RESULTS)
    }

    /**
     * Hard cap on searches for one track: the quick queries, one
     * continuation page each, one video search and one title variant.
     * A library import multiplies this by the number of songs, so a
     * generous cap here is what saturates the server — keep it small
     * and let the manual retry handle the hard cases.
     */
    private companion object { const val MAX_REQUESTS = 8 }

    private suspend fun <T> retry(block: suspend () -> T): T {
        repeat(3) { attempt ->
            currentCoroutineContext().ensureActive()
            try { return withTimeout(10_000L) { block() } }
            catch (error: TimeoutCancellationException) {
                currentCoroutineContext().ensureActive()
                if (attempt == 2) {
                    YouTubeConnectionDiagnostics.record("import", error)
                    throw SpotifyImportException(SpotifyFailure.NETWORK)
                }
                wait((attempt + 1) * 1500L)
            }
            catch (error: CancellationException) { throw error }
            catch (error: Exception) {
                currentCoroutineContext().ensureActive()
                val status = (error as? InnerTubeHttpException)?.status?.value
                val reason = when {
                    status == 429 -> SpotifyFailure.RATE_LIMIT
                    status == 401 || status == 403 -> SpotifyFailure.FORBIDDEN
                    status != null && status in 400..499 -> SpotifyFailure.RESPONSE
                    error !is IOException && status == null -> SpotifyFailure.RESPONSE
                    else -> SpotifyFailure.NETWORK
                }
                if (reason != SpotifyFailure.NETWORK || attempt == 2) {
                    YouTubeConnectionDiagnostics.record("import", error)
                    throw SpotifyImportException(reason)
                }
                wait((attempt + 1) * 1500L)
            }
        }
        throw SpotifyImportException(SpotifyFailure.NETWORK)
    }
}
