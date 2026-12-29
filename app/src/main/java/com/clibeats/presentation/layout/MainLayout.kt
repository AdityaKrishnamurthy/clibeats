@file:Suppress("ktlint:standard:function-naming", "ForbiddenImport")

package com.clibeats.presentation.layout

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteDefaults
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffold
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.imageLoader
import coil.request.ImageRequest
import com.clibeats.domain.model.PlaybackState
import com.clibeats.presentation.component.PlayerBar
import com.clibeats.presentation.component.TrackArtwork
import com.clibeats.presentation.navigation.MainTab
import com.clibeats.presentation.player.NowPlayingScreen
import com.clibeats.presentation.player.PlayerViewModel
import com.clibeats.presentation.theme.CliBeatsSurface
import com.clibeats.presentation.update.UpdateStatusBar
import com.clibeats.util.ARTWORK_FULL_PX
import com.clibeats.util.artworkUrlFor

@Suppress("FunctionNaming", "LongMethod", "LongParameterList")
@Composable
fun MainLayout(
    activeTab: MainTab = MainTab.HOME,
    onTabSelected: (MainTab) -> Unit = {},
    onQueueClick: () -> Unit = {},
    onViewPlaylist: (String) -> Unit = {},
    onOpenEqualizer: () -> Unit = {},
    /** True while the equalizer is on screen (it opens over the app, from Now Playing). */
    equalizerOpen: Boolean = false,
    openNowPlayingRequested: Boolean = false,
    onOpenNowPlayingHandled: () -> Unit = {},
    playerViewModel: PlayerViewModel = hiltViewModel(),
    content: @Composable () -> Unit = {},
) {
    var showNowPlaying by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(openNowPlayingRequested) {
        if (openNowPlayingRequested) {
            showNowPlaying = true
            onOpenNowPlayingHandled()
        }
    }
    // The equalizer was opened from Now Playing: closing it goes back there, not to the screen underneath.
    var backToNowPlaying by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(equalizerOpen) {
        if (!equalizerOpen && backToNowPlaying) {
            backToNowPlaying = false
            showNowPlaying = true
        }
    }

    val density = LocalDensity.current
    var contentBottom by remember { mutableStateOf(0f) }
    var rootBottom by remember { mutableStateOf(0f) }
    Box(modifier = Modifier.fillMaxSize().onGloballyPositioned { rootBottom = it.boundsInRoot().bottom }) {
        NavigationSuiteScaffold(
            navigationSuiteItems = {
                buildNavItems(
                    activeTab = activeTab,
                    onTabSelected = onTabSelected,
                )
            },
            navigationSuiteColors =
                NavigationSuiteDefaults.colors(
                    navigationRailContainerColor = CliBeatsSurface,
                    navigationDrawerContainerColor = CliBeatsSurface,
                    navigationBarContainerColor = CliBeatsSurface,
                ),
            containerColor = MaterialTheme.colorScheme.background,
        ) {
            Column(modifier = Modifier.fillMaxSize().statusBarsPadding()) {
                UpdateStatusBar()

                Box(
                    modifier =
                        Modifier
                            .weight(1f)
                            .onGloballyPositioned { contentBottom = it.boundsInRoot().bottom }
                            .fillMaxSize()
                            .background(MaterialTheme.colorScheme.background),
                ) {
                    content()
                }

                PlayerBarHost(
                    playerViewModel = playerViewModel,
                    onExpandClick = { showNowPlaying = true },
                    onQueueClick = onQueueClick,
                )
            }
        }

        AnimatedVisibility(
            visible = showNowPlaying,
            enter = slideInVertically(tween(NOW_PLAYING_ANIM_MS)) { it },
            exit = slideOutVertically(tween(NOW_PLAYING_ANIM_MS)) { it },
        ) {
            BackHandler { showNowPlaying = false }
            NowPlayingScreen(
                viewModel = playerViewModel,
                onClose = { showNowPlaying = false },
                onOpenQueue = {
                    showNowPlaying = false
                    onQueueClick()
                },
                onOpenEqualizer = {
                    backToNowPlaying = true
                    showNowPlaying = false
                    onOpenEqualizer()
                },
            )
        }
        FeedbackHost(
            player = playerViewModel,
            modifier =
                if (showNowPlaying) {
                    Modifier.align(androidx.compose.ui.Alignment.TopCenter).statusBarsPadding()
                } else {
                    val inset = with(density) { (rootBottom - contentBottom).coerceAtLeast(0f).toDp() }
                    Modifier.align(androidx.compose.ui.Alignment.BottomCenter).padding(bottom = inset)
                },
            atTop = showNowPlaying,
        ) { id ->
            showNowPlaying = false
            onViewPlaylist(id)
        }
    }
}

private const val NOW_PLAYING_ANIM_MS = 250

@Suppress("FunctionNaming")
@Composable
private fun PlayerBarHost(
    playerViewModel: PlayerViewModel,
    onExpandClick: () -> Unit,
    onQueueClick: () -> Unit,
) {
    val playbackState by playerViewModel.playbackMetadata.collectAsStateWithLifecycle()
    val positionState = playerViewModel.positionMs.collectAsStateWithLifecycle()
    val queueSize = playerViewModel.queue.collectAsStateWithLifecycle().value.size
    val context = LocalContext.current
    val artworkUrl = playbackState.currentTrack?.artworkUrl
    LaunchedEffect(artworkUrl) {
        val hiRes = artworkUrlFor(artworkUrl, ARTWORK_FULL_PX) ?: return@LaunchedEffect
        context.imageLoader.enqueue(ImageRequest.Builder(context).data(hiRes).build())
    }
    val trackDuration = playbackState.durationMs.takeIf { it > 0 } ?: playbackState.currentTrack?.durationMs ?: 0L
    PlayerBar(
        trackTitle = playbackState.currentTrack?.title ?: "Not playing",
        artist = playbackState.currentTrack?.artist ?: "",
        isPlaying = playbackState.showPause,
        positionMsProvider = { positionState.value },
        totalMs = trackDuration,
        artworkContent =
            playbackState.currentTrack?.artworkUrl?.let { url ->
                {
                    TrackArtwork(artworkUrl = url, size = 36)
                }
            },
        onPlayPauseClick = playerViewModel::onPlayPauseClick,
        onSkipNextClick = playerViewModel::onSkipNextClick,
        onSkipPreviousClick = playerViewModel::onSkipPreviousClick,
        onSwipeNextClick = playerViewModel::onSwipeNext,
        onSwipePreviousClick = playerViewModel::onSwipePrevious,
        onSeek = playerViewModel::seekTo,
        upNextCount = (queueSize - playbackState.currentIndex - 1).coerceAtLeast(0),
        onQueueClick = onQueueClick,
        onExpandClick = onExpandClick,
        source = playingFromLabel(playbackState),
    )
}

private fun NavigationSuiteScope.buildNavItems(
    activeTab: MainTab,
    onTabSelected: (MainTab) -> Unit,
) {
    MainTab.entries.forEach { tab ->
        item(
            selected = tab == activeTab,
            onClick = { onTabSelected(tab) },
            icon = {
                Icon(imageVector = tab.icon, contentDescription = null)
            },
            label = {
                Text(
                    text = tab.label,
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                    softWrap = false,
                )
            },
        )
    }
}

internal fun playingFromLabel(state: PlaybackState): String? =
    when {
        state.currentTrack == null -> null
        state.fromRadio -> "∞ Radio"
        else -> state.queueSource
    }
