package io.github.mdoodm.ytdlpgui

import android.app.PendingIntent
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommands
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture

/**
 * Plays downloaded files. As a MediaSessionService it gives background and lock-screen playback, the media
 * notification, headset and Bluetooth buttons, and audio focus. The UI talks to it through a MediaController
 * (see [Playback]). It also remembers where each item was left ([ResumePositions]) and skips missing files.
 */
class PlaybackService : MediaSessionService() {
    private var session: MediaSession? = null
    private val main = Handler(Looper.getMainLooper())

    // Last known position of the current item, so it can be saved when the item changes or the queue is cleared.
    private var lastId: Long? = null
    private var lastPos = 0L
    private var lastDur = 0L
    private var ticks = 0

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
            if (trusted) return MediaSession.ConnectionResult.AcceptedResultBuilder(session).build()
            return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                .setAvailablePlayerCommands(Player.Commands.Builder().addAll(*ControllerAccess.UNTRUSTED_COMMANDS.toIntArray()).build())
                .setAvailableSessionCommands(SessionCommands.EMPTY)
                .build()
        }

        /** Resolves the ids a controller sent. Unknown ids are dropped; if none is known the request fails. */
        override fun onAddMediaItems(mediaSession: MediaSession, controller: MediaSession.ControllerInfo, mediaItems: MutableList<MediaItem>):
            ListenableFuture<MutableList<MediaItem>> {
            val items = MediaItems.resolve(this@PlaybackService, mediaItems)
            return if (items.isEmpty()) Futures.immediateFailedFuture(UnsupportedOperationException("No such item"))
            else Futures.immediateFuture(items.toMutableList())
        }

        /**
         * Play with nothing loaded (a Bluetooth or headset Play button after the queue was cleared): start the
         * whole history again at the item played last, where it was left. Fails when there is nothing to resume.
         */
        @OptIn(UnstableApi::class)
        override fun onPlaybackResumption(mediaSession: MediaSession, controller: MediaSession.ControllerInfo):
            ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
            val last = ResumePositions.lastPlayed()
            if (last != null && last < 0 && FolderMedia.entries.value.isEmpty()) FolderMedia.refreshNow(this@PlaybackService)
            val q = PlayQueue.resume(FolderMedia.all(), last)
                ?: return Futures.immediateFailedFuture(UnsupportedOperationException("Nothing to resume"))
            val startId = q.items[q.start].id
            val items = MediaItems.resolve(this@PlaybackService, q.items.map(MediaItems::request))
            val start = items.indexOfFirst { it.mediaId == startId.toString() }
            if (start < 0) return Futures.immediateFailedFuture(UnsupportedOperationException("Nothing to resume"))
            return Futures.immediateFuture(MediaSession.MediaItemsWithStartPosition(items, start, ResumePositions.get(startId)))
        }
    }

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

    private val tracker = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            val p = session?.player ?: return
            main.removeCallbacks(tick)
            if (isPlaying) main.postDelayed(tick, 1000) else { snapshot(p); saveLast() }
        }

        override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
            val p = session?.player ?: return
            if (reason == Player.DISCONTINUITY_REASON_SEEK && oldPosition.mediaItemIndex == newPosition.mediaItemIndex) snapshot(p)
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            val p = session?.player ?: return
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

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_ENDED) {
                lastId?.let { ResumePositions.finish(it) }
                lastId = null
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            val p = session?.player ?: return
            // A file moved or deleted since it was downloaded (or one that can't be decoded): skip it, never crash.
            val missing = error.errorCode in PlaybackException.ERROR_CODE_IO_UNSPECIFIED until PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED
            Toast.makeText(applicationContext, if (missing) "Skipped a file that was moved or deleted" else "Skipped a file that can't be played",
                Toast.LENGTH_SHORT).show()
            lastId = null
            if (p.hasNextMediaItem()) {
                p.seekToNextMediaItem(); p.prepare(); p.play()
            } else {
                p.stop()
            }
        }
    }

    companion object {
        const val SKIP_MS = 10_000L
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
