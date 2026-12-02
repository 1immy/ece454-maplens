package edu.wisc.maplens.building

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** How a [Connector] moves people between floors. */
enum class ConnectorKind { ELEVATOR, STAIRS }

/**
 * One floor of a bundled [Building]: its own verified graph and the image the graph's pixels
 * refer to. Floors are drawn at different scales, so each carries its own step length.
 */
data class BuildingFloor(
    /** Short id used everywhere else in the building file, e.g. "1" or "B". */
    val id: String,
    /** Physical storey: basement 0, ground 1, and up. */
    val level: Int,
    /** Asset paths, relative to the building's folder. */
    val graph: String,
    val image: String,
    val labels: String?,
    /** Scale k on this floor's image, px per step (0.7 m stride), as `Demo.STEP_LENGTH_PX`. */
    val stepLengthPx: Double,
    /**
     * How far this floor's poster is turned from the building's frame, clockwise in degrees
     * (0 or 180 so far): a poster hung facing the other way is kept as printed, so its text
     * reads upright, and its shafts still sit over the other floors' once turned back.
     */
    val rotationDeg: Double = 0.0,
) {
    /** A map bearing on this floor (radians, clockwise from +x) seen on floor [to]. */
    fun bearingOn(to: BuildingFloor, bearingRad: Double): Double {
        val turned = bearingRad + Math.toRadians(to.rotationDeg - rotationDeg)
        return Math.IEEEremainder(turned, 2 * Math.PI)
    }
}

/**
 * A stair or elevator shaft: the door node it opens onto on each floor it serves. Only the
 * floors listed are reachable through it; a shaft that skips a floor simply doesn't list it.
 */
data class Connector(
    val id: String,
    val kind: ConnectorKind,
    /** Floor id → node id on that floor's graph. */
    val stops: Map<String, String>,
) {
    fun serves(floor: String) = floor in stops
}

/**
 * A developer demo walk on one floor: from one place to another, both as place keys
 * ("room:3418", "elevator:X1"). Demo walks never change floor.
 */
data class DemoWalk(val floor: String, val from: String, val to: String)

/**
 * A building the app ships with: several floors and the stairs and elevators that join them.
 * Loaded from `building.json` beside the floors' graphs and images.
 */
data class Building(
    val id: String,
    val name: String,
    val address: String?,
    val defaultFloor: String,
    val floors: List<BuildingFloor>,
    val connectors: List<Connector>,
    val demoWalks: List<DemoWalk> = emptyList(),
) {
    init {
        require(floors.isNotEmpty()) { "$id has no floors" }
        require(floors.map { it.id }.toSet().size == floors.size) { "$id repeats a floor id" }
        require(floor(defaultFloor) != null) { "$id: default floor $defaultFloor is missing" }
        for (c in connectors) {
            require(c.stops.size >= 2) { "${c.id} joins fewer than two floors" }
            require(c.stops.keys.all { floor(it) != null }) { "${c.id} stops at a missing floor" }
        }
    }

    /** Lowest floor first, as a floor picker lists them bottom to top reversed. */
    val floorsByLevel: List<BuildingFloor> get() = floors.sortedBy { it.level }

    fun floor(id: String): BuildingFloor? = floors.firstOrNull { it.id == id }

    /** The connectors that stop at both [a] and [b]. */
    fun connectorsBetween(a: String, b: String): List<Connector> =
        connectors.filter { it.serves(a) && it.serves(b) }

    /**
     * Storeys between [a] and [b] (1st → 3rd is two flights, whether or not the 2nd floor is
     * bundled). Levels are physical storeys: basement 0, ground 1.
     */
    fun floorsApart(a: String, b: String): Int =
        kotlin.math.abs(checkNotNull(floor(a)).level - checkNotNull(floor(b)).level)

    companion object {
        fun decode(text: String): Building {
            val root = Json.parseToJsonElement(text).jsonObject
            fun JsonObject.str(key: String) = getValue(key).jsonPrimitive.content
            fun JsonObject.optStr(key: String) = get(key)?.jsonPrimitive?.contentOrNull
            val floors = root.getValue("floors").jsonArray.map { e ->
                val o = e.jsonObject
                BuildingFloor(
                    id = o.str("id"),
                    level = o.getValue("level").jsonPrimitive.intOrNull
                        ?: error("floor level must be a number"),
                    graph = o.str("graph"),
                    image = o.str("image"),
                    labels = o.optStr("labels"),
                    stepLengthPx = o.getValue("stepLengthPx").jsonPrimitive.doubleOrNull
                        ?: error("stepLengthPx must be a number"),
                    rotationDeg = o["rotationDeg"]?.jsonPrimitive?.doubleOrNull ?: 0.0,
                )
            }
            val connectors = root["connectors"]?.jsonArray.orEmpty().map { e ->
                val o = e.jsonObject
                Connector(
                    id = o.str("id"),
                    kind = ConnectorKind.valueOf(o.str("kind")),
                    stops = o.getValue(
                        "stops"
                    ).jsonObject.mapValues { it.value.jsonPrimitive.content },
                )
            }
            val walks = root["demoWalks"]?.jsonArray.orEmpty().map { e ->
                val o = e.jsonObject
                DemoWalk(o.str("floor"), o.str("from"), o.str("to"))
            }
            return Building(
                id = root.str("id"),
                name = root.str("name"),
                address = root.optStr("address"),
                defaultFloor = root.str("defaultFloor"),
                floors = floors,
                connectors = connectors,
                demoWalks = walks,
            )
        }
    }
}
