package io.github.mdoodm.ytdlpgui

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.provider.Settings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** A published Android build on GitHub: a release tagged `android-vX.Y.Z` carrying the APK and SHA256SUMS.txt. */
data class AppRelease(val tag: String, val version: String, val apkUrl: String, val sumsUrl: String, val notes: String)

sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    /**
     * A check found nothing newer than [version]: a success, not a failure. [manual] is true when the person asked
     * for the check. Only [Updater.status] carries this; [Updater.state] keeps its old behaviour for older screens.
     */
    data class UpToDate(val version: String, val checkedAt: Long, val manual: Boolean) : UpdateState
    data class Available(val rel: AppRelease) : UpdateState
    data class Downloading(val rel: AppRelease, val percent: Int) : UpdateState
    data class Ready(val rel: AppRelease, val file: File) : UpdateState
    /** Something went wrong; [message] is a full sentence for display and [stage] says what was being done. */
    data class Failed(val message: String, val stage: Stage = Stage.OTHER) : UpdateState {
        enum class Stage { CHECK, DOWNLOAD, INSTALL, OTHER }
    }
}

/**
 * Updates this app from the project's GitHub releases. Android never lets an app install itself silently, so the
 * flow is: find a newer release, download the APK, verify its SHA-256 against the release's SHA256SUMS.txt, then
 * hand it to the system installer (one confirmation). The new APK must be signed with the same key as this one,
 * which Android enforces itself.
 */
object Updater {
    private const val REPO = "mdoodm/yt-dlp-gui"
    private const val APK_NAME = "yt-dlp-GUI-android.apk"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _status = MutableStateFlow<UpdateState>(UpdateState.Idle)
    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    /**
     * Every state, including [UpdateState.UpToDate] after a check that found nothing new. New screens should use
     * this and show UpToDate as a neutral or success note ("You're up to date (1.5.0)"), never as a failure.
     */
    val status: StateFlow<UpdateState> = _status.asStateFlow()
    /**
     * The older view of [status] for existing screens: a manual check that found nothing is reported as
     * [UpdateState.Failed] ("You have the latest version"), and an automatic one as [UpdateState.Idle].
     */
    val state: StateFlow<UpdateState> = _state.asStateFlow()

    private fun set(s: UpdateState) {
        _status.value = s
        _state.value = legacy(s)
    }

    /** What [state] has always shown for [s]. */
    internal fun legacy(s: UpdateState): UpdateState = when (s) {
        is UpdateState.UpToDate ->
            if (s.manual) UpdateState.Failed("You have the latest version (${s.version}).", UpdateState.Failed.Stage.CHECK) else UpdateState.Idle
        else -> s
    }

    fun currentVersion(ctx: Context): String =
        runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull().orEmpty()

    internal fun versionTuple(v: String) = Regex("""\d+""").findAll(v).map { it.value.toInt() }.take(4).toList()

    internal fun newer(candidate: String, current: String): Boolean {
        val a = versionTuple(candidate); val b = versionTuple(current)
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }; val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    private fun get(url: String, limit: Int = 8 shl 20): ByteArray {
        val c = URL(url).openConnection() as HttpURLConnection
        c.setRequestProperty("User-Agent", "yt-dlp-gui-android"); c.setRequestProperty("Accept", "application/vnd.github+json")
        c.connectTimeout = 20_000; c.readTimeout = 30_000
        if (c.responseCode != 200) error("GitHub answered ${c.responseCode}")
        return c.inputStream.use { it.readNBytes(limit) }
    }

    /** The newest Android release, or null if none exists. */
    internal fun latest(): AppRelease? {
        val arr = JSONArray(String(get("https://api.github.com/repos/$REPO/releases?per_page=30")))
        var best: AppRelease? = null
        for (i in 0 until arr.length()) {
            val r = arr.getJSONObject(i)
            val tag = r.getString("tag_name")
            if (!tag.startsWith("android-v") || r.optBoolean("draft") || r.optBoolean("prerelease")) continue
            val assets = r.getJSONArray("assets")
            val urls = (0 until assets.length()).associate { assets.getJSONObject(it).let { a -> a.getString("name") to a.getString("browser_download_url") } }
            val apk = urls[APK_NAME] ?: continue
            val sums = urls["SHA256SUMS.txt"] ?: continue
            val rel = AppRelease(tag, tag.removePrefix("android-v"), apk, sums, r.optString("body"))
            if (best == null || newer(rel.version, best.version)) best = rel
        }
        return best
    }

    fun check(ctx: Context, manual: Boolean = false) {
        val app = ctx.applicationContext
        if (_status.value is UpdateState.Checking || _status.value is UpdateState.Downloading) return
        set(UpdateState.Checking)
        scope.launch {
            try {
                val rel = latest()
                val now = System.currentTimeMillis()
                Downloads.prefs.lastAppCheck = now
                if (rel == null || !newer(rel.version, currentVersion(app))) {
                    set(UpdateState.UpToDate(currentVersion(app), now, manual))
                } else {
                    set(UpdateState.Available(rel))
                    if (Downloads.prefs.appAutoUpdate) download(app, rel)   // pre-download so installing is one tap
                }
            } catch (e: Exception) {
                set(if (manual) UpdateState.Failed("Could not check for updates: ${e.message}", UpdateState.Failed.Stage.CHECK) else UpdateState.Idle)
            }
        }
    }

    /** Called at start-up: no more often than the chosen frequency, and only when the user has automatic updates on. */
    fun checkIfDue(ctx: Context) {
        val p = Downloads.prefs
        if (p.appAutoUpdate && System.currentTimeMillis() - p.lastAppCheck >= p.updateEveryMs) check(ctx)
    }

    fun download(ctx: Context, rel: AppRelease) {
        val app = ctx.applicationContext
        set(UpdateState.Downloading(rel, 0))
        scope.launch {
            val dir = File(app.cacheDir, "update").apply { deleteRecursively(); mkdirs() }
            val out = File(dir, APK_NAME)
            try {
                val sums = String(get(rel.sumsUrl, 1 shl 20))
                val want = sums.lineSequence().map { it.trim().split(Regex("\\s+")) }
                    .firstOrNull { it.size >= 2 && it.last().trimStart('*') == APK_NAME }?.first()?.lowercase()
                    ?: error("the release has no checksum for the APK")
                val c = URL(rel.apkUrl).openConnection() as HttpURLConnection
                c.setRequestProperty("User-Agent", "yt-dlp-gui-android"); c.connectTimeout = 20_000; c.readTimeout = 30_000
                if (c.responseCode != 200) error("download answered ${c.responseCode}")
                val total = c.contentLengthLong
                val md = MessageDigest.getInstance("SHA-256")
                var done = 0L; var last = -1
                c.inputStream.use { i -> out.outputStream().use { o ->
                    val buf = ByteArray(1 shl 16)
                    while (true) {
                        val n = i.read(buf); if (n < 0) break
                        o.write(buf, 0, n); md.update(buf, 0, n); done += n
                        val pct = if (total > 0) (done * 100 / total).toInt() else 0
                        if (pct != last) { last = pct; set(UpdateState.Downloading(rel, pct)) }
                    }
                } }
                val got = md.digest().joinToString("") { "%02x".format(it) }
                if (got != want) { out.delete(); error("the download does not match its checksum") }
                set(UpdateState.Ready(rel, out))
            } catch (e: Exception) {
                out.delete()
                set(UpdateState.Failed("Update failed: ${e.message}", UpdateState.Failed.Stage.DOWNLOAD))
            }
        }
    }

    /** True when Android lets this app start installs; otherwise the user has to allow it once in system settings. */
    fun canInstall(ctx: Context) = ctx.packageManager.canRequestPackageInstalls()

    fun allowInstallsIntent(ctx: Context) =
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_USER_ACTION)

    fun install(ctx: Context, file: File) {
        val installer = ctx.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            if (android.os.Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = installer.createSession(params)
        installer.openSession(id).use { s ->
            file.inputStream().use { i -> s.openWrite("app.apk", 0, file.length()).use { o -> i.copyTo(o); s.fsync(o) } }
            val pi = PendingIntent.getBroadcast(ctx, id, Intent(ctx, InstallResult::class.java).setPackage(ctx.packageName),
                PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            s.commit(pi.intentSender)
        }
    }

    fun failed(message: String) = failed(message, UpdateState.Failed.Stage.OTHER)
    fun failed(message: String, stage: UpdateState.Failed.Stage) = set(UpdateState.Failed(message, stage))
    fun dismiss() = set(UpdateState.Idle)
}

/** Receives the installer's progress; shows the system confirmation when Android needs one. */
class InstallResult : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, -1)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm = if (android.os.Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                              else intent.getParcelableExtra(Intent.EXTRA_INTENT)
                confirm?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)?.let { ctx.startActivity(it) }
            }
            PackageInstaller.STATUS_SUCCESS -> Unit  // the app restarts into the new version
            else -> Updater.failed("Install did not finish: " + (intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "cancelled"), UpdateState.Failed.Stage.INSTALL)
        }
    }
}
