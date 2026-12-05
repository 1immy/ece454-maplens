package edu.wisc.maplens.temi

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import com.robotemi.sdk.Robot
import com.robotemi.sdk.TtsRequest
import com.robotemi.sdk.constants.SdkConstants
import com.robotemi.sdk.listeners.OnDetectionDataChangedListener
import com.robotemi.sdk.listeners.OnGoToLocationStatusChangedListener
import com.robotemi.sdk.listeners.OnRobotReadyListener
import com.robotemi.sdk.model.DetectionData
import com.robotemi.sdk.navigation.listener.OnCurrentPositionChangedListener
import com.robotemi.sdk.navigation.model.Position
import com.robotemi.sdk.permission.Permission
import edu.wisc.maplens.robot.GoStatus
import edu.wisc.maplens.robot.OccupancyGrid
import edu.wisc.maplens.robot.RobotCommand
import edu.wisc.maplens.robot.RobotEvent
import edu.wisc.maplens.robot.RobotLink
import java.util.Locale

/**
 * temi itself, through its SDK, for MapLens running on temi's own screen (the kiosk). The same
 * [RobotLink] as the simulator and the phone's TCP link, so [edu.wisc.maplens.robot.TemiGuide]
 * drives it unchanged. [onScreen] gets the messages and buttons the escort wants on temi's
 * screen; the kiosk shows them in its own layout.
 */
class TemiSdkLink(
    context: Context,
    private val onScreen: (message: String, button: String?) -> Unit,
) : RobotLink,
    OnRobotReadyListener,
    OnGoToLocationStatusChangedListener,
    OnCurrentPositionChangedListener,
    OnDetectionDataChangedListener {

    override val name = "temi"
    override var state = RobotLink.State.DISCONNECTED
        private set
    override var onEvent: ((RobotEvent) -> Unit)? = null
    override var onState: ((RobotLink.State) -> Unit)? = null

    private val robot: Robot get() = Robot.getInstance()
    private val main = Handler(Looper.getMainLooper())
    private var lastPoseMs = 0L

    /**
     * temi's own voice is made in temi's cloud and is silent offline; Android's on-device
     * voice works without internet, so it speaks first and temi's voice is the fallback.
     */
    private var tts: TextToSpeech? = null
    private var ttsReady = false

    init {
        tts = TextToSpeech(context.applicationContext) { status ->
            ttsReady = status == TextToSpeech.SUCCESS &&
                (tts?.setLanguage(Locale.US) ?: TextToSpeech.LANG_NOT_SUPPORTED) >= 0
        }
    }

    /** True once temi's robot service answered: false on a phone running the temi build. */
    val ready: Boolean get() = runCatching { robot.isReady }.getOrDefault(false)

    override fun connect() {
        robot.addOnRobotReadyListener(this)
        robot.addOnGoToLocationStatusChangedListener(this)
        robot.addOnCurrentPositionChangedListener(this)
        robot.addOnDetectionDataChangedListener(this)
        setState(RobotLink.State.CONNECTING)
        if (ready) onRobotReady(true)
    }

    override fun disconnect() {
        runCatching { robot.stopMovement() }
        robot.removeOnRobotReadyListener(this)
        robot.removeOnGoToLocationStatusChangedListener(this)
        robot.removeOnCurrentPositionChangedListener(this)
        robot.removeOnDetectionDataChangedListener(this)
        tts?.shutdown()
        tts = null
        setState(RobotLink.State.DISCONNECTED)
    }

    override fun onRobotReady(isReady: Boolean) {
        if (!isReady) return
        main.post {
            // The kiosk keeps the screen: no temi top bar, and temi asks to make it its kiosk app.
            runCatching { robot.hideTopBar() }
            runCatching { robot.requestToBeKioskApp() }
            if (robot.checkSelfPermission(Permission.MAP) != Permission.GRANTED) {
                runCatching { robot.requestPermissions(listOf(Permission.MAP), MAP_PERMISSION) }
            }
            setState(RobotLink.State.CONNECTED)
            val battery: Int? = null
            onEvent?.invoke(RobotEvent.Hello("temi", "1.138.0", battery))
            runCatching { robot.getPosition() }.getOrNull()?.let { onCurrentPositionChanged(it) }
        }
    }

    override fun send(command: RobotCommand) {
        when (command) {
            is RobotCommand.GoTo -> {
                runCatching { robot.setCurrentGoToSpeed(command.speed.toFloat()) }
                val yaw = command.yaw?.toFloat() ?: NO_ROTATION
                robot.goToPosition(Position(command.x.toFloat(), command.y.toFloat(), yaw, 0))
            }
            is RobotCommand.GoToLocation -> {
                runCatching { robot.setCurrentGoToSpeed(command.speed.toFloat()) }
                robot.goTo(command.name)
            }
            RobotCommand.Stop -> robot.stopMovement()
            is RobotCommand.TurnBy -> robot.turnBy(command.degrees, TURN_SPEED)
            is RobotCommand.Speak -> speak(command.text)
            is RobotCommand.Detection ->
                robot.setDetectionModeOn(command.on, command.maxDistance.toFloat())
            is RobotCommand.Screen -> onScreen(command.message, command.button)
            RobotCommand.ListLocations -> onEvent?.invoke(RobotEvent.Locations(robot.locations))
            is RobotCommand.Joy -> robot.skidJoy(command.forward.toFloat(), command.turn.toFloat())
            is RobotCommand.Hello -> Unit
        }
    }

    /** Back onto the charging dock by the elevators ("home base" is temi's own location). */
    fun goHome(speed: Double) {
        runCatching { robot.setCurrentGoToSpeed(speed.toFloat()) }
        robot.goTo(SdkConstants.LOCATION_HOME_BASE)
    }

    // ---- Making temi's map (Developer → temi map creation on a phone) ----

    /**
     * Wipes this floor's map and starts a new one from where temi stands; temi maps as it is
     * driven. Keeps home base if temi is on its dock. Returns temi's answer code (200 = done).
     */
    fun newMap(): Int = robot.resetMap(false, true)

    /** Unlocks the saved map so driving adds to it. */
    fun continueMapping(): Int = robot.continueMapping()

    /** Locks and saves the map as [name]. */
    fun saveMap(name: String): Int = robot.finishMapping(name)

    /** Saves where temi stands as its home base (do it on the dock). */
    fun setHomeBase(): Boolean = robot.saveLocation(SdkConstants.LOCATION_HOME_BASE)

    /** True while the map is saved and locked; false while temi is mapping; null if unknown. */
    val mapLocked: Boolean? get() = runCatching { robot.isMapLocked() }.getOrNull()

    /** Opens temi's own map editor on its screen (erase a door mapped shut, virtual walls). */
    fun openMapEditor() = robot.startPage(com.robotemi.sdk.constants.Page.MAP_EDITOR)

    private fun speak(text: String) {
        val local = tts
        if (ttsReady && local != null) {
            local.speak(text, TextToSpeech.QUEUE_FLUSH, null, "maplens")
        } else {
            robot.speak(TtsRequest.create(text, false))
        }
    }

    // ---- temi's map ----

    /** Whether MapLens may read temi's map (temi asks the first time). */
    val canReadMap: Boolean
        get() = runCatching { robot.checkSelfPermission(Permission.MAP) == Permission.GRANTED }
            .getOrDefault(false)

    /**
     * temi's map of this floor and its home base, or null with the reason. Slow: call it off
     * the main thread.
     */
    fun readMap(): Result<TemiMap> = runCatching {
        check(canReadMap) { "MapLens can't read temi's map yet: allow it on temi's screen" }
        val data = checkNotNull(robot.getMapData()) { "temi has no map. Map this floor first." }
        val info = checkNotNull(data.mapInfo) { "temi's map has no size" }
        val image = checkNotNull(data.mapImage) { "temi's map has no image" }
        val cells = image.data.toIntArray()
        val grid = OccupancyGrid(
            width = image.cols,
            height = image.rows,
            resolution = info.resolution.toDouble(),
            originX = info.originX.toDouble(),
            originY = info.originY.toDouble(),
            cells = cells,
        )
        val locations = data.locations.orEmpty().mapNotNull { layer ->
            val pose = layer.layerPoses?.firstOrNull() ?: return@mapNotNull null
            layer.layerId to Pair(pose.x.toDouble(), pose.y.toDouble())
        }.toMap()
        TemiMap(grid, data.mapName.orEmpty(), locations)
    }

    // ---- temi → app ----

    override fun onCurrentPositionChanged(position: Position) {
        val now = System.currentTimeMillis()
        if (now - lastPoseMs < POSE_PERIOD_MS) return
        lastPoseMs = now
        val pose = RobotEvent.Pose(
            position.x.toDouble(),
            position.y.toDouble(),
            position.yaw.toDouble()
        )
        main.post { onEvent?.invoke(pose) }
    }

    override fun onGoToLocationStatusChanged(
        location: String,
        status: String,
        descriptionId: Int,
        description: String,
    ) {
        val s = GoStatus.entries.firstOrNull { it.name.equals(status, ignoreCase = true) } ?: return
        main.post { onEvent?.invoke(RobotEvent.GoToStatus(s, "$location: $description")) }
    }

    override fun onDetectionDataChanged(detectionData: DetectionData) {
        val e = RobotEvent.Detection(
            detectionData.isDetected,
            detectionData.distance,
            detectionData.angle
        )
        main.post { onEvent?.invoke(e) }
    }

    private fun setState(next: RobotLink.State) {
        state = next
        onState?.invoke(next)
    }

    companion object {
        /** `goToPosition` yaw that means "don't turn on arrival". */
        private const val NO_ROTATION = 999f
        private const val TURN_SPEED = 0.6f
        private const val POSE_PERIOD_MS = 200L
        private const val MAP_PERMISSION = 7
    }
}

/** temi's map of the floor it is on, with its saved locations (name → x, y in metres). */
class TemiMap(
    val grid: OccupancyGrid,
    val name: String,
    val locations: Map<String, Pair<Double, Double>>,
) {
    /** temi's charging dock, which temi saves as "home base". */
    val homeBase: Pair<Double, Double>?
        get() = locations.entries.firstOrNull {
            it.key.equals(SdkConstants.LOCATION_HOME_BASE, ignoreCase = true)
        }?.value
}
