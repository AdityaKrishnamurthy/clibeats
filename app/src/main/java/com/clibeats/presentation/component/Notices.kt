package com.clibeats.presentation.component

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import javax.inject.Inject
import javax.inject.Singleton

enum class Tone { NORMAL, WARNING, ERROR }

data class Notice(
    val text: String,
    val tone: Tone = Tone.NORMAL,
    val label: String? = null,
    val playlistId: String? = null,
    val undoAddition: (suspend () -> Unit)? = null,
    val action: (suspend () -> Unit)? = null,
) {
    val important: Boolean get() = tone != Tone.NORMAL || label != null
}

@Singleton
class Notices
    @Inject
    constructor() {
        private val events = MutableSharedFlow<Notice>(extraBufferCapacity = BUFFER)
        val messages = events.asSharedFlow()

        fun show(text: String) = post(Notice(text))

        fun post(notice: Notice) {
            events.tryEmit(notice)
        }

        fun error(text: String) = post(Notice(text, Tone.ERROR))

        fun view(
            text: String,
            id: String,
        ) = post(Notice(text, label = "View", playlistId = id))

        fun undo(
            text: String,
            action: suspend () -> Unit,
        ) = post(Notice(text, label = "Undo", action = action))

        suspend fun confirm(
            text: String,
            change: suspend () -> Unit,
        ) {
            attempt { change() }.onSuccess { show(text) }.onFailure { error("Couldn't save changes") }
        }

        private companion object {
            const val BUFFER = 16
        }
    }

internal suspend fun <T> attempt(block: suspend () -> T): Result<T> =
    runCatching { block() }.onFailure { if (it is CancellationException || it is Error) throw it }
