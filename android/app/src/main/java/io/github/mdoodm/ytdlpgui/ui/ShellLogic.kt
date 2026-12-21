package io.github.mdoodm.ytdlpgui.ui

import io.github.mdoodm.ytdlpgui.UpdateState

/*
 * Pure rules behind the shell, kept free of Compose and Android types so JVM tests cover them: the top-level
 * destinations and their routes, where the update banner may appear and what it says, and the player's
 * predictive-back shrink.
 */

/** The three top-level destinations. [route] is the navigation-compose route; [label] is the nav bar label. */
internal enum class Tab(val route: String, val label: String, val title: String) {
    Queue("queue", "Queue", "Queue"),
    History("history", "History", "History"),
    Settings("settings", "Settings", "Settings");

    /** The wordmark is the Queue's title only; History and Settings get a plain title. */
    val showsWordmark get() = this == Queue

    /** The update banner sits on the Queue and Settings only, never on History (review M8). */
    val showsUpdateBanner get() = this != History

    companion object {
        /** The start destination: back from any other tab returns here, and back from here leaves the app. */
        val Start = Queue

        /** The tab for a route, or for a nested route under it ("settings/cookies" is Settings). Unknown: Queue. */
        fun of(route: String?): Tab {
            val head = route?.substringBefore('/')?.substringBefore('?')
            return entries.firstOrNull { it.route == head } ?: Start
        }
    }
}

/** What the update banner shows. [failed] picks the Fail edge; everything else uses Signal. */
internal data class UpdateBanner(
    val message: String,
    val action: Action?,
    val failed: Boolean,
    /** 0..100 while downloading, else null. */
    val percent: Int? = null,
    val dismissible: Boolean = true,
) {
    enum class Action(val label: String) { Download("Download"), Install("Install"), Retry("Try again") }
}

/**
 * The banner for [s], or null when nothing belongs there. Only Available, Downloading, Ready and Failed show.
 * UpToDate is a success, so it never shows here (and so never in the failure colour); Idle and Checking show nothing.
 */
internal fun updateBanner(s: UpdateState): UpdateBanner? = when (s) {
    is UpdateState.Available -> UpdateBanner("Version ${s.rel.version} is available.", UpdateBanner.Action.Download, failed = false)
    is UpdateState.Downloading -> UpdateBanner("Downloading version ${s.rel.version}…", null, failed = false,
        percent = s.percent.coerceIn(0, 100), dismissible = false)
    is UpdateState.Ready -> UpdateBanner("Version ${s.rel.version} is ready to install.", UpdateBanner.Action.Install, failed = false)
    is UpdateState.Failed -> UpdateBanner(s.message, UpdateBanner.Action.Retry, failed = true)
    is UpdateState.UpToDate, UpdateState.Idle, UpdateState.Checking -> null
}

/** The one-off snackbar for a check the person asked for that found nothing new; null otherwise. */
internal fun upToDateMessage(s: UpdateState): String? =
    if (s is UpdateState.UpToDate && s.manual) "You're up to date (${s.version})." else null

/** The full player while a predictive back gesture collapses it: [progress] 0..1 from the system. */
internal object CollapseMotion {
    /** Shrinks to 90 % at the end of the gesture, as the review specifies. */
    fun scale(progress: Float) = 1f - 0.1f * progress.coerceIn(0f, 1f)

    /** Fraction of the screen height the player slides down, towards the mini-player. */
    fun drop(progress: Float) = 0.15f * progress.coerceIn(0f, 1f)
}

/** Keep the screen awake only while a video is actually playing; paused video and audio let it sleep. */
internal fun keepScreenOn(video: Boolean, playing: Boolean) = video && playing
