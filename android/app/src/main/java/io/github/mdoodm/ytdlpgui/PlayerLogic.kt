package io.github.mdoodm.ytdlpgui

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/*
 * Pure logic behind the in-app player, kept free of Android and Media3 types so it is covered by JVM tests:
 * which history entries can be played and in what order, where to resume, which subtitle files belong to a
 * video, and how times are shown.
 */

/**
 * Media file types by extension. Anything else in history (e.g. a .description file) is not queued. The OTHER types are
 * media the in-app player has no reader for: they are listed, and open in another app.
 */
object MediaKind {
    private val VIDEO = setOf("mp4", "m4v", "mkv", "webm", "mov", "3gp", "3g2", "ts", "mts", "m2ts", "flv", "avi", "mpg", "mpeg", "vob")
    private val VIDEO_OTHER = setOf("wmv", "asf", "ogv", "rm", "rmvb")
    private val AUDIO = setOf("m4a", "mp3", "opus", "ogg", "oga", "flac", "wav", "aac", "mka", "alac", "weba", "m4b", "amr", "ac3")
    private val AUDIO_OTHER = setOf("wma", "ape", "aiff", "aif", "dsf", "wv")

    fun ext(name: String) = name.substringAfterLast('.', "").lowercase()
    fun isVideo(name: String) = ext(name).let { it in VIDEO || it in VIDEO_OTHER }
    fun isAudio(name: String) = ext(name).let { it in AUDIO || it in AUDIO_OTHER }
    fun isMedia(name: String) = isVideo(name) || isAudio(name)
    /** True when the in-app player can try it. */
    fun playable(name: String) = ext(name).let { it in VIDEO || it in AUDIO }
}

/** Why an item failed, as the sentence part after its name. [code] is Media3's PlaybackException error code. */
object PlayErrors {
    fun reason(code: Int, denied: Boolean): String = when {
        denied || code == 2006 -> "Android won't let this app read it"   // ERROR_CODE_IO_NO_PERMISSION
        code == 2005 -> "it was moved or deleted"                        // ERROR_CODE_IO_FILE_NOT_FOUND
        code in 2000..2999 -> "it couldn't be read"
        code in 3000..3999 -> "it's damaged or in a format the player can't read"
        code in 4000..4999 -> "this phone can't decode it"
        else -> "the player hit an error"
    }

    /** [skipped] when the queue moves on to the next item, false when playback stops on the item that was asked for. */
    fun message(name: String, code: Int, denied: Boolean, skipped: Boolean): String =
        (if (skipped) "Skipped " else "Can't play ") + short(name) + ": " + reason(code, denied) + "."

    /** For a file that plays only in part because the phone lacks a decoder; null when nothing is missing. */
    fun partial(name: String, videoMissing: Boolean, audioMissing: Boolean): String? = when {
        videoMissing && audioMissing -> "This phone can't decode ${short(name)}. Try Open with."
        videoMissing -> "${short(name)} has no picture this player can show. Try Open with."
        audioMissing -> "This phone can't decode the sound in ${short(name)}. Try Open with."
        else -> null
    }

    private fun short(name: String) = "\u201c" + (if (name.length > 40) name.take(39).trimEnd() + "\u2026" else name) + "\u201d"
}

/** The play queue: playable history entries of the same kind as the start item, in history order (newest first). */
data class PlayQueue(val items: List<HistoryEntry>, val start: Int) {
    companion object {
        /** The most items queued before and after the start item, so a big library isn't loaded on every tap. */
        const val BEFORE = 100
        const val AFTER = 300

        /**
         * The queue for [startId]: only entries of the same kind (audio with audio, video with video), so an
         * album or podcast never runs on into a video and the other way round. Null when [startId] is not in
         * [entries] or can't be played.
         */
        fun build(entries: List<HistoryEntry>, startId: Long): PlayQueue? {
            val first = entries.firstOrNull { it.id == startId }?.takeIf { MediaKind.playable(it.name) } ?: return null
            val video = MediaKind.isVideo(first.name)
            val items = entries.filter { MediaKind.playable(it.name) && MediaKind.isVideo(it.name) == video }
            val start = items.indexOfFirst { it.id == startId }
            if (start < 0) return null
            val from = (start - BEFORE).coerceAtLeast(0)
            return PlayQueue(items.subList(from, minOf(items.size, start + AFTER + 1)).toList(), start - from)
        }

        /**
         * The queue to resume after playback stopped (a Bluetooth or headset Play with nothing loaded): the
         * same-kind history again, starting at the item played last. Null when nothing was played or it is gone.
         */
        fun resume(entries: List<HistoryEntry>, lastId: Long?): PlayQueue? = lastId?.let { build(entries, it) }
    }
}

/**
 * The resume rule, used when an item is tapped and when the queue advances to it: a saved position counts only
 * when it is at least [MIN_MS] in and at least [END_MS] or [END_FRACTION] of the duration (whichever is more)
 * before the end. Anything else starts at 0. An unknown duration (0 or less) only checks the start.
 */
object Resume {
    const val MIN_MS = 5_000L
    const val END_MS = 10_000L
    const val END_FRACTION = 0.05

    fun usable(positionMs: Long, durationMs: Long): Boolean {
        if (positionMs < MIN_MS) return false
        if (durationMs <= 0) return true
        val margin = maxOf(END_MS, (durationMs * END_FRACTION).toLong())
        return positionMs <= durationMs - margin
    }

    /** Where to start: [positionMs] when [usable], else 0. */
    fun startAt(positionMs: Long, durationMs: Long): Long = if (usable(positionMs, durationMs)) positionMs else 0L
}

/**
 * Where to resume each history entry, by id, with the duration seen when it was saved. Positions that fail
 * [Resume.usable] are not kept, and [get] applies the rule again, so a finished item starts over next time.
 */
class ResumeBook(private val max: Int = 300) {
    private data class Mark(val pos: Long, val dur: Long)
    private val map = LinkedHashMap<Long, Mark>()
    /** Ids whose file was deleted. Ids never repeat, so a late save for one of them is dropped, not recorded. */
    private val gone = HashSet<Long>()

    val size get() = map.size

    /** The position to start [id] at: the saved one if [Resume.usable], else 0. */
    fun get(id: Long): Long = map[id]?.let { Resume.startAt(it.pos, it.dur) } ?: 0L

    /** Records [positionMs] of [durationMs] (0 or less when unknown). Returns true when the book changed. */
    fun update(id: Long, positionMs: Long, durationMs: Long): Boolean {
        if (id in gone) return false
        if (!Resume.usable(positionMs, durationMs)) return map.remove(id) != null
        val mark = Mark(positionMs, durationMs.coerceAtLeast(0))
        if (map[id] == mark) return false
        map.remove(id)
        map[id] = mark                 // newest last, so the oldest is dropped first
        while (map.size > max) map.remove(map.keys.first())
        return true
    }

    fun finish(id: Long): Boolean = map.remove(id) != null

    /** [id]'s file was deleted: drop its mark and ignore any later [update] for it. Returns true when the book changed. */
    fun forget(id: Long): Boolean { gone += id; return map.remove(id) != null }

    fun isForgotten(id: Long) = id in gone

    /** {"id": position} when the duration is unknown (the old format), else {"id": [position, duration]}. */
    fun encode(): String = JSONObject().also { o ->
        map.forEach { (k, v) -> o.put(k.toString(), if (v.dur > 0) JSONArray().put(v.pos).put(v.dur) else v.pos) }
    }.toString()

    companion object {
        fun decode(text: String, max: Int = 300): ResumeBook {
            val b = ResumeBook(max)
            runCatching {
                val o = JSONObject(text)
                o.keys().forEach { k ->
                    runCatching {
                        val a = o.optJSONArray(k)
                        b.map[k.toLong()] = if (a != null) Mark(a.getLong(0), a.optLong(1, 0)) else Mark(o.getLong(k), 0)
                    }
                }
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
        if (last == id || book.isForgotten(id)) return
        last = id
        val f = lastFile ?: return
        runCatching { val tmp = File(f.parentFile, f.name + ".tmp"); tmp.writeText(id.toString()); tmp.renameTo(f) }
    }

    @Synchronized fun get(id: Long) = book.get(id)
    @Synchronized fun update(id: Long, positionMs: Long, durationMs: Long) { if (book.update(id, positionMs, durationMs)) save() }
    @Synchronized fun finish(id: Long) { if (book.finish(id)) save() }

    /**
     * [id]'s file was deleted: drop its position, stop it being the last played item, and ignore the saves the
     * playback service may still make for it while it handles the removal.
     */
    @Synchronized fun forget(id: Long) {
        if (book.forget(id)) save()
        if (last == id) {
            last = null
            lastFile?.let { runCatching { it.delete() } }
        }
    }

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

/**
 * Sizes for the full player, kept pure so the JVM tests can check them. Every length is in one unit (the screen
 * passes pixels or dp, never a mix), except [sidePane], which takes and returns dp.
 */
object PlayerLayout {
    /** A width × height box. */
    data class Size(val width: Float, val height: Float)

    /** Width / height of the media box: the video's own (clamped to 0.5..2.4), 16:9 until known, 1:1 for cover art. */
    fun ratio(video: Boolean, videoWidth: Int, videoHeight: Int): Float = when {
        video && videoWidth > 0 && videoHeight > 0 -> (videoWidth.toFloat() / videoHeight).coerceIn(0.5f, 2.4f)
        video -> 16f / 9
        else -> 1f
    }

    /** Two panes (media left, controls right) whenever the window is wider than it is tall. */
    fun isWide(width: Float, height: Float): Boolean = width > height

    /** The largest box of [ratio] that fits inside [maxWidth] × [maxHeight]; never negative. */
    fun fit(maxWidth: Float, maxHeight: Float, ratio: Float): Size {
        val w = maxWidth.coerceAtLeast(0f); val h = maxHeight.coerceAtLeast(0f)
        if (ratio <= 0f || w == 0f || h == 0f) return Size(0f, 0f)
        return if (w / h > ratio) Size(h * ratio, h) else Size(w, w / ratio)
    }

    /** Width in dp of the controls pane in the two-pane layout: 40 % of the window, 320 to 440 dp, never over half. */
    fun sidePane(windowWidthDp: Float): Float = (windowWidthDp * 0.4f).coerceIn(320f, 440f).coerceAtMost(windowWidthDp / 2)

    /**
     * Portrait: the media gets at least this much height even when the controls are tall (a large font), a
     * quarter of [height] or less if the media is smaller than that at full [width].
     */
    fun portraitMinMedia(width: Float, height: Float, ratio: Float): Float = minOf(fit(width, height, ratio).height, height * 0.25f)

    /**
     * Portrait: the most height the controls may take of [height] (the space under the top bar, without the media's
     * padding). When they need more, they scroll inside this height.
     */
    fun portraitControlsMax(width: Float, height: Float, ratio: Float): Float =
        (height - portraitMinMedia(width, height, ratio)).coerceAtLeast(0f)

    /** Portrait: the media box once the controls are measured at [controlsHeight]: what is left, at its aspect ratio. */
    fun portraitMedia(width: Float, height: Float, controlsHeight: Float, ratio: Float): Size =
        fit(width, height - controlsHeight.coerceAtMost(portraitControlsMax(width, height, ratio)), ratio)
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

/** Size limits for the mini-player, so a large font never lets it take over the screen. */
object MiniLayout {
    /** Its usual height, and the least: room for a 48 dp button with padding. */
    const val MIN_DP = 64f

    /** The most it may grow to, whatever the font size. */
    const val MAX_DP = 96f

    /** The tallest it may be on a screen [screenHeightDp] tall: an eighth of the screen, between [MIN_DP] and [MAX_DP]. */
    fun maxHeight(screenHeightDp: Float): Float = (screenHeightDp / 8f).coerceIn(MIN_DP, MAX_DP)
}
