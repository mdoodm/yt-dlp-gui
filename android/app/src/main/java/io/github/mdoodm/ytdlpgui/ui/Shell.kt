package io.github.mdoodm.ytdlpgui.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import io.github.mdoodm.ytdlpgui.Downloads
import io.github.mdoodm.ytdlpgui.FullscreenPlayer
import io.github.mdoodm.ytdlpgui.History
import io.github.mdoodm.ytdlpgui.HistoryEntry
import io.github.mdoodm.ytdlpgui.Item
import io.github.mdoodm.ytdlpgui.MainActivity
import io.github.mdoodm.ytdlpgui.MediaKind
import io.github.mdoodm.ytdlpgui.MiniPlayer
import io.github.mdoodm.ytdlpgui.PipPlayer
import io.github.mdoodm.ytdlpgui.Playback
import io.github.mdoodm.ytdlpgui.PlayWhenDone
import android.os.SystemClock
import io.github.mdoodm.ytdlpgui.PlayerScreen
import io.github.mdoodm.ytdlpgui.State as DownloadState
import io.github.mdoodm.ytdlpgui.UpdateState
import io.github.mdoodm.ytdlpgui.Updater
import io.github.mdoodm.ytdlpgui.ui.screens.DownloadsScreen
import io.github.mdoodm.ytdlpgui.ui.screens.HistoryScreen
import io.github.mdoodm.ytdlpgui.ui.screens.SettingsScreen
import io.github.mdoodm.ytdlpgui.ui.screens.settings.SettingsSection
import kotlin.coroutines.cancellation.CancellationException

/*
 * App shell.
 *
 * Layers, bottom to top:
 * 1. Scaffold: top app bar (wordmark on the Queue, plain title elsewhere) with the update banner under it on the
 *    Queue and Settings; the tabs in a NavHost; bottomBar = mini-player directly above the navigation bar;
 *    snackbars (FeedbackHost) float above the bottom bar.
 * 2. The full player, over everything while open. Not a navigation destination: back (predictive) shrinks it
 *    towards the mini-player and collapses it on release.
 * 3. Picture-in-picture: only the video.
 *
 * Navigation: navigation-compose with Queue as the start destination. Tabs navigate with
 * popUpTo(start) { saveState } + restoreState, so the back stack is at most [Queue, other tab]: back from History or
 * Settings returns to the Queue (and the system previews it), back from the Queue leaves the app, and each tab keeps
 * its saved state (typed text, scroll position) across tab switches, rotation and process death.
 *
 * The screens talk back only through callbacks: `onPlay`, `onOpenCookies` (see [ShellActions.openCookies]) and `onBack`.
 */

/**
 * The bars and cut-outs, without the keyboard (safeDrawing includes the IME, which the bars must not grow by).
 * Also keeps the player's controls clear of them.
 */
internal val Bars: WindowInsets @Composable get() = WindowInsets.systemBars.union(WindowInsets.displayCutout)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun Root(shared: MutableState<String?>, inPip: State<Boolean>) = ProvideFeedback {
    val feedback = rememberNotifier()
    val activity = LocalContext.current as MainActivity
    val nav = rememberNavController()
    val entry by nav.currentBackStackEntryAsState()
    val tab = Tab.of(entry?.destination?.route)

    var playerOpen by rememberSaveable { mutableStateOf(false) }
    var fullscreen by rememberSaveable { mutableStateOf(false) }
    var backProgress by remember { mutableFloatStateOf(0f) }

    val items by Downloads.items.collectAsState()
    val now by Playback.now.collectAsState()
    val controller by Playback.controller.collectAsState()
    val status by Updater.status.collectAsState()
    val active = items.count { it.state == DownloadState.RUNNING || it.state == DownloadState.QUEUED }

    val playerShown = playerOpen && now.loaded && !inPip.value
    val showFull = playerShown && fullscreen && now.video
    LaunchedEffect(showFull) { activity.setFullscreen(showFull) }
    // Playback stopped (Close, swipe, end of a cleared queue): drop the full player. Wait for the controller first,
    // so a restored "player open" survives until it reconnects.
    LaunchedEffect(controller, now.loaded) { if (controller != null && !now.loaded) { playerOpen = false; fullscreen = false } }
    // A link shared in: show the Queue, which adds it.
    LaunchedEffect(shared.value) { if (shared.value != null) { nav.goTo(Tab.Queue); playerOpen = false; fullscreen = false } }
    // A Settings sub-screen asked for by another tab (the Queue's "Import cookies"). Held until Settings opens it, then
    // cleared, so opening Settings from the tab later shows the top level.
    val settingsRequest = remember { mutableStateOf<SettingsSection?>(null) }

    val actions = remember(nav, activity, feedback) { ShellActions(nav, activity, feedback, settingsRequest) { playerOpen = true } }
    // "Play when it's done": a finished download or a tapped "Ready to play" notification. Taken only while resumed,
    // so playback (and its service) is only ever started from the screen in front.
    val pendingPlay by PlayWhenDone.pending.collectAsState()
    LifecycleResumeEffect(pendingPlay, actions) {
        // A request that waited (the screen paused just as the download finished) doesn't start playback by itself
        // much later: it offers Play instead.
        PlayWhenDone.take()?.let { r ->
            if (PlayWhenDone.fresh(r.at, SystemClock.elapsedRealtime())) actions.playHistory(r.historyId) else actions.offerPlay(r.historyId)
        }
        onPauseOrDispose { }
    }
    val scroll = TopAppBarDefaults.enterAlwaysScrollBehavior()
    // Each tab starts with the app bar shown.
    LaunchedEffect(tab) { scroll.state.heightOffset = 0f; scroll.state.contentOffset = 0f }

    Box(Modifier.fillMaxSize().background(Palette.Ground)) {
        Scaffold(
            modifier = Modifier.nestedScroll(scroll.nestedScrollConnection)
                // Hidden from TalkBack while the full player or picture-in-picture covers it.
                .then(if (playerShown || inPip.value) Modifier.clearAndSetSemantics { } else Modifier),
            containerColor = Palette.Ground,
            contentWindowInsets = WindowInsets.safeDrawing,
            snackbarHost = { if (!playerShown) FeedbackHost() },
            topBar = {
                Column(Modifier.background(Palette.Ground)) {
                    TopAppBar(
                        title = {
                            if (tab.showsWordmark) Wordmark(active > 0)
                            else Text(tab.title, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { heading() })
                        },
                        windowInsets = Bars.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top),
                        colors = TopAppBarDefaults.topAppBarColors(containerColor = Palette.Ground, scrolledContainerColor = Palette.Raised,
                            titleContentColor = Palette.Ink),
                        scrollBehavior = scroll,
                    )
                    if (tab.showsUpdateBanner) UpdateBannerSlot(status)
                }
            },
            bottomBar = {
                // Part of bottomBar, so Scaffold adds its height to the content padding and snackbars sit above it.
                Column {
                    MiniPlayer(onOpen = { playerOpen = true })
                    NavBar(tab, active) { nav.goTo(it) }
                }
            },
        ) { padding ->
            val pad = rememberUpdatedState(padding)
            // The graph lambda must not capture values that change (padding does), or NavHost rebuilds the graph.
            NavHost(
                nav, startDestination = Tab.Start.route, modifier = Modifier.fillMaxSize(),
                enterTransition = { fadeIn(tween(FADE_MS)) }, exitTransition = { fadeOut(tween(FADE_MS)) },
                popEnterTransition = { fadeIn(tween(FADE_MS)) }, popExitTransition = { fadeOut(tween(FADE_MS)) },
            ) {
                composable(Tab.Queue.route) {
                    TabPane(pad.value) { p -> DownloadsScreen(p, shared, onPlay = actions::playItem, onOpenCookies = actions::openCookies) }
                }
                composable(Tab.History.route) {
                    TabPane(pad.value) { p -> HistoryScreen(p, onPlay = actions::play, onBack = actions::backToQueue) }
                }
                composable(Tab.Settings.route) {
                    TabPane(pad.value) { p ->
                        SettingsScreen(p, openSection = settingsRequest.value,
                            onSectionOpened = { settingsRequest.value = null },
                            onSectionChanged = { scroll.state.heightOffset = 0f; scroll.state.contentOffset = 0f })
                    }
                }
            }
        }

        if (playerShown) {
            if (showFull) {
                BackHandler { fullscreen = false }
                FullscreenPlayer { fullscreen = false }
            } else {
                // Composed only while open, so it is registered after NavHost's handler and wins.
                PredictiveBackHandler { events ->
                    try {
                        events.collect { backProgress = it.progress }
                        playerOpen = false
                    } catch (e: CancellationException) {
                        throw e   // gesture cancelled: stay open
                    } finally {
                        backProgress = 0f
                    }
                }
                Box(Modifier.fillMaxSize().graphicsLayer {
                    val p = backProgress
                    transformOrigin = TransformOrigin(0.5f, 1f)   // shrink towards the mini-player
                    scaleX = CollapseMotion.scale(p); scaleY = CollapseMotion.scale(p)
                    translationY = CollapseMotion.drop(p) * size.height
                    shape = RoundedCornerShape(28.dp * p)
                    clip = p > 0f
                }) {
                    PlayerScreen(
                        onCollapse = { playerOpen = false },
                        onPip = { if (!activity.enterPip()) feedback.message("Picture-in-picture is off for this app in system settings.") },
                        onFullscreen = { fullscreen = true },
                        onMessage = { feedback.message(it) },
                    )
                    FeedbackHost(Modifier.align(Alignment.BottomCenter).windowInsetsPadding(Bars))
                }
            }
        }

        if (inPip.value) Box(Modifier.fillMaxSize().background(Palette.Ground)) { PipPlayer() }
    }
}

private const val FADE_MS = 200

/** Tabs: back stack at most [Queue, tab], each tab's state saved when left and restored when shown again. */
private fun NavHostController.goTo(t: Tab) {
    if (currentDestination?.route == t.route) return
    navigate(t.route) {
        popUpTo(graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}

/** The callbacks handed to the screens. One stable object, so the NavHost graph never has to be rebuilt. */
private class ShellActions(
    private val nav: NavHostController,
    private val activity: MainActivity,
    private val feedback: Notifier,
    private val settingsRequest: MutableState<SettingsSection?>,
    private val openPlayer: () -> Unit,
) {
    /** Video opens the full player; audio keeps playing in the mini-player so the list stays usable. */
    fun play(e: HistoryEntry) = Playback.play(activity, e, onError = { feedback.message(it) }) { if (MediaKind.isVideo(e.name)) openPlayer() }

    /** A Done row on the Queue: play its file through its history entry. */
    fun playItem(item: Item) {
        val e = History.entries.value.firstOrNull { it.uri == item.savedUri }
        if (e != null) play(e) else feedback.message("That download isn't in History any more.")
    }

    /** A history entry by id ("Play when it's done"); it may have been removed since. */
    fun playHistory(id: Long) {
        val e = PlayWhenDone.find(id, History.entries.value)
        if (e != null) play(e) else feedback.message("That download isn't in History any more.")
    }

    /** A late "Play when it's done": a snackbar with Play rather than starting playback unasked. */
    fun offerPlay(id: Long) {
        val e = PlayWhenDone.find(id, History.entries.value) ?: return
        feedback.message(PlayWhenDone.notificationText(e), "Play", long = true) { play(e) }
    }

    /** The Queue's "Import cookies": Settings, straight to its Cookies sub-screen. Back returns to the top level, then the Queue. */
    fun openCookies() {
        settingsRequest.value = SettingsSection.Cookies
        nav.goTo(Tab.Settings)
    }

    fun backToQueue() = nav.goTo(Tab.Queue)
}

/**
 * A tab's content area. The shell applies the start and end insets (landscape cut-outs and 3-button navigation)
 * itself, so screens only get top and bottom padding and cannot draw under the side bars.
 */
@Composable
private fun TabPane(padding: PaddingValues, content: @Composable (PaddingValues) -> Unit) {
    val dir = LocalLayoutDirection.current
    Box(Modifier.fillMaxSize()
        .padding(start = padding.calculateStartPadding(dir), end = padding.calculateEndPadding(dir))
        .consumeWindowInsets(padding)
        .imePadding()) {
        content(PaddingValues(top = padding.calculateTopPadding(), bottom = padding.calculateBottomPadding()))
    }
}

/** Material "file download" and "history" glyphs (material-icons-core has neither). */
private val DownloadIcon: ImageVector by lazy { pathIcon("Download", "M19,9h-4V3H9v6H5l7,7 7,-7zM5,18v2h14v-2H5z") }
private val HistoryIcon: ImageVector by lazy {
    pathIcon("History", "M13,3c-4.97,0 -9,4.03 -9,9H1l3.89,3.89 0.07,0.14L9,12H6c0,-3.87 3.13,-7 7,-7s7,3.13 7,7 -3.13,7 -7,7c-1.93,0 -3.68,-0.79 -4.94,-2.06l-1.42,1.42C8.27,19.99 10.51,21 13,21c4.97,0 9,-4.03 9,-9s-4.03,-9 -9,-9zM12,8v5l4.28,2.54 0.72,-1.21 -3.5,-2.08V8H12z")
}

/** A 24 dp icon from one SVG path, for glyphs the icon library lacks. */
internal fun pathIcon(name: String, path: String): ImageVector =
    ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).addPath(addPathNodes(path), fill = SolidColor(Color.Black)).build()

/** Queue, History, Settings. The Queue icon carries the active count; TalkBack reads "Queue, 2 active". */
@Composable
private fun NavBar(current: Tab, active: Int, onSelect: (Tab) -> Unit) {
    NavigationBar(containerColor = Palette.Raised, tonalElevation = 0.dp, windowInsets = Bars.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)) {
        Tab.entries.forEach { t ->
            val selected = current == t
            NavigationBarItem(
                selected = selected, onClick = { onSelect(t) },
                icon = {
                    val icon = when (t) {
                        Tab.Queue -> DownloadIcon
                        Tab.History -> HistoryIcon
                        Tab.Settings -> if (selected) Icons.Filled.Settings else Icons.Outlined.Settings
                    }
                    if (t == Tab.Queue && active > 0) {
                        BadgedBox(badge = {
                            Badge(containerColor = Palette.Signal, contentColor = Palette.Ground) {
                                Text("$active", modifier = Modifier.clearAndSetSemantics { })
                            }
                        }) { Icon(icon, null) }
                    } else Icon(icon, null)
                },
                label = {
                    Text(t.label, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = if (t == Tab.Queue && active > 0) Modifier.semantics { contentDescription = "Queue, $active active" } else Modifier)
                },
                colors = NavigationBarItemDefaults.colors(
                    selectedIconColor = Palette.Ink, selectedTextColor = Palette.Ink, indicatorColor = Palette.SelectedFill,
                    unselectedIconColor = Palette.Ink2, unselectedTextColor = Palette.Ink2,
                ),
            )
        }
    }
}

/** "YT-DLP GUI" in Plex Mono with a cursor: blinks Done green while something downloads, rests dim otherwise. */
@Composable
private fun Wordmark(busy: Boolean) {
    val still = animationsOff()
    var on by remember { mutableStateOf(true) }
    LaunchedEffect(busy, still) {
        on = true
        if (busy && !still) while (true) { kotlinx.coroutines.delay(530); on = !on }
    }
    Row(Modifier.semantics(mergeDescendants = true) { heading(); contentDescription = "YT-DLP GUI, Queue" }, verticalAlignment = Alignment.CenterVertically) {
        Text("YT-DLP GUI", style = MaterialTheme.appType.version.copy(fontSize = 18.sp, lineHeight = 24.sp, fontWeight = FontWeight.Medium),
            color = Palette.Signal, maxLines = 1, softWrap = false, modifier = Modifier.clearAndSetSemantics { })
        Box(Modifier.padding(start = 2.dp).size(width = 8.dp, height = 16.dp)
            .background(if (!busy) Palette.Ink2 else if (on || still) Palette.Done else Color.Transparent))
    }
}

/**
 * The update banner under the app bar (Queue and Settings only), from [Updater.status]. Signal edge for news,
 * Fail edge for a failure; an up-to-date result never shows here.
 */
@Composable
private fun UpdateBannerSlot(s: UpdateState) {
    val b = updateBanner(s) ?: return
    val ctx = LocalContext.current
    val feedback = rememberNotifier()
    Panel(Modifier.windowInsetsPadding(Bars.only(WindowInsetsSides.Horizontal)).padding(horizontal = Space.Screen).padding(bottom = Space.S),
        accent = if (b.failed) Status.Fail.edge else Status.Running.edge) {
        Text(b.message, style = MaterialTheme.typography.bodyMedium, color = Palette.Ink)
        b.percent?.let { pct ->
            Row(Modifier.fillMaxWidth().padding(top = Space.S), verticalAlignment = Alignment.CenterVertically) {
                LinearProgressIndicator(progress = { pct / 100f }, modifier = Modifier.weight(1f), color = Palette.Signal, trackColor = Palette.Rule)
                Text("$pct%", style = MaterialTheme.appType.tabular, color = Palette.Ink2, modifier = Modifier.padding(start = Space.M))
            }
        }
        if (b.action != null || b.dismissible) Actions(Modifier.padding(top = Space.XS), spacing = Space.L) {
            when (b.action) {
                UpdateBanner.Action.Download -> (s as? UpdateState.Available)?.let { a -> KeyButton(b.action.label, { Updater.download(ctx, a.rel) }) }
                UpdateBanner.Action.Install -> (s as? UpdateState.Ready)?.let { r ->
                    KeyButton(b.action.label, {
                        if (Updater.canInstall(ctx)) Updater.install(ctx, r.file)
                        else feedback.message("Allow installs from YT-DLP GUI to update.", "Allow") { ctx.startActivity(Updater.allowInstallsIntent(ctx)) }
                    })
                }
                UpdateBanner.Action.Retry -> OutlineKey(b.action.label, { Updater.check(ctx, manual = true) })
                null -> Unit
            }
            if (b.dismissible) TextKey("Dismiss", { Updater.dismiss() }, role = KeyRole.Neutral)
        }
    }
}
