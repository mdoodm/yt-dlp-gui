package io.github.mdoodm.ytdlpgui

import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.BroadcastReceiver
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.graphics.drawable.Icon as PlatformIcon
import android.util.Rational
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.mutableStateOf
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import io.github.mdoodm.ytdlpgui.ui.AppTheme
import io.github.mdoodm.ytdlpgui.ui.Root
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val shared = mutableStateOf<String?>(null)
    private val inPip = mutableStateOf(false)

    /** Video is loaded and playing, so leaving the app should go to picture-in-picture. */
    private var pipWanted = false
    private var pipKey: Any? = null

    private val pipActions = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                ACTION_PIP_TOGGLE -> Playback.togglePlay()
                ACTION_PIP_NEXT -> Playback.controller.value?.seekToNextMediaItem()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // The manifest starts this activity in Theme.YtDlpGui.Starting (black splash, the first frame's colour), and
        // this swaps in the app theme. It must run before super.onCreate.
        installSplashScreen()
        // Android 15+ forces edge-to-edge; draw behind the bars on purpose and pad with insets. The app is dark
        // only, so the bar icons are always light, even when the system is in light mode.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        take(intent)
        // A "Ready to play" tap, once: not again when the activity is recreated or reopened from recents.
        if (savedInstanceState == null && (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) == 0) takePlay(intent)
        ContextCompat.registerReceiver(this, pipActions, IntentFilter().apply { addAction(ACTION_PIP_TOGGLE); addAction(ACTION_PIP_NEXT) },
            ContextCompat.RECEIVER_NOT_EXPORTED)
        addOnPictureInPictureModeChangedListener {
            inPip.value = it.isInPictureInPictureMode
            // Left picture-in-picture while stopped: the window was closed, not expanded. Stop the video it showed
            // (nothing is left on screen to control it) and let go of the controller.
            if (!it.isInPictureInPictureMode && lifecycle.currentState == Lifecycle.State.CREATED) {
                Playback.controller.value?.pause()
                Playback.release()
            }
        }
        lifecycleScope.launch { Playback.now.collect { updatePip(it) } }
        setContent { AppTheme { Root(shared, inPip) } }
    }

    override fun onStart() {
        super.onStart()
        Playback.connect(this)
        // Downloads that couldn't start while the app was in the background (Android 12+ refuses the service) start now.
        Downloads.onForeground()
        // Opening the app is seeing the finished downloads; the next notification counts from zero.
        DownloadService.finishedSeen(this)
    }

    // "Play when it's done" plays at once only while this screen is resumed; otherwise it posts a notification.
    override fun onResume() { super.onResume(); PlayWhenDone.appResumed = true }

    override fun onPause() { PlayWhenDone.appResumed = false; super.onPause() }

    // Releasing the controller never stops playback: the service keeps playing in the background.
    override fun onStop() { super.onStop(); if (!isInPictureInPictureMode) Playback.release() }

    override fun onDestroy() { unregisterReceiver(pipActions); Playback.release(); super.onDestroy() }

    /** Android 10 and 11 have no auto-enter, so go to picture-in-picture when the person leaves the app. */
    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (Build.VERSION.SDK_INT < 31 && pipWanted) enterPip()
    }

    /** Enters picture-in-picture. False when it couldn't (nothing loaded, or turned off for this app); the UI says so. */
    fun enterPip(): Boolean {
        if (!Playback.now.value.loaded) return false
        return runCatching { enterPictureInPictureMode(pipParams(Playback.now.value)) }.getOrDefault(false)
    }

    private fun updatePip(now: NowPlaying) {
        pipWanted = now.video && now.playing
        val key = listOf(pipWanted, now.playing, now.hasNext, now.videoWidth, now.videoHeight)
        if (key == pipKey) return
        pipKey = key
        runCatching { setPictureInPictureParams(pipParams(now)) }
    }

    private fun pipParams(now: NowPlaying): PictureInPictureParams {
        val b = PictureInPictureParams.Builder()
        if (now.videoWidth > 0 && now.videoHeight > 0) {
            val r = (now.videoWidth.toFloat() / now.videoHeight).coerceIn(0.42f, 2.39f)   // the limits Android accepts
            b.setAspectRatio(Rational((r * 1000).toInt(), 1000))
        }
        fun action(icon: Int, label: String, act: String, code: Int, enabled: Boolean = true) =
            RemoteAction(PlatformIcon.createWithResource(this, icon), label, label,
                PendingIntent.getBroadcast(this, code, Intent(act).setPackage(packageName), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
                .apply { isEnabled = enabled }
        b.setActions(listOf(
            if (now.playing) action(R.drawable.ic_pause, "Pause", ACTION_PIP_TOGGLE, 1) else action(R.drawable.ic_play, "Play", ACTION_PIP_TOGGLE, 1),
            action(R.drawable.ic_skip_next, "Next", ACTION_PIP_NEXT, 2, now.hasNext),
        ))
        if (Build.VERSION.SDK_INT >= 31) b.setAutoEnterEnabled(pipWanted).setSeamlessResizeEnabled(true)
        return b.build()
    }

    /** Fullscreen video: landscape with the system bars hidden until swiped in. */
    fun setFullscreen(on: Boolean) {
        requestedOrientation = if (on) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        WindowCompat.getInsetsController(window, window.decorView).run {
            if (on) { systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE; hide(WindowInsetsCompat.Type.systemBars()) }
            else show(WindowInsetsCompat.Type.systemBars())
        }
    }

    companion object {
        private const val ACTION_PIP_TOGGLE = "io.github.mdoodm.ytdlpgui.PIP_TOGGLE"
        private const val ACTION_PIP_NEXT = "io.github.mdoodm.ytdlpgui.PIP_NEXT"
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); take(intent); takePlay(intent) }

    /**
     * A "Ready to play" notification was tapped: the shell plays that history entry once it is resumed. This activity
     * is exported, so only an id the app itself notified about is honoured, and only once.
     */
    private fun takePlay(i: Intent?) {
        PlayWhenDone.historyId(i?.action, i?.getLongExtra(PlayWhenDone.EXTRA_HISTORY_ID, -1) ?: -1)
            ?.takeIf { PlayWhenDone.claim(this, it) }?.let { PlayWhenDone.request(it) }
    }

    private fun take(i: Intent?) {
        if (i?.action == Intent.ACTION_SEND) i.getStringExtra(Intent.EXTRA_TEXT)?.let { shared.value = it }
    }
}
