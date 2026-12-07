package edu.wisc.maplens.robot

import edu.wisc.maplens.model.PixelPoint
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class KioskTest {
    @Test
    fun `every kiosk message survives a round trip`() {
        val messages = listOf(
            KioskMessage.Kiosk("engineering-hall", "3", "temi by the elevators"),
            KioskMessage.Status(
                KioskPhase.GUIDING,
                placeKey = "room:3446",
                title = "Room 3446",
                route = listOf(PixelPoint(1440.2, 862.0), PixelPoint(1388.0, 862.0)),
                message = "Follow me",
                remainingMeters = 42.5,
            ),
            KioskMessage.Status(KioskPhase.IDLE),
            KioskMessage.Robot(PixelPoint(1200.5, 700.25), 1.5708),
            KioskMessage.Request("room:3418"),
            KioskMessage.Cancel,
            KioskMessage.Button(TemiGuide.DOOR_BUTTON),
            KioskMessage.Hello("MapLens phone"),
        )
        for (m in messages) {
            val back = KioskProtocol.decode(KioskProtocol.encode(m))
            when (m) {
                // Positions go over the wire to 0.1 px, bearings to 1 mrad.
                is KioskMessage.Robot -> {
                    back as KioskMessage.Robot
                    assertEquals(m.at.x, back.at.x, 0.05)
                    assertEquals(m.at.y, back.at.y, 0.05)
                    assertEquals(m.bearing, back.bearing, 1e-3)
                }
                else -> assertEquals(m, back)
            }
        }
    }

    @Test
    fun `map creation messages survive a round trip`() {
        val messages = listOf(
            KioskMessage.Joy(0.5, -0.25),
            KioskMessage.Mapping(MapAction.NEW),
            KioskMessage.Mapping(MapAction.SAVE, "EH floor 3"),
            KioskMessage.MapState("EH floor 3", false, "iVBORw0KGgo=", -12.5, 3.25, 0.1, 640, 400),
            KioskMessage.MapState("Pretend map", null, "AAAA", 0.0, 0.0, 0.2, 10, 20),
            KioskMessage.TemiPose(1.25, -3.5, 1.571),
            KioskMessage.Notice("Map saved and locked.", true),
            KioskMessage.Notice("temi isn't taking phone driving now", false),
        )
        for (m in messages) assertEquals(m, KioskProtocol.decode(KioskProtocol.encode(m)))
        // Every step has a name on the wire, and an unknown step is ignored.
        for (a in MapAction.entries) {
            assertEquals(
                KioskMessage.Mapping(a),
                KioskProtocol.decode(KioskProtocol.encode(KioskMessage.Mapping(a)))
            )
        }
        assertNull(KioskProtocol.decode("""{"type":"mapping","action":"fly"}"""))
    }

    @Test
    fun `the simulator drives with the joystick and stops when it stops`() {
        val sim =
            SimulatedTemi(MapAlignment.simulated(10.0), PixelPoint(0.0, 0.0), userAt = { null })
        assertEquals(
            RobotCommand.Joy(1.0, 0.0),
            RobotProtocol.decodeCommand(RobotProtocol.encode(RobotCommand.Joy(1.0, 0.0)))
        )
        sim.send(RobotCommand.Joy(1.0, 0.0))
        repeat(10) { sim.step(0.1) }
        val moved = sim.x
        assertTrue(moved in 0.1..0.4, "drove $moved m on one command")
        repeat(10) { sim.step(0.1) }
        assertEquals(moved, sim.x, 1e-9)
        sim.send(RobotCommand.Joy(0.0, 1.0))
        sim.step(0.2)
        assertTrue(sim.yaw > 0.2, "turned left")
    }

    @Test
    fun `unknown and broken lines are ignored`() {
        assertNull(KioskProtocol.decode("""{"type":"dance"}"""))
        assertNull(KioskProtocol.decode("not json"))
        assertNull(KioskProtocol.decode("""{"type":"status","phase":"flying"}"""))
        assertEquals(KioskMessage.Cancel, KioskProtocol.decode("""{"type":"cancel","extra":1}"""))
    }

    @Test
    fun `the pairing code carries where temi is and its own network`() {
        val code = PairCode(
            host = "192.168.49.1",
            buildingId = "engineering-hall",
            floorId = "3",
            name = "temi 3rd floor",
            network = "DIRECT-ML-temi",
            passphrase = "a&b=c d",
        )
        val text = code.encode()
        assertTrue(text.startsWith("maplens://temi?"))
        assertEquals(code, PairCode.parse(text))
        assertNull(PairCode.parse("https://example.com/?host=1.2.3.4"))
        assertNull(PairCode.parse("maplens://temi?v=1&building=eh&floor=3"))
        val plain = PairCode.parse("maplens://temi?host=10.0.0.5&building=eh&floor=B")
        assertEquals(RobotProtocol.DEFAULT_PORT, plain?.port)
        assertNull(plain?.network)
    }

    @Test
    fun `a visit goes choose, follow, door, arrive, wait, then home`() {
        val flow = KioskFlow(returnSeconds = 20.0)
        assertTrue(flow.choose("room:3446", 0.0))
        assertEquals(KioskPhase.CHOSEN, flow.phase)
        assertTrue(flow.follow(5.0))
        assertFalse(flow.choose("room:3418", 6.0), "no new room while guiding")
        flow.door(open = false, 10.0)
        assertEquals(KioskPhase.DOOR, flow.phase)
        flow.door(open = true, 15.0)
        assertEquals(KioskPhase.GUIDING, flow.phase)
        flow.arrived(60.0)
        assertEquals(KioskPhase.ARRIVED, flow.phase)
        assertEquals(15, flow.secondsToReturn(65.0))
        assertFalse(flow.tick(79.0))
        assertTrue(flow.tick(80.0))
        assertEquals(KioskPhase.RETURNING, flow.phase)
        flow.home(120.0)
        assertEquals(KioskPhase.IDLE, flow.phase)
        assertNull(flow.placeKey)
    }

    @Test
    fun `back on a chosen room stays home, stop while guiding goes home`() {
        val flow = KioskFlow()
        flow.choose("room:3446", 0.0)
        flow.cancel(1.0)
        assertEquals(KioskPhase.IDLE, flow.phase)
        flow.choose("room:3446", 2.0)
        flow.follow(3.0)
        flow.cancel(4.0)
        assertEquals(KioskPhase.RETURNING, flow.phase)
    }

    @Test
    fun `temi can stay where it is, or head home when left idle away from its dock`() {
        val flow = KioskFlow()
        flow.choose("room:3446", 0.0)
        flow.follow(1.0)
        flow.arrived(30.0)
        flow.stay(31.0)
        assertEquals(KioskPhase.IDLE, flow.phase)
        assertTrue(flow.goHome(100.0))
        assertEquals(KioskPhase.RETURNING, flow.phase)
        flow.stay(101.0)
        assertEquals(KioskPhase.IDLE, flow.phase)
        flow.choose("room:3446", 102.0)
        flow.follow(103.0)
        assertFalse(flow.goHome(104.0), "not while guiding")
    }

    @Test
    fun `a room left on screen resets after a minute`() {
        val flow = KioskFlow(chosenIdleSeconds = 60.0)
        flow.choose("room:3446", 0.0)
        assertFalse(flow.tick(59.0))
        assertTrue(flow.tick(60.0))
        assertEquals(KioskPhase.IDLE, flow.phase)
    }

    @Test
    fun `phones connect, get the greeting, and can ask for a room`() {
        val fromPhones = LinkedBlockingQueue<KioskMessage>()
        val server = KioskServer(
            port = 0,
            deliver = { it.run() },
            greeting = { listOf(KioskMessage.Kiosk("engineering-hall", "3", "temi")) },
            onMessage = { fromPhones += it },
        )
        server.start()
        val toPhone = LinkedBlockingQueue<KioskMessage>()
        val up = CountDownLatch(1)
        val client = KioskClient(
            "127.0.0.1",
            server.boundPort,
            deliver = { it.run() },
            onMessage = { toPhone += it },
            onState = { ok, _ -> if (ok) up.countDown() },
        )
        try {
            client.connect()
            assertTrue(up.await(5, TimeUnit.SECONDS))
            assertEquals(
                KioskMessage.Kiosk("engineering-hall", "3", "temi"),
                toPhone.poll(5, TimeUnit.SECONDS),
            )
            assertEquals(KioskMessage.Hello("MapLens phone"), fromPhones.poll(5, TimeUnit.SECONDS))
            client.send(KioskMessage.Request("room:3446"))
            assertEquals(KioskMessage.Request("room:3446"), fromPhones.poll(5, TimeUnit.SECONDS))
            server.send(KioskMessage.Status(KioskPhase.CHOSEN, placeKey = "room:3446"))
            val status = toPhone.poll(5, TimeUnit.SECONDS)
            assertEquals(KioskPhase.CHOSEN, (status as KioskMessage.Status).phase)
        } finally {
            client.close()
            server.stop()
        }
    }

    @Test
    fun `the kiosk setup is saved with its dock and fitted map`() {
        val setup = TemiSetup(
            simulator = false,
            buildingId = "engineering-hall",
            floorId = "3",
            dock = PixelPoint(1440.0, 760.0),
            fitted = MapAlignment.of(8.5, -6.3, 1402.0, 700.5, 4.2),
            fittedInliers = 0.91,
            returnSeconds = 30,
            doorNodes = setOf("J12"),
        )
        val back = RobotHub.decode(RobotHub.encode(setup))
        assertEquals(setup.dock, back.dock)
        assertEquals(setup.floorId, back.floorId)
        assertEquals(30, back.returnSeconds)
        assertEquals(0.91, back.fittedInliers)
        val f = assertNotNull(back.fitted)
        assertEquals(8.5, f.a)
        assertEquals(-6.3, f.b)
        assertEquals(1402.0, f.tx)
        assertEquals(700.5, f.ty)
        // An old setup without kiosk fields still loads.
        val old = RobotHub.decode("""{"simulator":"true","host":"10.0.0.2","port":8765}""")
        assertNull(old.dock)
        assertNull(old.fitted)
    }
}
