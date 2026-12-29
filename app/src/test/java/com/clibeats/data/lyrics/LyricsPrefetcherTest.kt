@file:Suppress("ForbiddenImport")

package com.clibeats.data.lyrics

import android.content.Context
import com.clibeats.data.lyrics.online.OnlineLyricsRepository
import com.clibeats.data.lyrics.online.OnlineLyricsResult
import com.clibeats.domain.model.PlaybackState
import com.clibeats.domain.model.RepeatMode
import com.clibeats.domain.model.Track
import com.clibeats.domain.repository.PlaybackRepository
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.timeout
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

class LyricsPrefetcherTest {
    private val song =
        Track(
            id = "yt:sienna",
            title = "The End of the World",
            artist = "SIENNA SPIRO",
            album = "Avengers: Doomsday",
            durationMs = 210_000L,
            artworkUrl = null,
            streamUrl = null,
            providerId = "youtube_music",
        )

    @Test
    fun waitsUntilSongFinishesLoadingBeforePrefetchingWithSyllablePriority() {
        runBlocking {
            val state =
                MutableStateFlow(
                    PlaybackState(
                        currentTrack = song,
                        isPlaying = false,
                        bufferingToPlay = true,
                        positionMs = 0L,
                        bufferedPositionMs = 0L,
                        repeatMode = RepeatMode.OFF,
                        shuffleEnabled = false,
                    ),
                )
            val playback: PlaybackRepository = mock()
            val online: OnlineLyricsRepository = mock()
            val local: LocalLyricsRepository = mock()
            val context: Context = mock()
            whenever(playback.playbackState).thenReturn(state)
            whenever(online.lyricsFor(eq(song), eq(true))).thenReturn(OnlineLyricsResult.NotFound)

            val prefetcher = LyricsPrefetcher(playback, online, local, context)
            prefetcher.start()

            // Even after waiting longer than the settle period, lyrics must NOT load while still buffering.
            delay(1_300L)
            verify(online, never()).lyricsFor(any(), any())

            // Once playback actually starts, background lyrics prefetch runs with syllable priority.
            state.value = state.value.copy(isPlaying = true, bufferingToPlay = false)
            verify(online, timeout(3_000L)).lyricsFor(eq(song), eq(true))
        }
    }
}
