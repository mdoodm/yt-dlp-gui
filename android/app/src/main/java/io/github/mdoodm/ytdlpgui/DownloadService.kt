package io.github.mdoodm.ytdlpgui

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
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
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

/**
 * Keeps the process alive and shows progress while downloads run. Samsung's One UI (and every Android since 8)
 * freezes background apps, so downloads only survive screen-off as a foreground service.
 */
class DownloadService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var watcher: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        channels(this)
        goForeground(build("Starting…", 0, true))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (watcher == null) watcher = scope.launch {
            Downloads.items.collect { list ->
                val running = list.filter { it.state == State.RUNNING }
                val queued = list.count { it.state == State.QUEUED }
                if (running.isEmpty() && queued == 0) {
                    finish()
                } else {
                    val avg = if (running.isEmpty()) 0 else (running.sumOf { it.progress.toDouble() } / running.size * 100).toInt()
                    val text = "${running.size} downloading" + if (queued > 0) ", $queued waiting" else ""
                    getSystemService(NotificationManager::class.java).notify(ONGOING, build(text, avg, running.isEmpty()))
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun finish() {
        val done = Downloads.batchDone.value
        if (done > 0 && Downloads.prefs.notify && canNotify(this)) {
            val n = NotificationCompat.Builder(this, DONE_CH).setSmallIcon(R.drawable.ic_notify)
                .setContentTitle("Downloads finished")
                .setContentText(if (done == 1) "1 download saved to Downloads/yt-dlp GUI" else "$done downloads saved to Downloads/yt-dlp GUI")
                .setContentIntent(open()).setAutoCancel(true).build()
            getSystemService(NotificationManager::class.java).notify(FINISHED, n)
        }
        Downloads.resetBatch()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    /** Android 15+ ends dataSync services after about six hours; stop cleanly instead of being killed. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        Downloads.stopAll()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() { scope.cancel(); super.onDestroy() }

    private fun goForeground(n: Notification) {
        if (android.os.Build.VERSION.SDK_INT >= 29) startForeground(ONGOING, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else startForeground(ONGOING, n)
    }

    private fun open() = PendingIntent.getActivity(
        this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private fun build(text: String, pct: Int, indeterminate: Boolean) =
        NotificationCompat.Builder(this, PROGRESS_CH).setSmallIcon(R.drawable.ic_notify)
            .setContentTitle("yt-dlp GUI").setContentText(text).setOngoing(true).setOnlyAlertOnce(true)
            .setProgress(100, pct, indeterminate).setContentIntent(open())
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(0, "Stop all", PendingIntent.getService(this, 1, Intent(this, StopReceiverService::class.java), PendingIntent.FLAG_IMMUTABLE))
            .build()

    companion object {
        const val PROGRESS_CH = "progress"
        const val DONE_CH = "done"
        const val ONGOING = 1
        const val FINISHED = 2

        fun channels(ctx: Context) {
            val nm = ctx.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel(PROGRESS_CH, "Download progress", NotificationManager.IMPORTANCE_LOW))
            nm.createNotificationChannel(NotificationChannel(DONE_CH, "Finished downloads", NotificationManager.IMPORTANCE_DEFAULT))
        }

        fun canNotify(ctx: Context) = android.os.Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    }
}

/** Tiny service so the "Stop all" notification button works without an activity. */
class StopReceiverService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Downloads.stopAll(); stopSelf(); return START_NOT_STICKY
    }
}
