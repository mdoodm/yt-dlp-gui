package io.github.mdoodm.ytdlpgui

/*
 * Pure download-option logic: no Android types, so it runs in JVM unit tests.
 * The yt-dlp arguments mirror the desktop app's _download_args() where they apply on a phone.
 */

/** Maximum video height, or audio only. */
enum class Quality(val label: String, val height: Int?) {
    BEST("Best", null), P1080("1080p", 1080), P720("720p", 720), P480("480p", 480), P360("360p", 360), AUDIO("Audio only", null);
}

/** Audio formats offered for "Audio only" (the desktop's list minus wav, aac and vorbis). */
enum class AudioFormat(val label: String, val arg: String) {
    MP3("MP3", "mp3"), M4A("M4A", "m4a"), OPUS("Opus", "opus"), FLAC("FLAC", "flac"), BEST("Original", "best");
}

/** What to download for one link. Stored per queued link and in history as a short string. */
data class Choice(val quality: Quality = Quality.BEST, val audio: AudioFormat = AudioFormat.MP3) {
    val label: String get() = if (quality == Quality.AUDIO) "${audio.label} audio" else quality.label

    fun encode(): String = if (quality == Quality.AUDIO) "AUDIO:${audio.name}" else quality.name

    companion object {
        /** Reads [encode]d values and the 1.1.0 "preset" names (BEST, P1080, P720, MP3, M4A). Unknown -> null. */
        fun decode(s: String?): Choice? {
            if (s.isNullOrBlank()) return null
            return when (s) {
                "MP3" -> Choice(Quality.AUDIO, AudioFormat.MP3)
                "M4A" -> Choice(Quality.AUDIO, AudioFormat.M4A)
                else -> {
                    val parts = s.split(':', limit = 2)
                    val q = Quality.entries.firstOrNull { it.name == parts[0] } ?: return null
                    val a = parts.getOrNull(1)?.let { n -> AudioFormat.entries.firstOrNull { it.name == n } } ?: AudioFormat.MP3
                    Choice(q, a)
                }
            }
        }
    }
}

enum class SponsorMode(val label: String) { OFF("Off"), MARK("Mark as chapters"), REMOVE("Remove segments") }

/** SponsorBlock categories (the desktop's list) with plain labels. */
val SPONSOR_CATEGORIES = linkedMapOf(
    "sponsor" to "Sponsor", "intro" to "Intro", "outro" to "Outro", "selfpromo" to "Self-promotion",
    "interaction" to "Like/subscribe reminder", "preview" to "Preview", "music_offtopic" to "Non-music part", "filler" to "Filler",
)

enum class PlaylistMode(val label: String) { SINGLE("Single video"), AUTO("Auto"), WHOLE("Whole playlist") }

/** Subtitle conversion targets; "" keeps the original format. */
val SUB_FORMATS = listOf("" to "Original", "srt" to "SRT", "vtt" to "VTT", "ass" to "ASS")

/** Filename templates: the desktop's list, with the title capped at 150 bytes so Android paths never get too long. */
val TEMPLATES = listOf(
    "%(title).150B [%(id)s].%(ext)s",
    "%(title).150B.%(ext)s",
    "%(uploader)s/%(title).150B.%(ext)s",
    "%(playlist_title)s/%(playlist_index)03d - %(title).150B.%(ext)s",
    "%(upload_date>%Y-%m-%d)s - %(title).150B.%(ext)s",
)

/** Everything from Settings that shapes the yt-dlp command. Defaults match the desktop's defaults. */
data class DlOptions(
    val subs: Boolean = false,
    val autoSubs: Boolean = false,
    val subLangs: String = "en.*",
    val embedSubs: Boolean = true,
    val subFormat: String = "",
    val embedMetadata: Boolean = true,
    val embedThumbnail: Boolean = false,
    val sponsor: SponsorMode = SponsorMode.OFF,
    val sponsorCats: Set<String> = setOf("sponsor"),
    val playlist: PlaylistMode = PlaylistMode.SINGLE,
    val template: String = TEMPLATES[0],
    val rateLimit: String = "",
    val retries: String = "10",
    val fragments: Int = 1,
    val proxy: String = "",
    val extraArgs: String = "",
)

object Args {
    private val RATE = Regex("""^\d+(\.\d+)?[KkMmGg]?$""")
    private val RETRIES = Regex("""^(\d+|infinite)$""")

    fun validRate(s: String) = s.isBlank() || RATE.matches(s.trim())
    fun validRetries(s: String) = s.isBlank() || RETRIES.matches(s.trim())

    /** A template that stays inside the download folder: relative, no "..", ends with an extension field. */
    fun validTemplate(s: String): Boolean {
        val t = s.trim()
        return t.isNotEmpty() && !t.startsWith("/") && t.split('/').none { it == ".." || it.isEmpty() } && "%(ext)s" in t
    }

    /** The format part: the desktop's video and audio modes with H.264/AAC preferred and an mp4 container. */
    fun format(c: Choice): List<String> =
        if (c.quality == Quality.AUDIO) listOf("-f", "ba/b", "-x", "--audio-format", c.audio.arg, "--audio-quality", "0")
        else {
            val h = c.quality.height
            listOf("-f", if (h == null) "bv*+ba/b" else "bv*[height<=$h]+ba/b[height<=$h]",
                "-S", "vcodec:h264,res,acodec:m4a", "--merge-output-format", "mp4")
        }

    /**
     * The full option list for one download (without the URL). [dir] is the private folder yt-dlp writes into;
     * [cookies] is the imported cookies.txt, if any.
     */
    fun build(o: DlOptions, c: Choice, dir: String, cookies: String? = null): List<String> {
        val a = mutableListOf<String>()
        val template = o.template.trim().takeIf { validTemplate(it) } ?: TEMPLATES[0]
        a += listOf("-o", "$dir/$template", "--no-mtime", "--newline")
        a += format(c)

        val audio = c.quality == Quality.AUDIO
        if (o.subs) {
            a += "--write-subs"
            if (o.autoSubs) a += "--write-auto-subs"
            if (o.embedSubs && !audio) a += "--embed-subs"
            a += listOf("--sub-langs", o.subLangs.trim().ifEmpty { "en.*" })
            if (o.subFormat.isNotEmpty()) a += listOf("--convert-subs", o.subFormat)
        }

        if (o.embedMetadata) a += "--embed-metadata"
        if (o.embedThumbnail) a += "--embed-thumbnail"

        val cats = SPONSOR_CATEGORIES.keys.filter { it in o.sponsorCats }
        if (o.sponsor != SponsorMode.OFF && cats.isNotEmpty()) {
            a += listOf(if (o.sponsor == SponsorMode.MARK) "--sponsorblock-mark" else "--sponsorblock-remove", cats.joinToString(","))
        }

        when (o.playlist) {
            PlaylistMode.SINGLE -> a += "--no-playlist"
            PlaylistMode.WHOLE -> a += "--yes-playlist"
            PlaylistMode.AUTO -> Unit
        }

        if (o.rateLimit.isNotBlank() && validRate(o.rateLimit)) a += listOf("-r", o.rateLimit.trim())
        if (o.retries.isNotBlank() && validRetries(o.retries) && o.retries.trim() != "10") a += listOf("-R", o.retries.trim())
        if (o.fragments > 1) a += listOf("-N", o.fragments.toString())
        a += network(o, cookies)
        a += split(o.extraArgs)
        return a
    }

    /** Options that also apply when reading a link's title (the desktop's _common_args). */
    fun network(o: DlOptions, cookies: String?): List<String> {
        val a = mutableListOf<String>()
        if (o.proxy.isNotBlank()) a += listOf("--proxy", o.proxy.trim())
        if (cookies != null) a += listOf("--cookies", cookies)
        return a
    }

    /** Splits "extra arguments" like a POSIX shell would for quotes and backslashes (no variables or globs). */
    fun split(s: String): List<String> {
        val out = mutableListOf<String>()
        val cur = StringBuilder()
        var started = false
        var quote: Char? = null
        var i = 0
        while (i < s.length) {
            val ch = s[i]
            when {
                quote == '\'' -> if (ch == '\'') quote = null else cur.append(ch)
                quote == '"' -> when {
                    ch == '"' -> quote = null
                    ch == '\\' && i + 1 < s.length && s[i + 1] in "\"\\$`" -> { cur.append(s[i + 1]); i++ }
                    else -> cur.append(ch)
                }
                ch == '\'' || ch == '"' -> { quote = ch; started = true }
                ch == '\\' && i + 1 < s.length -> { cur.append(s[i + 1]); started = true; i++ }
                ch.isWhitespace() -> if (started) { out += cur.toString(); cur.clear(); started = false }
                else -> { cur.append(ch); started = true }
            }
            i++
        }
        if (started || quote != null) out += cur.toString()
        return out
    }

    /** A Netscape cookies.txt has the header comment or at least one 7-field, tab-separated line. */
    fun looksLikeCookies(text: String): Boolean =
        text.lineSequence().take(2000).any { line ->
            line.startsWith("# Netscape HTTP Cookie File") || line.startsWith("# HTTP Cookie File") ||
                (!line.startsWith("#") && line.split('\t').size >= 7)
        }
}

/**
 * A comparable key for a link, so "already downloaded" spots the same video behind different URL shapes:
 * YouTube watch, youtu.be, shorts, music and mobile links reduce to the video ID; other links lose the scheme,
 * "www."/"m." and trailing slashes. Tracking parameters are ignored ([cleanLink]), whatever the setting, so a link
 * shared with `?si=A` matches the same link shared later with `?si=B`.
 */
fun linkKey(url: String): String {
    val u = cleanLink(url.trim())
    val yt = Regex("""^https?://(?:www\.|m\.|music\.)?(?:youtube\.com/(?:watch\?(?:.*&)?v=|shorts/|live/|embed/)|youtu\.be/)([A-Za-z0-9_-]{11})""")
    yt.find(u)?.let { return "youtube:" + it.groupValues[1] }
    val rest = u.replace(Regex("""^https?://"""), "").replace(Regex("""^(?i)(www\.|m\.)"""), "").substringBefore('#').trimEnd('/')
    val host = rest.substringBefore('/')
    return host.lowercase() + rest.substring(host.length)   // paths can be case-sensitive; hosts are not
}

/** Every choice, in menu order: video qualities, then audio formats. */
val ALL_CHOICES: List<Choice> =
    Quality.entries.filter { it != Quality.AUDIO }.map { Choice(it) } + AudioFormat.entries.map { Choice(Quality.AUDIO, it) }

/** "980 B", "12.3 MB", "1.40 GB". */
fun fmtSize(bytes: Long): String {
    if (bytes < 1024) return "$bytes B"
    val units = listOf("KB", "MB", "GB", "TB")
    var v = bytes / 1024.0
    var i = 0
    while (v >= 1024 && i < units.size - 1) { v /= 1024; i++ }
    return if (v >= 100 || i == 0) "%.0f %s".format(java.util.Locale.ROOT, v, units[i]) else if (v >= 10) "%.1f %s".format(java.util.Locale.ROOT, v, units[i]) else "%.2f %s".format(java.util.Locale.ROOT, v, units[i])
}
