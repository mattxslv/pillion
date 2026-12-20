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
        private val G_FILL = intArrayOf(
            argb(0xFFE4E7EC), argb(0xFFFFFFFF), argb(0xFFFFFFFF), argb(0xFFFFFFFF), argb(0xFFFFFFFF), argb(0xFFB9C3D4),
            argb(0xFFFFFFFF), argb(0xFFE3E7EE), argb(0xFFD0D7E2), argb(0xFF95A4BF), argb(0xFF8495B2))
        private val G_CASING = intArrayOf(
            argb(0xFFE4E7EC), argb(0xFFE2E5EA), argb(0xFFE2E5EA), argb(0xFFDDE0E6), argb(0xFFDDE0E6), argb(0xFFA3AEC2),
            argb(0xFFD6DAE2), argb(0xFFCBD1DC), argb(0xFFB9C2D1), argb(0xFF7D8DA9), argb(0xFF6E7F9D))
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
            mapBg = 0xFFF2F3F5.toInt(), roadMinor = 0xFFFFFFFF.toInt(), roadMajor = 0xFFD0D7E2.toInt(),
            roadCasing = 0xFFDDE0E6.toInt(), routeTraveled = 0xFFA9B4C4.toInt(), route = 0xFF4285F4.toInt(),
            routeCasing = 0xFF1967D2.toInt(), maneuverArrow = 0xFFFFFFFF.toInt(), maneuverArrowCasing = 0xFF0B3D91.toInt(),
            rider = 0xFF1A73E8.toInt(), riderOutline = 0xFFFFFFFF.toInt(),
            panelBg = 0xFF0F6B3A.toInt(), panelText = 0xFFFFFFFF.toInt(), panelSubText = 0xFFCDEBD9.toInt(),
            barBg = 0xFFFFFFFF.toInt(), barText = 0xFF202124.toInt(), barSubText = 0xFF5F6368.toInt(),
            warnBg = 0xFFC5221F.toInt(), warnText = 0xFFFFFFFF.toInt(), okBg = 0xFF0F6B3A.toInt(),
            building = 0xFFE6E8EC.toInt(), park = 0xFFC5E8C4.toInt(), wood = 0xFFB4DDB0.toInt(), water = 0xFFA4D1F4.toInt(),
            roadPath = 0xFFE4E7EC.toInt(), label = 0xFF5B6B80.toInt(), labelHalo = 0xEEF2F3F5.toInt(),
            plaza = 0xFFECEEF1.toInt(), plazaCasing = 0xFFD9DCE2.toInt(), parking = 0xFFEDEFF2.toInt(),
            landuse = intArrayOf(0xFFEEEFF1.toInt(), 0xFFFBE5E4.toInt(), 0xFFE8E9EC.toInt(), 0xFFE7E8EA.toInt()),
            nature = intArrayOf(0xFFD6ECD2.toInt(), 0xFFBFE3BD.toInt(), 0xFFCFE3CF.toInt(), 0xFFD9E8D0.toInt()),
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
