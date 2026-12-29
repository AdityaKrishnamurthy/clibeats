# CLIBeats v2.15.0 — Release Notes

**Android 8.0+ (API 26+)** · **Download** `CLIBeats-v2.15.0.apk` · **Verify** `SHA256SUMS.txt`

Much faster YouTube Music song loading (under 1 second, down to ~200ms for stream lookup), reliable lyrics translation and pronunciation, a consistent full-width Now Playing album cover across all phone sizes, Battery Saver quality-switch fixes, and smoother album & multi-artist navigation.

## Faster playback & reliability

- **~200ms song stream lookup (under 1s playback):** Switched to a direct single-request stream resolver with a cached session token instead of slow multi-step fallbacks and failing 403 retries. Uncached songs now start in under 1 second, with zero retry flicker or unexpected skips.
- **Instant starts for upcoming & visible songs:** Preloads the first ~5 seconds (96KB) of upcoming and visible tracks into cache while keeping connections warm, so tapped songs start in ~100ms (automatically paused when Battery Saver is on).
- **Prioritizes the song you just tapped:** Gives the active track full network priority until audio starts before loading next-track artwork or radio suggestions, and keeps you on the current song if a stream needs a retry instead of skipping away.
- **Battery Saver quality-switch fix:** Separated cached audio by quality tier so turning Battery Saver off immediately plays High quality instead of reusing cached low-bitrate audio.

## Lyrics, translation & pronunciation

- **Fast, reliable translation & pronunciation:** Uses multiple independent translation endpoints with automatic failover when one is rate-limited, loads translation and pronunciation in parallel so each appears as soon as it is ready (~200–350ms), and includes an offline on-device pronunciation fallback if no translation server is reachable.
- **Faster online lyrics loading:** Prioritizes fast, live lyrics sources and stops waiting on slow or down backup servers once synced lyrics arrive (~0.5–0.9s instead of up to 9s), and fixes YouTube Music lyrics lookup for library-saved tracks.

## Now Playing & UI

- **Consistent album art across all devices:** Now Playing now adjusts its spacing, waveform height, and button sizing smoothly to each phone's usable screen height (including 3-button navigation bars, smaller displays, and larger font sizes), so the album cover stays big and full-width instead of shrinking on shorter screens.
- **Improved song menu:** Fixed bottom spacing on Android 15 edge-to-edge screens, always shows **View album**, and lets you pick either all artists together or any individual artist from **View artist** on collaborations.

---

# CLIBeats v2.14.0 — Release Notes

**Android 8.0+ (API 26+)** · **Download** `CLIBeats-v2.14.0.apk` · **Verify** `SHA256SUMS.txt`

Major battery-life improvements, a new OLED Battery Saver widget, unified Library browsing, Playback DND & Battery Saver modes, faster song long-press menus, reliable YouTube Music playback, and automatic cleanup of downloaded update APKs.

## Battery & power

- **Hardware DSP audio offload:** Enabled Media3 audio offload whenever EQ and Automix are off (or when Battery Saver is on) so the CPU can sleep during screen-off playback.
- **Lower background wakeups:** Paused 500ms position ticks and artwork/lyrics prefetch while the screen is off, dropped network wake locks once a track is buffered, reduced queue position writes to every 30s, and put Automix to sleep until the last 22s quiet-tail window.
- **Battery Saver mode:** Added a dedicated **Battery saver** toggle in **Settings → Playback & quality** that switches to low-bitrate streams, keeps hardware DSP offload on, and disables background prefetch and live widget ticks.
- **Battery Saver widget:** Added **`CLIBeats · Battery Saver (4×2)`** — a true-black OLED widget with event-only updates (zero polling or lyric redraws), plus a one-tap **`[ + ADD ]`** card at the top of **Settings → Appearance → Widgets**.

## Playback & DND

- **DND mode:** Added a **DND mode** toggle in **Settings → Playback & quality** that silences app notifications while music plays while still allowing calls, repeat callers, and alarms.
- **YouTube Music playback fix:** Updated InnerTube client configs and retry fallback so tracks that previously returned HTTP 403 or sign-in prompts play reliably.

## Library, UI & updater

- **Unified Library:** Merged online and local **Tracks**, **Artists**, and **Albums** into one view with `ALL | ONLINE | LOCAL` filters (default `ALL`), and removed the `[ CLEAR ONLINE ]` button.
- **Faster song menu:** Cut long-press hold time to 220ms with instant haptic feedback and replaced the slow-sliding bottom sheet with an immediate bottom dialog.
- **Clean in-app updates:** Automatically deletes leftover `CLIBeats-*.apk` files from Downloads right after an update installs (`MY_PACKAGE_REPLACED`), on app launch, and before downloading a new update.

---

# CLIBeats v2.13.4 — Release Notes

**Android 8.0+ (API 26+)** · **Download** `CLIBeats-v2.13.4.apk` · **Verify** `SHA256SUMS.txt`

Dedicated full-width widgets tailored for Kvaesitso Launcher, keeping the standard grid-launcher widgets unchanged.

## Home-screen widgets

- **Kvaesitso widgets:** Added `CLIBeats · Kvaesitso`, `CLIBeats · Kvaesitso Compact`, and `CLIBeats · Kvaesitso Large` sized for Kvaesitso's full-width card layout and adjusted for its `8dp` host padding so artwork, waveform, lyrics, and controls fit without clipping or side gaps.

---

# CLIBeats v2.13.3 — Release Notes

**Android 8.0+ (API 26+)** · **Download** `CLIBeats-v2.13.3.apk` · **Verify** `SHA256SUMS.txt`

Playback reliability fixes, cleaner Equalizer controls with a live spectrum, and layout polish across devices.

## Playback & UI

- **Reliable playback & play/pause state:** Fixed stream fallback retry handling and prevented the play button from appearing paused while audio is still buffering.
- **Single-line `[ LOCAL ]` badge:** Kept the `[ LOCAL ]` badge on one line on narrower screens.
- **Volume pointer:** Shortened the vertical volume slider pointer to a cleaner height.

## Equalizer

- **Auto-enable on open:** Opening the Equalizer screen now enables the equalizer by default.
- **Cleaner layout & live spectrum:** Streamlined the equalizer layout (even preset rows, centered zero labels, larger tap targets) and added a smooth post-EQ spectrum visualizer that reacts to the playing track and band gain changes.

## Home-screen widgets

- **Inline lyrics on shorter 4×2 cells:** Adjusted the medium-card inline lyric height threshold so lyrics appear cleanly on more launchers without needing to toggle lyrics mode.

---

# CLIBeats v2.13.2 — Release Notes

**Android 8.0+ (API 26+)** · **Download** `CLIBeats-v2.13.2.apk` · **Verify** `SHA256SUMS.txt`

A widget layout fix for shorter launcher cells and larger system font scales (including Nothing OS).

## Home-screen widgets

- **No clipped artist names:** Normalized the 4×2, 4×3, 4×1, 2×1, and lyrics-mode widget headers so the track title and artist always keep their full height instead of being compressed on shorter OEM launcher cells or larger font scales.
- **Responsive inline lyrics & padding:** Tuned medium-card vertical padding and font-scale-aware inline lyric thresholds so the lyric preview only appears when there is enough room.

---

# CLIBeats v2.13.0 — Release Notes

**Android 8.0+ (API 26+)** · **Download** `CLIBeats-v2.13.0.apk` · **Verify** `SHA256SUMS.txt`

Follow synced lyrics from your home screen, see animated album covers in Now Playing, and smooth out the gaps between songs with Automix.

## Home-screen widgets

- The 4×2 and 4×3 widgets show the current synced lyric alongside the playback controls. Tap the lyrics icon beside Favorites to see the current and next lines at a larger size. Tap it again to return to the controls.
- When a song has syllable timing, the widget highlights lyrics as they are sung.

## Now Playing

- Animated artwork plays for supported online releases. Local songs can use a GIF or animated WebP with the same filename as the song, such as `Song.flac` and `Song.webp`. Rescan the music folder after adding a cover. Local cover animation requires Android 9 or later.
- Animated covers are on by default. To use still artwork, turn them off in **Settings → Appearance → Now Playing**.
- The YouTube Music quality pill shows the average bitrate of the stream being played when that information is available.

## Playback and Home

- Turn on **Automix** under **Settings → Playback & quality** to fade out near the end of one song and fade in at the start of the next. Automix can advance past a long silent ending and respects repeat-one and the end-of-track sleep timer.
- **Recently Played** on Home shows the four most recent songs.

---

# CLIBeats v2.12.0 — Release Notes

**Build target:** Android 8.0+ (API 26+) · **Download:** `CLIBeats-v2.12.0.apk` (verify with `SHA256SUMS.txt`)

Change songs without leaving the music: swipe the album cover or the mini player, and choose which direction skips.

## Highlights
- 👆 **Swipe to skip:** swipe the cover on Now Playing, or the artwork and title on the mini player, to move between songs.
- ↩️ **Swipe back goes back:** a back-swipe jumps straight to the previous queue entry, even after the restart point.
- ⚙️ **Make it yours:** turn player swiping off, or reverse it so right skips forward, in **Settings → Gestures**.
- 📻 **Suggestions on the next page:** when autoplay has queued related tracks, they're already there to swipe into.

## Player swipes
- **Now Playing:** the album artwork is a pager. Swipe left for the next queued or suggested song, right for the previous one.
- **Mini player:** flick the artwork and title left or right. It follows your finger a little, ticks once when you pass the threshold, and snaps back on a short drag.
- Everything stays in sync: skip buttons, auto-advance, Bluetooth and widget controls, and queue reorders all move the cover to the right song.
- A song queued twice can still be reached by swiping to its position.
- The other gestures keep working: swipe down to close, swipe up for lyrics, and the waveform is still scrub-only.

## Gesture settings
- **Swipe to skip songs** (on by default): enables the Now Playing and mini-player swipes.
- **Reverse player swipe** (off by default): right skips forward and left skips back.
- **Reset** restores both, along with your other gesture settings.

## Notes
- Swiping back always goes to the previous queue entry instead of restarting the current song. Use the Previous button when you want the restart-first behavior.
- Autoplay suggestions only appear when autoplay is on, the queue is not on repeat, and the device is online.

---

# CLIBeats v2.11.1 — Release Notes

**Build target:** Android 8.0+ (API 26+) · **Download:** `CLIBeats-v2.11.1.apk` (verify with `SHA256SUMS.txt`)

A small widget fix: the output device now shows as a clear icon instead of a text badge.

## Highlights
- 🎧 **Crisp output icons:** the widget shows headphones, Bluetooth or a speaker, not `[ SPEAKER ]` text.
- ♿ **Readable labels:** screen readers still get the device's name.

## Home-screen widgets
- The medium and large widgets draw a vector icon for the current output: headphones for wired, Bluetooth for wireless, and a speaker for the phone or other outputs.
- Wireless and wired icons use the accent colour; the speaker uses secondary text, so it stays quiet.
- A short medium card hides the icon to keep the controls in view.
- The widget refreshes when the output *type* changes, not just the name.

---

# CLIBeats v2.11.0 — Release Notes

**Build target:** Android 8.0+ (API 26+) · **Download:** `CLIBeats-v2.11.0.apk` (verify with `SHA256SUMS.txt`)

Choose where your lyrics come from, pick your own fonts, set streaming quality for Wi-Fi and mobile data, and see exactly what CLIBeats stores on your phone.

## Highlights
- 🎤 **Pick the lyrics source** for any song, and see which services have lyrics for it.
- 🔤 **Fonts:** a new Now Playing title font (Space Grotesk), plus any font on your phone or your own `.ttf` / `.otf`.
- 📶 **Streaming quality** for Wi-Fi and mobile data: High (default), Auto or Low.
- 💾 **Storage & cache** now matches Android's App info and shows what you can clear.
- 🌊 **Waveform colours** and an optional "hide buttons while seeking".
- ↕️ **Reorder playlists only when you want to**, with a REORDER button.

## Lyrics
- **Choose the source:** tap the label at the top left of the lyrics (e.g. `SYLLABLE · APPLE ▾`). Every service is listed with a dot:
  - 🟢 has lyrics (and says whether they're syllable, line or plain)
  - ⚪ has none
  - 🔴 couldn't be reached
- Your pick is remembered for that song. **Auto** goes back to the best match. The version Auto picked is kept, so it comes back straight away, even offline or when a service is down.
- More songs get syllable sync: titles with a `[From …]` or `(From "…")` tag are also searched without it.

## Now Playing
- **New title font: Space Grotesk.** Clean and easy to read, and it still fits the terminal look. The artist stays in JetBrains Mono.
- **Waveform colour:** White (default), Soft, Accent or Grey, in **Settings → Appearance → Waveform**.
- **Hide buttons while seeking:** optional, off by default. When on, play, skip, shuffle and repeat fade out while you drag the waveform.
- The quality pill shows **`HI-RES LOSSLESS`** for 24-bit and above, and `LOSSLESS` for 16-bit.

## Fonts
- Choose the font for the **lyrics** and for the **Now Playing title and artist**:
  - built in: Poppins (lyrics default), Space Grotesk (title default), JetBrains Mono
  - your phone's own font, or any font installed on the phone
  - your own `.ttf` / `.otf` file
- **Size sliders:** lyrics 70–160%, Now Playing title 80–140%, with live previews.
- Fonts on your phone are used where they are, so the app doesn't grow.

## Streaming quality
- New page **Settings → Streaming quality**, set separately for **Wi-Fi** and **mobile data**:
  - **High** (default): the best stream (about 160 kbps)
  - **Auto:** High on a fast connection, medium (about 128 kbps) or Low when slower, Low with Data Saver on mobile data
  - **Low:** the smallest stream, uses the least data
- Changes apply from the next song. Downloads are always the best quality.
- Switching quality never replays a song at its old quality.

## Storage & cache
- **The total matches Android's App info → Storage.** A bar splits it into what **can be cleared** and what's **kept**.
- **Can be cleared:** songs cache, cover art cache, local song covers, saved lyrics, temporary files.
- **Kept:** downloads, library and settings, and the app itself.
- Rows that don't apply to you are hidden (no local music, no downloads, nothing to clear).
- **Local song covers take far less space:** they're stored at 1000 px instead of full size, and covers of removed songs are deleted.

## Playlists
- **REORDER** sits next to Play and Shuffle. Tap it to show the drag handles, move songs, then tap **DONE**. It's in your playlists and Favorites. Most Played and Downloaded keep their order.
- Play, Shuffle and Reorder have proper icons. The shuffle symbol used to show as a stray mark.
- **Local playlists** (M3U/PLS) can be reordered too.
- **Clear all** stays in Favorites and Most Played.

## Settings
- **Appearance** now groups Theme, Widgets, Fonts and Waveform, and sits at the top.
- Descriptions fit on one line and never break mid-sentence.

## Fixes
- Choosing **Auto** after picking a line-synced source no longer leaves you stuck on line sync. The syllable version comes back.
- Translations of a previously picked lyrics version can no longer overwrite the current one.
- Reordering Your Playlists no longer resets the order of local playlists.
- **Faster play after reopening the app:** the paused song gets its stream ready in the background.
- A stream error while paused no longer starts the music by itself.
- Settings → Storage counted lyrics, covers and app files incorrectly. The totals are now accurate.

---

# CLIBeats v2.10.6 — Release Notes

**Build target:** Android 8.0+ (API 26+) · **Download:** `CLIBeats-v2.10.6.apk` (verify with `SHA256SUMS.txt`)

A cleaner Now Playing screen, lyrics inside exported files, a more responsive equalizer, and a translucent widget style.

## Now Playing
- **Cleaner layout:** "Playing from YouTube Music" (or Downloads / Local files) and the playlist sit above the cover and fold away in lyrics mode. Below the cover: just the title, artist and a small quality pill.
- **Quality pill:** `OPUS · 160K` for streams, `LOSSLESS · FLAC` for 16-bit lossless files, `HI-RES · FLAC` for 24-bit and above. Tap it for the file's details: title, artist, album, duration, source, format, bitrate, sample rate, bit depth and path.
- **Device switcher** moved next to the volume slider and EQ.
- The song title uses the phone's own font again.

## Lyrics & downloads
- **Syllable-synced lyrics first:** downloads and exports use word-by-word lyrics when available, line-synced otherwise.
- **Lyrics live inside the `.opus` file:** no more separate `.lrc` files, and local songs read their lyrics from the embedded tag.

## Local music
- **Rescan is accurate and quick:** edited tags are picked up, and songs deleted from the folder disappear from the Library (even when the folder is now empty). Unchanged songs and covers are skipped.

## Equalizer
- **Changes apply while you drag**, and bass and treble boosts now reach the frequencies between sliders, so +9 dB is clearly audible.

## Widgets & settings
- **New Translucent style** next to Frosted (default) and Solid TUI, with a **background opacity** slider.
- **Settings → Themes** opens collapsed with the theme first; the widget style sits below.

## Home
- Recently played no longer shows the song length on the right.

---

# CLIBeats v2.10.5 — Release Notes

**Build target:** Android 8.0+ (API 26+) · **Download:** `CLIBeats-v2.10.5.apk` (verify with `SHA256SUMS.txt`)

Downloads in the best quality, exported as proper `.opus` files, a stronger equalizer, new widget sizes, and fixes for freezes and slow downloads.

## Downloads & export
- **Always the best quality:** downloads use the highest-bitrate Opus stream, even with Data saver on. A song already streamed in full at high quality is copied from the cache instantly.
- **Exports are standard `.opus` files:** the Opus audio is repackaged from WebM into Ogg without re-encoding. Each file carries the title, artist, album, album artist, lyrics and a JPEG cover, with a matching `.lrc` beside it when synced lyrics exist. Older non-Opus downloads are re-fetched in Opus on export when possible (the original is kept if that fails).
- **Export copies, never moves:** songs stay downloaded in the app. "Move from cache" is gone (it could export half-cached songs).
- **Faster downloads:** a song is marked done as soon as it's saved, without waiting for tags to be written.

## Equalizer
- **The 10-band EQ now processes the audio inside CLIBeats**, before the phone's own effects (Dolby and others), so the bands work on phones where they previously did nothing.

## Home-screen widgets
- **Five sizes:** 2×1 Mini and 2×2 Small join 4×1, 4×2 and 4×3. Frosted is the default style and Solid TUI is still available.
- **Sharper waveform**, drawn at the widget's real width, and **tap-to-seek** on the 4×2 and 4×3 widgets.

## Library
- **Reorder your playlists:** Library → Your Playlists has a reorder button when you have two or more.

## Backup
- **History keeps the 5,000 most recent plays** (was 20,000), plus the last play of each older song so Library → Online is still complete after a restore.

## Fixes
- **No more freeze when Android Auto or another media app connects** to CLIBeats.
- **Importing a large playlist (~300 songs) no longer freezes the app.**
- Lighter widget updates at startup and while streaming.

---

# CLIBeats v2.10.4 — Release Notes

**Build target:** Android 8.0+ (API 26+) · **Download:** `CLIBeats-v2.10.4.apk` (verify with `SHA256SUMS.txt`)

Fixes Harmonoid showing "Unknown Artist/Album" and missing cover art on exported downloads.

## Downloads & metadata
- **MP4 (`.m4a`) is the preferred download stream** (already in v2.10.3) and exports now **remux fragmented DASH MP4s** to a standard container before tagging, so `©nam`, `©ART`, `aART`, `©alb`, `covr`, and `©lyr` atoms land at correct offsets.
- **Cover art is transcoded to baseline JPEG** before embedding, so WebP thumbnails from YouTube are no longer written as JPEG `covr` (which Harmonoid and MediaStore rejected).
- **Album falls back to the track title** and artist to "Unknown Artist" only as a last resort, preventing "Unknown Album" buckets.
- **Synced lyrics (LRC) are embedded in `©lyr`** and a matching **`.lrc` sidecar** is written next to the exported file.
- Files: `DownloadExporter.kt`, `Mp4FastStartRemuxer.kt`.

## Widget
- Widget changes from the previous in-progress work were **not** included in this release; the widget keeps its v2.10.3 behaviour. A dedicated widget PR will follow.

---

# CLIBeats v2.10.3 — Release Notes

**Build target:** Android 8.0+ (API 26+) · **Download:** `CLIBeats-v2.10.3.apk` (verify with `SHA256SUMS.txt`)

Small fixes for exports, playlist downloads, navigation, and search.

## Downloads & export
- **Exports are now standard audio files:** Opus downloads are written as `.mka` (audio-only Matroska) instead of `.weba`, so Harmonoid, VLC, and Android's media scanner recognise them as music. AAC stays `.m4a`, FLAC stays `.flac`, MP3 stays `.mp3`. Exports remain lossless and bit-exact — the original audio stream is never re-encoded.
- **Clearer export controls:** Settings → Downloads now says **`[ EXPORT TO FOLDER ]`** (and `[ EXPORT ]` per song) and shows the format used.
- **Download a whole playlist:** long-press any playlist and choose **`DOWNLOAD FOR OFFLINE`** to queue every song. Already-downloaded songs are skipped.

## Navigation
- **Back returns to the tab you came from:** from a tab's root, Back now goes to the previous tab instead of always jumping to Home.
- **Fewer stuck tab switches:** a cancelled pager animation can no longer clear the next tab's target, and a delayed Search source toggle no longer fires after you leave Search.

## Search
- **Double-tap Search now types:** focus is requested after the Search tab settles, and the keyboard opens only once the field has an input connection. Previously the keyboard could open while Search was still sliding in, so keystrokes went nowhere.

---

# CLIBeats v2.10.2 — Release Notes

**Build target:** Android 8.0+ (API 26+) · **Download:** `CLIBeats-v2.10.2.apk` (verify with `SHA256SUMS.txt`)

Metadata embedded directly into downloaded files.

## Downloads
- **Artist, cover and lyrics embedded in every download:** songs saved to CLIBeats' private download storage now have their title, artist, album, cover artwork and synced/plain lyrics written into the audio file itself, so external players (VLC, etc.) show the full metadata instead of "Unknown Artist".
- **Move from cache with metadata:** moving songs from the streaming cache or downloads folder to a user-chosen directory continues to compile the same metadata before writing.

---

# CLIBeats v2.10.1 — Release Notes

**Build target:** Android 8.0+ (API 26+) · **Download:** `CLIBeats-v2.10.1.apk` (verify with `SHA256SUMS.txt`)

Complete-song download reliability fix, plus artist details, cover art, and lyrics compiled directly into audio moved from cache or downloads.

## Downloads reliability
- **No partial 1 MiB or truncated downloads:** when a stream server responds to a range request without a total `Content-Range` size, CLIBeats now falls back to a full unranged `GET` instead of saving a 1 MiB slice, and cross-checks byte counts against stream `clen=` metadata before marking a track downloaded.

## Compiled metadata & lyrics on export
- **Artist details, cover art & lyrics baked into exported files:** moving songs with `[ MOVE FROM CACHE ]` (in **Settings → Downloads** or **Settings → Storage & cache**) compiles track title, artist, album, album artist, cover artwork, and synced/plain lyrics directly into `.m4a`, `.weba`/`.webm`, `.ogg`/`.opus`, `.flac`, and `.mp3` files before writing to your chosen folder.
- **Native WebM/WebA local tag support:** CLIBeats' local library scanner and lyrics reader also parse embedded EBML/Matroska tags (`TITLE`, `ARTIST`, `ALBUM`, `LYRICS`, and cover attachments) directly from `.weba`/`.mka` files.

---

# CLIBeats v2.10.0 — Release Notes

**Build target:** Android 8.0+ (API 26+) · **Download:** `CLIBeats-v2.10.0.apk` (verify with `SHA256SUMS.txt`)

Home-screen frosted terminal widgets, lossless export from cache and downloads to any folder, and unified JetBrains Mono terminal typography in Gestures settings.

## Home-screen widgets
- **Responsive frosted terminal widget:** adapts automatically across `4×2` medium card (blurred album backdrop, crisp framed artwork, live `waveformFor()` progress bar with elapsed/duration timestamps, and `[ ◁ ] [ ▶/❚❚ ] [ ▷ ]` controls), `4×1` compact bar, `2×2` square artwork card, and a clean `--idle` state when stopped.
- **`[ FROSTED ]` / `[ SOLID TUI ]` style toggle** in **Settings → Theme & appearance** so you can match blurred album art glass or high-contrast terminal chrome.
- **Hardened across OEM launchers:** tuned for Nothing OS, HyperOS/MIUI, One UI, and Pixel Launcher with bounded binder bitmaps, dark/light system theme tracking, and Android 12+ foreground-service-safe playback controls.

## Move from cache & downloads
- **`[ MOVE FROM CACHE ]`** in both **Settings → Downloads** (alongside per-song `[ MOVE ]`) and **Settings → Storage & cache** lets you pick any folder on your device and move completed cached streams or downloaded songs into untouched audio files (`Title - Artist.<ext>`).
- **Lossless bit-exact copy & verify:** verifies copied byte counts before removing the internal copy, handles duplicate filenames safely, and preserves the original encoded audio stream.

## Settings & typography
- **Terminal fonts everywhere on Gestures:** all 15 Material 3 typography roles in `CliBeatsTypography` now bind explicitly to `JetBrainsMonoFamily`, eliminating SansSerif fallbacks on `Settings → Gestures`.
- **Consistent terminal controls:** Gestures uses the same bordered switches, `[ action ▾ ]` terminal dropdowns, and `[ RESET ]` header actions as the rest of Settings.

---

# CLIBeats v2.9.1 — Release Notes

**Build target:** Android 8.0+ (API 26+) · **Download:** `CLIBeats-v2.9.1.apk` (verify with `SHA256SUMS.txt`)

A cleaner Settings, lyrics that are ready when you open them, downloads that keep their covers, and equalizer fixes.
Includes everything from v2.9.0 (Android Auto, the equalizer, volume on Now Playing).

## Settings
- **A list of sections instead of one long page.** The current theme sits on top; then **Listening** (high quality
  streaming, Gestures, Local music), **Your data** (Storage & cache, Downloads, Backup) and **App** (Updates). Each
  row says what's set now and opens its own page; Back or tapping Settings again returns to the list.
- The same boxy terminal look as the theme page everywhere: square frames, `[ ON ]` / `[ OFF ]` toggles, `> ` headings
  and bracketed actions. Panels use the theme's colours, so Berry, Ocean, Grove and the rest tint every page.
- **About:** a copy button next to the GitHub link.

## Storage & downloads
- **Cover art cache:** 500 MB (default), 1 GB, 2 GB or 3 GB. **Song cache:** 500 MB, 1 GB (default), 2 GB, 3 GB or
  5 GB. Old sizes move to the nearest new one (512 MB → 500 MB).
- When a cache is full, what you haven't played or seen for the longest is removed automatically.
- **Downloads have their own page** (every song, remove one or all) and are kept apart from the caches.
- **Downloaded songs keep their own covers:** clearing the cover cache (or it filling up) no longer leaves them
  without pictures offline. Older downloads get theirs the next time the app is online.
- **Downloaded songs now really save their lyrics for offline** (and older downloads fill theirs in).

## Lyrics
- **Ready when you open them:** each song's lyrics load quietly in the background a moment after it starts, so
  opening lyrics shows them straight away. Translation and pronunciation still load only when switched on.
- **5,000 songs** of lyrics are kept (was 2,000); about 50–60 MB for a typical mix.
- **More room:** with lyrics open, the waveform gets shorter, the volume row folds away and the gaps tighten.

## Equalizer
- Back from the equalizer returns to **Now Playing**.
- Each slider now shapes the range around its own frequency (they were half a band low, and the top treble had
  none), so presets sound as intended.
- Dragging a slider adjusts the sound smoothly instead of rebuilding the effect each time (no clicks).

## Backup
- Play history in the backup now covers every song in **Library → Online**: the newest 20,000 plays plus at least
  one play of every older song.
- Plays you've cleared from every list (Home's Recently played, Library → Online, Most played) aren't backed up.

## Android Auto
- **Search in the car** now shows results.
- Songs in the car's lists show their covers.

## Not in this release
- The Discord presence preview from v2.9.0 is removed for now; it will come back as a proper, safe connection.

---

# CLIBeats v2.9.0 — Release Notes

**Build target:** Android 8.0+ (API 26+) · **Download:** `CLIBeats-v2.9.0.apk` (verify with `SHA256SUMS.txt`)

Android Auto, a 10-band equalizer, and a Discord presence preview.

## Android Auto
- Browse **Recently Played**, **Playlists** (Liked Songs + your playlists), **Library** (downloads and on-device
  music) and **Queue** from the car screen; all four roots fit Android Auto's four-tab limit.
- Selections start through the normal queue, and voice search covers the same library.
- Android Auto requires **Unknown sources** for sideloaded apps (phone → Android Auto → Developer settings).

## Equalizer and volume
- **Volume** and a **[ EQ ]** shortcut now sit on the Now Playing screen, next to the song.
- The equalizer opens to a terminal **response graph** over an animated waveform, with **10 draggable vertical
  sliders** (31 Hz – 16 kHz), six presets, a pre-amp and **RESET**.
- Android 9+ uses `DynamicsProcessing`; Android 8 falls back to the platform `Equalizer`.
- **SYSTEM EQ** opens the phone's audio-effects panel; standard session broadcasts let Wavelet/OEM EQ apps bind.
- Everything is saved (and restored with backups).

## Cleaner Settings
- Long sections (Local Music, Gestures, Storage, Backup, Discord) now show a one-line summary and expand only
  when tapped; the equalizer moved out of Settings to where the music is.

## Discord
- Opt-in **Listening to CLIBeats** preview in Settings → Discord.
- Publishing uses Discord's official Social SDK, which is a C++ prefab AAR downloaded from the Developer Portal and is
  not bundled here; this build shows the preview and reports `[ SDK REQUIRED ]`. No user token or self-bot transport
  is ever used. Setup: `docs/DISCORD_PRESENCE.md`.

---

# CLIBeats v2.8.6 — Release Notes

**Build target:** Android 8.0+ (API 26+) · **Download:** `CLIBeats-v2.8.6.apk` (verify with `SHA256SUMS.txt`)

Settings, in the same terminal language as the rest of the app.

## Settings

- **Terminal-style actions.** The filled pill buttons are gone: Local Music, Backup and Updates now use bracketed
  `[ + ADD FOLDER ]`, `[ RESCAN ]`-style actions inside the same thin frames as the rest of Settings. Disabled
  actions dim instead of turning into a grey pill.
- **Theme, without the Material card.** The current-theme row is a square frame with a `> THEME` prompt and an
  `[ OPEN ]` / `[ CLOSE ]` action; the colour-scheme and palette previews are square swatches with thin borders.
- **Reset gestures** is now the `[ ↺ RESET ]` control, matching `[ CLEAR ]` and `[ ON ]`.

---

# CLIBeats v2.8.5 — Release Notes

**Build target:** Android 8.0+ (API 26+) · **Download:** `CLIBeats-v2.8.5.apk` (verify with `SHA256SUMS.txt`)

New themes, a full backup of the app, Recent for Artists and Albums, and a faster Home.

## Themes

- **One tap to a new look.** Settings opens with a big **THEME** heading showing your current theme; tap it to
  open the colour scheme, themes and accent (folded away the rest of the time, so Settings stays short).
- **Color scheme cards.** System, Light, Dark and AMOLED as little previews of the app. **System** follows your
  phone's light / dark setting.
- **Themes.** Classic (neutral grey with a silver-white accent, the new default), Berry, Grove, Ocean, Ember and
  Iris each tint the whole app (backgrounds, panels, borders), in a light and a dark version shown as two orbs.
  Tap a theme to use it, or one of its orbs to pick that version straight away; AMOLED keeps pure black with the
  theme's tint in the panels. Picking a theme sets its accent; the accent colours still work on top.
- **Create theme.** [ + Create theme ] makes a theme from any colour you pick: light and dark versions, softly
  tinted with it.

## Backup

- **A full backup of the app.** Settings → Backup (renamed from Playlist Exchange) now saves everything worth
  keeping: playlists, ♥ Favorites, saved albums and artists, your play history (so Most played and Recently played
  come back), which songs were downloaded, and all your settings — theme, gestures, languages, sorts and the rest.
  Caches, the music files and lyrics stay out.
- **One backup, replaced daily.** The automatic backup saves once a day and replaces the previous one; Settings
  shows when it last saved, with [ BACK UP NOW ]. The copy in Downloads now sits right in `Download/CLIBeats/` and
  carries the date in its name, e.g. `clibeats-backup-27112026.json`.
- **Downloads come back too.** Restoring a backup offers to download again the songs that were downloaded.
- **Clearer Backup settings.** Each option now says what it does: keep a copy in Downloads (survives uninstalling),
  save a copy anywhere, restore, share. (Delete saved backups is gone: there's only ever one, replaced each day.)

## Library

- **Recent for Artists and Albums.** A new RECENT sort (Online and Local) puts the artists and albums you played
  most recently first. It's the default; Artists and Albums each remember their own sort.

## Playlist import

- **Picked songs show as found.** After choosing a song with Find → [ + ], it stays where it was in the import
  summary with a ✓ next to Find (tap Find again to change it), and the playlist counts it as found. When every
  song is ticked, the playlist turns green.
- **Seek while checking a match.** In the Find sheet, the song you're previewing gets a small seek bar right under
  it, so you can jump to any part to check it's the right version.

## Faster Home and Search

- **Home loads instantly.** The Home page (charts, popular playlists, your languages' rows) is saved for a day, so
  opening the app shows it at once instead of fetching everything again; it updates once a day, or straight away
  with [ ↻ REFRESH ].
- **Playlist covers in Search.** Some playlists' covers (their own custom covers) didn't load; they do now.
- **Tapping Home closes an open playlist.** With a playlist open from Home, tapping the Home tab again goes back to
  the Home page (another tap switches Online / Local as before).

---

# CLIBeats v2.8.1 — Release Notes

**Build target:** Android 8.0+ (API 26+) · **Download:** `CLIBeats-v2.8.1.apk` (verify with `SHA256SUMS.txt`)

## New

- **Gesture settings.** A new Gestures block in Settings (above Storage and Cache) lets you choose what swiping a
  song right or left does — add to queue, play next, add to ♥ Favorites, add to playlist, or nothing — and what
  swiping right in the Queue does (remove by default, or any of those), turn off swiping between tabs or Now Playing's swipe down (close) and up (cover ↔ lyrics). The ↺ icon at the top right of the block puts
  everything back to the defaults.
- **Playlist views.** An icon next to sort switches the songs between details, bigger details, grid and bigger
  grid with each tap; your choice is remembered for every playlist.
- **One-tap sort.** The sort button sorts straight away; each further tap moves to the next order (Title A→Z, Z→A,
  Artist A→Z, Z→A), shown in a small pop-up.

## Fixes

- **Lyrics for downloaded songs offline.** Songs downloaded before lyrics were saved with downloads now fetch theirs
  in the background soon after the app starts, so they show offline too.
- **Song lengths in Recently played.** Songs started from a Home card no longer show "–"; the length is saved as
  soon as the song plays.
- **View artist shows all their songs.** The artist page now loads the artist's full song list from YouTube Music
  (for example Ado's "ビンクスの酒 - Binks' Sake"), not just the top search results.
- **Smooth tab switching.** Tapping Library from Search no longer gets stuck on Search, and going back to a tab
  (e.g. a playlist open on Home) no longer lags: all four tabs stay loaded.
- **Readable lyrics buttons.** The 文A and abc buttons keep the song's colour but lighten it when it's too dark to
  see on the background.
- **Clearing lyrics asks first.** Settings → Storage and Cache → Lyrics → [ CLEAR ] now asks for confirmation.

---

# CLIBeats v2.8.0 — Release Notes

**Build target:** Android 8.0+ (API 26+) · **Download:** `CLIBeats-v2.8.0.apk` (verify with `SHA256SUMS.txt`)
· **Size:** about 6 MB

Lyrics, done properly: syllable by syllable for your own files and for YouTube Music, with translations and
pronunciations. This replaces the LRCLIB-only lyrics from v2.7.0.

## Lyrics

- **Syllable sync.** Lyrics with word timing fill in syllable by syllable as they're sung; line-synced lyrics light
  up line by line; songs with only the words show them as text. The line being sung stays in view; scroll yourself
  and it waits a few seconds before following again. Tap a line to jump there.
- **Swipe between cover and lyrics.** Swipe up on the cover (or tap the lyrics button) and the cover shrinks into a
  small row above the controls; swipe up on that row to bring it back, swipe down to close Now Playing.
- **Your own files.** Local songs read their lyrics from the file itself (FLAC, Opus/Ogg, MP3 and M4A tags) or from a
  `.lrc` file with the same name beside the song. Local songs are never searched for online.
- **YouTube Music songs.** Lyrics are looked up from several sources at once — LyricsPlus, BetterLyrics, LRCLIB,
  YouTube Music itself and lyrics.ovh — and the best is kept: syllable sync first, then line sync, then plain.
  Versions that don't match the song (a different length, or another language's version) are skipped.
- **Saved, and offline for downloads.** Found lyrics are kept on the phone; a downloaded song saves its lyrics when
  the download finishes, so they show without a connection.
- **文A Translate and abc Pronunciation.** Two buttons at the top of the lyrics: the meaning of each line in your
  phone's language, and how non-Latin lines (Japanese, Hindi, Korean, Kannada…) are pronounced, in Latin letters.
  On syllable-synced songs the pronunciation fills in along with the line, and the sung line's translation turns
  white. Both can be on together and are
  remembered; a song's translations are saved, so switching back and forth is instant.
- **A clearer typeface.** Lyrics use Poppins, big and rounded, for every language.
- **Loaded only when you open them.** Now Playing opens on the cover for a new song and looks lyrics up only when you
  tap the lyrics button or swipe up; coming back to the same song brings its lyrics back.
- **Lyrics in Settings → Storage and Cache.** Shows how many songs have saved lyrics, their size, and the most kept
  (2,000; the oldest are dropped past that, downloaded songs always keep theirs), with a Clear button.

## Fixes

- **A tidier small player row.** With lyrics open, the quality line above the controls is shortened
  (`[ONLINE] OPUS 160k · 48kHz`) so it no longer runs off the edge.
- **Download notifications.** Two songs downloading at once each keep their own notification, and progress updates
  only when the percentage changes.

---

# CLIBeats v2.7.0 — Release Notes

**Build target:** Android 8.0+ (API 26+) · **Download:** `CLIBeats-v2.7.0.apk` (verify with `SHA256SUMS.txt`)
· **Size:** about 5.8 MB

Synced lyrics, a sleep timer, and downloads that pick up where they stopped.

## Synced lyrics

- **Lyrics in Now Playing.** A new lyrics button swaps the cover for the song's words, scrolling to the line being
  sung and highlighting it in your accent colour. Tap any line to jump to that moment.
- Lyrics come from LRCLIB and are kept on the phone, so a song you've played once shows them again without a
  connection. A song with no lyrics shows `[ NO SYNCED LYRICS AVAILABLE ]`; one tap brings the cover back.

## Sleep timer

- **Falls asleep with you.** The bedtime icon at the bottom of Now Playing offers **15, 30, 45 or 60 minutes**, or
  **End of track**. The time left shows beside the icon, and **Off** cancels it.

## Queue

- **Your songs stay ahead of the radio.** Queuing a song while a suggestion is playing puts it after the songs you
  already queued and before the suggestions still to come, instead of at the very end of the queue.
- **The radio line survives a restart.** The queue remembers which songs are suggestions, so after closing and
  reopening the app your songs still come first and `∞ FROM RADIO` still marks where they end.

## Downloads

- **Interrupted downloads resume.** Downloads run in the background and keep the part already fetched, so a song
  stopped by a closed app or a dropped connection carries on from where it stopped instead of starting over. Two
  songs still download at once.

## Library

- **Artist and album pages.** Tapping an artist or album now opens a page of its own — "Artist · 12 tracks" — with
  ▶ PLAY, ⤨ SHUFFLE, the Find box, hold to select, and the back arrow returning you where you came from.
- **Faster scans.** Songs appear in the library as they're found, and covers and tags are read in parallel
  afterwards, so a large folder is playable while it finishes.

## Settings

- **Backup mirroring is your choice.** A new toggle in Settings → Backup stops the daily backup being copied to
  `Download/CLIBeats`; the copy kept inside the app is always made.
- **Tidier Settings.** Theme, Local Library, Storage and Cache, Audio Quality and Backup each have their own block,
  and the old Active Provider row is gone (Online or Local is still chosen in Search).
- **History stops at 3,000 plays.** Older entries are trimmed daily, so the app stays light.

## Privacy

- **HTTPS only.** The app now refuses plain HTTP connections.
- **Backups leave out private data.** The local database, downloaded audio and preferences are excluded from
  Android's cloud backup and device transfer.

## Fixes

- **A smoother scrubber.** Dragging the progress bar no longer redraws the whole screen twice a second; the cover,
  title and controls stay put.

---

# CLIBeats v2.6.1 — Release Notes

**Build target:** Android 8.0+ (API 26+) · **Download:** `CLIBeats-v2.6.1.apk` (verify with `SHA256SUMS.txt`)
· **Size:** about 5.7 MB

## Play a playlist in one tap

- Every playlist in **Library → Playlists** has a small **▶** button: on the cover in the grid views, and at the
  end of the row in the List and Details views. Tap it to play the whole playlist from the first song without
  opening it ("Playing from" shows the playlist's name).
- Works for your playlists, M3U/PLS file playlists, and the pinned ♥ Favorites, Most Played and Downloaded
  (Downloaded plays only finished downloads). Empty playlists don't show it.
- Tapping the cover or name still opens the playlist as before.
- Inside a playlist, **[ ▶ PLAY ]** and **[ ⤨ SHUFFLE ]** sit at the top of your playlists, M3U/PLS playlists,
  ♥ Favorites, Most Played and Downloaded, like on Home cards. They play the list in the order shown (after a
  sort too); Downloaded leaves out songs still downloading.

## Search finds playlists

- Online Search now shows a **PLAYLISTS** row of cards above the songs: YouTube Music's own and community
  playlists matching what you typed (e.g. "tamil hits", "workout", "lofi").
- Tap one to open it in the same view as Home cards: **▶ PLAY**, **SHUFFLE**, **+ SAVE** (saves it as one of
  your playlists), the Find box and hold to select. Back returns to your results.
- Playlists that are on your **Home** page come first when they match (Top 50s, charts, your languages'
  playlists), marked "On your Home", then the rest.
- Local search is unchanged (songs on the phone only).
- Search results show two buttons per song, **Play next** and **Add to playlist**; swipe right to queue.

## Home (online): your own rows

- After YouTube Music's rows, the online Home ends with rows made from what **you** play online, like the
  Local Home: **Mixes for you** (a mix for this time of day and one per top artist, with the artists you play
  alongside them), **Jump back in**, **Your top artists**, **Forgotten gems**, **On repeat** (your most played
  in the last four weeks) and **Albums to revisit**. Rows with nothing in them are left out.
- Cards open in the playlist view with ▶ PLAY / SHUFFLE / + SAVE. `[ ↻ REFRESH ]` reshuffles the mixes.
- Your rows respect every clear: after clearing Recently played, the Library's played list or Most Played (or
  taking a song off Most Played), those plays stop counting right away; after clearing everything the rows are
  gone until you play again.

## Library: Artists and Albums

- **Grid, list or details** (the same four views as Playlists, remembered), with covers: artists round, albums
  square. **Sort** by most played, most songs or A–Z.
- Each shows its **songs and how often you played them** ("12 songs · 48 plays").
- Group credits are split, so "A.R. Rahman, Ravi Basrur & Karthik" counts for each of them, and a long name no
  longer squeezes the count into a column of letters.
- **Tap** an artist or album to open its songs (most played first for an artist) with ▶ PLAY, ⤨ SHUFFLE, Find
  and hold to select; **▶** on the card plays it straight away. Works in Online and Local.
- Songs without an album name aren't listed under Albums.

## Now Playing

- **Playing from** is right for every song, not just the list you last started: songs you queue show
  "Queue", and when ⏮ goes back to a song from an earlier search or playlist it shows that one again
  ("Recently played" when it isn't known, e.g. after a restart).
- **PLAYING FROM** is softened toward white (black on Light) until it reads clearly, instead of the raw cover
  colour (a hot-pink cover made it hard to read).

## Lists keep their place

- Coming back from a playlist, artist, album or Home card lands where you were: the Playlists grid (e.g. down
  at Local playlists), the Library's Tracks, Artists and Albums, Search results and its playlist row, and each
  sideways row on Home.

## Settings

- **Storage and Cache:** Downloads is laid out like Artwork and Songs: its size and song count, a framed
  **↓ MANAGE** button, `[ CLEAR ALL ]` on the right, and a short note.
- Cache sizes: **Artwork** 128 MB (default), 256 MB, 512 MB, 1 GB; **Songs** 512 MB (default), 1, 1.5, 2, 2.5,
  3 GB. A smaller size saved before (64 MB artwork, 256 MB songs) is raised to the new smallest one. A new artwork
  limit applies right away.

---

## v2.6.0

**Build target:** Android 8.0+ (API 26+) · **Download:** `CLIBeats-v2.6.0.apk` (verify with `SHA256SUMS.txt`)
· **Size:** about 5.6 MB

A new Home, online and local.

## Home (online)

- **Trending in your country** comes first: YouTube's daily top songs for the country your phone is in (from the
  SIM or mobile network), the same list the old Trending used. Someone in Brazil sees Brazil's, in Japan Japan's.
- **Charts & Top 50:** Spotify's **Top 50 – Global** and your country's Top 50 (25 countries), the Top 50 for each
  language you pick, and YouTube's charts (Top 100 Music Videos, Trending 20, and India's weekly chart per
  language). A Spotify Top 50 card finds its songs on YouTube Music as it opens, showing them as they're found;
  after that it opens instantly.
- **Your languages:** a **✎ Languages** chip picks the languages you listen to (33, alphabetical: Arabic, Bengali,
  … English, … Hindi, … Kannada, … Vietnamese). Home hides rows and songs in other languages and adds songs and
  playlists in yours. Pick none to see everything.
- **YouTube Music's own feed** follows: Quick picks, new releases, mood and community playlists. Song rows show four
  songs per column and page sideways; playlist, album and artist rows are cards.
- **Mood chips** (Feel good, Relax, Workout, Focus, …) filter the feed; tap again for the full page.
- **Cards open in the playlist view** (Find box, hold to select) with **▶ PLAY**, **SHUFFLE** and **+ SAVE**
  (saves it as one of your playlists). Back returns to the same spot on Home.
- Swiping a row sideways stays in the row instead of flipping to the next tab.
- `[ ↻ REFRESH ]` reloads everything, including the Spotify charts. The last page is kept for offline starts.

## Home (local)

Built from your library and play history, no internet needed:

- **Mixes for you:** a mix for the time of day (*Late night mix*: what you usually play around this hour) and a
  mix per top artist, with the artists you tend to play in the same sitting.
- **Jump back in** (albums played lately), **Recently added**, **Your top artists**, **Forgotten gems** (songs you
  loved but haven't played for a month), **Never played** and **Albums to revisit**.
- **⇄ Shuffle all** and **✦ Surprise album** (a random album from track 1).
- Picks stay the same for a day; `[ ↻ REFRESH ]` reshuffles them. A rescan updates the page by itself.
- **No music yet?** Home shows what to do next: choose your music folder (scanned right away), the scan's
  progress, or, if the folder has no music or can't be read, a prompt to pick another.

## Playlists

- **No bin icon on every row.** Remove songs by holding one to select, then **Remove** (it asks first).
- **The selection bar is one line of icons:** Play next (new), Add to queue, Download, Add to playlist,
  Favourite, Remove, and More for a single song. Hold an icon to see its name. Play next puts the songs right after
  the current one, in order.

## Fixes

- **Now Playing looks the same on every phone.** On taller screens (or smaller display size) the spare room
  piled up under the bottom icons; it now goes around the cover, so the controls sit at the same height everywhere.
- **Downloads:** with two songs downloading at once, one could overwrite the other's status and leave a finished
  song showing "Downloading". Statuses now update safely.

# CLIBeats v2.5.6 — Release Notes

**Build target:** Android 8.0+ (API 26+) · **Download:** `CLIBeats-v2.5.6.apk` (verify with `SHA256SUMS.txt`)
· **Size:** about 5.8 MB

## Playlists

- **Search inside a playlist.** A **Find** box at the top of every playlist (Favorites, Most Played,
  Downloaded and yours) filters by title, artist or album; case and accents don't matter, and several words
  narrow it down. Tapping a found song still plays the whole playlist from that song.
- **Select several songs.** Hold a song to start selecting, then tap more. A bar at the top shows how many are
  selected, with **ALL** / **NONE**, and:
  - **↓ DOWNLOAD** — downloads all of them (see below),
  - **+ PLAYLIST** — adds them to one of your playlists or a new one,
  - **≡ QUEUE** — adds them to the queue, in order,
  - **♥** — adds them to Favorites,
  - **✕ REMOVE** — removes them from the playlist (asks first),
  - **⋯** — the usual song menu, when one song is selected.

  **Back** or **✕** ends the selection. While selecting, swiping sideways no longer flips to the next tab.

## Downloads

- **Download many songs at once.** Selected songs go into **Downloaded** straight away, greyed out with
  `QUEUED` or their progress, and each gets full colour as it finishes. Two download at a time, so even a whole
  playlist downloads smoothly; the banner shows how many are still to come. Removing a queued song cancels it.

## Now playing

- **Playing from …** The player bar and Now Playing show where the music comes from: the playlist's name,
  Search, Home, Library, a link, or `∞ Radio` when autoplay's suggestions are playing.
- **The playing song is highlighted** in every list (playlists, search results, Home, Library), in your
  accent colour with a `▶`, so you can see it at a glance.
- **Sharp cover on the lock screen and media card.** When the high-res cover arrived a moment after the song
  started, the notification card kept the blurry small one; it now switches to the sharp cover.

# CLIBeats v2.5.5 — Release Notes

**Build target:** Android 8.0+ (API 26+) · **Download:** `CLIBeats-v2.5.5.apk` (verify with `SHA256SUMS.txt`)
· **Size:** about 5.6 MB

## Downloads

- **Much faster downloads.** Songs now download in small pieces, several at once, instead of one slow stream.
  A song you've already played to the end is copied from the song cache almost instantly.
- **Downloaded songs play offline.** Before, a downloaded song only played if it was also in the song cache.
  Now Playing shows `[DOWNLOADED · YouTube Music]` when a song plays from its download.
- **Removing downloads works properly.** Removing a song, or **Clear all**, empties the Downloaded playlist at
  once, stops downloads still running, and a queued song that loses its download streams instead. Leftover
  files from interrupted downloads are cleaned up.
- **Downloaded shows only what's really on your phone,** and its size in Settings is measured from the files.
- **Downloading a song doesn't change it anywhere else:** playlists, Favorites, backups and playlist export
  keep it exactly as before.

## Settings

- **Storage and Cache:** a total at the top, and every size in **MB** or **GB** (the limits read 256 MB, 512 MB,
  1 GB, 2 GB). Downloads show their real size and song count, with Manage and Clear all.
- **Data saver works again:** songs stream at the lower quality when Settings → Audio Quality is set to save
  data.

## Autoplay and queue

- **Radio that stays on track.** Autoplay now keeps to the radio of the song you started with, page after
  page, like the YouTube Music app, instead of starting over from each new song (which let it wander into
  other languages). Songs in the same language as your song come first; songs in other languages only play
  when there are none left. A song's language comes from its script (Kannada, Japanese, ...) or a language
  in its title, and for titles in English letters, from YouTube Music's own suggestions.
- **Queue:** a `∞ FROM RADIO` line shows where your songs end and the suggestions begin, and `[ ↻ RADIO ]`
  starts a fresh radio from the song playing now.
- **A new song starts its own radio.** Play a song from Search, Home or Library and the suggestions follow
  that song (a Kannada song after a Japanese radio gets Kannada suggestions).
- **Songs you add play next.** While a suggestion plays, **Add to queue** puts your song right after it,
  ahead of the other suggestions.
- **Offline at the end of a playlist:** autoplay waits for the connection, adds suggestions and carries on
  playing, even if the last song already finished.

## Smaller fixes

- Sorting a playlist or shuffling the queue goes back to the top of the list.
- The search key closes the keyboard (Search and the import Find box).
- Every clear or bulk delete asks first, in the terminal style (`> rm -r cache/songs`).
- The notification and lock-screen card redraw once per tap (play, pause, seek), with the cover kept.
- Fewer stutters on weak connections after the music pauses to load.

# CLIBeats v2.5.4 — Release Notes

**Build target:** Android 8.0+ (API 26+) · **Download:** `CLIBeats-v2.5.4.apk` (verify with `SHA256SUMS.txt`)
· **Size:** about 5.8 MB

## Offline Downloads & Library

- **Pinned Downloaded Playlist**: Library screen now features a pinned `Downloaded` playlist (`↓`) to view, manage, and play all offline tracks.
- **Settings Storage Management**: Settings → Storage shows total downloaded audio footprint with options to clear all downloads or remove individual tracks.
- **Local Track Filtering**: "Download for offline" and "Remove download" are automatically hidden when holding local device tracks.
- **Reliable Removal**: Removing downloads immediately purges physical files and clears database records.
- **Queue Autoplay Setting Cleanup**: Removed redundant auto-queue toggle from Settings; infinite autoplay radio remains accessible directly from the Queue header.

# CLIBeats v2.5.3 — Release Notes

**Build target:** Android 8.0+ (API 26+) · **Download:** `CLIBeats-v2.5.3.apk` (verify with `SHA256SUMS.txt`)
· **Size:** about 5.8 MB

## Infinite Radio & Autoplay

- **Continuous Radio**: When your queue approaches the end (at the second-to-last track), CLIBeats automatically fetches related tracks from YouTube Music and appends them to your queue.
- **Queue Toggle**: `[ ∞ AUTOPLAY: ON / OFF ]` header button in Queue screen lets you turn infinite radio on or off anytime.
- **Deduplication**: Tracks already played in the current listening session are never repeated.

## Durable Offline Downloads

- **Offline-First Playback**: Downloaded songs are stored safely in app storage and prioritized during playback with instant `file://` local playback.
- **Song Actions**: Hold any song to open the action sheet and select "Download for offline" or "Remove download".
- **Visual Badging**: Downloaded songs display a `[↓]` badge indicator in table rows.

## Instant Playback & Performance

- **Warm HTTP/2 Connection Pooling**: ExoPlayer Media3 connects over shared OkHttp connection pools, cutting stream setup latency.
- **Lazy Audio Cache**: Audio cache initialization is deferred off the main thread for faster app launch.
- **Pre-Tap Stream Warming**: Quick picks on Home and search results prefetch audio streams to enable sub-second playback.

# CLIBeats v2.5.2 — Release Notes

**Build target:** Android 8.0+ (API 26+) · **Download:** `CLIBeats-v2.5.2.apk` (verify with `SHA256SUMS.txt`)
· **Size:** about 5.7 MB

## Open links in CLIBeats

- **YouTube Music and Spotify links** open in CLIBeats: Settings → Apps → CLIBeats → **Open by default →
  Add link**, then tick the sites. Or **Share** a link to CLIBeats from any app.
- Songs play right away (a Spotify song is found on YouTube Music like an imported one). YouTube Music playlists
  and albums play as your queue. Spotify playlists and albums are imported (up to 100 songs from a link).

## Import

- **Find** now lets you listen first: tap a result to play it, tap again to pause, and `[ + ]` adds it.

## Backups

- The daily library backup is now saved to **Download/CLIBeats/Playlists**.
- Settings → Playlist Exchange: a **trash button** deletes the saved backups (also the older ones in
  Download/CLIBeats that this install made).

# v2.5.1

## Playlist import fixes

- Songs no longer show as "couldn't match" when YouTube Music briefly refused searches during a long import;
  those searches are tried again before giving up.
- Songs Spotify files under a compilation named after a language ("… Love Songs", "… Hits") are found again.
- Titles with a dash before a word ("Song -Reprised Version") are found again.
- Artist names spelt differently on Spotify and YouTube Music are recognised more often.
- Film songs in a named language take only the official audio track: a lyric video or a fan upload in another
  language is never used. Such songs are listed under "couldn't match", with **Find** and **Copy**.
- Files without song lengths (TuneMyMusic) no longer pick a cover video; another song from the same album is
  no longer taken by mistake.

# What's new in v2.5.0

## New: import your playlists

- **Library → Playlists → `[ ↓ IMPORT ]`** brings playlists in from **Spotify** (Exportify file),
  **YouTube Music** and **other services** like Apple Music, Amazon Music, Deezer or Tidal (TuneMyMusic file).
  Step-by-step instructions for each are on the import screen.
- A `.zip` or a file with many playlists shows a checklist; pick the ones you want.
- Each song is found on YouTube Music by title, artist, album, length, language and its official ISRC code. It
  never guesses: songs it can't be sure about are listed at the end, with **Find** to pick them yourself and
  **Copy** to copy the list as text. Songs no longer playable on Spotify are found too.
- The right language version of film songs (no dubs), covers from the song's album, live progress, a
  notification while it runs, and "Replace / Keep both" when a playlist already exists. Optional
  **Use the closest version** for songs YouTube Music only has in another version.

## Navigation and screens

- **Four tabs:** Home, Search, Library, Settings. Playlists moved into Library (Playlists · Online · Local);
  tapping Library again steps back out of a playlist, then through the sections.
- **No top bar**, so screens start right under the status bar (fixes the bar showing on some phones).
- **Mini player:** a queue button with the number of songs up next; tap it again to go back where you were.
- **Home** has the same views as playlists (List, Details, grids); Details is the default.
- **Now Playing:** cleaner header (the cover sits higher), action icons spaced from the waveform, and dark covers
  use your theme colour instead of an unrelated purple.
- **Holding a song** opens a menu: Play next, Add to queue, Add to playlist, Add to favorites. Swipes show a short
  confirmation.

## Queue

- Tapping a song no longer wipes the queue (this caused "0 songs next" while shuffling); added songs land among
  the upcoming ones when shuffle is on.
- The playing song is 1 and up next counts from 2; swipe right removes a song with **Undo**; drag the ≡ handle or
  hold a cover to reorder.

## Playlists

- **Rename** a playlist from the pencil (it edits the name and the cover).
- **Sort** songs by title or artist, A–Z or Z–A.

## Notification and lock screen

- **Repeat** and **♥ Favorite** buttons next to the playback controls, and the CLIBeats logo as the small icon.
- The sharp, high-resolution cover shows reliably.

## Local music

- **Rescan** re-reads every file's tags and cover, about 4× faster; a file that can't be read keeps its details.
- Covers and names of local songs no longer disappear after queue changes or favouriting.
- Removing a music folder asks first.

## Under the hood

- **YouTube Music only** for online music (Audius, Jamendo and Internet Archive were removed).
- Search results show every artist of a song and its real album.
- App updates download much faster: a 3× smaller app, the download starts at once and is checked in one pass.
- Heading capitalisation fixed across the app.
