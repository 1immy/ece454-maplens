package edu.wisc.maplens.temi

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import edu.wisc.maplens.ButtonStyle
import edu.wisc.maplens.R
import edu.wisc.maplens.Ui
import edu.wisc.maplens.building.Building
import edu.wisc.maplens.building.BuildingAssets
import edu.wisc.maplens.building.BuildingFloor
import edu.wisc.maplens.building.FloorCache
import edu.wisc.maplens.dp
import edu.wisc.maplens.dpf
import edu.wisc.maplens.guidance.RouteGuide
import edu.wisc.maplens.icon
import edu.wisc.maplens.model.FloorGraph
import edu.wisc.maplens.model.NodeType
import edu.wisc.maplens.model.PixelPoint
import edu.wisc.maplens.nav.IndoorMapView
import edu.wisc.maplens.nav.Place
import edu.wisc.maplens.nav.PlaceKind
import edu.wisc.maplens.nav.PlaceSearch
import edu.wisc.maplens.nav.places
import edu.wisc.maplens.nav.walkingDistances
import edu.wisc.maplens.pressable
import edu.wisc.maplens.robot.Carry
import edu.wisc.maplens.robot.EscortCue
import edu.wisc.maplens.robot.EscortState
import edu.wisc.maplens.robot.GoStatus
import edu.wisc.maplens.robot.KioskFlow
import edu.wisc.maplens.robot.KioskMessage
import edu.wisc.maplens.robot.KioskPhase
import edu.wisc.maplens.robot.KioskServer
import edu.wisc.maplens.robot.MapAlignment
import edu.wisc.maplens.robot.PairCode
import edu.wisc.maplens.robot.RobotCommand
import edu.wisc.maplens.robot.RobotEvent
import edu.wisc.maplens.robot.RobotHub
import edu.wisc.maplens.robot.RobotLink
import edu.wisc.maplens.robot.SimulatedTemi
import edu.wisc.maplens.robot.TemiGuide
import edu.wisc.maplens.rounded
import edu.wisc.maplens.routing.AStarRouter
import edu.wisc.maplens.styledButton
import edu.wisc.maplens.text
import java.util.concurrent.Executors
import kotlin.math.roundToInt

/**
 * MapLens on temi's own screen: a guide that waits by the elevators. Someone walks up, finds a
 * room (type it, or tap it on the map), presses Follow me, and temi leads them there, stopping
 * at doors for them to open and waiting when they fall behind. Then temi drives back to its
 * dock. A visitor with MapLens on their phone can scan temi's code to see temi and the route
 * on their phone, or to send temi a room from there.
 *
 * Map on the left (the poster map the phone app uses, with temi on it), one big panel on the
 * right that changes with [KioskFlow]'s phase. Everything is sized to be read and pressed
 * standing up: 22 sp and larger text, 72 dp main buttons.
 *
 * Off temi (the temi build on a phone) it drives a [SimulatedTemi] with a pretend visitor
 * following, so the whole visit can be tried at a desk. Staff setup (temi's map, the dock,
 * doors) is a long press on the MapLens logo: [KioskSetupActivity].
 */
class KioskActivity : Activity() {
    private val main = Handler(Looper.getMainLooper())
    private val loader = Executors.newSingleThreadExecutor()
    private val router = AStarRouter()
    private val flow get() = kioskFlow

    private var kioskFlow = KioskFlow()
    private lateinit var map: IndoorMapView
    private lateinit var panel: LinearLayout
    private lateinit var floorChip: TextView
    private lateinit var robotChip: TextView

    private var building: Building? = null
    private var floor: BuildingFloor? = null
    private var graph: FloorGraph? = null
    private var places: List<Place> = emptyList()
    private var search: PlaceSearch? = null
    private var walkPx: Map<String, Double> = emptyMap()
    private var labels: List<edu.wisc.maplens.nav.LabelBox> = emptyList()

    private var sdk: TemiSdkLink? = null
    private var simulated = false
    private var alignment: MapAlignment? = null
    private var pxPerMeter = DEFAULT_PX_PER_M

    private var routeGuide: RouteGuide? = null
    private var temiGuide: TemiGuide? = null
    private var cueText: String? = null
    private var robotAt: PixelPoint? = null
    private var robotBearing: Double? = null
    private var idleAwaySince: Double? = null
    private var query = ""
    private var server: KioskServer? = null
    private var pairCode: PairCode? = null
    private var qr: Bitmap? = null
    private var phones = 0

    /** Map creation from a developer's phone (joystick, mapping steps, live map). */
    private val mapping by lazy {
        KioskMapping(
            context = this,
            work = loader,
            post = { main.post(it) },
            send = { server?.send(it) },
            sdk = { sdk },
            simulated = {
                graph?.takeIf { simulated }?.let { it to MapAlignment.simulated(pxPerMeter) }
            },
            busy = { flow.phase != KioskPhase.IDLE && flow.phase != KioskPhase.CHOSEN },
        )
    }
    private var lastRobotSentMs = 0L

    // ---- Lifecycle ----

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (isDebuggable()) {
            registerReceiver(debugReceiver, android.content.IntentFilter(DEBUG_ACTION))
        }
        RobotHub.load(this)
        kioskFlow = KioskFlow(returnSeconds = RobotHub.setup.returnSeconds.toDouble())
        setContentView(layout())
        immersive()
        loadFloor()
        startRobot()
        startServer()
        main.post(ticker)
    }

    override fun onResume() {
        super.onResume()
        immersive()
        // Back from setup: the floor, dock or alignment may have changed.
        val s = RobotHub.setup
        if (s.buildingId != building?.id || s.floorId != floor?.id) loadFloor()
        refreshAlignment()
        mapping.rowsUp = s.gridRowsUp
        render()
    }

    /** Debug builds: `adb shell am broadcast -a edu.wisc.maplens.temi.DEBUG --es do where`. */
    private val debugReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: android.content.Context, intent: android.content.Intent) {
            val link = sdk ?: return
            when (intent.getStringExtra("do")) {
                "repose" -> link.reposeAt(
                    intent.getFloatExtra("x", 0f).toDouble(),
                    intent.getFloatExtra("y", 0f).toDouble(),
                )
                else -> link.logPosition()
            }
        }
    }

    override fun onDestroy() {
        if (isDebuggable()) runCatching { unregisterReceiver(debugReceiver) }
        super.onDestroy()
        main.removeCallbacksAndMessages(null)
        temiGuide?.stop()
        RobotHub.removeListener(onRobotEvent)
        RobotHub.disconnect()
        server?.stop()
        loader.shutdownNow()
    }

    override fun onRequestPermissionsResult(
        code: Int,
        permissions: Array<out String>,
        results: IntArray,
    ) {
        super.onRequestPermissionsResult(code, permissions, results)
        // Allowed Wi-Fi Direct: open temi's own group now, and put it in the QR code.
        if (results.isNotEmpty() && results.all {
                it == android.content.pm.PackageManager.PERMISSION_GRANTED
            }
        ) {
            WifiDirectGroup.open(this) {
                pairCode = pairCode()
                qr = pairCode?.let { QrCodes.bitmap(it.encode(), dps(QR_DP)) }
                render()
            }
        }
    }

    @Deprecated("Back is disabled on the kiosk")
    override fun onBackPressed() {
        // A kiosk: back never leaves the app. On a chosen room it goes back to the start.
        if (flow.phase == KioskPhase.CHOSEN) {
            flow.cancel(now())
            render()
        }
    }

    private fun immersive() {
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            window.insetsController?.let {
                it.hide(WindowInsets.Type.systemBars())
                it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
                View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
        }
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    // ---- Floor ----

    private fun loadFloor() {
        val s = RobotHub.setup
        loader.execute {
            val result = runCatching {
                val b = BuildingAssets.load(this, s.buildingId)
                val f = b.floor(s.floorId) ?: b.floors.first()
                val ready = FloorCache.floor(this, b, f)
                val all = ready.graph.places(ready.labels)
                Triple(b, f, ready) to all
            }
            runOnUiThread {
                result.onSuccess { (bfr, all) ->
                    val (b, f, ready) = bfr
                    building = b
                    floor = f
                    graph = ready.graph
                    labels = ready.labels
                    places = all
                    map.bitmap = ready.image
                    pxPerMeter = f.stepLengthPx / STRIDE_M
                    refreshAlignment()
                    val from = homeNode()
                    walkPx = from?.let { ready.graph.walkingDistances(it, all) }.orEmpty()
                    search = PlaceSearch(all) { walkPx[it.key] }
                    floorChip.text = getString(R.string.kiosk_floor, b.name, floorName(f))
                    map.showAll(animate = false)
                    if (robotAt == null) placeRobot(dockPoint())
                    pairCode = pairCode()
                    qr = pairCode?.let { QrCodes.bitmap(it.encode(), dps(QR_DP)) }
                    render()
                }.onFailure {
                    floorChip.text = getString(R.string.kiosk_no_floor, it.message ?: "")
                }
            }
        }
    }

    /** Where temi docks, on the map: as set up, else the floor's main elevator, else START. */
    private fun dockPoint(): PixelPoint? {
        RobotHub.setup.dock?.let { return it }
        val g = graph ?: return null
        val lift = places.firstOrNull { it.kind == PlaceKind.ELEVATOR }
        return lift?.position ?: g.nodes[g.startNodeId]?.position
    }

    /** The corridor node nearest [at]: where a route from there starts. */
    private fun nodeNear(at: PixelPoint?): String? {
        val g = graph ?: return null
        val p = at ?: return g.startNodeId
        return g.nodes.values.filter { it.type != NodeType.DOOR }
            .minByOrNull { it.position.distanceTo(p) }?.id
    }

    private fun homeNode() = nodeNear(dockPoint())

    // ---- Robot ----

    private val onRobotEvent: (RobotEvent) -> Unit = { e ->
        when (e) {
            is RobotEvent.Pose -> {
                alignment?.let { a ->
                    placeRobot(
                        a.toMap(e.x, e.y),
                        a.toMapBearing(e.yaw, e.x, e.y)
                    )
                }
                mapping.onPose(e, if (simulated) robotAt else null)
            }
            is RobotEvent.GoToStatus -> if (flow.phase == KioskPhase.RETURNING) {
                if (e.status == GoStatus.COMPLETE) {
                    flow.home(now())
                    render()
                } else if (e.status == GoStatus.ABORT) {
                    // Blocked on the way back: try again shortly, as the escort does.
                    main.postDelayed({ if (flow.phase == KioskPhase.RETURNING) goHome() }, RETRY_MS)
                }
            }
            else -> Unit
        }
    }

    private val onRobotState: (RobotLink.State) -> Unit = { renderRobotChip() }

    /**
     * temi's SDK when this runs on temi; the simulator otherwise (a phone with the temi build),
     * decided once temi's robot service has had a moment to answer.
     */
    private fun startRobot() {
        RobotHub.addListener(onRobotEvent, onRobotState)
        val link = TemiSdkLink(this) { _, _ -> }
        sdk = link
        RobotHub.attach(link)
        main.postDelayed({
            if (link.ready) openWifiDirect() else useSimulator()
            renderRobotChip()
        }, SDK_WAIT_MS)
    }

    /** On temi only: its own Wi-Fi Direct group, so phones can join without a hotspot. */
    private fun openWifiDirect() {
        WifiDirectGroup.open(this) {
            pairCode = pairCode()
            qr = pairCode?.let { QrCodes.bitmap(it.encode(), dps(QR_DP)) }
            render()
        }
    }

    private fun useSimulator() {
        if (simulated) return
        simulated = true
        sdk = null
        refreshAlignment()
        val a = alignment ?: MapAlignment.simulated(pxPerMeter)
        val start = robotAt ?: dockPoint() ?: PixelPoint(0.0, 0.0)
        RobotHub.attach(
            SimulatedTemi(a, start, userAt = { visitorAt() }, onSpeak = {}),
        )
    }

    /** On temi: anchors, else the fitted map. In the simulator: its own made-up frame. */
    private fun refreshAlignment() {
        val s = RobotHub.setup
        alignment = when {
            simulated -> MapAlignment.simulated(pxPerMeter)
            s.anchors.size >= 2 -> MapAlignment.fit(s.anchors)
            else -> s.fitted
        }
    }

    /** The simulator's visitor: a little behind temi on the route, as a person following. */
    private fun visitorAt(): PixelPoint? {
        val guide = temiGuide ?: return null
        val along = guide.controller.robotAlongPx ?: return null
        val path = guide.controller.path
        return path.pointAt((along - VISITOR_BEHIND_M * pxPerMeter).coerceAtLeast(0.0))
    }

    private fun placeRobot(at: PixelPoint?, bearing: Double? = null) {
        at ?: return
        robotAt = at
        robotBearing = bearing
        map.robot = at
        map.robotBearing = bearing
        val g = temiGuide
        if (g != null) map.routeWalkedPx = g.controller.robotAlongPx ?: 0.0
        val nowMs = SystemClock.uptimeMillis()
        if (nowMs - lastRobotSentMs >= ROBOT_SEND_MS) {
            lastRobotSentMs = nowMs
            server?.send(KioskMessage.Robot(at, bearing ?: 0.0))
        }
        if (flow.phase == KioskPhase.GUIDING) renderProgress()
    }

    // ---- Phones ----

    private fun startServer() {
        server = KioskServer(
            deliver = { main.post(it) },
            // Where temi is too, so a phone that just scanned the QR starts its dot beside it.
            greeting = {
                listOfNotNull(
                    kioskHello(),
                    status(),
                    robotAt?.let { KioskMessage.Robot(it, robotBearing ?: 0.0) },
                )
            },
            onMessage = ::onPhone,
            onClients = { n ->
                phones = n
                render()
            },
        ).also { s -> runCatching { s.start() }.onFailure { s.stop() } }
    }

    private fun kioskHello(): KioskMessage? {
        val b = building ?: return null
        val f = floor ?: return null
        return KioskMessage.Kiosk(b.id, f.id, getString(R.string.kiosk_name, floorName(f)))
    }

    private fun pairCode(): PairCode? {
        val b = building ?: return null
        val f = floor ?: return null
        return Network.pairCode(b.id, f.id, getString(R.string.kiosk_name, floorName(f)))
    }

    private fun onPhone(m: KioskMessage) {
        when (m) {
            is KioskMessage.Request -> {
                val p = places.firstOrNull { it.key == m.placeKey } ?: return
                // Someone at temi asked from their phone: no need to press Follow me too.
                if (choose(p)) follow()
            }
            KioskMessage.Cancel -> stopGuiding()
            is KioskMessage.Button -> if (m.id == TemiGuide.DOOR_BUTTON) temiGuide?.doorOpened()
            else -> mapping.onPhone(m)
        }
    }

    private fun status(): KioskMessage.Status {
        val p = flow.placeKey?.let { k -> places.firstOrNull { it.key == k } }
        return KioskMessage.Status(
            phase = flow.phase,
            placeKey = p?.key,
            title = p?.let(::title),
            route = routeGuide?.path?.points.orEmpty(),
            message = cueText,
            remainingMeters = remainingMeters(),
        )
    }

    // ---- The visit ----

    private fun choose(p: Place): Boolean {
        val guide = planTo(p) ?: run {
            toast(getString(R.string.kiosk_no_route, title(p)))
            return false
        }
        if (!flow.choose(p.key, now())) return false
        hideKeyboard()
        routeGuide = guide
        cueText = null
        map.route = guide.path.points
        map.routeWalkedPx = 0.0
        map.pin = guide.path.points.last()
        map.fit(guide.path.points + listOfNotNull(robotAt))
        render()
        return true
    }

    /** The shortest walk from where temi is to any door of [p]. */
    private fun planTo(p: Place): RouteGuide? {
        val g = graph ?: return null
        val from = nodeNear(robotAt ?: dockPoint()) ?: return null
        val route = p.nodeIds.mapNotNull { router.route(g, from, it) }.minByOrNull { it.lengthPx }
            ?: return null
        if (route.nodeIds.size < 2) return null
        return RouteGuide(g, route)
    }

    private fun follow() {
        val guide = routeGuide ?: return
        val a = alignment
        if (a == null) {
            toast(getString(R.string.kiosk_not_aligned))
            return
        }
        if (!flow.follow(now())) return
        val p = places.firstOrNull { it.key == flow.placeKey } ?: return
        temiGuide?.stop()
        temiGuide = TemiGuide(
            context = this,
            guide = guide,
            // Nobody's phone is tracking the visitor: temi walks a stretch, turns, and waits
            // until its camera sees them close (Detection Mode), then goes on.
            carry = Carry.POCKET,
            pxPerMeter = a.scale,
            alignment = a,
            destination = title(p),
            demoDoor = false,
            listener = escortListener,
        ).also { it.start() }
        render()
    }

    private val escortListener = object : TemiGuide.Listener {
        override fun onRobot(at: PixelPoint, bearing: Double) = placeRobot(at, bearing)

        override fun onEscort(state: EscortState, gapMeters: Double?) {
            val before = flow.phase
            when (state) {
                EscortState.DOOR -> flow.door(open = false, now())
                EscortState.ARRIVED -> flow.arrived(now())
                else -> flow.door(open = true, now())
            }
            if (flow.phase == KioskPhase.ARRIVED && before != KioskPhase.ARRIVED) {
                temiGuide?.stop()
                temiGuide = null
            }
            if (flow.phase != before) render() else renderProgress()
        }

        override fun onCue(cue: EscortCue, phoneText: String) {
            cueText = phoneText
            if (cue == EscortCue.BLOCKED && temiGuide?.controller?.gaveUp == true) {
                cueText = getString(R.string.kiosk_blocked)
            }
            render()
        }
    }

    private fun stopGuiding() {
        temiGuide?.stop()
        temiGuide = null
        val before = flow.phase
        flow.cancel(now())
        if (flow.phase == KioskPhase.RETURNING && before != KioskPhase.RETURNING) goHome()
        if (flow.phase == KioskPhase.IDLE) clearRoute()
        render()
    }

    private fun goHome() {
        clearRoute()
        cueText = null
        RobotHub.send(RobotCommand.Speak(getString(R.string.kiosk_say_home)))
        val link = sdk
        if (link != null && !simulated) {
            link.goHome(RobotHub.setup.speed)
            return
        }
        // Simulator (no saved home base): drive to where the dock is on the map.
        val a = alignment ?: return
        val dock = dockPoint() ?: return
        val (x, y) = a.toRobot(dock)
        RobotHub.send(RobotCommand.GoTo(x, y, null, RobotHub.setup.speed))
    }

    /** "Wait, I need help" on the way back: temi stops where it is. */
    private fun stayHere() {
        RobotHub.send(RobotCommand.Stop)
        flow.stay(now())
        clearRoute()
        render()
    }

    private fun clearRoute() {
        routeGuide = null
        map.route = emptyList()
        map.pin = null
        map.routeWalkedPx = 0.0
    }

    private val ticker = object : Runnable {
        override fun run() {
            val t = now()
            mapping.tick(phones)
            val before = flow.phase
            if (flow.tick(t)) {
                if (before == KioskPhase.ARRIVED && flow.phase == KioskPhase.RETURNING) goHome()
                if (flow.phase == KioskPhase.IDLE) clearRoute()
                render()
            } else if (flow.phase == KioskPhase.ARRIVED) {
                renderCountdown()
            }
            // Left standing somewhere after "Wait, I need help": back to the dock after a while.
            // Never while a new map is being made (temi follows or is driven far from the dock).
            val away = flow.phase == KioskPhase.IDLE && isAwayFromDock() &&
                sdk?.mapLocked != false
            if (!away) {
                idleAwaySince = null
            } else if (idleAwaySince == null) {
                idleAwaySince = t
            } else if (t - idleAwaySince!! > AWAY_IDLE_S) {
                idleAwaySince = null
                if (flow.goHome(t)) {
                    goHome()
                    render()
                }
            }
            main.postDelayed(this, TICK_MS)
        }
    }

    private fun isAwayFromDock(): Boolean {
        val at = robotAt ?: return false
        val dock = dockPoint() ?: return false
        return at.distanceTo(dock) > AWAY_M * pxPerMeter
    }

    private fun remainingMeters(): Double? {
        val guide = routeGuide ?: return null
        val along = temiGuide?.controller?.robotAlongPx ?: 0.0
        val scale = alignment?.scale ?: pxPerMeter
        return ((guide.path.lengthPx - along) / scale).coerceAtLeast(0.0)
    }

    // ---- Layout ----

    private fun layout(): View {
        map = IndoorMapView(this).apply {
            onMapTap = ::pickAt
            zoomInLabel = getString(R.string.in_map_zoom_in)
            zoomOutLabel = getString(R.string.in_map_zoom_out)
            showAllLabel = getString(R.string.in_map_show_all)
        }
        floorChip = chip()
        robotChip = chip().apply { visibility = View.GONE }
        val mapSide = FrameLayout(this).apply {
            addView(map, FrameLayout.LayoutParams(-1, -1))
            addView(
                LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(floorChip)
                    addView(
                        robotChip,
                        LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(8) }
                    )
                },
                FrameLayout.LayoutParams(-2, -2).apply {
                    gravity = Gravity.TOP or Gravity.START
                    setMargins(dp(20), dp(20), dp(20), dp(20))
                },
            )
        }
        panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dps(36), dps(28), dps(36), dps(28))
            background = rounded(Ui.SURFACE, radiusDp = 0)
            elevation = dpf(6f)
        }
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(Ui.BACKGROUND)
            addView(mapSide, LinearLayout.LayoutParams(0, -1, 1f))
            addView(panel, LinearLayout.LayoutParams(0, -1, PANEL_WEIGHT))
        }
    }

    private fun chip(): TextView = text(ts(KIOSK_CAPTION), Ui.INK, bold = true).apply {
        background = rounded(Ui.SURFACE, radiusDp = 24, stroke = Ui.BORDER)
        setPadding(dp(16), dp(10), dp(16), dp(10))
        elevation = dpf(2f)
    }

    private fun renderRobotChip() {
        val link = RobotHub.link
        robotChip.visibility = View.VISIBLE
        robotChip.text = when {
            simulated -> getString(R.string.kiosk_robot_sim)
            link?.state == RobotLink.State.CONNECTED -> getString(R.string.kiosk_robot_ready)
            else -> getString(R.string.kiosk_robot_waiting)
        }
        robotChip.setCompoundDrawablesRelative(
            icon(R.drawable.ic_robot, Ui.ACCENT, 20),
            null,
            null,
            null
        )
        robotChip.compoundDrawablePadding = dp(8)
    }

    // ---- Panels ----

    private var countdown: TextView? = null
    private var progressText: TextView? = null
    private var progressBar: ProgressBar? = null

    private fun render() {
        if (!::panel.isInitialized) return
        countdown = null
        progressText = null
        progressBar = null
        panel.removeAllViews()
        when (flow.phase) {
            KioskPhase.IDLE -> renderIdle()
            KioskPhase.CHOSEN -> renderChosen()
            KioskPhase.GUIDING -> renderGuiding()
            KioskPhase.DOOR -> renderDoor()
            KioskPhase.ARRIVED -> renderArrived()
            KioskPhase.RETURNING -> renderReturning()
        }
        if (flow.phase == KioskPhase.IDLE && routeGuide == null) map.showAll()
        server?.send(status())
    }

    private fun renderIdle() {
        panel.addView(brand())
        panel.addView(
            text(ts(KIOSK_TITLE), bold = true).apply { setText(R.string.kiosk_where) },
            spaced(top = 28),
        )
        val field = EditText(this).apply {
            setText(query)
            setSelection(query.length)
            hint = getString(R.string.kiosk_search_hint)
            textSize = ts(KIOSK_BODY)
            setTextColor(Ui.INK)
            setHintTextColor(Ui.INK_SECONDARY)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            isSingleLine = true
            background = rounded(Ui.SURFACE_RAISED, radiusDp = 20)
            setPadding(dp(20), 0, dp(20), 0)
            setCompoundDrawablesRelative(
                icon(R.drawable.ic_search, Ui.INK_SECONDARY, 28),
                null,
                null,
                null
            )
            compoundDrawablePadding = dp(14)
            setOnEditorActionListener { _, _, _ ->
                search?.search(query, 1)?.firstOrNull()?.let { choose(it.place) }
                true
            }
        }
        panel.addView(field, LinearLayout.LayoutParams(-1, dps(72)).apply { topMargin = dps(20) })
        val results = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun fill() {
            results.removeAllViews()
            if (query.isBlank()) quickPicks(results) else resultRows(results)
        }
        field.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                query = s?.toString().orEmpty()
                fill()
            }
        })
        fill()
        panel.addView(
            ScrollView(this).apply {
                isVerticalScrollBarEnabled = false
                addView(results)
            },
            LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = dp(16) },
        )
        panel.addView(pairCard(), spaced(top = 16))
    }

    private fun brand(): View = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        addView(
            ImageView(context).apply {
                setImageResource(R.mipmap.ic_launcher)
                // Staff only: a long press opens temi's setup.
                setOnLongClickListener {
                    startActivity(Intent(context, KioskSetupActivity::class.java))
                    true
                }
                contentDescription = getString(R.string.app_name)
            },
            LinearLayout.LayoutParams(dps(44), dps(44)),
        )
        addView(
            text(ts(KIOSK_CAPTION) + 4, bold = true).apply { setText(R.string.app_name) },
            LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(12) },
        )
        if (phones > 0) {
            addView(
                text(ts(KIOSK_CAPTION), Ui.ACCENT, bold = true).apply {
                    text = resources.getQuantityString(R.plurals.kiosk_phones, phones, phones)
                },
            )
        }
    }

    private fun quickPicks(into: LinearLayout) {
        val s = search ?: return
        into.addView(
            text(ts(KIOSK_CAPTION), Ui.INK_SECONDARY, bold = true).apply {
                setText(R.string.kiosk_quick)
                isAllCaps = true
                letterSpacing = 0.06f
            },
        )
        val kinds = listOf(
            PlaceKind.RESTROOM_WOMEN to (R.drawable.ic_woman to R.string.kiosk_pick_women),
            PlaceKind.RESTROOM_MEN to (R.drawable.ic_man to R.string.kiosk_pick_men),
            PlaceKind.RESTROOM_ACCESSIBLE to
                (R.drawable.ic_accessible to R.string.kiosk_pick_accessible),
            PlaceKind.EXIT to (R.drawable.ic_exit to R.string.kiosk_pick_exit),
            PlaceKind.AED to (R.drawable.ic_heart to R.string.kiosk_pick_aed),
            PlaceKind.STAIRS to (R.drawable.ic_stairs to R.string.kiosk_pick_stairs),
        ).mapNotNull { (kind, look) -> s.nearest(kind)?.let { it to look } }
        // Two per row, big enough to hit standing up.
        kinds.chunked(2).forEach { row ->
            into.addView(
                LinearLayout(this).apply {
                    row.forEachIndexed { i, (place, look) ->
                        addView(
                            pickTile(
                                look.first,
                                getString(look.second),
                                meters(place)
                            ) { choose(place) },
                            LinearLayout.LayoutParams(0, dps(96), 1f).apply {
                                if (i == 1) marginStart = dp(12)
                            },
                        )
                    }
                    if (row.size == 1) addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
                },
                spaced(top = 12),
            )
        }
        into.addView(
            text(ts(KIOSK_BODY) - 2, Ui.INK_SECONDARY).apply { setText(R.string.kiosk_tap_hint) },
            spaced(top = 20),
        )
    }

    private fun pickTile(iconId: Int, label: String, detail: String?, onTap: () -> Unit): View =
        LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18), 0, dp(14), 0)
            background = pressable(rounded(Ui.SURFACE_RAISED, radiusDp = 20))
            isClickable = true
            setOnClickListener { onTap() }
            contentDescription = listOfNotNull(label, detail).joinToString(", ")
            addView(
                ImageView(context).apply { setImageDrawable(icon(iconId, Ui.ACCENT, 32)) },
                LinearLayout.LayoutParams(dp(32), dp(32)),
            )
            addView(
                LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(text(ts(KIOSK_BODY), bold = true).apply { text = label })
                    detail?.let {
                        addView(
                            text(ts(KIOSK_CAPTION), Ui.INK_SECONDARY).apply { text = it }
                        )
                    }
                },
                LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(14) },
            )
        }

    private fun resultRows(into: LinearLayout) {
        val hits = search?.search(query, MAX_RESULTS).orEmpty()
        if (hits.isEmpty()) {
            into.addView(
                text(ts(KIOSK_BODY), Ui.INK_SECONDARY).apply {
                    text = getString(R.string.kiosk_no_match, query.trim())
                },
                spaced(top = 8),
            )
            return
        }
        hits.forEach { hit ->
            val p = hit.place
            into.addView(
                pickTile(iconFor(p.kind), title(p), meters(p)) { choose(p) },
                LinearLayout.LayoutParams(-1, dps(80)).apply { topMargin = dps(10) },
            )
        }
    }

    private fun pairCard(): View = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        background = rounded(Ui.ACCENT_SOFT, radiusDp = 20)
        setPadding(dp(16), dp(16), dp(20), dp(16))
        val code = qr
        if (code != null) {
            addView(
                ImageView(context).apply {
                    setImageBitmap(code)
                    background = rounded(android.graphics.Color.WHITE, radiusDp = 12)
                    setPadding(dp(6), dp(6), dp(6), dp(6))
                    contentDescription = getString(R.string.kiosk_qr_description)
                },
                LinearLayout.LayoutParams(dps(QR_DP + 12), dps(QR_DP + 12)),
            )
        }
        addView(
            LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(
                    text(ts(KIOSK_BODY), bold = true).apply { setText(R.string.kiosk_pair_title) }
                )
                addView(
                    text(ts(KIOSK_CAPTION), Ui.INK_SECONDARY).apply {
                        setText(
                            if (code != null) {
                                R.string.kiosk_pair_body
                            } else {
                                R.string.kiosk_pair_offline
                            },
                        )
                    },
                    spaced(top = 4),
                )
            },
            LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(16) },
        )
    }

    private fun renderChosen() {
        val p = current() ?: return
        panel.addView(
            styledButton(
                ButtonStyle.TONAL,
                getString(R.string.kiosk_back),
                R.drawable.ic_arrow_back
            ).apply {
                textSize = ts(KIOSK_CAPTION + 2)
                setOnClickListener {
                    flow.cancel(now())
                    clearRoute()
                    render()
                }
            },
            LinearLayout.LayoutParams(-2, -2),
        )
        panel.addView(
            text(ts(KIOSK_CAPTION), Ui.INK_SECONDARY, bold = true).apply {
                text = kindLabel(p)
                isAllCaps = true
                letterSpacing = 0.06f
            },
            spaced(top = 28),
        )
        panel.addView(text(ts(KIOSK_HUGE), bold = true).apply { text = title(p) }, spaced(top = 4))
        remainingMeters()?.let { m ->
            panel.addView(
                text(ts(KIOSK_HEADING), Ui.GUIDE_INK, bold = true).apply {
                    text = getString(R.string.kiosk_walk, m.roundToInt(), minutes(m))
                },
                spaced(top = 8),
            )
        }
        listOf(
            R.drawable.ic_robot to R.string.kiosk_how_lead,
            R.drawable.ic_door to R.string.kiosk_how_doors,
            R.drawable.ic_elevator to R.string.kiosk_how_back,
        ).forEach { (iconId, line) ->
            panel.addView(infoRow(iconId, getString(line)), spaced(top = 18))
        }
        panel.addView(View(this), LinearLayout.LayoutParams(1, 0, 1f))
        panel.addView(
            bigButton(
                ButtonStyle.PRIMARY,
                getString(R.string.kiosk_follow),
                R.drawable.ic_walk
            ) { follow() },
            LinearLayout.LayoutParams(-1, tall(BIG_BUTTON_DP)),
        )
    }

    private fun renderGuiding() {
        val p = current() ?: return
        panel.addView(
            statusHeader(
                R.drawable.ic_robot,
                Ui.ACCENT,
                Ui.ACCENT_SOFT,
                getString(R.string.kiosk_taking_you)
            )
        )
        panel.addView(text(ts(KIOSK_HUGE), bold = true).apply { text = title(p) }, spaced(top = 4))
        panel.addView(
            text(ts(KIOSK_HEADING) + 4, Ui.INK).apply {
                text = cueText ?: getString(R.string.kiosk_follow_me)
            },
            spaced(top = 24),
        )
        progressText = text(ts(KIOSK_BODY), Ui.GUIDE_INK, bold = true)
        progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 1000
            progressTintList = android.content.res.ColorStateList.valueOf(Ui.GUIDE)
        }
        panel.addView(progressText, spaced(top = 24))
        panel.addView(
            progressBar,
            LinearLayout.LayoutParams(-1, dp(12)).apply { topMargin = dp(8) }
        )
        renderProgress()
        panel.addView(View(this), LinearLayout.LayoutParams(1, 0, 1f))
        panel.addView(
            bigButton(ButtonStyle.SECONDARY, getString(R.string.kiosk_stop), R.drawable.ic_close) {
                stopGuiding()
            },
            LinearLayout.LayoutParams(-1, tall(BIG_BUTTON_DP - 8)),
        )
    }

    private fun renderProgress() {
        val guide = routeGuide ?: return
        val left = remainingMeters() ?: return
        progressText?.text = getString(R.string.kiosk_to_go, left.roundToInt())
        val along = temiGuide?.controller?.robotAlongPx ?: 0.0
        progressBar?.progress = (1000 * along / guide.path.lengthPx).roundToInt().coerceIn(0, 1000)
    }

    private fun renderDoor() {
        panel.addView(
            statusHeader(
                R.drawable.ic_door,
                Ui.ACCENT,
                Ui.ACCENT_SOFT,
                getString(R.string.kiosk_door_small)
            )
        )
        panel.addView(
            text(ts(KIOSK_HUGE), bold = true).apply {
                setText(R.string.kiosk_door_title)
            },
            spaced(top = 4)
        )
        panel.addView(
            text(ts(KIOSK_BODY), Ui.INK_SECONDARY).apply { setText(R.string.kiosk_door_body) },
            spaced(top = 16),
        )
        panel.addView(View(this), LinearLayout.LayoutParams(1, 0, 1f))
        panel.addView(
            bigButton(
                ButtonStyle.PRIMARY,
                getString(R.string.kiosk_door_open),
                R.drawable.ic_check
            ) {
                temiGuide?.doorOpened()
            },
            LinearLayout.LayoutParams(-1, tall(BIG_BUTTON_DP + 16)),
        )
        panel.addView(
            bigButton(
                ButtonStyle.SECONDARY,
                getString(R.string.kiosk_stop),
                null
            ) { stopGuiding() },
            LinearLayout.LayoutParams(-1, tall(BIG_BUTTON_DP - 16)).apply { topMargin = dp(12) },
        )
    }

    private fun renderArrived() {
        val p = current() ?: return
        panel.addView(
            statusHeader(
                R.drawable.ic_check,
                Ui.GUIDE,
                android.graphics.Color.rgb(226, 243, 231),
                getString(R.string.kiosk_arrived_small)
            )
        )
        panel.addView(
            text(
                ts(KIOSK_HUGE),
                bold = true,
            ).apply { text = getString(R.string.kiosk_here_is, title(p)) },
            spaced(top = 4),
        )
        countdown = text(ts(KIOSK_BODY), Ui.INK_SECONDARY)
        panel.addView(countdown, spaced(top = 16))
        renderCountdown()
        panel.addView(View(this), LinearLayout.LayoutParams(1, 0, 1f))
        panel.addView(
            bigButton(ButtonStyle.PRIMARY, getString(R.string.kiosk_done), R.drawable.ic_check) {
                stopGuiding()
            },
            LinearLayout.LayoutParams(-1, tall(BIG_BUTTON_DP)),
        )
        panel.addView(
            bigButton(
                ButtonStyle.SECONDARY,
                getString(R.string.kiosk_somewhere_else),
                R.drawable.ic_search
            ) {
                // Another room from here: the search again, with temi staying where it is.
                RobotHub.send(RobotCommand.Stop)
                flow.stay(now())
                clearRoute()
                query = ""
                render()
            },
            LinearLayout.LayoutParams(-1, tall(BIG_BUTTON_DP - 8)).apply { topMargin = dp(12) },
        )
    }

    private fun renderCountdown() {
        val left = flow.secondsToReturn(now()) ?: return
        countdown?.text = getString(R.string.kiosk_going_back_in, left)
    }

    private fun renderReturning() {
        panel.addView(
            statusHeader(
                R.drawable.ic_elevator,
                Ui.ACCENT,
                Ui.ACCENT_SOFT,
                getString(R.string.kiosk_returning_small)
            )
        )
        panel.addView(
            text(ts(KIOSK_HUGE), bold = true).apply { setText(R.string.kiosk_returning) },
            spaced(top = 4),
        )
        panel.addView(View(this), LinearLayout.LayoutParams(1, 0, 1f))
        panel.addView(
            bigButton(ButtonStyle.SECONDARY, getString(R.string.kiosk_wait), R.drawable.ic_pause) {
                stayHere()
            },
            LinearLayout.LayoutParams(-1, tall(BIG_BUTTON_DP)),
        )
    }

    private fun statusHeader(iconId: Int, ink: Int, fill: Int, caption: String): View =
        LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(
                FrameLayout(context).apply {
                    background = rounded(fill, radiusDp = 28)
                    addView(
                        ImageView(context).apply {
                            setImageDrawable(icon(iconId, ink, 32))
                            scaleType = ImageView.ScaleType.CENTER
                        },
                        FrameLayout.LayoutParams(-1, -1),
                    )
                },
                LinearLayout.LayoutParams(dps(56), dps(56)),
            )
            addView(
                text(ts(KIOSK_BODY), Ui.INK_SECONDARY, bold = true).apply { text = caption },
                LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(16) },
            )
        }

    private fun infoRow(iconId: Int, line: String): View = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        addView(
            ImageView(context).apply { setImageDrawable(icon(iconId, Ui.INK_SECONDARY, 28)) },
            LinearLayout.LayoutParams(dp(28), dp(28)),
        )
        addView(
            text(ts(KIOSK_BODY), Ui.INK).apply { text = line },
            LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(16) },
        )
    }

    private fun bigButton(style: ButtonStyle, label: String, iconId: Int?, onTap: () -> Unit) =
        styledButton(style, label, iconId).apply {
            textSize = ts(KIOSK_HEADING)
            setOnClickListener { onTap() }
        }

    // ---- Taps on the map ----

    private fun pickAt(tap: PixelPoint) {
        if (flow.phase != KioskPhase.IDLE && flow.phase != KioskPhase.CHOSEN) return
        val finger = map.mapDistance(dpf(FINGER_DP))
        // Like the phone: the printed number nearest the finger, within a finger's reach.
        val box = labels.map { it to boxDistance(it, tap) }.filter { it.second <= finger }
            .minByOrNull { it.second }?.first
        val hit = box?.let { b ->
            places.filter { it.label == b.label || it.printed == b }
                .minByOrNull { (it.printed?.center ?: it.position).distanceTo(b.center) }
        } ?: places.filter { it.kind != PlaceKind.ROOM }
            .minByOrNull { it.position.distanceTo(tap) }
            ?.takeIf { it.position.distanceTo(tap) <= finger * 2 }
        if (hit != null) {
            if (flow.phase == KioskPhase.CHOSEN) flow.cancel(now())
            choose(hit)
        }
    }

    private fun boxDistance(b: edu.wisc.maplens.nav.LabelBox, p: PixelPoint): Double {
        val dx = maxOf(b.left - p.x, 0.0, p.x - b.right)
        val dy = maxOf(b.top - p.y, 0.0, p.y - b.bottom)
        return kotlin.math.hypot(dx, dy)
    }

    // ---- Words ----

    private fun current(): Place? = flow.placeKey?.let { k -> places.firstOrNull { it.key == k } }

    private fun title(p: Place): String = when (p.kind) {
        PlaceKind.ROOM -> getString(R.string.kiosk_room, p.label)
        PlaceKind.EXIT -> getString(R.string.kiosk_pick_exit)
        PlaceKind.ELEVATOR -> getString(R.string.kiosk_elevator)
        PlaceKind.STAIRS -> getString(R.string.kiosk_pick_stairs)
        PlaceKind.AED -> getString(R.string.kiosk_pick_aed)
        PlaceKind.RESTROOM_MEN -> getString(R.string.kiosk_pick_men)
        PlaceKind.RESTROOM_WOMEN -> getString(R.string.kiosk_pick_women)
        PlaceKind.RESTROOM_ACCESSIBLE -> getString(R.string.kiosk_pick_accessible)
    }

    private fun kindLabel(p: Place): String =
        if (p.kind == PlaceKind.ROOM) {
            getString(
                R.string.kiosk_kind_room
            )
        } else {
            getString(R.string.kiosk_kind_place)
        }

    private fun iconFor(kind: PlaceKind) = when (kind) {
        PlaceKind.ROOM -> R.drawable.ic_door
        PlaceKind.EXIT -> R.drawable.ic_exit
        PlaceKind.ELEVATOR -> R.drawable.ic_elevator
        PlaceKind.STAIRS -> R.drawable.ic_stairs
        PlaceKind.AED -> R.drawable.ic_heart
        PlaceKind.RESTROOM_MEN -> R.drawable.ic_man
        PlaceKind.RESTROOM_WOMEN -> R.drawable.ic_woman
        PlaceKind.RESTROOM_ACCESSIBLE -> R.drawable.ic_accessible
    }

    private fun meters(p: Place): String? {
        val px = walkPx[p.key] ?: return null
        val m = px / (alignment?.scale ?: pxPerMeter)
        return getString(R.string.kiosk_walk, m.roundToInt(), minutes(m))
    }

    private fun minutes(m: Double) = maxOf(1, (m / WALK_M_PER_MIN).roundToInt())

    private fun floorName(f: BuildingFloor): String = when (f.level) {
        0 -> getString(R.string.kiosk_basement)
        else -> getString(R.string.kiosk_floor_n, ordinal(f.level))
    }

    private fun ordinal(n: Int): String = n.toString() + when {
        n % 100 in 11..13 -> "th"
        n % 10 == 1 -> "st"
        n % 10 == 2 -> "nd"
        n % 10 == 3 -> "rd"
        else -> "th"
    }

    private fun hideKeyboard() {
        getSystemService(InputMethodManager::class.java)
            ?.hideSoftInputFromWindow(window.decorView.windowToken, 0)
        query = ""
    }

    private fun toast(text: String) =
        android.widget.Toast.makeText(this, text, android.widget.Toast.LENGTH_LONG).show()

    private fun spaced(top: Int) =
        LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { topMargin = dps(top) }

    /**
     * Sizes scale with the screen: designed for temi's large screen at chest height, and
     * shrunk on a phone (the temi build with the simulator) so the whole panel still fits.
     */
    private val scale: Float by lazy {
        (resources.configuration.screenHeightDp / DESIGN_HEIGHT_DP).coerceIn(MIN_SCALE, 1f)
    }

    private fun ts(sp: Float) = sp * scale

    private fun dps(value: Int) = dp((value * scale).roundToInt())

    /** A big button's height: scaled, but never below a comfortable touch target. */
    private fun tall(value: Int) = maxOf(dps(value), dp(Ui.TOUCH_DP + 16))

    private fun now() = SystemClock.uptimeMillis() / 1000.0

    private companion object {
        const val DESIGN_HEIGHT_DP = 720f
        const val MIN_SCALE = 0.55f
        const val KIOSK_HUGE = 40f
        const val KIOSK_TITLE = 34f
        const val KIOSK_HEADING = 24f
        const val KIOSK_BODY = 21f
        const val KIOSK_CAPTION = 16f
        const val BIG_BUTTON_DP = 80
        const val PANEL_WEIGHT = 0.78f
        const val QR_DP = 120
        const val FINGER_DP = 28f
        const val MAX_RESULTS = 8
        const val STRIDE_M = 0.7
        const val DEFAULT_PX_PER_M = 10.6
        const val WALK_M_PER_MIN = 60.0
        const val VISITOR_BEHIND_M = 1.2
        const val SDK_WAIT_MS = 3_000L
        const val TICK_MS = 500L
        const val RETRY_MS = 4_000L
        const val DEBUG_ACTION = "edu.wisc.maplens.temi.DEBUG"
        const val ROBOT_SEND_MS = 250L
        const val AWAY_M = 3.0
        const val AWAY_IDLE_S = 60.0
    }
}

private fun android.content.Context.isDebuggable(): Boolean =
    applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0
