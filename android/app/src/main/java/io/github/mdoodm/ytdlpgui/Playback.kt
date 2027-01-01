package io.github.mdoodm.ytdlpgui

import android.content.ComponentName
import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.coroutines.resume

/** What the UI shows about the player. Positions are read from [Playback.controller] while a screen is visible. */
data class NowPlaying(
    val id: Long? = null,
    val title: String = "",
    val thumb: String? = null,
    val artwork: ByteArray? = null,
    val playing: Boolean = false,
    val buffering: Boolean = false,
    val durationMs: Long = -1,
    val video: Boolean = false,
    val videoWidth: Int = 0,
    val videoHeight: Int = 0,
    val hasText: Boolean = false,
    val textOn: Boolean = false,
    val speed: Float = 1f,
    val hasPrev: Boolean = false,
    val hasNext: Boolean = false,
) {
    val loaded get() = id != null
}

/** The app's MediaController for [PlaybackService], connected while the activity is started. */
object Playback {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var future: ListenableFuture<MediaController>? = null
    private val _now = MutableStateFlow(NowPlaying())
    val now: StateFlow<NowPlaying> = _now.asStateFlow()
    val controller = MutableStateFlow<MediaController?>(null)

    /** Set when the person turns subtitles on, so they stay on for the next items in the queue. */
    private var wantText = false
    private var textTriedFor: String? = null

    fun connect(ctx: Context) {
        if (future != null) return
        val app = ctx.applicationContext
        val f = MediaController.Builder(app, SessionToken(app, ComponentName(app, PlaybackService::class.java))).buildAsync()
        future = f
        f.addListener({
            val c = runCatching { f.get() }.getOrNull() ?: run { future = null; return@addListener }
            if (future !== f) { c.release(); return@addListener }
            c.addListener(listener)
            controller.value = c
            refresh()
        }, ContextCompat.getMainExecutor(app))
    }

    fun release() {
        controller.value?.removeListener(listener)
        future?.let { MediaController.releaseFuture(it) }
        future = null
        controller.value = null
        _now.value = NowPlaying()
    }

    private suspend fun await(ctx: Context): MediaController? {
        controller.value?.let { return it }
        connect(ctx)
        val f = future ?: return null
        return suspendCancellableCoroutine { cont ->
            f.addListener({ cont.resume(runCatching { f.get() }.getOrNull()) }, ContextCompat.getMainExecutor(ctx.applicationContext))
        }
    }

    /**
     * Plays [e], queueing its neighbours in the list so next and previous work. Resumes where it was left.
     * When the file is gone or can't be played, [onError] gets a sentence to show (the UI routes it to a snackbar).
     */
    fun play(ctx: Context, e: HistoryEntry, onError: (String) -> Unit, onStarted: () -> Unit = {}) {
        val app = ctx.applicationContext
        scope.launch {
            val (found, state) = withContext(Dispatchers.IO) { FolderMedia.locate(app, e) }
            if (state == FileState.Gone) { onError("That file was moved or deleted."); return@launch }
            if (state == FileState.Denied) { onError("Android won't let this app read that file. Allow music and videos for it in Settings."); return@launch }
            val q = PlayQueue.build(FolderMedia.all(), found.id) ?: run { onError("This file can't be played here."); return@launch }
            val c = await(app) ?: run { onError("The player couldn't start. Try again."); return@launch }
            c.setMediaItems(q.items.map(MediaItems::request), q.start, ResumePositions.get(found.id))
            c.prepare()
            c.play()
            onStarted()
        }
    }

    /** Stops playback and clears the session; the notification goes away. */
    fun close() {
        val c = controller.value ?: return
        c.stop()
        c.clearMediaItems()
        wantText = false
    }

    fun togglePlay() { controller.value?.let { if (it.isPlaying) it.pause() else { if (it.playbackState == Player.STATE_ENDED) it.seekTo(0)
        if (it.playbackState == Player.STATE_IDLE) it.prepare()   // stopped on a file that failed: try it again
        it.play() } } }

    fun setSpeed(x: Float) { controller.value?.setPlaybackSpeed(x) }

    /** Sets or cancels the sleep timer. It runs in [PlaybackService]; its state is [PlaybackService.sleep]. */
    fun setSleep(choice: SleepChoice) {
        controller.value?.sendCustomCommand(PlaybackService.SLEEP_COMMAND, Bundle().apply { putInt(PlaybackService.SLEEP_MINUTES, choice.minutes) })
    }

    fun setSubtitles(on: Boolean) {
        val c = controller.value ?: return
        wantText = on
        val b = c.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_TEXT, !on).clearOverridesOfType(C.TRACK_TYPE_TEXT)
        if (on) pickText(c.currentTracks)?.let { b.setOverrideForType(TrackSelectionOverride(it.mediaTrackGroup, 0)) }
        c.trackSelectionParameters = b.build()
    }

    /** The text track in the phone's language if there is one, else the first. */
    private fun pickText(t: Tracks): Tracks.Group? {
        val groups = t.groups.filter { it.type == C.TRACK_TYPE_TEXT && it.isSupported }
        val lang = Locale.getDefault().language
        return groups.firstOrNull { g -> (0 until g.length).any { g.getTrackFormat(it).language?.startsWith(lang) == true } } ?: groups.firstOrNull()
    }

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            val id = player.currentMediaItem?.mediaId
            if (events.contains(Player.EVENT_TRACKS_CHANGED) && wantText && id != textTriedFor) {
                val t = player.currentTracks
                val selected = t.groups.any { it.type == C.TRACK_TYPE_TEXT && it.isSelected }
                if (!selected && pickText(t) != null) { textTriedFor = id; setSubtitles(true) }
            }
            refresh()
        }
    }

    private fun refresh() {
        val c = controller.value ?: run { _now.value = NowPlaying(); return }
        val item = c.currentMediaItem
        if (item == null || c.mediaItemCount == 0) { _now.value = NowPlaying(); return }
        val md = c.mediaMetadata
        val t = c.currentTracks
        val size = c.videoSize
        val entryName = FolderMedia.find(item.mediaId.toLongOrNull())?.name.orEmpty()
        _now.value = NowPlaying(
            id = item.mediaId.toLongOrNull() ?: -1,
            title = (md.title ?: item.mediaMetadata.title)?.toString() ?: "",
            thumb = item.mediaMetadata.artworkUri?.toString(),
            artwork = md.artworkData,
            playing = c.isPlaying,
            buffering = c.playbackState == Player.STATE_BUFFERING,
            durationMs = c.duration.takeIf { it != C.TIME_UNSET } ?: -1,
            // Before the tracks are known, go by the file type so the layout doesn't jump.
            video = if (t.groups.isEmpty()) MediaKind.isVideo(entryName) else t.containsType(C.TRACK_TYPE_VIDEO),
            videoWidth = size.width, videoHeight = size.height,
            hasText = t.groups.any { it.type == C.TRACK_TYPE_TEXT && it.isSupported },
            textOn = t.groups.any { it.type == C.TRACK_TYPE_TEXT && it.isSelected },
            speed = c.playbackParameters.speed,
            hasPrev = c.hasPreviousMediaItem(), hasNext = c.hasNextMediaItem(),
        )
    }
}

/** Builds the MediaItems for history entries. */
object MediaItems {
    /** What a controller sends: the history id and display metadata. [PlaybackService] fills in the rest. */
    fun request(e: HistoryEntry): MediaItem = MediaItem.Builder().setMediaId(e.id.toString()).setMediaMetadata(metadata(e)).build()

    private fun metadata(e: HistoryEntry) = MediaMetadata.Builder()
        .setTitle(e.title ?: e.name.substringBeforeLast('.'))
        .setDisplayTitle(e.title ?: e.name.substringBeforeLast('.'))
        .setArtworkUri(e.thumb?.let(Uri::parse))
        .setMediaType(if (MediaKind.isVideo(e.name)) MediaMetadata.MEDIA_TYPE_VIDEO else MediaMetadata.MEDIA_TYPE_MUSIC)
        .build()

    /**
     * Turns requested items into playable ones: content URI, side-car subtitles and metadata from history or the
     * folder scan ([FolderMedia]). Other ids are dropped: they have no file, and any app can send one through the
     * exported session. Blocking (MediaStore queries), so never on the main thread.
     */
    fun resolve(ctx: Context, items: List<MediaItem>): List<MediaItem> {
        // The service can start before the UI has scanned the folder.
        if (items.any { it.mediaId.toLongOrNull()?.let { id -> id < 0 } == true } && FolderMedia.entries.value.isEmpty()) FolderMedia.refreshNow(ctx)
        val byId = FolderMedia.all().associateBy { it.id.toString() }
        val subs by lazy { subtitleFiles(ctx) }
        return items.mapNotNull { item ->
            val e = byId[item.mediaId] ?: return@mapNotNull null
            val sidecars = if (MediaKind.isVideo(e.name)) Sidecars.pick(e.location, e.name, subs) else emptyList()
            MediaItem.Builder()
                .setMediaId(item.mediaId)
                .setUri(Uri.parse(e.uri))
                .setMediaMetadata(metadata(e))
                .setSubtitleConfigurations(sidecars.map { s ->
                    MediaItem.SubtitleConfiguration.Builder(Uri.parse(s.uri)).setMimeType(s.mime).setLanguage(s.lang).setLabel(s.label).build()
                })
                .build()
        }
    }

    /**
     * Subtitle files this app saved under Downloads/yt-dlp GUI, found with one MediaStore query. History only
     * lists the video, but the subtitles were saved next to it with the same base name. (Other apps' subtitle files
     * aren't media, so MediaStore doesn't show them.)
     */
    private fun subtitleFiles(ctx: Context): List<SubtitleCandidate> = runCatching {
        val out = ArrayList<SubtitleCandidate>()
        val col = MediaStore.Downloads.EXTERNAL_CONTENT_URI
        ctx.contentResolver.query(col, arrayOf(MediaStore.Downloads._ID, MediaStore.Downloads.DISPLAY_NAME, MediaStore.Downloads.RELATIVE_PATH),
            "${MediaStore.Downloads.RELATIVE_PATH} LIKE ?", arrayOf("Download/yt-dlp GUI%"), null)?.use { cur ->
            while (cur.moveToNext()) {
                val name = cur.getString(1) ?: continue
                if (!Sidecars.isSubtitle(name)) continue
                out += SubtitleCandidate(cur.getString(2) ?: "", name, ContentUris.withAppendedId(col, cur.getLong(0)).toString())
            }
        }
        out
    }.getOrDefault(emptyList())
}
