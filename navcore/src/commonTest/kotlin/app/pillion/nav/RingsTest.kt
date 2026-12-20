package app.pillion.nav

import app.pillion.nav.map.Rings
import kotlin.test.Test
import kotlin.test.assertEquals

class RingsTest {
    @Test fun joins_pieces_in_any_direction() {
        // Square 1-2-3-4 split into three ways, the middle one reversed; plus a piece that never closes.
        val rings = Rings.assemble(listOf(listOf(1, 2), listOf(3, 2), listOf(3, 4, 1), listOf(7, 8)))
        assertEquals(1, rings.size)
        assertEquals(listOf(1, 2, 3, 4, 1), rings[0])
    }

    @Test fun closed_way_is_its_own_ring() {
        assertEquals(listOf(listOf(5, 6, 7, 5)), Rings.assemble(listOf(listOf(5, 6, 7, 5))))
    }
}
