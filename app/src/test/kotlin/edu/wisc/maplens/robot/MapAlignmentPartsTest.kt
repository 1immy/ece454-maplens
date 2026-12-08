package edu.wisc.maplens.robot

import edu.wisc.maplens.model.PixelPoint
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/**
 * temi restarted while mapping: the east half of its map lines up with the poster one way, the
 * west half turned 45° and shifted. Each point must use its own half's transform.
 */
class MapAlignmentPartsTest {
    private val s = 10.0

    /** A part turned [deg] degrees (robot x,−y → map), shifted by ([tx], [ty]) px. */
    private fun part(deg: Double, tx: Double, ty: Double, xs: ClosedFloatingPointRange<Double>) =
        MapAlignment.Part(
            a = s * cos(Math.toRadians(deg)),
            b = s * sin(Math.toRadians(deg)),
            tx = tx,
            ty = ty,
            robotPoints = generateSequence(xs.start) { it + 1.0 }
                .takeWhile { it <= xs.endInclusive }
                .flatMap { sequenceOf(it, 0.0) }
                .toList()
                .toDoubleArray(),
        )

    private val east = part(0.0, 500.0, 300.0, 0.0..20.0)
    private val west = part(45.0, 100.0, 200.0, -20.0..-1.0)
    private val both = MapAlignment.ofParts(listOf(east, west))

    @Test
    fun `each half uses its own transform, both ways`() {
        // East half: no turn, so 5 m along x is 50 px right of the shift.
        val e = both.toMap(5.0, 0.0)
        assertEquals(550.0, e.x, 1e-9)
        assertEquals(300.0, e.y, 1e-9)
        // West half: turned 45°.
        val w = both.toMap(-10.0, 0.0)
        assertEquals(100.0 - 100.0 * cos(PI / 4), w.x, 1e-9)
        assertEquals(200.0 - 100.0 * sin(PI / 4), w.y, 1e-9)
        for (p in listOf(e, w)) {
            val (x, y) = both.toRobot(p)
            val back = both.toMap(x, y)
            assertEquals(p.x, back.x, 1e-6)
            assertEquals(p.y, back.y, 1e-6)
        }
    }

    @Test
    fun `heading turns with the half temi is in`() {
        assertEquals(0.0, both.toMapBearing(0.0, 5.0, 0.0), 1e-9)
        assertEquals(PI / 4, both.toMapBearing(0.0, -10.0, 0.0), 1e-9)
        val near = both.toMap(-10.0, 0.0)
        assertEquals(0.0, both.toRobotYaw(PI / 4, near), 1e-9)
    }

    @Test
    fun `a single alignment still works without parts`() {
        val one = MapAlignment.of(s, 0.0, 1.0, 2.0)
        val p = one.toMap(3.0, 4.0)
        assertEquals(31.0, p.x, 1e-9)
        assertEquals(-38.0, p.y, 1e-9)
        assertEquals(PixelPoint(31.0, -38.0), p)
    }

    @Test
    fun `parts survive saving the setup`() {
        val saved = RobotHub.decode(RobotHub.encode(TemiSetup(fitted = both)))
        val f = assertNotNull(saved.fitted)
        assertEquals(2, f.parts.size)
        val w = f.toMap(-10.0, 0.0)
        assertEquals(both.toMap(-10.0, 0.0).x, w.x, 1e-9)
        assertEquals(both.toMap(-10.0, 0.0).y, w.y, 1e-9)
    }
}
