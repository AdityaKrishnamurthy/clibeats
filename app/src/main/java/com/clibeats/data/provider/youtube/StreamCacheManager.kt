@file:Suppress("ReturnCount", "MagicNumber")

package com.clibeats.data.provider.youtube

import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Resolved stream URLs, in memory until they expire. Each song can hold one entry per quality [variant] ("" is the
 * best stream, also used by downloads; e.g. "medium" and "low" for lower streaming qualities), so changing the
 * streaming quality never replays a song at its old quality.
 */
@Singleton
class StreamCacheManager
    @Inject
    constructor() {
        private val cache = ConcurrentHashMap<String, ExtractedStreamInfo>()

        /** Song → the key it was last stored under (what's playing now, for the quality pill). */
        private val latest = ConcurrentHashMap<String, String>()

        private fun baseKey(
            providerId: String,
            videoId: String,
        ): String = "$providerId:$videoId"

        private fun cacheKey(
            providerId: String,
            videoId: String,
            variant: String,
        ): String = if (variant.isEmpty()) baseKey(providerId, videoId) else "${baseKey(providerId, videoId)}#$variant"

        fun get(
            providerId: String,
            videoId: String,
            variant: String = "",
        ): ExtractedStreamInfo? = fresh(cacheKey(providerId, videoId, variant))

        /** The entry stored last for this song, whatever its quality. */
        fun latest(
            providerId: String,
            videoId: String,
        ): ExtractedStreamInfo? = latest[baseKey(providerId, videoId)]?.let(::fresh)

        private fun fresh(key: String): ExtractedStreamInfo? {
            val info = cache[key] ?: return null
            // Check expiration with a 60-second safety margin
            if (System.currentTimeMillis() + 60_000L >= info.expiresAtMs) {
                cache.remove(key)
                return null
            }
            return info
        }

        fun put(
            providerId: String,
            videoId: String,
            info: ExtractedStreamInfo,
            variant: String = "",
        ) {
            val key = cacheKey(providerId, videoId, variant)
            cache[key] = info
            latest[baseKey(providerId, videoId)] = key
        }

        fun invalidate(
            providerId: String,
            videoId: String,
        ) {
            val base = baseKey(providerId, videoId)
            cache.keys.removeAll { it == base || it.startsWith("$base#") }
            latest.remove(base)
        }

        fun clear() {
            cache.clear()
            latest.clear()
        }
    }
