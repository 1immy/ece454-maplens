package edu.wisc.maplens.building

import edu.wisc.maplens.model.Edge
import edu.wisc.maplens.model.FloorGraph
import edu.wisc.maplens.model.Landmark
import edu.wisc.maplens.model.Node
import edu.wisc.maplens.model.NodeType
import edu.wisc.maplens.model.PixelPoint
import edu.wisc.maplens.routing.AStarRouter
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class FloorPlannerTest {
    /**
     * A corridor 0..1000 px along y = 0 with stairs at x = 0 ("S"), an elevator at x = 1000
     * ("E") and room [room] at x = [roomX]. 10 px per step, 0.7 m stride: 1000 px = 70 m.
     */
    private fun corridor(room: String, roomX: Double) = FloorGraph(
        buildingId = "test",
        floor = "x",
        startNodeId = "S",
        verified = true,
        nodes = listOf(
            Node("S", PixelPoint(0.0, 0.0), NodeType.STAIRS),
            Node("D", PixelPoint(roomX, 0.0), NodeType.DOOR),
            Node("E", PixelPoint(1000.0, 0.0), NodeType.ELEVATOR),
        ).associateBy { it.id },
        edges = listOf(
            Edge("a", "S", "D", listOf(PixelPoint(0.0, 0.0), PixelPoint(roomX, 0.0)), roomX),
            Edge(
                "b",
                "D",
                "E",
                listOf(PixelPoint(roomX, 0.0), PixelPoint(1000.0, 0.0)),
                1000.0 - roomX,
            ),
        ),
        landmarks = listOf(Landmark(room, "D", 1.0f)),
    )

    private fun building(vararg connectors: Connector) = Building(
        id = "test",
        name = "Test Hall",
        address = null,
        defaultFloor = "1",
        floors = listOf("1" to 1, "3" to 3, "4" to 4).map { (id, level) ->
            BuildingFloor(id, level, "$id.graph.json", "$id.jpg", null, stepLengthPx = 10.0)
        },
        connectors = connectors.toList(),
    )

    private val stairs = Connector("st", ConnectorKind.STAIRS, mapOf("1" to "S", "3" to "S"))
    private val elevator =
        Connector("el", ConnectorKind.ELEVATOR, mapOf("1" to "E", "3" to "E", "4" to "E"))

    @Test
    fun `nearby stairs beat an elevator across the floor`() {
        val planner = FloorPlanner(building(stairs, elevator), AStarRouter())
        // Start and room both near the stairs end.
        val change = planner.plan(
            "1",
            corridor("1100", 100.0),
            "D",
            "3",
            corridor("3100", 100.0),
            Target.Room("3100"),
        )!!
        assertEquals("st", change.connector.id)
        assertEquals(7.0, change.walkBeforeMeters, 1e-9)
        assertEquals(24.0, change.transferMeters, 1e-9) // two flights at 12 m
        assertEquals(7.0, change.walkAfterMeters, 1e-9)
    }

    @Test
    fun `the elevator wins when the stairs are far and avoid-stairs keeps to it`() {
        val planner = FloorPlanner(building(stairs, elevator), AStarRouter())
        val near = planner.plan(
            "1",
            corridor("1900", 900.0),
            "D",
            "3",
            corridor("3900", 900.0),
            Target.Room("3900"),
        )!!
        assertEquals("el", near.connector.id)
        val stepFree = planner.plan(
            "1",
            corridor("1100", 100.0),
            "D",
            "3",
            corridor("3100", 100.0),
            Target.Room("3100"),
            via = ConnectorKind.ELEVATOR,
        )!!
        assertEquals("el", stepFree.connector.id)
    }

    @Test
    fun `a shaft that skips a floor is not offered for it`() {
        // The stairs stop at 1 and 3 only: 1 → 4 has to take the elevator.
        val planner = FloorPlanner(building(stairs, elevator), AStarRouter())
        val change = planner.plan(
            "1",
            corridor("1100", 100.0),
            "D",
            "4",
            corridor("4100", 100.0),
            Target.Room("4100"),
        )!!
        assertEquals("el", change.connector.id)
        assertEquals(30.0 + 3.0 * 3, change.transferMeters, 1e-9)
    }

    @Test
    fun `no connector or an unknown room gives no plan`() {
        val onlyStairs = FloorPlanner(building(stairs), AStarRouter())
        val g = corridor("1100", 100.0)
        assertNull(onlyStairs.plan("1", g, "D", "4", g, Target.Room("1100")))
        val planner = FloorPlanner(building(stairs, elevator), AStarRouter())
        assertNull(planner.plan("1", g, "D", "3", g, Target.Room("9999")))
    }

    @Test
    fun `a building file decodes and is checked`() {
        val b = Building.decode(
            """
            {"id":"eh","name":"Engineering Hall","defaultFloor":"1",
             "floors":[
               {"id":"1","level":1,"graph":"f1.graph.json","image":"f1.jpg","stepLengthPx":12.5},
               {"id":"3","level":3,"graph":"f3.graph.json","image":"f3.jpg","labels":"f3.tsv",
                "stepLengthPx":11}],
             "connectors":[{"id":"el","kind":"ELEVATOR","stops":{"1":"X1","3":"X3"}}],
             "demoWalks":[{"floor":"3","from":"room:3418","to":"room:3446"}]}
            """.trimIndent(),
        )
        assertEquals(listOf("1", "3"), b.floorsByLevel.map { it.id })
        assertEquals(2, b.floorsApart("1", "3"))
        assertEquals("X3", b.connectorsBetween("1", "3").single().stops["3"])
        assertEquals("f3.tsv", b.floor("3")!!.labels)
        assertEquals(DemoWalk("3", "room:3418", "room:3446"), b.demoWalks.single())
        assertFailsWith<IllegalArgumentException> {
            Building(
                "x",
                "X",
                null,
                "1",
                b.floors,
                listOf(Connector("bad", ConnectorKind.STAIRS, mapOf("1" to "A", "9" to "B"))),
            )
        }
    }
}
