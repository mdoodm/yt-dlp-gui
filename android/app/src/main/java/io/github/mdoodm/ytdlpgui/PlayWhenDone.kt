package io.github.mdoodm.ytdlpgui

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import org.json.JSONObject

/**
 * "Play when it's done" (share sheet): a queued row carries [Item.playWhenDone]; when it is saved, its first playable
 * file plays at once if the app is on screen, or a "Ready to play" notification opens the app and plays it.
 *
 * Playback is only ever started by the app's own screen while it is resumed (the shell takes [pending]), never from
 * the download's background thread, so the playback service is never started from the background.
 */
object PlayWhenDone {
    /** queue.json field. Older files don't have it and load as false. */
    const val JSON_KEY = "playWhenDone"
    const val ACTION = "io.github.mdoodm.ytdlpgui.PLAY_WHEN_DONE"
    const val EXTRA_HISTORY_ID = "io.github.mdoodm.ytdlpgui.PLAY_HISTORY_ID"

    enum class Action { PlayNow, Notify, Nothing }

    // ---- pure rules (PlayWhenDoneTest) ----

    /**
     * What to do when a "play when it's done" row is saved. Nothing to play (no audio or video file): nothing.
     * The app's screen is resumed: play now. Otherwise a notification, if notifications are allowed.
     */
    fun decide(playable: Boolean, appResumed: Boolean, canNotify: Boolean): Action = when {
        !playable -> Action.Nothing
        appResumed -> Action.PlayNow
        canNotify -> Action.Notify
        else -> Action.Nothing
    }

    /** The switch is offered for a single link only: several links would all try to play as they finish. */
    fun offered(linkCount: Int): Boolean = linkCount == 1

    /** The flag from a queue.json row; false when the row was saved before the flag existed. */
    fun read(o: JSONObject): Boolean = o.optBoolean(JSON_KEY, false)

    /** "Ready to play: <title>", falling back to the file name. */
    fun notificationText(e: HistoryEntry): String = "Ready to play: ${e.title?.trim()?.ifEmpty { null } ?: e.name}"

    /** The history entry a play request names, or null when it was removed meanwhile. */
    fun find(id: Long, entries: List<HistoryEntry>): HistoryEntry? = entries.firstOrNull { it.id == id }

    /** The history id in a "Ready to play" intent, or null for any other intent. */
    fun historyId(action: String?, id: Long): Long? = if (action == ACTION && id >= 0) id else null

    /** Notification id for an entry: one per file, clear of the download service's ids. */
    fun notificationId(historyId: Long): Int = 1000 + (historyId % 1_000_000).toInt().let { if (it < 0) -it else it }

    // ---- Android side ----

    /** True while MainActivity is resumed (set in onResume and onPause). */
    @Volatile var appResumed = false

    private val _pending = MutableStateFlow<Long?>(null)
    /** A history id waiting to be played by the shell the next time it is resumed. */
    val pending: StateFlow<Long?> = _pending.asStateFlow()

    fun request(historyId: Long) { _pending.value = historyId }

    /** Takes the waiting request, so it is played once. */
    fun take(): Long? = _pending.getAndUpdate { null }

    /** Called by [Downloads] when a flagged row is saved; [entry] is its first playable file, if any. */
    fun finished(ctx: Context, entry: HistoryEntry?) {
        when (decide(entry != null, appResumed, DownloadService.canNotify(ctx))) {
            Action.PlayNow -> request(entry!!.id)
            Action.Notify -> notify(ctx, entry!!)
            Action.Nothing -> Unit
        }
    }

    private fun notify(ctx: Context, e: HistoryEntry) {
        DownloadService.channels(ctx)
        val id = notificationId(e.id)
        val open = Intent(ctx, MainActivity::class.java).setAction(ACTION).putExtra(EXTRA_HISTORY_ID, e.id)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val pi = PendingIntent.getActivity(ctx, id, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = NotificationCompat.Builder(ctx, DownloadService.DONE_CH).setSmallIcon(R.drawable.ic_notify)
            .setContentTitle(notificationText(e)).setContentText("Tap to play")
            .setContentIntent(pi).setAutoCancel(true).build()
        runCatching { ctx.getSystemService(NotificationManager::class.java).notify(id, n) }
    }
}
