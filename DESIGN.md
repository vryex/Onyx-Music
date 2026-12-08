# Sonet · Black Liquid Glass

The approved ten-screen image is the visual reference. The composition centers on the artwork, with black around it and white controls. Sonet keeps its S, its original artwork-driven fade, and its Android gestures. The reference's example catalog is illustrative. In production, every shelf and action uses Sonet's real data.

## Foundations

| Role | Specification |
| --- | --- |
| AMOLED canvas | `#000000` in dark mode by default. The non-AMOLED dark canvas is `#101012`. |
| Raised surfaces | `#111113`, `#19191D`, or `#232327` by elevation. |
| Type and glyphs | `#F7F7F8` foreground, `#A5A5AE` secondary, quiet separators `#25252B`. |
| Accent | Off-white on dark UI by default, an accessible color from the active cover when enabled. |
| Type | Android system font. 34 sp bold for destinations, 22 sp semibold for sections and track titles, 16 sp for rows, 12–14 sp for metadata. |
| Rhythm | 20 dp page inset, 24 dp section spacing, 12 dp artwork gap, 48 dp minimum touch target. |
| Corners | 6 dp for song thumbnails, 10 dp for artwork, 24 dp for elevated menus, pill for bottom chrome. |

## Layouts

- **Home** — Sonet and the profile entry, then a short artwork-led feature and shelves of recent listening and recommendations. Preserve the existing sources, shortcuts and loading states.
- **Library** — Direct access to collection categories, then recent covers and saved content. Favorites, history, downloads and songs use compact rows, meaningful artwork and existing playback actions.
- **Search** — One prominent field, four discovery entries and dense results. Genres and moods, charts, new releases and the library open their existing catalog destinations.
- **Album, artist and playlist** — Focus attention on artwork and one main play action. Preserve artist details, track actions, and local playlist management. Use a contained square cover on albums/playlists and an artwork fade on artist headers.
- **Profile** — Customizable identity over its own artwork with listening history and editing affordances. Keep the established credits for Vryex and TheSupR1 and upstream attribution.
- **Settings, Studio and equalizer** — Plain grouped controls on the canvas, with a live artwork preview in Studio. The equalizer uses a seven-band editor backed by the playback processor, with imported profiles and system EQ available. Settings persist in DataStore and use the current player and lyrics paths.
- **Export and import** — Keep existing actions, progress, cancellation, errors and formats. Saving an audio file and downloading for offline playback remain separate actions.

## Bottom chrome and playback

Use a compact floating bar with Home, Library and Search icons, accessible names and existing long-press actions. Its container respects horizontal and gesture insets. The compact three-tab layout uses outlined icons directly on the canvas. Put the glass miniplayer above it with a 40 dp cover and track information on the left, white transport on the right, and an isolated progress draw pass. The expanded player replaces the miniplayer.

At 411 dp, Classic keeps a square cover up to 347 dp across. Immersive widens the artwork and extends the pigment fade. Essential reduces the artwork size and uses a shorter fade. Expanded track and artist names are centered, with up to two title lines. The compact artwork and metadata move above the synced lyrics pane. White glyphs sit directly on the background for transport. Repeat, shuffle, radio, queue, favorite, lyrics, video and other supported actions stay reachable. The artwork wash fades into black toward the transport area.

Synced lyrics use the existing timing and scroll behavior, with an active white line and softly dimmed inactive lines. The optional inactive-line blur is bounded. The existing 320 ms artwork flight lands at a 44 dp mini-cover, centered with the track metadata. The metadata itself changes position immediately. The Android animator scale applies to interactive motion.

## Glass and compatibility

Only floating chrome, menus and selectors sample the pixels behind them. Keep the source content on a separate Compose layer and reuse that layer across bottom surfaces. Android 12+ supports backdrop blur, Android 13+ can add lens refraction through RuntimeShader. Use blur before refraction, a neutral tint for contrast, and no chromatic aberration, bright edge, or built-in glass shadows. When glass is off or the effect is unsupported, use an opaque surface. Separate Android dialog windows use native window blur only while the system enables it.

Use Kyant Backdrop 1.0.6 (Apache-2.0). Its Android artifact requires compile SDK 36, within Sonet's SDK 37 configuration. The vvccwang guide (MIT) documents this API, compatible effects and source/surface placement. Artefact (MIT or Apache-2.0) serves as a reference for restricting glass to floating chrome. Sonet uses its own typography, assets, layout and effect settings.

- [Kyant AndroidLiquidGlass](https://github.com/Kyant0/AndroidLiquidGlass)
- [vvccwang compatibility and placement guide](https://github.com/vvccwang/android-liquid-glass/blob/main/SKILL.md)
- [Artefact](https://github.com/Chethan616/Artefact)
- [Android RenderEffect](https://developer.android.com/reference/android/graphics/RenderEffect)

Artwork extraction is keyed to the actual image URL and uses the existing Coil cache. Playback position stays on the dedicated progress draw paths. Verify the release signing, playback, navigation and Studio at phone width with reduced motion and refraction disabled as well as enabled.
