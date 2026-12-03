package edu.wisc.maplens.building

import edu.wisc.maplens.model.FloorGraph
import edu.wisc.maplens.model.FloorGraphJson
import edu.wisc.maplens.model.NodeType
import edu.wisc.maplens.nav.LabelBox
import edu.wisc.maplens.nav.places
import edu.wisc.maplens.nav.smoothedCorridors
import edu.wisc.maplens.nav.startingAt
import edu.wisc.maplens.routing.AStarRouter
import edu.wisc.maplens.routing.roomDestinations
import edu.wisc.maplens.routing.routeToLabel
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The bundled Engineering Hall (basement and floors 1 to 4): every floor's graph is valid, every stair
 * and elevator stop is a real stairs or elevator node, and every room on every floor can be
 * reached from every other floor.
 */
class EngineeringHallTest {
    private val folder = File(
        checkNotNull(System.getProperty("maplens.fixtures")) { "run with Gradle" },
        "maps/buildings/engineering-hall",
    )
    private val building = Building.decode(File(folder, "building.json").readText())
    private val graphs: Map<String, FloorGraph> = building.floors.associate {
        it.id to FloorGraphJson.decode(File(folder, it.graph).readText())
    }
    private val router = AStarRouter()

    @Test
    fun `each floor is a valid graph with its image and printed labels`() {
        assertEquals(listOf("B", "1", "2", "3", "4"), building.floorsByLevel.map { it.id })
        for (floor in building.floors) {
            val g = graphs.getValue(floor.id)
            assertEquals(emptyList(), g.validate(), "floor ${floor.id}")
            assertTrue(g.verified, "floor ${floor.id} is verified")
            assertTrue(File(folder, floor.image).length() > 0, floor.image)
            assertTrue(File(folder, checkNotNull(floor.labels)).isFile, "${floor.labels}")
            assertTrue(g.roomDestinations().size >= 40, "floor ${floor.id} rooms")
        }
    }

    /** Where each number is printed on [floor] (labels.tsv), one box per printed copy. */
    private fun printed(floor: BuildingFloor) =
        File(folder, checkNotNull(floor.labels)).readLines().mapNotNull { line ->
            val parts = line.split('	')
            val box = parts.drop(1).mapNotNull(String::toDoubleOrNull)
            if (parts.size != 5 || box.size != 4) return@mapNotNull null
            LabelBox(parts[0], box[0], box[1], box[2], box[3])
        }

    @Test
    fun `a number printed on two rooms gives two places, each walked to its own door`() {
        val twice = mapOf(
            "B" to listOf("B7"),
            "1" to listOf("1023"),
            "4" to listOf("4608", "4611", "4613", "4621"),
        )
        for ((id, labels) in twice) {
            val floor = checkNotNull(building.floor(id))
            val g = graphs.getValue(id)
            val all = g.places(printed(floor))
            for (label in labels) {
                val rooms = all.filter { it.label == label }
                assertEquals(2, rooms.size, "floor $id room $label")
                assertTrue(rooms.all { it.shared }, "floor $id room $label")
                assertTrue(rooms[0].nodeIds.intersect(rooms[1].nodeIds.toSet()).isEmpty())
                for ((room, other) in listOf(rooms[0] to rooms[1], rooms[1] to rooms[0])) {
                    // Each room's door is nearer its own printed number than the other's.
                    val door = g.nodes.getValue(room.nodeIds.single()).position
                    val own = door.distanceTo(room.printed!!.center)
                    assertTrue(own < door.distanceTo(other.printed!!.center), "$label $door")
                    assertNotNull(router.route(g, g.startNodeId, room.nodeIds.single()))
                }
            }
        }
        // Every other room on every floor is printed once.
        for (floor in building.floors) {
            val repeated = printed(floor).groupBy { it.label }.filterValues { it.size > 1 }.keys
            val known = twice[floor.id].orEmpty().toSet()
            assertEquals(known, repeated - setOf("RESTROOM-MEN", "RESTROOM-WOMEN"), floor.id)
        }
    }

    @Test
    fun `every connector stop is a stairs or elevator node of its kind`() {
        for (c in building.connectors) {
            for ((floor, nodeId) in c.stops) {
                val node = graphs.getValue(floor).nodes[nodeId]
                assertNotNull(node, "${c.id} on floor $floor: $nodeId")
                val want = if (c.kind == ConnectorKind.ELEVATOR) {
                    NodeType.ELEVATOR
                } else {
                    NodeType.STAIRS
                }
                assertEquals(want, node.type, "${c.id} on floor $floor")
            }
        }
        // Floor 4 is reached by the main elevators and stairs; the others share many shafts.
        assertTrue(building.connectorsBetween("B", "4").any { it.kind == ConnectorKind.ELEVATOR })
        assertTrue(building.connectorsBetween("B", "1").size >= 8)
        assertTrue(building.connectorsBetween("1", "4").any { it.kind == ConnectorKind.ELEVATOR })
        assertTrue(building.connectorsBetween("3", "4").size >= 4)
    }

    @Test
    fun `every room can be reached from every other floor`() {
        val planner = FloorPlanner(building, router)
        for (from in building.floors) {
            val g = graphs.getValue(from.id)
            for (to in building.floors.filter { it.id != from.id }) {
                val target = graphs.getValue(to.id)
                for (room in target.roomDestinations()) {
                    val change = planner.plan(
                        from.id,
                        g,
                        g.startNodeId,
                        to.id,
                        target,
                        Target.Room(room),
                    )
                    assertNotNull(change, "${from.id} -> ${to.id} room $room")
                    val stepFree = planner.plan(
                        from.id,
                        g,
                        g.startNodeId,
                        to.id,
                        target,
                        Target.Room(room),
                        via = ConnectorKind.ELEVATOR,
                    )
                    assertEquals(
                        ConnectorKind.ELEVATOR,
                        stepFree?.connector?.kind,
                        "${from.id} -> ${to.id} room $room without stairs",
                    )
                }
            }
        }
    }

    @Test
    fun `a walk can start at each floor's stand-in start and at every stair or elevator`() {
        // The stand-in start is the main elevator node, and stepping out of any shaft starts a
        // walk there: navigation must accept the map from each, as the app plans it.
        for (floor in building.floors) {
            val g = graphs.getValue(floor.id).smoothedCorridors()
            val stops = building.connectors.mapNotNull { it.stops[floor.id] }
            for (start in listOf(g.startNodeId) + stops) {
                val session = edu.wisc.maplens.NavigationSession(router)
                val from = g.startingAt(start)
                session.onMapCaptured(from)
                session.onGraphVerified(from)
                val room = g.roomDestinations().first()
                assertTrue(
                    session.onCalibratedToRoom(floor.stepLengthPx, room),
                    "floor ${floor.id} from $start to $room",
                )
            }
        }
    }

    @Test
    fun `from anywhere on the 1st floor the elevator to the 4th is the main one`() {
        // Only the main elevators reach the 4th floor; the others near the west wing stop at
        // the 3rd. Asking for an elevator must still find a way, from every room on floor 1.
        val planner = FloorPlanner(building, router)
        val one = graphs.getValue("1")
        val four = graphs.getValue("4")
        for (room in one.roomDestinations()) {
            val from = one.landmarks.first { it.label == room }.nodeId
            val up = planner.plan(
                "1",
                one,
                from,
                "4",
                four,
                Target.Room("4732"),
                ConnectorKind.ELEVATOR
            )
            assertEquals("elevator-main", up?.connector?.id, "from $room")
            val stairs = planner.plan(
                "1",
                one,
                from,
                "4",
                four,
                Target.Room("4732"),
                ConnectorKind.STAIRS
            )
            assertEquals(ConnectorKind.STAIRS, stairs?.connector?.kind, "from $room by stairs")
        }
    }

    @Test
    fun `floors share one frame so each shaft is in the same place on every floor`() {
        // One scale for the building and every image the same size.
        assertEquals(1, building.floors.map { it.stepLengthPx }.toSet().size)
        // CI checks out without Git LFS: the images are then pointer files, so their size is
        // only checked where they are present, and the frame falls back to the plan's size.
        val images = building.floors.map { File(folder, it.image) }
        val sizes = if (images.any(::isLfsPointer)) {
            setOf(FRAME_WIDTH to FRAME_HEIGHT)
        } else {
            images.map(::jpegSize).toSet()
        }
        assertEquals(1, sizes.size, "image sizes $sizes")
        // Posters are drawn by hand, so a shaft's door may sit a little apart floor to floor:
        // within 90 px, about 8 m (the 4th floor main stairs open off a landing), mostly far less.
        // A poster hung turned around (floor 2) is turned back into the building's frame first.
        val (w, h) = sizes.single()
        val misfits = building.connectors.flatMap { c ->
            val at = c.stops.map { (floor, id) ->
                val p = graphs.getValue(floor).nodes.getValue(id).position
                if (checkNotNull(building.floor(floor)).rotationDeg == 180.0) {
                    edu.wisc.maplens.model.PixelPoint(w - 1 - p.x, h - 1 - p.y)
                } else {
                    p
                }
            }
            at.flatMap { a -> at.map { b -> a.distanceTo(b) } }
        }
        assertTrue(misfits.max() <= 90.0, "worst shaft misfit ${misfits.max()} px")
        assertTrue(misfits.sorted()[misfits.size / 2] <= 30.0, "median misfit")
    }

    @Test
    fun `a walking direction turns with a poster hung the other way round`() {
        val three = checkNotNull(building.floor("3"))
        // The 2nd floor poster hangs turned around; the others are drawn the same way round.
        assertEquals(
            mapOf("B" to 0.0, "1" to 0.0, "2" to 180.0, "3" to 0.0, "4" to 0.0),
            building.floors.associate { it.id to it.rotationDeg },
        )
        assertEquals(1.0, three.bearingOn(checkNotNull(building.floor("1")), 1.0), 1e-9)
        val two = checkNotNull(building.floor("2"))
        assertEquals(Math.PI, kotlin.math.abs(three.bearingOn(two, 0.0)), 1e-9)
        // A poster hung turned around: east on the 3rd floor is west on it, and back again.
        val turned = three.copy(id = "T", rotationDeg = 180.0)
        assertEquals(Math.PI, kotlin.math.abs(three.bearingOn(turned, 0.0)), 1e-9)
        assertEquals(0.5, turned.bearingOn(three, three.bearingOn(turned, 0.5)), 1e-9)
    }

    /** Width and height from a baseline JPEG's SOF0 / SOF2 header, with no image library. */
    private fun isLfsPointer(file: File): Boolean =
        file.length() < 1024 && file.readText().startsWith("version https://git-lfs")

    private fun jpegSize(file: File): Pair<Int, Int> {
        val b = file.readBytes()
        var i = 2
        while (i + 9 < b.size) {
            if (b[i].toInt() and 0xFF != 0xFF) {
                i++
                continue
            }
            val marker = b[i + 1].toInt() and 0xFF
            val length = ((b[i + 2].toInt() and 0xFF) shl 8) or (b[i + 3].toInt() and 0xFF)
            if (marker == 0xC0 || marker == 0xC2) {
                val h = ((b[i + 5].toInt() and 0xFF) shl 8) or (b[i + 6].toInt() and 0xFF)
                val w = ((b[i + 7].toInt() and 0xFF) shl 8) or (b[i + 8].toInt() and 0xFF)
                return w to h
            }
            i += 2 + length
        }
        error("no JPEG size in $file")
    }

    @Test
    fun `nearby stairs are chosen over the far elevator`() {
        // 3207 is in the north-west wing; on floor 1 its stairs and elevator are close by.
        val planner = FloorPlanner(building, router)
        val one = graphs.getValue("1")
        val three = graphs.getValue("3")
        val from = one.nodesForLabelOrFail("1209")
        val change = checkNotNull(
            planner.plan("1", one, from, "3", three, Target.Room("3207")),
        )
        assertTrue(change.connector.id.endsWith("northwest"), change.connector.id)
        assertTrue(change.totalMeters < 60, "${change.totalMeters} m")
    }

    @Test
    fun `every demo walk stays on its floor and has a route`() {
        assertTrue(building.demoWalks.isNotEmpty())
        for (walk in building.demoWalks) {
            val g = graphs.getValue(walk.floor)
            val places = g.places().associateBy { it.key }
            val from = assertNotNull(places[walk.from], "${walk.floor}: ${walk.from}")
            val to = assertNotNull(places[walk.to], "${walk.floor}: ${walk.to}")
            val start = from.nodeIds.first()
            val route = if (to.label != null) {
                router.routeToLabel(g, start, to.label!!)
            } else {
                router.route(g, start, to.nodeIds.first())
            }
            assertNotNull(route, "${walk.floor}: ${walk.from} -> ${walk.to}")
            assertTrue(route.lengthPx > 0)
        }
    }

    private fun FloorGraph.nodesForLabelOrFail(label: String): String =
        landmarks.first { it.label == label }.nodeId

    private companion object {
        /** The shared frame every Engineering Hall floor is straightened onto. */
        const val FRAME_WIDTH = 2000
        const val FRAME_HEIGHT = 1076
    }
}
