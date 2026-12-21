package io.github.mdoodm.ytdlpgui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.view.ViewGroup
import androidx.annotation.OptIn
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import io.github.mdoodm.ytdlpgui.ui.Actions
import io.github.mdoodm.ytdlpgui.ui.DataMono
import io.github.mdoodm.ytdlpgui.ui.OptionChip
import io.github.mdoodm.ytdlpgui.ui.OutlineKey
import io.github.mdoodm.ytdlpgui.ui.Panel
import io.github.mdoodm.ytdlpgui.ui.SectionRule
import io.github.mdoodm.ytdlpgui.ui.SwitchRow
import io.github.mdoodm.ytdlpgui.ui.Term
import io.github.mdoodm.ytdlpgui.ui.TextKey
import io.github.mdoodm.ytdlpgui.ui.thumbBitmap
import kotlinx.coroutines.delay

/** Current position of [player], polled while the composable is on screen. */
@Composable
private fun rememberPosition(player: Player?, everyMs: Long = 500): Long {
    val pos by produceState(player?.currentPosition ?: 0L, player) {
        while (player != null) { value = player.currentPosition; delay(everyMs) }
    }
    return pos
}

/** Video from the player, with subtitles drawn by Media3. Detaching it never pauses playback; audio carries on. */
@OptIn(UnstableApi::class)
@Composable
fun VideoSurface(player: Player?, modifier: Modifier = Modifier) {
    AndroidView(
        factory = { ctx ->
            PlayerView(ctx).apply {
                layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                useController = false
                resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                setShutterBackgroundColor(android.graphics.Color.BLACK)
                setKeepContentOnPlayerReset(true)
                keepScreenOn = true
            }
        },
        update = { it.player = player },
        onRelease = { it.player = null },
        modifier = modifier.background(Color.Black),
    )
}

/** Embedded cover art if the file has one, else the download's thumbnail, else a note symbol. */
@Composable
private fun Artwork(now: NowPlaying, modifier: Modifier = Modifier, iconSize: Int = 56) {
    val embedded: Bitmap? = remember(now.artwork) { now.artwork?.let { runCatching { BitmapFactory.decodeByteArray(it, 0, it.size) }.getOrNull() } }
    val bmp = embedded ?: thumbBitmap(now.thumb)
    Box(modifier.background(Term.PanelHigh), contentAlignment = Alignment.Center) {
        if (bmp != null) Image(bmp.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Icon(painterResource(R.drawable.ic_music), null, Modifier.size(iconSize.dp), tint = Term.Dim)
    }
}

@Composable
private fun PlayerIcon(icon: Int, label: String, onClick: () -> Unit, enabled: Boolean = true, tint: Color = Term.White) =
    IconButton(onClick, enabled = enabled, modifier = Modifier.size(48.dp)) {
        Icon(painterResource(icon), contentDescription = label, tint = if (enabled) tint else Term.Dim.copy(alpha = 0.5f))
    }

/** ±10 s skip: a round key with the amount in Plex Mono. */
@Composable
private fun SkipKey(text: String, label: String, onClick: () -> Unit) =
    Box(Modifier.size(48.dp).clip(CircleShape).clickable(onClickLabel = label, role = Role.Button, onClick = onClick)
        .semantics { contentDescription = label }, contentAlignment = Alignment.Center) {
        Text(text, fontFamily = DataMono, style = MaterialTheme.typography.labelLarge, color = Term.White)
    }

@Composable
private fun PlayKey(playing: Boolean, size: Int = 64) =
    Box(Modifier.size(size.dp).clip(CircleShape).background(Term.Blue)
        .clickable(onClickLabel = if (playing) "Pause" else "Play", role = Role.Button) { Playback.togglePlay() }
        .semantics { contentDescription = if (playing) "Pause" else "Play" },
        contentAlignment = Alignment.Center) {
        Icon(painterResource(if (playing) R.drawable.ic_pause else R.drawable.ic_play), null, Modifier.size((size / 2).dp), tint = Term.Black)
    }

/** Seek bar with elapsed and total time. Dragging only seeks when released. */
@Composable
private fun SeekBar(player: Player?, durationMs: Long, modifier: Modifier = Modifier) {
    val pos = rememberPosition(player)
    var drag by remember { mutableStateOf<Float?>(null) }
    val dur = durationMs.coerceAtLeast(0)
    val frac = drag ?: if (dur > 0) (pos.toFloat() / dur).coerceIn(0f, 1f) else 0f
    Column(modifier) {
        Slider(
            value = frac, onValueChange = { drag = it }, enabled = dur > 0,
            onValueChangeFinished = { drag?.let { player?.seekTo((it * dur).toLong()) }; drag = null },
            colors = SliderDefaults.colors(thumbColor = Term.Blue, activeTrackColor = Term.Blue, inactiveTrackColor = Term.Rule),
            modifier = Modifier.fillMaxWidth().semantics { stateDescription = "${TimeFmt.clock(pos)} of ${TimeFmt.clock(durationMs)}" },
        )
        Row(Modifier.fillMaxWidth()) {
            Text(TimeFmt.clock(drag?.let { (it * dur).toLong() } ?: pos), fontFamily = DataMono, color = Term.Dim, style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.weight(1f))
            Text(TimeFmt.clock(durationMs), fontFamily = DataMono, color = Term.Dim, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun TransportRow(now: NowPlaying, player: Player?) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
        PlayerIcon(R.drawable.ic_skip_previous, "Previous", { player?.seekToPrevious() })
        SkipKey("-10", "Back 10 seconds") { player?.seekBack() }
        PlayKey(now.playing)
        SkipKey("+10", "Forward 10 seconds") { player?.seekForward() }
        PlayerIcon(R.drawable.ic_skip_next, "Next", { player?.seekToNextMediaItem() }, enabled = now.hasNext)
    }
}

/** Full player: video or artwork, title, seek bar, transport, speed, subtitles, picture-in-picture and fullscreen. */
@Composable
fun PlayerScreen(onHide: () -> Unit, onPip: () -> Unit, onFullscreen: () -> Unit) {
    val now by Playback.now.collectAsState()
    val player by Playback.controller.collectAsState()
    Column(Modifier.fillMaxSize().background(Term.Black).statusBarsPadding().navigationBarsPadding().verticalScroll(rememberScrollState())) {
        Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = 16.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onHide, Modifier.size(48.dp)) { Icon(Icons.Filled.KeyboardArrowDown, contentDescription = "Hide player", tint = Term.White) }
            Text("Now playing", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
        }
        val ratio = if (now.video && now.videoWidth > 0 && now.videoHeight > 0) (now.videoWidth.toFloat() / now.videoHeight).coerceIn(0.5f, 2.4f) else if (now.video) 16f / 9 else 1f
        Box(Modifier.padding(horizontal = 16.dp, vertical = 8.dp).fillMaxWidth().aspectRatio(ratio).clip(RoundedCornerShape(16.dp))
            .border(BorderStroke(1.dp, Term.Rule), RoundedCornerShape(16.dp))) {
            if (now.video) VideoSurface(player, Modifier.fillMaxSize()) else Artwork(now, Modifier.fillMaxSize(), iconSize = 96)
        }
        Column(Modifier.padding(horizontal = 16.dp)) {
            Text(now.title, style = MaterialTheme.typography.titleMedium, maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 8.dp))
            SeekBar(player, now.durationMs, Modifier.padding(top = 8.dp))
            TransportRow(now, player)

            SectionRule("Speed")
            Actions { TimeFmt.SPEEDS.forEach { s -> OptionChip(TimeFmt.speed(s), now.speed == s, { Playback.setSpeed(s) }, mono = true) } }

            if (now.hasText || now.video) {
                SectionRule("Video")
                Panel {
                    if (now.hasText) SwitchRow("Subtitles", now.textOn, { Playback.setSubtitles(it) }, "Embedded subtitles and subtitle files saved next to the video.")
                    if (now.video) Actions(Modifier.padding(top = if (now.hasText) 8.dp else 0.dp)) {
                        OutlineKey("Picture-in-picture", onPip)
                        OutlineKey("Fullscreen", onFullscreen)
                    }
                }
            }
            Actions(Modifier.padding(top = 12.dp, bottom = 16.dp)) {
                TextKey("Stop and close", { Playback.close(); onHide() }, color = Term.Dim)
            }
        }
    }
}

/** Landscape, edge to edge: only the video. Tap to show the controls for a few seconds. */
@Composable
fun FullscreenPlayer(onExit: () -> Unit) {
    val now by Playback.now.collectAsState()
    val player by Playback.controller.collectAsState()
    var shown by remember { mutableStateOf(true) }
    var touch by remember { mutableIntStateOf(0) }
    LaunchedEffect(shown, touch, now.playing) { if (shown && now.playing) { delay(3500); shown = false } }
    Box(Modifier.fillMaxSize().background(Color.Black)
        .clickable(remember { MutableInteractionSource() }, indication = null, onClickLabel = "Show controls") { shown = !shown; touch++ }) {
        VideoSurface(player, Modifier.fillMaxSize())
        if (shown) Overlay(now, player, onExit)
    }
}

@Composable
private fun BoxScope.Overlay(now: NowPlaying, player: Player?, onExit: () -> Unit) {
    Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color.Black.copy(alpha = 0.6f)).navigationBarsPadding()
        .padding(horizontal = 16.dp, vertical = 8.dp)) {
        Text(now.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        SeekBar(player, now.durationMs)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PlayerIcon(R.drawable.ic_skip_previous, "Previous", { player?.seekToPrevious() })
            SkipKey("-10", "Back 10 seconds") { player?.seekBack() }
            PlayKey(now.playing, size = 48)
            SkipKey("+10", "Forward 10 seconds") { player?.seekForward() }
            PlayerIcon(R.drawable.ic_skip_next, "Next", { player?.seekToNextMediaItem() }, enabled = now.hasNext)
            Spacer(Modifier.weight(1f))
            if (now.hasText) PlayerIcon(R.drawable.ic_subtitles, if (now.textOn) "Turn subtitles off" else "Turn subtitles on",
                { Playback.setSubtitles(!now.textOn) }, tint = if (now.textOn) Term.Blue else Term.White)
            PlayerIcon(R.drawable.ic_fullscreen_exit, "Exit fullscreen", onExit)
        }
    }
}

/** What picture-in-picture shows: only the video (or the artwork for audio). */
@Composable
fun PipPlayer() {
    val now by Playback.now.collectAsState()
    val player by Playback.controller.collectAsState()
    if (now.video) VideoSurface(player, Modifier.fillMaxSize()) else Artwork(now, Modifier.fillMaxSize())
}

/** Compact bar above the navigation: tap to open the player, swipe sideways or tap close to stop. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MiniPlayer(onOpen: () -> Unit) {
    val now by Playback.now.collectAsState()
    val player by Playback.controller.collectAsState()
    if (!now.loaded) return
    key(now.id) {
        val state = rememberSwipeToDismissBoxState(confirmValueChange = { v -> if (v != SwipeToDismissBoxValue.Settled) Playback.close(); true })
        SwipeToDismissBox(state, backgroundContent = { Box(Modifier.fillMaxSize().background(Term.Black)) }) {
            Column(Modifier.fillMaxWidth().background(Term.Panel)) {
                val pos = rememberPosition(player)
                val frac = if (now.durationMs > 0) (pos.toFloat() / now.durationMs).coerceIn(0f, 1f) else 0f
                LinearProgressIndicator(progress = { frac }, modifier = Modifier.fillMaxWidth().height(2.dp),
                    color = Term.Blue, trackColor = Term.Rule, gapSize = 0.dp, drawStopIndicator = {})
                Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).clickable(onClickLabel = "Open player", onClick = onOpen)
                    .padding(start = 12.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Artwork(now, Modifier.size(width = 64.dp, height = 40.dp).clip(RoundedCornerShape(8.dp)), iconSize = 20)
                    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                        Text(now.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                        Text("${TimeFmt.clock(pos)} / ${TimeFmt.clock(now.durationMs)}", fontFamily = DataMono, color = Term.Dim,
                            style = MaterialTheme.typography.bodySmall, maxLines = 1)
                    }
                    PlayerIcon(if (now.playing) R.drawable.ic_pause else R.drawable.ic_play, if (now.playing) "Pause" else "Play", { Playback.togglePlay() })
                    PlayerIcon(R.drawable.ic_close, "Stop and close player", { Playback.close() }, tint = Term.Dim)
                    Spacer(Modifier.width(4.dp))
                }
            }
        }
    }
}
