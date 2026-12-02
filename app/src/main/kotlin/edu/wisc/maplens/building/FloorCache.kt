package edu.wisc.maplens.building

import android.content.Context
import android.graphics.Bitmap
import edu.wisc.maplens.model.FloorGraph
import edu.wisc.maplens.nav.LabelBox
import edu.wisc.maplens.nav.MapRooms
import edu.wisc.maplens.nav.WallGrid
import edu.wisc.maplens.nav.smoothedCorridors
import java.util.concurrent.Executors

/**
 * A bundled floor, ready to show: its smoothed graph, image, printed room numbers and wall
 * grid. Building one takes a while (decode, smoothing, wall grid), so each is built once per
 * process and kept: switching floors then only redraws.
 */
class ReadyFloor(
    val graph: FloorGraph,
    val image: Bitmap,
    val labels: List<LabelBox>,
    val walls: WallGrid,
) {
    /** Walking distances from the floor's start, per place key: filled by the first screen. */
    @Volatile var distances: Map<String, Double>? = null
}

/** Process-wide cache of [ReadyFloor]s and smoothed graphs of bundled buildings. */
object FloorCache {
    private val floors = mutableMapOf<String, ReadyFloor>()
    private val graphs = mutableMapOf<String, FloorGraph>()
    private val warmer = Executors.newSingleThreadExecutor { r ->
        Thread(r, "floor-cache").apply {
            isDaemon = true
            priority = Thread.MIN_PRIORITY
        }
    }

    private fun key(b: Building, f: BuildingFloor) = "${b.id}/${f.id}"

    /** [f]'s graph with smoothed corridors (small; for search and planning across floors). */
    fun graph(context: Context, b: Building, f: BuildingFloor): FloorGraph {
        val k = key(b, f)
        synchronized(graphs) { graphs[k] }?.let { return it }
        val g = BuildingAssets.loadGraph(context, b, f).smoothedCorridors()
        return synchronized(graphs) { graphs.getOrPut(k) { g } }
    }

    /** [f] if it is already built (never blocks), else null. */
    fun peek(
        b: Building,
        f: BuildingFloor
    ): ReadyFloor? = synchronized(floors) { floors[key(b, f)] }

    /** [f] ready to show. Blocks while it is built: call off the UI thread. */
    fun floor(context: Context, b: Building, f: BuildingFloor): ReadyFloor {
        val k = key(b, f)
        synchronized(floors) { floors[k] }?.let { return it }
        // One build per floor: a second caller waits for it instead of building it again.
        val lock = synchronized(locks) { locks.getOrPut(k) { Any() } }
        return synchronized(lock) {
            synchronized(floors) { floors[k] } ?: build(context, b, f).also {
                synchronized(floors) { floors[k] = it }
            }
        }
    }

    private val locks = mutableMapOf<String, Any>()

    private fun build(context: Context, b: Building, f: BuildingFloor): ReadyFloor {
        // 16-bit colour: the plans are flat colours, and five floors stay in memory.
        val image = BuildingAssets.loadImage(
            context,
            b,
            f,
            android.graphics.BitmapFactory.Options().apply {
                inPreferredConfig = Bitmap.Config.RGB_565
            },
        )
        return ReadyFloor(
            graph(context, b, f),
            image,
            BuildingAssets.loadLabels(context, b, f),
            MapRooms.walls(image),
        )
    }

    /**
     * Builds every floor of [b] in the background, [first] first, so opening the building or
     * switching floors later finds them ready. Floors already built are skipped.
     */
    fun warm(context: Context, b: Building, first: BuildingFloor? = null) {
        val app = context.applicationContext
        val order = listOfNotNull(first) + b.floorsByLevel.filter { it.id != first?.id }
        for (f in order) {
            if (synchronized(floors) { key(b, f) in floors }) continue
            warmer.execute { runCatching { floor(app, b, f) } }
        }
    }
}
