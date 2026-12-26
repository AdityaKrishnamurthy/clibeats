@file:Suppress("ktlint:standard:function-naming", "ForbiddenImport")

package com.clibeats

import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.clibeats.data.link.IncomingLinks
import com.clibeats.data.link.MusicLink
import com.clibeats.presentation.detail.AlbumDetailScreen
import com.clibeats.presentation.detail.ArtistDetailScreen
import com.clibeats.presentation.equalizer.EqualizerScreen
import com.clibeats.presentation.home.HomeScreen
import com.clibeats.presentation.importer.ImportScreen
import com.clibeats.presentation.layout.LocalTabSwipeLock
import com.clibeats.presentation.layout.MainLayout
import com.clibeats.presentation.library.LibraryScreen
import com.clibeats.presentation.link.LinkViewModel
import com.clibeats.presentation.navigation.AppRoute
import com.clibeats.presentation.navigation.AppRouter
import com.clibeats.presentation.navigation.LocalAppNavigator
import com.clibeats.presentation.navigation.MainTab
import com.clibeats.presentation.onboarding.OnboardingScreen
import com.clibeats.presentation.queue.QueueScreen
import com.clibeats.presentation.search.SearchScreen
import com.clibeats.presentation.settings.SettingsScreen
import com.clibeats.presentation.theme.CliBeatsTheme
import com.clibeats.presentation.theme.CliBeatsThemeMode
import com.clibeats.presentation.theme.ThemeViewModel
import com.clibeats.presentation.update.UpdatePrompt
import com.clibeats.presentation.update.UpdateViewModel
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import javax.inject.Inject
import kotlin.math.abs

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    @Inject lateinit var incomingLinks: IncomingLinks

    private var openNowPlayingRequested by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) handleIntent(intent)
        enableEdgeToEdge()
        setContent {
            val themeViewModel: ThemeViewModel = hiltViewModel()
            val themeState by themeViewModel.themeState.collectAsStateWithLifecycle()
            val onboardingDone by themeViewModel.onboardingDone.collectAsStateWithLifecycle()
            val isLight =
                themeState.mode.resolve(androidx.compose.foundation.isSystemInDarkTheme()) == CliBeatsThemeMode.LIGHT

            DisposableEffect(isLight) {
                val transparent = android.graphics.Color.TRANSPARENT
                val style =
                    if (isLight) {
                        SystemBarStyle.light(transparent, transparent)
                    } else {
                        SystemBarStyle.dark(transparent)
                    }
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
                onDispose {}
            }

            CliBeatsTheme(accent = themeState.accent.color, mode = themeState.mode, palette = themeState.palette) {
                when (onboardingDone) {
                    null -> Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background))
                    false -> OnboardingScreen(currentTheme = themeState.mode)
                    true ->
                        AppContent(
                            openNowPlayingRequested = openNowPlayingRequested,
                            onOpenNowPlayingHandled = { openNowPlayingRequested = false },
                        )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        if (intent?.getBooleanExtra(EXTRA_OPEN_NOW_PLAYING, false) == true) {
            openNowPlayingRequested = true
        }
        handleLink(intent)
    }

    private fun handleLink(intent: Intent?) {
        val text =
            when (intent?.action) {
                Intent.ACTION_VIEW -> intent.dataString
                Intent.ACTION_SEND -> intent.getStringExtra(Intent.EXTRA_TEXT)
                else -> null
            } ?: return
        val link = if (intent?.action == Intent.ACTION_VIEW) MusicLink.parse(text) else MusicLink.findIn(text)
        if (link != null) {
            incomingLinks.offer(link)
        } else {
            Toast.makeText(this, "CLIBeats opens songs, playlists and albums.", Toast.LENGTH_LONG).show()
        }
    }

    companion object {
        const val EXTRA_OPEN_NOW_PLAYING = "com.clibeats.extra.OPEN_NOW_PLAYING"
    }
}

@Suppress("FunctionNaming", "LongMethod", "CyclomaticComplexMethod")
@Composable
private fun AppContent(
    openNowPlayingRequested: Boolean = false,
    onOpenNowPlayingHandled: () -> Unit = {},
) {
    val router = remember { AppRouter() }
    val tabs = MainTab.entries
    val pagerState = rememberPagerState(initialPage = router.activeTab.ordinal) { tabs.size }
    val stateHolder = rememberSaveableStateHolder()
    val scope = rememberCoroutineScope()

    var focusSearch by remember { mutableStateOf(false) }
    // Double-tap can arrive while the pager is still sliding from Home; focus once Search settles.
    var pendingSearchFocus by remember { mutableStateOf(false) }
    var toggleSearchSource by remember { mutableStateOf(false) }
    var lastSearchTapAt by remember { mutableLongStateOf(0L) }
    var pendingSearchToggle by remember { mutableStateOf<Job?>(null) }
    var toggleHomeSource by remember { mutableStateOf(false) }
    var toggleLibraryMode by remember { mutableStateOf(false) }
    var settingsToList by remember { mutableStateOf(false) }

    // A tab tapped (or a route opened): the pager follows. While it's moving there, the pager settling on the page
    // it started from must not switch the tab back (that left you stuck on Search after tapping Library).
    var pagerTarget by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(router.activeTab) {
        // A pending single-tap source toggle must not fire after leaving Search.
        if (router.activeTab != MainTab.SEARCH) {
            pendingSearchToggle?.cancel()
            pendingSearchToggle = null
            pendingSearchFocus = false
        }
        val target = router.activeTab.ordinal
        if (pagerState.currentPage != target || pagerState.targetPage != target) {
            pagerTarget = target
            try {
                if (abs(target - pagerState.currentPage) == 1) {
                    pagerState.animateScrollToPage(target)
                } else {
                    pagerState.scrollToPage(target)
                }
            } finally {
                // A newer tab tap may have replaced the target; only clear our own.
                if (pagerTarget == target) pagerTarget = null
            }
        }
    }
    LaunchedEffect(pagerState.settledPage, pagerTarget) {
        if (pagerTarget != null) return@LaunchedEffect
        val settledTab = tabs[pagerState.settledPage]
        if (settledTab == MainTab.SEARCH && pendingSearchFocus) {
            pendingSearchFocus = false
            focusSearch = true
        }
        if (settledTab != router.activeTab && router.currentRoute != AppRoute.Queue) {
            router.selectTab(settledTab)
        }
    }

    val onTabSelected: (MainTab) -> Unit = { tab ->
        if (tab != MainTab.SEARCH) pendingSearchFocus = false
        val wasAtRoot = router.activeTab == tab && router.isAtTabRoot(tab)
        val reTapAtRoot = router.selectTab(tab)
        if (tab == MainTab.SEARCH) {
            val now = SystemClock.uptimeMillis()
            val doubleTap = now - lastSearchTapAt < DOUBLE_TAP_MS
            lastSearchTapAt = now
            pendingSearchToggle?.cancel()
            pendingSearchToggle = null
            when {
                doubleTap ->
                    if (pagerState.currentPage == MainTab.SEARCH.ordinal && !pagerState.isScrollInProgress) {
                        focusSearch = true
                    } else {
                        pendingSearchFocus = true
                    }
                wasAtRoot ->
                    pendingSearchToggle =
                        scope.launch {
                            delay(DOUBLE_TAP_MS)
                            toggleSearchSource = true
                        }
            }
        } else if (reTapAtRoot) {
            when (tab) {
                MainTab.HOME -> toggleHomeSource = true
                MainTab.LIBRARY -> toggleLibraryMode = true
                MainTab.SETTINGS -> settingsToList = true
                MainTab.SEARCH -> Unit
            }
        }
    }

    val linkViewModel: LinkViewModel = hiltViewModel()
    val showLinkImport by linkViewModel.showImport.collectAsStateWithLifecycle()
    val context = LocalContext.current
    LaunchedEffect(Unit) {
        linkViewModel.messages.collect { message ->
            val length = if (message.length > SHORT_MESSAGE) Toast.LENGTH_LONG else Toast.LENGTH_SHORT
            Toast.makeText(context, message, length).show()
        }
    }

    val updateViewModel: UpdateViewModel = hiltViewModel()
    LaunchedEffect(Unit) { updateViewModel.onAppStart() }
    UpdatePrompt(viewModel = updateViewModel)

    BackHandler(enabled = !showLinkImport && router.canGoBack) { router.popBack() }
    BackHandler(enabled = showLinkImport) { linkViewModel.closeImport() }

    var swipeLockedPages by remember { mutableStateOf(emptySet<Int>()) }

    fun lockSwipe(
        page: Int,
        locked: Boolean,
    ) {
        swipeLockedPages = if (locked) swipeLockedPages + page else swipeLockedPages - page
    }

    // After restoring a backup: offer to download again the songs that were downloaded there.
    val restoreDownloads: com.clibeats.presentation.settings.RestoreDownloadsViewModel = hiltViewModel()
    val toRedownload by restoreDownloads.pending.collectAsStateWithLifecycle()
    if (toRedownload.isNotEmpty()) {
        val songs = toRedownload
        com.clibeats.presentation.component.CliConfirmDialog(
            command = "restore --downloads",
            message =
                "Your backup had ${songs.size} downloaded ${if (songs.size == 1) "song" else "songs"}. " +
                    "Download ${if (songs.size == 1) "it" else "them"} again now? They'll show in Downloaded " +
                    "as they finish.",
            confirmLabel = "Download all",
            onConfirm = { restoreDownloads.downloadAll(songs) },
            onDismiss = restoreDownloads::dismiss,
        )
    }
    // A song swiped with "Add to playlist" (Settings → Gestures): the playlist picker.
    val gesturesViewModel: com.clibeats.presentation.settings.GesturesViewModel = hiltViewModel()
    val playlistPick by gesturesViewModel.playlistPick.collectAsStateWithLifecycle()
    playlistPick?.let { track ->
        com.clibeats.presentation.component.AddToPlaylistDialog(
            track = track,
            onDismiss = gesturesViewModel::playlistPicked,
        )
    }
    val gestures by gesturesViewModel.gestures.collectAsStateWithLifecycle()
    CompositionLocalProvider(
        LocalAppNavigator provides { next -> router.navigate(next) },
        com.clibeats.presentation.component.LocalGestureSettings provides gestures,
    ) {
        MainLayout(
            activeTab = router.activeTab,
            onTabSelected = onTabSelected,
            onQueueClick = {
                if (router.currentRoute == AppRoute.Queue) router.popBack() else router.navigate(AppRoute.Queue)
            },
            onOpenEqualizer = { router.navigate(AppRoute.Equalizer) },
            equalizerOpen = router.currentRoute == AppRoute.Equalizer,
            openNowPlayingRequested = openNowPlayingRequested,
            onOpenNowPlayingHandled = onOpenNowPlayingHandled,
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                HorizontalPager(
                    state = pagerState,
                    key = { tabs[it].route.key },
                    modifier = Modifier.fillMaxSize(),
                    // All four tabs stay loaded, so switching back (e.g. to a playlist open on Home) is instant
                    // instead of rebuilding the screen.
                    beyondViewportPageCount = tabs.size - 1,
                    userScrollEnabled = gestures.tabSwipe && pagerState.currentPage !in swipeLockedPages,
                ) { page ->
                    val tab = tabs[page]
                    val tabRoute = router.topRoute(tab)
                    val setLocked: (Boolean) -> Unit = remember(page) { { locked -> lockSwipe(page, locked) } }
                    CompositionLocalProvider(LocalTabSwipeLock provides setLocked) {
                        stateHolder.SaveableStateProvider(tabRoute.key) {
                            when (tabRoute) {
                                AppRoute.Home ->
                                    HomeScreen(
                                        toggleSourceRequested = toggleHomeSource,
                                        onToggleSourceHandled = { toggleHomeSource = false },
                                    )
                                AppRoute.Search ->
                                    SearchScreen(
                                        focusRequested = focusSearch,
                                        onFocusHandled = { focusSearch = false },
                                        toggleSourceRequested = toggleSearchSource,
                                        onToggleSourceHandled = { toggleSearchSource = false },
                                    )
                                AppRoute.Library ->
                                    LibraryScreen(
                                        toggleModeRequested = toggleLibraryMode,
                                        onToggleModeHandled = { toggleLibraryMode = false },
                                    )
                                AppRoute.Settings ->
                                    SettingsScreen(
                                        isActive = pagerState.currentPage == page,
                                        backToListRequested = settingsToList,
                                        onBackToListHandled = { settingsToList = false },
                                    )
                                is AppRoute.ArtistDetail ->
                                    ArtistDetailScreen(route = tabRoute, onBack = { router.popBack() })
                                is AppRoute.AlbumDetail ->
                                    AlbumDetailScreen(route = tabRoute, onBack = { router.popBack() })
                                AppRoute.Queue, AppRoute.Equalizer -> Unit
                            }
                        }
                    }
                }
                if (router.currentRoute == AppRoute.Queue) {
                    Box(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                        QueueScreen(onClose = { router.popBack() })
                    }
                }
                if (router.currentRoute == AppRoute.Equalizer) {
                    Box(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                        EqualizerScreen(onClose = { router.popBack() })
                    }
                }
                if (showLinkImport) {
                    Box(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                        ImportScreen(onClose = linkViewModel::closeImport)
                    }
                }
            }
        }
    }
}

private const val DOUBLE_TAP_MS = 300L
private const val SHORT_MESSAGE = 40
