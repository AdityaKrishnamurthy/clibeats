@file:Suppress(
    "ktlint:standard:function-naming",
    "ktlint:standard:multiline-expression-wrapping",
)

package com.clibeats.presentation.component

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.clibeats.presentation.theme.CliBeatsAccent
import com.clibeats.presentation.theme.CliBeatsBackground
import com.clibeats.presentation.theme.CliBeatsDivider
import com.clibeats.presentation.theme.CliBeatsTextDisabled
import com.clibeats.presentation.theme.CliBeatsTextPrimary
import com.clibeats.presentation.theme.CliBeatsTextSecondary
import com.clibeats.presentation.theme.LocalAccentColor

/**
 * Dense 48dp song table row — the primary list item component.
 *
 * States:
 * - Normal: CliBeatsBackground background
 * - Focused/Hovered: CliBeatsSurfaceVariant background
 * - Now Playing: CliBeatsSurface + 2dp CliBeatsAccent left border
 *
 * Per UI-SPEC: 48dp height, 32x32dp square artwork, start-aligned text.
 */
@Suppress("FunctionNaming", "LongMethod", "LongParameterList", "CyclomaticComplexMethod")
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SongTableRow(
    trackTitle: String,
    artist: String,
    duration: String?,
    index: Int? = null,
    isNowPlaying: Boolean = false,
    isDownloaded: Boolean = false,
    artworkContent: (@Composable () -> Unit)? = null,
    leading: (@Composable () -> Unit)? = null,
    // Taller row with bigger artwork (Home "Details" view).
    large: Boolean = false,
    // Extra TalkBack actions on the row (e.g. "Remove from queue" where removal is a swipe).
    accessibilityActions: List<CustomAccessibilityAction> = emptyList(),
    actions: (@Composable () -> Unit)? = null,
    onClick: () -> Unit = {},
    modifier: Modifier = Modifier,
    onSwipeRight: (() -> Unit)? = null,
    /** The hint behind the row when swiping right; by default the song swipe action's. */
    swipeRightLabel: String? = null,
    onLongPress: (() -> Unit)? = null,
    onSwipeLeft: (() -> Unit)? = null,
    /** The right swipe isn't one of the song swipe actions (e.g. the Queue's remove), so ignore that setting. */
    swipeRightAlwaysOn: Boolean = false,
    /** Selection mode: true/false draws `[x]`/`[ ]` in front of the row; null = not selecting. */
    selected: Boolean? = null,
    /** Greyed out, e.g. a song still waiting to download; it gets full colour when done. */
    dimmed: Boolean = false,
    /** Short text shown instead of the length, e.g. "QUEUED" or "42%". */
    status: String? = null,
    swipeTrack: com.clibeats.domain.model.Track? = null,
) {
    val accent = LocalAccentColor.current
    val haptic = LocalHapticFeedback.current
    val semanticsDescription = songRowSemantics(trackTitle, artist, isNowPlaying, selected, status)
    val rowHeight = if (large) LARGE_ROW_DP.dp else 48.dp
    val rowBackground = when {
        selected == true -> accent.copy(alpha = SELECTED_ALPHA)
        isNowPlaying -> accent.copy(alpha = PLAYING_ALPHA)
        else -> CliBeatsBackground
    }

    val swipe = songSwipe(swipeTrack, onSwipeRight, onSwipeLeft, swipeRightAlwaysOn)
    val dragX = swipe.offset
    Box(modifier = modifier.fillMaxWidth().then(swipe.modifier)) {
        if (dragX != 0f) {
            SwipeHint(dragX, swipeRightLabel ?: swipe.label, swipe.secondary)
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .graphicsLayer {
                    translationX = dragX
                    alpha = if (dimmed) DIMMED_ALPHA else 1f
                },
        ) {
            FastLongPress {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(rowHeight)
                        .background(rowBackground)
                        .semantics {
                            contentDescription = semanticsDescription
                            if (accessibilityActions.isNotEmpty() || swipe.actions.isNotEmpty()) {
                                customActions = accessibilityActions + swipe.actions
                            }
                        }
                        .combinedClickable(
                            onClickLabel = "Play",
                            onLongClickLabel = if (onLongPress != null) "More options" else null,
                            onLongClick =
                                onLongPress?.let { callback ->
                                    {
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        callback()
                                    }
                                },
                            onClick = onClick,
                        ),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // ── Now-playing left accent bar (2dp) ─────────────────────────
                    if (isNowPlaying) {
                        Box(
                            modifier = Modifier
                                .width(2.dp)
                                .height(rowHeight)
                                .background(accent),
                        )
                    } else {
                        Spacer(modifier = Modifier.width(2.dp))
                    }

                    Spacer(modifier = Modifier.width(6.dp))

                    if (selected != null) {
                        Text(
                            text = if (selected) "[x]" else "[ ]",
                            style = MaterialTheme.typography.labelLarge,
                            color = if (selected) accent else CliBeatsTextSecondary,
                            modifier = Modifier.padding(end = 8.dp),
                        )
                    }

                    leading?.invoke()

                    // ── Track index or artwork ─────────────────────────────────────
                    if (artworkContent != null) {
                        Box(
                            modifier = Modifier.size(if (large) LARGE_ART_DP.dp else 32.dp),
                        ) {
                            artworkContent()
                        }
                    } else {
                        // Index number fallback when no artwork
                        Text(
                            text = index?.toString() ?: "–",
                            style = MaterialTheme.typography.labelMedium,
                            color = CliBeatsTextDisabled,
                            modifier = Modifier.width(24.dp),
                            textAlign = TextAlign.Center,
                        )
                    }

                    Spacer(modifier = Modifier.width(8.dp))

                    // ── Track title + artist (fills remaining space) ──────────────
                    Column(
                        modifier = Modifier.weight(1f),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (isNowPlaying) {
                                Text(
                                    text = "▶ ",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = accent,
                                )
                            }
                            if (isDownloaded) {
                                Text(
                                    text = "[↓] ",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = accent,
                                )
                            }
                            Text(
                                text = trackTitle,
                                style = MaterialTheme.typography.bodyLarge,
                                color = if (isNowPlaying) accent else CliBeatsTextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                        }
                        Text(
                            text = artist,
                            style = MaterialTheme.typography.labelMedium,
                            color = CliBeatsTextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    Spacer(modifier = Modifier.width(8.dp))

                    // ── Duration (end-aligned, tabular) ───────────────────────────
                    (status ?: duration)?.let { trailingLabel ->
                        Text(
                            text = trailingLabel,
                            style = MaterialTheme.typography.labelMedium,
                            color = if (status != null) accent else CliBeatsTextSecondary,
                            modifier = Modifier.padding(end = if (actions == null) 16.dp else 8.dp),
                        )
                    }

                    actions?.let {
                        Box(modifier = Modifier.padding(end = 8.dp)) {
                            it()
                        }
                    }
                }
            }

            // ── 1dp row divider ───────────────────────────────────────────────
            HorizontalDivider(
                thickness = 1.dp,
                color = CliBeatsDivider,
            )
        }
    }
}

@Suppress("FunctionNaming")
@Composable
fun SongTableHeader(
    modifier: Modifier = Modifier,
    showDuration: Boolean = true,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "#",
                style = MaterialTheme.typography.labelSmall,
                color = CliBeatsTextSecondary,
                modifier = Modifier.width(28.dp),
                textAlign = TextAlign.Center,
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = "TITLE & ARTIST",
                style = MaterialTheme.typography.labelSmall,
                color = CliBeatsTextSecondary,
                modifier = Modifier.weight(1f),
            )
            if (showDuration) {
                Text(
                    text = "TIME",
                    style = MaterialTheme.typography.labelSmall,
                    color = CliBeatsTextSecondary,
                    modifier = Modifier.padding(end = 16.dp),
                )
            }
        }
        HorizontalDivider(thickness = 1.dp, color = CliBeatsDivider)
    }
}

@Suppress("FunctionNaming")
@Composable
private fun BoxScope.SwipeHint(
    dragX: Float,
    label: String,
    secondary: Boolean,
) {
    val right = dragX > 0f
    Text(
        text = label,
        style = MaterialTheme.typography.labelMedium,
        color = CliBeatsAccent,
        modifier =
            Modifier
                .align(if (right) Alignment.CenterStart else Alignment.CenterEnd)
                .background(CliBeatsAccent.copy(alpha = if (secondary) SELECTED_ALPHA else 0f))
                .padding(vertical = 8.dp)
                .padding(horizontal = 16.dp),
    )
}

private const val LARGE_ROW_DP = 64
private const val LARGE_ART_DP = 52
private const val SELECTED_ALPHA = 0.18f
private const val PLAYING_ALPHA = 0.10f
private const val DIMMED_ALPHA = 0.4f

internal fun songRowSemantics(
    trackTitle: String,
    artist: String,
    isNowPlaying: Boolean = false,
    selected: Boolean? = null,
    status: String? = null,
): String =
    buildString {
        append("$trackTitle by $artist")
        if (isNowPlaying) append(", playing now")
        if (selected == true) append(", selected")
        status?.let { append(", $it") }
    }
