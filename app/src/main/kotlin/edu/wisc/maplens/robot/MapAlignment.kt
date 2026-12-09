package edu.wisc.maplens.robot

import edu.wisc.maplens.model.PixelPoint
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

/** A place known in both maps: a MapLens point and where temi's map has it (metres). */
data class Anchor(val label: String, val map: PixelPoint, val robotX: Double, val robotY: Double)

/**
 * Converts between temi's map (metres, x/y as its SDK reports, yaw counter-clockwise) and the
 * MapLens map (pixels of the straightened poster, y down, bearings clockwise).
 *
 * A similarity transform (rotation, uniform scale, shift, and the y-flip between the frames)
 * fitted by least squares to two or more [Anchor]s: drive temi to a junction, tap "use temi's
 * position here" for that node, repeat at a second, well-separated junction. More anchors
 * average out placement error; [rmsPx] says how well they agree. A posted map that isn't to
 * scale will show up as a large residual: then anchor near where temi will actually walk.
 */
class MapAlignment private constructor(
    /** With [b]: scale × (cos, sin) of the rotation between the frames. */
    val a: Double,
    val b: Double,
    /** Where temi's map origin lands on the MapLens map, px. */
    val tx: Double,
    val ty: Double,
    /** Root-mean-square misfit of the anchors, map px. */
    val rmsPx: Double,
    /**
     * Parts of temi's map that need their own transform: temi restarted while mapping and
     * carried on turned and shifted. Each covers the temi points listed with it; a point uses
     * the part whose points are nearest. Empty: [a], [b], [tx], [ty] hold everywhere.
     */
    val parts: List<Part> = emptyList(),
) {
    /** One piece of a [MapAlignment]: its transform and sample points of temi's map it covers. */
    class Part(
        val a: Double,
        val b: Double,
        val tx: Double,
        val ty: Double,
        /** temi metres, x0, y0, x1, y1, … (a point every metre or two is plenty). */
        val robotPoints: DoubleArray,
    ) {
        internal val mapPoints: DoubleArray by lazy {
            DoubleArray(robotPoints.size).also { out ->
                for (i in robotPoints.indices step 2) {
                    val x = robotPoints[i]
                    val y = robotPoints[i + 1]
                    out[i] = a * x + b * y + tx
                    out[i + 1] = b * x - a * y + ty
                }
            }
        }
    }

    /** Map pixels per robot metre. */
    val scale: Double get() = hypot(a, b)

    private fun nearest(points: (Part) -> DoubleArray, x: Double, y: Double): Part? {
        if (parts.size < 2) return parts.firstOrNull()
        return parts.minByOrNull { part ->
            val v = points(part)
            var best = Double.MAX_VALUE
            for (i in v.indices step 2) {
                val dx = v[i] - x
                val dy = v[i + 1] - y
                val d = dx * dx + dy * dy
                if (d < best) best = d
            }
            // Map points are in px: compare like with like by putting both in metres.
            if (points === MAP_POINTS) best / (part.a * part.a + part.b * part.b) else best
        }
    }

    /** The transform at temi's ([x], [y]) or at map point [p]. */
    private fun at(x: Double, y: Double) = nearest(ROBOT_POINTS, x, y)
    private fun at(p: PixelPoint) = nearest(MAP_POINTS, p.x, p.y)

    /** temi metres → MapLens pixels. With q = (x, −y): p = R·s·q + t. */
    fun toMap(x: Double, y: Double): PixelPoint {
        val k = at(x, y)
        return if (k != null) toMap(k.a, k.b, k.tx, k.ty, x, y) else toMap(a, b, tx, ty, x, y)
    }

    /** MapLens pixels → temi metres. */
    fun toRobot(p: PixelPoint): Pair<Double, Double> {
        val k = at(p)
        return if (k != null) toRobot(k.a, k.b, k.tx, k.ty, p) else toRobot(a, b, tx, ty, p)
    }

    /**
     * temi yaw (counter-clockwise, radians) → MapLens bearing (clockwise from map +x), for
     * temi at ([x], [y]) when the map has [parts].
     */
    fun toMapBearing(yaw: Double, x: Double? = null, y: Double? = null): Double {
        val k = if (x != null && y != null) at(x, y) else parts.firstOrNull()
        val ka = k?.a ?: a
        val kb = k?.b ?: b
        return atan2(kb * cos(yaw) - ka * sin(yaw), ka * cos(yaw) + kb * sin(yaw))
    }

    /** MapLens bearing → temi yaw, near map point [near] when the map has [parts]. */
    fun toRobotYaw(bearing: Double, near: PixelPoint? = null): Double {
        val o = near ?: PixelPoint(tx, ty)
        val (x0, y0) = toRobot(o)
        val (x1, y1) = toRobot(PixelPoint(o.x + cos(bearing), o.y + sin(bearing)))
        return atan2(y1 - y0, x1 - x0)
    }

    companion object {
        /** Least-squares fit to [anchors]; null with fewer than two distinct ones. */
        fun fit(anchors: List<Anchor>): MapAlignment? {
            if (anchors.size < 2) return null
            // Work with q = (x, −y) so both frames have the same handedness, then solve
            // p = [a b; b −a]-free form: p.x = a·qx − b'·qy … as a standard similarity on q.
            val qx = anchors.map { it.robotX }
            val qy = anchors.map { -it.robotY }
            val px = anchors.map { it.map.x }
            val py = anchors.map { it.map.y }
            val mqx = qx.average()
            val mqy = qy.average()
            val mpx = px.average()
            val mpy = py.average()
            var sxx = 0.0
            var sxy = 0.0
            var norm = 0.0
            for (i in anchors.indices) {
                val ux = qx[i] - mqx
                val uy = qy[i] - mqy
                val vx = px[i] - mpx
                val vy = py[i] - mpy
                sxx += ux * vx + uy * vy
                sxy += ux * vy - uy * vx
                norm += ux * ux + uy * uy
            }
            if (norm < 1e-9) return null
            // p = [c −d; d c]·q + t, with c = sxx/norm, d = sxy/norm.
            val c = sxx / norm
            val d = sxy / norm
            // In terms of (x, y): p.x = c·x + d·y + tx, p.y = d·x − c·y + ty.
            val tx = mpx - (c * mqx - d * mqy)
            val ty = mpy - (d * mqx + c * mqy)
            val fitted = MapAlignment(c, d, tx, ty, 0.0)
            val rms = sqrt(
                anchors.sumOf {
                    val p = fitted.toMap(it.robotX, it.robotY)
                    val ex = p.x - it.map.x
                    val ey = p.y - it.map.y
                    ex * ex + ey * ey
                } / anchors.size,
            )
            return MapAlignment(c, d, tx, ty, rms)
        }

        /**
         * The alignment with these parameters, as saved, or from [AutoAlign]: temi metres
         * (x, −y) turned by atan2([b], [a]), scaled by |([a], [b])| px per metre, then shifted.
         */
        fun of(a: Double, b: Double, tx: Double, ty: Double, rmsPx: Double = 0.0): MapAlignment {
            require(a * a + b * b > 1e-12) { "zero scale" }
            return MapAlignment(a, b, tx, ty, rmsPx)
        }

        /** Several [parts], each with its own transform; the first also stands for the whole. */
        fun ofParts(parts: List<Part>, rmsPx: Double = 0.0): MapAlignment {
            require(parts.isNotEmpty()) { "no parts" }
            val p = parts.first()
            require(parts.all { it.a * it.a + it.b * it.b > 1e-12 }) { "zero scale" }
            return MapAlignment(p.a, p.b, p.tx, p.ty, rmsPx, parts)
        }

        private val ROBOT_POINTS: (Part) -> DoubleArray = { it.robotPoints }
        private val MAP_POINTS: (Part) -> DoubleArray = { it.mapPoints }

        private fun toMap(a: Double, b: Double, tx: Double, ty: Double, x: Double, y: Double) =
            PixelPoint(a * x + b * y + tx, b * x - a * y + ty)

        private fun toRobot(
            a: Double,
            b: Double,
            tx: Double,
            ty: Double,
            p: PixelPoint,
        ): Pair<Double, Double> {
            val dx = p.x - tx
            val dy = p.y - ty
            val n = a * a + b * b
            return Pair((a * dx + b * dy) / n, (b * dx - a * dy) / n)
        }

        /** A made-up alignment for the simulator: [pxPerMeter] px per metre, map origin at 0. */
        fun simulated(
            pxPerMeter: Double
        ): MapAlignment = MapAlignment(pxPerMeter, 0.0, 0.0, 0.0, 0.0)
    }
}
