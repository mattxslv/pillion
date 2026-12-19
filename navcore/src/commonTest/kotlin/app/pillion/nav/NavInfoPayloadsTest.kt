package app.pillion.nav

import app.pillion.nav.link.NavInfoPayloads
import app.pillion.nav.link.SimDash
import app.pillion.nav.link.UnpackStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class NavInfoPayloadsTest {
    @Test fun next_turn_distance_round_trips() {
        val p = NavInfoPayloads.nextTurnDistance(35, 350f, "m", "EDSA")
        assertEquals(35, p[0].toInt())
        val d = NavInfoPayloads.parseNextTurnDistance(p)!!
        assertEquals(35, d.icon); assertEquals(350f, d.distance); assertEquals("m", d.unit); assertEquals("EDSA", d.road)
    }

    @Test fun string_encoding_matches_captured_speed_limit_layout() {
        // Captured SPEED_LIMIT payload: f32 0.0 then UInt8-length-prefixed "mph".
        val expected = byteArrayOf(0, 0, 0, 0, 3, 0x6d, 0x70, 0x68)
        val built = NavInfoPayloads.f32le(0f) + byteArrayOf(3) + "mph".encodeToByteArray()
        assertTrue(expected.contentEquals(built))
    }

    @Test fun road_name_is_truncated_on_utf8_boundary() {
        val b = NavInfoPayloads.roadName("Ñ".repeat(40)) // 80 bytes
        assertTrue(b.size <= 64)
        assertEquals(0, b.size % 2) // never splits the 2-byte Ñ
    }

    @Test fun distance_formatting_matches_dash_style() {
        assertEquals(350f to "m", NavInfoPayloads.formatDistance(347.0))
        assertEquals(1.2f to "km", NavInfoPayloads.formatDistance(1234.0))
    }

    @Test fun frames_carry_valid_crc() {
        val f = NavInfoPayloads.frame(NavInfoPayloads.SVC_ROAD, 1, NavInfoPayloads.roadName("Quezon Avenue"))
        assertEquals(UnpackStatus.OK, SimDash.unpack(f))
        f[20] = (f[20].toInt() xor 1).toByte()
        assertEquals(UnpackStatus.CHECKSUM_FAIL, SimDash.unpack(f))
    }
}
