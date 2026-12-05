package edu.wisc.maplens.robot

import edu.wisc.maplens.model.PixelPoint
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.sin

/**
 * How far any point of the MapLens map is from the nearest corridor centreline: a distance
 * field over the poster image, [cellPx] px per cell. Built once per floor.
 */
class CorridorField(
    polylines: List<List<PixelPoint>>,
    val imageWidth: Int,
    val imageHeight: Int,
    private val cellPx: Double = CELL_PX,
) {
    private val w = (imageWidth / cellPx).toInt() + 1
    private val h = (imageHeight / cellPx).toInt() + 1
    private val d = FloatArray(w * h) { Float.MAX_VALUE / 4 }

    /** Corridor cells, for placing candidate shifts on corridors. */
    val onCorridor: List<PixelPoint>

    init {
        for (line in polylines) {
            for ((p, q) in line.zipWithNext()) {
                val n = (hypot(q.x - p.x, q.y - p.y) / (cellPx / 2)).toInt() + 1
                for (i in 0..n) {
                    val t = i.toDouble() / n
                    mark(p.x + (q.x - p.x) * t, p.y + (q.y - p.y) * t)
                }
            }
            line.singleOrNull()?.let { mark(it.x, it.y) }
        }
        onCorridor = (0 until w * h).filter { d[it] == 0f }
            .map { PixelPoint((it % w + 0.5) * cellPx, (it / w + 0.5) * cellPx) }
        OccupancyGrid.chamfer(d, w, h)
    }

    private fun mark(x: Double, y: Double) {
        val c = floor(x / cellPx).toInt()
        val r = floor(y / cellPx).toInt()
        if (c in 0 until w && r in 0 until h) d[r * w + c] = 0f
    }

    /** Distance in px from ([x], [y]) to the nearest corridor; [OUTSIDE_PX] off the image. */
    fun distancePx(x: Double, y: Double): Double {
        val c = floor(x / cellPx).toInt()
        val r = floor(y / cellPx).toInt()
        if (c !in 0 until w || r !in 0 until h) return OUTSIDE_PX
        return d[r * w + c] * cellPx
    }

    companion object {
        const val CELL_PX = 4.0
        const val OUTSIDE_PX = 1e6
    }
}

/** A fit of temi's map onto the MapLens map, and how good it is. */
data class AlignFit(
    val alignment: MapAlignment,
    /** Share of temi's corridor points within [AutoAlign.INLIER_M] of a MapLens corridor. */
    val inliers: Double,
    /** Mean distance of temi's corridor points to the nearest MapLens corridor, m (capped). */
    val meanErrorM: Double,
    /** The row order of temi's grid that fitted ([OccupancyGrid.rowsUp]). */
    val rowsUp: Boolean,
    /** How many of temi's corridor points were compared. */
    val points: Int,
) {
    val pxPerMeter: Double get() = alignment.scale

    /** Rotation from temi's map to the poster, degrees. */
    val rotationDeg: Double get() = Math.toDegrees(atan2(alignment.b, alignment.a))

    /** Good enough to guide with, without hand-placed anchors. */
    val good: Boolean get() = inliers >= AutoAlign.GOOD_INLIERS && points >= AutoAlign.MIN_POINTS
}

/**
 * Lines temi's own lidar map up with the MapLens poster map, so temi can be sent to any room
 * the poster shows without marking anchors by hand ([MapAlignment] anchors remain a check).
 *
 * temi's map gives the middle of every corridor it drove ([OccupancyGrid.corridorPoints]); the
 * poster gives every corridor centreline ([CorridorField]). The fit is the rotation, scale and
 * shift that lays temi's corridor middles onto poster corridors. It searches:
 * - **scale** around a prior from the real building ([pxPerMeter], e.g. 10.6 px/m on the EH 3rd
 *   floor poster: its outer walls span 1699 px for EH's 160 m footprint), ± [scaleSpread];
 * - **rotation**, all the way round, since temi's map has an arbitrary heading;
 * - **shift**: pinned by [Dock] when given (temi's home base on its map ↔ where staff tapped the
 *   dock on the poster), otherwise searched over poster corridors;
 * - **row order** of temi's grid, both ways.
 *
 * Long straight corridors look alike along their length, so a fit without the dock can slide
 * along one; the dock removes that. Pure Kotlin, so it runs on temi or in a unit test.
 */
object AutoAlign {
    /** temi's home base on its own map, and where it is on the poster. */
    data class Dock(val map: PixelPoint, val robotX: Double, val robotY: Double)

    /** A temi corridor point this close to a poster corridor fits. */
    const val INLIER_M = 0.6

    /** Distances are capped here so a few unmapped spots don't swamp the score. */
    const val CAP_M = 2.0

    const val GOOD_INLIERS = 0.7
    const val MIN_POINTS = 20

    fun fit(
        grid: OccupancyGrid,
        field: CorridorField,
        pxPerMeter: Double,
        dock: Dock? = null,
        scaleSpread: Double = 0.25,
    ): AlignFit? {
        val fits = listOf(true, false).mapNotNull { up ->
            val points = grid.withRowsUp(up).corridorPoints()
            if (points.size < MIN_POINTS) return@mapNotNull null
            // temi reports the dock's pose in its real frame, whichever way we read the grid:
            // only the right row order puts the corridors where that pose says they are.
            val dockRobot = dock?.let { it.robotX to it.robotY }
            search(points, field, pxPerMeter, scaleSpread, dock?.map, dockRobot)?.let { best ->
                score(points, field, best, up)
            }
        }
        return fits.minByOrNull { it.meanErrorM }
    }

    private data class Pose(val s: Double, val theta: Double, val tx: Double, val ty: Double)

    private fun search(
        points: List<Pair<Double, Double>>,
        field: CorridorField,
        prior: Double,
        spread: Double,
        dockMap: PixelPoint?,
        dockRobot: Pair<Double, Double>?,
    ): Pose? {
        val coarse = sample(points, COARSE_POINTS)
        val scales = steps(prior * (1 - spread), prior * (1 + spread), prior * SCALE_STEP)
        val candidates = ArrayList<Pair<Pose, Double>>()
        if (dockMap != null && dockRobot != null) {
            for (deg in 0 until 360 step 2) {
                val theta = Math.toRadians(deg.toDouble())
                for (s in scales) {
                    val pose = pinned(s, theta, dockMap, dockRobot)
                    candidates += pose to cost(coarse, field, pose)
                }
            }
        } else {
            // Shift so one temi point (nearest the middle of what temi mapped, so certainly on a
            // corridor) lands on each poster corridor cell in turn.
            val pivot = middle(points)
            val spots = sample(field.onCorridor, FREE_SHIFTS)
            val few = sample(coarse, FREE_POINTS)
            for (deg in 0 until 360 step 3) {
                val theta = Math.toRadians(deg.toDouble())
                for (s in steps(prior * (1 - spread), prior * (1 + spread), prior * 0.04)) {
                    for (spot in spots) {
                        val pose = pinned(s, theta, spot, pivot)
                        candidates += pose to cost(few, field, pose)
                    }
                }
            }
        }
        if (candidates.isEmpty()) return null
        val top = candidates.sortedBy { it.second }.take(REFINE_TOP).map { it.first }
        val fine = sample(points, FINE_POINTS)
        val pivot = dockRobot ?: middle(points)
        val shiftM = if (dockRobot != null) DOCK_SHIFT_M else FREE_SHIFT_M
        return top.map { refine(it, pivot, fine, field, shiftM, turnDeg = 2.0) }
            .map { refine(it, pivot, fine, field, shiftM / 4, turnDeg = 0.5) }
            .minByOrNull { cost(fine, field, it) }
    }

    /**
     * Small steps in rotation and scale about temi point [pivot] (so it stays put on the map),
     * and in shift, around [p].
     */
    private fun refine(
        p: Pose,
        pivot: Pair<Double, Double>,
        points: List<Pair<Double, Double>>,
        field: CorridorField,
        shiftM: Double,
        turnDeg: Double,
    ): Pose {
        val at = mapOf(p, pivot)
        var best = p
        var bestCost = cost(points, field, p)
        for (i in -4..4) {
            for (j in -4..4) {
                val theta = p.theta + Math.toRadians(turnDeg * i / 4)
                val s = p.s * (1 + SCALE_STEP * j / 4)
                for (dx in -4..4) {
                    for (dy in -4..4) {
                        val shifted = PixelPoint(
                            at.x + dx * shiftM / 4 * s,
                            at.y + dy * shiftM / 4 * s,
                        )
                        val q = pinned(s, theta, shifted, pivot)
                        val k = cost(points, field, q)
                        if (k < bestCost) {
                            bestCost = k
                            best = q
                        }
                    }
                }
            }
        }
        return best
    }

    private fun mapOf(p: Pose, robot: Pair<Double, Double>): PixelPoint {
        val a = p.s * cos(p.theta)
        val b = p.s * sin(p.theta)
        val (x, y) = robot
        return PixelPoint(a * x + b * y + p.tx, b * x - a * y + p.ty)
    }

    /** The pose that puts temi point [robot] on map point [map]. */
    private fun pinned(
        s: Double,
        theta: Double,
        map: PixelPoint,
        robot: Pair<Double, Double>
    ): Pose {
        val a = s * cos(theta)
        val b = s * sin(theta)
        val (rx, ry) = robot
        return Pose(s, theta, map.x - (a * rx + b * ry), map.y - (b * rx - a * ry))
    }

    private fun cost(points: List<Pair<Double, Double>>, field: CorridorField, p: Pose): Double {
        val a = p.s * cos(p.theta)
        val b = p.s * sin(p.theta)
        var sum = 0.0
        for ((x, y) in points) {
            val d = field.distancePx(a * x + b * y + p.tx, b * x - a * y + p.ty) / p.s
            sum += if (d < CAP_M) d else CAP_M
        }
        return sum / points.size
    }

    private fun score(
        points: List<Pair<Double, Double>>,
        field: CorridorField,
        p: Pose,
        rowsUp: Boolean,
    ): AlignFit {
        val a = p.s * cos(p.theta)
        val b = p.s * sin(p.theta)
        val dists = points.map { (x, y) ->
            minOf(field.distancePx(a * x + b * y + p.tx, b * x - a * y + p.ty) / p.s, CAP_M)
        }
        val alignment = MapAlignment.of(a, b, p.tx, p.ty, dists.average() * p.s)
        return AlignFit(
            alignment = alignment,
            inliers = dists.count { it <= INLIER_M }.toDouble() / dists.size,
            meanErrorM = dists.average(),
            rowsUp = rowsUp,
            points = points.size,
        )
    }

    /** The temi point nearest the middle of what temi mapped: certainly on a corridor. */
    private fun middle(points: List<Pair<Double, Double>>): Pair<Double, Double> {
        val mx = points.sumOf { it.first } / points.size
        val my = points.sumOf { it.second } / points.size
        return points.minBy { hypot(it.first - mx, it.second - my) }
    }

    private fun steps(from: Double, to: Double, step: Double): List<Double> {
        val out = ArrayList<Double>()
        var v = from
        while (v <= to + 1e-9) {
            out += v
            v += step
        }
        return out
    }

    /** At most [n] items, evenly spread. */
    private fun <T> sample(items: List<T>, n: Int): List<T> =
        if (items.size <= n) items else List(n) { items[(it.toLong() * items.size / n).toInt()] }

    private const val SCALE_STEP = 0.02
    private const val COARSE_POINTS = 120
    private const val FINE_POINTS = 400
    private const val FREE_POINTS = 50
    private const val FREE_SHIFTS = 700
    private const val REFINE_TOP = 6
    private const val DOCK_SHIFT_M = 1.5
    private const val FREE_SHIFT_M = 3.0
}
