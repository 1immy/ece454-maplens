package edu.wisc.maplens.robot

import edu.wisc.maplens.model.PixelPoint
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * What a guiding temi is doing, as the kiosk shows it and paired phones mirror it:
 * - [IDLE]: at its dock by the elevators, waiting for someone;
 * - [CHOSEN]: a room is picked, the route is on screen, "Follow me" not pressed yet;
 * - [GUIDING]: leading the way (it may stop and wait for the visitor, see [KioskStatus.message]);
 * - [DOOR]: stopped at a door, asking the visitor to open it;
 * - [ARRIVED]: at the room;
 * - [RETURNING]: driving back to its dock.
 */
enum class KioskPhase { IDLE, CHOSEN, GUIDING, DOOR, ARRIVED, RETURNING }

/**
 * Messages between MapLens on temi (the kiosk, the one in charge) and MapLens on a visitor's
 * phone that scanned temi's code. The phone shows temi and its route on the map and can ask
 * temi to take it somewhere; the visitor walks behind temi. Positions are MapLens map pixels of
 * the kiosk's floor, so the phone needs no robot maths.
 */
sealed interface KioskMessage {
    /** temi → phone, first: which map it is on. */
    data class Kiosk(val buildingId: String, val floorId: String, val name: String) : KioskMessage

    /** temi → phone, on every change. [route] is empty unless a room is chosen. */
    data class Status(
        val phase: KioskPhase,
        val placeKey: String? = null,
        val title: String? = null,
        val route: List<PixelPoint> = emptyList(),
        val message: String? = null,
        val remainingMeters: Double? = null,
    ) : KioskMessage

    /** temi → phone, a few times a second: where temi is on the map, bearing clockwise. */
    data class Robot(val at: PixelPoint, val bearing: Double) : KioskMessage

    /** phone → temi: take me to this place (a key from the kiosk floor's places). */
    data class Request(val placeKey: String) : KioskMessage

    /** phone → temi: stop guiding. */
    data object Cancel : KioskMessage

    /** phone → temi: a button pressed on the phone (e.g. "Door is open"). */
    data class Button(val id: String) : KioskMessage

    data class Hello(val client: String) : KioskMessage

    // ---- Map creation (Developer → temi map creation on the phone) ----

    /** phone → temi: drive with the joystick ([RobotCommand.Joy]). Only while staff allow it. */
    data class Joy(val forward: Double, val turn: Double) : KioskMessage

    /** phone → temi: a map-creation step ([MapAction]); [name] for [MapAction.SAVE]. */
    data class Mapping(val action: MapAction, val name: String? = null) : KioskMessage

    /**
     * temi → phone while mapping: temi's map so far as a PNG (base64), y up, [cellsPerPixel]
     * grid cells per image pixel, and where its corner is in temi's frame (metres).
     */
    data class MapState(
        val name: String,
        val locked: Boolean?,
        val png: String,
        val originX: Double,
        val originY: Double,
        val metersPerPixel: Double,
        val widthPx: Int,
        val heightPx: Int,
    ) : KioskMessage

    /** temi → phone while mapping: temi's own pose (metres, yaw radians, counter-clockwise). */
    data class TemiPose(val x: Double, val y: Double, val yaw: Double) : KioskMessage

    /** temi → phone: what happened to a request ([ok] false: refused or failed, and why). */
    data class Notice(val text: String, val ok: Boolean) : KioskMessage
}

/** Map-creation steps a developer's phone can ask temi for. */
enum class MapAction {
    /** Wipe temi's map and start a new one where it stands (keeps home base when docked). */
    NEW,

    /** Unlock the saved map so driving adds to it. */
    CONTINUE,

    /** Lock and save the map under a name. */
    SAVE,

    /** Drive back onto the charging dock ("home base"). */
    HOME,

    /** Save where temi stands now as its home base (on the dock). */
    SET_HOME,

    /** Open temi's own map editor on its screen (erase a door mapped shut, virtual walls). */
    EDITOR,
}

/** One JSON object per line, like [RobotProtocol]; unknown types and fields are ignored. */
object KioskProtocol {
    const val VERSION = 1

    private val json = Json { ignoreUnknownKeys = true }

    fun encode(m: KioskMessage): String = buildJsonObject {
        when (m) {
            is KioskMessage.Kiosk -> {
                put("type", "kiosk")
                put("building", m.buildingId)
                put("floor", m.floorId)
                put("name", m.name)
                put("version", VERSION)
            }
            is KioskMessage.Status -> {
                put("type", "status")
                put("phase", m.phase.name.lowercase())
                m.placeKey?.let { put("place", it) }
                m.title?.let { put("title", it) }
                m.message?.let { put("message", it) }
                m.remainingMeters?.let { put("remaining", round1(it)) }
                if (m.route.isNotEmpty()) {
                    put(
                        "route",
                        buildJsonArray {
                            m.route.forEach { p ->
                                add(
                                    buildJsonArray {
                                        add(JsonPrimitive(round1(p.x)))
                                        add(JsonPrimitive(round1(p.y)))
                                    },
                                )
                            }
                        },
                    )
                }
            }
            is KioskMessage.Robot -> {
                put("type", "robot")
                put("x", round1(m.at.x))
                put("y", round1(m.at.y))
                put("bearing", Math.round(m.bearing * 1000) / 1000.0)
            }
            is KioskMessage.Request -> {
                put("type", "request")
                put("place", m.placeKey)
            }
            KioskMessage.Cancel -> put("type", "cancel")
            is KioskMessage.Button -> {
                put("type", "button")
                put("id", m.id)
            }
            is KioskMessage.Hello -> {
                put("type", "hello")
                put("client", m.client)
                put("version", VERSION)
            }
            is KioskMessage.Joy -> {
                put("type", "joy")
                put("forward", Math.round(m.forward * 100) / 100.0)
                put("turn", Math.round(m.turn * 100) / 100.0)
            }
            is KioskMessage.Mapping -> {
                put("type", "mapping")
                put("action", m.action.name.lowercase())
                m.name?.let { put("name", it) }
            }
            is KioskMessage.MapState -> {
                put("type", "map")
                put("name", m.name)
                m.locked?.let { put("locked", it) }
                put("png", m.png)
                put("originX", m.originX)
                put("originY", m.originY)
                put("mpp", m.metersPerPixel)
                put("w", m.widthPx)
                put("h", m.heightPx)
            }
            is KioskMessage.TemiPose -> {
                put("type", "temiPose")
                put("x", Math.round(m.x * 100) / 100.0)
                put("y", Math.round(m.y * 100) / 100.0)
                put("yaw", Math.round(m.yaw * 1000) / 1000.0)
            }
            is KioskMessage.Notice -> {
                put("type", "notice")
                put("text", m.text)
                put("ok", m.ok)
            }
        }
    }.toString()

    fun decode(line: String): KioskMessage? {
        val o = runCatching { json.parseToJsonElement(line.trim()).jsonObject }.getOrNull()
            ?: return null
        return when (o.str("type")) {
            "kiosk" -> KioskMessage.Kiosk(
                o.str("building") ?: return null,
                o.str("floor") ?: return null,
                o.str("name").orEmpty(),
            )
            "status" -> KioskMessage.Status(
                phase = o.str("phase")?.uppercase()
                    ?.let { p -> KioskPhase.entries.firstOrNull { it.name == p } } ?: return null,
                placeKey = o.str("place"),
                title = o.str("title"),
                route = (o["route"] as? JsonArray)?.mapNotNull { e ->
                    val xy = e.jsonArray
                    val x = xy.getOrNull(0)?.jsonPrimitive?.doubleOrNull
                    val y = xy.getOrNull(1)?.jsonPrimitive?.doubleOrNull
                    if (x != null && y != null) PixelPoint(x, y) else null
                }.orEmpty(),
                message = o.str("message"),
                remainingMeters = o.num("remaining"),
            )
            "robot" -> KioskMessage.Robot(
                PixelPoint(o.num("x") ?: return null, o.num("y") ?: return null),
                o.num("bearing") ?: 0.0,
            )
            "request" -> KioskMessage.Request(o.str("place") ?: return null)
            "cancel" -> KioskMessage.Cancel
            "button" -> KioskMessage.Button(o.str("id") ?: return null)
            "hello" -> KioskMessage.Hello(o.str("client").orEmpty())
            "joy" -> KioskMessage.Joy(o.num("forward") ?: 0.0, o.num("turn") ?: 0.0)
            "mapping" -> KioskMessage.Mapping(
                o.str("action")?.uppercase()
                    ?.let { a -> MapAction.entries.firstOrNull { it.name == a } } ?: return null,
                o.str("name"),
            )
            "map" -> KioskMessage.MapState(
                name = o.str("name").orEmpty(),
                locked = (o["locked"] as? JsonPrimitive)?.booleanOrNull,
                png = o.str("png") ?: return null,
                originX = o.num("originX") ?: 0.0,
                originY = o.num("originY") ?: 0.0,
                metersPerPixel = o.num("mpp") ?: return null,
                widthPx = o.num("w")?.toInt() ?: return null,
                heightPx = o.num("h")?.toInt() ?: return null,
            )
            "temiPose" -> KioskMessage.TemiPose(
                o.num("x") ?: return null,
                o.num("y") ?: return null,
                o.num("yaw") ?: 0.0,
            )
            "notice" -> KioskMessage.Notice(
                o.str("text").orEmpty(),
                (o["ok"] as? JsonPrimitive)?.booleanOrNull ?: true,
            )
            else -> null
        }
    }

    private fun round1(v: Double) = Math.round(v * 10) / 10.0

    private fun JsonObject.str(key: String) =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun JsonObject.num(key: String) = (this[key] as? JsonPrimitive)?.doubleOrNull
}

/**
 * What temi's QR code says, so a phone can find it with one scan:
 * `maplens://temi?v=1&host=…&port=8765&building=…&floor=3&name=…`, plus `net` and `pass`
 * when temi has opened its own Wi-Fi Direct group for phones to join (no hotspot needed).
 */
data class PairCode(
    val host: String,
    val port: Int = RobotProtocol.DEFAULT_PORT,
    val buildingId: String,
    val floorId: String,
    val name: String = "temi",
    /** temi's own Wi-Fi Direct group, if it opened one. */
    val network: String? = null,
    val passphrase: String? = null,
) {
    fun encode(): String = buildString {
        append("$SCHEME://$HOST?v=1")
        append("&host=").append(esc(host))
        append("&port=").append(port)
        append("&building=").append(esc(buildingId))
        append("&floor=").append(esc(floorId))
        append("&name=").append(esc(name))
        network?.let { append("&net=").append(esc(it)) }
        passphrase?.let { append("&pass=").append(esc(it)) }
    }

    companion object {
        const val SCHEME = "maplens"
        const val HOST = "temi"

        /** The code in [text], or null if it isn't a MapLens temi code. */
        fun parse(text: String): PairCode? {
            val t = text.trim()
            val prefix = "$SCHEME://$HOST?"
            if (!t.startsWith(prefix)) return null
            val q = t.removePrefix(prefix).split('&').mapNotNull { part ->
                val i = part.indexOf('=')
                if (i <= 0) null else part.substring(0, i) to unesc(part.substring(i + 1))
            }.toMap()
            return PairCode(
                host = q["host"]?.takeIf { it.isNotBlank() } ?: return null,
                port = q["port"]?.toIntOrNull() ?: RobotProtocol.DEFAULT_PORT,
                buildingId = q["building"] ?: return null,
                floorId = q["floor"] ?: return null,
                name = q["name"] ?: "temi",
                network = q["net"],
                passphrase = q["pass"],
            )
        }

        private fun esc(s: String) = java.net.URLEncoder.encode(s, "UTF-8")

        private fun unesc(s: String) = runCatching { java.net.URLDecoder.decode(s, "UTF-8") }
            .getOrDefault(s)
    }
}
