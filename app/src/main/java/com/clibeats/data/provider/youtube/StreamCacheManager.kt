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
            preferMp4: Boolean = false,
        ): String = if (preferMp4) "$providerId:$videoId:mp4" else "$providerId:$videoId"

        fun get(
            providerId: String,
            videoId: String,
            preferMp4: Boolean = false,
        ): ExtractedStreamInfo? {
            val key = cacheKey(providerId, videoId, preferMp4)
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
            preferMp4: Boolean = false,
        ) {
            cache[cacheKey(providerId, videoId, preferMp4)] = info
        }

        fun invalidate(
            providerId: String,
            videoId: String,
        ) {
            cache.remove(cacheKey(providerId, videoId, preferMp4 = false))
            cache.remove(cacheKey(providerId, videoId, preferMp4 = true))
        }

        fun clear() {
            cache.clear()
        }
    }
