package edu.wisc.maplens.robot

import android.content.Context
import edu.wisc.maplens.model.PixelPoint
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** Everything the phone remembers about the guide robot setup, saved on the phone. */
data class TemiSetup(
    val simulator: Boolean = true,
    val host: String = "192.168.43.1",
    val port: Int = RobotProtocol.DEFAULT_PORT,
    /** Places known in both maps, for [MapAlignment]. */
    val anchors: List<Anchor> = emptyList(),
    /** Graph nodes where a door crosses the corridor: temi stops and asks for help there. */
    val doorNodes: Set<String> = emptySet(),
    val leadMeters: Double = EscortParams().leadMeters,
    val speed: Double = EscortParams().speed,
    /** Kiosk (MapLens on temi): the building and floor this temi serves. */
    val buildingId: String = "engineering-hall",
    val floorId: String = "3",
    /** Kiosk: where temi's charging dock is on the MapLens map, px. */
    val dock: PixelPoint? = null,
    /** Kiosk: temi's map fitted onto the MapLens map ([AutoAlign]), if done. */
    val fitted: MapAlignment? = null,
    /** How well [fitted] fits: share of temi's corridor points on a MapLens corridor. */
    val fittedInliers: Double? = null,
    /** Kiosk: seconds at the room before temi goes back to its dock on its own. */
    val returnSeconds: Int = 20,
    /** How temi's map grid rows run, as the line-up found ([OccupancyGrid.rowsUp]). */
    val gridRowsUp: Boolean = true,
)

/**
 * The one guide-robot connection the app has, shared by the temi dev screen (which sets it
 * up) and navigation (which uses it), plus the latest telemetry and the saved [TemiSetup].
 * Main thread only.
 */
object RobotHub {
    var setup = TemiSetup()
        private set

    var link: RobotLink? = null
        private set

    val connected: Boolean get() = link?.state == RobotLink.State.CONNECTED

    /** Latest pose, status and detection temi reported. */
    var pose: RobotEvent.Pose? = null
        private set
    var hello: RobotEvent.Hello? = null
        private set
    var lastError: String? = null
        private set

    /** Where the simulator should look for the walker (navigation sets this). */
    var userAt: () -> PixelPoint? = { null }

    /** What a simulated temi says, shown on the phone instead of spoken by a robot. */
    var onSimulatedSpeech: (String) -> Unit = {}

    private val eventListeners = mutableListOf<(RobotEvent) -> Unit>()
    private val stateListeners = mutableListOf<(RobotLink.State) -> Unit>()

    fun addListener(onEvent: (RobotEvent) -> Unit, onState: (RobotLink.State) -> Unit = {}) {
        eventListeners += onEvent
        stateListeners += onState
    }

    fun removeListener(onEvent: (RobotEvent) -> Unit, onState: (RobotLink.State) -> Unit = {}) {
        eventListeners -= onEvent
        stateListeners -= onState
    }

    /**
     * Connects to temi (or starts the simulator at [start], map px) with the current setup.
     * [pxPerMeter] sizes the simulator's made-up map.
     */
    fun connect(start: PixelPoint, pxPerMeter: Double) {
        val next: RobotLink = if (setup.simulator) {
            SimulatedTemi(
                MapAlignment.simulated(pxPerMeter),
                start,
                userAt = { userAt() },
                onSpeak = { onSimulatedSpeech(it) },
            )
        } else {
            TcpRobotLink(setup.host, setup.port)
        }
        attach(next)
    }

    /** Uses [next] as the robot (the kiosk passes temi's own SDK, running on temi itself). */
    fun attach(next: RobotLink) {
        disconnect()
        next.onEvent = { e ->
            when (e) {
                is RobotEvent.Pose -> pose = e
                is RobotEvent.Hello -> hello = e
                is RobotEvent.Error -> lastError = e.message
                else -> Unit
            }
            eventListeners.toList().forEach { it(e) }
        }
        next.onState = { s -> stateListeners.toList().forEach { it(s) } }
        link = next
        pose = null
        hello = null
        lastError = null
        next.connect()
    }

    fun disconnect() {
        link?.let {
            it.send(RobotCommand.Stop)
            it.disconnect()
        }
        link = null
    }

    fun send(command: RobotCommand) {
        link?.send(command)
    }

    /**
     * How temi's frame maps onto the MapLens map: made up for the simulator; else from two or
     * more hand-placed anchors when there are any (they win: someone checked them on site);
     * else the automatic fit of temi's own map ([AutoAlign]).
     */
    fun alignment(pxPerMeter: Double): MapAlignment? = when {
        setup.simulator -> MapAlignment.simulated(pxPerMeter)
        setup.anchors.size >= 2 -> MapAlignment.fit(setup.anchors)
        else -> setup.fitted
    }

    fun update(context: Context, change: (TemiSetup) -> TemiSetup) {
        setup = change(setup)
        prefs(context).edit().putString(KEY, encode(setup)).apply()
    }

    fun load(context: Context) {
        prefs(context).getString(KEY, null)?.let { text ->
            runCatching { decode(text) }.onSuccess { setup = it }
        }
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences("temi", Context.MODE_PRIVATE)

    internal fun encode(s: TemiSetup): String = buildJsonObject {
        put("simulator", s.simulator)
        put("host", s.host)
        put("port", s.port)
        put("leadMeters", s.leadMeters)
        put("speed", s.speed)
        put("doorNodes", buildJsonArray { s.doorNodes.sorted().forEach { add(JsonPrimitive(it)) } })
        put("buildingId", s.buildingId)
        put("floorId", s.floorId)
        put("returnSeconds", s.returnSeconds)
        s.dock?.let {
            put("dockX", it.x)
            put("dockY", it.y)
        }
        s.fitted?.let { f ->
            put(
                "fitted",
                buildJsonObject {
                    put("a", f.a)
                    put("b", f.b)
                    put("tx", f.tx)
                    put("ty", f.ty)
                    put("rmsPx", f.rmsPx)
                    if (f.parts.isNotEmpty()) {
                        put(
                            "parts",
                            buildJsonArray {
                                f.parts.forEach { part ->
                                    add(
                                        buildJsonObject {
                                            put("a", part.a)
                                            put("b", part.b)
                                            put("tx", part.tx)
                                            put("ty", part.ty)
                                            put(
                                                "points",
                                                buildJsonArray {
                                                    part.robotPoints.forEach {
                                                        add(
                                                            JsonPrimitive(it)
                                                        )
                                                    }
                                                },
                                            )
                                        },
                                    )
                                }
                            },
                        )
                    }
                },
            )
        }
        s.fittedInliers?.let { put("fittedInliers", it) }
        put("gridRowsUp", s.gridRowsUp)
        put(
            "anchors",
            buildJsonArray {
                s.anchors.forEach { a ->
                    add(
                        buildJsonObject {
                            put("label", a.label)
                            put("mapX", a.map.x)
                            put("mapY", a.map.y)
                            put("robotX", a.robotX)
                            put("robotY", a.robotY)
                        },
                    )
                }
            },
        )
    }.toString()

    internal fun decode(text: String): TemiSetup {
        val o = Json.parseToJsonElement(text).jsonObject
        fun str(k: String) = o[k]?.jsonPrimitive?.content
        fun num(k: String) = o[k]?.jsonPrimitive?.double
        val defaults = TemiSetup()
        return TemiSetup(
            simulator = str("simulator")?.toBooleanStrictOrNull() ?: defaults.simulator,
            host = str("host") ?: defaults.host,
            port = str("port")?.toIntOrNull() ?: defaults.port,
            anchors = (o["anchors"] as? JsonArray)?.map { e ->
                val a = e.jsonObject
                Anchor(
                    a["label"]!!.jsonPrimitive.content,
                    PixelPoint(a["mapX"]!!.jsonPrimitive.double, a["mapY"]!!.jsonPrimitive.double),
                    a["robotX"]!!.jsonPrimitive.double,
                    a["robotY"]!!.jsonPrimitive.double,
                )
            }.orEmpty(),
            doorNodes = o["doorNodes"]?.jsonArray
                ?.map { it.jsonPrimitive.content }?.toSet().orEmpty(),
            leadMeters = num("leadMeters") ?: defaults.leadMeters,
            speed = num("speed") ?: defaults.speed,
            buildingId = str("buildingId") ?: defaults.buildingId,
            floorId = str("floorId") ?: defaults.floorId,
            dock = num("dockX")?.let { x -> num("dockY")?.let { y -> PixelPoint(x, y) } },
            fitted = (o["fitted"] as? JsonObject)?.let { f ->
                fun n(k: String) = f[k]!!.jsonPrimitive.double
                val parts = (f["parts"] as? JsonArray)?.map { e ->
                    val o2 = e.jsonObject
                    fun m(k: String) = o2[k]!!.jsonPrimitive.double
                    MapAlignment.Part(
                        m("a"),
                        m("b"),
                        m("tx"),
                        m("ty"),
                        (o2["points"] as JsonArray).map { it.jsonPrimitive.double }.toDoubleArray(),
                    )
                }.orEmpty()
                if (parts.isNotEmpty()) {
                    MapAlignment.ofParts(parts, n("rmsPx"))
                } else {
                    MapAlignment.of(n("a"), n("b"), n("tx"), n("ty"), n("rmsPx"))
                }
            },
            fittedInliers = num("fittedInliers"),
            returnSeconds = str("returnSeconds")?.toIntOrNull() ?: defaults.returnSeconds,
            gridRowsUp = str("gridRowsUp")?.toBooleanStrictOrNull() ?: defaults.gridRowsUp,
        )
    }

    private const val KEY = "setup"
}
