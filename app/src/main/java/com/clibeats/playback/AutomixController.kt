@file:Suppress("ForbiddenImport")

package com.clibeats.playback

import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.clibeats.data.preferences.AppPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Automix: blends one song into the next instead of stopping dead between them.
 * - The last [FADE_OUT_MS] of a song fade out, and the next song fades in over [FADE_IN_MS].
 * - A song that ends in a long quiet tail moves on once the tail starts, so there's no dead air.
 * - Only when the queue really continues: not on repeat-one, not with "pause at end of song", not on the last
 *   song. Skipping or seeking during a fade brings the volume straight back.
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Singleton
class AutomixController
    @Inject
    constructor(
        private val player: ExoPlayer,
        private val fader: AutomixFader,
        preferences: AppPreferences,
    ) {
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        private var enabled = false
        private var watchJob: Job? = null

        /** True from the moment this song's fade-out starts until the next song (or a seek) ends it. */
        private var fadingOut = false

        init {
            scope.launch {
                combine(
                    preferences.automix,
                    preferences.batterySaver,
                ) { automixOn, batterySaverOn -> automixOn && !batterySaverOn }
                    .distinctUntilChanged()
                    .collect { on ->
                        enabled = on
                        if (!on) {
                            fader.monitorSilence = false
                            watchJob?.cancel()
                            restore()
                        } else if (player.isPlaying) {
                            watch()
                        }
                    }
            }
            player.addListener(
                object : Player.Listener {
                    override fun onIsPlayingChanged(isPlaying: Boolean) {
                        if (isPlaying && enabled) {
                            watch()
                        } else {
                            watchJob?.cancel()
                            fader.monitorSilence = false
                        }
                    }

                    override fun onMediaItemTransition(
                        mediaItem: MediaItem?,
                        reason: Int,
                    ) {
                        if (!enabled) return
                        val auto = reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO
                        if (fadingOut || auto) {
                            // The new song starts low and comes up; a skip mid-fade comes back quickly.
                            fader.fadeTo(1f, if (auto || fadingOut) FADE_IN_MS else RESTORE_MS)
                        }
                        fadingOut = false
                        fader.monitorSilence = false
                        if (player.isPlaying) restartWatch()
                    }

                    override fun onPositionDiscontinuity(
                        oldPosition: Player.PositionInfo,
                        newPosition: Player.PositionInfo,
                        reason: Int,
                    ) {
                        if (reason == Player.DISCONTINUITY_REASON_SEEK) {
                            if (fadingOut) restore()
                            if (enabled && player.isPlaying) restartWatch()
                        }
                    }
                },
            )
        }

        private fun restore() {
            fadingOut = false
            fader.fadeTo(1f, RESTORE_MS)
        }

        private fun restartWatch() {
            watchJob?.cancel()
            watchJob = null
            watch()
        }

        private fun watch() {
            if (watchJob?.isActive == true) return
            watchJob =
                scope.launch {
                    while (enabled && player.isPlaying) {
                        val nextDelayMs = tick()
                        delay(nextDelayMs)
                    }
                }
        }

        private fun tick(): Long {
            val duration = player.duration
            if (duration <= 0 || player.isCurrentMediaItemLive || !continuesAfterThisSong()) {
                fader.monitorSilence = false
                if (fadingOut) restore()
                return IDLE_POLL_MS
            }
            val remaining = duration - player.currentPosition
            val inTailWindow = remaining in 1..(QUIET_TAIL_WINDOW_MS + TAIL_MARGIN_MS)
            fader.monitorSilence = inTailWindow
            when {
                // Seeked back out of the fade zone.
                fadingOut && remaining > FADE_OUT_MS + TICK_MS -> restore()
                !fadingOut && remaining in 1..FADE_OUT_MS -> {
                    fadingOut = true
                    fader.fadeTo(0f, remaining)
                }
                // The song ends in silence: skip the dead air and start the next one.
                remaining in 1..QUIET_TAIL_WINDOW_MS && fader.quietMs >= QUIET_TAIL_MS -> {
                    fadingOut = true
                    fader.fadeTo(0f, 0L)
                    player.seekToNextMediaItem()
                }
            }
            return if (inTailWindow || fadingOut) {
                TICK_MS
            } else {
                (remaining - QUIET_TAIL_WINDOW_MS - TAIL_MARGIN_MS).coerceIn(TICK_MS, MAX_SLEEP_MS)
            }
        }

        private fun continuesAfterThisSong(): Boolean =
            player.repeatMode != Player.REPEAT_MODE_ONE && !player.pauseAtEndOfMediaItems && player.hasNextMediaItem()

        private companion object {
            const val TICK_MS = 200L
            const val IDLE_POLL_MS = 2_000L
            const val MAX_SLEEP_MS = 30_000L
            const val TAIL_MARGIN_MS = 2_000L
            const val FADE_OUT_MS = 6_000L
            const val FADE_IN_MS = 2_500L
            const val RESTORE_MS = 250L
            const val QUIET_TAIL_WINDOW_MS = 20_000L
            const val QUIET_TAIL_MS = 2_000L
        }
    }
