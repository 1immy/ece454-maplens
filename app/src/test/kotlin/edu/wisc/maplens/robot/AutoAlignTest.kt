package edu.wisc.maplens.robot

import edu.wisc.maplens.model.FloorGraph
import edu.wisc.maplens.model.FloorGraphJson
import edu.wisc.maplens.model.PixelPoint
import edu.wisc.maplens.model.edgePoints
import java.io.File
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * temi's map is made here from the real EH 3rd floor: the corridors temi "drove" (a part of
 * the floor) become free cells 2 m wide with walls beside them, in temi's frame, under a known
 * rotation, scale and shift. The fit has to find that transform again.
 */
class AutoAlignTest {
    private val folder = File(
        checkNotNull(System.getProperty("maplens.fixtures")) { "run with Gradle" },
        "maps/buildings/engineering-hall",
    )
    private val graph: FloorGraph =
        FloorGraphJson.decode(File(folder, "floor-3.graph.json").readText())
    private val lines = graph.edges.map { graph.edgePoints(it) }
    private val field = CorridorField(lines, 2000, 1076)

    /** EH 3rd floor poster: 1699 px of outer wall for EH's 160.3 m (OpenStreetMap). */
    private val truePxPerMeter = 10.6

    private fun truth(rotationDeg: Double, tx: Double, ty: Double): MapAlignment {
        val t = Math.toRadians(rotationDeg)
        return MapAlignment.of(truePxPerMeter * cos(t), truePxPerMeter * sin(t), tx, ty)
    }

    /**
     * temi's grid for the corridors [keep] selects, under [truth]: free within 1 m of a
     * corridor centreline, a wall from 1 m to 1.25 m, unknown beyond. Some noise cells.
     */
    private fun temiMap(
        truth: MapAlignment,
        keep: (List<PixelPoint>) -> Boolean,
        rowsUp: Boolean = true,
        resolution: Double = 0.05,
    ): OccupancyGrid {
        val robotLines = lines.filter(keep).map { line ->
            line.map { truth.toRobot(it) }
        }
        val xs = robotLines.flatten().map { it.first }
        val ys = robotLines.flatten().map { it.second }
        val ox = xs.min() - 3
        val oy = ys.min() - 3
        val w = ((xs.max() + 3 - ox) / resolution).toInt()
        val h = ((ys.max() + 3 - oy) / resolution).toInt()
        val d = FloatArray(w * h) { Float.MAX_VALUE / 4 }
        fun index(x: Double, y: Double): Int? {
            val c = floor((x - ox) / resolution).toInt()
            val up = floor((y - oy) / resolution).toInt()
            val r = if (rowsUp) up else h - 1 - up
            return if (c in 0 until w && r in 0 until h) r * w + c else null
        }
        for (line in robotLines) {
            for ((p, q) in line.zipWithNext()) {
                val length = hypot(q.first - p.first, q.second - p.second)
                val n = (length / (resolution / 2)).toInt() + 1
                for (i in 0..n) {
                    val t = i.toDouble() / n
                    index(p.first + (q.first - p.first) * t, p.second + (q.second - p.second) * t)
                        ?.let { d[it] = 0f }
                }
            }
        }
        OccupancyGrid.chamfer(d, w, h)
        val random = Random(7)
        val cells = IntArray(w * h) { i ->
            val m = d[i] * resolution
            when {
                m <= 1.0 -> if (random.nextDouble() < 0.01) 100 else 0
                m <= 1.25 -> 100
                else -> -1
            }
        }
        return OccupancyGrid(w, h, resolution, ox, oy, cells, rowsUp)
    }

    /** Where a few junctions land, fitted vs true, metres. */
    private fun worstErrorM(
        fit: AlignFit,
        truth: MapAlignment,
        near: (PixelPoint) -> Boolean
    ): Double =
        graph.nodes.values.map { it.position }.filter(near).maxOf { p ->
            val (x, y) = truth.toRobot(p)
            fit.alignment.toMap(x, y).distanceTo(p) / truePxPerMeter
        }

    /** The east wing, around 3418 and the elevators, where a kiosk temi would work. */
    private val eastWing: (PixelPoint) -> Boolean = { it.x > 1100 }

    @Test
    fun `finds rotation, scale and shift from the dock and a part of the floor`() {
        val truth = truth(rotationDeg = 37.0, tx = 1400.0, ty = 700.0)
        val grid = temiMap(truth, keep = { line -> line.all(eastWing) })
        val dockMap = graph.nodes.getValue(graph.startNodeId).position
        val (dx, dy) = truth.toRobot(dockMap)
        // Prior off by 7% (the step-length estimate, 11.3 px/m), as in the app.
        val fit = assertNotNull(
            AutoAlign.fit(grid, field, 11.3, AutoAlign.Dock(dockMap, dx, dy)),
        )
        assertTrue(fit.good, "inliers ${fit.inliers}")
        assertEquals(truePxPerMeter, fit.pxPerMeter, 0.25)
        assertEquals(37.0, fit.rotationDeg, 1.0)
        val worst = worstErrorM(fit, truth, eastWing)
        assertTrue(worst < 0.5, "worst junction error $worst m")
    }

    @Test
    fun `reads temi's grid with either row order`() {
        val truth = truth(rotationDeg = -120.0, tx = 900.0, ty = 300.0)
        val grid = temiMap(truth, keep = { line -> line.all(eastWing) }, rowsUp = false)
        val dockMap = graph.nodes.getValue(graph.startNodeId).position
        val (dx, dy) = truth.toRobot(dockMap)
        // The SDK doesn't say how rows run: the app reads it one way, the fit tries both.
        val asRead =
            OccupancyGrid(
                grid.width,
                grid.height,
                grid.resolution,
                grid.originX,
                grid.originY,
                grid.cells
            )
        val fit = assertNotNull(AutoAlign.fit(asRead, field, 10.6, AutoAlign.Dock(dockMap, dx, dy)))
        assertTrue(fit.good, "inliers ${fit.inliers}")
        assertEquals(false, fit.rowsUp)
    }

    @Test
    fun `without the dock, a well-mapped floor still fits`() {
        val truth = truth(rotationDeg = 200.0, tx = 1000.0, ty = 500.0)
        // Most of the floor driven: enough corners that the fit can't slide.
        val grid = temiMap(truth, keep = { true }, resolution = 0.1)
        val fit = assertNotNull(AutoAlign.fit(grid, field, 10.6))
        assertTrue(fit.good, "inliers ${fit.inliers}")
        val worst = worstErrorM(fit, truth) { true }
        assertTrue(worst < 0.8, "worst junction error $worst m")
    }

    @Test
    fun `a made-up temi map lines up again`() {
        val truth = truth(rotationDeg = 33.0, tx = 1440.0, ty = 760.0)
        val dock = PixelPoint(1440.0, 760.0)
        val grid = assertNotNull(
            SyntheticTemiMap.build(graph, truth, resolution = 0.05) { it.distanceTo(dock) < 400 },
        )
        val (dx, dy) = truth.toRobot(dock)
        val fit = assertNotNull(AutoAlign.fit(grid, field, 11.3, AutoAlign.Dock(dock, dx, dy)))
        assertTrue(fit.good, "inliers ${fit.inliers}")
        assertEquals(33.0, fit.rotationDeg, 1.0)
        assertEquals(null, SyntheticTemiMap.build(graph, truth) { false })
    }

    @Test
    fun `too little mapped gives no fit`() {
        val cells = IntArray(40 * 40) { -1 }
        assertEquals(null, AutoAlign.fit(OccupancyGrid(40, 40, 0.05, 0.0, 0.0, cells), field, 10.6))
    }
}
