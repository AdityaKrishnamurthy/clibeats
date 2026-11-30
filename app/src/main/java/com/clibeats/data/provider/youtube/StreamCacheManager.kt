@file:Suppress("ReturnCount", "MagicNumber")

package com.clibeats.data.provider.youtube

import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class StreamCacheManager
    @Inject
    constructor() {
        private val cache = ConcurrentHashMap<String, ExtractedStreamInfo>()

        private fun cacheKey(
            providerId: String,
            videoId: String,
            separateEntry: Boolean = false,
        ): String = if (separateEntry) "$providerId:$videoId:best" else "$providerId:$videoId"

        fun get(
            providerId: String,
            videoId: String,
            separateEntry: Boolean = false,
        ): ExtractedStreamInfo? {
            val key = cacheKey(providerId, videoId, separateEntry)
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
            separateEntry: Boolean = false,
        ) {
            cache[cacheKey(providerId, videoId, separateEntry)] = info
        }

        fun invalidate(
            providerId: String,
            videoId: String,
        ) {
            cache.remove(cacheKey(providerId, videoId, separateEntry = false))
            cache.remove(cacheKey(providerId, videoId, separateEntry = true))
        }

        fun clear() {
            cache.clear()
        }
    }
