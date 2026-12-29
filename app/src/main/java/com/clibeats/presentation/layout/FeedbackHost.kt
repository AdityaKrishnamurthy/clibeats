@file:Suppress("ForbiddenImport", "FunctionNaming", "ktlint:standard:function-naming", "MagicNumber")

package com.clibeats.presentation.layout

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.WifiOff
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.clibeats.data.network.NetworkMonitor
import com.clibeats.data.preferences.AppPreferences
import com.clibeats.domain.repository.PlaybackRepository
import com.clibeats.presentation.component.Notice
import com.clibeats.presentation.component.Notices
import com.clibeats.presentation.component.Tone
import com.clibeats.presentation.component.attempt
import com.clibeats.presentation.player.PlayerViewModel
import com.clibeats.presentation.theme.CliBeatsDestructive
import com.clibeats.presentation.theme.CliBeatsSurfaceVariant
import com.clibeats.presentation.theme.CliBeatsTextPrimary
import com.clibeats.presentation.theme.LocalAccentColor
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import javax.inject.Inject

private const val BRIEF_MS = 2_200L
private const val ACTION_MS = 5_000L
private const val STALL_MS = 3_000L
private const val ENTER_FADE_MS = 180
private const val ENTER_SLIDE_MS = 220
private const val EXIT_FADE_MS = 140
private const val EXIT_SLIDE_MS = 180
private const val DISMISS_SWIPE_DP = 24
private val WarningColor = Color(0xFFFFB74D)
private const val PERCENT = 100f

@HiltViewModel
internal class FeedbackViewModel
    @Inject
    constructor(
        val notices: Notices,
        prefs: AppPreferences,
        playback: PlaybackRepository,
        network: NetworkMonitor,
    ) : ViewModel() {
        val important = prefs.importantFeedback

        init {
            viewModelScope.launch {
                playback.playerMessages.collect { text ->
                    val id = playback.playbackState.value.currentTrack?.id
                    notices.post(
                        Notice(text.substringBefore(" — tap play"), Tone.ERROR, "Retry") {
                            if (id != null && playback.playbackState.value.currentTrack?.id == id) playback.play()
                        },
                    )
                }
            }
            viewModelScope.launch {
                var warned = false
                combine(playback.playbackState, network.isOnline) { state, online ->
                    val remote = state.currentTrack?.providerId != "local" && !state.fromDownload
                    Triple(state.bufferingToPlay && remote, online, state.currentTrack?.id)
                }.distinctUntilChanged().collectLatest { (waiting, online, _) ->
                    if (warned && online) {
                        notices.show("Back online")
                        warned = false
                    }
                    if (waiting && !online && !warned) {
                        delay(STALL_MS)
                        warned = true
                        notices.post(Notice("You're offline", Tone.WARNING))
                    }
                }
            }
        }

        fun handle(
            event: Notice,
            undo: Boolean,
            onView: (String) -> Unit,
        ) {
            if (undo) {
                perform(event.copy(action = event.undoAddition))
            } else {
                event.playlistId?.let(onView) ?: perform(event)
            }
        }

        private fun perform(notice: Notice) {
            viewModelScope.launch {
                attempt { notice.action?.invoke() }.onFailure { notices.error("Couldn't complete action") }
            }
        }
    }

@Composable
internal fun FeedbackHost(
    player: PlayerViewModel,
    modifier: Modifier,
    atTop: Boolean,
    onView: (String) -> Unit,
) {
    val vm: FeedbackViewModel = hiltViewModel()
    val important by vm.important.collectAsStateWithLifecycle(false)
    val download by player.downloadBanner.collectAsStateWithLifecycle()
    val progress = download?.progressPercent
    val accessibility = LocalAccessibilityManager.current
    val haptic = LocalHapticFeedback.current
    var current by remember { mutableStateOf<Notice?>(null) }
    LaunchedEffect(vm, accessibility) {
        vm.notices.messages.filter { !important || it.important }.collectLatest { event ->
            current = event
            if (event.label == "Undo") haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            val duration = if (event.important) ACTION_MS else BRIEF_MS
            val timeout = accessibility?.calculateRecommendedTimeoutMillis(duration, true, true, event.label != null)
            delay(timeout ?: duration)
            current = null
        }
    }
    val active = current ?: download?.takeIf { progress != null && !important }?.let { Notice(it.text) }
    val last = remember { arrayOf(Notice("")) }
    active?.let { last[0] = it }

    val direction = if (atTop) -1 else 1
    AnimatedVisibility(
        visible = active != null,
        modifier = modifier.padding(vertical = 10.dp, horizontal = 14.dp),
        enter = fadeIn(tween(ENTER_FADE_MS)) + slideInVertically(tween(ENTER_SLIDE_MS)) { direction * it },
        exit = fadeOut(tween(EXIT_FADE_MS)) + slideOutVertically(tween(EXIT_SLIDE_MS)) { direction * it },
    ) {
        FeedbackCard(
            event = active ?: last[0],
            progress = if (current == null) progress else null,
            modifier = Modifier.swipeToDismiss(active, atTop) { if (current != null) current = null },
        ) { undo ->
            val event = current ?: return@FeedbackCard
            current = null
            vm.handle(event, undo, onView)
        }
    }
}

@Composable
private fun Modifier.swipeToDismiss(
    key: Any?,
    atTop: Boolean,
    onDismiss: () -> Unit,
): Modifier {
    var dragY by remember(key) { mutableFloatStateOf(0f) }
    val thresholdPx = with(LocalDensity.current) { DISMISS_SWIPE_DP.dp.toPx() }
    return this
        .graphicsLayer { translationY = dragY }
        .pointerInput(key, atTop) {
            detectVerticalDragGestures(
                onDragEnd = {
                    if (kotlin.math.abs(dragY) >= thresholdPx) onDismiss()
                    dragY = 0f
                },
                onDragCancel = { dragY = 0f },
                onVerticalDrag = { change, dy ->
                    change.consume()
                    dragY = if (atTop) (dragY + dy).coerceAtMost(0f) else (dragY + dy).coerceAtLeast(0f)
                },
            )
        }
}

@Composable
private fun toneAccent(tone: Tone): Color =
    when (tone) {
        Tone.NORMAL -> LocalAccentColor.current
        Tone.ERROR -> CliBeatsDestructive
        Tone.WARNING -> WarningColor
    }

private fun toneIcon(
    tone: Tone,
    hasProgress: Boolean,
) = when {
    hasProgress -> Icons.Outlined.Download
    tone == Tone.ERROR -> Icons.Outlined.ErrorOutline
    tone == Tone.WARNING -> Icons.Outlined.WifiOff
    else -> Icons.Outlined.Check
}

@Composable
private fun FeedbackCard(
    event: Notice,
    progress: Int?,
    modifier: Modifier = Modifier,
    onAction: (Boolean) -> Unit,
) {
    val accent = toneAccent(event.tone)
    val icon = toneIcon(event.tone, progress != null)
    val shape = RoundedCornerShape(6.dp)
    val expandedWidth = event.undoAddition != null || event.label != null || progress != null
    val announce = if (progress == null) Modifier.semantics { liveRegion = LiveRegionMode.Polite } else Modifier

    Column(
        modifier =
            modifier
                .widthIn(min = 200.dp, max = 440.dp)
                .then(if (expandedWidth) Modifier.fillMaxWidth() else Modifier)
                .shadow(elevation = 10.dp, shape = shape, clip = false)
                .clip(shape)
                .background(CliBeatsSurfaceVariant.copy(alpha = 0.96f), shape)
                .border(1.dp, accent.copy(alpha = 0.48f), shape)
                .then(announce),
    ) {
        Row(
            modifier = Modifier.height(IntrinsicSize.Min).defaultMinSize(minHeight = 42.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.width(3.dp).fillMaxHeight().background(accent))
            FeedbackContentRow(
                event = event,
                icon = icon,
                accent = accent,
                expandedWidth = expandedWidth,
                onAction = onAction,
                modifier = if (expandedWidth) Modifier.weight(1f) else Modifier,
            )
        }
        if (progress != null) {
            LinearProgressIndicator(
                progress = { progress / PERCENT },
                modifier = Modifier.fillMaxWidth().height(2.dp),
                color = accent,
                trackColor = accent.copy(alpha = 0.18f),
            )
        }
    }
}

@Suppress("LongParameterList")
@Composable
private fun FeedbackContentRow(
    event: Notice,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    accent: Color,
    expandedWidth: Boolean,
    onAction: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            modifier =
                Modifier
                    .size(24.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(accent.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(imageVector = icon, contentDescription = null, tint = accent, modifier = Modifier.size(15.dp))
        }
        Text(
            text = event.text,
            modifier = if (expandedWidth) Modifier.weight(1f) else Modifier,
            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
            color = CliBeatsTextPrimary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (event.undoAddition != null) {
            FeedbackActionChip(label = "UNDO", accent = accent, onClick = { onAction(true) })
        }
        event.label?.let {
            FeedbackActionChip(label = it.uppercase(), accent = accent, onClick = { onAction(false) })
        }
    }
}

@Composable
private fun FeedbackActionChip(
    label: String,
    accent: Color,
    onClick: () -> Unit,
) {
    val chipShape = RoundedCornerShape(4.dp)
    Box(
        modifier =
            Modifier
                .clip(chipShape)
                .background(accent.copy(alpha = 0.12f), chipShape)
                .border(1.dp, accent.copy(alpha = 0.55f), chipShape)
                .clickable(role = Role.Button, onClick = onClick)
                .padding(horizontal = 8.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
            color = accent,
            maxLines = 1,
        )
    }
}
