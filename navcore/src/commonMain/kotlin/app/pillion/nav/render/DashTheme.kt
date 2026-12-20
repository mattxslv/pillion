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
        // Day = the openstreetmap.org "Standard" (OSM Carto) look: cream background, roads coloured by class
        // (motorway pink, trunk salmon, primary orange, secondary yellow, tertiary/residential white with grey
        // edges), green parks, blue water, tan buildings.
        private fun argb(v: Long) = v.toInt()
        // Order = RoadClass: PATH, SERVICE, LIVING, RESIDENTIAL, UNCLASSIFIED, LINK, TERTIARY, SECONDARY, PRIMARY, TRUNK, MOTORWAY
        private val OSM_FILL = intArrayOf(
            argb(0xFFF6A59B), argb(0xFFFFFFFF), argb(0xFFEDEDED), argb(0xFFFFFFFF), argb(0xFFFFFFFF), argb(0xFFFCD6A4),
            argb(0xFFFFFFFF), argb(0xFFF7FABF), argb(0xFFFCD6A4), argb(0xFFF9B29C), argb(0xFFE892A2))
        private val OSM_CASING = intArrayOf(
            argb(0xFFF6A59B), argb(0xFFBBBBBB), argb(0xFFC6C6C6), argb(0xFFBBBBBB), argb(0xFFBBBBBB), argb(0xFFA06B00),
            argb(0xFF8F8F8F), argb(0xFF707D05), argb(0xFFA06B00), argb(0xFFC84E2F), argb(0xFFDC2A67))
        // Night = the same colour coding, darkened (so roads are still told apart by colour in dark mode).
        private val NIGHT_FILL = intArrayOf(
            argb(0xFF6E4A47), argb(0xFF3D4450), argb(0xFF363C46), argb(0xFF46505C), argb(0xFF46505C), argb(0xFF7A6340),
            argb(0xFF56606C), argb(0xFF6B6E3E), argb(0xFF8A6A3A), argb(0xFF8C5444), argb(0xFF8E4A5C))
        private val NIGHT_CASING = intArrayOf(
            argb(0xFF6E4A47), argb(0xFF2A2F36), argb(0xFF2A2F36), argb(0xFF2A2F36), argb(0xFF2A2F36), argb(0xFF4A3A20),
            argb(0xFF2A2F36), argb(0xFF3E4020), argb(0xFF4A3A20), argb(0xFF4E2C22), argb(0xFF4E2232))
        val DAY = DashTheme(
            "day",
            mapBg = 0xFFF2EFE9.toInt(), roadMinor = 0xFFFFFFFF.toInt(), roadMajor = 0xFFFCD6A4.toInt(),
            roadCasing = 0xFFBBBBBB.toInt(), routeTraveled = 0xFF9AA0A6.toInt(), route = 0xFF1A73E8.toInt(),
            routeCasing = 0xFF0B4FB3.toInt(), maneuverArrow = 0xFFFFFFFF.toInt(), maneuverArrowCasing = 0xFF0B3D91.toInt(),
            rider = 0xFF1A73E8.toInt(), riderOutline = 0xFFFFFFFF.toInt(),
            panelBg = 0xFF0F6B3A.toInt(), panelText = 0xFFFFFFFF.toInt(), panelSubText = 0xFFCDEBD9.toInt(),
            barBg = 0xFFFFFFFF.toInt(), barText = 0xFF202124.toInt(), barSubText = 0xFF5F6368.toInt(),
            warnBg = 0xFFC5221F.toInt(), warnText = 0xFFFFFFFF.toInt(), okBg = 0xFF0F6B3A.toInt(),
            building = 0xFFD9D0C9.toInt(), park = 0xFFC8FACC.toInt(), water = 0xFFAAD3DF.toInt(),
            roadPath = 0xFFF6A59B.toInt(), label = 0xFF222222.toInt(), labelHalo = 0xEEFFFFFF.toInt(),
            classFill = OSM_FILL, classCasing = OSM_CASING,
        )
        val NIGHT = DashTheme(
            "night",
            mapBg = 0xFF1F2428.toInt(), roadMinor = 0xFF3D4450.toInt(), roadMajor = 0xFF515B6A.toInt(),
            roadCasing = 0xFF353B45.toInt(), routeTraveled = 0xFF4A4F57.toInt(), route = 0xFF4C8DF6.toInt(),
            routeCasing = 0xFF1D4F9E.toInt(), maneuverArrow = 0xFFFFFFFF.toInt(), maneuverArrowCasing = 0xFF0B2A5E.toInt(),
            rider = 0xFF7FB2FF.toInt(), riderOutline = 0xFF0B1020.toInt(),
            panelBg = 0xFF0B3D22.toInt(), panelText = 0xFFFFFFFF.toInt(), panelSubText = 0xFF9FD3B5.toInt(),
            barBg = 0xFF111418.toInt(), barText = 0xFFE8EAED.toInt(), barSubText = 0xFF9AA0A6.toInt(),
            warnBg = 0xFFB3261E.toInt(), warnText = 0xFFFFFFFF.toInt(), okBg = 0xFF0B3D22.toInt(),
            accent = 0xFF81C995.toInt(),
            wood = 0xFF1A2B20.toInt(), plaza = 0xFF3A3E4A.toInt(), plazaCasing = 0xFF2A2F36.toInt(), parking = 0xFF2A2E33.toInt(),
            landuse = intArrayOf(0xFF23272C.toInt(), 0xFF2B2628.toInt(), 0xFF28252D.toInt(), 0xFF292A25.toInt()),
            nature = intArrayOf(0xFF1E2A1F.toInt(), 0xFF1B2D29.toInt(), 0xFF202B23.toInt(), 0xFF232A1E.toInt()),
            building = 0xFF2A2F35.toInt(), park = 0xFF1F3329.toInt(), water = 0xFF15283B.toInt(),
            roadPath = 0xFF2E343C.toInt(), label = 0xFFC4CCD6.toInt(), labelHalo = 0xE61F2428.toInt(),
            classFill = NIGHT_FILL, classCasing = NIGHT_CASING,
        )
    }
}
