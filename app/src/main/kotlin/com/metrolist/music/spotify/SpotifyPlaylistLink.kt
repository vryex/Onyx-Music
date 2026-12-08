package com.metrolist.music.spotify

/**
 * Extracts a Spotify playlist id from the forms users paste: a
 * playlist page or embed link (with or without tracking query
 * parameters), a `spotify:playlist:` URI, or a bare id. Returns null
 * when the text is not a playlist link at all (album, track, artist
 * and profile links all return null), so the screen can ask for a
 * valid playlist link instead of fetching the wrong thing.
 *
 * Spotify ids are 22 base62 characters; anything shorter, longer or
 * with other characters is not an id.
 */
fun parseSpotifyPlaylistId(input: String): String? {
    val text = input.trim()
    if (text.isEmpty()) return null
    val url = Regex(
        """^(?:https?://)?(?:open\.spotify\.com/(?:embed/)?playlist/|spotify:playlist:)([A-Za-z0-9]{22})(?:[?/#].*)?$"""
    ).matchEntire(text)?.groupValues?.getOrNull(1)
    if (url != null) return url
    return Regex("""^[A-Za-z0-9]{22}$""").matchEntire(text)?.value
}
