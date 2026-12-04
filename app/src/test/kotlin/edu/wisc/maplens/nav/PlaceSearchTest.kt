package edu.wisc.maplens.nav

import edu.wisc.maplens.model.Edge
import edu.wisc.maplens.model.FloorGraph
import edu.wisc.maplens.model.FloorGraphJson
import edu.wisc.maplens.model.Landmark
import edu.wisc.maplens.model.Node
import edu.wisc.maplens.model.NodeType
import edu.wisc.maplens.model.PixelPoint
import edu.wisc.maplens.routing.AStarRouter
import edu.wisc.maplens.routing.routeToLabel
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PlaceSearchTest {
    /** START at x=0; rooms along one corridor at x = 10..60; an exit and an elevator. */
    private val graph = run {
        val doors =
            listOf("3418" to 10.0, "3540" to 20.0, "3541" to 30.0, "1341" to 40.0, "3418" to 50.0)
        val nodes = buildList {
            add(Node("S", PixelPoint(0.0, 0.0), NodeType.START))
            doors.forEachIndexed { i, (_, x) ->
                add(
                    Node("D$i", PixelPoint(x, 0.0), NodeType.DOOR)
                )
            }
            add(Node("X", PixelPoint(60.0, 0.0), NodeType.EXIT))
            add(Node("L", PixelPoint(-10.0, 0.0), NodeType.ELEVATOR))
        }
        val order = listOf("L", "S") + doors.indices.map { "D$it" } + "X"
        val edges = order.zipWithNext { a, b ->
            val pa = nodes.first { it.id == a }.position
            val pb = nodes.first { it.id == b }.position
            Edge("$a-$b", a, b, listOf(pa, pb), pa.distanceTo(pb))
        }
        FloorGraph(
            buildingId = "test",
            floor = "3",
            nodes = nodes.associateBy { it.id },
            edges = edges,
            landmarks = doors.mapIndexed { i, (label, _) -> Landmark(label, "D$i", 1f) },
            startNodeId = "S",
        )
    }
    private val places = graph.places()

    /** Straight-line distance from START stands in for route length on this line graph. */
    private val search = PlaceSearch(places) { it.position.distanceTo(PixelPoint(0.0, 0.0)) }

    @Test
    fun `rooms are listed once each, with every door, then features`() {
        val rooms = places.filter { it.kind == PlaceKind.ROOM }
        assertEquals(listOf("1341", "3418", "3540", "3541"), rooms.map { it.label })
        assertEquals(listOf("D0", "D4"), rooms.first { it.label == "3418" }.nodeIds)
        assertEquals(
            setOf(PlaceKind.EXIT, PlaceKind.ELEVATOR),
            places.map {
                it.kind
            }.toSet() - PlaceKind.ROOM
        )
    }

    private fun box(label: String, x: Double) = LabelBox(label, x - 2, 3.0, x + 2, 6.0)

    @Test
    fun `a number printed on two rooms gives one place per room, with its own door`() {
        val printed = listOf(
            box("3418", 50.0),
            box("3418", 10.0),
            box("3540", 20.0),
            box("1341", 40.0),
        )
        val all = graph.places(printed)
        val rooms = all.filter { it.label == "3418" }
        // Left to right as printed; the first keeps the plain key.
        assertEquals(listOf("room:3418", "room:3418@2"), rooms.map { it.key })
        assertEquals(listOf(listOf("D0"), listOf("D4")), rooms.map { it.nodeIds })
        assertTrue(rooms.all { it.shared })
        assertEquals(listOf(10.0, 50.0), rooms.map { it.printed!!.center.x })
        // Told apart by the room printed beside each.
        assertEquals(listOf("3540", "1341"), rooms.map { all.neighbourOf(it) })
        // Search lists both.
        val hits = PlaceSearch(all) { it.position.distanceTo(PixelPoint(0.0, 0.0)) }.search("3418")
        assertEquals(listOf("room:3418", "room:3418@2"), hits.map { it.place.key })
    }

    @Test
    fun `a room with several doors and one printed number stays one place`() {
        val all = graph.places(listOf(box("3418", 30.0)))
        val room = all.single { it.label == "3418" }
        assertEquals(listOf("D0", "D4"), room.nodeIds)
        assertEquals(false, room.shared)
        assertNull(all.neighbourOf(room))
    }

    @Test
    fun `prefix matches come before contains matches, closer first`() {
        val hits = search.search("34")
        assertEquals(listOf("3418", "1341"), hits.map { it.place.label })
        assertEquals(0..1, hits[0].matched)
        assertEquals(1..2, hits[1].matched)
    }

    @Test
    fun `the exact number comes before longer numbers that start with it, however far`() {
        // 3540 is closer than 354 here, but "354" typed means room 354 first.
        val near = graph.places() + Place(
            "room:354",
            PlaceKind.ROOM,
            "354",
            listOf("D3"),
            PixelPoint(500.0, 0.0),
        )
        val hits = PlaceSearch(near) { it.position.distanceTo(PixelPoint(0.0, 0.0)) }.search("354")
        assertEquals(listOf("354", "3540", "3541"), hits.map { it.place.label })
    }

    @Test
    fun `within a rank closer rooms come first`() {
        assertEquals(
            listOf("3418", "3540", "3541", "1341"),
            search.search("3").map { it.place.label }
        )
    }

    @Test
    fun `room prefix and lower case are ignored`() {
        assertEquals("3540", search.search("Room 3540").single().place.label)
        assertEquals("3540", search.search("rm3540").single().place.label)
    }

    @Test
    fun `feature words find exits and elevators`() {
        assertEquals(PlaceKind.EXIT, search.search("ex").single().place.kind)
        assertEquals(PlaceKind.ELEVATOR, search.search("lift").single().place.kind)
        assertNull(search.search("ex").single().matched)
    }

    @Test
    fun `blank or unknown queries find nothing`() {
        assertTrue(search.search("  ").isEmpty())
        assertTrue(search.search("9999").isEmpty())
    }

    @Test
    fun `nearest picks the closest place of a kind`() {
        assertEquals("exit:X", search.nearest(PlaceKind.EXIT)?.key)
        assertNull(search.nearest(PlaceKind.AED))
    }

    @Test
    fun `shortcuts are offered only for features the map can reach`() {
        assertEquals(setOf(PlaceKind.EXIT, PlaceKind.ELEVATOR), search.available())
        // An unreachable exit is no shortcut.
        val noExit = PlaceSearch(places) { if (it.kind == PlaceKind.EXIT) null else 1.0 }
        assertEquals(setOf(PlaceKind.ELEVATOR), noExit.available())
        // Rooms only, as a scanned poster gives today: no shortcuts at all.
        val rooms = PlaceSearch(places.filter { it.kind == PlaceKind.ROOM }) { 1.0 }
        assertTrue(rooms.available().isEmpty())
    }

    @Test
    fun `every shortcut leads somewhere on the bundled EH3 map`() {
        val file = listOf("../data/fixtures/maps", "data/fixtures/maps")
            .map { File(it, "eh-3-elevators-evac.graph.json") }
            .firstOrNull { it.exists() } ?: return
        val eh3 = FloorGraphJson.decode(file.readText())
        val router = AStarRouter()
        val start = eh3.startNodeId
        val eh3Search = PlaceSearch(eh3.places()) { p ->
            val route = p.label?.let { router.routeToLabel(eh3, start, it) }
                ?: router.route(eh3, start, p.nodeIds.first())
            route?.lengthPx
        }
        val features = listOf(PlaceKind.EXIT, PlaceKind.ELEVATOR, PlaceKind.AED)
        assertEquals(features.toSet(), eh3Search.available())
        for (kind in features) assertEquals(kind, eh3Search.nearest(kind)?.kind)
    }

    @Test
    fun `nearest room label describes a feature's location`() {
        assertEquals("3418", graph.nearestRoomLabel(PixelPoint(52.0, 0.0)))
    }

    @Test
    fun `restrooms are places by kind and the nearest one of each kind is found`() {
        val g = graph.copy(
            landmarks = graph.landmarks + listOf(
                Landmark("RESTROOM-MEN", "D3", 1f),
                Landmark("RESTROOM-MEN", "D1", 1f),
                Landmark("restroom-women", "D4", 1f),
            ),
        )
        val all = g.places()
        // Not rooms: the room list is unchanged.
        assertEquals(
            listOf("1341", "3418", "3540", "3541"),
            all.filter {
                it.kind == PlaceKind.ROOM
            }.map { it.label }
        )
        val men = all.filter { it.kind == PlaceKind.RESTROOM_MEN }
        assertEquals(setOf("D1", "D3"), men.map { it.nodeIds.single() }.toSet())
        val s = PlaceSearch(all) { it.position.distanceTo(PixelPoint(0.0, 0.0)) }
        assertEquals("D1", s.nearest(PlaceKind.RESTROOM_MEN)!!.nodeIds.single())
        assertEquals("D4", s.nearest(PlaceKind.RESTROOM_WOMEN)!!.nodeIds.single())
        assertTrue(PlaceKind.RESTROOM_WOMEN in s.available())
        // "toilet" finds both kinds; "women" only the women's.
        assertEquals(3, s.search("toilet").size)
        assertEquals(listOf(PlaceKind.RESTROOM_WOMEN), s.search("women").map { it.place.kind })
    }

    @Test
    fun `walking distances in one pass match routing to each place`() {
        val file = listOf("..", ".")
            .map { File(it, "data/fixtures/maps/buildings/engineering-hall") }
            .map { File(it, "floor-2.graph.json") }
            .firstOrNull { it.exists() } ?: return
        val g = FloorGraphJson.decode(file.readText())
        val all = g.places()
        val router = AStarRouter()
        val fast = g.walkingDistances(g.startNodeId, all)
        for (p in all) {
            val route = if (p.label != null) {
                router.routeToLabel(g, g.startNodeId, p.label!!)
            } else {
                router.route(g, g.startNodeId, p.nodeIds.first())
            }
            assertEquals(route == null, p.key !in fast, p.key)
            if (route != null) assertEquals(route.lengthPx, fast.getValue(p.key), 1e-6, p.key)
        }
    }

    @Test
    fun `a room start steps back from its doorway walkway to the corridor`() {
        // Corridor A - J - B along x; a walkway J - W - R up into a room; door C on the corridor.
        val pts = mapOf(
            "A" to PixelPoint(0.0, 0.0),
            "J" to PixelPoint(50.0, 0.0),
            "B" to PixelPoint(100.0, 0.0),
            "W" to PixelPoint(50.0, -10.0),
            "R" to PixelPoint(50.0, -20.0),
        )
        val nodes = pts.mapValues { (id, at) ->
            Node(id, at, if (id == "R") NodeType.DOOR else NodeType.JUNCTION)
        }
        fun e(a: String, b: String) = Edge(
            "$a$b",
            a,
            b,
            listOf(pts.getValue(a), pts.getValue(b)),
            pts.getValue(a).distanceTo(pts.getValue(b)),
        )
        val g = FloorGraph(
            buildingId = "t",
            floor = "1",
            nodes = nodes,
            edges = listOf(e("A", "J"), e("J", "B"), e("J", "W"), e("W", "R")),
            landmarks = listOf(Landmark("1100", "R", 1f)),
            startNodeId = "A",
        )
        assertEquals("J", g.corridorAtDoor("R"))
        // A node on the corridor (two ways out) is already in the corridor.
        assertEquals("J", g.corridorAtDoor("J"))
    }

    @Test
    fun `a door at the back of an alcove keeps the start at the door`() {
        // Corridor A - J - B; an alcove J - R 50 px deep with the door R at its back (EH B22).
        val pts = mapOf(
            "A" to PixelPoint(0.0, 0.0),
            "J" to PixelPoint(50.0, 0.0),
            "B" to PixelPoint(100.0, 0.0),
            "R" to PixelPoint(50.0, 50.0),
        )
        val nodes = pts.mapValues { (id, at) ->
            Node(id, at, if (id == "R") NodeType.DOOR else NodeType.JUNCTION)
        }
        fun e(a: String, b: String) = Edge(
            "$a$b",
            a,
            b,
            listOf(pts.getValue(a), pts.getValue(b)),
            pts.getValue(a).distanceTo(pts.getValue(b)),
        )
        val g = FloorGraph(
            buildingId = "t",
            floor = "B",
            nodes = nodes,
            edges = listOf(e("A", "J"), e("J", "B"), e("J", "R")),
            landmarks = listOf(Landmark("B22", "R", 1f)),
            startNodeId = "A",
        )
        assertEquals("R", g.corridorAtDoor("R"))
    }
}
