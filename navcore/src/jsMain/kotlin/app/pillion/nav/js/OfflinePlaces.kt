package app.pillion.nav.js

import app.pillion.nav.geo.LatLng
import app.pillion.nav.search.Place
import app.pillion.nav.search.PlaceIndex
import kotlin.js.Date

/**
 * Offline places pack (Overture Maps Places, built by tools/places/build_places.py, stored on the `mapdata`
 * branch next to the offline map): about 400 000 Metro Manila shops and places for instant, signal-free
 * destination search. Downloaded with the map; loaded into memory on the first search and released after
 * 10 minutes without one (the text takes ~50 MB while loaded).
 *
 * Needs an app build with NavHost.readChunk/download (older builds search online only).
 */
object OfflinePlaces {
    private const val MANIFEST = "places-manifest.json"
    private fun local(remote: String) = "map-$remote"

    private var index: PlaceIndex? = null
    private var lastUse = 0.0
    private var downloading = false
    private var meta = ""           // "391 690 places (Overture 2026-12-16.0)"
    var status = ""; private set
    var attribution = ""; private set

    private fun readText(file: String): String? {
        val size = NavHost.fileSize(file)
        if (size <= 0) return null
        return NavHost.readChunk(file, 0.0, size, false)
    }

    private fun manifest(): dynamic = try { JSON.parse<dynamic>(readText(local(MANIFEST))!!) } catch (e: Throwable) { null }

    /** On the phone and complete? (Doesn't load it.) */
    fun available(): Boolean {
        if (!OfflineMap.supported()) return false
        val m = manifest() ?: return false
        return NavHost.fileSize(local(m.file as String)) == (m.size as Number).toDouble()
    }

    fun refreshStatus() {
        val m = if (OfflineMap.supported()) manifest() else null
        status = when {
            downloading -> status
            m == null -> "Places: not downloaded (tap Download / update map)"
            !available() -> "Places: download incomplete (tap Download / update map)"
            else -> {
                attribution = (m.attribution as String?) ?: "Places © Overture Maps Foundation"
                meta = "${(m.count as Number).toInt()} places, Overture ${m.release}"
                "Places: $meta — search works with no signal"
            }
        }
    }

    /** Load into memory if needed. False when not downloaded (or damaged). */
    private fun ensure(): Boolean {
        lastUse = Date.now()
        if (index != null) return true
        if (!available()) return false
        val m = manifest() ?: return false
        return try {
            val t = Date.now()
            val file = local(m.file as String)
            val text = NavHost.readChunk(file, 0.0, NavHost.fileSize(file), true) ?: return false
            val bb = m.bbox
            index = PlaceIndex(text, (bb[1] as Number).toDouble(), (bb[0] as Number).toDouble(), "Overture Maps")
            NavHost.log("nav: places loaded: ${index!!.count} in ${(Date.now() - t).toInt()} ms")
            true
        } catch (e: Throwable) {
            NavHost.log("nav: places pack: ${e.message}"); status = "Places: damaged, download again"; false
        }
    }

    /** Offline matches (empty when the pack isn't on the phone). */
    fun search(query: String, near: LatLng?, limit: Int, exact: Boolean = false): List<Place> {
        if (query.isBlank() || !ensure()) return emptyList()
        return try { index!!.search(query, near, limit, exact = exact) } catch (e: Throwable) { NavHost.log("nav: places search: ${e.message}"); emptyList() }
    }

    /** Load ahead of typing (the panel opened), so the first letter is instant. */
    fun preload() { if (index == null) ensure() }

    /** Free the memory after 10 minutes without a search (called from the frame loop). */
    fun tick(nowMs: Double) {
        if (index != null && nowMs - lastUse > 600_000) { index = null; NavHost.log("nav: places unloaded (idle)") }
    }

    /** Download (or update) the pack; quietly skipped when the server has none yet. */
    fun download(done: () -> Unit = {}) {
        if (!OfflineMap.supported() || downloading) return
        downloading = true
        status = "Places: checking…"
        val base = OfflineMap.baseUrl
        NavHost.download(base + MANIFEST, local(MANIFEST) + ".new") { fin, _, err ->
            if (!fin) return@download
            val m = try { JSON.parse<dynamic>(readText(local(MANIFEST) + ".new")!!) } catch (e: Throwable) { null }
            if (err != null || m == null || m.file == null) {
                downloading = false; NavHost.deleteFile(local(MANIFEST) + ".new")
                status = "Places: not available yet on the map server"; return@download
            }
            val file = m.file as String
            val size = (m.size as Number).toDouble()
            val old = manifest()
            val same = old != null && (old.built as String?) == (m.built as String?) && NavHost.fileSize(local(file)) == size
            fun commit() {
                NavHost.download(base + MANIFEST, local(MANIFEST)) { d2, _, _ ->
                    if (!d2) return@download
                    NavHost.deleteFile(local(MANIFEST) + ".new")
                    downloading = false; index = null
                    refreshStatus(); done()
                }
            }
            if (same) { commit(); return@download }
            NavHost.download(base + file, local(file)) { d, bytes, e ->
                if (!d) { status = "Places: downloading ${(bytes / 1e6).toInt()} / ${(size / 1e6).toInt()} MB…"; return@download }
                if (e != null) { downloading = false; status = "Places: download failed ($e)"; return@download }
                commit()
            }
        }
    }

    fun delete() {
        val m = manifest()
        if (m != null) NavHost.deleteFile(local(m.file as String))
        NavHost.deleteFile(local(MANIFEST)); NavHost.deleteFile(local(MANIFEST) + ".new")
        index = null
        refreshStatus()
    }
}
