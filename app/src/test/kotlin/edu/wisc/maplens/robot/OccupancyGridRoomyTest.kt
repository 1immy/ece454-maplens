package edu.wisc.maplens.robot

import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OccupancyGridRoomyTest {
    /** A 2 m wide corridor along x (y 0..2 m), walls either side, 0.1 m cells, 10 m long. */
    private fun corridor(): OccupancyGrid {
        val w = 100
        val h = 40
        val cells = IntArray(w * h) { i ->
            val row = i / w
            when {
                row < 10 || row >= 30 -> 100
                else -> 0
            }
        }
        return OccupancyGrid(w, h, 0.1, 0.0, -1.0, cells)
    }

    @Test
    fun `a target hugging the wall moves to where temi fits`() {
        val g = corridor()
        // 0.1 m from the wall at y = 0: needs 0.45 m all round, so at least y = 0.45.
        val p = g.roomyNear(5.0, 0.05)
        assertNotNull(p)
        val (x, y) = p!!
        assertTrue(abs(x - 5.0) < 0.11)
        assertTrue(y in 0.45..0.6)
    }

    @Test
    fun `a target already in open floor stays put`() {
        val (x, y) = corridor().roomyNear(5.0, 1.0)!!
        assertEquals(5.0, x, 0.06)
        assertEquals(1.0, y, 0.06)
    }

    @Test
    fun `no room nearby gives null`() {
        assertNull(corridor().roomyNear(5.0, 1.0, clearM = 1.5))
    }
}
