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
        // Google Maps *navigation* day style (sampled from a screenshot): every street grey-blue AAB9C9 on a
        // near-white F8F7F7 ground, so roads are seen at a glance; the biggest roads only a shade darker.
        // Google Maps light (2024) as sampled from a navigation screenshot: white streets with a light grey edge
        // on a mint D2F8E3 ground, main roads and highways grey EAE8E9 with a darker edge.
        // Roads grey-blue AAB9C9 with a thin A2ADBD edge (Google Maps, sampled); paths and alleys lighter.
        private val G_FILL = intArrayOf(
            argb(0xFFDBE0E8), argb(0xFFB9C5D2), argb(0xFFAAB9C9), argb(0xFFAAB9C9), argb(0xFFAAB9C9), argb(0xFFAAB9C9),
            argb(0xFFAAB9C9), argb(0xFFAAB9C9), argb(0xFFAAB9C9), argb(0xFFAAB9C9), argb(0xFFAAB9C9))
        private val G_CASING = intArrayOf(
            argb(0xFFCFD5DE), argb(0xFFAAB5C3), argb(0xFFA2ADBD), argb(0xFFA2ADBD), argb(0xFFA2ADBD), argb(0xFFA2ADBD),
            argb(0xFFA2ADBD), argb(0xFFA2ADBD), argb(0xFFA2ADBD), argb(0xFF9AA6B7), argb(0xFF96A2B3))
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
            mapBg = 0xFFD2F8E3.toInt(), roadMinor = 0xFFAAB9C9.toInt(), roadMajor = 0xFFAAB9C9.toInt(),
            roadCasing = 0xFFA2ADBD.toInt(), routeTraveled = 0xFFA9B8D0.toInt(), route = 0xFF0F53FE.toInt(),
            routeCasing = 0xFF0321D1.toInt(), maneuverArrow = 0xFFFFFFFF.toInt(), maneuverArrowCasing = 0xFF0321D1.toInt(),
            rider = 0xFF0F53FE.toInt(), riderOutline = 0xFFFFFFFF.toInt(),
            panelBg = 0xFF188238.toInt(), panelText = 0xFFFFFFFF.toInt(), panelSubText = 0xFFCDEBD9.toInt(),
            barBg = 0xFFFFFFFF.toInt(), barText = 0xFF202124.toInt(), barSubText = 0xFF5F6368.toInt(),
            warnBg = 0xFFC5221F.toInt(), warnText = 0xFFFFFFFF.toInt(), okBg = 0xFF0F6B3A.toInt(),
            building = 0xFFC9D2CE.toInt(), park = 0xFFB9EFD0.toInt(), wood = 0xFFA9E6C2.toInt(), water = 0xFF91D9EF.toInt(),
            roadPath = 0xFFDBE0E8.toInt(), label = 0xFFFFFFFF.toInt(), labelHalo = 0xE656687E.toInt(),
            plaza = 0xFFEAEDEB.toInt(), plazaCasing = 0xFFDCE2DE.toInt(), parking = 0xFFE6EBE8.toInt(),
            landuse = intArrayOf(0xFFE3EEE7.toInt(), 0xFFF2EEE4.toInt(), 0xFFE6ECE8.toInt(), 0xFFE4EBE6.toInt()),
            nature = intArrayOf(0xFFBFF1D5.toInt(), 0xFFB3ECCB.toInt(), 0xFFC3F0D7.toInt(), 0xFFC8F2DA.toInt()),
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
