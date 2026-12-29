package com.clibeats.presentation.component

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.unit.dp
import com.clibeats.domain.model.GestureSettings
import com.clibeats.domain.model.SwipeAction
import com.clibeats.domain.model.Track
import kotlin.math.abs

internal val LocalSecondarySwipe = compositionLocalOf<(SwipeAction, Track) -> Unit> { { _, _ -> } }

private const val SHORT = 0.25f
private const val LONG = 0.50f
private const val LIMIT = 0.76f
private const val STANDARD_DP = 72
private const val MAX_FACTOR = 1.5f

internal enum class Stage { NONE, FIRST, SECOND }

internal fun swipeStage(
    distance: Float,
    width: Int,
    threshold: Float,
    mode: SwipeMode,
    hasSecond: Boolean = true,
): Stage =
    when {
        mode == SwipeMode.DISTANCE && hasSecond && distance / width >= LONG -> Stage.SECOND
        distance >= (if (mode == SwipeMode.DISTANCE) width * SHORT else threshold) -> Stage.FIRST
        else -> Stage.NONE
    }

internal enum class SwipeMode { STANDARD, DISTANCE }

internal class SongSwipe {
    var offset by mutableFloatStateOf(0f)
    var secondary by mutableStateOf(false)
    var modifier: Modifier = Modifier
    var actions: List<CustomAccessibilityAction> = emptyList()
    var label: String = ""
}

private fun GestureSettings.action(
    right: Boolean,
    second: Boolean,
): SwipeAction =
    when {
        second && right -> secondaryRight
        second -> secondaryLeft
        right -> songSwipeRight
        else -> songSwipeLeft
    }

@Composable
internal fun songSwipe(
    track: Track?,
    right: (() -> Unit)?,
    left: (() -> Unit)?,
    queue: Boolean,
): SongSwipe {
    val settings = LocalGestureSettings.current
    val mode = songMode(settings.dragSongs, track != null, queue)
    val primaryRight by rememberUpdatedState(right)
    val primaryLeft by rememberUpdatedState(left)
    val perform = LocalSecondarySwipe.current
    val swipe = remember(track?.id, settings, mode) { SongSwipe() }
    val canRight = right != null && (queue || settings.songSwipeRight != SwipeAction.OFF)
    val canLeft = left != null && settings.songSwipeLeft != SwipeAction.OFF
    swipe.actions =
        if (mode == SwipeMode.STANDARD || track == null) {
            emptyList()
        } else {
            settings.accessibleActions(canRight, canLeft) { perform(it, track) }
        }
    swipe.label = settings.action(swipe.offset > 0f, swipe.secondary).hint
    swipe.modifier =
        swipe.input(mode, canRight, canLeft, settings) { positive, stage ->
            val first = if (positive) primaryRight else primaryLeft
            val second = settings.action(positive, true)
            if (first != null) {
                when {
                    stage == Stage.SECOND && track != null -> perform(second, track)
                    else -> first()
                }
            }
        }
    return swipe
}

@Composable
@Suppress("LongParameterList")
private fun SongSwipe.input(
    mode: SwipeMode,
    canRight: Boolean,
    canLeft: Boolean,
    settings: GestureSettings,
    finish: (Boolean, Stage) -> Unit,
): Modifier {
    val haptic = LocalHapticFeedback.current
    val swipe = this
    val onFinish by rememberUpdatedState(finish)
    return if (!canRight && !canLeft) {
        Modifier
    } else {
        Modifier.pointerInput(swipe, canRight, canLeft) {
            val threshold = STANDARD_DP.dp.toPx()
            val limit = mode.limit(size.width, threshold)
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val start =
                    awaitHorizontalTouchSlopOrCancellation(down.id) { change, over ->
                        val handled = if (over > 0f) canRight else canLeft
                        if (handled) change.consume()
                    } ?: return@awaitEachGesture
                val positive = start.position.x > down.position.x
                val hasSecond = settings.action(positive, true) != SwipeAction.OFF
                var stage = Stage.NONE
                try {
                    val completed =
                        horizontalDrag(start.id) { change ->
                            val delta = change.position.x - down.position.x
                            swipe.offset = if (positive) delta.coerceIn(0f, limit) else delta.coerceIn(-limit, 0f)
                            val next = swipeStage(abs(swipe.offset), size.width, threshold, mode, hasSecond)
                            if (next.shouldVibrate(stage, mode)) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                            stage = next
                            swipe.secondary = next == Stage.SECOND
                            change.consume()
                        }
                    if (completed && stage != Stage.NONE) onFinish(positive, stage)
                } finally {
                    swipe.offset = 0f
                    swipe.secondary = false
                }
            }
        }
    }
}

private fun SwipeMode.limit(
    width: Int,
    threshold: Float,
): Float = if (this == SwipeMode.DISTANCE) width * LIMIT else threshold * MAX_FACTOR

private fun Stage.shouldVibrate(
    previous: Stage,
    mode: SwipeMode,
): Boolean = this != previous && this != Stage.NONE && mode != SwipeMode.STANDARD

private fun GestureSettings.accessibleActions(
    right: Boolean,
    left: Boolean,
    perform: (SwipeAction) -> Unit,
): List<CustomAccessibilityAction> =
    listOfNotNull(secondaryRight.takeIf { right }, secondaryLeft.takeIf { left })
        .distinct()
        .filter { it != SwipeAction.OFF }
        .map { action ->
            CustomAccessibilityAction(action.label) {
                perform(action)
                true
            }
        }

internal fun songMode(
    drag: Boolean,
    hasTrack: Boolean,
    queue: Boolean,
): SwipeMode = if (!drag || !hasTrack || queue) SwipeMode.STANDARD else SwipeMode.DISTANCE
