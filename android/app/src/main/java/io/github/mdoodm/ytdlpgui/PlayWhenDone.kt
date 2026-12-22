package io.github.mdoodm.ytdlpgui

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.SystemClock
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
 *
 * MainActivity is exported, so a "Ready to play" intent is only honoured for a history id this object notified about
 * ([offer] / [claim]); the ids are kept in their own preferences file, so a tap still works after process death.
 */
object PlayWhenDone {
    /** queue.json field. Older files don't have it and load as false. */
    const val JSON_KEY = "playWhenDone"
    const val ACTION = "io.github.mdoodm.ytdlpgui.PLAY_WHEN_DONE"
    const val EXTRA_HISTORY_ID = "io.github.mdoodm.ytdlpgui.PLAY_HISTORY_ID"

    enum class Action { PlayNow, Notify, Nothing }

    /** What turning the switch on does about notifications. */
    enum class SwitchNeed { Nothing, AskPermission, ShowNote }

    /** A history id waiting to be played, stamped with [SystemClock.elapsedRealtime] when it was asked for. */
    data class Request(val historyId: Long, val at: Long)

    /** A request older than this is not played on its own: the person may have long left the app meanwhile. */
    const val FRESH_MS = 10_000L

    /** How many notified ids are remembered; older ones are dropped (their notifications are long gone). */
    const val MAX_OFFERED = 20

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

    /** True when a request made at [at] may still start playback by itself at [now] (both elapsed-realtime ms). */
    fun fresh(at: Long, now: Long): Boolean = now >= at && now - at <= FRESH_MS

    /** [offered] plus [id], keeping only the newest [MAX_OFFERED] ids (history ids only grow). */
    fun withOffered(offered: Set<Long>, id: Long): Set<Long> = (offered + id).sortedDescending().take(MAX_OFFERED).toSet()

    /** The stored id set, read leniently: anything that isn't a number is ignored. */
    fun parseOffered(raw: Set<String>?): Set<Long> = raw.orEmpty().mapNotNull { it.toLongOrNull() }.toSet()

    /**
     * When the switch is on and notifications can't be shown: ask for the permission while Android still shows the
     * prompt (API 33+), otherwise explain that it only plays while the app is open.
     */
    fun switchNeed(on: Boolean, canNotify: Boolean, sdk: Int, permissionGranted: Boolean, askable: Boolean): SwitchNeed = when {
        !on || canNotify -> SwitchNeed.Nothing
        sdk >= 33 && !permissionGranted && askable -> SwitchNeed.AskPermission
        else -> SwitchNeed.ShowNote
    }

    /** Notification id for an entry: one per file, clear of the download service's ids. */
    fun notificationId(historyId: Long): Int = 1000 + (historyId % 1_000_000).toInt().let { if (it < 0) -it else it }

    // ---- Android side ----

    /** True while MainActivity is resumed (set in onResume and onPause). */
    @Volatile var appResumed = false

    private val _pending = MutableStateFlow<Request?>(null)
    /** A history id waiting to be played by the shell the next time it is resumed. */
    val pending: StateFlow<Request?> = _pending.asStateFlow()

    fun request(historyId: Long, at: Long = SystemClock.elapsedRealtime()) { _pending.value = Request(historyId, at) }

    /** Takes the waiting request, so it is played once. The shell checks [fresh] before playing it. */
    fun take(): Request? = _pending.getAndUpdate { null }

    private const val PREFS = "play_when_done"
    private const val KEY_OFFERED = "offered"
    private val lock = Any()

    private fun store(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Remembers that a "Ready to play" notification was posted for [historyId]. */
    fun offer(ctx: Context, historyId: Long) { synchronized(lock) {
        val sp = store(ctx)
        val next = withOffered(parseOffered(sp.getStringSet(KEY_OFFERED, null)), historyId)
        // Written before the notification is posted, so a tap after process death finds it.
        sp.edit().putStringSet(KEY_OFFERED, next.map { it.toString() }.toSet()).commit()
    } }

    /** True (once) when [historyId] is one this app notified about; any other id, from any other app, is refused. */
    fun claim(ctx: Context, historyId: Long): Boolean = synchronized(lock) {
        val sp = store(ctx)
        val offered = parseOffered(sp.getStringSet(KEY_OFFERED, null))
        if (historyId !in offered) return false
        sp.edit().putStringSet(KEY_OFFERED, (offered - historyId).map { it.toString() }.toSet()).commit()
        true
    }

    /** True when a notification can actually be shown: the permission (API 33+) and the app's notification switch. */
    fun notificationsOn(ctx: Context): Boolean =
        DownloadService.canNotify(ctx) && androidx.core.app.NotificationManagerCompat.from(ctx).areNotificationsEnabled()

    /** The POST_NOTIFICATIONS permission is granted (always true below API 33, where there is none). */
    fun permissionGranted(ctx: Context): Boolean = Build.VERSION.SDK_INT < 33 || DownloadService.canNotify(ctx)

    /** Called by [Downloads] when a flagged row is saved; [entry] is its first playable file, if any. */
    fun finished(ctx: Context, entry: HistoryEntry?) {
        when (decide(entry != null, appResumed, notificationsOn(ctx))) {
            Action.PlayNow -> request(entry!!.id)
            Action.Notify -> notify(ctx, entry!!)
            Action.Nothing -> Unit
        }
    }

    private fun notify(ctx: Context, e: HistoryEntry) {
        offer(ctx, e.id)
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
