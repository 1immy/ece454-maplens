package edu.wisc.maplens.nav

import edu.wisc.maplens.mapparse.DoorIds
import edu.wisc.maplens.model.FloorGraph
import edu.wisc.maplens.model.NodeType
import edu.wisc.maplens.model.PixelPoint
import edu.wisc.maplens.routing.nodesForLabel
import edu.wisc.maplens.routing.normalizeLabel
import edu.wisc.maplens.routing.roomDestinations

enum class PlaceKind {
    ROOM,
    EXIT,
    ELEVATOR,
    STAIRS,
    AED,
    RESTROOM_MEN,
    RESTROOM_WOMEN,
    RESTROOM_ACCESSIBLE,
}

/** Landmark labels that mark a restroom's door (the poster's figures): not room numbers. */
const val RESTROOM_MEN_LABEL = "RESTROOM-MEN"
const val RESTROOM_WOMEN_LABEL = "RESTROOM-WOMEN"

/** A restroom with the wheelchair sign: labelled so too, on the same door. */
const val RESTROOM_ACCESSIBLE_LABEL = "RESTROOM-ACCESSIBLE"

/**
 * Something a user can search for and walk to: a room (routed by its label, so the nearest of
 * its doors wins) or a single feature node such as an exit.
 */
data class Place(
    /** Stable id, e.g. "room:3418" or "exit:E23". */
    val key: String,
    val kind: PlaceKind,
    /** Room number for rooms; null for features, which route to [nodeIds] directly. */
    val label: String?,
    val nodeIds: List<String>,
    /** Where the pin goes: the room's first door, or the feature node. */
    val position: PixelPoint,
    /**
     * The parser found no clear doorway, only the corridor beside the room: arriving there
     * means "near the room, check the door sign".
     */
    val approximate: Boolean = false,
    /** Where its number is printed on the map, when known: the pin and the key a tap hits. */
    val printed: LabelBox? = null,
    /**
     * Its number is printed on more than one room ([printed] is this one's): routes go to
     * [nodeIds], this room's own doors, never to the nearest room with the same number.
     */
    val shared: Boolean = false,
)

/**
 * Every room with a door on the graph, then each exit, elevator, AED and restroom. [printed]
 * says where each number is printed: a number printed on several rooms (EH 4th floor's row of
 * 4608, 4611, 4613, 4621) gives one place per room, each with the doors nearest its number,
 * so any of them can be picked and walked to. The first keeps the plain key "room:4608", the
 * others "room:4608@2" and on, left to right as printed.
 */
fun FloorGraph.places(printed: List<LabelBox> = emptyList()): List<Place> {
    val boxes = printed.groupBy { it.label }
    val rooms = roomDestinations().flatMap { label ->
        val doors = nodesForLabel(label)
        val copies = boxes[label].orEmpty().sortedWith(compareBy({ it.left }, { it.top }))
        fun room(key: String, at: List<String>, box: LabelBox?, shared: Boolean) = Place(
            key,
            PlaceKind.ROOM,
            label,
            at,
            nodes.getValue(at.first()).position,
            approximate = at.all(DoorIds::isApproximate),
            printed = box,
            shared = shared,
        )
        if (copies.size < 2) {
            return@flatMap listOf(room("room:$label", doors, copies.firstOrNull(), false))
        }
        val byCopy = doors.groupBy { door ->
            val at = nodes.getValue(door).position
            copies.indices.minBy { copies[it].center.distanceTo(at) }
        }
        val shared = byCopy.size > 1
        copies.indices.filter { it in byCopy }.mapIndexed { n, i ->
            val key = if (n == 0) "room:$label" else "room:$label@${n + 1}"
            room(key, byCopy.getValue(i), copies[i], shared)
        }
    }
    val features = nodes.values
        .mapNotNull { node ->
            val kind = when (node.type) {
                NodeType.EXIT -> PlaceKind.EXIT
                NodeType.ELEVATOR -> PlaceKind.ELEVATOR
                NodeType.STAIRS -> PlaceKind.STAIRS
                NodeType.AED -> PlaceKind.AED
                else -> null
            } ?: return@mapNotNull null
            Place("${kind.name.lowercase()}:${node.id}", kind, null, listOf(node.id), node.position)
        }
        .sortedBy { it.key }
    // A restroom is a landmark on its door: one place per door, so the nearest one wins.
    val restrooms = landmarks.mapNotNull { mark ->
        val kind = when (normalizeLabel(mark.label)) {
            RESTROOM_MEN_LABEL -> PlaceKind.RESTROOM_MEN
            RESTROOM_WOMEN_LABEL -> PlaceKind.RESTROOM_WOMEN
            RESTROOM_ACCESSIBLE_LABEL -> PlaceKind.RESTROOM_ACCESSIBLE
            else -> null
        } ?: return@mapNotNull null
        val node = nodes[mark.nodeId] ?: return@mapNotNull null
        Place("${kind.name.lowercase()}:${node.id}", kind, null, listOf(node.id), node.position)
    }.distinctBy { it.key }.sortedBy { it.key }
    return rooms + features + restrooms
}

/**
 * Walking distance (px) from [from] to each of [all] that can be reached: one Dijkstra pass
 * over the whole floor, then each place's nearest door. Same lengths as routing to each place
 * one by one, without one search per place (a floor has ~150 of them).
 */
fun FloorGraph.walkingDistances(from: String, all: List<Place>): Map<String, Double> {
    if (from !in nodes) return emptyMap()
    val adjacency = adjacency()
    val best = HashMap<String, Double>(nodes.size * 2).apply { put(from, 0.0) }
    val queue = java.util.PriorityQueue<Pair<String, Double>>(compareBy { it.second })
    queue.add(from to 0.0)
    while (queue.isNotEmpty()) {
        val (node, cost) = queue.poll() ?: break
        if (cost > best.getValue(node)) continue
        for ((edge, next) in adjacency[node].orEmpty()) {
            val c = cost + edge.lengthPx
            if (c < (best[next] ?: Double.POSITIVE_INFINITY)) {
                best[next] = c
                queue.add(next to c)
            }
        }
    }
    return all.mapNotNull { p ->
        p.nodeIds.mapNotNull { best[it] }.minOrNull()?.let { p.key to it }
    }
        .toMap()
}

/**
 * Where a walk from room door [door] starts: a door at the end of a walkway into the room is
 * stepped back to where that walkway leaves the corridor. Someone "at" a room stands in the
 * corridor in front of it, so a person facing the room is told to turn a quarter, not to
 * turn around and walk out of the doorway first. A door on the corridor itself is kept.
 */
fun FloorGraph.corridorAtDoor(door: String, maxPx: Double = MAX_WALKWAY_PX): String {
    val adjacency = adjacency()
    if (adjacency[door].orEmpty().size != 1) return door
    var prev = door
    var at = door
    var walked = 0.0
    while (true) {
        val ways = adjacency[at].orEmpty().filter { it.second != prev || at == door }
        if (at != door && adjacency[at].orEmpty().size != 2) return at
        val (edge, next) = ways.singleOrNull() ?: return door
        walked += edge.lengthPx
        // Longer than a doorway walkway: the door is at a corridor's end, keep it.
        if (walked > maxPx) return door
        prev = at
        at = next
    }
}

/**
 * Longest doorway walkway stepped back along (door gap to corridor centre line): a doorway's
 * own stub, about 2.5 m on the bundled floors. A door at the end of anything longer (B22's door
 * at the back of an alcove, a room entered through another) keeps "I'm here" at the door: the
 * corridor at the far end is metres away from where the user stands.
 */
const val MAX_WALKWAY_PX = 30.0

/** Longest stairwell or lift link stepped back along (landing to corridor). */
const val MAX_SHAFT_LINK_PX = 140.0

/** The labelled room nearest to [point] in a straight line, to describe where a feature is. */
fun FloorGraph.nearestRoomLabel(point: PixelPoint): String? {
    val rooms = roomDestinations().toSet()
    return landmarks
        .filter { normalizeLabel(it.label) in rooms && it.nodeId in nodes }
        .minByOrNull { nodes.getValue(it.nodeId).position.distanceTo(point) }
        ?.let { normalizeLabel(it.label) }
}

/** One search hit; [matched] is the part of the room number that matched the query. */
data class PlaceMatch(val place: Place, val matched: IntRange?)

/**
 * Ranks [places] for a typed query, the way a map search box does: the room number typed
 * exactly first, then numbers that start with the query, then ones that contain it, then
 * features whose name starts with it.
 * Within a rank, closer places (by [walkPx], route length from START) come first.
 */
class PlaceSearch(
    private val places: List<Place>,
    private val walkPx: (Place) -> Double?,
) {
    fun search(query: String, limit: Int = 30): List<PlaceMatch> {
        val q = normalizeQuery(query)
        if (q.isEmpty()) return emptyList()
        val ranked = places.mapNotNull { place ->
            val label = place.label
            if (label != null) {
                val at = label.indexOf(q)
                when {
                    // The very number typed first: "B22" before B221, B222 and B227.
                    label == q -> Triple(place, 0, at until at + q.length)
                    at == 0 -> Triple(place, 1, at until at + q.length)
                    at > 0 -> Triple(place, 2, at until at + q.length)
                    else -> null
                }
            } else {
                val words = KEYWORDS.getValue(place.kind)
                if (words.any { it.startsWith(q) }) Triple(place, 3, null) else null
            }
        }
        return ranked
            .sortedWith(
                compareBy<Triple<Place, Int, IntRange?>> { it.second }
                    .thenBy { walkPx(it.first) ?: Double.MAX_VALUE }
                    .thenBy { it.first.key },
            )
            .take(limit)
            .map { PlaceMatch(it.first, it.third) }
    }

    /** Nearest place of [kind] by walking distance, e.g. the nearest exit. */
    fun nearest(kind: PlaceKind): Place? =
        places.filter { it.kind == kind && walkPx(it) != null }.minByOrNull { walkPx(it)!! }

    /**
     * Feature kinds with at least one reachable place, so a shortcut is only offered when it
     * leads somewhere. A poster scanned before exits, elevators and AEDs were detected has none.
     */
    fun available(): Set<PlaceKind> =
        places.filter { it.kind != PlaceKind.ROOM && walkPx(it) != null }.map { it.kind }.toSet()

    companion object {
        private val RESTROOM_WORDS =
            listOf("RESTROOM", "TOILET", "BATHROOM", "WASHROOM", "WC", "LAVATORY")
        private val KEYWORDS = mapOf(
            PlaceKind.ROOM to emptyList(),
            PlaceKind.EXIT to listOf("EXIT", "EMERGENCY", "OUT"),
            PlaceKind.ELEVATOR to listOf("ELEVATOR", "LIFT"),
            PlaceKind.STAIRS to listOf("STAIRS", "STAIRWAY", "STAIRCASE", "STEPS"),
            PlaceKind.AED to listOf("AED", "DEFIBRILLATOR", "FIRST AID"),
            PlaceKind.RESTROOM_MEN to RESTROOM_WORDS + listOf("MEN", "MENS", "MEN'S"),
            PlaceKind.RESTROOM_WOMEN to RESTROOM_WORDS + listOf("WOMEN", "WOMENS", "WOMEN'S"),
            PlaceKind.RESTROOM_ACCESSIBLE to
                RESTROOM_WORDS + listOf("ACCESSIBLE", "WHEELCHAIR", "ADA", "DISABLED"),
        )

        /** "Room 34" and "rm34" both search for "34"; feature words keep their spaces. */
        fun normalizeQuery(query: String): String {
            val upper = query.trim().uppercase()
            val stripped = upper.removePrefix("ROOM").removePrefix("RM").trim()
            return if (stripped.any { it.isDigit() }) normalizeLabel(stripped) else upper
        }
    }
}

/**
 * This map with START moved to [nodeId], for a walk that begins somewhere other than the
 * poster (the user said "I'm here" at a room). Routes, the facing step and tracking all start
 * from [FloorGraph.startNodeId], so nothing else changes. The poster's START becomes a plain
 * corridor point; landmarks keep their node ids, so every room still routes and lists.
 */
fun FloorGraph.startingAt(nodeId: String): FloorGraph {
    if (nodeId !in nodes) return this
    if (nodeId == startNodeId) {
        // Already the start, but maybe not marked one: a bundled floor's stand-in start is its
        // main elevator, and a walk from there must still begin at a START node.
        val node = nodes.getValue(nodeId)
        if (node.type == NodeType.START) return this
        return copy(nodes = nodes + (nodeId to node.copy(type = NodeType.START)))
    }
    val poster = nodes.getValue(startNodeId)
    val ways = adjacency()[poster.id].orEmpty().size
    val plain = poster.copy(type = if (ways >= 2) NodeType.JUNCTION else NodeType.DEAD_END)
    val here = nodes.getValue(nodeId).copy(type = NodeType.START)
    return copy(nodes = nodes + (plain.id to plain) + (here.id to here), startNodeId = nodeId)
}

/**
 * For a room whose number is printed on several rooms ([Place.shared]): the nearest other
 * room number printed beside it, so the copies can be told apart ("near room 4606").
 */
fun List<Place>.neighbourOf(p: Place): String? {
    val at = p.printed?.center ?: return null
    return filter { it.kind == PlaceKind.ROOM && it.label != p.label && it.printed != null }
        .minByOrNull { it.printed!!.center.distanceTo(at) }
        ?.label
}
