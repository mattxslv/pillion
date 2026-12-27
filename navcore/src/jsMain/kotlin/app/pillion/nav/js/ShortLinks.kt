package app.pillion.nav.js

/**
 * Which shared links may be followed over the network, and how links are written to the log
 * (docs/GOOGLE_SHARE_REVIEW.md §5, docs/SHARE_LIFECYCLE.md).
 *
 * Only Google's SHORT links (maps.app.goo.gl, goo.gl/maps, g.co/kgs) are resolved, and only to read the address
 * text of the redirect target; the app reads the Location header only (ScriptEngine.swift). Full Google URLs and
 * Apple Maps links are parsed locally (MapLinks), never fetched. Coordinates inside resolved links are never
 * used and never logged.
 */
object ShortLinks {
    /** Kill switch shipped with the hot-reloadable script: false = never resolve (name-only shares). */
    const val ENABLED = true

    /** Rider switch (app pref "resolveShortLinks", "0" = off); default on. */
    fun enabled(): Boolean = ENABLED && Prefs.get("resolveShortLinks") != "0"

    /** A Google short link that only a redirect can open. */
    fun isShort(url: String): Boolean {
        val m = Regex("^https?://([^/?#]+)(/[^?#]*)?", RegexOption.IGNORE_CASE).find(url) ?: return false
        val host = m.groupValues[1].lowercase()
        val path = m.groupValues[2].lowercase()
        return host == "maps.app.goo.gl" || (host == "goo.gl" && path.startsWith("/maps")) ||
            (host == "g.co" && path.startsWith("/kgs"))
    }

    /**
     * [url] without coordinates or Google ids, for logs: drops "/@lat,lon,zoom", "/data=…", "!3d…/!4d…" and every
     * query parameter except q / query / daddr text.
     */
    fun redact(url: String?): String {
        if (url == null) return "(none)"
        var s = url.substringBefore('#')
        val query = s.substringAfter('?', "")
        s = s.substringBefore('?')
        s = s.replace(Regex("/@[^/]*"), "/@…").replace(Regex("/data=.*$"), "/data=…")
            .replace(Regex("!(3d|4d)-?[0-9.]+"), "")
        val keep = query.split('&').filter { p ->
            val k = p.substringBefore('=').lowercase()
            (k == "q" || k == "query" || k == "daddr") && Regex("^-?[0-9.]+(,|%2C)\\+?-?[0-9.]+$", RegexOption.IGNORE_CASE).find(p.substringAfter('=')) == null
        }
        return if (keep.isEmpty()) s else s + "?" + keep.joinToString("&")
    }
}
