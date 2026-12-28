package app.pillion.nav.render

import app.pillion.nav.map.RoadClass

/** Colour palette for the TFT UI. Tuned for contrast on a small sunlit/night display. */
data class DashTheme(
    val name: String,
    val mapBg: Int,
    val roadMinor: Int,
    val roadMajor: Int,
    val roadCasing: Int,
    val routeTraveled: Int,
    val route: Int,
    val routeCasing: Int,
    val maneuverArrow: Int,
    val maneuverArrowCasing: Int,
    val rider: Int,
    val riderOutline: Int,
    val panelBg: Int,
    val panelText: Int,
    val panelSubText: Int,
    val barBg: Int,
    val barText: Int,
    val barSubText: Int,
    val warnBg: Int,
    val warnText: Int,
    val okBg: Int,
    /** Google-style green for the trip time. */
    val accent: Int = 0xFF188038.toInt(),
    /** Google Maps traffic on the route line: slow (orange) and jammed (red) stretches. */
    val trafficSlow: Int = 0xFFF29900.toInt(),
    val trafficJam: Int = 0xFFD93025.toInt(),
    val building: Int = 0xFFE8E9ED.toInt(),
    val park: Int = 0xFFCDEBD3.toInt(),
    val wood: Int = 0xFFADD19E.toInt(),
    val water: Int = 0xFFA6D3F5.toInt(),
    val roadPath: Int = 0xFFDCE2EA.toInt(),
    val label: Int = 0xFF5D7087.toInt(),
    val labelHalo: Int = 0xEEF8F7F7.toInt(),
    /** Pedestrian streets / squares, and car parks (openstreetmap.org colours by day). */
    val plaza: Int = 0xFFDDDDE8.toInt(),
    val plazaCasing: Int = 0xFFA5A5A5.toInt(),
    val parking: Int = 0xFFEEEEEE.toInt(),
    /** Land use: residential, commercial/retail, industrial, school/university/hospital grounds. */
    val landuse: IntArray = intArrayOf(0xFFE0DFDF.toInt(), 0xFFF2DAD9.toInt(), 0xFFEBDBE8.toInt(), 0xFFFFFFE5.toInt()),
    /** Grass / meadow, sports pitch, cemetery, scrub (MapArea.GRASS..SCRUB). */
    val nature: IntArray = intArrayOf(0xFFCDEBB0.toInt(), 0xFFAAE0CB.toInt(), 0xFFAACBAF.toInt(), 0xFFC8D7AB.toInt()),
    /** Optional per-road-class fill / casing colours (indexed by [RoadClass.ordinal]), e.g. OpenStreetMap style. */
    val classFill: IntArray? = null,
    val classCasing: IntArray? = null,
) {
    fun roadFill(c: RoadClass) = classFill?.get(c.ordinal)
        ?: if (c == RoadClass.PATH) roadPath else if (c.drawRank >= 4) roadMajor else roadMinor
    fun casing(c: RoadClass) = classCasing?.get(c.ordinal) ?: roadCasing

    companion object {
        // Day = the Google Maps look: light grey-white ground, white minor roads with a faint grey edge,
        // grey-blue arterials, slate-blue highways, soft green parks, light blue water, pale pink shops/hospitals,
        // grey campuses; labels in grey-blue. Night = Google's dark navigation colours (blue-grey ground).
        private fun argb(v: Long) = v.toInt()
        // Order = RoadClass: PATH, SERVICE, LIVING, RESIDENTIAL, UNCLASSIFIED, LINK, TERTIARY, SECONDARY, PRIMARY, TRUNK, MOTORWAY
        // Google Maps *navigation* day style (sampled from a screenshot): every street grey-blue AAB9C9 on a
        // near-white F8F7F7 ground, so roads are seen at a glance; the biggest roads only a shade darker.
        // Google Maps light (2024) as sampled from a navigation screenshot: white streets with a light grey edge
        // on a mint D2F8E3 ground, main roads and highways grey EAE8E9 with a darker edge.
        // Google Maps light (sampled from the rider's screenshots, 2026-12-20): main roads and highways (EDSA,
        // C-5, primary / trunk / motorway and their ramps) slate grey-blue 95ACC7; mid roads (Tandang Sora:
        // secondary / tertiary) light D8E0E7; small streets CFD9E3; on a near-white F5F4F4 ground.
        // 2026-12-28 (owner: "the dash should look exactly like the app"): the same colours as the phone map
        // (tools/mapstyle/make_style.py DAY): streets D8E0E7 without an edge, paths E4E9EE, secondary / primary /
        // trunk / motorway 8AA4C0 with a 7C97B5 edge, on F5F3F3. Streets darker (B9C4D1) than the phone's
        // D8E0E7: on the small, JPEG-compressed dash the phone colour read as off-white (owner, twice).
        // Unnamed alleys / pedestrian streets (bikes ride them) CDD5DF: lighter than the streets, still grey.
        private val G_FILL = intArrayOf(
            argb(0xFFDCE2E9), argb(0xFFCDD5DF), argb(0xFFB9C4D1), argb(0xFFB9C4D1), argb(0xFFB9C4D1), argb(0xFFB9C4D1),
            argb(0xFFB4C0CE), argb(0xFF8AA4C0), argb(0xFF8AA4C0), argb(0xFF8AA4C0), argb(0xFF8AA4C0))
        private val G_CASING = intArrayOf(
            argb(0xFFDCE2E9), argb(0xFFCDD5DF), argb(0xFFB9C4D1), argb(0xFFB9C4D1), argb(0xFFB9C4D1), argb(0xFFB9C4D1),
            argb(0xFFB4C0CE), argb(0xFF7C97B5), argb(0xFF7C97B5), argb(0xFF7C97B5), argb(0xFF7C97B5))
        // Night = Google Maps night navigation (sampled from a screenshot): navy ground 1C3B5A, lighter navy
        // buildings 264B6E, periwinkle streets 6579AC, main roads with a pale edge, cyan route, white labels.
        private val NIGHT_FILL = intArrayOf(
            argb(0xFF3D5A77), argb(0xFF56699A), argb(0xFF56699A), argb(0xFF6579AC), argb(0xFF6579AC), argb(0xFF7B88AE),
            argb(0xFF6E81B5), argb(0xFF7585B8), argb(0xFF7B88AE), argb(0xFF8390B8), argb(0xFF8A97C0))
        private val NIGHT_CASING = intArrayOf(
            argb(0xFF3D5A77), argb(0xFF4D5F8C), argb(0xFF4D5F8C), argb(0xFF4D5F8C), argb(0xFF4D5F8C), argb(0xFFB9C6E0),
            argb(0xFF52659A), argb(0xFF5E70A4), argb(0xFFB9C6E0), argb(0xFFC4D0E6), argb(0xFFCCD7E8))
        val DAY = DashTheme(
            "day",
            mapBg = 0xFFF5F3F3.toInt(), roadMinor = 0xFFB9C4D1.toInt(), roadMajor = 0xFF8AA4C0.toInt(),
            roadCasing = 0xFFB9C4D1.toInt(), routeTraveled = 0xFFA9B8D0.toInt(), route = 0xFF3C11F6.toInt(),
            routeCasing = 0xFF1F048F.toInt(), maneuverArrow = 0xFFFFFFFF.toInt(), maneuverArrowCasing = 0xFF1F048F.toInt(),
            rider = 0xFF1A73E8.toInt(), riderOutline = 0xFFFFFFFF.toInt(),
            panelBg = 0xFF188238.toInt(), panelText = 0xFFFFFFFF.toInt(), panelSubText = 0xFFCDEBD9.toInt(),
            barBg = 0xFFFFFFFF.toInt(), barText = 0xFF202124.toInt(), barSubText = 0xFF5F6368.toInt(),
            warnBg = 0xFFC5221F.toInt(), warnText = 0xFFFFFFFF.toInt(), okBg = 0xFF0F6B3A.toInt(),
            building = 0xFFE9EAEE.toInt(), park = 0xFFC3F1D5.toInt(), wood = 0xFFB7EBCB.toInt(), water = 0xFF90DAEE.toInt(),
            roadPath = 0xFFE4E9EE.toInt(), label = 0xFF525960.toInt(), labelHalo = 0xF5FFFFFF.toInt(),
            plaza = 0xFFEFECEC.toInt(), plazaCasing = 0xFFE4E1E1.toInt(), parking = 0xFFEFECEC.toInt(),
            // residential, commercial (Google's pale yellow), industrial, campus
            landuse = intArrayOf(0xFFF5F3F3.toInt(), 0xFFF8F0DE.toInt(), 0xFFF0EEEF.toInt(), 0xFFEFECEC.toInt()),
            nature = intArrayOf(0xFFC9F2D9.toInt(), 0xFFC3F1D5.toInt(), 0xFFCDF3DC.toInt(), 0xFFCFF2D8.toInt()),
            classFill = G_FILL, classCasing = G_CASING,
        )
        val NIGHT = DashTheme(
            "night",
            mapBg = 0xFF1C3B5A.toInt(), roadMinor = 0xFF6579AC.toInt(), roadMajor = 0xFF7B88AE.toInt(),
            roadCasing = 0xFF4D5F8C.toInt(), routeTraveled = 0xFF4A6A8F.toInt(), route = 0xFF00E8FF.toInt(),
            routeCasing = 0xFF0A8FA6.toInt(), maneuverArrow = 0xFFFFFFFF.toInt(), maneuverArrowCasing = 0xFF0D3CAB.toInt(),
            rider = 0xFF3D59BE.toInt(), riderOutline = 0xFFFFFFFF.toInt(),
            panelBg = 0xFF015F61.toInt(), panelText = 0xFFFFFFFF.toInt(), panelSubText = 0xFFA8DEDA.toInt(),
            barBg = 0xFF111418.toInt(), barText = 0xFFE8EAED.toInt(), barSubText = 0xFF9AA0A6.toInt(),
            warnBg = 0xFFB3261E.toInt(), warnText = 0xFFFFFFFF.toInt(), okBg = 0xFF015F61.toInt(),
            accent = 0xFF7BE0D6.toInt(),
            wood = 0xFF1A3C48.toInt(), plaza = 0xFF2A4A6A.toInt(), plazaCasing = 0xFF1C3B5A.toInt(), parking = 0xFF22425F.toInt(),
            landuse = intArrayOf(0xFF1F3E5E.toInt(), 0xFF234060.toInt(), 0xFF203E5C.toInt(), 0xFF22405F.toInt()),
            nature = intArrayOf(0xFF1E4350.toInt(), 0xFF1B4448.toInt(), 0xFF203F52.toInt(), 0xFF214252.toInt()),
            building = 0xFF264B6E.toInt(), park = 0xFF1E4350.toInt(), water = 0xFF12304F.toInt(),
            roadPath = 0xFF3D5A77.toInt(), label = 0xFFFFFFFF.toInt(), labelHalo = 0xE61C3B5A.toInt(),
            classFill = NIGHT_FILL, classCasing = NIGHT_CASING,
        )
    }
}
