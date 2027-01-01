package io.github.mdoodm.ytdlpgui

import android.app.PendingIntent
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.widget.Toast
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionCommands
import androidx.media3.session.SessionResult
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Plays downloaded files. As a MediaSessionService it gives background and lock-screen playback, the media
 * notification, headset and Bluetooth buttons, and audio focus. The UI talks to it through a MediaController
 * (see [Playback]). It also remembers where each item was left ([ResumePositions]), skips missing files and runs
 * the sleep timer ([sleep]), so the timer fires with the screen locked and the activity gone.
 */
class PlaybackService : MediaSessionService() {
    private var session: MediaSession? = null
    private val main = Handler(Looper.getMainLooper())

    // Last known position of the current item, so it can be saved when the item changes or the queue is cleared.
    private var lastId: Long? = null
    private var lastPos = 0L
    private var lastDur = 0L
    private var ticks = 0

    /** Looks up files for the queue; MediaStore can be slow with a full folder. */
    private val io = Executors.newSingleThreadExecutor()

    /** The item someone asked for, until it plays: if it fails, playback stops there instead of jumping to another file. */
    private var requested: String? = null
    /** The item a missing decoder was already reported for. */
    private var reportedFor: String? = null

    /** True while the sleep timer has turned the volume down; it goes back to full when the timer ends. */
    private var fading = false

    @OptIn(UnstableApi::class)
    override fun onCreate() {
        super.onCreate()
        val player = ExoPlayer.Builder(this)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
            .setHandleAudioBecomingNoisy(true)   // pause when headphones are unplugged
            .setWakeMode(C.WAKE_MODE_LOCAL)      // local files: keep the CPU awake with the screen off
            .setSeekBackIncrementMs(SKIP_MS).setSeekForwardIncrementMs(SKIP_MS)
            .build()
        player.addListener(tracker)
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        session = MediaSession.Builder(this, player).setSessionActivity(open).setCallback(callback).build()
        // Its own status-bar icon, so playback is not mistaken for a download.
        setMediaNotificationProvider(DefaultMediaNotificationProvider.Builder(this).build().apply { setSmallIcon(R.drawable.ic_notify_playback) })
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    override fun onDestroy() {
        main.removeCallbacksAndMessages(null)
        io.shutdown()
        _sleep.value = Sleep.Off
        session?.run {
            snapshot(player); saveLast()
            player.release()
            release()
        }
        session = null
        super.onDestroy()
    }

    /** Controllers only send the history id; the file, its side-car subtitles and its metadata are filled in here. */
    private val callback = object : MediaSession.Callback {
        /**
         * This app, the system UI, the media notification, Bluetooth and Android Auto get every command. Any other
         * app may only play, pause and skip: it can't read the queue (which is the whole download history) or the
         * current item, and can't load items.
         */
        @OptIn(UnstableApi::class)
        override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult {
            val trusted = controller.packageName == packageName || controller.isTrusted ||
                controller.packageName == MediaSession.ControllerInfo.LEGACY_CONTROLLER_PACKAGE_NAME ||
                session.isMediaNotificationController(controller) || session.isAutomotiveController(controller) ||
                session.isAutoCompanionController(controller)
            // Only this app's own controller may set the sleep timer.
            if (controller.packageName == packageName) return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                .setAvailableSessionCommands(MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS.buildUpon().add(SLEEP_COMMAND).build())
                .build()
            if (trusted) return MediaSession.ConnectionResult.AcceptedResultBuilder(session).build()
            return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                .setAvailablePlayerCommands(Player.Commands.Builder().addAll(*ControllerAccess.UNTRUSTED_COMMANDS.toIntArray()).build())
                .setAvailableSessionCommands(SessionCommands.EMPTY)
                .build()
        }

        /** The sleep timer, from this app's own controller only: [SLEEP_MINUTES] is a [SleepChoice.minutes]. */
        override fun onCustomCommand(session: MediaSession, controller: MediaSession.ControllerInfo, customCommand: SessionCommand, args: Bundle):
            ListenableFuture<SessionResult> {
            if (customCommand.customAction != SLEEP_ACTION) return Futures.immediateFuture(SessionResult(SessionResult.RESULT_ERROR_NOT_SUPPORTED))
            if (controller.packageName != packageName) return Futures.immediateFuture(SessionResult(SessionResult.RESULT_ERROR_PERMISSION_DENIED))
            val choice = SleepChoice.of(args.getInt(SLEEP_MINUTES, Int.MIN_VALUE))
                ?: return Futures.immediateFuture(SessionResult(SessionResult.RESULT_ERROR_BAD_VALUE))
            setSleep(SleepTimer.start(choice, SystemClock.elapsedRealtime()))
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }

        /** Resolves the ids a controller sent. Unknown ids are dropped; if none is known the request fails. */
        override fun onAddMediaItems(mediaSession: MediaSession, controller: MediaSession.ControllerInfo, mediaItems: MutableList<MediaItem>):
            ListenableFuture<MutableList<MediaItem>> {
            val asked = mediaItems.toList()
            val own = controller.packageName == packageName
            return Futures.submit(Callable {
                val items = MediaItems.resolve(this@PlaybackService, asked)
                if (items.isEmpty()) {
                    if (own) main.post { toast("That file couldn't be opened. Try again.") }
                    throw UnsupportedOperationException("No such item")
                }
                items.toMutableList()
            }, io)
        }

        /**
         * Play with nothing loaded (a Bluetooth or headset Play button after the queue was cleared): start the
         * queue again at the item played last, where it was left. Fails when there is nothing to resume.
         */
        @OptIn(UnstableApi::class)
        override fun onPlaybackResumption(mediaSession: MediaSession, controller: MediaSession.ControllerInfo):
            ListenableFuture<MediaSession.MediaItemsWithStartPosition> = Futures.submit(Callable {
            val last = ResumePositions.lastPlayed()
            if (last != null && last < 0 && FolderMedia.entries.value.isEmpty()) FolderMedia.refreshNow(this@PlaybackService)
            val q = PlayQueue.resume(FolderMedia.all(), last)
                ?: throw UnsupportedOperationException("Nothing to resume")
            val startId = q.items[q.start].id
            val items = MediaItems.resolve(this@PlaybackService, q.items.map(MediaItems::request))
            val start = items.indexOfFirst { it.mediaId == startId.toString() }
            if (start < 0) throw UnsupportedOperationException("Nothing to resume")
            MediaSession.MediaItemsWithStartPosition(items, start, ResumePositions.get(startId))
        }, io)
    }

    private fun toast(text: String) = Toast.makeText(applicationContext, text, Toast.LENGTH_LONG).show()

    private fun fileName(item: MediaItem?): String = FolderMedia.find(item?.mediaId?.toLongOrNull())?.name ?: "a file"

    private fun snapshot(p: Player) {
        val id = p.currentMediaItem?.mediaId?.toLongOrNull() ?: return
        lastId = id; lastPos = p.currentPosition; lastDur = p.duration.takeIf { it != C.TIME_UNSET } ?: 0L
    }

    private fun saveLast() { lastId?.let { ResumePositions.update(it, lastPos, lastDur) } }

    private val tick = object : Runnable {
        override fun run() {
            val p = session?.player ?: return
            snapshot(p)
            if (++ticks % 5 == 0) saveLast()
            if (p.isPlaying) main.postDelayed(this, 1000)
        }
    }

    /**
     * Starts, changes or cancels the sleep timer. A set time is checked on [main]; the end of the item uses
     * ExoPlayer's pause at the end of media items, turned off again once it has paused (see [tracker]).
     */
    @OptIn(UnstableApi::class)
    private fun setSleep(s: Sleep) {
        val p = session?.player as? ExoPlayer
        main.removeCallbacks(sleepTick)
        if (fading) { p?.volume = 1f; fading = false }
        p?.pauseAtEndOfMediaItems = s == Sleep.EndOfItem
        _sleep.value = if (p == null) Sleep.Off else s
        if (p != null && s is Sleep.At) main.post(sleepTick)
    }

    /** Fades out over the last few seconds of a set-time sleep timer, then pauses. The queue stays as it is. */
    private val sleepTick = object : Runnable {
        override fun run() {
            val p = session?.player ?: return
            val left = SleepTimer.remaining(_sleep.value, SystemClock.elapsedRealtime()) ?: return
            if (left <= 0) {
                p.pause()
                setSleep(Sleep.Off)
                return
            }
            val v = SleepTimer.volume(left)
            if (v < 1f) { fading = true; p.volume = v }
            main.postDelayed(this, SleepTimer.nextCheck(left))
        }
    }

    /**
     * Playback is starting: a set time that ran out while paused is dropped (see [SleepTimer.onPlay]); one still
     * running is checked again now, since the delayed check stalls while the device sleeps.
     */
    private fun sleepOnPlay() {
        val s = _sleep.value
        val next = SleepTimer.onPlay(s, SystemClock.elapsedRealtime())
        if (next != s) setSleep(next)
        else if (s is Sleep.At) { main.removeCallbacks(sleepTick); main.post(sleepTick) }
    }

    private val tracker = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            val p = session?.player ?: return
            main.removeCallbacks(tick)
            if (isPlaying) requested = null
            if (isPlaying) { sleepOnPlay(); main.postDelayed(tick, 1000) } else { snapshot(p); saveLast() }
        }

        override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
            val p = session?.player ?: return
            if (reason == Player.DISCONTINUITY_REASON_SEEK && oldPosition.mediaItemIndex == newPosition.mediaItemIndex) snapshot(p)
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            val p = session?.player ?: return
            requested = if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED) mediaItem?.mediaId else null
            reportedFor = null
            val prev = lastId
            if (prev != null && prev.toString() != mediaItem?.mediaId) {
                // Played to the end: start over next time. Skipped or cleared: remember where it was.
                if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) ResumePositions.finish(prev) else saveLast()
            }
            lastId = mediaItem?.mediaId?.toLongOrNull(); lastPos = 0; lastDur = 0
            lastId?.let { ResumePositions.setLastPlayed(it) }
            // The first item's start position comes with setMediaItems; later items resume here.
            val id = lastId
            if (id != null && reason != Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED && reason != Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT) {
                val at = ResumePositions.get(id)
                if (at > 0) p.seekTo(at)
            }
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            // Play pressed: settle the timer before a stale check can run while the item is still buffering.
            if (playWhenReady) sleepOnPlay()
            // "End of this item" has paused playback: done, so the next item plays normally after Play.
            if (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM && _sleep.value == Sleep.EndOfItem) setSleep(Sleep.Off)
        }

        override fun onTimelineChanged(timeline: Timeline, reason: Int) {
            // Playback closed (the queue was cleared): no timer left to run.
            if (timeline.isEmpty && _sleep.value != Sleep.Off) setSleep(Sleep.Off)
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_ENDED) {
                // The last item ended by itself, which is where "End of this item" would have paused anyway.
                if (_sleep.value == Sleep.EndOfItem) setSleep(Sleep.Off)
                lastId?.let { ResumePositions.finish(it) }
                lastId = null
            }
        }

        /**
         * ExoPlayer plays on without a track the phone has no decoder for, and leaves out a video track in a format it
         * doesn't know, so a video can end up with no picture or no sound.
         */
        override fun onTracksChanged(tracks: Tracks) {
            val item = session?.player?.currentMediaItem ?: return
            if (tracks.isEmpty || item.mediaId == reportedFor) return
            val name = fileName(item)
            fun missing(type: Int) = tracks.containsType(type) && !tracks.isTypeSupported(type, true)
            val noPicture = MediaKind.isVideo(name) && (!tracks.containsType(C.TRACK_TYPE_VIDEO) || missing(C.TRACK_TYPE_VIDEO))
            val text = PlayErrors.partial(name, noPicture, missing(C.TRACK_TYPE_AUDIO)) ?: return
            reportedFor = item.mediaId
            toast(text)
        }

        override fun onPlayerError(error: PlaybackException) {
            val p = session?.player ?: return
            // Say what went wrong. The queue moves past a bad file, but a file someone just tapped is never swapped for another.
            val item = p.currentMediaItem
            val denied = generateSequence<Throwable>(error) { it.cause }.take(10).any { it is SecurityException }
            val skip = p.hasNextMediaItem() && item?.mediaId != requested
            Log.w("Playback", "${error.errorCodeName} playing ${item?.mediaId}", error)
            toast(PlayErrors.message(fileName(item), error.errorCode, denied, skip))
            lastId = null
            if (skip) {
                p.seekToNextMediaItem(); p.prepare(); p.play()
            } else {
                p.stop()
            }
        }
    }

    companion object {
        const val SKIP_MS = 10_000L

        private const val SLEEP_ACTION = "io.github.mdoodm.ytdlpgui.SLEEP_TIMER"
        /** The [SleepChoice.minutes] argument of [SLEEP_COMMAND]. */
        const val SLEEP_MINUTES = "minutes"
        /** Sets the sleep timer; only this app's own controller gets it. */
        val SLEEP_COMMAND = SessionCommand(SLEEP_ACTION, Bundle.EMPTY)

        private val _sleep = MutableStateFlow<Sleep>(Sleep.Off)

        /**
         * The sleep timer, for the UI. The service and the UI share one process, so a StateFlow is simpler and more
         * direct than session extras; it is set only here, from the main thread.
         */
        val sleep: StateFlow<Sleep> = _sleep.asStateFlow()
    }
}

/** What an app that isn't trusted may do with the session: transport only (see PlaybackService's onConnect). */
internal object ControllerAccess {
    val UNTRUSTED_COMMANDS: List<Int> = listOf(
        Player.COMMAND_PLAY_PAUSE, Player.COMMAND_STOP,
        Player.COMMAND_SEEK_BACK, Player.COMMAND_SEEK_FORWARD, Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM,
        Player.COMMAND_SEEK_TO_PREVIOUS, Player.COMMAND_SEEK_TO_NEXT,
        Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM, Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
        Player.COMMAND_GET_AUDIO_ATTRIBUTES,
    )
}
