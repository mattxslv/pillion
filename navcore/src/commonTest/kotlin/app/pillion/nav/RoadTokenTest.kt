package app.pillion.nav

import app.pillion.nav.map.RoadClass
import app.pillion.nav.map.Way
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RoadTokenTest {
    @Test fun plain_highway_stays_plain() {
        assertEquals("primary", Way.token("primary", null, null, null, null))
        val w = Way.make("primary", 0, 0, false, "EDSA", intArrayOf(0, 1))
        assertEquals(RoadClass.PRIMARY, w.roadClass); assertEquals(0, w.lanes); assertEquals(0, w.level)
    }

    @Test fun bridge_with_lanes_round_trips() {
        val tok = Way.token("trunk", "4", "1", "yes", null)
        assertEquals("trunk/4/b1", tok)
        val w = Way.make(tok, 1, 60, false, "Flyover", intArrayOf(0, 1))
        assertEquals(RoadClass.TRUNK, w.roadClass); assertEquals(4, w.lanes)
        assertTrue(w.bridge); assertFalse(w.tunnel); assertEquals(1, w.level)
    }

    @Test fun tunnel_goes_below_and_bad_tags_are_ignored() {
        val w = Way.make(Way.token("secondary", "two", "-1", null, "yes"), 0, 0, false, "", intArrayOf(0, 1))
        assertEquals(RoadClass.SECONDARY, w.roadClass); assertEquals(0, w.lanes)
        assertTrue(w.tunnel); assertEquals(-1, w.level)
        assertEquals("residential", Way.token("residential", null, null, "no", "building_passage"))
    }
}
