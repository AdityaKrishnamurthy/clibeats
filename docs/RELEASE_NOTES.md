# CLIBeats 2.20.0

**Android 8.0 and newer** · Install `CLIBeats-v2.20.0.apk` over your existing app. The download includes a separate `SHA256SUMS.txt` for verification.

This update brings local and online music into one search, improves playback on unreliable connections and gives you more control over artwork, gestures and sound.

## Music and search

- **One search for your library and YouTube Music.** Local matches appear first. A phone or globe marks the source, and both versions of the same recording stay available. Matching playlists start collapsed. Swipe or hold a song for queue and playlist actions.
- **Playback recovery.** Smaller network requests, more buffering and cancellation of competing preloads help songs start and keep playing. If a stream stalls, CLIBeats can clear failed cache entries, try another format and retry with increasing delays. Pausing or skipping cancels pending recovery.
- **Network changes.** Artist pages, albums, search and online collections can retry after connectivity improves while keeping loaded results visible.
- **Lyrics.** Audio gets priority at startup. CLIBeats prefers syllable timing, then line timing, then plain text. Better timing can replace a cached lower-quality match.
- **Sound.** High-precision processing is automatic on compatible devices. The quality panel distinguishes the source from the app’s audio output. A 32-bit float output does not change a lossy stream into lossless audio or guarantee the hardware’s output format.

## Artwork and controls

Motion covers can now animate the blurred Now Playing background in sync. Lock-screen and notification artwork use separate edge-to-edge crops that account for faces and other subjects. Android still controls the native media card, clock and fingerprint prompt.

Action messages appear above the mini player while browsing and at the top of Now Playing. Supported actions, including adding songs to a playlist, offer Undo.

## Settings and defaults

These are the defaults for a fresh install. Existing saved preferences may differ.

| Setting | Default | How to use it |
| --- | --- | --- |
| Animated covers | On | Settings → Appearance → Now Playing. Supported tracks can use motion artwork. |
| Animated blurred background | On | Toggle separately under Now Playing. Background blur requires Android 12 or newer. |
| Lock screen album art | Off | Settings → Appearance → Lock screen. Pick a restore image once before enabling. Only the lock wallpaper changes. |
| Auto subject framing | On | Turn it off to adjust the lock-screen focal point manually. |
| Animate live wallpaper | On when the CLIBeats live wallpaper is active | Applying a live wallpaper is optional. This switch does not animate static covers. Android decides which screens are available. |
| Important only | Off | Settings → Appearance → Feedback messages. All action messages are shown by default. |
| Drag for two actions | Off | Settings → Gestures. A single swipe right queues a song and left toggles Favorite. Enable dragging for a short action at 25% or a second action at 50%. The longer drag defaults to Play Next on the right and Add to Playlist on the left. |
| Album art and mini player swipes | Both on | Separate switches in Gestures. Swipe left for next and right for previous. |
| Volume boost | Off | Tap the volume percentage in Now Playing to access boost up to 200%. Start low and use Reset to return to normal. |

**Wallpaper restoration.** With static lock art enabled, CLIBeats restores your chosen image after an eight-second pause, when playback ends or when you dismiss the app from Recents. If you choose a different wallpaper in Android, CLIBeats stops replacing it. If your phone only offers a combined Home and Lock destination for live wallpaper, use static lock art to keep Home unchanged.

Thanks to @Omprakash-p06 for the playback stall investigation and recovery work in #49.

[Earlier releases through 2.15.0](https://github.com/Omprakash-p06/clibeats/blob/main/docs/RELEASE_HISTORY.md)
