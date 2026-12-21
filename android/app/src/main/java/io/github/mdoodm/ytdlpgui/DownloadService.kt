package io.github.mdoodm.ytdlpgui

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Keeps the process alive and shows progress while downloads run. Samsung's One UI (and every Android since 8)
 * freezes background apps, so downloads only survive screen-off as a foreground service.
 */
class DownloadService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var watcher: Job? = null
    private var lastStartId = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        channels(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Every start promises startForeground, including one that arrives while a finish() is still stopping it.
        goForeground(build("Starting…", 0, true))
        running = true
        lastStartId = startId
        if (watcher == null) watcher = scope.launch {
            Downloads.items.collect { list ->
                val active = list.filter { it.state == State.RUNNING }
                // Rows waiting only for Wi-Fi are idle: stop rather than sit in the foreground until Android's
                // dataSync time limit stops them.
                val queued = list.count { it.state == State.QUEUED && (it.wait != Wait.WIFI || it.mobileDataOk) }
                if (!serviceNeeded(list)) {
                    finish()
                } else {
                    val avg = if (active.isEmpty()) 0 else (active.sumOf { it.progress.toDouble() } / active.size * 100).toInt()
                    val text = "${active.size} downloading" + if (queued > 0) ", $queued waiting" else ""
                    getSystemService(NotificationManager::class.java).notify(ONGOING, build(text, avg, active.isEmpty()))
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun finish() {
        val done = Downloads.takeBatch()
        val p = Downloads.prefs
        if (done > 0 && p.notify && canNotify(this)) {
            // The notification replaces the previous one, so it counts that one's downloads too until it is seen.
            val total = FinishedNote.total(p.finishedUnseen, done)
            p.finishedUnseen = total
            val dismissed = PendingIntent.getBroadcast(this, 0, Intent(this, FinishedSeen::class.java), PendingIntent.FLAG_IMMUTABLE)
            val n = NotificationCompat.Builder(this, DONE_CH).setSmallIcon(R.drawable.ic_notify)
                .setContentTitle("Downloads finished")
                .setContentText(FinishedNote.text(total))
                .setContentIntent(open()).setDeleteIntent(dismissed).setAutoCancel(true).build()
            getSystemService(NotificationManager::class.java).notify(FINISHED, n)
        }
        running = false
        stopForeground(STOP_FOREGROUND_REMOVE)
        // Only if no newer start came in meanwhile; otherwise that start keeps the service going.
        stopSelf(lastStartId)
    }

    /** Android 15+ ends dataSync services after about six hours; stop cleanly instead of being killed. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        running = false
        Downloads.stopAll()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() { running = false; scope.cancel(); super.onDestroy() }

    private fun goForeground(n: Notification) {
        if (android.os.Build.VERSION.SDK_INT >= 29) startForeground(ONGOING, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else startForeground(ONGOING, n)
    }

    private fun open() = PendingIntent.getActivity(
        this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private fun build(text: String, pct: Int, indeterminate: Boolean) =
        NotificationCompat.Builder(this, PROGRESS_CH).setSmallIcon(R.drawable.ic_notify)
            .setContentTitle("YT-DLP GUI").setContentText(text).setOngoing(true).setOnlyAlertOnce(true)
            .setProgress(100, pct, indeterminate).setContentIntent(open())
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(0, "Stop all", PendingIntent.getService(this, 1, Intent(this, StopReceiverService::class.java), PendingIntent.FLAG_IMMUTABLE))
            .build()

    companion object {
        const val PROGRESS_CH = "progress"
        const val DONE_CH = "done"
        const val ONGOING = 1
        const val FINISHED = 2

        /** True from a start until the service stops itself; [Downloads] only starts it when this is false. */
        @Volatile var running = false
            private set

        fun channels(ctx: Context) {
            val nm = ctx.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel(PROGRESS_CH, "Download progress", NotificationManager.IMPORTANCE_LOW))
            nm.createNotificationChannel(NotificationChannel(DONE_CH, "Finished downloads", NotificationManager.IMPORTANCE_DEFAULT))
        }

        fun canNotify(ctx: Context) = android.os.Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

        /** The person has seen the finished downloads (opened the app): clear the notification and start counting again. */
        fun finishedSeen(ctx: Context) {
            Downloads.prefs.finishedUnseen = 0
            ctx.getSystemService(NotificationManager::class.java).cancel(FINISHED)
        }
    }
}

/** The "Downloads finished" text. It covers every download saved since the notification was last dismissed or opened. Pure. */
internal object FinishedNote {
    fun total(unseen: Int, batch: Int): Int = unseen.coerceAtLeast(0) + batch
    fun text(n: Int): String = if (n == 1) "1 download saved to Downloads/yt-dlp GUI" else "$n downloads saved to Downloads/yt-dlp GUI"
}

/** The "Downloads finished" notification was swiped away: the next one counts from zero. */
class FinishedSeen : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) { Downloads.prefs.finishedUnseen = 0 }
}

/** Tiny service so the "Stop all" notification button works without an activity. */
class StopReceiverService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Downloads.stopAll(); stopSelf(); return START_NOT_STICKY
    }
}
