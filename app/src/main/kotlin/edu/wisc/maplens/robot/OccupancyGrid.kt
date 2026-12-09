package edu.wisc.maplens.robot

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max

/**
 * temi's own map of a floor, as its SDK's `getMapData()` gives it: an occupancy grid in metres
 * (`MapInfo`: width, height, resolution, origin; `MapImage.data`: one value per cell, row-major,
 * -1 unknown, 0 free … 100 occupied).
 *
 * temi builds this map itself with its lidar the first time it is driven around a floor; it
 * cannot take a floor plan instead. [AutoAlign] lines it up with the MapLens poster map.
 *
 * [rowsUp] says how rows run: true when row 0 is at [originY] and rows go up in y (the usual
 * occupancy-grid layout). The SDK doesn't document it, so [AutoAlign] tries both.
 */
class OccupancyGrid(
    val width: Int,
    val height: Int,
    /** Metres per cell. */
    val resolution: Double,
    val originX: Double,
    val originY: Double,
    val cells: IntArray,
    val rowsUp: Boolean = true,
) {
    init {
        require(width > 0 && height > 0 && cells.size == width * height) {
            "grid ${width}x$height has ${cells.size} cells"
        }
        require(resolution > 0) { "resolution $resolution" }
    }

    val widthMeters: Double get() = width * resolution
    val heightMeters: Double get() = height * resolution

    fun value(col: Int, row: Int): Int = cells[row * width + col]

    fun isFree(col: Int, row: Int): Boolean = value(col, row) in 0..FREE_MAX

    fun isWall(col: Int, row: Int): Boolean = value(col, row) >= WALL_MIN

    /** The cell under temi-frame point ([x], [y]), or null outside the grid. */
    fun cellAt(x: Double, y: Double): Pair<Int, Int>? {
        val col = floor((x - originX) / resolution).toInt()
        val up = floor((y - originY) / resolution).toInt()
        val row = if (rowsUp) up else height - 1 - up
        if (col !in 0 until width || row !in 0 until height) return null
        return col to row
    }

    /** The temi-frame centre of a cell. */
    fun center(col: Int, row: Int): Pair<Double, Double> {
        val up = if (rowsUp) row else height - 1 - row
        return Pair(originX + (col + 0.5) * resolution, originY + (up + 0.5) * resolution)
    }

    /**
     * The nearest point to temi-frame ([x], [y]) with free space at least [clearM] all round,
     * looking no farther than [searchM]; null if there is none. temi refuses a go-to it can't
     * fit at, and the poster's corridor lines can sit half a metre off temi's own corridors.
     */
    fun roomyNear(
        x: Double,
        y: Double,
        clearM: Double = ROOMY_M,
        searchM: Double = ROOMY_SEARCH_M,
    ): Pair<Double, Double>? {
        val (c0, r0) = cellAt(x, y) ?: return null
        val need = ceil(clearM / resolution).toInt()
        val reach = ceil(searchM / resolution).toInt()
        val around = offsets(need)
        for ((dc, dr) in offsets(reach).sortedBy { (dc, dr) -> dc * dc + dr * dr }) {
            val c = c0 + dc
            val r = r0 + dr
            val roomy = around.all { (oc, or) ->
                val cc = c + oc
                val rr = r + or
                cc in 0 until width && rr in 0 until height && isFree(cc, rr)
            }
            if (roomy) return center(c, r)
        }
        return null
    }

    private fun offsets(radius: Int): List<Pair<Int, Int>> =
        (-radius..radius).flatMap { dr ->
            (-radius..radius).filter { dc -> dc * dc + dr * dr <= radius * radius }.map { it to dr }
        }

    /** The same cells read with the other row order. */
    fun withRowsUp(up: Boolean): OccupancyGrid =
        if (up == rowsUp) {
            this
        } else {
            OccupancyGrid(
                width,
                height,
                resolution,
                originX,
                originY,
                cells,
                up
            )
        }

    /**
     * Points down the middle of the corridors temi has driven: free cells at least [clearM]
     * from any wall, thinned to about one per [stepM] square. These are what [AutoAlign] lays
     * onto the MapLens corridors.
     */
    fun corridorPoints(
        clearM: Double = CLEAR_M,
        stepM: Double = STEP_M
    ): List<Pair<Double, Double>> {
        val clear = wallDistance()
        val need = clearM / resolution
        val block = max(1, (stepM / resolution).toInt())
        val best = HashMap<Long, Pair<Int, Float>>()
        for (row in 0 until height) {
            for (col in 0 until width) {
                if (!isFree(col, row)) continue
                val d = clear[row * width + col]
                if (d < need) continue
                // Keep the cell furthest from walls in each block: the corridor's middle.
                val key = (row / block).toLong() * (width / block + 1) + col / block
                val kept = best[key]
                if (kept == null || d > kept.second) best[key] = (row * width + col) to d
            }
        }
        return best.values.sortedBy { it.first }.map { (i, _) -> center(i % width, i / width) }
    }

    /**
     * Distance in cells from every cell to the nearest wall cell (two-pass chamfer, 1 and √2).
     * Unknown cells count as walls too: temi hasn't seen past them.
     */
    internal fun wallDistance(): FloatArray {
        val inf = Float.MAX_VALUE / 4
        val d = FloatArray(width * height) { i ->
            val v = cells[i]
            if (v < 0 || v >= WALL_MIN) 0f else inf
        }
        chamfer(d, width, height)
        return d
    }

    companion object {
        /** Occupancy at or below this is free floor. */
        const val FREE_MAX = 25

        /** Occupancy at or above this is a wall or obstacle. */
        const val WALL_MIN = 65

        /** A corridor's middle: at least this far from both walls (corridors are ~2 m wide). */
        const val CLEAR_M = 0.45

        /** About one corridor point per this many metres. */
        const val STEP_M = 0.5

        /** A go-to target needs this much free floor all round (temi is ~0.5 m across). */
        const val ROOMY_M = 0.45

        /** ...found within this distance of where the poster route put it. */
        const val ROOMY_SEARCH_M = 1.5

        /**
         * In-place chamfer distance transform (steps 1 and √2, in cell units) of [d]: zero
         * cells are sources, the rest start large.
         */
        internal fun chamfer(d: FloatArray, w: Int, h: Int) {
            val a = 1f
            val b = 1.4142f
            for (y in 0 until h) {
                for (x in 0 until w) {
                    val i = y * w + x
                    var v = d[i]
                    if (x > 0) v = minOf(v, d[i - 1] + a)
                    if (y > 0) {
                        v = minOf(v, d[i - w] + a)
                        if (x > 0) v = minOf(v, d[i - w - 1] + b)
                        if (x < w - 1) v = minOf(v, d[i - w + 1] + b)
                    }
                    d[i] = v
                }
            }
            for (y in h - 1 downTo 0) {
                for (x in w - 1 downTo 0) {
                    val i = y * w + x
                    var v = d[i]
                    if (x < w - 1) v = minOf(v, d[i + 1] + a)
                    if (y < h - 1) {
                        v = minOf(v, d[i + w] + a)
                        if (x < w - 1) v = minOf(v, d[i + w + 1] + b)
                        if (x > 0) v = minOf(v, d[i + w - 1] + b)
                    }
                    d[i] = v
                }
            }
        }
    }
}
