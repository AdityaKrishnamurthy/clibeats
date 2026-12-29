package com.clibeats.data.network

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.withTimeoutOrNull

private const val REQUEST_MS = 20_000L

/** A new validated network cancels an incomplete request. Completed loads stay put. */
internal suspend fun recoverOnConnection(
    connections: Flow<Long>?,
    onFailure: suspend () -> Unit,
    timeoutMs: Long = REQUEST_MS,
    load: suspend () -> Boolean,
) {
    var complete = false
    (connections ?: flowOf(0L)).collectLatest {
        if (complete) return@collectLatest
        val result =
            try {
                withTimeoutOrNull(timeoutMs) { load() }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
        currentCoroutineContext().ensureActive()
        complete = result == true
        if (result == null) onFailure()
    }
}
