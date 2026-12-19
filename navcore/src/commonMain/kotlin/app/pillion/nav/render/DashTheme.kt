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
    val water: Int = 0xFFA6D3F5.toInt(),
    val roadPath: Int = 0xFFDCE2EA.toInt(),
    val label: Int = 0xFF5D7087.toInt(),
    val labelHalo: Int = 0xEEF8F7F7.toInt(),
) {
    fun roadFill(c: RoadClass) = if (c == RoadClass.PATH) roadPath else if (c.drawRank >= 4) roadMajor else roadMinor

    companion object {
        val DAY = DashTheme(
            "day",
            mapBg = 0xFFF8F7F7.toInt(), roadMinor = 0xFFCAD8E5.toInt(), roadMajor = 0xFFBBCADB.toInt(),
            roadCasing = 0xFFC2D0DE.toInt(), routeTraveled = 0xFF9AA0A6.toInt(), route = 0xFF1A73E8.toInt(),
            routeCasing = 0xFF0B4FB3.toInt(), maneuverArrow = 0xFFFFFFFF.toInt(), maneuverArrowCasing = 0xFF0B3D91.toInt(),
            rider = 0xFF1A73E8.toInt(), riderOutline = 0xFFFFFFFF.toInt(),
            panelBg = 0xFF0F6B3A.toInt(), panelText = 0xFFFFFFFF.toInt(), panelSubText = 0xFFCDEBD9.toInt(),
            barBg = 0xFFFFFFFF.toInt(), barText = 0xFF202124.toInt(), barSubText = 0xFF5F6368.toInt(),
            warnBg = 0xFFC5221F.toInt(), warnText = 0xFFFFFFFF.toInt(), okBg = 0xFF0F6B3A.toInt(),
        )
        val NIGHT = DashTheme(
            "night",
            mapBg = 0xFF1B1F24.toInt(), roadMinor = 0xFF3A414B.toInt(), roadMajor = 0xFF56606D.toInt(),
            roadCasing = 0xFF121417.toInt(), routeTraveled = 0xFF4A4F57.toInt(), route = 0xFF4C8DF6.toInt(),
            routeCasing = 0xFF1D4F9E.toInt(), maneuverArrow = 0xFFFFFFFF.toInt(), maneuverArrowCasing = 0xFF0B2A5E.toInt(),
            rider = 0xFF7FB2FF.toInt(), riderOutline = 0xFF0B1020.toInt(),
            panelBg = 0xFF0B3D22.toInt(), panelText = 0xFFFFFFFF.toInt(), panelSubText = 0xFF9FD3B5.toInt(),
            barBg = 0xFF111418.toInt(), barText = 0xFFE8EAED.toInt(), barSubText = 0xFF9AA0A6.toInt(),
            warnBg = 0xFFB3261E.toInt(), warnText = 0xFFFFFFFF.toInt(), okBg = 0xFF0B3D22.toInt(),
            accent = 0xFF81C995.toInt(),
            building = 0xFF262B31.toInt(), park = 0xFF1F2E25.toInt(), water = 0xFF17283D.toInt(),
            roadPath = 0xFF2C323A.toInt(), label = 0xFFDADCE0.toInt(), labelHalo = 0xFF1B1F24.toInt(),
        )
    }
}
