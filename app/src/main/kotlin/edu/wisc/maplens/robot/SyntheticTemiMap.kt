package edu.wisc.maplens.robot

import edu.wisc.maplens.model.FloorGraph
import edu.wisc.maplens.model.PixelPoint
import edu.wisc.maplens.model.edgePoints
import kotlin.math.floor
import kotlin.math.hypot

/**
 * A pretend temi map made from the poster's own corridors, for trying things without temi:
 * the setup's "Try on a made-up temi map", and the simulator's map creation, where the map
 * grows around wherever the pretend temi has driven.
 *
 * Corridors the [keep] test passes become free cells 2 m wide with a wall each side, in temi's
 * frame under [truth] (poster px ↔ temi metres); everything else is unknown.
 */
object SyntheticTemiMap {
    fun build(
        graph: FloorGraph,
        truth: MapAlignment,
        resolution: Double = 0.1,
        keep: (PixelPoint) -> Boolean,
    ): OccupancyGrid? {
        val lines = graph.edges.map { graph.edgePoints(it) }
            .map { line -> line.filter(keep) }
            .filter { it.size >= 2 }
            .map { line -> line.map { truth.toRobot(it) } }
        if (lines.isEmpty()) return null
        val xs = lines.flatten().map { it.first }
        val ys = lines.flatten().map { it.second }
        val ox = xs.min() - MARGIN_M
        val oy = ys.min() - MARGIN_M
        val w = ((xs.max() + MARGIN_M - ox) / resolution).toInt().coerceAtLeast(1)
        val h = ((ys.max() + MARGIN_M - oy) / resolution).toInt().coerceAtLeast(1)
        val d = FloatArray(w * h) { Float.MAX_VALUE / 4 }
        for (line in lines) {
            for ((p, q) in line.zipWithNext()) {
                val length = hypot(q.first - p.first, q.second - p.second)
                val n = (length / (resolution / 2)).toInt() + 1
                for (i in 0..n) {
                    val x = p.first + (q.first - p.first) * i / n
                    val y = p.second + (q.second - p.second) * i / n
                    val c = floor((x - ox) / resolution).toInt()
                    val r = floor((y - oy) / resolution).toInt()
                    if (c in 0 until w && r in 0 until h) d[r * w + c] = 0f
                }
            }
        }
        OccupancyGrid.chamfer(d, w, h)
        val cells = IntArray(w * h) {
            val m = d[it] * resolution
            if (m <= HALF_WIDTH_M) 0 else if (m <= HALF_WIDTH_M + WALL_M) 100 else -1
        }
        return OccupancyGrid(w, h, resolution, ox, oy, cells)
    }

    private const val MARGIN_M = 3.0
    private const val HALF_WIDTH_M = 1.0
    private const val WALL_M = 0.25
}
