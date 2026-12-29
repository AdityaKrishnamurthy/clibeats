@file:Suppress("ForbiddenImport")

package com.clibeats.data.lyrics

import android.content.Context
import android.os.PowerManager
import com.clibeats.data.lyrics.online.OnlineLyricsRepository
import com.clibeats.data.preferences.AppPreferences
import com.clibeats.domain.repository.PlaybackRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Looks up the playing song's lyrics in the background, so opening lyrics shows them straight away.
 * Only the lyrics: translations and pronunciations are fetched when they're switched on. A song skipped within
 * a moment isn't looked up.
 */
@Singleton
class LyricsPrefetcher
    @Inject
    constructor(
        private val playbackRepository: PlaybackRepository,
        private val onlineLyrics: OnlineLyricsRepository,
        private val localLyrics: LocalLyricsRepository,
        @ApplicationContext private val context: Context,
        private val appPreferences: AppPreferences? = null,
    ) {
        private val started = AtomicBoolean(false)
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private val powerManager: PowerManager? =
            context.getSystemService(Context.POWER_SERVICE) as? PowerManager

        /** Starts following the playing song (once; later calls do nothing). */
        fun start() {
            if (!started.compareAndSet(false, true)) return
            scope.launch {
                playbackRepository.playbackState
                    .map { it.currentTrack }
                    .distinctUntilChanged { a, b -> a?.id == b?.id }
                    .collectLatest { track ->
                        track ?: return@collectLatest
                        // Wait until the song itself has finished loading and is actively playing so
                        // lyrics lookups never compete with stream resolution or initial audio buffering.
                        val ready =
                            playbackRepository.playbackState.first { state ->
                                state.currentTrack?.id != track.id || (state.isPlaying && !state.bufferingToPlay)
                            }
                        if (ready.currentTrack?.id != track.id) return@collectLatest
                        // Don't wake the network radio to prefetch lyrics while screen is off or Battery Saver is on.
                        if (powerManager?.isInteractive == false) return@collectLatest
                        if (appPreferences?.batterySaver?.first() == true) return@collectLatest
                        delay(SETTLE_MS)
                        val settled = playbackRepository.playbackState.value
                        if (settled.currentTrack?.id != track.id || !settled.isPlaying) return@collectLatest
                        if (powerManager?.isInteractive == false) return@collectLatest
                        if (appPreferences?.batterySaver?.first() == true) return@collectLatest
                        runCatching {
                            if (track.providerId == LOCAL_PROVIDER) {
                                localLyrics.lyricsFor(track)
                            } else {
                                // Enforce syllable > line > plain priority in background prefetch too.
                                onlineLyrics.lyricsFor(track, preferSyllables = true)
                            }
                        }
                    }
            }
        }

        private companion object {
            const val SETTLE_MS = 1_000L
            const val LOCAL_PROVIDER = "local"
        }
    }
