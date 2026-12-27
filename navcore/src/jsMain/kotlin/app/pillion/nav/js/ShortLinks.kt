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
        if (url.isEmpty()) return "(not a map place)"
        var s = url.substringBefore('#')
        val query = s.substringAfter('?', "")
        s = s.substringBefore('?')
        // Path: camera, data blob, !3d/!4d, and any coordinate pair in a segment (/maps/place/14.65,121.03,
        // /maps/search/14.65,+121.03, /maps/dir/14.65,121.03/…).
        s = s.replace(Regex("/@[^/]*"), "/@…").replace(Regex("/data=.*$"), "/data=…")
            .replace(Regex("!(3d|4d)-?[0-9.]+"), "")
        s = redactText(s)
        val keep = query.split('&').filter { p ->
            val k = p.substringBefore('=').lowercase()
            (k == "q" || k == "query" || k == "daddr") && COORD.find(p.substringAfter('=')) == null
        }
        return if (keep.isEmpty()) s else s + "?" + keep.joinToString("&")
    }

    /** A coordinate pair as links and shares write it: "14.65,121.03", "14.65, +121.03", "loc:14.65%2C121.03". */
    private val COORD = Regex("(loc:)?-?\\d{1,3}\\.\\d+\\s*(,|%2C)(\\s|\\+|%20)*-?\\d{1,3}\\.\\d+", RegexOption.IGNORE_CASE)

    /** [s] with every coordinate pair replaced by "…" (for logging text that came from a shared link). */
    fun redactText(s: String): String = COORD.replace(s, "…")
}
