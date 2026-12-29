@file:Suppress("ForbiddenImport")

package com.clibeats.playback

import android.content.Context
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.clibeats.domain.model.RepeatMode
import com.clibeats.domain.model.Track
import com.google.common.truth.Truth.assertThat
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

class PlayerAdapterQueueTest {
    private lateinit var exoPlayer: ExoPlayer
    private lateinit var cacheManager: StreamResolver
    private lateinit var adapter: PlayerAdapter

    @Before
    fun setup() {
        exoPlayer = mock()
        cacheManager = mock()
        whenever(exoPlayer.currentPosition).thenReturn(0L)
        whenever(exoPlayer.bufferedPosition).thenReturn(0L)
        whenever(exoPlayer.isPlaying).thenReturn(false)
        adapter = PlayerAdapter(exoPlayer, cacheManager, mock<Context>())
    }

    private fun track(id: String = "t1") =
        Track(
            id = id,
            title = "Title $id",
            artist = "Artist",
            album = "Album",
            durationMs = 180_000L,
            artworkUrl = null,
            streamUrl = null,
            providerId = "local",
        )

    @Test
    fun selectingAnotherSongAfterFailurePreparesIdlePlayer() {
        adapter.setQueue(listOf(track("one"), track("two")))
        whenever(exoPlayer.playbackState).thenReturn(Player.STATE_IDLE)
        adapter.skipToIndex(1)
        verify(exoPlayer).seekTo(1, 0L)
        verify(exoPlayer, times(2)).prepare()
        verify(exoPlayer, times(2)).play()
    }

    @Test
    fun healthyQueueSelectionDoesNotRestartPlaybackPipeline() {
        adapter.setQueue(listOf(track("one"), track("two")))
        whenever(exoPlayer.playbackState).thenReturn(Player.STATE_READY)
        adapter.skipToIndex(1)
        verify(exoPlayer).seekTo(1, 0L)
        verify(exoPlayer).prepare()
        verify(exoPlayer, never()).replaceMediaItem(any(), any())
    }

    @Test
    fun nextAfterErrorResumesOnlyWhenPlaybackWasRequested() {
        whenever(exoPlayer.hasNextMediaItem()).thenReturn(true)
        whenever(exoPlayer.playbackState).thenReturn(Player.STATE_IDLE)
        whenever(exoPlayer.mediaItemCount).thenReturn(2)
        whenever(exoPlayer.playWhenReady).thenReturn(false)
        adapter.skipToNext()
        verify(exoPlayer, never()).prepare()
        whenever(exoPlayer.playWhenReady).thenReturn(true)
        adapter.skipToNext()
        verify(exoPlayer).prepare()
        verify(exoPlayer).play()
    }

    @Test
    fun malformedStreamRetriesAtSamePositionWithoutReusingOldLink() {
        val listener = argumentCaptor<Player.Listener>()
        verify(exoPlayer).addListener(listener.capture())
        val song = track().copy(providerId = "youtube_music", streamUrl = "https://example.org/broken")
        adapter.setQueue(listOf(song))
        whenever(exoPlayer.currentPosition).thenReturn(12000L)
        val error = PlaybackException("bad audio", null, PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED)
        listener.firstValue.onPlayerError(error)
        verify(cacheManager).preferAlternateFormat(song.providerId, song.id)
        verify(exoPlayer).replaceMediaItem(eq(0), any())
        verify(exoPlayer).seekTo(0, 12000L)
        assertThat(adapter.queueFlow.value.single().streamUrl).isNull()
    }

    @Test
    fun connectionTimeout_retriesCurrentStreamWithoutSwitchingContainers() {
        val listener = argumentCaptor<Player.Listener>()
        verify(exoPlayer).addListener(listener.capture())
        adapter.setQueue(listOf(track().copy(providerId = "youtube_music")))
        val error = PlaybackException("timeout", null, PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT)

        listener.firstValue.onPlayerError(error)

        verify(exoPlayer, times(2)).prepare()
        verify(exoPlayer, never()).replaceMediaItem(any(), any())
        verify(cacheManager, never()).preferAlternateFormat(any(), any())
    }

    @Test
    fun setQueue_buildsMediaItemsFromTracksInOrder() {
        val tracks = listOf(track("t1"), track("t2"))
        val mediaItems = argumentCaptor<List<MediaItem>>()

        adapter.setQueue(tracks)

        verify(exoPlayer).setMediaItems(mediaItems.capture(), eq(0), eq(0L))
        verify(exoPlayer).prepare()
        verify(exoPlayer).play()
        assertEquals(listOf("t1", "t2"), mediaItems.firstValue.map { it.mediaId })
    }

    @Test
    fun setQueue_usesStartIndex() {
        val tracks = listOf(track("t1"), track("t2"), track("t3"))

        adapter.setQueue(tracks, startIndex = 2)

        verify(exoPlayer).setMediaItems(any<List<MediaItem>>(), eq(2), eq(0L))
    }

    @Test
    fun setQueue_updatesCurrentTrackFromPlayerIndex() {
        whenever(exoPlayer.currentMediaItemIndex).thenReturn(1)
        val listener = argumentCaptor<Player.Listener>()
        verify(exoPlayer).addListener(listener.capture())
        adapter.setQueue(listOf(track("t1"), track("t2")))

        listener.firstValue.onMediaItemTransition(null, 0)

        assertEquals("t2", adapter.playbackState.value.currentTrack?.id)
    }

    @Test
    fun playTrack_setsSingleMediaItemAndPlays() {
        adapter.playTrack(track("t1"))

        verify(exoPlayer).setMediaItem(any())
        verify(exoPlayer).prepare()
        verify(exoPlayer).play()
    }

    @Test
    fun skipToNext_whenHasNext_seeksToNext() {
        whenever(exoPlayer.hasNextMediaItem()).thenReturn(true)

        adapter.skipToNext()

        verify(exoPlayer).seekToNextMediaItem()
    }

    @Test
    fun skipToNext_whenNoNext_doesNothing() {
        whenever(exoPlayer.hasNextMediaItem()).thenReturn(false)

        adapter.skipToNext()

        verify(exoPlayer, never()).seekToNextMediaItem()
    }

    @Test
    fun skipToPrevious_whenHasPrevious_seeksToPrevious() {
        whenever(exoPlayer.hasPreviousMediaItem()).thenReturn(true)

        adapter.skipToPrevious()

        verify(exoPlayer).seekToPreviousMediaItem()
    }

    @Test
    fun skipToPrevious_whenNoPrevious_doesNothing() {
        whenever(exoPlayer.hasPreviousMediaItem()).thenReturn(false)

        adapter.skipToPrevious()

        verify(exoPlayer, never()).seekToPreviousMediaItem()
    }

    @Test
    fun setRepeatMode_all_mapsToPlayerAll() {
        adapter.setRepeatMode(RepeatMode.ALL)

        verify(exoPlayer).setRepeatMode(Player.REPEAT_MODE_ALL)
    }

    @Test
    fun setRepeatMode_updatesStateFromPlayer() {
        whenever(exoPlayer.repeatMode).thenReturn(Player.REPEAT_MODE_ONE)

        adapter.setRepeatMode(RepeatMode.ONE)

        assertEquals(RepeatMode.ONE, adapter.playbackState.value.repeatMode)
    }

    @Test
    fun toggleShuffle_reordersQueueWithPlayingSongFirst() {
        val tracks = (1..20).map { track("t$it") }
        adapter.setQueue(tracks, 4)
        whenever(exoPlayer.currentMediaItemIndex).thenReturn(4)

        adapter.toggleShuffle()

        val queue = adapter.queueFlow.value
        assertEquals(true, adapter.playbackState.value.shuffleEnabled)
        assertEquals("t5", queue.first().id)
        assertThat(queue.map { it.id }).containsExactlyElementsIn(tracks.map { it.id })
        assertThat(queue.map { it.id }).isNotEqualTo(tracks.map { it.id })
        // ExoPlayer's own shuffle stays off: the queue order is the play order.
        verify(exoPlayer, never()).setShuffleModeEnabled(true)
    }

    @Test
    fun toggleShuffle_offRestoresOriginalOrder() {
        val tracks = (1..12).map { track("t$it") }
        adapter.setQueue(tracks, 2)
        whenever(exoPlayer.currentMediaItemIndex).thenReturn(2)
        adapter.toggleShuffle()
        whenever(exoPlayer.currentMediaItemIndex).thenReturn(0) // the playing song moved to the top

        adapter.toggleShuffle()

        assertEquals(false, adapter.playbackState.value.shuffleEnabled)
        assertEquals(tracks.map { it.id }, adapter.queueFlow.value.map { it.id })
    }

    @Test
    fun playTrack_withQueue_playsNowAndKeepsUpcomingSongs() {
        adapter.setQueue(listOf(track("t1"), track("t2"), track("t3")), 0)
        whenever(exoPlayer.currentMediaItemIndex).thenReturn(0)

        adapter.playTrack(track("new"))

        assertEquals(listOf("t1", "new", "t2", "t3"), adapter.queueFlow.value.map { it.id })
        verify(exoPlayer).addMediaItem(eq(1), any())
        verify(exoPlayer).seekTo(1, 0L)
    }

    @Test
    fun addToQueue_withShuffleOn_landsAmongUpcomingSongs() {
        val tracks = (1..6).map { track("t$it") }
        adapter.setQueue(tracks, 2)
        whenever(exoPlayer.currentMediaItemIndex).thenReturn(2)
        adapter.toggleShuffle() // playing song moves to index 0
        whenever(exoPlayer.currentMediaItemIndex).thenReturn(0)

        repeat(20) { adapter.addToQueue(track("a$it")) }

        val queue = adapter.queueFlow.value.map { it.id }
        assertEquals("t3", queue.first())
        assertEquals(26, queue.size)
        // Mixed in, not all 20 stacked at the end.
        assertThat(queue.takeLast(20).all { it.startsWith("a") }).isFalse()
    }

    @Test
    fun refreshTracks_swapsStaleCopiesForFreshOnes() {
        adapter.setQueue(listOf(track("t1"), track("t2")), 0)
        val fresh = track("t2").copy(title = "Fixed title", artworkUrl = "file:///cover.img")

        adapter.refreshTracks(mapOf("t2" to fresh))

        val queue = adapter.queueFlow.value
        assertEquals("Fixed title", queue[1].title)
        assertEquals("file:///cover.img", queue[1].artworkUrl)
        assertEquals("Title t1", queue[0].title)
    }

    @Test
    fun clearQueue_keepsCurrentlyPlayingTrack() {
        adapter.setQueue(listOf(track("t1"), track("t2"), track("t3")), 1)
        whenever(exoPlayer.currentMediaItemIndex).thenReturn(1)

        adapter.clearQueue()

        verify(exoPlayer).removeMediaItems(2, 3)
        verify(exoPlayer).removeMediaItems(0, 1)
        assertThat(adapter.queueFlow.value.map { it.id }).containsExactly("t2")
    }

    @Test
    fun addToQueue_whileRadioPlays_goesRightAfterTheCurrentSong_beforeTheSuggestions() {
        adapter.setQueue(listOf(track("mine")))
        adapter.addAutoplayTracks(listOf(track("r1"), track("r2"), track("r3")))
        // The first suggestion is playing.
        whenever(exoPlayer.currentMediaItemIndex).thenReturn(1)

        adapter.addToQueue(track("next1"))
        adapter.addToQueue(track("next2"))

        assertThat(adapter.queueFlow.value.map { it.id })
            .containsExactly("mine", "r1", "next1", "next2", "r2", "r3").inOrder()
        verify(exoPlayer).addMediaItem(eq(2), any())
        verify(exoPlayer).addMediaItem(eq(3), any())
    }

    @Test
    fun addToQueue_withoutRadio_stillAddsAtTheEnd() {
        adapter.setQueue(listOf(track("a"), track("b")))
        whenever(exoPlayer.currentMediaItemIndex).thenReturn(0)

        adapter.addToQueue(track("c"))

        assertThat(adapter.queueFlow.value.map { it.id }).containsExactly("a", "b", "c").inOrder()
    }

    @Test
    fun skipToIndex_previousJumpsStraightBack_evenAfterTheRestartThreshold() {
        whenever(exoPlayer.currentPosition).thenReturn(15_000L)
        adapter.setQueue(listOf(track("t1"), track("t2")), 1)

        adapter.skipToIndex(0)

        verify(exoPlayer).seekTo(0, 0L)
        verify(exoPlayer, never()).seekTo(0L)
    }

    @Test
    fun skipToIndex_ignoresOutOfBoundsIndices() {
        adapter.setQueue(listOf(track("t1")), 0)

        adapter.skipToIndex(-1)
        adapter.skipToIndex(2)

        verify(exoPlayer, never()).seekTo(-1, 0L)
        verify(exoPlayer, never()).seekTo(2, 0L)
    }

    @Test
    fun restoreQueue_withRadioIds_preservesRadioBoundaryForAddToQueue() {
        adapter.restoreQueue(
            tracks = listOf(track("mine"), track("r1"), track("r2"), track("r3")),
            startIndex = 1,
            radioIds = setOf("r1", "r2", "r3"),
        )
        whenever(exoPlayer.currentMediaItemIndex).thenReturn(1)

        adapter.addToQueue(track("next1"))

        assertThat(adapter.queueFlow.value.map { it.id })
            .containsExactly("mine", "r1", "next1", "r2", "r3").inOrder()
        verify(exoPlayer).addMediaItem(eq(2), any())
    }
}
