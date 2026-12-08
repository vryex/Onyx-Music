package com.metrolist.music.spotify

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SpotifyPlaylistLinkTest {
    private val id = "37i9dQZF1DXcBWIGoYBM5M"

    @Test fun playlistPageLink() {
        assertEquals(id, parseSpotifyPlaylistId("https://open.spotify.com/playlist/$id"))
    }

    @Test fun playlistLinkWithTrackingParameters() {
        assertEquals(id, parseSpotifyPlaylistId("https://open.spotify.com/playlist/$id?si=abc123&utm_source=copy-link"))
    }

    @Test fun embedLink() {
        assertEquals(id, parseSpotifyPlaylistId("https://open.spotify.com/embed/playlist/$id"))
    }

    @Test fun spotifyUri() {
        assertEquals(id, parseSpotifyPlaylistId("spotify:playlist:$id"))
    }

    @Test fun bareId() {
        assertEquals(id, parseSpotifyPlaylistId(id))
    }

    @Test fun linkWithSurroundingWhitespace() {
        assertEquals(id, parseSpotifyPlaylistId("  https://open.spotify.com/playlist/$id  "))
    }

    @Test fun albumLinkIsNotAPlaylist() {
        assertNull(parseSpotifyPlaylistId("https://open.spotify.com/album/6JWc4iAiJ9U6y9i7p5x8yQ"))
    }

    @Test fun trackLinkIsNotAPlaylist() {
        assertNull(parseSpotifyPlaylistId("https://open.spotify.com/track/3sK8wGT43QFpWrvNQsrQya"))
    }

    @Test fun shortIdIsNotAPlaylist() {
        assertNull(parseSpotifyPlaylistId("37i9dQZF1DXcBWIGoYBM"))
    }

    @Test fun emptyAndUnrelatedTextAreRejected() {
        assertNull(parseSpotifyPlaylistId(""))
        assertNull(parseSpotifyPlaylistId("not a link"))
        assertNull(parseSpotifyPlaylistId("https://example.com/playlist/$id"))
    }
}
