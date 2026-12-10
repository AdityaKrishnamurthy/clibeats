package com.clibeats.data.scan

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class AnimatedCoverMatchTest {
    @Test
    fun `a cover with the song's name in the same folder belongs to it`() {
        val songs = mapOf("rock/Night Run.flac" to "local:1", "rock/Other.mp3" to "local:2")
        val images = mapOf("rock/night run.GIF" to "content://cover/1")
        assertThat(matchAnimatedCovers(songs, images)).containsExactly("local:1", "content://cover/1")
    }

    @Test
    fun `covers in another folder or with another name are ignored`() {
        val songs = mapOf("rock/Night Run.flac" to "local:1")
        val images = mapOf("pop/Night Run.webp" to "content://a", "rock/cover.webp" to "content://b")
        assertThat(matchAnimatedCovers(songs, images)).isEmpty()
    }
}
