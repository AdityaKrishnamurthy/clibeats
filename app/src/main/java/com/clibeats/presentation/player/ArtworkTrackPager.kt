@file:Suppress("ktlint:standard:function-naming", "FunctionNaming", "LongParameterList", "LongMethod")

package com.clibeats.presentation.player

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import com.clibeats.domain.model.Track
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlin.math.absoluteValue

/**
 * The big cover as a two-way queue pager: swipe left for the next queued / suggested song, right for the
 * previous one, while button taps, auto-advance, Bluetooth / widget skips and queue edits move the pager too.
 *
 * [onSelectQueueIndex] fires only after a gesture settles on a different queue entry, and the player → pager
 * sync runs only while no gesture is in flight, so the two never bounce each other around.
 */
@Composable
fun ArtworkTrackPager(
    queue: List<Track>,
    currentIndex: Int,
    currentTrackId: String?,
    swipeEnabled: Boolean,
    onSelectQueueIndex: (Int) -> Unit,
    modifier: Modifier = Modifier,
    reverseSwipe: Boolean = false,
    artworkContent: @Composable (track: Track, isActive: Boolean) -> Unit,
) {
    if (queue.isEmpty()) return

    val safeIndex = currentIndex.coerceIn(0, queue.lastIndex)
    val pagerState =
        rememberPagerState(
            initialPage = safeIndex,
            pageCount = { queue.size },
        )

    // Snapshot values read inside the long-lived collectors, so they never act on a stale queue/index.
    val latestIndex by rememberUpdatedState(safeIndex)
    val latestQueue by rememberUpdatedState(queue)
    val latestOnSelect by rememberUpdatedState(onSelectQueueIndex)

    // Player → pager: follow button taps, auto-advance, external skips and queue edits.
    LaunchedEffect(safeIndex, currentTrackId, queue.size) {
        if (!pagerState.isScrollInProgress && pagerState.currentPage != safeIndex) {
            val distance = (pagerState.currentPage - safeIndex).absoluteValue
            if (distance == 1) {
                pagerState.animateScrollToPage(safeIndex)
            } else {
                // Playlist replacement or a long jump: don't animate through dozens of covers.
                pagerState.scrollToPage(safeIndex)
            }
        }
    }

    // Pager → player: only the settled page, and only when it is a different queue position. Position (not
    // track id) is the comparison, so the same song queued twice is still reachable by swiping to it.
    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.settledPage }
            .distinctUntilChanged()
            .collect { page ->
                if (page in latestQueue.indices && page != latestIndex) {
                    latestOnSelect(page)
                }
            }
    }

    HorizontalPager(
        state = pagerState,
        modifier = modifier.fillMaxSize(),
        userScrollEnabled = swipeEnabled && queue.size > 1,
        reverseLayout = reverseSwipe,
        // Pre-compose both neighbours, so the cover is already in memory when a drag begins.
        beyondViewportPageCount = 1,
        pageSpacing = PAGE_SPACING,
        key = { index -> "${index}_${queue[index].id}" },
    ) { page ->
        val track = queue[page]
        val pageOffset =
            ((pagerState.currentPage - page) + pagerState.currentPageOffsetFraction)
                .absoluteValue
                .coerceIn(0f, 1f)
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        val scale = lerp(1f, INACTIVE_SCALE, pageOffset)
                        scaleX = scale
                        scaleY = scale
                        alpha = lerp(1f, INACTIVE_ALPHA, pageOffset)
                    },
            contentAlignment = Alignment.Center,
        ) {
            artworkContent(track, page == safeIndex)
        }
    }
}

private val PAGE_SPACING = 16.dp
private const val INACTIVE_SCALE = 0.92f
private const val INACTIVE_ALPHA = 0.55f
