package com.clibeats.presentation.component

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class SongSwipeTest {
    @Test
    fun `single swipe is default and drag applies only to song rows`() {
        val defaults = com.clibeats.domain.model.GestureSettings()
        assertThat(songMode(defaults.dragSongs, true, false)).isEqualTo(SwipeMode.STANDARD)
        assertThat(songMode(true, true, false)).isEqualTo(SwipeMode.DISTANCE)
        assertThat(songMode(true, true, true)).isEqualTo(SwipeMode.STANDARD)
        assertThat(songMode(true, false, false)).isEqualTo(SwipeMode.STANDARD)
    }

    @Test
    fun `distance mode changes stage at a quarter and half of the row`() {
        fun stage(px: Int) = swipeStage(px.toFloat(), 400, 72f, SwipeMode.DISTANCE)
        assertThat(stage(99)).isEqualTo(Stage.NONE)
        assertThat(stage(100)).isEqualTo(Stage.FIRST)
        assertThat(stage(199)).isEqualTo(Stage.FIRST)
        assertThat(stage(200)).isEqualTo(Stage.SECOND)
        assertThat(swipeStage(300f, 400, 72f, SwipeMode.DISTANCE, false)).isEqualTo(Stage.FIRST)
        assertThat(swipeStage(300f, 400, 72f, SwipeMode.STANDARD)).isEqualTo(Stage.FIRST)
    }
}
