@file:Suppress("ReturnCount", "TooGenericExceptionCaught")

package com.clibeats.playback.lockscreen

import android.graphics.Bitmap
import com.clibeats.util.artworkBaseKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Single shared artwork-intelligence pipeline reused by both lock-screen wallpaper composition
 * and Android native media notification artwork framing.
 *
 * - Analyzes each unique album cover only once (keyed by [artworkBaseKey], ignoring size variants).
 * - Caches only lightweight normalized coordinates/bounds (never retains bitmaps) in a bounded LRU cache.
 * - Deduplicates concurrent in-flight requests for the same cover.
 * - Runs completely on-device and offline using lightweight Android SDK detection.
 */
@Singleton
class ArtworkIntelligence
    @Inject
    constructor() {
        private val cache = BoundedSubjectCache(MAX_CACHED_COVERS)
        private val inFlight = ConcurrentHashMap<String, CompletableDeferred<LockSubjectHint>>()

        /** Returns the cached normalized subject analysis for [sourceKey] without blocking, or null on miss. */
        fun cached(sourceKey: String?): LockSubjectHint? {
            val key = normalizeKey(sourceKey) ?: return null
            return cache.get(key)
        }

        /**
         * Returns cached subject hints for [sourceKey] or computes them once on [Dispatchers.Default]
         * using [bitmap] (downsampled internally by [LockCoverAnalyzer]).
         */
        suspend fun analyze(
            sourceKey: String?,
            bitmap: Bitmap,
        ): LockSubjectHint {
            val key = normalizeKey(sourceKey)
            if (key == null) {
                return withContext(Dispatchers.Default) { LockCoverAnalyzer.analyzeCover(bitmap) }
            }
            cache.get(key)?.let { return it }

            val newDeferred = CompletableDeferred<LockSubjectHint>()
            val existing = inFlight.putIfAbsent(key, newDeferred)
            if (existing != null) {
                return existing.await()
            }

            return try {
                val hint = withContext(Dispatchers.Default) { LockCoverAnalyzer.analyzeCover(bitmap) }
                cache.put(key, hint)
                newDeferred.complete(hint)
                hint
            } catch (e: CancellationException) {
                newDeferred.cancel(e)
                throw e
            } catch (e: Exception) {
                newDeferred.completeExceptionally(e)
                throw e
            } finally {
                inFlight.remove(key, newDeferred)
            }
        }

        internal fun putForTest(
            sourceKey: String,
            hint: LockSubjectHint,
        ) {
            normalizeKey(sourceKey)?.let { cache.put(it, hint) }
        }

        private fun normalizeKey(sourceKey: String?): String? {
            if (sourceKey.isNullOrBlank()) return null
            return artworkBaseKey(sourceKey) ?: sourceKey
        }

        companion object {
            const val MAX_CACHED_COVERS = 128
        }
    }

/** Pure JVM thread-safe bounded LRU cache storing only normalized subject hints. */
internal class BoundedSubjectCache(
    private val maxEntries: Int,
) {
    private val map =
        object : LinkedHashMap<String, LockSubjectHint>(INITIAL_CAPACITY, LOAD_FACTOR, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, LockSubjectHint>?): Boolean {
                return size > maxEntries
            }
        }

    @Synchronized
    fun get(key: String): LockSubjectHint? = map[key]

    @Synchronized
    fun put(
        key: String,
        value: LockSubjectHint,
    ) {
        map[key] = value
    }

    @Synchronized
    fun size(): Int = map.size

    private companion object {
        const val INITIAL_CAPACITY = 16
        const val LOAD_FACTOR = 0.75f
    }
}
