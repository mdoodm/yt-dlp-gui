package io.github.mdoodm.ytdlpgui

import java.net.URLDecoder

/**
 * Strips tracking parameters from links before they are downloaded or stored.
 *
 * Why: share links carry identifiers such as YouTube's `si=` that tie a view back to the person who
 * shared it. Sending them to the site when downloading leaks that link for no benefit, so they are
 * removed first (privacy).
 *
 * The rule: only remove parameters that are known to be tracking, per host where it matters. Never
 * guess. Anything not on the lists below is kept exactly as it was (order and encoding), as is the
 * fragment, because it may change what gets downloaded (`v`, `list`, `index`, `t`, `start`, ...).
 *
 * Pure Kotlin with no Android imports, so it runs in JVM tests. Nothing here throws: on any parse
 * problem the input comes back unchanged.
 */
object LinkClean {
    /** Removed on every host. Names that start with `utm_` are matched separately. */
    val GLOBAL: Set<String> = setOf(
        "fbclid", "gclid", "dclid", "gbraid", "wbraid", "msclkid", "mc_cid", "mc_eid",
        "igshid", "igsh", "ref_src", "ref_url", "share_id", "_branch_match_id",
    )

    /** YouTube, YouTube Music, youtu.be and youtube-nocookie. `v`, `list`, `index`, `t`, `start`, `end` stay. */
    val YOUTUBE: Set<String> = setOf(
        "si", "pp", "feature", "ab_channel", "embeds_referring_euri", "embeds_referring_origin", "source_ve_path",
    )

    /** x.com and twitter.com: here `t` is a share token, not a timestamp, and `s` is the share source. */
    val TWITTER: Set<String> = setOf("s", "t")

    /** TikTok share-sheet parameters. The `/@user/video/<id>` path and short `vm.`/`vt.` paths are kept. */
    val TIKTOK: Set<String> = setOf("_r", "_t", "is_from_webapp", "sender_device", "web_id")

    /** One cleaned link: the result and the names of the parameters that were taken out (in order). */
    data class Cleaned(val url: String, val removed: List<String>) {
        val changed: Boolean get() = removed.isNotEmpty()
    }

    /** Result for a block of text: the cleaned text, how many links lost something, and what was removed. */
    data class TextResult(val text: String, val linksCleaned: Int, val removed: List<String>) {
        val changed: Boolean get() = linksCleaned > 0
    }

    private val URL_IN_TEXT = Regex("(?i)\\bhttps?://[^\\s<>\"'`]+")
    private val SCHEME = Regex("(?i)^https?://")
    private val HOST_OK = Regex("^[\\p{L}\\p{N}.-]+$")
    private const val TRAILING = ".,;:!?'\"*"

    /** Cleans a single link and reports what was removed. */
    fun clean(url: String): Cleaned = try {
        cleanOrNull(url) ?: Cleaned(url, emptyList())
    } catch (_: Throwable) {
        Cleaned(url, emptyList())
    }

    /** Cleans every http(s) link inside [text], leaving the words around them as they were. */
    fun cleanText(text: String): TextResult = try {
        var count = 0
        val removed = mutableListOf<String>()
        val out = URL_IN_TEXT.replace(text) { m ->
            val raw = m.value
            val core = trimTrailing(raw)
            val c = clean(core)
            if (c.changed) {
                count++
                removed += c.removed
            }
            c.url + raw.substring(core.length)
        }
        TextResult(out, count, removed)
    } catch (_: Throwable) {
        TextResult(text, 0, emptyList())
    }

    /** Drops sentence punctuation stuck to the end of a link, and a `)` that has no `(` inside the link. */
    private fun trimTrailing(s: String): String {
        var end = s.length
        while (end > 0) {
            val ch = s[end - 1]
            val unbalancedClose = (ch == ')' && s.substring(0, end).count { it == '(' } < s.substring(0, end).count { it == ')' }) ||
                (ch == ']' && s.substring(0, end).count { it == '[' } < s.substring(0, end).count { it == ']' })
            if (ch in TRAILING || unbalancedClose) end-- else break
        }
        return s.substring(0, end)
    }

    /** Null when the link is not http(s), cannot be parsed, or has nothing to remove. */
    private fun cleanOrNull(url: String): Cleaned? {
        val scheme = SCHEME.find(url) ?: return null
        val afterScheme = scheme.range.last + 1
        val hashAt = url.indexOf('#', afterScheme)
        val beforeFragment = if (hashAt >= 0) url.substring(0, hashAt) else url
        val fragment = if (hashAt >= 0) url.substring(hashAt) else ""
        val qAt = beforeFragment.indexOf('?', afterScheme)
        val authorityEnd = listOf(beforeFragment.indexOf('/', afterScheme), qAt)
            .filter { it >= 0 }.minOrNull() ?: beforeFragment.length
        val host = hostOf(beforeFragment.substring(afterScheme, authorityEnd)) ?: return null
        if (qAt < 0) return null
        val base = beforeFragment.substring(0, qAt)
        val query = beforeFragment.substring(qAt + 1)

        val hostSet = trackersFor(host)
        val kept = mutableListOf<String>()
        val removed = mutableListOf<String>()
        for (piece in query.split('&')) {
            val rawName = piece.substringBefore('=')
            val name = decode(rawName)
            if (piece.isNotEmpty() && isTracker(name, hostSet)) removed += name else kept += piece
        }
        if (removed.isEmpty()) return null
        val keptQuery = kept.filter { it.isNotEmpty() }.joinToString("&")
        val cleaned = base + (if (keptQuery.isEmpty()) "" else "?$keptQuery") + fragment
        return Cleaned(cleaned, removed)
    }

    private fun isTracker(name: String, hostSet: Set<String>): Boolean =
        name.startsWith("utm_", ignoreCase = true) || name in GLOBAL || name in hostSet

    /** Lower-case host without user info, port or trailing dot; null if it doesn't look like a host. */
    private fun hostOf(authority: String): String? {
        var a = authority.substringAfterLast('@')
        if (a.startsWith("[")) {
            val close = a.indexOf(']')
            if (close < 0) return null
            val rest = a.substring(close + 1)
            if (rest.isNotEmpty() && !(rest.startsWith(":") && rest.drop(1).all { it.isDigit() })) return null
            return a.substring(0, close + 1).lowercase()
        }
        val colon = a.indexOf(':')
        if (colon >= 0) {
            val port = a.substring(colon + 1)
            if (!port.all { it.isDigit() }) return null
            a = a.substring(0, colon)
        }
        a = a.lowercase().trimEnd('.')
        if (a.isEmpty() || !HOST_OK.matches(a) || a.startsWith(".") || a.contains("..")) return null
        return a
    }

    private fun isHost(host: String, domain: String) = host == domain || host.endsWith(".$domain")

    private fun trackersFor(host: String): Set<String> = when {
        isHost(host, "youtube.com") || isHost(host, "youtu.be") || isHost(host, "youtube-nocookie.com") -> YOUTUBE
        isHost(host, "x.com") || isHost(host, "twitter.com") -> TWITTER
        isHost(host, "tiktok.com") -> TIKTOK
        else -> emptySet()
    }

    private fun decode(s: String): String = try {
        if ('%' in s || '+' in s) URLDecoder.decode(s, "UTF-8") else s
    } catch (_: Throwable) {
        s
    }
}

/** Removes known tracking parameters from one link. Returns [url] unchanged if it isn't http(s) or can't be parsed. */
fun cleanLink(url: String): String = LinkClean.clean(url).url

/** Cleans every http(s) link in pasted or shared [text]; surrounding words are kept. */
fun cleanLinks(text: String): String = LinkClean.cleanText(text).text

/** True when cleaning changed something, for messages such as "Removed tracking from 1 link". */
fun trackersRemoved(before: String, after: String): Boolean = before != after

/** The Queue's snackbar after adding: "Removed tracking from 1 link." / "Removed tracking from 3 links." */
fun trackingRemovedMessage(links: Int): String = if (links == 1) "Removed tracking from 1 link." else "Removed tracking from $links links."
