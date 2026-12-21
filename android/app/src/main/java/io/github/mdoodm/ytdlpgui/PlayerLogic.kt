package io.github.mdoodm.ytdlpgui

import org.json.JSONObject
import java.io.File

/*
 * Pure logic behind the in-app player, kept free of Android and Media3 types so it is covered by JVM tests:
 * which history entries can be played and in what order, where to resume, which subtitle files belong to a
 * video, and how times are shown.
 */

/** Media file types by extension. Anything else in history (e.g. a .description file) is not queued. */
object MediaKind {
    private val VIDEO = setOf("mp4", "m4v", "mkv", "webm", "mov", "3gp", "ts", "flv", "avi")
    private val AUDIO = setOf("m4a", "mp3", "opus", "ogg", "oga", "flac", "wav", "aac", "mka", "alac", "weba")

    fun ext(name: String) = name.substringAfterLast('.', "").lowercase()
    fun isVideo(name: String) = ext(name) in VIDEO
    fun isAudio(name: String) = ext(name) in AUDIO
    fun playable(name: String) = isVideo(name) || isAudio(name)
}

/** The play queue: every playable history entry in history order (newest first), starting at [start]. */
data class PlayQueue(val items: List<HistoryEntry>, val start: Int) {
    companion object {
        /** Null when [startId] is not in [entries] or can't be played. */
        fun build(entries: List<HistoryEntry>, startId: Long): PlayQueue? {
            val items = entries.filter { MediaKind.playable(it.name) }
            val start = items.indexOfFirst { it.id == startId }
            return if (start < 0) null else PlayQueue(items, start)
        }

        /**
         * The queue to resume after playback stopped (a Bluetooth or headset Play with nothing loaded): the
         * whole history again, starting at the item played last. Null when nothing was played or it is gone.
         */
        fun resume(entries: List<HistoryEntry>, lastId: Long?): PlayQueue? = lastId?.let { build(entries, it) }
    }
}

/**
 * Where to resume each history entry, by id. Positions near the start or the end are not kept, so a
 * finished item starts over next time.
 */
class ResumeBook(private val max: Int = 300) {
    private val map = LinkedHashMap<Long, Long>()

    val size get() = map.size
    fun get(id: Long): Long = map[id] ?: 0L

    /** Records [positionMs] of [durationMs] (0 or less when unknown). Returns true when the book changed. */
    fun update(id: Long, positionMs: Long, durationMs: Long): Boolean {
        val keep = positionMs >= MIN_MS && !(durationMs > 0 && (positionMs >= durationMs - END_MS || positionMs >= durationMs * 0.97))
        if (!keep) return map.remove(id) != null
        if (map[id] == positionMs) return false
        map.remove(id)
        map[id] = positionMs           // newest last, so the oldest is dropped first
        while (map.size > max) map.remove(map.keys.first())
        return true
    }

    fun finish(id: Long): Boolean = map.remove(id) != null

    fun encode(): String = JSONObject().also { o -> map.forEach { (k, v) -> o.put(k.toString(), v) } }.toString()

    companion object {
        const val MIN_MS = 5_000L
        const val END_MS = 10_000L

        fun decode(text: String, max: Int = 300): ResumeBook {
            val b = ResumeBook(max)
            runCatching {
                val o = JSONObject(text)
                o.keys().forEach { k -> runCatching { b.map[k.toLong()] = o.getLong(k) } }
            }
            return b
        }
    }
}

/**
 * [ResumeBook] kept in files/resume.json, plus the item played last in files/last_played (for playback
 * resumption). Used by the playback service and the UI in the same process.
 */
object ResumePositions {
    private var file: File? = null
    private var lastFile: File? = null
    private var book = ResumeBook()
    private var last: Long? = null

    @Synchronized fun init(dir: File) {
        file = File(dir, "resume.json")
        lastFile = File(dir, "last_played")
        book = file?.takeIf { it.exists() }?.let { runCatching { ResumeBook.decode(it.readText()) }.getOrNull() } ?: ResumeBook()
        last = lastFile?.takeIf { it.exists() }?.let { runCatching { it.readText().trim().toLong() }.getOrNull() }
    }

    /** The history id of the item played last, or null. */
    @Synchronized fun lastPlayed(): Long? = last

    @Synchronized fun setLastPlayed(id: Long) {
        if (last == id) return
        last = id
        val f = lastFile ?: return
        runCatching { val tmp = File(f.parentFile, f.name + ".tmp"); tmp.writeText(id.toString()); tmp.renameTo(f) }
    }

    @Synchronized fun get(id: Long) = book.get(id)
    @Synchronized fun update(id: Long, positionMs: Long, durationMs: Long) { if (book.update(id, positionMs, durationMs)) save() }
    @Synchronized fun finish(id: Long) { if (book.finish(id)) save() }

    private fun save() {
        val f = file ?: return
        runCatching { val tmp = File(f.parentFile, f.name + ".tmp"); tmp.writeText(book.encode()); tmp.renameTo(f) }
    }
}

/** A file in shared storage that might be a subtitle: [folder] is its relative path, e.g. "Download/yt-dlp GUI/". */
data class SubtitleCandidate(val folder: String, val name: String, val uri: String)

/** A side-car subtitle for a video. [mime] is the Media3 MIME type string; [lang] comes from the file name. */
data class Sidecar(val uri: String, val name: String, val lang: String?, val mime: String) {
    val label get() = lang ?: "Subtitles"
}

object Sidecars {
    /** Formats Media3 can load from a separate file. */
    private val MIME = mapOf(
        "srt" to "application/x-subrip", "vtt" to "text/vtt", "ass" to "text/x-ssa", "ssa" to "text/x-ssa",
        "ttml" to "application/ttml+xml",
    )
    private val LANG = Regex("[A-Za-z]{2,3}([-_][A-Za-z0-9]{2,8})*")

    fun isSubtitle(name: String) = MediaKind.ext(name) in MIME

    /**
     * Subtitles saved next to [videoName] in [videoFolder]: same folder, named "<video base>.srt" or
     * "<video base>.<lang>.srt" as yt-dlp writes them. Sorted by language, untagged first.
     */
    fun pick(videoFolder: String, videoName: String, candidates: List<SubtitleCandidate>): List<Sidecar> {
        val folder = norm(videoFolder)
        val base = videoName.substringBeforeLast('.')
        if (base.isEmpty()) return emptyList()
        return candidates.mapNotNull { c ->
            val mime = MIME[MediaKind.ext(c.name)] ?: return@mapNotNull null
            if (norm(c.folder) != folder || !c.name.startsWith("$base.")) return@mapNotNull null
            val middle = c.name.removePrefix("$base.").substringBeforeLast('.', "")
            val lang = when {
                middle.isEmpty() -> null
                LANG.matches(middle) -> middle
                else -> return@mapNotNull null   // "Title.part2.srt" belongs to a different video "Title.part2.mp4"
            }
            Sidecar(c.uri, c.name, lang, mime)
        }.sortedWith(compareBy<Sidecar>({ it.lang != null }, { it.lang }, { it.name }))
    }

    /** "Download/yt-dlp GUI" and "Download/yt-dlp GUI/" are the same folder. */
    private fun norm(f: String) = f.trim().trim('/')
}

object TimeFmt {
    /** "0:07", "12:34" or "1:02:03"; "--:--" when unknown or negative. */
    fun clock(ms: Long): String {
        if (ms < 0) return "--:--"
        val s = ms / 1000
        val h = s / 3600; val m = s % 3600 / 60; val sec = s % 60
        return if (h > 0) "%d:%02d:%02d".format(java.util.Locale.ROOT, h, m, sec) else "%d:%02d".format(java.util.Locale.ROOT, m, sec)
    }

    /** "1×", "1.25×", "0.5×". */
    fun speed(x: Float): String = (if (x == x.toInt().toFloat()) x.toInt().toString() else "%.2f".format(java.util.Locale.ROOT, x).trimEnd('0')) + "×"

    val SPEEDS = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f)
}
