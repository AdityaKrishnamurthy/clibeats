package com.clibeats.data.cache

import org.junit.Assert.assertEquals
import org.junit.Test

class MediaCachesTest {
    private val keys =
        setOf(
            "clibeats://track?p=youtube_music&id=abc123",
            "clibeats://track?p=youtube_music&id=abc123#medium",
            "clibeats://track?p=youtube_music&id=abc123#low",
            "clibeats://track?p=youtube_music&id=xyz789",
            "clibeats://track?p=youtube_music&id=abc1234",
        )

    @Test
    fun trackStreamCacheKeys_matchesBaseAndTierKeysOnly() {
        assertEquals(
            listOf(
                "clibeats://track?p=youtube_music&id=abc123",
                "clibeats://track?p=youtube_music&id=abc123#medium",
                "clibeats://track?p=youtube_music&id=abc123#low",
            ),
            trackStreamCacheKeys(keys, "abc123"),
        )
    }

    @Test
    fun trackStreamCacheKeys_unknownTrackIsEmpty() {
        assertEquals(emptyList<String>(), trackStreamCacheKeys(keys, "missing"))
    }
}
