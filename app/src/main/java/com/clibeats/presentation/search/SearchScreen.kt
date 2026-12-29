@file:Suppress(
    "ktlint:standard:function-naming",
    "ktlint:standard:multiline-expression-wrapping",
    "MagicNumber",
)

package com.clibeats.presentation.search

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Clear
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Smartphone
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.clibeats.domain.model.HomeItem
import com.clibeats.domain.model.Track
import com.clibeats.presentation.component.CliConfirmDialog
import com.clibeats.presentation.component.SongActionsSheet
import com.clibeats.presentation.component.SongTableRow
import com.clibeats.presentation.component.TrackActionsViewModel
import com.clibeats.presentation.component.TrackArtwork
import com.clibeats.presentation.component.TuiBlock
import com.clibeats.presentation.component.TuiTextField
import com.clibeats.presentation.home.FeedCard
import com.clibeats.presentation.home.OpenedCollection
import com.clibeats.presentation.home.OpenedCollectionView
import com.clibeats.presentation.home.keepSwipesInRow
import com.clibeats.presentation.theme.CliBeatsBackground
import com.clibeats.presentation.theme.CliBeatsDivider
import com.clibeats.presentation.theme.CliBeatsTextSecondary
import com.clibeats.presentation.theme.LocalAccentColor

@Suppress("FunctionNaming", "LongMethod", "CyclomaticComplexMethod")
@Composable
fun SearchScreen(
    focusRequested: Boolean = false,
    onFocusHandled: () -> Unit = {},
    viewModel: SearchViewModel = hiltViewModel(),
    toggleSourceRequested: Boolean = false,
    onToggleSourceHandled: () -> Unit = {},
) {
    LaunchedEffect(toggleSourceRequested) {
        if (toggleSourceRequested) onToggleSourceHandled()
    }
    val searchFocus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(focusRequested) {
        if (!focusRequested) return@LaunchedEffect
        repeat(SEARCH_FOCUS_FRAMES) {
            runCatching { searchFocus.requestFocus() }
            withFrameNanos { }
        }
        keyboard?.show()
        onFocusHandled()
    }
    val trackActions: TrackActionsViewModel = hiltViewModel()
    val downloadedIds by trackActions.downloadedTrackIds.collectAsStateWithLifecycle()
    val playingId by trackActions.playingTrackId.collectAsStateWithLifecycle()
    val query by viewModel.query.collectAsStateWithLifecycle()
    val state by viewModel.searchResults.collectAsStateWithLifecycle()
    var menuTrack by remember { mutableStateOf<Track?>(null) }
    val recentSearches by viewModel.recentSearches.collectAsStateWithLifecycle()
    val playlists by viewModel.playlistResults.collectAsStateWithLifecycle()
    val playlistsExpanded by viewModel.playlistsExpanded.collectAsStateWithLifecycle()
    val opened by viewModel.opened.collectAsStateWithLifecycle()
    val resultsListState = rememberLazyListState()
    val playlistRowState = rememberLazyListState()
    val focusManager = LocalFocusManager.current
    var confirmClearRecent by remember { mutableStateOf(false) }

    if (confirmClearRecent) {
        CliConfirmDialog(
            command = "clear --recent-searches",
            message = "Clear all recent searches?",
            confirmLabel = "Clear",
            onConfirm = viewModel::clearRecentSearches,
            onDismiss = { confirmClearRecent = false },
        )
    }

    opened?.let { collection ->
        OpenedSearchPlaylist(collection, viewModel, trackActions, playingId, downloadedIds)
        return
    }

    Column(
        modifier =
            Modifier
                .fillMaxSize()
                .background(CliBeatsBackground)
                .padding(12.dp),
    ) {
        TuiTextField(
            value = query,
            onValueChange = viewModel::onQueryChange,
            label = "Search",
            placeholder = "Search local library and online…",
            modifier = Modifier.semantics { contentDescription = "Search music" },
            focusRequester = searchFocus,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions =
                KeyboardActions(
                    onSearch = {
                        keyboard?.hide()
                        focusManager.clearFocus()
                    },
                ),
            trailingContent = {
                if (query.isNotEmpty()) {
                    IconButton(
                        onClick = {
                            viewModel.clearQuery()
                            focusManager.clearFocus()
                        },
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Clear,
                            contentDescription = "Clear search",
                            tint = CliBeatsTextSecondary,
                        )
                    }
                }
            },
        )

        Spacer(modifier = Modifier.height(10.dp))

        TuiBlock(title = "Search Results", modifier = Modifier.weight(1f)) {
            if (query.isBlank()) {
                if (recentSearches.isEmpty()) {
                    SearchIdleState()
                } else {
                    RecentSearchesList(
                        tracks = recentSearches,
                        downloadedIds = downloadedIds,
                        playingTrackId = playingId,
                        onTrackClick = { index -> viewModel.onPlayRecent(recentSearches, index) },
                        onClear = { confirmClearRecent = true },
                        onAddToQueue = { track ->
                            trackActions.swipeRight(track)
                            viewModel.rememberPick(track)
                        },
                        onFavorite = { track ->
                            trackActions.swipeLeft(track)
                            viewModel.rememberPick(track)
                        },
                        onMore = { menuTrack = it },
                    )
                }
                return@TuiBlock
            }
            when (val currentState = state) {
                is SearchUiState.Idle -> SearchIdleState()
                is SearchUiState.Loading ->
                    if (playlists.isNotEmpty()) {
                        SearchResultsList(
                            tracks = emptyList(),
                            playlists = playlists,
                            playlistsExpanded = playlistsExpanded,
                            onTogglePlaylists = viewModel::togglePlaylistsExpanded,
                            onPlaylistClick = viewModel::openPlaylist,
                            onlineLoading = true,
                            onlineError = null,
                            onRetryOnline = viewModel::retrySearch,
                            listState = resultsListState,
                            playlistRowState = playlistRowState,
                            downloadedIds = downloadedIds,
                            playingTrackId = playingId,
                            onTrackClick = {},
                            onAddToQueue = {},
                            onFavorite = {},
                            onMore = { menuTrack = it },
                        )
                    } else {
                        SearchLoadingState()
                    }
                is SearchUiState.Error ->
                    if (playlists.isNotEmpty()) {
                        SearchResultsList(
                            tracks = emptyList(),
                            playlists = playlists,
                            playlistsExpanded = playlistsExpanded,
                            onTogglePlaylists = viewModel::togglePlaylistsExpanded,
                            onPlaylistClick = viewModel::openPlaylist,
                            onlineLoading = false,
                            onlineError = currentState.message,
                            onRetryOnline = viewModel::retrySearch,
                            listState = resultsListState,
                            playlistRowState = playlistRowState,
                            downloadedIds = downloadedIds,
                            playingTrackId = playingId,
                            onTrackClick = {},
                            onAddToQueue = {},
                            onFavorite = {},
                            onMore = { menuTrack = it },
                        )
                    } else {
                        SearchErrorState(currentState.message, viewModel::retrySearch)
                    }
                is SearchUiState.Success ->
                    if (currentState.tracks.isEmpty() && playlists.isEmpty() && !currentState.onlineLoading) {
                        SearchNoResultsState()
                    } else {
                        SearchResultsList(
                            tracks = currentState.tracks,
                            playlists = playlists,
                            playlistsExpanded = playlistsExpanded,
                            onTogglePlaylists = viewModel::togglePlaylistsExpanded,
                            onPlaylistClick = viewModel::openPlaylist,
                            onlineLoading = currentState.onlineLoading,
                            onlineError = currentState.onlineError,
                            onRetryOnline = viewModel::retrySearch,
                            listState = resultsListState,
                            playlistRowState = playlistRowState,
                            downloadedIds = downloadedIds,
                            playingTrackId = playingId,
                            onTrackClick = { index -> viewModel.onPlay(currentState.tracks, index) },
                            onAddToQueue = { track ->
                                trackActions.swipeRight(track)
                                viewModel.rememberPick(track)
                            },
                            onFavorite = { track ->
                                trackActions.swipeLeft(track)
                                viewModel.rememberPick(track)
                            },
                            onMore = { menuTrack = it },
                        )
                    }
            }
        }
    }

    menuTrack?.let { track ->
        SongActionsSheet(track = track, onDismiss = { menuTrack = null }, onPicked = viewModel::rememberPick)
    }
}

@Suppress("FunctionNaming", "LongParameterList")
@Composable
private fun RecentSearchesList(
    tracks: List<Track>,
    downloadedIds: Set<String> = emptySet(),
    playingTrackId: String? = null,
    onTrackClick: (Int) -> Unit,
    onClear: () -> Unit,
    onAddToQueue: (Track) -> Unit,
    onFavorite: (Track) -> Unit,
    onMore: (Track) -> Unit,
) {
    val accent = LocalAccentColor.current
    LazyColumn(modifier = Modifier.fillMaxSize()) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(text = "> RECENT SEARCHES", style = MaterialTheme.typography.labelMedium, color = accent)
                Text(
                    text = "[ CLEAR ]",
                    style = MaterialTheme.typography.labelMedium,
                    color = CliBeatsTextSecondary,
                    modifier = Modifier.clickable(onClick = onClear).padding(8.dp),
                )
            }
        }
        itemsIndexed(
            items = tracks,
            key = { _, track -> "recent:${UnifiedSearchMerger.stableTrackKey(track)}" },
        ) { index, track ->
            SongTableRow(
                swipeTrack = track,
                trackTitle = track.title,
                artist = track.artist,
                duration = formatDuration(track.durationMs),
                isDownloaded = track.id in downloadedIds,
                isNowPlaying = track.id == playingTrackId,
                artworkContent = { TrackArtwork(artworkUrl = track.artworkUrl, size = 32) },
                onClick = { onTrackClick(index) },
                onSwipeRight = { onAddToQueue(track) },
                onSwipeLeft = { onFavorite(track) },
                onLongPress = { onMore(track) },
                actions = { TrackSourceIndicator(isLocal = track.providerId == UnifiedSearchMerger.LOCAL_PROVIDER_ID) },
            )
        }
    }
}

@Suppress("FunctionNaming")
@Composable
private fun SearchIdleState() {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = "> Type a query to search local & online tracks...",
            style = MaterialTheme.typography.bodyMedium,
            color = CliBeatsTextSecondary,
        )
    }
}

@Suppress("FunctionNaming")
@Composable
private fun SearchLoadingState() {
    val accent = LocalAccentColor.current
    Box(
        modifier =
            Modifier
                .fillMaxSize()
                .semantics { contentDescription = "Searching…" },
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            CircularProgressIndicator(
                color = accent,
                strokeWidth = 2.dp,
                modifier = Modifier.size(24.dp),
            )
            Spacer(modifier = Modifier.height(12.dp))
            Text(
                text = "Searching... [████░░░░]",
                style = MaterialTheme.typography.labelSmall,
                color = accent,
            )
        }
    }
}

@Suppress("FunctionNaming")
@Composable
private fun SearchErrorState(
    message: String,
    onRetry: () -> Unit,
) {
    Box(
        modifier =
            Modifier
                .fillMaxSize()
                .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = "$message · Retry",
            modifier = Modifier.clickable(onClick = onRetry).padding(16.dp),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error,
        )
    }
}

@Suppress("FunctionNaming")
@Composable
private fun SearchNoResultsState() {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = "> No playable tracks found.",
            style = MaterialTheme.typography.bodyMedium,
            color = CliBeatsTextSecondary,
        )
    }
}

@Suppress("FunctionNaming", "LongParameterList", "LongMethod")
@Composable
private fun SearchResultsList(
    tracks: List<Track>,
    playlists: List<HomeItem.Collection> = emptyList(),
    playlistsExpanded: Boolean = false,
    onTogglePlaylists: () -> Unit = {},
    onPlaylistClick: (HomeItem.Collection) -> Unit = {},
    onlineLoading: Boolean = false,
    onlineError: String? = null,
    onRetryOnline: () -> Unit = {},
    listState: LazyListState = rememberLazyListState(),
    playlistRowState: LazyListState = rememberLazyListState(),
    downloadedIds: Set<String> = emptySet(),
    playingTrackId: String? = null,
    onTrackClick: (Int) -> Unit,
    onAddToQueue: (Track) -> Unit,
    onFavorite: (Track) -> Unit,
    onMore: (Track) -> Unit,
) {
    val accent = LocalAccentColor.current
    LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
        if (playlists.isNotEmpty()) {
            item(key = "playlists") {
                CollapsiblePlaylistResults(
                    playlists = playlists,
                    expanded = playlistsExpanded,
                    onToggle = onTogglePlaylists,
                    onClick = onPlaylistClick,
                    rowState = playlistRowState,
                )
            }
        }
        if (tracks.isNotEmpty()) {
            item(key = "songs_header") {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = "> SONGS",
                        style = MaterialTheme.typography.labelMedium,
                        color = accent,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp),
                    )
                    HorizontalDivider(thickness = 1.dp, color = CliBeatsDivider)
                }
            }
        }
        itemsIndexed(
            items = tracks,
            key = { _, track -> UnifiedSearchMerger.stableTrackKey(track) },
        ) { index, track ->
            SongTableRow(
                swipeTrack = track,
                trackTitle = track.title,
                artist =
                    buildString {
                        append(track.artist)
                        if (track.album.isNotBlank()) append(" • ${track.album}")
                    },
                duration = formatDuration(track.durationMs),
                index = index + 1,
                isDownloaded = track.id in downloadedIds,
                isNowPlaying = track.id == playingTrackId,
                artworkContent = { TrackArtwork(artworkUrl = track.artworkUrl, size = 32) },
                onClick = { onTrackClick(index) },
                onSwipeRight = { onAddToQueue(track) },
                onSwipeLeft = { onFavorite(track) },
                onLongPress = { onMore(track) },
                actions = { TrackSourceIndicator(isLocal = track.providerId == UnifiedSearchMerger.LOCAL_PROVIDER_ID) },
            )
        }
        if (onlineLoading) {
            item(key = "online_loading_footer") {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 14.dp, horizontal = 8.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator(
                        color = accent,
                        strokeWidth = 1.5.dp,
                        modifier = Modifier.size(14.dp),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Loading online results…",
                        style = MaterialTheme.typography.labelSmall,
                        color = CliBeatsTextSecondary,
                    )
                }
            }
        } else if (onlineError != null) {
            item(key = "online_error_footer") {
                Box(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "Online results unavailable · Retry",
                        style = MaterialTheme.typography.labelSmall,
                        color = CliBeatsTextSecondary,
                        modifier = Modifier.clickable(onClick = onRetryOnline).padding(8.dp),
                    )
                }
            }
        }
    }
}

/** Non-interactive source badge at the rightmost edge of each search result row. */
@Suppress("FunctionNaming")
@Composable
private fun TrackSourceIndicator(isLocal: Boolean) {
    Icon(
        imageVector = if (isLocal) Icons.Outlined.Smartphone else Icons.Outlined.Language,
        contentDescription = if (isLocal) "Local song" else "Online song",
        tint = CliBeatsTextSecondary.copy(alpha = SOURCE_ICON_ALPHA),
        modifier = Modifier.padding(end = 2.dp).size(16.dp),
    )
}

/** Format duration milliseconds as "m:ss" or "h:mm:ss". */
internal fun formatDuration(durationMs: Long): String {
    if (durationMs <= 0L) return "–"
    val totalSec = durationMs / 1_000L
    val hours = totalSec / 3600
    val minutes = (totalSec % 3600) / 60
    val seconds = totalSec % 60
    return if (hours > 0) {
        "%d:%02d:%02d".format(hours, minutes, seconds)
    } else {
        "%d:%02d".format(minutes, seconds)
    }
}

/** Collapsible playlists header near the top of search results (collapsed by default per new query). */
@Suppress("FunctionNaming")
@Composable
private fun CollapsiblePlaylistResults(
    playlists: List<HomeItem.Collection>,
    expanded: Boolean,
    onToggle: () -> Unit,
    onClick: (HomeItem.Collection) -> Unit,
    rowState: LazyListState,
) {
    val accent = LocalAccentColor.current
    val rotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        label = "playlist-chevron",
    )
    Column(modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .clickable(
                        role = Role.Button,
                        onClickLabel = if (expanded) "Collapse playlists" else "Expand playlists",
                        onClick = onToggle,
                    )
                    .padding(horizontal = 4.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "> PLAYLISTS (${playlists.size})",
                style = MaterialTheme.typography.labelMedium,
                color = accent,
            )
            Icon(
                imageVector = Icons.Outlined.KeyboardArrowDown,
                contentDescription = if (expanded) "Collapse playlists" else "Expand playlists",
                tint = accent,
                modifier = Modifier.size(18.dp).graphicsLayer { rotationZ = rotation },
            )
        }
        AnimatedVisibility(
            visible = expanded,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut(),
        ) {
            LazyRow(
                state = rowState,
                modifier = Modifier.fillMaxWidth().keepSwipesInRow().padding(top = 6.dp, bottom = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(playlists, key = { it.browseId }) { item ->
                    FeedCard(
                        title = item.title,
                        subtitle = item.subtitle,
                        artworkUrl = item.artworkUrl,
                        round = false,
                        playing = false,
                        onClick = { onClick(item) },
                        onLongClick = null,
                    )
                }
            }
        }
        HorizontalDivider(thickness = 1.dp, color = CliBeatsDivider)
    }
}

@Suppress("FunctionNaming")
@Composable
private fun OpenedSearchPlaylist(
    collection: OpenedCollection,
    viewModel: SearchViewModel,
    trackActions: TrackActionsViewModel,
    playingId: String?,
    downloadedIds: Set<String>,
) {
    var menuTrack by remember { mutableStateOf<Track?>(null) }
    Box(modifier = Modifier.fillMaxSize().background(CliBeatsBackground)) {
        OpenedCollectionView(
            opened = collection,
            onBack = viewModel::closePlaylist,
            onPlay = viewModel::playCollection,
            onRetry = { viewModel.openPlaylist(collection.item) },
            onSave = viewModel::saveCollection,
            trackActions = trackActions,
            playingTrackId = playingId,
            downloadedIds = downloadedIds,
            onSongMenu = { menuTrack = it },
        )
    }
    menuTrack?.let { track -> SongActionsSheet(track = track, onDismiss = { menuTrack = null }) }
}

private const val SEARCH_FOCUS_FRAMES = 3
private const val SOURCE_ICON_ALPHA = 0.72f
