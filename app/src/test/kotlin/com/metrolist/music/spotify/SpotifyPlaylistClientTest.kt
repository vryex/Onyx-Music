package com.metrolist.music.spotify

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.IOException

class SpotifyPlaylistClientTest {
    private fun embedHtml(trackListJson: String, name: String = "Mi Playlist") = """
        <!DOCTYPE html><html><head></head><body>
        <script id="__NEXT_DATA__" type="application/json">{"props":{"pageProps":{"state":{"data":{"entity":{"name":"$name","trackList":$trackListJson}}}}}}</script>
        </body></html>
    """.trimIndent()

    private val twoTracks = """
        [{"title":"Song One","subtitle":"Artist A, Artist B","duration":200000},
         {"title":"Song Two","subtitle":"Artist C","duration":180000},
         {"title":"Song One","subtitle":"Artist A, Artist B","duration":200000},
         {"title":"","subtitle":"Nobody","duration":100000}]
    """.trimIndent()

    @Test fun playlistPageListsTracksWithArtistsAndDuration() = runBlocking {
        val client = SpotifyPlaylistClient(transport = { SpotifyHttpResponse(200, embedHtml(twoTracks)) })
        val playlist = client.loadPlaylist("37i9dQZF1DXcBWIGoYBM5M")
        assertEquals("Mi Playlist", playlist.name)
        assertEquals(
            listOf(
                SpotifyTrack("Song One", listOf("Artist A", "Artist B"), 200),
                SpotifyTrack("Song Two", listOf("Artist C"), 180),
            ),
            playlist.tracks,
        )
        assertEquals(2, playlist.skipped)
    }

    @Test fun missingTrackListMeansPrivateOrRemovedPlaylist() = runBlocking {
        val client = SpotifyPlaylistClient(transport = { SpotifyHttpResponse(200, "<html><body>error</body></html>") })
        val failure = runCatching { client.loadPlaylist("37i9dQZF1DXcBWIGoYBM5M") }.exceptionOrNull() as SpotifyImportException
        assertEquals(SpotifyFailure.PLAYLIST_NOT_FOUND, failure.reason)
    }

    @Test fun notFoundPageIsReportedAsPlaylistNotFound() = runBlocking {
        val client = SpotifyPlaylistClient(transport = { SpotifyHttpResponse(404, "") })
        val failure = runCatching { client.loadPlaylist("37i9dQZF1DXcBWIGoYBM5M") }.exceptionOrNull() as SpotifyImportException
        assertEquals(SpotifyFailure.PLAYLIST_NOT_FOUND, failure.reason)
    }

    @Test fun emptyPlaylistIsReportedAsEmptyLibrary() = runBlocking {
        val client = SpotifyPlaylistClient(transport = { SpotifyHttpResponse(200, embedHtml("[]")) })
        val failure = runCatching { client.loadPlaylist("37i9dQZF1DXcBWIGoYBM5M") }.exceptionOrNull() as SpotifyImportException
        assertEquals(SpotifyFailure.EMPTY_LIBRARY, failure.reason)
    }

    @Test fun rateLimitWaitsAndRetriesInsteadOfFailingAtOnce() = runBlocking {
        val waits = mutableListOf<Long>()
        var calls = 0
        val client = SpotifyPlaylistClient(
            transport = {
                calls++
                if (calls == 1) SpotifyHttpResponse(429, "{}", "3")
                else SpotifyHttpResponse(200, embedHtml("""[{"title":"Song One","subtitle":"Artist A","duration":200000}]"""))
            },
            wait = { waits.add(it) },
        )
        val playlist = client.loadPlaylist("37i9dQZF1DXcBWIGoYBM5M")
        assertEquals(1, playlist.tracks.size)
        assertEquals(listOf(3000L), waits)
    }

    @Test fun offlineFailureIsReportedAsNetwork() = runBlocking {
        val client = SpotifyPlaylistClient(transport = { throw IOException("offline") }, wait = {})
        val failure = runCatching { client.loadPlaylist("37i9dQZF1DXcBWIGoYBM5M") }.exceptionOrNull() as SpotifyImportException
        assertEquals(SpotifyFailure.NETWORK, failure.reason)
    }
}
