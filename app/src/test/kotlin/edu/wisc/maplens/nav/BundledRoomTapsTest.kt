package edu.wisc.maplens.nav

import edu.wisc.maplens.model.FloorGraphJson
import edu.wisc.maplens.model.PixelPoint
import java.io.File
import java.nio.ByteBuffer
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Taps on and around every printed room number of the bundled Engineering Hall never pick a
 * room far away (a fill that leaked along the corridors once did, by up to 1,200 px).
 *
 * Needs each floor's luminance grid at `build/tapprobe/floor-F.luma` (width, height as two
 * big-endian ints, then one byte per cell at 2 px per cell; JVM tests can't decode JPEGs);
 * skipped without them.
 */
class BundledRoomTapsTest {
    @Test
    fun `taps around each room never pick a far room`() {
        val dir = File("../data/fixtures/maps/buildings/engineering-hall")
        if (!dir.isDirectory) return
        for (f in listOf("B", "1", "2", "3", "4")) {
            val raw = File("build/tapprobe/floor-$f.luma").takeIf { it.exists() }?.readBytes()
                ?: return
            val w = ByteBuffer.wrap(raw, 0, 4).int
            val h = ByteBuffer.wrap(raw, 4, 4).int
            val luma = IntArray(w * h) { raw[8 + it].toInt() and 0xFF }
            val walls = WallGrid.fromLuminance(luma, w, h, 2)
            val g = FloorGraphJson.decode(File(dir, "floor-$f.graph.json").readText())
            val labels = File(dir, "floor-$f.labels.tsv").readLines().mapNotNull { line ->
                val p = line.split('\t')
                val v = p.drop(1).mapNotNull(String::toDoubleOrNull)
                if (p.size != 5 || v.size != 4) null else LabelBox(p[0], v[0], v[1], v[2], v[3])
            }
            val doors = g.places().filter { it.kind == PlaceKind.ROOM }.associate { r ->
                r.label!! to r.nodeIds.map { g.nodes.getValue(it).position }
            }
            val finder = RoomFinder(
                walls,
                labels,
                doors,
                corridors = g.edges.flatMap { it.polyline.zipWithNext() },
                corridorHalfWidthPx = w * 2 * 0.01,
            )
            val far = mutableListOf<String>()
            for (b in labels) {
                val c = b.center
                for (p in listOf(
                    c,
                    PixelPoint(c.x, b.top - 10),
                    PixelPoint(c.x, b.bottom + 10),
                    PixelPoint(b.left - 10, c.y),
                    PixelPoint(b.right + 10, c.y),
                )) {
                    val hit = finder.roomAt(p, 12.0) ?: continue
                    val d = labels.filter { it.label == hit.label }
                        .minOfOrNull { it.center.distanceTo(p) } ?: continue
                    if (hit.label != b.label && d > FAR_PX) {
                        far += "${b.label}->${hit.label} ${d.toInt()}"
                    }
                }
            }
            assertTrue(far.isEmpty(), "floor $f: $far")
        }
    }

    private companion object {
        const val FAR_PX = 200.0
    }
}
