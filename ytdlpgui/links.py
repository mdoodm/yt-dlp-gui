"""Strip known tracking parameters from links (standard library only).

Only parameters known to be tracking are removed; nothing is guessed. Kept parameters stay in their
original order and encoding, and the fragment is kept. The Android app applies the same rules.
"""
import re
from urllib.parse import unquote_plus, urlsplit

YOUTUBE_HOSTS = ("youtube.com", "youtu.be", "youtube-nocookie.com")  # and their subdomains (m., music., www.)
YOUTUBE_PARAMS = frozenset(("si", "pp", "feature", "ab_channel", "embeds_referring_euri",
                            "embeds_referring_origin", "source_ve_path"))
TWITTER_HOSTS = ("x.com", "twitter.com")
TWITTER_PARAMS = frozenset(("s", "t"))  # share tokens there (on YouTube, t is the start time and is kept)
TIKTOK_HOSTS = ("tiktok.com",)
TIKTOK_PARAMS = frozenset(("_r", "_t", "is_from_webapp", "sender_device", "web_id"))
GLOBAL_PARAMS = frozenset(("fbclid", "gclid", "dclid", "gbraid", "wbraid", "msclkid", "mc_cid", "mc_eid",
                           "igshid", "igsh", "ref_src", "ref_url", "share_id", "_branch_match_id"))
GLOBAL_PREFIXES = ("utm_",)

URL_RE = re.compile(r"https?://[^\s<>\"']+", re.I)
TRAILING = ".,;:!?)]}"  # sentence punctuation that sticks to a pasted link


def _on(host, domains):
    return any(host == d or host.endswith("." + d) for d in domains)


def _tracking_names(host):
    """The site-specific tracking names for this host."""
    if _on(host, YOUTUBE_HOSTS):
        return YOUTUBE_PARAMS
    if _on(host, TWITTER_HOSTS):
        return TWITTER_PARAMS
    if _on(host, TIKTOK_HOSTS):
        return TIKTOK_PARAMS
    return frozenset()


def clean_link_info(url):
    """(cleaned url, names of the removed parameters). Never raises; on any problem returns (url, [])."""
    try:
        if not isinstance(url, str):
            return url, []
        parts = urlsplit(url)
        if parts.scheme.lower() not in ("http", "https") or not parts.netloc:
            return url, []
        host = (parts.hostname or "").rstrip(".")
        site = _tracking_names(host)
        hash_at = url.find("#")
        main, frag = (url, "") if hash_at < 0 else (url[:hash_at], url[hash_at:])
        q_at = main.find("?")
        if q_at < 0:
            return url, []
        base, query = main[:q_at], main[q_at + 1:]
        kept, removed = [], []
        for seg in query.split("&"):
            name = unquote_plus(seg.split("=", 1)[0])
            if name in site or name in GLOBAL_PARAMS or name.startswith(GLOBAL_PREFIXES):
                removed.append(name)
            else:
                kept.append(seg)
        if not removed:
            return url, []
        kept = [seg for seg in kept if seg]
        return base + ("?" + "&".join(kept) if kept else "") + frag, removed
    except Exception:
        return url, []


def clean_link(url):
    """The link without known tracking parameters, or the input unchanged."""
    return clean_link_info(url)[0]


def clean_links_info(text):
    """(text with every link cleaned, number of links changed, names removed in order of first appearance)."""
    try:
        names, changed = [], 0

        def fix(m):
            nonlocal changed
            link = m.group(0)
            tail = ""
            while link and link[-1] in TRAILING:
                link, tail = link[:-1], link[-1] + tail
            new, gone = clean_link_info(link)
            if gone:
                changed += 1
                names.extend(n for n in gone if n not in names)
            return new + tail

        return URL_RE.sub(fix, text), changed, names
    except Exception:
        return text, 0, []


def clean_links(text):
    """(text with every link cleaned, number of links changed). Surrounding words and newlines are kept."""
    new, changed, _ = clean_links_info(text)
    return new, changed


def summary(changed, names):
    """The log line for a batch of cleaned links, or '' if nothing was removed."""
    if not changed:
        return ""
    return f"Removed tracking from {changed} link{'s' if changed != 1 else ''} ({', '.join(names)})"
