package edu.wisc.maplens.building

import edu.wisc.maplens.model.FloorGraph
import edu.wisc.maplens.routing.Router
import edu.wisc.maplens.routing.routeToLabel

/**
 * What changing floors costs, in metres of level walking, so a route can weigh an elevator
 * across the building against stairs close by. Rough figures, not measured: one flight of EH
 * stairs climbs about 4 m, and an elevator ride is mostly the wait.
 */
data class TransferCosts(
    val elevatorWaitMeters: Double = 30.0,
    val elevatorPerFloorMeters: Double = 3.0,
    val stairsPerFloorMeters: Double = 12.0,
    /** Stride used to turn a floor's px/step into px/m, as `TrackingConfig`. */
    val strideMeters: Double = 0.7,
)

/** Where a destination is: a room number, or a single node such as an exit. */
sealed interface Target {
    data class Room(val label: String) : Target

    data class Node(val nodeId: String) : Target
}

/**
 * A walk to another floor: this floor to [connector], ride or climb, then [connector] to the
 * target on [toFloor]. Distances are metres on each floor's own scale.
 */
data class FloorChange(
    val connector: Connector,
    val fromFloor: String,
    val toFloor: String,
    /** The connector's node on each floor. */
    val fromNode: String,
    val toNode: String,
    val walkBeforeMeters: Double,
    val walkAfterMeters: Double,
    val transferMeters: Double,
) {
    /** What the route weighs: both walks plus the ride or climb as metres of walking. */
    val totalMeters get() = walkBeforeMeters + transferMeters + walkAfterMeters

    /** The distance actually walked, on both floors (no ride or climb). */
    fun walkingMeters() = walkBeforeMeters + walkAfterMeters
}

/**
 * Picks the stairs or elevator for a walk between floors: the one with the least walking,
 * counting the climb or wait as [TransferCosts]. Each floor's graph is routed on its own, with
 * the same router as single-floor walks, so a floor-change route is two ordinary routes joined
 * at a shaft.
 */
class FloorPlanner(
    private val building: Building,
    private val router: Router,
    private val costs: TransferCosts = TransferCosts(),
) {
    /**
     * Best way from [fromNode] on [fromFloor] to [target] on [toFloor]; null when no connector
     * links them with routes on both sides. [via] keeps to elevators (step-free) or to stairs;
     * null takes whichever is quickest.
     */
    fun plan(
        fromFloor: String,
        fromGraph: FloorGraph,
        fromNode: String,
        toFloor: String,
        toGraph: FloorGraph,
        target: Target,
        via: ConnectorKind? = null,
    ): FloorChange? {
        require(fromFloor != toFloor) { "same floor: route it directly" }
        val before = pxPerMeter(fromFloor)
        val after = pxPerMeter(toFloor)
        val flights = building.floorsApart(fromFloor, toFloor)
        return building.connectorsBetween(fromFloor, toFloor)
            .filter { via == null || it.kind == via }
            .mapNotNull { c ->
                val a = c.stops.getValue(fromFloor)
                val b = c.stops.getValue(toFloor)
                if (a !in fromGraph.nodes || b !in toGraph.nodes) return@mapNotNull null
                val walkBefore = if (a == fromNode) {
                    0.0
                } else {
                    router.route(fromGraph, fromNode, a)?.lengthPx ?: return@mapNotNull null
                }
                val walkAfter = when (target) {
                    is Target.Room -> router.routeToLabel(toGraph, b, target.label)?.lengthPx
                    is Target.Node -> if (target.nodeId == b) {
                        0.0
                    } else {
                        router.route(toGraph, b, target.nodeId)?.lengthPx
                    }
                } ?: return@mapNotNull null
                FloorChange(
                    connector = c,
                    fromFloor = fromFloor,
                    toFloor = toFloor,
                    fromNode = a,
                    toNode = b,
                    walkBeforeMeters = walkBefore / before,
                    walkAfterMeters = walkAfter / after,
                    transferMeters = transferMeters(c.kind, flights),
                )
            }
            .minByOrNull { it.totalMeters }
    }

    fun transferMeters(kind: ConnectorKind, flights: Int): Double = when (kind) {
        ConnectorKind.ELEVATOR -> costs.elevatorWaitMeters + costs.elevatorPerFloorMeters * flights
        ConnectorKind.STAIRS -> costs.stairsPerFloorMeters * flights
    }

    private fun pxPerMeter(floor: String) =
        checkNotNull(building.floor(floor)).stepLengthPx / costs.strideMeters
}
