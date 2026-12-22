package io.github.mdoodm.ytdlpgui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.SystemClock
import android.view.ViewGroup
import android.view.accessibility.AccessibilityManager
import androidx.annotation.OptIn
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import io.github.mdoodm.ytdlpgui.ui.Actions
import io.github.mdoodm.ytdlpgui.ui.Bars
import io.github.mdoodm.ytdlpgui.ui.IconKey
import io.github.mdoodm.ytdlpgui.ui.MenuAction
import io.github.mdoodm.ytdlpgui.ui.OptionChip
import io.github.mdoodm.ytdlpgui.ui.OverflowMenu
import io.github.mdoodm.ytdlpgui.ui.Palette
import io.github.mdoodm.ytdlpgui.ui.Space
import io.github.mdoodm.ytdlpgui.ui.appType
import io.github.mdoodm.ytdlpgui.ui.keepScreenOn
import io.github.mdoodm.ytdlpgui.ui.pathIcon
import io.github.mdoodm.ytdlpgui.ui.screens.settings.largeFont
import io.github.mdoodm.ytdlpgui.ui.openFile
import io.github.mdoodm.ytdlpgui.ui.shareFile
import io.github.mdoodm.ytdlpgui.ui.thumbBitmap
import kotlinx.coroutines.delay

/** Material "picture in picture" and "fullscreen" glyphs; the app ships no drawables for them. */
private val PipIcon: ImageVector by lazy {
    pathIcon("Pip", "M19,11h-8v6h8v-6zM23,19L23,4.98C23,3.88 22.1,3 21,3L3,3c-1.1,0 -2,0.88 -2,1.98L1,19c0,1.1 0.9,2 2,2h18c1.1,0 2,-0.9 2,-2zM21,19.02L3,19.02L3,4.97h18v14.05z")
}
private val FullscreenIcon: ImageVector by lazy {
    pathIcon("Fullscreen", "M7,14H5v5h5v-2H7v-3zM5,10h2V7h3V5H5v5zM17,17h-3v2h5v-5h-2v3zM14,5v2h3v3h2V5h-5z")
}

/** Current position of [player], polled while the composable is on screen. */
@Composable
private fun rememberPosition(player: Player?, everyMs: Long = 500): Long {
    val pos by produceState(player?.currentPosition ?: 0L, player) {
        while (player != null) { value = player.currentPosition; delay(everyMs) }
    }
    return pos
}

/**
 * Video from the player at its original aspect ratio, with subtitles drawn by Media3. Detaching it never pauses
 * playback; audio carries on. The screen stays awake only while [playing].
 */
@OptIn(UnstableApi::class)
@Composable
fun VideoSurface(player: Player?, playing: Boolean, modifier: Modifier = Modifier) {
    AndroidView(
        factory = { ctx ->
            PlayerView(ctx).apply {
                layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                useController = false
                resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                setShutterBackgroundColor(android.graphics.Color.BLACK)
                setKeepContentOnPlayerReset(true)
            }
        },
        update = { it.player = player; it.keepScreenOn = keepScreenOn(video = true, playing = playing) },
        onRelease = { it.player = null; it.keepScreenOn = false },
        modifier = modifier.background(Palette.Ground),
    )
}

/** Embedded cover art if the file has one, else the download's thumbnail, else a note symbol. */
@Composable
private fun Artwork(now: NowPlaying, modifier: Modifier = Modifier, iconSize: Dp = 56.dp) {
    val embedded: Bitmap? = remember(now.artwork) { now.artwork?.let { runCatching { BitmapFactory.decodeByteArray(it, 0, it.size) }.getOrNull() } }
    val bmp = embedded ?: thumbBitmap(now.thumb)
    Box(modifier.background(Palette.Raised2), contentAlignment = Alignment.Center) {
        if (bmp != null) Image(bmp.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Icon(painterResource(R.drawable.ic_music), null, Modifier.size(iconSize), tint = Palette.Ink2)
    }
}

/** 48 dp icon button for a drawable glyph. [label] is what TalkBack says. */
@Composable
private fun PlayerIcon(icon: Int, label: String, onClick: () -> Unit, enabled: Boolean = true, tint: Color = Palette.Ink) =
    IconButton(onClick, Modifier.size(Space.Touch), enabled = enabled,
        colors = IconButtonDefaults.iconButtonColors(contentColor = tint, disabledContentColor = Palette.Ink2.copy(alpha = 0.5f))) {
        Icon(painterResource(icon), contentDescription = label)
    }

/** ±10 s skip: a round 48 dp key with the amount in the readout face. */
@Composable
private fun SkipKey(text: String, label: String, onClick: () -> Unit) =
    Box(Modifier.size(Space.Touch).clip(CircleShape).clickable(role = Role.Button, onClick = onClick)
        .semantics { contentDescription = label }, contentAlignment = Alignment.Center) {
        Text(text, style = MaterialTheme.appType.readout, color = Palette.Ink, modifier = Modifier.clearAndSetSemantics { })
    }

/** The primary transport key: a Signal disc, 56 dp in the full player (never under 48 dp). */
@Composable
private fun PlayKey(playing: Boolean, size: Dp = 56.dp) =
    Box(Modifier.size(size.coerceAtLeast(Space.Touch)).clip(CircleShape).background(Palette.Signal)
        .clickable(role = Role.Button) { Playback.togglePlay() }
        .semantics { contentDescription = if (playing) "Pause" else "Play" },
        contentAlignment = Alignment.Center) {
        Icon(painterResource(if (playing) R.drawable.ic_pause else R.drawable.ic_play), null, Modifier.size(size / 2), tint = Palette.Ground)
    }

/** Seek bar with elapsed and total time in [timeStyle]. Dragging only seeks when released. */
@Composable
private fun SeekBar(player: Player?, durationMs: Long, modifier: Modifier = Modifier, timeStyle: TextStyle = MaterialTheme.appType.readout) {
    val pos = rememberPosition(player)
    var drag by remember { mutableStateOf<Float?>(null) }
    val dur = durationMs.coerceAtLeast(0)
    val frac = drag ?: if (dur > 0) (pos.toFloat() / dur).coerceIn(0f, 1f) else 0f
    Column(modifier) {
        Slider(
            value = frac, onValueChange = { drag = it }, enabled = dur > 0,
            onValueChangeFinished = { drag?.let { player?.seekTo((it * dur).toLong()) }; drag = null },
            colors = SliderDefaults.colors(thumbColor = Palette.Signal, activeTrackColor = Palette.Signal, inactiveTrackColor = Palette.Line,
                activeTickColor = Color.Transparent, inactiveTickColor = Color.Transparent),
            modifier = Modifier.fillMaxWidth().semantics {
                contentDescription = "Position"
                stateDescription = "${TimeFmt.clock(pos)} of ${TimeFmt.clock(durationMs)}"
            },
        )
        // The slider already says where playback is, so TalkBack skips these.
        Row(Modifier.fillMaxWidth().clearAndSetSemantics { }) {
            Text(TimeFmt.clock(drag?.let { (it * dur).toLong() } ?: pos), style = timeStyle, color = Palette.Ink2)
            Spacer(Modifier.weight(1f))
            Text(TimeFmt.clock(durationMs), style = timeStyle, color = Palette.Ink2)
        }
    }
}

/** ⟲10 · ⏮ · ⏯ · ⏭ · 10⟳, as in the review's wireframe. */
@Composable
private fun TransportRow(now: NowPlaying, player: Player?, modifier: Modifier = Modifier, arrangement: Arrangement.Horizontal = Arrangement.SpaceEvenly) {
    Row(modifier, horizontalArrangement = arrangement, verticalAlignment = Alignment.CenterVertically) {
        SkipKey("-10", "Back 10 seconds") { player?.seekBack() }
        PlayerIcon(R.drawable.ic_skip_previous, "Previous", { player?.seekToPrevious() })
        PlayKey(now.playing)
        PlayerIcon(R.drawable.ic_skip_next, "Next", { player?.seekToNextMediaItem() }, enabled = now.hasNext)
        SkipKey("+10", "Forward 10 seconds") { player?.seekForward() }
    }
}

/** Speed as one chip that opens a menu, instead of seven chips. */
@Composable
private fun SpeedChip(speed: Float) {
    var open by remember { mutableStateOf(false) }
    Box {
        OptionChip(TimeFmt.speed(speed), selected = speed != 1f, onClick = { open = true }, mono = true,
            modifier = Modifier.semantics { contentDescription = "Playback speed, ${TimeFmt.speed(speed)}" })
        DropdownMenu(open, { open = false }, shape = MaterialTheme.shapes.medium, containerColor = Palette.Raised2) {
            TimeFmt.SPEEDS.forEach { s ->
                DropdownMenuItem(
                    text = { Text(TimeFmt.speed(s), style = MaterialTheme.appType.tabular) },
                    onClick = { open = false; Playback.setSpeed(s) },
                    leadingIcon = { if (s == speed) Icon(Icons.Filled.Check, contentDescription = "Current") else Spacer(Modifier.size(24.dp)) },
                    colors = MenuDefaults.itemColors(textColor = Palette.Ink, leadingIconColor = Palette.Signal),
                )
            }
        }
    }
}

/**
 * The sleep timer as one chip that opens a menu. While a set time runs, the chip counts down ("Sleep 24:13"),
 * updated while it is on screen; the timer itself runs in [PlaybackService].
 */
@Composable
private fun SleepChip() {
    val sleep by PlaybackService.sleep.collectAsState()
    val now by produceState(SystemClock.elapsedRealtime(), sleep) {
        while (sleep is Sleep.At) { value = SystemClock.elapsedRealtime(); delay(250) }
    }
    var open by remember { mutableStateOf(false) }
    val current = SleepTimer.choice(sleep)
    Box {
        OptionChip(SleepTimer.label(sleep, now), selected = sleep != Sleep.Off, onClick = { open = true }, mono = sleep is Sleep.At,
            modifier = Modifier.semantics { contentDescription = SleepTimer.spoken(sleep, now) })
        DropdownMenu(open, { open = false }, shape = MaterialTheme.shapes.medium, containerColor = Palette.Raised2) {
            SleepChoice.entries.forEach { c ->
                DropdownMenuItem(
                    text = { Text(c.label) },
                    onClick = { open = false; Playback.setSleep(c) },
                    leadingIcon = { if (c == current) Icon(Icons.Filled.Check, contentDescription = "Current") else Spacer(Modifier.size(24.dp)) },
                    colors = MenuDefaults.itemColors(textColor = Palette.Ink, leadingIconColor = Palette.Signal),
                )
            }
        }
    }
}

/** "youtube.com · 720p · 412 MB" for the item playing, from its history entry. */
private fun metaLine(now: NowPlaying, e: HistoryEntry?): String = listOfNotNull(
    e?.url?.let { runCatching { Uri.parse(it).host?.removePrefix("www.") }.getOrNull() }?.takeIf { it.isNotBlank() },
    if (now.video && now.videoHeight > 0) "${minOf(now.videoWidth, now.videoHeight).takeIf { it > 0 } ?: now.videoHeight}p" else null,
    e?.size?.takeIf { it > 0 }?.let(::fmtSize),
).joinToString(" · ")

/**
 * The full player: collapse, picture-in-picture and a menu on top; the video at its original aspect ratio
 * (letterboxed on Ground) or the cover art; title, details, seek bar, transport and chips. Controls sit inside the
 * system bars and cut-outs. [onMessage] shows a snackbar.
 *
 * The media always fits the space it gets, keeping its aspect ratio, so the controls are never pushed off screen:
 * on a window wider than it is tall the media sits on the left and the controls on the right ([PlayerLayout.sidePane]
 * wide); otherwise the controls are measured first and the media fills what is left above them. Only the controls
 * scroll, and only when they don't fit (a large font).
 */
@Composable
fun PlayerScreen(onCollapse: () -> Unit, onPip: () -> Unit, onFullscreen: () -> Unit, onMessage: (String) -> Unit) {
    val now by Playback.now.collectAsState()
    val player by Playback.controller.collectAsState()
    val history by History.entries.collectAsState()
    val folder by FolderMedia.entries.collectAsState()
    val entry = history.firstOrNull { it.id == now.id } ?: folder.firstOrNull { it.id == now.id }
    val ratio = PlayerLayout.ratio(now.video, now.videoWidth, now.videoHeight)
    BoxWithConstraints(Modifier.fillMaxSize().background(Palette.Ground).windowInsetsPadding(Bars)) {
        val windowW = maxWidth.value
        if (PlayerLayout.isWide(windowW, maxHeight.value)) {
            Row(Modifier.fillMaxSize()) {
                BoxWithConstraints(Modifier.weight(1f).fillMaxHeight().padding(Space.S), contentAlignment = Alignment.Center) {
                    val box = PlayerLayout.fit(maxWidth.value, maxHeight.value, ratio)
                    PlayerMedia(now, player, Modifier.size(box.width.dp, box.height.dp))
                }
                Column(Modifier.width(PlayerLayout.sidePane(windowW).dp).fillMaxHeight()) {
                    PlayerTopBar(now, entry, onCollapse, onPip, onMessage)
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.CenterStart) {
                        PlayerControls(now, entry, player, onFullscreen, titleLines = 2,
                            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = Space.L))
                    }
                }
            }
        } else {
            PortraitPlayer(
                ratio = ratio,
                top = { PlayerTopBar(now, entry, onCollapse, onPip, onMessage) },
                media = { PlayerMedia(now, player) },
                controls = {
                    PlayerControls(now, entry, player, onFullscreen, titleLines = 3,
                        modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = Space.Screen))
                },
            )
        }
    }
}

/**
 * Portrait: the top bar, then the media centred in the space left above the controls, then the controls at the
 * bottom. The controls are measured first, with at most [PlayerLayout.portraitControlsMax] of the height (they
 * scroll inside it when taller), and the media gets [PlayerLayout.portraitMedia] of the rest.
 */
@Composable
private fun PortraitPlayer(ratio: Float, top: @Composable () -> Unit, media: @Composable () -> Unit, controls: @Composable () -> Unit) {
    Layout(contents = listOf(top, media, controls), modifier = Modifier.fillMaxSize()) { (topM, mediaM, controlsM), c ->
        val w = c.maxWidth; val h = c.maxHeight
        val padX = Space.Screen.roundToPx(); val padY = Space.S.roundToPx()
        val topP = topM.first().measure(Constraints(maxWidth = w, maxHeight = h))
        val areaW = (w - 2 * padX).coerceAtLeast(0).toFloat()
        val areaH = (h - topP.height - 2 * padY).coerceAtLeast(0).toFloat()
        val ctlMax = PlayerLayout.portraitControlsMax(areaW, areaH, ratio).toInt()
        val ctlP = controlsM.first().measure(Constraints(maxWidth = w, maxHeight = ctlMax.coerceAtLeast(0)))
        val box = PlayerLayout.portraitMedia(areaW, areaH, ctlP.height.toFloat(), ratio)
        val mediaP = mediaM.first().measure(Constraints.fixed(box.width.toInt(), box.height.toInt()))
        layout(w, h) {
            topP.placeRelative(0, 0)
            val slotTop = topP.height + padY
            val slotH = h - ctlP.height - padY - slotTop
            mediaP.placeRelative((w - mediaP.width) / 2, slotTop + ((slotH - mediaP.height) / 2).coerceAtLeast(0))
            ctlP.placeRelative(0, h - ctlP.height)
        }
    }
}

/** Collapse, picture-in-picture (video only) and the overflow menu. */
@Composable
private fun PlayerTopBar(now: NowPlaying, entry: HistoryEntry?, onCollapse: () -> Unit, onPip: () -> Unit, onMessage: (String) -> Unit) {
    val ctx = LocalContext.current
    val title = now.title.ifBlank { "this item" }
    Row(Modifier.fillMaxWidth().padding(horizontal = Space.XS), verticalAlignment = Alignment.CenterVertically) {
        IconKey(Icons.Filled.KeyboardArrowDown, "Collapse player", onCollapse, tint = Palette.Ink)
        Spacer(Modifier.weight(1f))
        if (now.video) IconKey(PipIcon, "Picture in picture", onPip, tint = Palette.Ink)
        OverflowMenu(
            listOf(
                MenuAction("Share", { entry?.let { e -> shareFile(ctx, e.uri, e.title, onMessage) } }, enabled = entry != null),
                MenuAction("Open with…", { entry?.let { e -> openFile(ctx, e.uri, onMessage) } }, enabled = entry != null),
                MenuAction("Close player", { Playback.close() }),
            ),
            contentDescription = "More for $title",
        )
    }
}

/** The video, or the cover art for audio, filling the box it is given (sized by [PlayerLayout]). */
@Composable
private fun PlayerMedia(now: NowPlaying, player: Player?, modifier: Modifier = Modifier) {
    Box(modifier.clip(MaterialTheme.shapes.medium)) {
        if (now.video) VideoSurface(player, now.playing, Modifier.fillMaxSize()) else Artwork(now, Modifier.fillMaxSize(), iconSize = 96.dp)
    }
}

/** Title, details, seek bar, transport and chips. */
@Composable
private fun PlayerControls(now: NowPlaying, entry: HistoryEntry?, player: Player?, onFullscreen: () -> Unit, titleLines: Int, modifier: Modifier) {
    Column(modifier) {
        Text(now.title, style = MaterialTheme.typography.titleLarge, color = Palette.Ink, maxLines = titleLines, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = Space.S).semantics { heading() })
        val meta = metaLine(now, entry)
        if (meta.isNotEmpty()) Text(meta, style = MaterialTheme.typography.bodyMedium, color = Palette.Ink2, maxLines = 2,
            modifier = Modifier.padding(top = Space.XS))
        SeekBar(player, now.durationMs, Modifier.padding(top = Space.M))
        TransportRow(now, player, Modifier.fillMaxWidth().padding(vertical = Space.S))
        Actions(Modifier.padding(top = Space.S, bottom = Space.L)) {
            if (now.hasText) OptionChip("Subtitles", now.textOn, { Playback.setSubtitles(!now.textOn) })
            SpeedChip(now.speed)
            SleepChip()
            if (now.video) OptionChip("Fullscreen", false, onFullscreen)
        }
    }
}

/** True while TalkBack (touch exploration) is on, kept current. Controls never auto-hide while it is. */
@Composable
private fun touchExploration(): Boolean {
    val ctx = LocalContext.current
    val am = remember(ctx) { ctx.getSystemService(AccessibilityManager::class.java) }
    var on by remember { mutableStateOf(am?.isTouchExplorationEnabled == true) }
    DisposableEffect(am) {
        val l = AccessibilityManager.TouchExplorationStateChangeListener { on = it }
        am?.addTouchExplorationStateChangeListener(l)
        onDispose { am?.removeTouchExplorationStateChangeListener(l) }
    }
    return on
}

/** Landscape, edge to edge: only the video. Tap to show the controls; they hide after a few seconds unless TalkBack is on. */
@Composable
fun FullscreenPlayer(onExit: () -> Unit) {
    val now by Playback.now.collectAsState()
    val player by Playback.controller.collectAsState()
    val talkBack = touchExploration()
    var shown by remember { mutableStateOf(true) }
    var touch by remember { mutableIntStateOf(0) }
    LaunchedEffect(shown, touch, now.playing, talkBack) { if (shown && now.playing && !talkBack) { delay(3500); shown = false } }
    Box(Modifier.fillMaxSize().background(Palette.Ground)
        .clickable(remember { MutableInteractionSource() }, indication = null, onClickLabel = if (shown) "Hide controls" else "Show controls") {
            shown = !shown; touch++
        }) {
        VideoSurface(player, now.playing, Modifier.fillMaxSize())
        if (shown || talkBack) Overlay(now, player, onExit)
    }
}

@Composable
private fun BoxScope.Overlay(now: NowPlaying, player: Player?, onExit: () -> Unit) {
    Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Palette.Ground.copy(alpha = 0.6f)).windowInsetsPadding(Bars)
        .padding(horizontal = Space.L, vertical = Space.S)) {
        Text(now.title, style = MaterialTheme.typography.titleSmall, color = Palette.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
        SeekBar(player, now.durationMs)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TransportRow(now, player, arrangement = Arrangement.spacedBy(Space.S))
            Spacer(Modifier.weight(1f))
            if (now.hasText) PlayerIcon(R.drawable.ic_subtitles, if (now.textOn) "Turn subtitles off" else "Turn subtitles on",
                { Playback.setSubtitles(!now.textOn) }, tint = if (now.textOn) Palette.Signal else Palette.Ink)
            PlayerIcon(R.drawable.ic_fullscreen_exit, "Exit fullscreen", onExit)
        }
    }
}

/** What picture-in-picture shows: only the video (or the artwork for audio). */
@Composable
fun PipPlayer() {
    val now by Playback.now.collectAsState()
    val player by Playback.controller.collectAsState()
    if (now.video) VideoSurface(player, now.playing, Modifier.fillMaxSize()) else Artwork(now, Modifier.fillMaxSize())
}

/**
 * The mini-player: 64 dp on Raised, directly above the navigation bar, with a 2 dp Signal progress hairline on top.
 * Tap opens the full player; swipe sideways or the Close button stops playback. TalkBack reads the tappable part as
 * one item ("Now playing: …"), then Play or Pause, then Close player.
 *
 * At a large font it drops the time line and keeps the title to one line, and it never grows past
 * [MiniLayout.maxHeight], so it doesn't cover much of the screen. Play and Close stay 48 dp.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MiniPlayer(onOpen: () -> Unit) {
    val now by Playback.now.collectAsState()
    val player by Playback.controller.collectAsState()
    if (!now.loaded) return
    val big = largeFont()
    val maxH = MiniLayout.maxHeight(LocalConfiguration.current.screenHeightDp.toFloat()).dp
    key(now.id) {
        val state = rememberSwipeToDismissBoxState(confirmValueChange = { v -> if (v != SwipeToDismissBoxValue.Settled) Playback.close(); true })
        SwipeToDismissBox(state, backgroundContent = { Box(Modifier.fillMaxSize().background(Palette.Ground)) }) {
            Box(Modifier.fillMaxWidth().heightIn(min = MiniHeight, max = maxH).background(Palette.Raised)) {
                val pos = rememberPosition(player)
                Row(Modifier.fillMaxWidth().heightIn(min = MiniHeight).windowInsetsPadding(Bars.only(WindowInsetsSides.Horizontal))
                    .padding(end = Space.XS), verticalAlignment = Alignment.CenterVertically) {
                    Row(Modifier.weight(1f).heightIn(min = MiniHeight)
                        .clickable(onClickLabel = "Open player", role = Role.Button, onClick = onOpen)
                        .semantics(mergeDescendants = true) { contentDescription = "Now playing: ${now.title}" }
                        .padding(start = Space.M), verticalAlignment = Alignment.CenterVertically) {
                        // Square and narrower at a large font, leaving the title more room.
                        Artwork(now, Modifier.size(width = if (big) 40.dp else 64.dp, height = 40.dp).clip(MaterialTheme.shapes.small), iconSize = 20.dp)
                        Column(Modifier.weight(1f).padding(horizontal = Space.M).clearAndSetSemantics { }) {
                            Text(now.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium, color = Palette.Ink)
                            if (!big) Text("${TimeFmt.clock(pos)} / ${TimeFmt.clock(now.durationMs)}", style = MaterialTheme.appType.tabular,
                                color = Palette.Ink2, maxLines = 1)
                        }
                    }
                    PlayerIcon(if (now.playing) R.drawable.ic_pause else R.drawable.ic_play, if (now.playing) "Pause" else "Play", { Playback.togglePlay() })
                    IconKey(Icons.Filled.Close, "Close player", { Playback.close() })
                    Spacer(Modifier.width(Space.XS))
                }
                val frac = if (now.durationMs > 0) (pos.toFloat() / now.durationMs).coerceIn(0f, 1f) else 0f
                LinearProgressIndicator(progress = { frac }, modifier = Modifier.align(Alignment.TopStart).fillMaxWidth().height(2.dp).clearAndSetSemantics { },
                    color = Palette.Signal, trackColor = Palette.Rule, gapSize = 0.dp, drawStopIndicator = {})
            }
        }
    }
}

private val MiniHeight = 64.dp
