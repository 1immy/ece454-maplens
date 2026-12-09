package edu.wisc.maplens

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.Editable
import android.text.InputType
import android.text.SpannableString
import android.text.Spanned
import android.text.TextWatcher
import android.text.format.DateFormat
import android.text.style.StyleSpan
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import edu.wisc.maplens.building.Building
import edu.wisc.maplens.building.BuildingAssets
import edu.wisc.maplens.building.BuildingFloor
import edu.wisc.maplens.building.Connector
import edu.wisc.maplens.building.ConnectorKind
import edu.wisc.maplens.building.FloorCache
import edu.wisc.maplens.building.FloorChange
import edu.wisc.maplens.building.FloorPlanner
import edu.wisc.maplens.building.Target
import edu.wisc.maplens.guidance.Announcement
import edu.wisc.maplens.guidance.AnnouncerParams
import edu.wisc.maplens.guidance.CueAnnouncer
import edu.wisc.maplens.guidance.Haptic
import edu.wisc.maplens.guidance.Instruction
import edu.wisc.maplens.guidance.Maneuver
import edu.wisc.maplens.guidance.RerouteParams
import edu.wisc.maplens.guidance.RerouteReason
import edu.wisc.maplens.guidance.RouteGuide
import edu.wisc.maplens.guidance.RouteProgress
import edu.wisc.maplens.guidance.RouteStatus
import edu.wisc.maplens.guidance.VoiceAndHaptics
import edu.wisc.maplens.live.FacingOption
import edu.wisc.maplens.live.LiveMotionSource
import edu.wisc.maplens.live.LiveStats
import edu.wisc.maplens.live.SessionLog
import edu.wisc.maplens.live.checkpoint
import edu.wisc.maplens.live.corridorIds
import edu.wisc.maplens.live.facingOptions
import edu.wisc.maplens.model.ConfidenceCheck
import edu.wisc.maplens.model.ConfidenceLevel
import edu.wisc.maplens.model.ConfidenceState
import edu.wisc.maplens.model.FloorGraph
import edu.wisc.maplens.model.NodeType
import edu.wisc.maplens.model.PixelPoint
import edu.wisc.maplens.model.PoseEstimate
import edu.wisc.maplens.model.RecoveryAction
import edu.wisc.maplens.model.bearingDifference
import edu.wisc.maplens.model.corridorsAt
import edu.wisc.maplens.model.edgePoints
import edu.wisc.maplens.model.wrapBearing
import edu.wisc.maplens.nav.CompassView
import edu.wisc.maplens.nav.DemoScenario
import edu.wisc.maplens.nav.DemoWalker
import edu.wisc.maplens.nav.IndoorMapView
import edu.wisc.maplens.nav.LabelBox
import edu.wisc.maplens.nav.MAX_SHAFT_LINK_PX
import edu.wisc.maplens.nav.MAX_WALKWAY_PX
import edu.wisc.maplens.nav.ManeuverView
import edu.wisc.maplens.nav.MapRooms
import edu.wisc.maplens.nav.NavMath
import edu.wisc.maplens.nav.Place
import edu.wisc.maplens.nav.PlaceKind
import edu.wisc.maplens.nav.PlaceMatch
import edu.wisc.maplens.nav.PlaceSearch
import edu.wisc.maplens.nav.PuckMotion
import edu.wisc.maplens.nav.RESTROOM_MEN_LABEL
import edu.wisc.maplens.nav.RESTROOM_WOMEN_LABEL
import edu.wisc.maplens.nav.RoomFinder
import edu.wisc.maplens.nav.SignDetection
import edu.wisc.maplens.nav.SignReader
import edu.wisc.maplens.nav.SignScanView
import edu.wisc.maplens.nav.SignVoter
import edu.wisc.maplens.nav.Trail
import edu.wisc.maplens.nav.TurnDial
import edu.wisc.maplens.nav.corridorAtDoor
import edu.wisc.maplens.nav.nearestRoomLabel
import edu.wisc.maplens.nav.neighbourOf
import edu.wisc.maplens.nav.places
import edu.wisc.maplens.nav.rerouteTo
import edu.wisc.maplens.nav.smoothedCorridors
import edu.wisc.maplens.nav.startingAt
import edu.wisc.maplens.nav.walkingDistances
import edu.wisc.maplens.robot.Carry
import edu.wisc.maplens.robot.EscortCue
import edu.wisc.maplens.robot.EscortState
import edu.wisc.maplens.robot.KioskMessage
import edu.wisc.maplens.robot.KioskPhase
import edu.wisc.maplens.robot.PairCode
import edu.wisc.maplens.robot.RobotHub
import edu.wisc.maplens.robot.TemiGuide
import edu.wisc.maplens.robot.TemiPairing
import edu.wisc.maplens.routing.AStarRouter
import edu.wisc.maplens.routing.Reroute
import edu.wisc.maplens.tracking.FourCheckConfidenceMonitor
import edu.wisc.maplens.tracking.ParticleTracker
import edu.wisc.maplens.tracking.SignOutcome
import edu.wisc.maplens.tracking.SignResult
import edu.wisc.maplens.tracking.TrackingConfig
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The app's navigation screen, laid out like a phone maps app: search a room, see it pinned,
 * preview the walking route, then follow turn-by-turn guidance with a heading-up, tilted map
 * that follows a blue position arrow. It opens a saved, verified map ([open] with a map id) or,
 * without one, the bundled EH3 map (Developer).
 *
 * A fresh [NavigationSession] per destination is the only writer of route and position,
 * [RouteGuide] turns poses into instructions, **Demo** walks the route with a
 * [DemoWalker] (on the route, or a wrong turn or wrong way to show rerouting), and **Live** anchors heading at START from the corridor the user faces,
 * then feeds steps and heading through [LiveMotionSource] into [ParticleTracker]. Live also
 * streams the aligned heading between steps, so the arrow turns with the user in real time
 * without GPS or Wi-Fi.
 * Live sessions keep the CSV log and tap-to-mark checkpoints of the G2 gate.
 */
class IndoorNavActivity : ComponentActivity() {
    private enum class Screen {
        BROWSE,
        SEARCH,
        PLACE,
        PREVIEW,
        FACING,
        NAVIGATE,
        CHECKPOINT,
        ARRIVED,
    }

    private lateinit var root: FrameLayout
    private lateinit var map: IndoorMapView
    private lateinit var topArea: LinearLayout
    private lateinit var searchBar: LinearLayout

    /** The search bar's text: the hint, or the open place's name, as maps apps do. */
    private lateinit var searchLabel: TextView
    private lateinit var modeChip: TextView
    private lateinit var chips: HorizontalScrollView

    /** Exit, elevator and AED shortcuts; each shows only when the map has one to walk to. */
    private val featureChips = mutableMapOf<PlaceKind, View>()
    private lateinit var routeCard: LinearLayout
    private lateinit var routeTo: TextView
    private lateinit var routeFrom: TextView
    private lateinit var banner: LinearLayout
    private lateinit var bannerCard: LinearLayout
    private lateinit var bannerIcon: ManeuverView
    private lateinit var bannerSpinner: ProgressBar
    private lateinit var bannerDistance: TextView
    private lateinit var bannerTitle: TextView
    private lateinit var bannerDetail: TextView
    private lateinit var thenStrip: LinearLayout

    /**
     * Before the first step: the map bearing the user should turn to face (the route's first
     * stretch), while they face elsewhere. Null once they face it, walk off, or skip.
     */
    private var orientTo: Double? = null
    private var orientSinceMs = 0L
    private var orientDial: TurnDial? = null
    private var orientLine: TextView? = null
    private lateinit var thenIcon: ManeuverView
    private lateinit var hintCard: LinearLayout
    private lateinit var confidenceChip: LinearLayout
    private lateinit var confidenceDot: View
    private lateinit var confidenceTitle: TextView
    private lateinit var confidenceDetail: TextView
    private lateinit var confidenceAction: TextView
    private lateinit var hintTitle: TextView
    private lateinit var hintBody: TextView
    private lateinit var compass: FrameLayout
    private lateinit var compassNeedle: CompassView
    private lateinit var bottomArea: LinearLayout
    private lateinit var recenter: TextView
    private lateinit var locate: ImageButton
    private lateinit var snack: TextView
    private lateinit var sheet: LinearLayout
    private lateinit var searchPanel: LinearLayout
    private lateinit var searchField: EditText
    private lateinit var searchClear: ImageButton
    private lateinit var results: LinearLayout

    // Navigation sheet parts, updated on every pose.
    private var etaText: TextView? = null
    private var etaDetail: TextView? = null
    private var devLine: TextView? = null

    /** "Found it": shown only once the walker is close to the room ([updateFoundIt]). */
    private var foundButton: View? = null
    private var playButton: ImageButton? = null
    private var voiceButton: ImageButton? = null

    /** Spoken turn cues and vibrations (#20); the announcer keeps them to one per maneuver. */
    private lateinit var voice: VoiceAndHaptics
    private val announcer = CueAnnouncer()

    private val loader = Executors.newSingleThreadExecutor()

    /** Name of the saved map on screen, or null for the bundled EH3 map. */
    private var mapName: String? = null

    /** False for a scan with no gold star: its START is a stand-in, so ask where the user is. */
    private var posterStart = true

    /**
     * A bundled building's floor ([EXTRA_BUILDING]): it has no START of its own (the user says
     * where they are), and its other floors are a stair or elevator ride away.
     */
    private var building: Building? = null
    private var floor: BuildingFloor? = null

    /** Every other floor's graph, for rooms there and the best stairs or elevator to them. */
    private var otherFloors: Map<String, FloorGraph> = emptyMap()

    /** Work that needs [otherFloors], held until they load (they come after this floor). */
    private var othersReady = false
    private val afterOthers = mutableListOf<() -> Unit>()

    private fun whenOthersReady(block: () -> Unit) {
        if (othersReady) block() else afterOthers += block
    }

    private var floorPicker: LinearLayout? = null

    /** Walking to another floor: this floor's leg ends at [FloorChange.fromNode]. */
    private var transfer: FloorChange? = null

    /** The place key ("room:4610") on [FloorChange.toFloor] that the walk is for. */
    private var transferTo: String? = null

    /** What [transferTo] is called: "Room 4610", "Elevator". */
    private var transferName: String? = null

    /**
     * The user is on another floor of this building (floor id, place key there): this floor
     * is only being looked at, so a room picked here is routed from where they are.
     */
    private var awayAt: Pair<String, String>? = null

    /** How to change floors: null takes the quickest, else only elevators or only stairs. */
    private var via: ConnectorKind? = null

    /**
     * Scale k for this map, px per step: the EH3 poster's for scans and the bundled EH3 map,
     * the building's own for a building floor.
     */
    private var stepK = Demo.STEP_LENGTH_PX
    private val ticker = Handler(Looper.getMainLooper())
    private val stride = TrackingConfig().nominalStrideMeters
    private val router = AStarRouter()
    private val live by lazy {
        LiveMotionSource(
            this,
            ::onLivePose,
            onHeading = ::onLiveHeading,
            onStats = ::onLiveStats,
            onMoving = ::onLiveMoving,
            traceDir = getExternalFilesDir("sessions")
                ?.takeIf { AppMode.recordsTraces(this) },
            onCandidate = { t, verdict, bob ->
                if (following) logIo.execute { log?.candidate(t, verdict, bob) }
            },
        )
    }
    private val logIo = Executors.newSingleThreadExecutor()
    private var log: SessionLog? = null
    private var logFile: File? = null

    private var graph: FloorGraph? = null

    /** The map as loaded, START at the poster; [graph] is it with START moved to [origin]. */
    private var baseGraph: FloorGraph? = null

    /** Where the user said "I'm here"; null means the poster's START. */
    private var origin: Place? = null
    private var corridors: Map<String, String> = emptyMap()
    private var places: List<Place> = emptyList()
    private var walkPx: Map<String, Double> = emptyMap()
    private var search: PlaceSearch? = null
    private var roomFinder: RoomFinder? = null
    private var labelBoxes: Map<String, LabelBox> = emptyMap()

    private var screen = Screen.BROWSE
    private var place: Place? = null
    private var session: NavigationSession? = null
    private var guide: RouteGuide? = null
    private var walk: DemoWalker? = null
    private var demoScenario = DemoScenario.FOLLOW

    /** Where the walker is along the active route, and whether they left it (#80). */
    private var progress: RouteProgress? = null
    private val rerouteParams = RerouteParams()

    /** A new route is being shown: the banner says "Rerouting…" until it is applied. */
    private var rerouting = false
    private var pendingReroute: Runnable? = null
    private var turnAroundSaid = false

    /** Guide with temi (#temi): chosen on the route preview, run by [TemiGuide]. */
    private var guideWithTemi = false
    private var carry = Carry.HAND
    private var temi: TemiGuide? = null

    /** A temi kiosk this phone paired with by its QR code ([TemiPairing]): temi leads. */
    private lateinit var temiCard: LinearLayout
    private lateinit var temiTitle: TextView
    private lateinit var temiDetail: TextView
    private lateinit var temiActions: LinearLayout
    private var temiRouteShown = false
    private var temiTrip: String? = null
    private val temiListener = object : TemiPairing.Listener {
        override fun onTemi() = renderTemi()
    }
    private lateinit var escortCard: LinearLayout
    private lateinit var escortTitle: TextView
    private lateinit var escortDetail: TextView
    private lateinit var escortAction: TextView
    private var escortShown: EscortState? = null

    /** Demo with temi: the walker stops once halfway, to show temi waiting for them. */
    private var demoPaused = false
    private var demoPauseUntil = 0L
    private var walking = false
    private var liveMode = false

    /** User mode walks for real: no Demo walk, its scenarios or the Demo / Live chip. */
    private val developer by lazy { AppMode.isDeveloper(this) }
    private var following = false
    private var resumeFollowing = false
    private var stats: LiveStats? = null
    private var announcedCalibrationNs: Long? = null
    private var checkpoints = 0
    private var startedAt = 0L
    private var lastPose: PoseEstimate? = null
    private var puckMotion: PuckMotion? = null
    private var liveTrail: Trail? = null
    private var stepsExpanded = false

    /** Live walks only: the four checks after every pose (#18), and what the chip shows. */
    private var monitor: FourCheckConfidenceMonitor? = null
    private var lastConfidence: ConfidenceState? = null
    private var shownLow = false
    private var highStreak = 0

    /** The live map heading, for the sign scan's bearings (#19). */
    private var liveHeadingRad: Double? = null

    /** "Turn around" is on the banner: a turn alone (no step) should clear it. */
    private var facingBackShown = false
    private var lastTurnCheckMs = 0L

    /** The "Find a room sign" camera, while it is open. */
    private var signScan: SignScanView? = null

    private val tick = object : Runnable {
        override fun run() {
            val stream = walk ?: return
            val path = guide?.path ?: return
            if (temiHoldsWalker(path.lengthPx)) {
                ticker.postDelayed(this, Demo.STEP_INTERVAL_MS)
                return
            }
            onPose(stream.step(path))
            val active = guide?.path ?: return
            if (walking && !stream.finished(active)) {
                ticker.postDelayed(this, Demo.STEP_INTERVAL_MS)
            }
        }
    }

    private val hideSnack = Runnable {
        snack.animate().alpha(0f).translationY(dpf(8f)).setDuration(180).withEndAction {
            snack.visibility = View.GONE
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        AppTheme.apply(this)
        super.onCreate(savedInstanceState)
        // A bundled building's floor: known before the layout, which shows its floor picker.
        bindFloor()
        RobotHub.load(this)
        voice = VoiceAndHaptics(this).apply {
            voiceOn = getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean(PREF_VOICE, true)
        }
        WindowCompat.setDecorFitsSystemWindows(window, false)
        @Suppress("DEPRECATION")
        window.statusBarColor = Color.TRANSPARENT
        @Suppress("DEPRECATION")
        window.navigationBarColor = Color.TRANSPARENT
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = !Ui.dark
            isAppearanceLightNavigationBars = !Ui.dark
        }
        setContentView(buildLayout())
        map.zoomInLabel = getString(R.string.in_map_zoom_in)
        map.zoomOutLabel = getString(R.string.in_map_zoom_out)
        map.showAllLabel = getString(R.string.in_map_show_all)
        if (!developer) {
            modeChip.visibility = View.GONE
            // Live from the start, so its sensors settle while the user picks a room.
            toggleMode()
        }
        onBackPressedDispatcher.addCallback(this, backHandler)
        show(Screen.BROWSE)
        loadFloor()
    }

    /** The building and floor this screen shows, from its intent. */
    private fun bindFloor() {
        val id = intent.getStringExtra(EXTRA_BUILDING) ?: return
        val b = building?.takeIf { it.id == id }
            ?: runCatching { BuildingAssets.load(this, id) }.getOrNull() ?: return
        val f = intent.getStringExtra(EXTRA_FLOOR)?.let(b::floor)
            ?: BuildingAssets.lastFloor(this, b)
        building = b
        floor = f
        BuildingAssets.setLastFloor(this, b, f)
        mapName = getString(R.string.building_floor_name, b.name, ordinalFloor(f.level))
        // Bundled floors have no "You are here": the user says where they are.
        posterStart = false
        stepK = f.stepLengthPx
        via = intent.getStringExtra(EXTRA_VIA)?.let { name ->
            ConnectorKind.entries.firstOrNull { it.name == name }
        }
    }

    /** Which floor load is current: a slower one finishing after a newer switch is dropped. */
    private var loadGen = 0

    /** Loads the bound floor's map and places, then restores the user's place or walk. */
    private fun loadFloor() {
        val gen = ++loadGen
        loader.execute {
            if (gen != loadGen) return@execute
            val loaded = runCatching { loadMap(gen) }
            runOnUiThread {
                if (gen != loadGen) return@runOnUiThread
                loaded.onSuccess { (g, image) ->
                    graph = g
                    baseGraph = g
                    corridors = g.corridorIds()
                    if (map.bitmap !== image) map.bitmap = image
                    map.setPuck(g.nodes.getValue(g.startNodeId).position)
                    renderBrowseSheet()
                    updateMapSummary()
                    if (building != null) {
                        // A walk carried over from another floor, or the user's place there,
                        // needs the other floors' graphs: wait for them (a moment, cached).
                        whenOthersReady {
                            if (!continueFromOtherFloor()) restoreBuildingPlace()
                        }
                    } else {
                        restoreOrigin()
                        if (!posterStart && origin == null) pickStartOnMap()
                    }
                    if (intent.getBooleanExtra(EXTRA_JUST_SAVED, false)) {
                        showSnack(getString(R.string.map_saved))
                    }
                }.onFailure { showSnack(getString(R.string.map_failed)) }
            }
        }
    }

    /** Graph, image, every searchable place and its walking distance from START. */
    private fun loadMap(gen: Int): Pair<FloorGraph, android.graphics.Bitmap> {
        val savedId = intent.getStringExtra(EXTRA_MAP_ID)
        var printed = emptyList<LabelBox>()
        val b = building
        val f = floor
        // A bundled floor comes ready from the process-wide cache: switching floors only redraws.
        val ready = if (b != null && f != null) FloorCache.floor(this, b, f) else null
        // Show the floor's map at once; search, distances and taps fill in right after.
        ready?.let { r ->
            runOnUiThread { if (gen == loadGen && map.bitmap !== r.image) map.bitmap = r.image }
        }
        val (g, image) = if (b != null && f != null && ready != null) {
            printed = ready.labels
            // The other floors' graphs (their rooms are searchable from here) come after this
            // floor is on screen, so opening a floor never waits for the others.
            FloorCache.warm(this, b)
            loader.execute {
                val others = b.floors.filter { it.id != f.id }.associate {
                    it.id to FloorCache.graph(this, b, it)
                }
                // Their printed numbers too: a number printed on two rooms lists both.
                val otherPlaces = b.floors.filter { it.id != f.id }.associate {
                    val g = others.getValue(it.id)
                    g to g.places(BuildingAssets.loadLabels(this, b, it))
                }
                runOnUiThread {
                    if (gen != loadGen) return@runOnUiThread
                    placesCache.putAll(otherPlaces)
                    otherFloors = others
                    othersReady = true
                    if (screen == Screen.BROWSE) renderBrowseSheet()
                    afterOthers.toList().also { afterOthers.clear() }.forEach { it() }
                }
            }
            ready.graph to ready.image
        } else {
            val (loaded, image) = if (savedId == null) {
                MapAssets.loadGraph(this) to MapAssets.loadImage(this)
            } else {
                val store = MapAssets.savedMaps(this)
                val saved = store.get(savedId) ?: error("saved map $savedId is gone")
                runOnUiThread {
                    mapName = saved.name
                    posterStart = saved.posterStart
                }
                printed = store.loadLabels(saved).map {
                    LabelBox(
                        it.label,
                        it.left.toDouble(),
                        it.top.toDouble(),
                        it.right.toDouble(),
                        it.bottom.toDouble(),
                    )
                }
                store.loadGraph(saved) to MapAssets.loadImage(saved)
            }
            // Routes, turn cues and tracking follow each corridor's straight line, not its trace.
            loaded.smoothedCorridors() to image
        }
        val all = g.places(printed)
        val distances = ready?.distances ?: distancesFrom(g, all).also { ready?.distances = it }
        // Every door of a number, of each room it is printed on.
        val doors = all.filter { it.kind == PlaceKind.ROOM }.groupBy { it.label!! }
            .mapValues { (_, rooms) ->
                rooms.flatMap { r -> r.nodeIds.map { g.nodes.getValue(it).position } }
            }
        val corridors = g.edges.flatMap { g.edgePoints(it).zipWithNext() }
        val walls = ready?.walls ?: MapRooms.walls(image)
        // A bundled floor ships every room's printed box: it never needs a fresh read.
        val finder = RoomFinder(
            walls,
            if (ready != null) printed else emptyList(),
            doors,
            corridors = corridors,
            // Graph pixels follow the straightened image, so this scales with any map.
            corridorHalfWidthPx = image.width * CORRIDOR_HALF_WIDTH_SHARE,
        )
        runOnUiThread {
            if (gen != loadGen) return@runOnUiThread
            placesCache[g] = all
            places = all
            walkPx = distances
            // Distances from wherever the walk starts now ([walkPx]), so "nearest exit" and
            // result order follow an "I'm here" start, not only the poster.
            val found = PlaceSearch(all) { walkPx[it.key] }
            search = found
            roomFinder = finder
            if (ready != null) labelBoxes = printed.associateBy { it.label }
            val kinds = found.available()
            featureChips.forEach { (kind, view) -> view.visibility = shown(chipFor(kind, kinds)) }
            chips.visibility = shown(screen == Screen.BROWSE && kinds.isNotEmpty())
        }
        if (ready != null) return g to image
        // Where the scan read the room numbers, saved with the map: exact, and no wait. That
        // includes numbers a wall line cuts, which a fresh read here can miss (EH3's 3540).
        // Maps saved without them, or rooms they lack, are read here again (a few seconds;
        // taps work from doors until then).
        loader.execute {
            val missing = doors.keys - printed.map { it.label }.toSet()
            val read = if (missing.isEmpty()) {
                emptyList()
            } else {
                MapRooms.labels(image, doors.keys, doors)
                    .filter { box -> printed.none { it.label == box.label } }
            }
            val boxes = printed + read
            runOnUiThread {
                finder.labels = boxes
                labelBoxes = boxes.associateBy { it.label }
                // A room picked before the numbers were read: move its pin onto its number.
                val picked = place?.let(::boxOf)
                if (screen == Screen.PLACE && picked != null) map.pin = picked.center
            }
        }
        return g to image
    }

    override fun onResume() {
        super.onResume()
        TemiPairing.addListener(temiListener)
        renderTemi()
        if (!liveMode) return
        live.start()
        if (resumeFollowing) {
            resumeFollowing = false
            askFacing(again = true)
        }
    }

    override fun onPause() {
        super.onPause()
        TemiPairing.removeListener(temiListener)
        voice.stop()
        setWalking(false)
        // Sensors stop with the screen, so live tracking re-anchors at START on return.
        resumeFollowing = following
        following = false
        live.stop()
    }

    override fun onDestroy() {
        super.onDestroy()
        voice.shutdown()
        loader.shutdownNow()
        ticker.removeCallbacksAndMessages(null)
        logIo.execute { log?.close() }
        logIo.shutdown()
    }

    @Deprecated("Deprecated in Java")
    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray,
    ) {
        @Suppress("DEPRECATION")
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == CAMERA_PERMISSION) {
            if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
                openSignScan()
            } else {
                showSnack(getString(R.string.sign_scan_camera_needed))
            }
            return
        }
        if (requestCode != STEP_PERMISSION) return
        if (!live.hasStepPermission) showSnack(getString(R.string.using_peaks))
        setLiveMode(true)
    }

    // ---- Screens ----

    private val backHandler = object : OnBackPressedCallback(true) {
        override fun handleOnBackPressed() {
            if (signScan != null) return closeSignScan()
            when (screen) {
                Screen.BROWSE -> finish()
                Screen.SEARCH, Screen.PLACE, Screen.ARRIVED -> clearPlace()
                Screen.PREVIEW -> openPlace(place ?: return clearPlace())
                Screen.FACING, Screen.NAVIGATE -> stopNavigation()
                Screen.CHECKPOINT -> endCheckpoint()
            }
        }
    }

    /** Shows the chrome for [next]; the sheet content is set by each screen's render call. */
    private fun show(next: Screen) {
        val previous = screen
        screen = next
        val navLike = next == Screen.NAVIGATE || next == Screen.CHECKPOINT || next == Screen.ARRIVED
        searchBar.visibility = shown(next == Screen.BROWSE || next == Screen.PLACE)
        val open = place.takeIf { next == Screen.PLACE }
        if (open != null) {
            searchLabel.text = placeTitle(open)
            searchLabel.setTextColor(Ui.INK)
        } else {
            searchLabel.setText(R.string.in_search_hint)
            searchLabel.setTextColor(Ui.INK_SECONDARY)
        }
        chips.visibility = shown(
            next == Screen.BROWSE && featureChips.values.any { it.visibility == View.VISIBLE },
        )
        routeCard.visibility = shown(next == Screen.PREVIEW)
        // The floor picker: while browsing a building, not mid-walk.
        floorPicker?.visibility = shown(
            building != null && (next == Screen.BROWSE || next == Screen.PLACE),
        )
        hintCard.visibility = shown(next == Screen.FACING || next == Screen.CHECKPOINT)
        locate.visibility = shown(!navLike && next != Screen.FACING)
        if (!navLike || next == Screen.CHECKPOINT) recenter.visibility = View.GONE
        setBannerVisible(next == Screen.NAVIGATE || next == Screen.ARRIVED)
        confidenceChip.visibility = shown(next == Screen.NAVIGATE && monitor != null)
        escortCard.visibility = shown(next == Screen.NAVIGATE && temi != null)
        if (::temiCard.isInitialized) renderTemi()
        // Every way into navigation starts in the heading-up view.
        if (next == Screen.NAVIGATE) compass.contentDescription = getString(R.string.in_compass)
        if (next == Screen.SEARCH) {
            openSearchPanel()
        } else if (previous == Screen.SEARCH) {
            closeSearchPanel()
        }
        map.navigating = next == Screen.NAVIGATE || next == Screen.CHECKPOINT
        // Like a maps app: tap a room to select it. Checkpoints install their own handler.
        if (next == Screen.BROWSE || next == Screen.PLACE) {
            map.onMapTap = ::pickRoomAt
        } else if (next != Screen.CHECKPOINT) {
            map.onMapTap = null
        }
        modeChip.text = getString(modeChipText(liveMode))
        updateMapSummary()
    }

    /**
     * What TalkBack reads on the map: which floor, what is pinned, and that rooms are found
     * with the search bar (the poster picture can't be explored by touch).
     */
    private fun updateMapSummary() {
        val where = mapName ?: getString(R.string.in_building)
        val pinned = place?.let { placeTitle(it) }
        map.spokenSummary = if (pinned != null) {
            getString(R.string.in_map_summary_pinned, where, pinned)
        } else {
            getString(R.string.in_map_summary, where)
        }
    }

    private fun setBannerVisible(visible: Boolean) {
        if (visible == (banner.visibility == View.VISIBLE)) return
        if (visible) {
            banner.visibility = View.VISIBLE
            banner.alpha = 0f
            banner.translationY = -dpf(24f)
            banner.animate().alpha(1f).translationY(0f).setDuration(260)
                .setInterpolator(android.view.animation.DecelerateInterpolator()).start()
        } else {
            banner.animate().cancel()
            banner.visibility = View.GONE
        }
    }

    /** Replaces the sheet content with a short rise-and-fade, so state changes read as one move. */
    private fun setSheet(vararg views: View) {
        sheet.removeAllViews()
        sheet.addView(handle())
        for (v in views) sheet.addView(v)
        // Each sheet brings its own rows; their cards' shadows must not be cut either.
        letShadowsShow(sheet)
        sheet.alpha = 0f
        sheet.translationY = dpf(16f)
        sheet.animate().alpha(1f).translationY(0f).setDuration(220)
            .setInterpolator(android.view.animation.DecelerateInterpolator()).start()
    }

    private fun renderBrowseSheet() {
        etaText = null
        foundButton = null
        val here = origin
        val title = text(Ui.HEADING, bold = true).apply {
            text = mapName ?: getString(R.string.in_building)
            markHeading()
        }
        // Many people don't know a floor plan can be tapped: say so, as maps apps do.
        val hint = text(Ui.CAPTION, Ui.INK_SECONDARY).apply {
            setText(R.string.in_browse_hint)
            setStartIcon(R.drawable.ic_place, Ui.INK_SECONDARY)
            compoundDrawablePadding = dp(6)
        }
        // Developer mode on a building floor: one-tap demo walks on this floor.
        val demos = demoWalkRow()
        if (here == null) {
            setSheet(
                title,
                text(Ui.CAPTION, Ui.INK_SECONDARY).apply {
                    val line = when {
                        building != null -> R.string.in_building_pick_start
                        mapName == null -> R.string.in_floor_line
                        posterStart -> R.string.in_at_start
                        else -> R.string.in_no_poster_start
                    }
                    text = awayLine() ?: getString(line)
                    setStartIcon(R.drawable.ic_my_location, IndoorMapView.PUCK_BLUE)
                    compoundDrawablePadding = dp(6)
                }.withMargins(top = 4),
                hint.withMargins(top = 6, bottom = 8),
                *listOfNotNull(demos).toTypedArray(),
            )
            return
        }
        val reset = styledButton(
            ButtonStyle.SECONDARY,
            getString(R.string.in_origin_poster),
            R.drawable.ic_my_location,
        ).apply { setOnClickListener { setOrigin(null) } }
        setSheet(
            title,
            text(Ui.CAPTION, Ui.INK_SECONDARY).apply {
                text = getString(R.string.in_origin_line, placeTitle(here))
                setStartIcon(R.drawable.ic_my_location, IndoorMapView.PUCK_BLUE)
                compoundDrawablePadding = dp(6)
            }.withMargins(top = 4),
            hint.withMargins(top = 6, bottom = if (posterStart) 0 else 8),
            // A scan with no star has no poster START to go back to.
            *listOfNotNull(
                reset.takeIf { posterStart }?.withMargins(top = 12, bottom = 4),
                demos,
            ).toTypedArray(),
        )
    }

    private fun clearPlace(moveCamera: Boolean = true) {
        pickingStart = false
        transfer = null
        transferTo = null
        stopNavigation(toBrowse = false)
        place = null
        map.pin = null
        map.pinLabel = null
        map.choicePins = emptyList()
        map.highlight = null
        map.highlightBox = null
        map.route = emptyList()
        show(Screen.BROWSE)
        renderBrowseSheet()
        if (moveCamera) graph?.let { map.focus(it.nodes.getValue(it.startNodeId).position) }
    }

    /** Walking distance in px from [g]'s START to each of [all], where there is a route. */
    private fun distancesFrom(g: FloorGraph, all: List<Place>): Map<String, Double> =
        g.walkingDistances(g.startNodeId, all)

    /** Places of another floor's graph, worked out once per graph (they never change). */
    private val placesCache = java.util.IdentityHashMap<FloorGraph, List<Place>>()

    private fun placesOf(g: FloorGraph): List<Place> = placesCache.getOrPut(g) { g.places() }

    /**
     * "I'm here" at [p], or back to the poster's START for null. Like choosing a starting
     * point in Google Maps: the blue dot moves there, and distances, routes and the facing
     * step all start from it until the user changes it again.
     */
    private fun setOrigin(p: Place?) {
        if (baseGraph == null) return
        stopNavigation(toBrowse = false)
        applyOrigin(p)
        clearPlace(moveCamera = true)
        showSnack(
            if (p == null) {
                getString(R.string.in_origin_reset)
            } else {
                getString(R.string.in_origin_set, placeTitle(p))
            },
        )
    }

    /**
     * Starts walks from [p] (null: the poster) without touching the screen: the graph, the
     * distances, the From line, the shortcuts and the dot. Remembered for this map, so the
     * next time it opens the walk starts where the last one ended or the user said they are.
     */
    private fun applyOrigin(p: Place?) {
        val base = baseGraph ?: return
        origin = p
        val g = if (p == null) base else base.startingAt(originNode(p))
        graph = g
        walkPx = distancesFrom(g, places)
        routeFrom.text = p?.let { placeTitle(it) } ?: getString(R.string.in_your_location)
        // A shortcut is offered only where one is reachable from the new start.
        val kinds = search?.available().orEmpty()
        featureChips.forEach { (kind, view) -> view.visibility = shown(chipFor(kind, kinds)) }
        map.setPuck(g.nodes.getValue(g.startNodeId).position, durationMs = 500)
        prefs.edit().apply {
            if (p == null) remove(originKey()) else putString(originKey(), p.key)
        }.apply()
        // In a building, where the user is holds across floors: now on this one.
        val b = building
        val f = floor
        if (b != null && f != null && p != null) {
            BuildingAssets.setHere(this, b, f, p.key)
            awayAt = null
        }
    }

    /**
     * Opening a building floor: where the user is, if they said on this floor; on another
     * floor, this one is only looked at (no dot) and picks route from there; never said, ask.
     * Then a place picked on another floor and handed here ([EXTRA_GOTO]) is routed to.
     */
    private fun restoreBuildingPlace() {
        val b = building ?: return
        val f = floor ?: return
        val here = BuildingAssets.here(this, b)
        // Nothing said yet: the posters' "You Are Here" is the main elevators, so start there.
        val lift = graph?.startNodeId?.let { id ->
            places.firstOrNull { it.kind == PlaceKind.ELEVATOR && id in it.nodeIds }
        }
        when {
            here == null && lift != null -> {
                applyOrigin(lift)
                BuildingAssets.setHere(this, b, f, lift.key)
                renderBrowseSheet()
                map.focus(lift.position)
            }
            here == null -> pickStartOnMap()
            here.first == f.id -> {
                val p = places.firstOrNull { it.key == here.second }
                if (p == null) {
                    pickStartOnMap()
                } else {
                    applyOrigin(p)
                    renderBrowseSheet()
                    map.focus(p.position)
                }
            }
            else -> {
                awayAt = here
                map.setPuck(null)
                renderBrowseSheet()
            }
        }
        val gotoFloor = intent.getStringExtra(EXTRA_GOTO_FLOOR)?.let(b::floor) ?: return
        val key = intent.getStringExtra(EXTRA_GOTO) ?: return
        if (gotoFloor.id == f.id) {
            // A place on this floor: pinned here, with the walk from wherever the user is.
            if (origin == null && awayAt == null) return
            val p = places.firstOrNull { it.key == key } ?: return
            openPlace(p)
            map.focus(boxOf(p)?.center ?: p.position)
            return
        }
        if (origin == null) return
        openOtherFloor(gotoFloor, key)
        val leg = place ?: return
        if (transfer == null) return
        if (intent.getBooleanExtra(EXTRA_GOTO_START, false)) {
            if (plan(leg)) beginNavigation()
        } else {
            preview(leg)
        }
    }

    /** Opening the map again: start where the user last was, if that place still exists. */
    private fun restoreOrigin() {
        val key = prefs.getString(originKey(), null) ?: return
        val p = places.firstOrNull { it.key == key } ?: return
        applyOrigin(p)
        renderBrowseSheet()
        map.focus(p.position)
    }

    private val prefs by lazy { getSharedPreferences(PREFS, MODE_PRIVATE) }

    /** Remembered start, per map: the bundled map and each saved one keep their own. */
    private fun originKey() = PREF_ORIGIN + (
        floor?.let { "building:${building?.id}:${it.id}" }
            ?: intent.getStringExtra(EXTRA_MAP_ID)
            ?: "bundled"
        )

    /**
     * The Start point shortcut: where walks start now, the poster, or a room picked on the
     * map, like choosing "Your location" in a directions panel.
     */
    private fun openStartChooser() {
        stopNavigation(toBrowse = false)
        place = null
        map.pin = null
        map.route = emptyList()
        show(Screen.PLACE)
        fun row(iconId: Int, title: String, detail: String, chosen: Boolean, onTap: () -> Unit) =
            LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(64)
                background = pressable(rounded(Color.TRANSPARENT, radiusDp = 12))
                isClickable = true
                setOnClickListener { onTap() }
                addView(
                    iconBubble(iconId, Ui.ACCENT, Ui.ACCENT_SOFT),
                    LinearLayout.LayoutParams(dp(40), dp(40)),
                )
                addView(
                    LinearLayout(context).apply {
                        orientation = LinearLayout.VERTICAL
                        addView(text(Ui.BODY, bold = chosen).apply { text = title })
                        addView(text(Ui.CAPTION, Ui.INK_SECONDARY).apply { text = detail })
                    },
                    LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = dp(16) },
                )
                if (chosen) {
                    addView(
                        ImageView(context).apply {
                            setImageDrawable(icon(R.drawable.ic_check, Ui.ACCENT))
                        },
                        LinearLayout.LayoutParams(dp(24), dp(24)),
                    )
                }
            }
        val here = origin
        val rows = buildList {
            if (posterStart) {
                add(
                    row(
                        R.drawable.ic_flag,
                        getString(R.string.in_start_poster),
                        getString(R.string.in_start_poster_detail),
                        chosen = here == null,
                    ) { setOrigin(null) },
                )
            }
            if (here != null) {
                add(
                    row(
                        R.drawable.ic_my_location,
                        placeTitle(here),
                        getString(R.string.in_start_current_detail),
                        chosen = true,
                    ) { clearPlace(moveCamera = true) },
                )
            }
            add(
                row(
                    R.drawable.ic_place,
                    getString(R.string.in_start_pick),
                    getString(R.string.in_start_pick_detail),
                    chosen = false,
                ) { pickStartOnMap() },
            )
        }
        setSheet(
            text(Ui.HEADING, bold = true).apply {
                setText(R.string.in_start_title)
                markHeading()
            },
            *rows.map { it.withMargins(top = 8) }.toTypedArray(),
        )
    }

    /** The next room tapped on the map becomes the start. */
    private fun pickStartOnMap() {
        pickingStart = true
        val cancel = styledButton(ButtonStyle.SECONDARY, getString(R.string.in_cancel)).apply {
            setOnClickListener {
                pickingStart = false
                clearPlace(moveCamera = false)
            }
        }
        setSheet(
            text(Ui.HEADING, bold = true).apply {
                setText(R.string.in_start_pick_title)
                markHeading()
            },
            text(Ui.BODY, Ui.INK_SECONDARY).apply { setText(R.string.in_start_pick_body) }
                .withMargins(top = 4),
            cancel.withMargins(top = 16, bottom = 4),
        )
        map.showAll()
    }

    /**
     * Where someone at [p] stands to start a walk: the corridor in front of it. For a room, its
     * door nearest where its number is printed; for stairs, an elevator or a restroom, its node.
     * Either way stepped back along its short link to the corridor ([corridorAtDoor]), so the
     * first instruction is a turn in the corridor, not "walk out of the stairwell".
     */
    private fun originNode(p: Place): String {
        val g = baseGraph ?: return p.nodeIds.first()
        val printed = boxOf(p)?.center
        val node = if (printed == null) {
            p.nodeIds.first()
        } else {
            p.nodeIds.minBy { g.nodes.getValue(it).position.distanceTo(printed) }
        }
        val shaft = p.kind == PlaceKind.STAIRS || p.kind == PlaceKind.ELEVATOR
        return g.corridorAtDoor(node, if (shaft) MAX_SHAFT_LINK_PX else MAX_WALKWAY_PX)
    }

    // ---- Building floors ----

    /**
     * Opened from another floor's stairs or elevator ([EXTRA_FROM_NODE]): the walk starts where
     * the user stepped out, and the room they are heading to ([EXTRA_TO]) is already routed.
     * False when this floor was opened any other way.
     */
    private fun continueFromOtherFloor(): Boolean {
        val node = intent.getStringExtra(EXTRA_FROM_NODE) ?: return false
        val at = places.firstOrNull { node in it.nodeIds } ?: return false
        applyOrigin(at)
        renderBrowseSheet()
        val f = floor ?: return true
        val to = intent.getStringExtra(
            EXTRA_TO
        )?.let { key -> places.firstOrNull { it.key == key } }
        if (to == null) {
            showSnack(getString(R.string.in_floor_arrived, ordinalFloor(f.level)))
            map.focus(at.position)
            return true
        }
        openPlace(to)
        showSnack(getString(R.string.in_floor_continue, ordinalFloor(f.level), placeTitle(to)))
        // Mid-trip: one navigation across floors, so it carries straight on in the same mode.
        // Live asks which way the user faces first: stepping out of an elevator or stairwell,
        // nothing on the phone says which way they turned.
        if (intent.getBooleanExtra(EXTRA_CONTINUE, false)) {
            val live = intent.getBooleanExtra(EXTRA_LIVE, liveMode)
            if (live != liveMode) toggleMode()
            if (plan(to)) beginNavigation()
        }
        return true
    }

    /**
     * The floor button: the floor on screen, which opens to every floor of the building, top
     * floor first, as in a lift. Picking one shows that floor.
     */
    private fun buildFloorPicker(b: Building): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        minimumWidth = dp(FLOOR_PICKER_DP)
        background = rounded(Ui.SURFACE, radiusDp = 24)
        elevation = dpf(4f)
        visibility = View.GONE
        contentDescription = getString(R.string.in_floor_picker)
        floorPicker = this
        renderFloorPicker(b)
    }

    private fun renderFloorPicker(b: Building = checkNotNull(building)) {
        val picker = floorPicker ?: return
        val current = floor ?: return
        picker.removeAllViews()
        fun cell(text: String, selected: Boolean, description: String, onTap: () -> Unit) =
            text(Ui.BODY, if (selected) Ui.ON_ACCENT else Ui.INK, bold = true).apply {
                this.text = text
                gravity = Gravity.CENTER
                contentDescription = description
                background = pressable(
                    touchInset(
                        rounded(if (selected) Ui.ACCENT else Color.TRANSPARENT, radiusDp = 20),
                        horizontal = true,
                    ),
                )
                isSelected = selected
                setOnClickListener { onTap() }
            }
        // Closed, only the floor on screen shows (filled, with a chevron): the map stays clear.
        // Tapping it opens every floor, top floor first as in a lift; picking one, tapping the
        // open floor again or tapping the map closes it.
        picker.addView(
            text(Ui.CAPTION, Ui.INK_SECONDARY, bold = true).apply {
                text = getString(R.string.in_floor_picker)
                gravity = Gravity.CENTER
                // One line at any font size: the column widens rather than breaking the word.
                maxLines = 1
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            },
            LinearLayout.LayoutParams(WRAP, WRAP).apply {
                topMargin = dp(6)
                marginStart = dp(6)
                marginEnd = dp(6)
            },
        )
        val shown = if (floorsOpen) b.floorsByLevel.asReversed() else listOf(current)
        for (f in shown) {
            val here = f.id == current.id
            picker.addView(
                cell(
                    floorShort(f),
                    selected = here,
                    description = if (here && !floorsOpen) {
                        getString(R.string.in_floor_picker_current, ordinalFloor(f.level))
                    } else {
                        ordinalFloor(f.level)
                    },
                ) {
                    if (here) {
                        setFloorsOpen(!floorsOpen)
                    } else {
                        setFloorsOpen(false)
                        switchFloor(f)
                    }
                },
                LinearLayout.LayoutParams(dp(Ui.TOUCH_DP), dp(Ui.TOUCH_DP)),
            )
        }
        // The chevron says the list opens (down) or closes (up); tapping it does the same.
        picker.addView(
            ImageView(this).apply {
                setImageDrawable(icon(R.drawable.ic_expand, Ui.INK_SECONDARY, 20))
                rotation = if (floorsOpen) 180f else 0f
                scaleType = ImageView.ScaleType.CENTER
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                setOnClickListener { setFloorsOpen(!floorsOpen) }
            },
            LinearLayout.LayoutParams(dp(Ui.TOUCH_DP), dp(28)),
        )
        picker.setPadding(0, 0, 0, dp(2))
    }

    /** Whether the floor picker lists every floor, or only the one on screen. */
    private var floorsOpen = false

    private fun setFloorsOpen(open: Boolean) {
        if (open == floorsOpen) return
        floorsOpen = open
        val picker = floorPicker ?: return
        android.transition.TransitionManager.beginDelayedTransition(
            picker.parent as? android.view.ViewGroup ?: picker,
            android.transition.AutoTransition().setDuration(180),
        )
        renderFloorPicker()
    }

    /** "3", "B": a floor in the picker. */
    private fun floorShort(f: BuildingFloor) =
        if (f.level == 0) getString(R.string.floor_basement_short) else f.id

    /** Shows floor [f] (the picker): the start there is wherever the user last was on it. */
    private fun switchFloor(f: BuildingFloor) {
        if (f.id == floor?.id) return
        goToFloor(f.id, fromNode = null, to = null)
    }

    /** Reopens this screen on [floorId], continuing a walk when [fromNode] / [to] are given. */
    private fun goToFloor(
        floorId: String,
        fromNode: String?,
        to: String?,
        goto: Pair<String, String>? = null,
        gotoStart: Boolean = false,
        continueWalk: Boolean = false,
        heading: Double? = null,
    ) {
        val b = building ?: return
        stopNavigation(toBrowse = false)
        // A floor whose poster hangs turned around: the walking direction turns with it.
        val here = floor
        val there = b.floor(floorId)
        val carried = if (heading != null && here != null && there != null) {
            here.bearingOn(there, heading)
        } else {
            heading
        }
        val next = openBuilding(
            this,
            b.id,
            floorId,
            fromNode,
            to,
            via,
            goto,
            gotoStart,
            continueWalk,
            liveMode,
            carried,
        )
        openFloorHere(next)
    }

    /**
     * Shows another floor on this screen (no new screen): the floor's picture swaps at once
     * from the cache, the camera stays (every floor shares one frame), and its places, the
     * user's spot and any walk carried over load right after.
     */
    private fun openFloorHere(next: Intent) {
        setIntent(next)
        // Everything that belonged to the floor being left.
        pickingStart = false
        transfer = null
        transferTo = null
        transferName = null
        awayAt = null
        origin = null
        place = null
        graph = null
        baseGraph = null
        places = emptyList()
        walkPx = emptyMap()
        search = null
        roomFinder = null
        labelBoxes = emptyMap()
        otherFloors = emptyMap()
        othersReady = false
        afterOthers.clear()
        map.pin = null
        map.pinLabel = null
        map.choicePins = emptyList()
        choicePlaces = emptyList()
        map.highlight = null
        map.highlightBox = null
        map.route = emptyList()
        map.setPuck(null)
        clearRoomTint()
        bindFloor()
        val b = building
        val f = floor
        if (b != null && f != null) FloorCache.peek(b, f)?.let { map.bitmap = it.image }
        renderFloorPicker()
        show(Screen.BROWSE)
        renderBrowseSheet()
        loadFloor()
    }

    /** Rooms on the building's other floors that match [query]; none for a blank query. */
    private fun otherFloorRooms(query: String): List<Pair<BuildingFloor, Place>> {
        val b = building ?: return emptyList()
        val q = PlaceSearch.normalizeQuery(query)
        if (q.isEmpty() || q.none(Char::isDigit)) return emptyList()
        return otherFloors.flatMap { (id, g) ->
            val f = b.floor(id) ?: return@flatMap emptyList()
            placesOf(g).filter { it.label?.contains(q) == true }.map { f to it }
        }.sortedWith(
            compareBy({ !it.second.label!!.startsWith(q) }, { it.second.label }, { it.second.key }),
        ).take(OTHER_FLOOR_HITS)
    }

    private fun addOtherFloorRows(rooms: List<Pair<BuildingFloor, Place>>) {
        if (rooms.isEmpty()) return
        results.addView(sectionLabel(R.string.in_other_floors))
        for ((f, p) in rooms) {
            val title = getString(R.string.in_room_title, p.label)
            // A number printed on two rooms there: which one, by the room beside it.
            val beside = otherFloors[f.id]?.let(::placesOf)?.neighbourOf(p)?.takeIf { p.shared }
            val detail = beside?.let { getString(R.string.in_near_room, ordinalFloor(f.level), it) }
                ?: ordinalFloor(f.level)
            results.addView(
                LinearLayout(this).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    minimumHeight = dp(64)
                    setPadding(dp(16), dp(8), dp(16), dp(8))
                    background = pressable(rounded(Color.TRANSPARENT, radiusDp = 0))
                    isClickable = true
                    contentDescription = "$title, $detail"
                    setOnClickListener {
                        show(Screen.BROWSE)
                        pickOnFloor(f, p.key)
                    }
                    addView(iconBubble(R.drawable.ic_layers, Ui.INK_SECONDARY, Ui.SURFACE_RAISED))
                    addView(
                        LinearLayout(context).apply {
                            orientation = LinearLayout.VERTICAL
                            addView(text(Ui.BODY).apply { text = title })
                            addView(text(Ui.CAPTION, Ui.INK_SECONDARY).apply { text = detail })
                        },
                        LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = dp(16) },
                    )
                },
            )
        }
    }

    /** "You're at Room 1209, 1st floor. …" while this floor is only being looked at. */
    private fun awayLine(): String? {
        val (floorId, key) = awayAt ?: return null
        val f = building?.floor(floorId) ?: return null
        val p = otherFloors[floorId]?.let(::placesOf)?.firstOrNull { it.key == key } ?: return null
        return getString(R.string.in_away_line, placeTitle(p), ordinalFloor(f.level))
    }

    /**
     * A place picked on floor [f] (another floor than this one), from search: [f] opens with
     * the place pinned where it is, and its card gives the walk from where the user is
     * ([openFromAway]). Directions and Start then open the user's floor for the first leg.
     */
    private fun pickOnFloor(f: BuildingFloor, key: String) {
        goToFloor(f.id, fromNode = null, to = null, goto = f.id to key)
    }

    /**
     * A place on this floor while the user is on another ([awayAt]): its card, with the walk
     * from where they are (their floor's stairs or elevator, chosen as for any floor change).
     * Directions and Start open the user's floor with this place as the destination.
     */
    private fun openFromAway(p: Place) {
        if (!othersReady) return whenOthersReady { openFromAway(p) }
        val b = building ?: return
        val here = floor ?: return
        val (awayFloorId, awayKey) = awayAt ?: return
        val awayFloor = b.floor(awayFloorId) ?: return
        val from = otherFloors[awayFloorId] ?: return
        val fromPlace = placesOf(from).firstOrNull { it.key == awayKey } ?: return
        stopNavigation(toBrowse = false)
        transfer = null
        transferTo = null
        place = p
        map.choicePins = emptyList()
        map.route = emptyList()
        clearRoomTint()
        val at = boxOf(p)?.center ?: p.position
        map.pin = at
        map.pinLabel = p.label ?: placeTitle(p)
        show(Screen.PLACE)
        val target = targetOf(p)
        val g = graph ?: return
        val change = FloorPlanner(b, router).plan(
            awayFloorId,
            from,
            fromPlace.nodeIds.first(),
            here.id,
            g,
            target,
            via,
        )
        val summary = text(Ui.BODY, Ui.INK_SECONDARY).apply {
            text = change?.let {
                getString(
                    R.string.in_walk_summary_away,
                    NavMath.walkingMinutes(it.totalMeters),
                    NavMath.roundedMeters(it.walkingMeters()),
                )
            } ?: getString(R.string.in_unreachable)
            setCompoundDrawablesRelative(
                icon(R.drawable.ic_walk, Ui.INK_SECONDARY, 20),
                null,
                null,
                null,
            )
            compoundDrawablePadding = dp(8)
        }
        val viaLine = change?.let { c ->
            text(Ui.BODY).apply {
                text = getString(
                    R.string.in_away_from,
                    placeTitle(fromPlace),
                    transferAction(c, awayFloor, here).replaceFirstChar { it.lowercase() },
                )
                setStartIcon(connectorIcon(c.connector), Ui.ACCENT)
                compoundDrawablePadding = dp(8)
            }
        }
        fun goHome(start: Boolean) = goToFloor(
            awayFloorId,
            fromNode = null,
            to = null,
            goto = here.id to p.key,
            gotoStart = start,
        )
        val directions = styledButton(
            ButtonStyle.PRIMARY,
            getString(R.string.in_directions),
            R.drawable.ic_directions,
        ).apply {
            isEnabled = change != null
            setOnClickListener { goHome(start = false) }
        }
        val start = styledButton(
            ButtonStyle.SECONDARY,
            getString(R.string.in_start),
            R.drawable.ic_navigation,
        ).apply {
            isEnabled = change != null
            setOnClickListener { goHome(start = true) }
        }
        val choice = viaChoice { openFromAway(p) }
        val imHere = styledButton(
            ButtonStyle.TONAL,
            getString(R.string.in_im_here),
            R.drawable.ic_my_location,
        ).apply {
            contentDescription = getString(R.string.in_im_here_description, placeTitle(p))
            setOnClickListener { setOrigin(p) }
        }
        setSheet(
            text(Ui.TITLE, bold = true).apply {
                text = placeTitle(p)
                markHeading()
            },
            text(Ui.CAPTION, Ui.INK_SECONDARY).apply { text = placeKind(p) }.withMargins(top = 2),
            summary.withMargins(top = 12),
            *listOfNotNull(viaLine?.withMargins(top = 8)).toTypedArray(),
            choice.withMargins(top = 12),
            LinearLayout(this).apply {
                addView(directions, LinearLayout.LayoutParams(0, WRAP, 1f))
                addView(
                    start,
                    LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = dp(12) },
                )
            }.withMargins(top = 16),
            imHere.withMargins(top = 8, bottom = 4),
        )
    }

    /**
     * How to change floors, as a directions panel picks a mode: Fastest (whichever is
     * quickest), Elevator (step-free) or Stairs. [onChange] redraws the card with the new route.
     */
    private fun viaChoice(onChange: () -> Unit): View = HorizontalScrollView(this).apply {
        isHorizontalScrollBarEnabled = false
        addView(
            LinearLayout(context).apply {
                listOf(
                    null to R.string.in_via_fastest,
                    ConnectorKind.ELEVATOR to R.string.in_via_elevator,
                    ConnectorKind.STAIRS to R.string.in_via_stairs,
                ).forEachIndexed { i, (kind, label) ->
                    addView(
                        modeToggle(label, via == kind) {
                            if (via != kind) {
                                via = kind
                                onChange()
                            }
                        }.apply {
                            kind?.let {
                                setStartIcon(
                                    connectorIconFor(it),
                                    if (via == kind) Ui.ACCENT else Ui.INK_SECONDARY,
                                )
                                compoundDrawablePadding = dp(6)
                            }
                        },
                        LinearLayout.LayoutParams(WRAP, WRAP).apply {
                            if (i > 0) marginStart = dp(8)
                        },
                    )
                }
            },
        )
    }

    /**
     * The place [key] ("room:4610", "stairs:S9") on floor [f], seen from where the user is on
     * this floor: the stairs or elevator to take there (least walking, or elevators only when
     * stairs are to be avoided), how far in all, and Directions / Start for this floor's leg.
     * The pin goes on the stairs or elevator, where this floor's walk ends.
     */
    private fun openOtherFloor(f: BuildingFloor, key: String) {
        if (!othersReady) return whenOthersReady { openOtherFloor(f, key) }
        val b = building ?: return
        val here = floor ?: return
        val g = graph ?: return
        val there = otherFloors[f.id] ?: return
        val dest = placesOf(there).firstOrNull { it.key == key } ?: return
        stopNavigation(toBrowse = false)
        val target = targetOf(dest)
        val change = FloorPlanner(b, router).plan(
            here.id,
            g,
            g.startNodeId,
            f.id,
            there,
            target,
            via,
        )
        val connectorPlace = change?.let { c -> places.firstOrNull { c.fromNode in it.nodeIds } }
        val name = placeTitle(dest)
        place = connectorPlace
        transfer = change.takeIf { connectorPlace != null }
        transferTo = key
        transferName = name
        map.choicePins = emptyList()
        map.route = emptyList()
        clearRoomTint()
        map.pin = connectorPlace?.position
        map.pinLabel = connectorPlace?.let { placeTitle(it) }
        show(Screen.PLACE)
        searchLabel.text = name
        connectorPlace?.let { map.focus(it.position) }
        val summary = text(Ui.BODY, Ui.INK_SECONDARY).apply {
            text = change?.let {
                // Time counts the ride or climb too; the distance is walking only.
                getString(
                    R.string.in_walk_summary,
                    NavMath.walkingMinutes(it.totalMeters),
                    NavMath.roundedMeters(it.walkingMeters()),
                )
            } ?: getString(R.string.in_unreachable)
            setCompoundDrawablesRelative(
                icon(R.drawable.ic_walk, Ui.INK_SECONDARY, 20),
                null,
                null,
                null
            )
            compoundDrawablePadding = dp(8)
        }
        val directions = styledButton(
            ButtonStyle.PRIMARY,
            getString(R.string.in_directions),
            R.drawable.ic_directions,
        ).apply {
            isEnabled = connectorPlace != null
            setOnClickListener { connectorPlace?.let(::preview) }
        }
        val start = styledButton(
            ButtonStyle.SECONDARY,
            getString(R.string.in_start),
            R.drawable.ic_navigation,
        ).apply {
            isEnabled = connectorPlace != null
            setOnClickListener {
                if (connectorPlace != null && plan(connectorPlace)) beginNavigation()
            }
        }
        val choice = viaChoice { openOtherFloor(f, key) }
        // The user may be standing at this room already: say so, and that floor opens with
        // the walk starting there (as "I'm here" does for a room on this floor).
        val imHere = styledButton(
            ButtonStyle.TONAL,
            getString(R.string.in_im_here),
            R.drawable.ic_my_location,
        ).apply {
            contentDescription = getString(R.string.in_im_here_description, name)
            setOnClickListener {
                BuildingAssets.setHere(this@IndoorNavActivity, b, f, key)
                goToFloor(f.id, fromNode = null, to = null)
            }
        }
        setSheet(
            text(Ui.TITLE, bold = true).apply {
                text = name
                markHeading()
            },
            text(Ui.CAPTION, Ui.INK_SECONDARY).apply {
                text = getString(R.string.building_floor_name, b.name, ordinalFloor(f.level))
            }.withMargins(top = 2),
            summary.withMargins(top = 12),
            *listOfNotNull(transferLine()?.withMargins(top = 8)).toTypedArray(),
            choice.withMargins(top = 12),
            LinearLayout(this).apply {
                addView(directions, LinearLayout.LayoutParams(0, WRAP, 1f))
                addView(
                    start,
                    LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = dp(12) }
                )
            }.withMargins(top = 16),
            imHere.withMargins(top = 8, bottom = 4),
        )
    }

    /** The route card's destination for a walk to another floor: "Room 4610 · 4th floor". */
    private fun transferTitle(): String? {
        val change = transfer ?: return null
        val to = transferName ?: return null
        val f = building?.floor(change.toFloor) ?: return null
        return getString(R.string.in_transfer_title, to, ordinalFloor(f.level))
    }

    /** "Take the stairs up to the 4th floor, then 25 m to Room 4610", with its icon. */
    private fun transferLine(): View? {
        val change = transfer ?: return null
        val f = building?.floor(change.toFloor) ?: return null
        val here = floor ?: return null
        val to = transferName ?: return null
        return text(Ui.BODY).apply {
            val action = transferAction(change, here, f)
            // Going to the stairs or elevator itself: nothing to walk after it.
            text = if (change.walkAfterMeters < 1.0) {
                action
            } else {
                getString(
                    R.string.in_transfer_line,
                    action,
                    NavMath.roundedMeters(change.walkAfterMeters),
                    to,
                )
            }
            setStartIcon(connectorIcon(change.connector), Ui.ACCENT)
            compoundDrawablePadding = dp(8)
        }
    }

    /** "Take the elevator to the 4th floor" / "Take the stairs down to the 1st floor". */
    private fun transferAction(change: FloorChange, from: BuildingFloor, to: BuildingFloor) =
        if (change.connector.kind == ConnectorKind.ELEVATOR) {
            getString(R.string.in_take_elevator, ordinalFloor(to.level))
        } else {
            getString(
                if (to.level > from.level) {
                    R.string.in_take_stairs_up
                } else {
                    R.string.in_take_stairs_down
                },
                ordinalFloor(to.level),
            )
        }

    /** [transferAction] for the trip under way, or null on a trip that stays on this floor. */
    private fun transferActionNow(): String? {
        val change = transfer ?: return null
        val here = floor ?: return null
        val to = building?.floor(change.toFloor) ?: return null
        return transferAction(change, here, to)
    }

    /**
     * On a trip on to another floor, this floor's last cue is the stairs or elevator, not the
     * end of the trip: "In 10 steps, you'll reach the elevator to the 4th floor" in the voice
     * and on the banner, instead of a destination.
     */
    private fun floorChangeCue(i: Instruction): Instruction {
        val change = transfer ?: return i
        if (i.maneuver != Maneuver.ARRIVE) return i
        val here = floor ?: return i
        val to = building?.floor(change.toFloor) ?: return i
        val shaft = when {
            change.connector.kind == ConnectorKind.ELEVATOR -> R.string.in_cue_elevator
            to.level > here.level -> R.string.in_cue_stairs_up
            else -> R.string.in_cue_stairs_down
        }
        return i.copy(detail = getString(shaft, ordinalFloor(to.level)))
    }

    private fun connectorIcon(c: Connector) = connectorIconFor(c.kind)

    private fun connectorIconFor(kind: ConnectorKind) =
        if (kind == ConnectorKind.ELEVATOR) R.drawable.ic_elevator else R.drawable.ic_stairs

    /**
     * At the stairs or elevator of a walk to another floor: what to take, then "I'm on the 4th
     * floor" opens that floor and routes on to the room from where they step out.
     */
    private fun showTransfer(change: FloorChange) {
        val b = building ?: return
        val here = floor ?: return
        val f = b.floor(change.toFloor) ?: return
        val action = transferAction(change, here, f)
        voice.announce(Announcement(action, Haptic.ARRIVE))
        bannerTitle.text = action
        val go = styledButton(
            ButtonStyle.PRIMARY,
            getString(R.string.in_on_floor, ordinalFloor(f.level)),
            connectorIcon(change.connector),
        ).apply {
            minHeight = dp(56)
            setOnClickListener {
                fun go(heading: Double?) = goToFloor(
                    f.id,
                    fromNode = change.toNode,
                    to = transferTo,
                    continueWalk = true,
                    heading = heading,
                )
                // Live: the heading as it is now, after any turning in the elevator.
                if (liveMode) live.heading(::go) else go(null)
            }
        }
        val cancel = styledButton(ButtonStyle.SECONDARY, getString(R.string.in_cancel)).apply {
            setOnClickListener { clearPlace() }
        }
        setSheet(
            LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(iconBubble(connectorIcon(change.connector), Ui.ACCENT, Ui.ACCENT_SOFT))
                addView(
                    text(Ui.TITLE, bold = true).apply {
                        text = action
                        markHeading()
                    },
                    LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = dp(12) },
                )
            },
            *listOfNotNull(
                text(Ui.BODY, Ui.INK_SECONDARY).apply {
                    text = getString(
                        R.string.in_transfer_then,
                        NavMath.roundedMeters(change.walkAfterMeters),
                        transferTitle(),
                    )
                }.withMargins(top = 8).takeIf { change.walkAfterMeters >= 1.0 },
            ).toTypedArray(),
            go.withMargins(top = 16),
            cancel.withMargins(top = 8, bottom = 4),
        )
    }

    /**
     * Developer mode on a building floor: its demo walks as chips. One tap starts from the
     * walk's first place and plays the demo walker to its second, on this floor only.
     */
    private fun demoWalkRow(): View? {
        val f = floor ?: return null
        if (!developer) return null
        val walks = building?.demoWalks?.filter { it.floor == f.id }.orEmpty()
            .mapNotNull { w ->
                val from = places.firstOrNull { it.key == w.from } ?: return@mapNotNull null
                val to = places.firstOrNull { it.key == w.to } ?: return@mapNotNull null
                Triple(w, from, to)
            }
        if (walks.isEmpty()) return null
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(
                text(Ui.CAPTION, Ui.INK_SECONDARY, bold = true).apply {
                    setText(R.string.in_demo_walks)
                },
            )
            addView(
                HorizontalScrollView(context).apply {
                    isHorizontalScrollBarEnabled = false
                    addView(
                        LinearLayout(context).apply {
                            walks.forEachIndexed { i, (_, from, to) ->
                                addView(
                                    text(Ui.CAPTION, Ui.ACCENT, bold = true).apply {
                                        text = getString(
                                            R.string.in_demo_walk,
                                            from.label ?: placeTitle(from),
                                            to.label ?: placeTitle(to),
                                        )
                                        gravity = Gravity.CENTER
                                        minHeight = dp(40)
                                        setPadding(dp(16), 0, dp(16), 0)
                                        background = pressable(
                                            rounded(Ui.ACCENT_SOFT, radiusDp = 20),
                                        )
                                        setStartIcon(R.drawable.ic_play, Ui.ACCENT)
                                        compoundDrawablePadding = dp(6)
                                        setOnClickListener { playDemoWalk(from, to) }
                                    },
                                    LinearLayout.LayoutParams(WRAP, WRAP).apply {
                                        if (i > 0) marginStart = dp(8)
                                    },
                                )
                            }
                        },
                    )
                },
                LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(6) },
            )
        }.withMargins(top = 12, bottom = 4)
    }

    /** Starts at [from] and plays the demo walker to [to], in Demo mode. */
    private fun playDemoWalk(from: Place, to: Place) {
        if (liveMode) toggleMode()
        demoScenario = DemoScenario.FOLLOW
        applyOrigin(from)
        openPlace(to)
        preview(to)
        beginNavigation()
    }

    // ---- Search ----

    private fun openSearchPanel() {
        searchPanel.visibility = View.VISIBLE
        searchPanel.alpha = 0f
        searchPanel.animate().alpha(1f).setDuration(160).start()
        searchField.setText("")
        renderResults("")
        searchField.requestFocus()
        getSystemService(InputMethodManager::class.java)
            ?.showSoftInput(searchField, InputMethodManager.SHOW_IMPLICIT)
    }

    private fun closeSearchPanel() {
        getSystemService(InputMethodManager::class.java)
            ?.hideSoftInputFromWindow(searchField.windowToken, 0)
        searchPanel.animate().alpha(0f).setDuration(140).withEndAction {
            searchPanel.visibility = View.GONE
        }.start()
    }

    private fun renderResults(query: String) {
        results.removeAllViews()
        searchClear.visibility = if (query.isEmpty()) View.INVISIBLE else View.VISIBLE
        val engine = search ?: return
        val hits = if (query.isBlank()) {
            places.filter { it.kind == PlaceKind.ROOM }
                .sortedBy { walkPx[it.key] ?: Double.MAX_VALUE }
                .take(8)
                .map { PlaceMatch(it, null) }
        } else {
            engine.search(query)
        }
        // Rooms on the building's other floors, under their own heading.
        val elsewhere = otherFloorRooms(query)
        if (hits.isNotEmpty() || elsewhere.isEmpty()) {
            results.addView(
                sectionLabel(if (query.isBlank()) R.string.in_nearby else R.string.in_results),
            )
        }
        if (hits.isEmpty() && elsewhere.isNotEmpty()) {
            addOtherFloorRows(elsewhere)
            return
        }
        if (hits.isEmpty()) {
            results.addView(
                text(
                    Ui.BODY,
                    bold = true
                ).apply { text = getString(R.string.in_no_results, query.trim()) }
                    .withMargins(top = 16, start = 20, end = 20),
            )
            results.addView(
                text(Ui.CAPTION, Ui.INK_SECONDARY).apply { setText(R.string.in_no_results_hint) }
                    .withMargins(top = 4, start = 20, end = 20),
            )
            return
        }
        for (hit in hits) results.addView(resultRow(hit))
        addOtherFloorRows(elsewhere)
    }

    private fun resultRow(hit: PlaceMatch): View {
        val p = hit.place
        val title = SpannableString(placeTitle(p))
        hit.matched?.let { range ->
            val offset = placeTitle(p).length - (p.label?.length ?: 0)
            title.setSpan(
                StyleSpan(Typeface.BOLD),
                offset + range.first,
                offset + range.last + 1,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
            )
        }
        val meters = walkPx[p.key]?.let { pxToMeters(it, stepK) }
        val detail = if (awayAt != null) {
            // The user is on another floor: a distance from this floor's stand-in start
            // would be wrong; the card works out the real walk.
            placeKind(p)
        } else if (meters == null) {
            getString(R.string.in_unreachable)
        } else {
            getString(R.string.in_result_detail, placeKind(p), NavMath.roundedMeters(meters))
        }
        return LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(64)
            setPadding(dp(16), dp(8), dp(16), dp(8))
            background = pressable(rounded(Color.TRANSPARENT, radiusDp = 0))
            isClickable = true
            contentDescription = "${placeTitle(p)}, $detail"
            setOnClickListener { openPlace(p) }
            addView(iconBubble(kindIcon(p.kind), Ui.INK_SECONDARY, Ui.SURFACE_RAISED))
            addView(
                LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(text(Ui.BODY).apply { text = title })
                    addView(text(Ui.CAPTION, Ui.INK_SECONDARY).apply { text = detail })
                },
                LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = dp(16) },
            )
        }
    }

    // ---- Place ----

    /**
     * Selects [p]: pin on its printed number and its card. Until the numbers are read (a few
     * seconds after a map opens) the pin goes where the user tapped ([tap]), else on the door,
     * and moves onto the number once it is read.
     */
    private fun openPlace(p: Place, moveCamera: Boolean = true, tap: PixelPoint? = null) {
        // Looking at a floor the user isn't on: route from where they are.
        if (awayAt != null && building != null) return openFromAway(p)
        stopNavigation(toBrowse = false)
        transfer = null
        transferTo = null
        place = p
        map.choicePins = emptyList()
        val box = boxOf(p)
        val at = box?.center ?: tap ?: p.position
        map.route = emptyList()
        clearRoomTint()
        map.pin = at
        map.pinLabel = p.label ?: placeTitle(p)
        show(Screen.PLACE)
        // A room tapped on the map is already in view: keep the camera still, as maps do.
        if (moveCamera) map.focus(at)
        val meters = walkPx[p.key]?.let { pxToMeters(it, stepK) }
        val summary = text(Ui.BODY, Ui.INK_SECONDARY).apply {
            text = meters?.let {
                val minutes = NavMath.walkingMinutes(it)
                getString(R.string.in_walk_summary, minutes, NavMath.roundedMeters(it))
            } ?: getString(R.string.in_unreachable)
            setCompoundDrawablesRelative(
                icon(R.drawable.ic_walk, Ui.INK_SECONDARY, 20),
                null,
                null,
                null
            )
            compoundDrawablePadding = dp(8)
        }
        val directions = styledButton(
            ButtonStyle.PRIMARY,
            getString(R.string.in_directions),
            R.drawable.ic_directions
        )
            .apply {
                isEnabled = meters != null
                setOnClickListener { preview(p) }
            }
        val start = styledButton(
            ButtonStyle.SECONDARY,
            getString(R.string.in_start),
            R.drawable.ic_navigation
        )
            .apply {
                isEnabled = meters != null
                setOnClickListener { if (plan(p)) beginNavigation() }
            }
        val isOrigin = origin?.key == p.key
        // Where the user is: start the next walk from this room instead of the poster.
        val here = styledButton(
            ButtonStyle.TONAL,
            getString(if (isOrigin) R.string.in_origin_here else R.string.in_im_here),
            R.drawable.ic_my_location,
        ).apply {
            contentDescription = getString(R.string.in_im_here_description, placeTitle(p))
            isEnabled = !isOrigin
            setOnClickListener { setOrigin(p) }
        }
        if (isOrigin) {
            directions.isEnabled = false
            start.isEnabled = false
            summary.setText(R.string.in_origin_summary)
        }
        setSheet(
            text(Ui.TITLE, bold = true).apply {
                text = placeTitle(p)
                markHeading()
            },
            text(Ui.CAPTION, Ui.INK_SECONDARY).apply { text = placeKind(p) }.withMargins(top = 2),
            summary.withMargins(top = 12),
            LinearLayout(this).apply {
                addView(directions, LinearLayout.LayoutParams(0, WRAP, 1f))
                addView(
                    start,
                    LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = dp(12) }
                )
            }.withMargins(top = 16),
            here.withMargins(top = 8, bottom = 4),
            *listOfNotNull(askTemiButton(p, enabled = meters != null)?.withMargins(bottom = 4))
                .toTypedArray(),
        )
    }

    /** A tap on the map: select the room under it, or deselect when there is none. */
    /** Choosing the start on the map: the next room or feature tapped becomes it. */
    private var pickingStart = false

    private fun pickRoomAt(tap: PixelPoint) {
        if (floorsOpen) return setFloorsOpen(false)
        if (pickingStart) {
            val finder = roomFinder
            val hit = finder?.roomAt(tap, map.mapDistance(dpf(TAP_DOOR_DP)))
            val reach = map.mapDistance(dpf(TAP_DOOR_DP)) * FEATURE_TAP_REACH
            val target = hit?.let { h -> roomNear(h.label, tap) }
                ?: places.filter { it.kind != PlaceKind.ROOM }
                    .minByOrNull { it.position.distanceTo(tap) }
                    ?.takeIf { it.position.distanceTo(tap) <= reach }
            if (target == null) {
                showSnack(getString(R.string.in_start_pick_miss))
                return
            }
            pickingStart = false
            setOrigin(target)
            return
        }
        // While choosing an elevator, a tap near one of its pins picks it.
        val reach = map.mapDistance(dpf(TAP_DOOR_DP))
        val chosen = map.choicePins.withIndex()
            .filter { it.value.distanceTo(tap) <= 2 * reach }
            .minByOrNull { it.value.distanceTo(tap) }
        if (chosen != null) {
            (choicePlaces + places).firstOrNull { it.position == chosen.value }
                ?.let { return openPlace(it) }
        }
        // Like a phone keyboard: every printed key (a room number, a restroom figure) gets a
        // finger-sized hit area larger than its print, and the nearest key the tap falls in
        // wins. Tapping printed text never picks a neighbour or a room across the hall.
        val finger = map.mapDistance(dpf(FINGER_DP))
        val key = roomFinder?.labels
            ?.map { it to keyDistance(it, tap) }
            ?.filter { (_, d) -> d <= finger }
            ?.minByOrNull { (_, d) -> d }?.first
        if (key != null) {
            placeForKey(key)?.let { return openPlace(it, moveCamera = false, tap = tap) }
        }
        // Exits, elevators and AEDs are places too: a tap on or beside one opens it, like a
        // room. Their sign is printed beside the corridor point, so the reach is wider.
        val feature = places.filter { it.kind != PlaceKind.ROOM }
            .map { it to it.position.distanceTo(tap) }
            .filter { (_, d) -> d <= FEATURE_TAP_REACH * reach }
            .minByOrNull { (_, d) -> d }?.first
        if (feature != null) return openPlace(feature, moveCamera = false)
        val finder = roomFinder ?: return
        val hit = finder.roomAt(tap, map.mapDistance(dpf(TAP_DOOR_DP)))
        val target = hit?.let { h ->
            finder.labels.firstOrNull { it.label == h.label && it.contains(tap, 0.0) }
                ?.let(::placeForKey)
                ?: roomNear(h.label, tap)
                ?: restroomNear(h.label, tap)
        }
        when {
            target != null -> openPlace(target, moveCamera = false, tap = tap)
            hit != null && !hit.label.startsWith(RESTROOM_PREFIX) -> openUnmapped(hit.label)
            screen == Screen.PLACE -> clearPlace(moveCamera = false)
        }
    }

    /** How far [tap] is from printed key [box]: 0 inside it, else to its nearest edge. */
    private fun keyDistance(box: LabelBox, tap: PixelPoint): Double {
        val dx = maxOf(box.left - tap.x, 0.0, tap.x - box.right)
        val dy = maxOf(box.top - tap.y, 0.0, tap.y - box.bottom)
        return kotlin.math.hypot(dx, dy)
    }

    /** The place a printed key names: its room, or the restroom its figure marks. */
    private fun placeForKey(box: LabelBox): Place? =
        roomNear(box.label, box.center) ?: restroomNear(box.label, box.center)

    /**
     * Room [label] printed nearest [at]: the room itself, or, for a number printed on several
     * rooms, the one whose number is there.
     */
    private fun roomNear(label: String, at: PixelPoint): Place? =
        places.filter { it.kind == PlaceKind.ROOM && it.label == label }
            .minByOrNull { (it.printed?.center ?: it.position).distanceTo(at) }

    /** Where [p]'s number is printed, once the map's numbers are known. */
    private fun boxOf(p: Place): LabelBox? = p.printed ?: p.label?.let { labelBoxes[it] }

    /**
     * Where a walk across floors goes on [p]'s floor: a room by its number (nearest door), but
     * a number printed on several rooms goes to this room's own door.
     */
    private fun targetOf(p: Place): Target {
        val label = p.label
        return if (label != null && !p.shared) {
            Target.Room(label)
        } else {
            Target.Node(p.nodeIds.first())
        }
    }

    /** The restroom of the kind [label] names ("RESTROOM-MEN") whose door is nearest [at]. */
    private fun restroomNear(label: String, at: PixelPoint): Place? {
        val kind = when (label) {
            RESTROOM_MEN_LABEL -> PlaceKind.RESTROOM_MEN
            RESTROOM_WOMEN_LABEL -> PlaceKind.RESTROOM_WOMEN
            else -> return null
        }
        return places.filter { it.kind == kind }.minByOrNull { it.position.distanceTo(at) }
    }

    /**
     * Rooms are marked by the pin alone. A tinted outline claimed an exact room shape that a
     * poster photo can't give (walls, doors and print run together), so none is drawn.
     */
    private fun clearRoomTint() {
        map.highlightBox = null
        map.highlight = null
    }

    /** A printed room the traced graph has no door for: name it, but offer no route. */
    private fun openUnmapped(label: String) {
        stopNavigation(toBrowse = false)
        place = null
        map.route = emptyList()
        clearRoomTint()
        map.pin = labelBoxes[label]?.center
        map.pinLabel = label
        show(Screen.PLACE)
        setSheet(
            text(Ui.TITLE, bold = true).apply {
                text = getString(R.string.in_room_title, label)
                markHeading()
            },
            text(Ui.CAPTION, Ui.INK_SECONDARY).apply { text = roomKind() }
                .withMargins(top = 2),
            text(Ui.BODY, Ui.INK_SECONDARY).apply { setText(R.string.in_unmapped) }
                .withMargins(top = 12, bottom = 8),
        )
    }

    /** Routes from START to [p] in a fresh session; false (with a message) if unreachable. */
    private fun plan(p: Place): Boolean {
        // The start marked START even when it is a stand-in (a building floor's elevator).
        val g = graph?.let { it.startingAt(it.startNodeId) } ?: return false
        val next = NavigationSession(router)
        next.onMapCaptured(g)
        // A map that fails the checks gets a message, never a crash.
        val verified = runCatching { next.onGraphVerified(g) }
        if (verified.isFailure) {
            android.util.Log.e(PERF_TAG, "map failed its checks", verified.exceptionOrNull())
            showSnack(getString(R.string.no_route, placeTitle(p)))
            return false
        }
        val ok = if (p.label != null && !p.shared) {
            next.onCalibratedToRoom(stepK, p.label)
        } else {
            // A feature, or a room whose number is printed on others too: its own nearest door.
            val door = p.nodeIds.minBy { router.route(g, g.startNodeId, it)?.lengthPx ?: 1e18 }
            next.onCalibrated(stepK, door)
        }
        if (!ok) {
            showSnack(getString(R.string.no_route, placeTitle(p)))
            return false
        }
        session = next
        guide = RouteGuide(checkNotNull(next.graph), checkNotNull(next.route))
        progress = RouteProgress(guide!!.path, rerouteParams)
        announcer.reset()
        val path = guide!!.path
        map.route = path.points
        map.routeWalkedPx = 0.0
        map.pin = path.points.last()
        return true
    }

    // ---- Preview ----

    private fun preview(p: Place) {
        if (!plan(p)) return
        val g = checkNotNull(guide)
        show(Screen.PREVIEW)
        routeTo.text = transferTitle() ?: placeTitle(p)
        map.fit(g.path.points)
        renderPreviewSheet()
    }

    private fun renderPreviewSheet() {
        val g = guide ?: return
        val p = place ?: return
        val k = stepK
        // To another floor: the whole walk, this floor's leg, the ride or climb and the rest.
        val meters = transfer?.walkingMeters() ?: pxToMeters(g.path.lengthPx, k)
        // Time counts the ride or climb too; the distance is walking only.
        val timeMeters = transfer?.totalMeters ?: meters
        val steps = (g.path.lengthPx / k).roundToInt()
        val time = LinearLayout(this).apply {
            gravity = Gravity.BOTTOM
            addView(
                text(Ui.TITLE, ETA_GREEN, bold = true).apply {
                    text = getString(R.string.in_minutes, NavMath.walkingMinutes(timeMeters))
                },
            )
            addView(
                text(Ui.HEADING, Ui.INK_SECONDARY).apply {
                    text = getString(R.string.in_meters_paren, NavMath.roundedMeters(meters))
                },
                LinearLayout.LayoutParams(WRAP, WRAP).apply {
                    marginStart = dp(8)
                    bottomMargin = dp(2)
                },
            )
        }
        val modes = LinearLayout(this).apply {
            addView(modeToggle(R.string.in_mode_demo, !liveMode) { if (liveMode) toggleMode() })
            addView(
                modeToggle(R.string.in_mode_live, liveMode) { if (!liveMode) toggleMode() },
                LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = dp(8) },
            )
        }
        // Demo only: which walk to play, so rerouting can be shown without leaving the desk.
        val scenarios = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            visibility = shown(!liveMode)
            addView(
                LinearLayout(context).apply {
                    DemoScenario.entries.forEachIndexed { i, scenario ->
                        addView(
                            modeToggle(scenarioLabel(scenario), scenario == demoScenario) {
                                demoScenario = scenario
                                renderPreviewSheet()
                            },
                            LinearLayout.LayoutParams(WRAP, WRAP).apply {
                                if (i > 0) marginStart = dp(8)
                            },
                        )
                    }
                },
            )
        }
        val stepsList = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = if (stepsExpanded) View.VISIBLE else View.GONE
            for (row in directionRows(g, k)) addView(row)
        }
        val stepsHeader = TextView(this).apply {
            setText(R.string.in_steps)
            textSize = Ui.BODY
            setTextColor(Ui.ACCENT)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            gravity = Gravity.CENTER_VERTICAL
            minHeight = dp(Ui.TOUCH_DP)
            setCompoundDrawablesRelative(
                null,
                null,
                icon(R.drawable.ic_expand, Ui.ACCENT, 20),
                null
            )
            compoundDrawablePadding = dp(4)
            setOnClickListener {
                stepsExpanded = !stepsExpanded
                stepsList.visibility = if (stepsExpanded) View.VISIBLE else View.GONE
            }
        }
        val start = styledButton(
            ButtonStyle.PRIMARY,
            getString(R.string.in_start),
            R.drawable.ic_navigation
        ).apply {
            minHeight = dp(56)
            setOnClickListener { beginNavigation() }
        }
        val scroll = ScrollView(this).apply {
            isVerticalFadingEdgeEnabled = true
            addView(stepsList)
        }
        setSheet(
            time,
            text(Ui.CAPTION, Ui.INK_SECONDARY).apply {
                text = resources.getQuantityString(R.plurals.in_route_line, steps, steps)
                contentDescription = "${placeTitle(p)}. $text"
            }.withMargins(top = 2),
            *listOfNotNull(transferLine()?.withMargins(top = 12)).toTypedArray(),
            modes.withMargins(top = 16).apply { visibility = shown(developer) },
            text(Ui.CAPTION, Ui.INK_SECONDARY).apply {
                setText(R.string.demo_scenario_title)
                visibility = shown(developer && !liveMode)
            }.withMargins(top = 12),
            scenarios.withMargins(top = 6).apply { visibility = shown(developer && !liveMode) },
            *guideChoice().toTypedArray(),
            stepsHeader.withMargins(top = 8),
            scroll.apply {
                layoutParams = LinearLayout.LayoutParams(MATCH, WRAP)
            },
            start.withMargins(top = 8, bottom = 4),
        )
        if (stepsExpanded) capHeight(scroll)
    }

    /** Keeps the steps list from pushing the Start button off a short screen. */
    private fun capHeight(scroll: ScrollView) {
        scroll.post {
            val max = (root.height * 0.32f).toInt()
            if (scroll.height > max) scroll.layoutParams.height = max
            scroll.requestLayout()
        }
    }

    /** One row per maneuver: what to do, where, and how far after the previous one. */
    private fun directionRows(g: RouteGuide, k: Double): List<View> {
        var previous = 0.0
        return g.cues.map { cue ->
            val instruction = g.instruction(poseAt(g, previous + 0.01, k))
            val meters = pxToMeters(cue.distancePx - previous, k)
            previous = cue.distancePx
            LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(52)
                addView(
                    ManeuverView(context).apply {
                        maneuver = cue.maneuver
                        color = Ui.INK_SECONDARY
                    },
                    LinearLayout.LayoutParams(dp(24), dp(24)),
                )
                addView(
                    text(Ui.BODY).apply {
                        text = getString(
                            R.string.in_step_row,
                            maneuverText(cue.maneuver, stepsUntil = 1),
                            instruction.detail,
                        )
                    },
                    LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = dp(16) },
                )
                addView(
                    text(Ui.CAPTION, Ui.INK_SECONDARY).apply {
                        text = getString(R.string.in_step_distance, NavMath.roundedMeters(meters))
                    },
                )
            }
        }
    }

    private fun poseAt(g: RouteGuide, s: Double, k: Double) = PoseEstimate(
        timestampNanos = 0,
        position = g.path.pointAt(s),
        headingRad = g.path.bearingAt(s),
        edgeId = g.path.edgeAt(s),
        spreadPx = 0.0,
        topClusterWeight = 1.0,
        stepLengthPx = k,
    )

    // ---- Navigation ----

    private fun beginNavigation() {
        // User mode never plays the demo: without live tracking yet, ask for it (sensor or
        // permission) instead of walking a pretend route.
        if (!developer && !liveMode) return toggleMode()
        val g = guide ?: return
        val p = place ?: return
        stats = null
        announcedCalibrationNs = null
        checkpoints = 0
        map.checkpoints = emptyList()
        lastPose = null
        progress = RouteProgress(g.path, rerouteParams)
        turnAroundSaid = false
        setRerouting(null)
        if (liveMode) {
            walk = null
            // Off the stairs or elevator mid-trip: the heading came along, so no facing step.
            val carried = intent.getDoubleExtra(EXTRA_HEADING, Double.NaN)
                .takeIf { !it.isNaN() && intent.getBooleanExtra(EXTRA_CONTINUE, false) }
            if (carried != null) {
                intent.removeExtra(EXTRA_HEADING)
                startCarried(carried, tries = CARRY_TRIES)
            } else {
                askFacing(again = false)
            }
            return
        }
        val graph0 = graph ?: return
        val stream = DemoWalker(graph0, g.path, demoScenario, stepK)
        walk = stream
        val mode = "demo-" + demoScenario.name.lowercase().replace('_', '-')
        openLog(mode, p.label ?: p.key, g.path.bearingAt(0.0))
        startedAt = SystemClock.elapsedRealtime()
        show(Screen.NAVIGATE)
        renderNavigateSheet()
        val first = stream.current()
        map.setHeading(first.headingRad)
        startTemi()
        onPose(first)
        map.startFollowing(IndoorMapView.Follow.HEADING)
        // Give the camera time to swing in before the walker sets off.
        ticker.postDelayed(
            { if (screen == Screen.NAVIGATE && walk === stream) setWalking(true) },
            900
        )
    }

    private fun stopNavigation(toBrowse: Boolean = true) {
        orientTo = null
        facingBackShown = false
        orientDial = null
        orientLine = null
        voice.stop()
        announcer.reset()
        pendingReroute?.let(ticker::removeCallbacks)
        pendingReroute = null
        closeSignScan()
        stopTemi()
        setRerouting(null)
        setWalking(false)
        following = false
        live.pause()
        walk = null
        map.facingChoices = emptyList()
        map.onFacingTap = null
        map.onMapTap = null
        map.navigating = false
        map.setHeading(null)
        map.driver = null
        puckMotion = null
        liveTrail = null
        monitor = null
        lastConfidence = null
        map.uncertain = false
        confidenceChip.visibility = View.GONE
        // No dot on a floor the user is only looking at: they are on another one.
        if (awayAt == null) {
            graph?.let { map.setPuck(it.nodes.getValue(it.startNodeId).position, durationMs = 500) }
        }
        map.routeWalkedPx = 0.0
        if (lastPose != null) logIo.execute { log?.close().also { log = null } }
        lastPose = null
        if (toBrowse) {
            val p = place
            if (p != null) preview(p) else clearPlace()
        }
    }

    /** START: tap the corridor you face, on the map or in the list. Its bearing sets θ0. */
    private fun askFacing(again: Boolean) {
        val g = graph ?: return
        val here = origin
        val options = if (here == null) {
            g.facingOptions(g.startNodeId)
        } else {
            g.facingOptions(
                g.startNodeId,
                boxOf(here)?.center ?: here.position,
                placeTitle(here).replaceFirstChar { it.lowercase() },
            )
        }
        show(Screen.FACING)
        hintTitle.setText(R.string.in_facing_title)
        hintBody.text = when {
            here != null -> getString(R.string.in_facing_body_here, placeTitle(here))
            again -> getString(R.string.in_facing_again)
            else -> getString(R.string.in_facing_body)
        }
        map.setPuck(g.nodes.getValue(g.startNodeId).position)
        map.setHeading(null)
        map.facingChoices = options.map { it.bearingRad }
        map.onFacingTap = { i -> startLive(g, options[i]) }
        map.focus(g.nodes.getValue(g.startNodeId).position, northUp = true)
        val rows = options.map { option ->
            LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(56)
                background = pressable(rounded(Color.TRANSPARENT, radiusDp = 12))
                isClickable = true
                setOnClickListener { startLive(g, option) }
                addView(
                    iconBubble(R.drawable.ic_navigation, Ui.ACCENT, Ui.ACCENT_SOFT).apply {
                        // The facing step shows the map poster-up, so map bearing −90° is up.
                        rotation = Math.toDegrees(option.bearingRad).toFloat() + 90f
                    },
                    LinearLayout.LayoutParams(dp(40), dp(40)),
                )
                addView(
                    text(
                        Ui.BODY
                    ).apply { text = option.description.replaceFirstChar { it.uppercase() } },
                    LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = dp(16) },
                )
            }
        }
        val cancel = styledButton(ButtonStyle.SECONDARY, getString(R.string.in_cancel)).apply {
            setOnClickListener { stopNavigation() }
        }
        setSheet(*rows.toTypedArray(), cancel.withMargins(top = 8, bottom = 4))
    }

    /**
     * Live from a heading carried over from the last floor: the corridor at the start closest
     * to it, then the usual start. The sensors were just started, so the first reading can be
     * a moment away: a few tries before falling back to asking which way the user faces.
     */
    private fun startCarried(headingRad: Double, tries: Int) {
        val g = graph ?: return
        val corridor = g.corridorsAt(g.startNodeId)
            .minByOrNull { bearingDifference(it.bearingRad, headingRad) }
            ?: return askFacing(again = false)
        val facing = FacingOption(corridor.edgeId, headingRad, "", "")
        startLive(g, facing) {
            if (tries > 0) {
                ticker.postDelayed({ startCarried(headingRad, tries - 1) }, CARRY_RETRY_MS)
            } else {
                askFacing(again = false)
            }
        }
    }

    private fun startLive(
        g: FloorGraph,
        facing: FacingOption,
        notAligned: (() -> Unit)? = null,
    ) {
        val p = place ?: return
        val k = stepK
        map.facingChoices = emptyList()
        map.onFacingTap = null
        live.begin(
            facing.bearingRad,
            ParticleTracker(),
            setup = { it.start(g, g.startNodeId, facing.bearingRad, k) },
        ) { aligned ->
            if (!aligned) {
                if (notAligned != null) return@begin notAligned()
                showSnack(getString(R.string.hold_flat))
                askFacing(again = false)
                return@begin
            }
            following = true
            monitor = FourCheckConfidenceMonitor()
            lastConfidence = null
            highStreak = 0
            renderConfidence(low = false, state = null)
            openLog("live", p.label ?: p.key, facing.bearingRad, live.traceFile?.name)
            startedAt = SystemClock.elapsedRealtime()
            show(Screen.NAVIGATE)
            // Facing away from the route? Turn first, as a maps app says "Head north" before
            // anything else: the turn step shows until the user faces the way to go.
            val way = guide?.path?.bearingAt(0.0)
            val turn = way?.let { wrapBearing(it - facing.bearingRad) }
            if (way != null && turn != null &&
                NavMath.startTurn(turn, ORIENT_MIN_RAD, ORIENT_AROUND_RAD) != null
            ) {
                beginOrient(way, turn)
            } else {
                renderNavigateSheet()
            }
            map.setHeading(facing.bearingRad)
            onPose(
                PoseEstimate(
                    timestampNanos = SystemClock.elapsedRealtimeNanos(),
                    position = g.nodes.getValue(g.startNodeId).position,
                    headingRad = facing.bearingRad,
                    edgeId = facing.edgeId,
                    spreadPx = 0.0,
                    topClusterWeight = 1.0,
                    stepLengthPx = k,
                ),
            )
            startTemi()
            map.startFollowing(IndoorMapView.Follow.HEADING)
        }
    }

    // ---- Turn to face the route ----

    private fun beginOrient(way: Double, turn: Double) {
        orientTo = way
        orientSinceMs = 0L
        val dial = TurnDial(this).apply { offsetRad = turn }
        orientDial = dial
        val line = text(Ui.BODY, Ui.INK_SECONDARY).apply {
            gravity = Gravity.CENTER
            setText(R.string.in_orient_body)
        }
        orientLine = line
        val skip = styledButton(ButtonStyle.SECONDARY, getString(R.string.in_orient_skip)).apply {
            setOnClickListener { endOrient(spoken = false) }
        }
        setSheet(
            dial.withMargins(top = 8),
            line.withMargins(top = 12),
            skip.withMargins(top = 16, bottom = 4),
        )
        (dial.layoutParams as? LinearLayout.LayoutParams)?.gravity = Gravity.CENTER_HORIZONTAL
        renderOrientBanner(turn)
        voice.announce(Announcement(getString(orientVoice(turn)), Haptic.TURN))
    }

    /** The banner while turning: which way, and that it is to face the route. */
    private fun renderOrientBanner(turn: Double) {
        val maneuver = orientManeuver(turn)
        bannerIcon.maneuver = maneuver
        bannerTitle.update(maneuverText(maneuver, 1))
        bannerDistance.visibility = View.GONE
        bannerDetail.update(getString(R.string.in_orient_detail))
        thenStrip.visibility = View.GONE
        banner.contentDescription = "${bannerTitle.text}, ${bannerDetail.text}"
    }

    private fun orientManeuver(turn: Double) =
        NavMath.startTurn(turn, minRad = 0.0, aroundRad = ORIENT_AROUND_RAD) ?: Maneuver.STRAIGHT

    private fun orientVoice(turn: Double) = when (orientManeuver(turn)) {
        Maneuver.U_TURN -> R.string.in_orient_say_around
        Maneuver.TURN_RIGHT -> R.string.in_orient_say_right
        else -> R.string.in_orient_say_left
    }

    /** Each compass reading while turning: follow it, and start once the route is ahead. */
    private fun updateOrient(heading: Double) {
        val way = orientTo ?: return
        val turn = wrapBearing(way - heading)
        orientDial?.offsetRad = turn
        val facing = abs(turn) <= ORIENT_DONE_RAD
        orientLine?.setText(if (facing) R.string.in_orient_facing else R.string.in_orient_body)
        if (!facing) {
            orientSinceMs = 0L
            renderOrientBanner(turn)
            return
        }
        val now = SystemClock.elapsedRealtime()
        if (orientSinceMs == 0L) orientSinceMs = now
        // Held for a moment, so swinging past the right way doesn't count.
        if (now - orientSinceMs >= ORIENT_HOLD_MS) endOrient(spoken = true)
    }

    /** [pose] where it is, facing the way the compass says now. */
    private fun facingNow(pose: PoseEstimate) = pose.copy(
        timestampNanos = SystemClock.elapsedRealtimeNanos(),
        headingRad = liveHeadingRad ?: pose.headingRad,
    )

    /** Turning done (or skipped, or the user just walked): on to the real directions. */
    private fun endOrient(spoken: Boolean) {
        if (orientTo == null) return
        orientTo = null
        orientDial = null
        orientLine = null
        if (spoken) {
            map.performHapticFeedback(
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    android.view.HapticFeedbackConstants.CONFIRM
                } else {
                    android.view.HapticFeedbackConstants.VIRTUAL_KEY
                },
            )
        }
        bannerDistance.visibility = View.VISIBLE
        renderNavigateSheet()
        // The first real instruction, spoken by the announcer as a fresh route's first cue,
        // from where they now face: the last pose still holds the heading before the turn,
        // which would read as facing back and say "Turn around" again.
        lastPose?.let { handlePose(facingNow(it)) }
    }

    private fun onLiveHeading(mapRad: Double) {
        liveHeadingRad = mapRad
        if (orientTo != null) updateOrient(mapRad)
        // Told to turn around and now turned: re-check at once instead of on the next step,
        // so the banner moves on as soon as they face the route, like the turn step does.
        val pose = lastPose
        val now = SystemClock.elapsedRealtime()
        if (facingBackShown && following && orientTo == null && pose != null &&
            now - lastTurnCheckMs >= TURN_CHECK_MS &&
            bearingDifference(mapRad, pose.headingRad) >= TURN_CHECK_RAD
        ) {
            lastTurnCheckMs = now
            handlePose(facingNow(pose))
        }
        if (following) map.setHeading(mapRad, minimumChangeRad = Math.toRadians(0.5))
    }

    /** A detected step that didn't move the user: refresh the readout so shaking shows up. */
    private fun onLiveStats(latest: LiveStats) {
        if (!following) return
        stats = latest
        renderDevLine(lastPose?.stepLengthPx ?: stepK)
    }

    private fun onLivePose(pose: PoseEstimate, latest: LiveStats) {
        if (!following) return
        stats = latest
        val calibratedAt = latest.calibratedAtNanos
        val k = latest.calibratedStepLengthPx
        if (calibratedAt != null && k != null && calibratedAt != announcedCalibrationNs) {
            // Never a silent change: the new k is logged and shown once.
            announcedCalibrationNs = calibratedAt
            logIo.execute { log?.recalibrate(calibratedAt, k) }
            showSnack(getString(R.string.recalibrated, k))
        }
        onPose(pose)
    }

    /** One pose update: session first (the single writer), then everything that renders it. */
    private fun onPose(pose: PoseEstimate) {
        val began = SystemClock.elapsedRealtimeNanos()
        try {
            handlePose(pose)
        } finally {
            val ms = (SystemClock.elapsedRealtimeNanos() - began) / 1e6
            if (ms > SLOW_UI_MS) android.util.Log.w(PERF_TAG, "pose took %.1f ms".format(ms))
        }
    }

    private fun handlePose(pose: PoseEstimate) {
        val s = session ?: return
        val g = guide ?: return
        // A step already on its way when the walk ended ("Found it" mid-stride): drop it.
        if (s.phase == Phase.ARRIVED) return
        s.onPose(pose)
        lastPose = pose
        logIo.execute { log?.pose(pose) }
        val m = monitor
        val g0 = graph
        if (m != null && g0 != null) {
            val state = m.evaluate(g0, pose)
            s.onConfidence(state)
            onConfidence(state)
        }
        if (liveMode) {
            followLive(pose)
        } else {
            map.setPuck(pose.position, durationMs = Demo.STEP_INTERVAL_MS, linear = true)
            map.setHeading(pose.headingRad)
        }
        val tracked = progress ?: return
        val status = tracked.update(pose)
        temi?.onWalker(if (carry == Carry.HAND) status.progressPx else null, pose.position)
        if (map.driver == null) map.routeWalkedPx = status.progressPx
        // While "Rerouting…" shows, the old route's instructions would be wrong: hold them.
        if (rerouting) return
        val reason = status.reroute
        // Never reroute from a position we aren't sure of: wait for confidence to come back.
        if (reason != null && !shownLow && reroute(reason, pose, status)) return
        // Off the line but not yet confirmed: keep the last instruction, like a maps app,
        // rather than skipping ahead to a turn the walker hasn't reached.
        if (status.offRoute) return
        // Still turning to face the route: keep the turn step, unless they already set off.
        if (orientTo != null) {
            if (status.progressPx < ORIENT_WALK_STEPS * pose.stepLengthPx) return
            endOrient(spoken = false)
            return
        }
        guideFrom(g, pose, status)
    }

    /** Banner, ETA, voice and arrival for one pose at [status] along route [g]. */
    private fun guideFrom(g: RouteGuide, pose: PoseEstimate, status: RouteStatus) {
        val s = session ?: return
        val k = pose.stepLengthPx
        val at = status.progressPx
        val instruction = if (status.facingBack) {
            Instruction(Maneuver.U_TURN, 0, getString(R.string.in_turn_around_detail))
        } else {
            floorChangeCue(g.instruction(at, k))
        }
        facingBackShown = status.facingBack
        renderBanner(g, at, k, instruction, turnAround = status.facingBack)
        renderEta(g, at, k)
        updateFoundIt(g, at, k)
        if (status.facingBack) {
            // Once per spell of facing the wrong way, like a maps app's "Make a U-turn".
            if (!turnAroundSaid) {
                turnAroundSaid = true
                voice.announce(Announcement(getString(R.string.in_turn_around), Haptic.TURN))
            }
            return
        }
        turnAroundSaid = false
        val upcoming = g.cues.indexOfFirst { it.distancePx > at }
        announcer.next(instruction, upcoming)?.let { said ->
            // At the stairs or elevator of a trip on to another floor, the trip isn't over:
            // the floor-change step says what to take instead of "You have arrived".
            if (transfer == null || said.haptic != Haptic.ARRIVE) voice.announce(said)
        }
        if (instruction.maneuver == Maneuver.ARRIVE && instruction.stepsUntil == 0 &&
            s.phase != Phase.ARRIVED
        ) {
            s.onArrived()
            arrive(pose)
        }
    }

    /**
     * Off route or walking the wrong way: work out a new route from where the walker is,
     * show "Rerouting…" for a moment so the change is never silent, then swap it in. The dot
     * keeps following the tracker throughout; only the route line and the guidance change.
     * Returns false if there is no way from here (the old route stays, with a message).
     */
    private fun reroute(reason: RerouteReason, pose: PoseEstimate, status: RouteStatus): Boolean {
        val g = graph ?: return false
        val p = place ?: return false
        val next = router.rerouteTo(g, p, pose, rerouteParams)
        if (next == null) {
            showSnack(getString(R.string.no_route, placeTitle(p)))
            // Ask again only after a cooldown, not on every step.
            guide?.let {
                progress = RouteProgress(
                    it.path,
                    rerouteParams,
                    startPx = status.progressPx,
                    cooldownSteps = REROUTE_RETRY_STEPS,
                )
            }
            return false
        }
        logIo.execute { log?.reroute(pose, reason.name, next.route.lengthPx) }
        voice.stop()
        voice.announce(Announcement(getString(R.string.in_rerouting_voice), null))
        setRerouting(reason)
        val apply = Runnable { applyReroute(next) }
        pendingReroute = apply
        ticker.postDelayed(apply, REROUTE_SHOW_MS)
        return true
    }

    /** Swaps in [next]: session first (the single writer of the route), then map and banner. */
    private fun applyReroute(next: Reroute) {
        pendingReroute = null
        val s = session ?: return
        val g = graph ?: return
        val pose = lastPose ?: return
        s.onRerouted(next.route)
        val newGuide = RouteGuide(g, next.route)
        guide = newGuide
        temi?.rerouted(newGuide)
        val start = newGuide.path.project(pose.position)
        val tracked = RouteProgress(
            newGuide.path,
            rerouteParams,
            startPx = start,
            cooldownSteps = rerouteParams.cooldownSteps,
            startFacingBack = next.turnAround,
        )
        progress = tracked
        announcer.reset()
        turnAroundSaid = false
        map.route = newGuide.path.points
        map.routeWalkedPx = start
        map.pin = newGuide.path.points.last()
        setRerouting(null)
        val meters = pxToMeters(newGuide.path.lengthPx - start, pose.stepLengthPx)
        showSnack(getString(R.string.in_new_route, NavMath.roundedMeters(meters)))
        guideFrom(
            newGuide,
            pose,
            RouteStatus(
                start,
                0.0,
                offRoute = false,
                facingBack = tracked.facingBack,
                reroute = null
            ),
        )
    }

    /** Shows the grey "Rerouting…" banner for [reason], or the normal green one for null. */
    private fun setRerouting(reason: RerouteReason?) {
        rerouting = reason != null
        val tone = if (reason != null) BANNER_GREY else BANNER_GREEN
        bannerCard.background = rounded(tone, radiusDp = 20)
        bannerSpinner.visibility = shown(reason != null)
        bannerIcon.visibility = shown(reason == null)
        if (reason == null) return
        bannerTitle.setText(R.string.in_rerouting)
        bannerDetail.setText(
            if (reason == RerouteReason.OFF_ROUTE) R.string.in_off_route else R.string.in_wrong_way,
        )
        bannerDistance.visibility = View.GONE
        thenStrip.visibility = View.GONE
        banner.contentDescription = "${bannerTitle.text}. ${bannerDetail.text}"
    }

    /**
     * Live walking: the dot moves every frame at walking speed ([PuckMotion]) along the trail
     * of tracker positions ([Trail]), so it follows the user through turns, U-turns and
     * detours alike. Each tracker pose only corrects the speed, so the dot neither waits for
     * the next step nor jumps; route progress and guidance still come from the pose itself.
     */
    private fun followLive(pose: PoseEstimate) {
        val trail = liveTrail ?: Trail(pose.position).also { liveTrail = it }
        val walked = trail.add(pose.position)
        map.setPuck(pose.position, pose.spreadPx, durationMs = 0L)
        val motion = puckMotion ?: PuckMotion(snapPx = SNAP_STEPS * pose.stepLengthPx).also {
            it.reset(walked)
            puckMotion = it
        }
        val now = SystemClock.uptimeMillis() / 1000.0
        motion.onStep(walked, now, pose.stepLengthPx, pose.timestampNanos)
        if (map.driver == null) {
            map.driver = object : IndoorMapView.PuckDriver {
                private var shown = pose.position

                override fun positionAt(nowSeconds: Double): PixelPoint {
                    shown = trail.pointAt(motion.advance(nowSeconds))
                    return shown
                }

                // Read the active route each frame: a reroute replaces it mid-walk.
                override val walkedPx: Double
                    get() = progress?.displayPx(shown, lastPose?.stepLengthPx ?: 1.0) ?: 0.0
                override val animating get() = motion.animating
            }
        }
    }

    /** The phone stopped or started bobbing: lets the dot stop within half a second. */
    private fun onLiveMoving(moving: Boolean) {
        if (!following) return
        puckMotion?.setMoving(moving)
        if (map.driver != null) map.invalidate()
    }

    /**
     * A new [ConfidenceState]: logged when it changes, and shown on the chip and the puck.
     * LOW shows at once; going back to HIGH waits for [HIGH_HOLD_STEPS] HIGH steps in a row,
     * so a cloud hovering at a threshold doesn't make the chip flicker.
     */
    private fun onConfidence(state: ConfidenceState) {
        val previous = lastConfidence
        lastConfidence = state
        if (previous == null || previous.level != state.level ||
            previous.failedChecks != state.failedChecks ||
            previous.suggestedRecovery != state.suggestedRecovery
        ) {
            logIo.execute { log?.confidence(state) }
        }
        val low = state.level == ConfidenceLevel.LOW
        highStreak = if (low) 0 else highStreak + 1
        val showLow = low || (shownLow && highStreak < HIGH_HOLD_STEPS)
        renderConfidence(showLow, if (low) state else null)
    }

    /** The chip under the banner: a calm one-liner when on track, reason and next step if not. */
    private fun renderConfidence(low: Boolean, state: ConfidenceState?) {
        shownLow = low
        map.uncertain = low
        confidenceChip.background = rounded(
            if (low) CONF_LOW_SOFT else Ui.SURFACE,
            radiusDp = 18,
            stroke = if (low) CONF_LOW_EDGE else null,
        )
        (confidenceDot.background as GradientDrawable).setColor(if (low) CONF_LOW else ETA_GREEN)
        confidenceTitle.setText(if (low) R.string.conf_low else R.string.conf_high)
        confidenceTitle.setTextColor(if (low) CONF_LOW_INK else Ui.INK)
        // While easing back to HIGH (state null) the last reason stays, so the text doesn't jump.
        if (low && state != null) {
            val reason = when {
                ConfidenceCheck.TURN_FIT in state.failedChecks -> R.string.conf_reason_turn
                ConfidenceCheck.HEADING_FIT in state.failedChecks -> R.string.conf_reason_heading
                ConfidenceCheck.GROUP_SPLIT in state.failedChecks -> R.string.conf_reason_split
                else -> R.string.conf_reason_spread
            }
            val action = if (state.suggestedRecovery == RecoveryAction.SCAN_SIGN) {
                R.string.conf_do_scan
            } else {
                R.string.conf_do_turn
            }
            confidenceDetail.text =
                getString(R.string.conf_detail, getString(reason), getString(action))
        }
        confidenceDetail.visibility = shown(low)
        confidenceAction.visibility = shown(low)
        val described = if (low) {
            "${confidenceTitle.text}. ${confidenceDetail.text}"
        } else {
            confidenceTitle.text
        }
        confidenceChip.contentDescription = "$described. ${getString(R.string.conf_tap_to_scan)}"
    }

    // ---- Guide with temi (#temi) ----

    /** Route preview: phone only or with temi, and how the phone is carried; only if temi is up. */
    private fun guideChoice(): List<View> {
        if (!RobotHub.connected) {
            guideWithTemi = false
            return emptyList()
        }
        val guideRow = LinearLayout(this).apply {
            addView(modeToggle(R.string.guide_phone, !guideWithTemi) { pickGuide(false) })
            addView(
                modeToggle(R.string.guide_temi, guideWithTemi) { pickGuide(true) },
                LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = dp(8) },
            )
        }
        val carryRow = LinearLayout(this).apply {
            visibility = shown(guideWithTemi)
            addView(modeToggle(R.string.carry_hand, carry == Carry.HAND) { pickCarry(Carry.HAND) })
            addView(
                modeToggle(
                    R.string.carry_pocket,
                    carry == Carry.POCKET
                ) { pickCarry(Carry.POCKET) },
                LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = dp(8) },
            )
        }
        return listOf(
            text(Ui.CAPTION, Ui.INK_SECONDARY).apply { setText(R.string.guide_title) }
                .withMargins(top = 12),
            guideRow.withMargins(top = 6),
            carryRow.withMargins(top = 8),
        )
    }

    private fun pickGuide(withTemi: Boolean) {
        guideWithTemi = withTemi
        renderPreviewSheet()
    }

    private fun pickCarry(next: Carry) {
        carry = next
        renderPreviewSheet()
    }

    /** Starts the escort for the route on screen, if the walker chose temi. */
    private fun startTemi() {
        stopTemi()
        if (!guideWithTemi) return
        if (!RobotHub.connected) return showSnack(getString(R.string.temi_not_connected))
        val g = guide ?: return
        val graph0 = graph ?: return
        val pxPerMeter = stepK / stride
        // The simulator starts each escort at START, next to the walker.
        if (RobotHub.setup.simulator) {
            RobotHub.connect(graph0.nodes.getValue(graph0.startNodeId).position, pxPerMeter)
        }
        val alignment = RobotHub.alignment(pxPerMeter)
            ?: return showSnack(getString(R.string.temi_needs_alignment))
        RobotHub.userAt = { lastPose?.position }
        RobotHub.onSimulatedSpeech = { line -> showSnack(getString(R.string.temi_says, line)) }
        demoPaused = false
        demoPauseUntil = 0L
        escortShown = null
        val listener = object : TemiGuide.Listener {
            override fun onRobot(at: PixelPoint, bearing: Double) {
                map.robotBearing = bearing
                map.robot = at
            }

            override fun onEscort(state: EscortState, gapMeters: Double?) =
                renderEscort(state, gapMeters)

            override fun onCue(cue: EscortCue, phoneText: String) {
                val buzz = cue == EscortCue.OPEN_DOOR || cue == EscortCue.WAITING ||
                    cue == EscortCue.MEET
                voice.announce(Announcement(phoneText, if (buzz) Haptic.TURN else null))
            }
        }
        val t = TemiGuide(
            this,
            g,
            carry,
            pxPerMeter,
            alignment,
            place?.let { placeTitle(it) }.orEmpty(),
            demoDoor = !liveMode,
            listener = listener,
        )
        temi = t
        escortCard.visibility = View.VISIBLE
        renderEscort(EscortState.STARTING, null)
        t.start()
    }

    private fun stopTemi() {
        temi?.stop()
        temi = null
        map.robot = null
        escortCard.visibility = View.GONE
    }

    /** The card under the banner: what temi is doing and what the walker should do. */
    private fun renderEscort(state: EscortState, gapMeters: Double?) {
        val t = temi
        val (title, detail) = when (state) {
            EscortState.STARTING -> getString(R.string.temi_card_starting) to ""
            EscortState.LEADING -> getString(R.string.temi_card_leading) to
                if (carry == Carry.HAND && gapMeters != null) {
                    getString(R.string.temi_card_gap, gapMeters.coerceAtLeast(0.0))
                } else {
                    getString(R.string.temi_card_pocket)
                }
            EscortState.WAITING_FOR_USER ->
                getString(R.string.temi_card_waiting) to
                    getString(R.string.temi_card_waiting_detail)
            EscortState.MEETING ->
                getString(R.string.temi_card_meeting) to
                    getString(R.string.temi_card_meeting_detail)
            EscortState.DOOR ->
                getString(R.string.temi_card_door) to getString(R.string.temi_card_door_detail)
            EscortState.BLOCKED -> getString(R.string.temi_card_blocked) to getString(
                if (t?.controller?.gaveUp == true) {
                    R.string.temi_card_gave_up
                } else {
                    R.string.temi_card_blocked_detail
                },
            )
            EscortState.ARRIVED ->
                getString(R.string.temi_card_arrived) to place?.let { placeTitle(it) }.orEmpty()
        }
        escortTitle.text = title
        escortDetail.text = detail
        escortDetail.visibility = shown(detail.isNotEmpty())
        escortAction.visibility = shown(state == EscortState.DOOR)
        escortCard.background = rounded(
            if (state == EscortState.DOOR) CONF_LOW_SOFT else Ui.SURFACE,
            radiusDp = 18,
            stroke = if (state == EscortState.DOOR) CONF_LOW_EDGE else null,
        )
        escortCard.contentDescription = "$title. $detail"
        // Demo: the scripted walker opens the door a moment after temi asks.
        if (state == EscortState.DOOR && escortShown != EscortState.DOOR && !liveMode) {
            ticker.postDelayed({ temi?.doorOpened() }, DEMO_DOOR_MS)
        }
        escortShown = state
    }

    /**
     * Demo with temi: the walker follows temi like a person, staying just behind it, and
     * stops once halfway for a few seconds so temi's waiting can be seen.
     */
    private fun temiHoldsWalker(routePx: Double): Boolean {
        val t = temi ?: return false
        val along = progress?.progressPx ?: 0.0
        val now = SystemClock.uptimeMillis()
        if (!demoPaused && along > 0.5 * routePx) {
            demoPaused = true
            demoPauseUntil = now + DEMO_PAUSE_MS
        }
        return now < demoPauseUntil || !t.walkerMayStep(along)
    }

    // ---- Room-sign scan (#19) ----

    /**
     * Opens "Find a room sign" over the map: the camera reads room numbers, and a steady one
     * goes to the tracker, which re-anchors if the door is near where it thinks the user is.
     * Live walks only (a demo walk has no real position to fix).
     */
    private fun openSignScan() {
        if (signScan != null) return
        val g = graph ?: return
        if (monitor == null) {
            showSnack(getString(R.string.sign_scan_live_only))
            return
        }
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.CAMERA), CAMERA_PERMISSION)
            return
        }
        val reader = SignReader(g, TrackingConfig().signTextHeightMeters)
        val view = SignScanView(
            this,
            this,
            reader,
            heading = { liveHeadingRad },
            onStable = ::submitSign,
            onClose = ::closeSignScan,
        )
        signScan = view
        root.addView(view, FrameLayout.LayoutParams(MATCH, MATCH))
        view.alpha = 0f
        view.animate().alpha(1f).setDuration(180).start()
        view.requestApplyInsets()
        view.start()
    }

    private fun closeSignScan() {
        val view = signScan ?: return
        signScan = null
        view.stop()
        view.animate().alpha(0f).setDuration(150).withEndAction { root.removeView(view) }.start()
    }

    /** A room read steadily: hand it to the tracker on the live worker. */
    private fun submitSign(reads: List<SignDetection>) {
        val k = lastPose?.stepLengthPx ?: stepK
        val label = reads.first().label
        // The printed number tells the tracker which side of the corridor the sign is on.
        val sighting = SignVoter.sighting(reads, SystemClock.elapsedRealtimeNanos(), k / stride)
            .copy(roomCenter = labelBoxes[label]?.center)
        val meters = reads.mapNotNull { it.distanceMeters }.sorted().let {
            it.getOrNull(
                it.size / 2
            )
        }
        live.sign(sighting) { result, pose -> onSignResult(label, meters, result, pose) }
    }

    /** Never a silent change: an accepted sign moves the dot with a message; a rejected one says why. */
    private fun onSignResult(
        label: String,
        meters: Double?,
        result: SignResult?,
        pose: PoseEstimate?
    ) {
        val view = signScan
        if (result == null) {
            closeSignScan()
            return
        }
        val at = pose?.timestampNanos ?: SystemClock.elapsedRealtimeNanos()
        logIo.execute { log?.sign(at, label, result, pose) }
        if (!result.accepted) {
            view?.showResult(label, accepted = false, tooFar = result.reason == SignOutcome.TOO_FAR)
            return
        }
        view?.showResult(label, accepted = true, tooFar = false)
        ticker.postDelayed({ closeSignScan() }, SIGN_FOUND_MS)
        // The cloud was just re-anchored: confidence starts afresh from here.
        monitor?.reset()
        showSnack(
            when {
                result.relocated -> getString(R.string.sign_scan_moved, label)
                result.headingFixRad != null -> getString(R.string.sign_scan_anchored_facing, label)
                meters != null -> getString(R.string.sign_scan_anchored, label, meters)
                else -> getString(R.string.sign_scan_anchored_near, label)
            },
        )
        if (pose != null) onPose(pose)
    }

    private fun renderBanner(
        g: RouteGuide,
        s: Double,
        k: Double,
        instruction: Instruction,
        turnAround: Boolean = false,
    ) {
        val arrived = instruction.maneuver == Maneuver.ARRIVE && instruction.stepsUntil == 0
        // A long last stretch with no turn is "Walk straight", as in Google Maps; only the
        // last few steps say the destination is ahead. The voice follows the same split.
        val straight = instruction.maneuver == Maneuver.ARRIVE &&
            instruction.stepsUntil > AnnouncerParams().prepareSteps
        bannerIcon.maneuver = if (straight) Maneuver.STRAIGHT else instruction.maneuver
        // Close to the stairs or elevator of a trip on to another floor: say the floor change.
        val floorChange = transferActionNow().takeIf {
            instruction.maneuver == Maneuver.ARRIVE && !straight
        }
        bannerTitle.update(
            when {
                floorChange != null -> floorChange
                straight -> getString(R.string.in_walk_straight)
                else -> maneuverText(instruction.maneuver, instruction.stepsUntil)
            },
        )
        val meters = NavMath.roundedMeters(instruction.stepsUntil * stride)
        val noDistance = arrived || turnAround
        bannerDistance.update(if (noDistance) "" else getString(R.string.in_step_distance, meters))
        bannerDistance.visibility = if (noDistance) View.GONE else View.VISIBLE
        bannerDetail.update(
            if (turnAround) {
                instruction.detail
            } else if (arrived) {
                place?.let { placeTitle(it) }
            } else {
                val n = instruction.stepsUntil
                val where = if (straight) {
                    CueAnnouncer.towards(instruction.detail)
                } else {
                    instruction.detail
                }
                resources.getQuantityString(R.plurals.in_banner_detail, n, where, n)
            },
        )
        banner.contentDescription = "${bannerTitle.text}, ${bannerDetail.text}"
        // "Then" preview of the maneuver after this one, when it comes soon after.
        val index = g.cues.indexOfFirst { it.distancePx > s }
        val upcoming = g.cues.getOrNull(index)
        val after = g.cues.getOrNull(index + 1)
        val gap = if (upcoming != null && after != null) {
            after.distancePx - upcoming.distancePx
        } else {
            null
        }
        val soon = gap != null && gap / k < THEN_WITHIN_STEPS && !turnAround
        thenStrip.visibility = if (soon && !arrived) View.VISIBLE else View.GONE
        if (soon) thenIcon.maneuver = after!!.maneuver
    }

    /**
     * The arrival-time format, looked up once: each lookup reads the 12/24-hour setting from
     * the system, 7-16 ms on the UI thread, and it ran on every footfall, so the map stalled a
     * few frames per step while walking (Pixel 7a, Nov 13).
     */
    private val arrivalFormat by lazy { DateFormat.getTimeFormat(this) }

    private fun renderEta(g: RouteGuide, s: Double, k: Double) {
        // A trip on to another floor counts the whole way: the walk there after the stairs or
        // elevator (steps at the next floor's scale, which is the same one) and, in time, the
        // climb or the wait.
        val after = transfer?.walkAfterMeters ?: 0.0
        val stepsLeft = g.remainingSteps(s, k).coerceAtLeast(0) + (after / stride).roundToInt()
        val meters = stepsLeft * stride
        val minutes = NavMath.walkingMinutes(meters + (transfer?.transferMeters ?: 0.0))
        val arrival = Date(System.currentTimeMillis() + minutes * 60_000L)
        etaText?.update(getString(R.string.in_minutes, minutes))
        val clock = arrivalFormat.format(arrival)
        etaDetail?.update(
            resources.getQuantityString(
                R.plurals.in_eta_line,
                stepsLeft,
                NavMath.roundedMeters(meters),
                stepsLeft,
                clock,
            ),
        )
        renderDevLine(k)
    }

    /** The developer readout under the ETA: k, step counts and what the walking gate ignored. */
    private fun renderDevLine(k: Double) {
        val sensors = stats
        devLine?.update(devText(k, sensors))
    }

    private fun devText(k: Double, sensors: LiveStats?): String =
        if (liveMode && sensors != null) {
            getString(
                R.string.in_dev_live,
                k,
                sensors.steps,
                getString(
                    if (sensors.usingPeaks) R.string.source_peaks else R.string.source_detector,
                ),
                sensors.skipped,
                sensors.rejected,
            )
        } else if (liveMode) {
            getString(R.string.in_dev_live_waiting, k)
        } else {
            getString(R.string.in_dev_demo, getString(scenarioLabel(demoScenario)), k)
        }

    /**
     * Sets text only when it changed. A TextView re-lays out on every set, and the banner and
     * ETA are refreshed on every footfall.
     */
    private fun TextView.update(value: CharSequence?) {
        if (text?.toString() != value?.toString()) text = value
    }

    private fun renderNavigateSheet() {
        val end =
            roundIcon(R.drawable.ic_close, Ui.INK, Ui.SURFACE_RAISED, R.string.in_end) {
                stopNavigation()
            }
        val eta = text(Ui.HEADING, ETA_GREEN, bold = true).apply {
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_NONE
        }
        val detail = text(Ui.CAPTION, Ui.INK_SECONDARY)
        val middle = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            addView(eta)
            addView(detail)
        }
        val action = if (liveMode) {
            roundIcon(R.drawable.ic_flag, Ui.ACCENT, Ui.ACCENT_SOFT, R.string.in_checkpoint) {
                beginCheckpoint()
            }
        } else {
            roundIcon(R.drawable.ic_pause, Ui.ACCENT, Ui.ACCENT_SOFT, R.string.in_pause) {
                setWalking(!walking)
            }
        }
        playButton = if (liveMode) null else action
        val sound = roundIcon(
            R.drawable.ic_volume_up,
            Ui.ACCENT,
            Ui.ACCENT_SOFT,
            R.string.in_voice_mute,
        ) { toggleVoice() }
        voiceButton = sound
        renderVoiceButton()
        val row = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(end)
            addView(middle, LinearLayout.LayoutParams(0, WRAP, 1f))
            addView(sound, LinearLayout.LayoutParams(dp(56), dp(56)).apply { marginEnd = dp(8) })
            addView(action)
        }
        val dev = text(Ui.CAPTION, Ui.INK_SECONDARY).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            alpha = 0.8f
        }
        etaText = eta
        etaDetail = detail
        devLine = dev
        // The walker can see the room before the dot reaches its door: let them end there.
        // Not on the way to the stairs or elevator of a trip to another floor.
        val found = if (transfer == null) {
            styledButton(ButtonStyle.TONAL, getString(R.string.in_found_it), R.drawable.ic_check)
                .apply {
                    setOnClickListener { foundIt() }
                    // Not at the start: it appears once the room is close ([updateFoundIt]).
                    visibility = View.GONE
                }
        } else {
            null
        }
        foundButton = found
        setSheet(
            row.withMargins(top = 4),
            *listOfNotNull(found?.withMargins(top = 12)).toTypedArray(),
            dev.withMargins(top = 8, bottom = 4),
        )
    }

    /**
     * Shows "Found it" once the room is within [FOUND_IT_METERS], or within the last half of
     * a shorter route, so it can't end a walk right at the start. Generous on purpose: the
     * dot may lag the walker, who can often see the door from a few doors away.
     */
    private fun updateFoundIt(g: RouteGuide, at: Double, k: Double) {
        val button = foundButton ?: return
        val leftMeters = (g.path.lengthPx - at).coerceAtLeast(0.0) / k * stride
        val routeMeters = g.path.lengthPx / k * stride
        val near = leftMeters <= minOf(FOUND_IT_METERS, FOUND_IT_ROUTE_SHARE * routeMeters)
        if (near == (button.visibility == View.VISIBLE)) return
        button.visibility = if (near) View.VISIBLE else View.GONE
        if (near) {
            button.alpha = 0f
            button.animate().alpha(1f).setDuration(200).start()
        }
    }

    /**
     * The walker says they found the room: finish here, wherever the dot is. The log keeps the
     * tracked position at that moment (a free check of the tracker); the map shows the room.
     */
    private fun foundIt() {
        val s = session ?: return
        if (s.phase == Phase.ARRIVED) return
        val end = guide?.path?.points?.lastOrNull() ?: return
        val tracked = lastPose ?: PoseEstimate(
            timestampNanos = SystemClock.elapsedRealtimeNanos(),
            position = end,
            headingRad = 0.0,
            edgeId = null,
            spreadPx = 0.0,
            topClusterWeight = 1.0,
            stepLengthPx = stepK,
        )
        s.onArrived()
        voice.announce(Announcement(getString(R.string.in_arrived), Haptic.ARRIVE))
        arrive(tracked, foundAt = end)
    }

    private fun toggleVoice() {
        voice.voiceOn = !voice.voiceOn
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
            .putBoolean(PREF_VOICE, voice.voiceOn)
            .apply()
        renderVoiceButton()
        showSnack(getString(if (voice.voiceOn) R.string.in_voice_on else R.string.in_voice_off))
    }

    private fun renderVoiceButton() {
        val button = voiceButton ?: return
        val on = voice.voiceOn
        button.setImageDrawable(
            icon(if (on) R.drawable.ic_volume_up else R.drawable.ic_volume_off, Ui.ACCENT),
        )
        button.contentDescription =
            getString(if (on) R.string.in_voice_mute else R.string.in_voice_unmute)
    }

    /** [foundAt]: the walker ended the walk themselves ("Found it"); the dot goes there. */
    private fun arrive(pose: PoseEstimate, foundAt: PixelPoint? = null) {
        closeSignScan()
        temi?.let { t ->
            t.onWalker(guide?.path?.lengthPx, pose.position)
            t.stop()
        }
        temi = null
        setWalking(false)
        following = false
        live.pause()
        logIo.execute { log?.arrive(pose, found = foundAt != null) }
        // Arrived: hand the dot back from the walking model to the tracker's final position.
        map.driver = null
        puckMotion = null
        liveTrail = null
        map.setPuck(foundAt ?: pose.position, durationMs = 400)
        show(Screen.ARRIVED)
        map.navigating = false
        map.setHeading(null)
        val p = place
        // The user is here now: the next walk (and the next time this map opens) starts here.
        if (p != null) applyOrigin(p)
        // At the stairs or elevator of a walk to another floor: take it, then carry on there.
        transfer?.let { change ->
            showTransfer(change)
            map.fit(guide?.path?.points.orEmpty(), northUp = true)
            return
        }
        val steps = ((guide?.path?.lengthPx ?: 0.0) / pose.stepLengthPx).roundToInt()
        val seconds = ((SystemClock.elapsedRealtime() - startedAt) / 1000).toInt()
        val elapsed = String.format(Locale.US, "%d:%02d", seconds / 60, seconds % 60)
        val done = styledButton(ButtonStyle.PRIMARY, getString(R.string.in_done)).apply {
            setOnClickListener { clearPlace() }
        }
        val logged = logFile?.let {
            text(
                Ui.CAPTION,
                Ui.INK_SECONDARY
            ).apply { text = getString(R.string.log_saved, it.name) }
        }
        setSheet(
            LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(
                    ImageView(
                        context
                    ).apply { setImageDrawable(icon(R.drawable.ic_check, ETA_GREEN, 32)) }
                )
                addView(
                    text(Ui.TITLE, bold = true).apply {
                        // An approximate end is beside the room, not at its door.
                        val near = p?.approximate == true
                        setText(if (near) R.string.in_arrived_near else R.string.in_arrived)
                        markHeading()
                    },
                    LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = dp(12) },
                )
            },
            text(Ui.HEADING).apply { text = p?.let { placeTitle(it) } }.withMargins(top = 8),
            *listOfNotNull(
                p?.takeIf { it.approximate }?.let {
                    text(Ui.BODY, Ui.INK_SECONDARY).apply {
                        setText(R.string.in_arrived_near_detail)
                    }.withMargins(top = 4)
                },
            ).toTypedArray(),
            text(Ui.CAPTION, Ui.INK_SECONDARY).apply {
                text = resources
                    .getQuantityString(R.plurals.in_arrived_detail, steps, steps, elapsed)
            }.withMargins(top = 2),
            *listOfNotNull(logged?.withMargins(top = 4)).toTypedArray(),
            done.withMargins(top = 16, bottom = 4),
        )
        map.fit(guide?.path?.points.orEmpty(), northUp = true)
    }

    private fun setWalking(on: Boolean) {
        val active = guide?.path
        walking = on && active != null && walk?.finished(active) == false
        ticker.removeCallbacks(tick)
        if (walking) ticker.post(tick)
        playButton?.let { button ->
            button.setImageDrawable(
                icon(if (walking) R.drawable.ic_pause else R.drawable.ic_play, Ui.ACCENT)
            )
            button.contentDescription =
                getString(if (walking) R.string.in_pause else R.string.in_play)
        }
    }

    // ---- Checkpoints (live) ----

    private fun beginCheckpoint() {
        show(Screen.CHECKPOINT)
        hintTitle.setText(R.string.in_checkpoint_title)
        hintBody.setText(R.string.in_checkpoint_body)
        map.flatten()
        map.onMapTap = { truth ->
            recordCheckpoint(truth)
            endCheckpoint()
        }
    }

    private fun endCheckpoint() {
        map.onMapTap = null
        show(Screen.NAVIGATE)
        map.startFollowing(IndoorMapView.Follow.HEADING)
    }

    private fun recordCheckpoint(truth: PixelPoint) {
        val g = graph ?: return
        val pose = session?.pose ?: return
        checkpoints += 1
        val result = g.checkpoint("C$checkpoints", pose, truth, stride, corridors)
        map.checkpoints = map.checkpoints + truth
        val now = SystemClock.elapsedRealtimeNanos()
        logIo.execute { log?.checkpoint(now, result) }
        val verdict =
            getString(if (result.sameCorridor) R.string.same_corridor else R.string.other_corridor)
        showSnack(getString(R.string.checkpoint_result, result.label, result.errorMeters, verdict))
    }

    /**
     * [traceName]: the walk's raw sensor recording, noted in the log so the two can be matched.
     */
    private fun openLog(
        mode: String,
        destination: String,
        facingRad: Double,
        traceName: String? = null,
    ) {
        val dir = getExternalFilesDir("sessions") ?: File(filesDir, "sessions")
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val file = File(dir, "session-$stamp-$mode-$destination.csv")
        logFile = file
        val now = SystemClock.elapsedRealtimeNanos()
        logIo.execute {
            log?.close()
            log = runCatching {
                dir.mkdirs()
                SessionLog(file.bufferedWriter()).apply {
                    start(now, mode, destination, facingRad, stepK)
                    traceName?.let { trace(now, it) }
                }
            }.getOrNull()
        }
    }

    // ---- Live / demo mode ----

    private fun toggleMode() {
        if (liveMode) return setLiveMode(false)
        if (!live.hasHeadingSensor) return showSnack(getString(R.string.no_heading_sensor))
        if (Build.VERSION.SDK_INT >= 29 && !live.hasStepPermission) {
            requestPermissions(arrayOf(Manifest.permission.ACTIVITY_RECOGNITION), STEP_PERMISSION)
            return
        }
        setLiveMode(true)
    }

    private fun setLiveMode(on: Boolean) {
        liveMode = on
        // Warm the sensors early so heading has settled by the time the user faces a corridor.
        if (on) live.start() else live.stop()
        modeChip.text = getString(modeChipText(on))
        modeChip.contentDescription = getString(
            R.string.mode_description,
            modeChip.text,
            getString(if (on) R.string.mode_demo else R.string.mode_live),
        )
        if (screen == Screen.PREVIEW) renderPreviewSheet()
    }

    /**
     * Outside navigation the compass turns the map north up. While navigating it toggles
     * between the tilted heading-up view and a flat north-up view that still follows the user.
     */
    private fun toggleCompass() {
        if (screen != Screen.NAVIGATE) return map.resetNorth()
        recenter.visibility = View.GONE
        if (map.follow == IndoorMapView.Follow.HEADING) {
            map.resetNorth()
            compass.contentDescription = getString(R.string.in_compass_follow)
        } else {
            map.startFollowing(IndoorMapView.Follow.HEADING)
            compass.contentDescription = getString(R.string.in_compass)
        }
    }

    /** While navigating, offers the way back to the heading-up view the user just left. */
    private fun showRecenter() {
        if (screen != Screen.NAVIGATE || recenter.visibility == View.VISIBLE) return
        recenter.visibility = View.VISIBLE
        recenter.alpha = 0f
        recenter.animate().alpha(1f).setDuration(160).start()
    }

    // ---- Layout ----

    private fun buildLayout(): View {
        map = IndoorMapView(this).apply {
            contentDescription = getString(R.string.in_map_description_generic)
            onUserMoved = { showRecenter() }
            onRotationChanged = { deg ->
                compassNeedle.rotation = deg
                // While navigating the compass is the 2D / 3D toggle, so it never hides.
                val turned = kotlin.math.abs(deg) > 2f || screen == Screen.NAVIGATE
                val want = if (turned) View.VISIBLE else View.GONE
                if (compass.visibility != want) compass.visibility = want
            }
        }

        // Search bar: back, a tap target that opens search, and the Demo / Live chip.
        modeChip = text(Ui.CAPTION, Ui.ACCENT, bold = true).apply {
            setText(R.string.in_mode_chip_demo)
            gravity = Gravity.CENTER
            minWidth = dp(64)
            minHeight = dp(36)
            setPadding(dp(12), 0, dp(12), 0)
            background = pressable(rounded(Ui.ACCENT_SOFT, radiusDp = 18))
            setOnClickListener { toggleMode() }
        }
        searchBar = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = rounded(Ui.SURFACE, radiusDp = 28)
            elevation = dpf(6f)
            setPadding(dp(4), 0, dp(10), 0)
            // One step back, like the system back gesture: an open place closes first, and
            // only the plain map leaves for Home (it used to leave from any screen).
            addView(
                backButton(Ui.INK) { backHandler.handleOnBackPressed() },
                LinearLayout.LayoutParams(dp(48), dp(48)),
            )
            addView(
                text(Ui.BODY, Ui.INK_SECONDARY).apply {
                    searchLabel = this
                    setText(R.string.in_search_hint)
                    gravity = Gravity.CENTER_VERTICAL
                    minHeight = dp(56)
                    setStartIcon(R.drawable.ic_search, Ui.INK_SECONDARY)
                    compoundDrawablePadding = dp(12)
                    background = pressable(rounded(Color.TRANSPARENT, radiusDp = 24))
                    setOnClickListener { show(Screen.SEARCH) }
                },
                LinearLayout.LayoutParams(0, dp(56), 1f).apply { marginStart = dp(4) },
            )
            addView(modeChip)
        }

        chips = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            clipToPadding = false
            // A scrolling row clips to itself: room on every side for the chips' shadows,
            // reached over the top area's margin (see addView(chips)) so they stay in place.
            setPadding(dp(12), dp(10), dp(12), dp(12))
            addView(
                LinearLayout(context).apply {
                    listOf(
                        Triple(PlaceKind.EXIT, R.drawable.ic_exit, R.string.in_nearest_exit),
                        Triple(PlaceKind.ELEVATOR, R.drawable.ic_elevator, R.string.in_elevator),
                        Triple(PlaceKind.AED, R.drawable.ic_heart, R.string.in_aed),
                    ).forEach { (kind, iconId, label) ->
                        val view = chip(iconId, label) { openNearest(kind) }
                        // Hidden until the map loads and shows it has one of these.
                        view.visibility = View.GONE
                        featureChips[kind] = view
                        addView(
                            view,
                            LinearLayout.LayoutParams(WRAP, WRAP).apply { marginEnd = dp(8) },
                        )
                    }
                    // Restroom: one chip beside Elevator; the user picks men's or women's.
                    val restroom = chip(R.drawable.ic_restroom, R.string.in_restroom) {}
                    restroom.setOnClickListener { openRestroomChooser() }
                    restroom.visibility = View.GONE
                    featureChips[PlaceKind.RESTROOM_MEN] = restroom
                    addView(
                        restroom,
                        LinearLayout.LayoutParams(WRAP, WRAP).apply { marginEnd = dp(8) },
                    )
                    addView(
                        chip(R.drawable.ic_my_location, R.string.in_start_chip) {
                            openStartChooser()
                        },
                        LinearLayout.LayoutParams(WRAP, WRAP).apply { marginEnd = dp(8) },
                    )
                },
            )
        }

        // Route card: from / to, like a directions header.
        routeTo = text(Ui.BODY, bold = true)
        routeCard = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = rounded(Ui.SURFACE, radiusDp = 20)
            elevation = dpf(6f)
            setPadding(dp(4), dp(10), dp(16), dp(10))
            addView(
                backButton(Ui.INK) {
                    backHandler.handleOnBackPressed()
                },
                LinearLayout.LayoutParams(dp(48), dp(48))
            )
            addView(
                LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(
                        endpointRow(
                            dotIcon(IndoorMapView.PUCK_BLUE),
                            text(Ui.BODY).apply {
                                setText(R.string.in_your_location)
                                routeFrom = this
                            }
                        )
                    )
                    addView(
                        View(context).apply { setBackgroundColor(Ui.BORDER) },
                        LinearLayout.LayoutParams(MATCH, dp(1)).apply {
                            topMargin = dp(6)
                            bottomMargin = dp(6)
                            marginStart = dp(32)
                        },
                    )
                    addView(
                        endpointRow(
                            ImageView(context).apply {
                                setImageDrawable(
                                    icon(R.drawable.ic_place, IndoorMapView.PIN_RED, 20),
                                )
                            },
                            routeTo
                        )
                    )
                },
                LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = dp(4) },
            )
        }

        // Turn-by-turn banner.
        bannerIcon = ManeuverView(this)
        bannerSpinner = ProgressBar(this).apply {
            isIndeterminate = true
            indeterminateTintList = android.content.res.ColorStateList.valueOf(Color.WHITE)
            visibility = View.GONE
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        bannerDistance = text(Ui.BODY, Color.WHITE, bold = true).apply { gravity = Gravity.CENTER }
        bannerTitle = text(Ui.TITLE, Color.WHITE, bold = true).apply {
            maxLines = 2
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        bannerDetail = text(Ui.BODY, Color.argb(225, 255, 255, 255)).apply { maxLines = 2 }
        thenIcon = ManeuverView(this)
        thenStrip = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = rounded(BANNER_DARK, radiusDp = 14)
            setPadding(dp(16), dp(8), dp(16), dp(8))
            visibility = View.GONE
            addView(text(Ui.BODY, Color.WHITE, bold = true).apply { setText(R.string.in_then) })
            addView(thenIcon, square(24).apply { marginStart = dp(8) })
        }
        banner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            addView(
                LinearLayout(context).apply {
                    bannerCard = this
                    gravity = Gravity.CENTER_VERTICAL
                    background = rounded(BANNER_GREEN, radiusDp = 20)
                    elevation = dpf(6f)
                    setPadding(dp(16), dp(16), dp(20), dp(16))
                    addView(
                        LinearLayout(context).apply {
                            orientation = LinearLayout.VERTICAL
                            gravity = Gravity.CENTER_HORIZONTAL
                            addView(bannerIcon, LinearLayout.LayoutParams(dp(56), dp(56)))
                            addView(bannerSpinner, LinearLayout.LayoutParams(dp(40), dp(40)))
                            addView(bannerDistance)
                        },
                        LinearLayout.LayoutParams(dp(72), WRAP),
                    )
                    addView(
                        LinearLayout(context).apply {
                            orientation = LinearLayout.VERTICAL
                            addView(bannerTitle)
                            addView(bannerDetail, wide().apply { topMargin = dp(2) })
                        },
                        LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = dp(12) },
                    )
                },
            )
            addView(
                thenStrip,
                LinearLayout.LayoutParams(WRAP, WRAP).apply {
                    topMargin = dp(6)
                    marginStart = dp(8)
                },
            )
        }

        confidenceDot = View(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(ETA_GREEN)
            }
        }
        confidenceTitle = text(Ui.CAPTION, bold = true)
        confidenceDetail = text(Ui.CAPTION, CONF_LOW_INK).apply { visibility = View.GONE }
        escortTitle = text(Ui.BODY, bold = true)
        escortDetail = text(Ui.CAPTION, Ui.INK_SECONDARY)
        escortAction = text(Ui.BODY, Ui.ON_ACCENT, bold = true).apply {
            setText(R.string.temi_door_open)
            gravity = Gravity.CENTER
            minHeight = dp(Ui.TOUCH_DP)
            setPadding(dp(16), 0, dp(16), 0)
            background = pressable(rounded(Ui.ACCENT, radiusDp = 24))
            visibility = View.GONE
            setOnClickListener { temi?.doorOpened() }
        }
        escortCard = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            elevation = dpf(4f)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            minimumHeight = dp(56)
            visibility = View.GONE
            background = rounded(Ui.SURFACE, radiusDp = 18)
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            addView(
                ImageView(context).apply {
                    setImageDrawable(icon(R.drawable.ic_robot, Color.WHITE, 22))
                    scaleType = ImageView.ScaleType.CENTER
                    background = rounded(IndoorMapView.ROBOT_TEAL, radiusDp = 18)
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                },
                square(36),
            )
            addView(
                LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(escortTitle)
                    addView(escortDetail)
                },
                LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = dp(12) },
            )
            addView(
                escortAction,
                LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = dp(8) },
            )
        }
        confidenceAction = text(Ui.CAPTION, Ui.ON_ACCENT, bold = true).apply {
            setText(R.string.conf_scan_action)
            gravity = Gravity.CENTER
            minHeight = dp(32)
            setPadding(dp(14), 0, dp(14), 0)
            background = rounded(Ui.ACCENT, radiusDp = 16)
            visibility = View.GONE
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        confidenceChip = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            setOnClickListener { openSignScan() }
            elevation = dpf(4f)
            setPadding(dp(14), dp(8), dp(16), dp(8))
            minimumHeight = dp(36)
            visibility = View.GONE
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            addView(confidenceDot, square(10))
            addView(
                LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(confidenceTitle)
                    addView(confidenceDetail)
                },
                LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = dp(10) },
            )
            addView(
                confidenceAction,
                LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = dp(12) },
            )
        }

        hintTitle = text(Ui.HEADING, bold = true)
        hintBody = text(Ui.CAPTION, Ui.INK_SECONDARY)
        hintCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(Ui.SURFACE, radiusDp = 20)
            elevation = dpf(6f)
            setPadding(dp(20), dp(16), dp(20), dp(16))
            visibility = View.GONE
            addView(hintTitle)
            addView(hintBody, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(4) })
        }

        compassNeedle = CompassView(this)
        compass = FrameLayout(this).apply {
            background = pressable(rounded(Ui.SURFACE, radiusDp = 24))
            elevation = dpf(4f)
            visibility = View.GONE
            contentDescription = getString(R.string.in_compass)
            isClickable = true
            setOnClickListener { toggleCompass() }
            addView(compassNeedle, FrameLayout.LayoutParams(dp(28), dp(28), Gravity.CENTER))
        }
        val layers = fab(R.drawable.ic_layers, Ui.INK_SECONDARY, R.string.in_layers) {
            map.posterColors = !map.posterColors
            showSnack(
                getString(
                    if (map.posterColors) R.string.in_layer_poster else R.string.in_layer_plan
                )
            )
        }
        val sideButtons = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.END
            // A building's floors, above the map's other buttons (as maps apps do indoors).
            building?.let { b ->
                val picker = buildFloorPicker(b)
                floorPicker = picker
                addView(
                    picker,
                    LinearLayout.LayoutParams(WRAP, WRAP).apply {
                        bottomMargin = dp(12)
                    },
                )
            }
            addView(layers, LinearLayout.LayoutParams(dp(48), dp(48)))
            addView(
                fab(R.drawable.ic_robot, Ui.ACCENT, R.string.paired_pair) { onTemiButton() },
                LinearLayout.LayoutParams(dp(48), dp(48)).apply { topMargin = dp(12) },
            )
            addView(compass, LinearLayout.LayoutParams(dp(48), dp(48)).apply { topMargin = dp(12) })
        }

        topArea = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipToPadding = false
            setPadding(dp(12), dp(8), dp(12), dp(8))
            addView(searchBar, LinearLayout.LayoutParams(MATCH, dp(56)))
            addView(
                chips,
                LinearLayout.LayoutParams(MATCH, WRAP).apply {
                    marginStart = -dp(12)
                    marginEnd = -dp(12)
                    bottomMargin = -dp(6)
                },
            )
            addView(routeCard)
            addView(banner)
            addView(escortCard, wide().apply { topMargin = dp(8) })
            addView(temiPairCard(), wide().apply { topMargin = dp(8) })
            addView(
                confidenceChip,
                LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = dp(8) },
            )
            addView(hintCard)
            addView(sideButtons, wide().apply { topMargin = dp(12) })
            padForSystemBars(bottom = false)
        }

        // Bottom: re-center and my-location above a white sheet.
        recenter = text(Ui.BODY, Ui.ACCENT, bold = true).apply {
            setText(R.string.in_recenter)
            gravity = Gravity.CENTER_VERTICAL
            minHeight = dp(Ui.TOUCH_DP)
            setPadding(dp(16), 0, dp(20), 0)
            background = pressable(rounded(Ui.SURFACE, radiusDp = 24))
            elevation = dpf(4f)
            setStartIcon(R.drawable.ic_navigation, Ui.ACCENT)
            compoundDrawablePadding = dp(8)
            visibility = View.GONE
            setOnClickListener {
                visibility = View.GONE
                map.startFollowing(IndoorMapView.Follow.HEADING)
            }
        }
        locate = fab(R.drawable.ic_my_location, Ui.ACCENT, R.string.in_my_location) {
            if (map.hasPuck) map.startFollowing(IndoorMapView.Follow.POSITION)
        }
        val floating = FrameLayout(this).apply {
            setPadding(dp(12), 0, dp(12), dp(12))
            clipToPadding = false
            addView(recenter, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.START or Gravity.BOTTOM))
            addView(locate, FrameLayout.LayoutParams(dp(56), dp(56), Gravity.END or Gravity.BOTTOM))
        }
        snack = text(Ui.CAPTION, Color.WHITE).apply {
            background = rounded(Ui.INK, radiusDp = 8)
            setPadding(dp(16), dp(14), dp(16), dp(14))
            elevation = dpf(6f)
            visibility = View.GONE
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        sheet = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = topRounded(Ui.SURFACE, 28)
            elevation = dpf(12f)
            setPadding(dp(20), dp(8), dp(20), dp(16))
            padForSystemBars(top = false)
        }
        bottomArea = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipToPadding = false
            clipChildren = false
            addView(
                snack,
                LinearLayout.LayoutParams(MATCH, WRAP).apply {
                    marginStart = dp(12)
                    marginEnd = dp(12)
                    bottomMargin = dp(8)
                },
            )
            addView(floating, LinearLayout.LayoutParams(MATCH, WRAP))
            addView(sheet, LinearLayout.LayoutParams(MATCH, WRAP))
        }

        searchPanel = buildSearchPanel()

        // Keeps the status bar readable where the map slides under it.
        val scrim = View(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(
                    Ui.BACKGROUND and 0x00FFFFFF or (200 shl 24),
                    Ui.BACKGROUND and 0x00FFFFFF,
                ),
            )
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            ViewCompat.setOnApplyWindowInsetsListener(this) { v, insets ->
                val top = insets.getInsets(WindowInsetsCompat.Type.statusBars()).top
                v.layoutParams = v.layoutParams.apply { height = top + dp(24) }
                insets
            }
        }
        root = FrameLayout(this).apply {
            setBackgroundColor(IndoorMapView.GROUND)
            addView(map, FrameLayout.LayoutParams(MATCH, MATCH))
            addView(scrim, FrameLayout.LayoutParams(MATCH, 0, Gravity.TOP))
            addView(topArea, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.TOP))
            addView(bottomArea, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.BOTTOM))
            addView(searchPanel, FrameLayout.LayoutParams(MATCH, MATCH))
        }
        // The camera centres in the gap between the top cards and the sheet.
        val relayout = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            map.setInsets(
                topArea.top + topCardsBottom(),
                root.height - (bottomArea.top + sheet.top)
            )
        }
        topArea.addOnLayoutChangeListener(relayout)
        bottomArea.addOnLayoutChangeListener(relayout)
        letShadowsShow(root)
        return root
    }

    /**
     * Cards and buttons float over the map with shadows, which a container would otherwise
     * cut at its edges: none on this screen clips its children, so no shadow is cut off.
     */
    private fun letShadowsShow(view: View) {
        if (view !is ViewGroup) return
        // A scrolling list must still clip what is scrolled out of it; only its padding opens.
        val scrolls = view is ScrollView || view is HorizontalScrollView
        if (!scrolls) view.clipChildren = false
        view.clipToPadding = false
        for (i in 0 until view.childCount) letShadowsShow(view.getChildAt(i))
    }

    /** Bottom of the last visible card in the top area; the side buttons float over the map. */
    private fun topCardsBottom(): Int {
        var bottom = topArea.paddingTop
        for (i in 0 until topArea.childCount - 1) {
            val c = topArea.getChildAt(i)
            if (c.visibility == View.VISIBLE) bottom = c.bottom
        }
        return bottom + dp(8)
    }

    private fun buildSearchPanel(): LinearLayout {
        searchField = EditText(this).apply {
            hint = getString(R.string.in_search_field)
            textSize = Ui.BODY
            setTextColor(Ui.INK)
            setHintTextColor(Ui.INK_SECONDARY)
            background = null
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            addTextChangedListener(
                object : TextWatcher {
                    override fun beforeTextChanged(
                        s: CharSequence?,
                        start: Int,
                        count: Int,
                        after: Int
                    ) = Unit

                    override fun onTextChanged(
                        s: CharSequence?,
                        start: Int,
                        before: Int,
                        count: Int,
                    ) = Unit

                    override fun afterTextChanged(s: Editable?) =
                        renderResults(s?.toString().orEmpty())
                },
            )
            setOnEditorActionListener { _, action, event ->
                val enter = event?.keyCode == KeyEvent.KEYCODE_ENTER &&
                    event.action == KeyEvent.ACTION_DOWN
                if (action == EditorInfo.IME_ACTION_SEARCH || enter) {
                    search?.search(text.toString())?.firstOrNull()?.let { openPlace(it.place) }
                    true
                } else {
                    false
                }
            }
        }
        searchClear = ImageButton(this).apply {
            setImageDrawable(icon(R.drawable.ic_close, Ui.INK_SECONDARY))
            background = pressable(rounded(Color.TRANSPARENT, radiusDp = 24))
            contentDescription = getString(R.string.in_clear)
            visibility = View.INVISIBLE
            setOnClickListener { searchField.setText("") }
        }
        val field = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = rounded(Ui.SURFACE, radiusDp = 28)
            elevation = dpf(2f)
            setPadding(dp(4), 0, dp(4), 0)
            addView(
                backButton(Ui.INK) {
                    backHandler.handleOnBackPressed()
                },
                LinearLayout.LayoutParams(dp(48), dp(48))
            )
            addView(
                searchField,
                LinearLayout.LayoutParams(0, dp(56), 1f).apply { marginStart = dp(4) }
            )
            addView(searchClear, LinearLayout.LayoutParams(dp(48), dp(48)))
        }
        results = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val list = ScrollView(this).apply {
            clipToPadding = false
            addView(results)
        }
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Ui.SURFACE)
            visibility = View.GONE
            isClickable = true
            setPadding(dp(12), dp(8), dp(12), 0)
            addView(field, LinearLayout.LayoutParams(MATCH, dp(56)))
            addView(list, LinearLayout.LayoutParams(MATCH, 0, 1f).apply { topMargin = dp(8) })
            ViewCompat.setOnApplyWindowInsetsListener(this) { v, insets ->
                val bars = insets.getInsets(
                    WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime()
                )
                v.setPadding(dp(12) + bars.left, dp(8) + bars.top, dp(12) + bars.right, bars.bottom)
                insets
            }
        }
    }

    // ---- Small view helpers ----

    private fun handle(): View = View(this).apply {
        background = rounded(Ui.BORDER, radiusDp = 2)
        layoutParams = LinearLayout.LayoutParams(dp(32), dp(4)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            bottomMargin = dp(12)
        }
    }

    private fun sectionLabel(id: Int) = text(Ui.CAPTION, Ui.INK_SECONDARY, bold = true).apply {
        setText(id)
        isAllCaps = true
        letterSpacing = 0.06f
        markHeading()
        setPadding(dp(20), dp(16), dp(20), dp(4))
    }

    private fun chip(iconId: Int, label: Int, onTap: () -> Unit) = text(
        Ui.CAPTION,
        Ui.INK,
        bold = true
    ).apply {
        setText(label)
        gravity = Gravity.CENTER_VERTICAL
        minHeight = dp(Ui.TOUCH_DP)
        background = pressable(touchInset(rounded(Ui.SURFACE, radiusDp = 20)))
        // After the background: an inset background replaces the view's padding.
        setPadding(dp(12), 0, dp(16), 0)
        elevation = dpf(3f)
        setCompoundDrawablesRelative(icon(iconId, Ui.INK_SECONDARY, 18), null, null, null)
        compoundDrawablePadding = dp(8)
        setOnClickListener { onTap() }
    }

    /**
     * [shape] drawn 4 dp inside its view on each side: a control looks 40 dp but takes taps
     * across the full 48 dp Android asks for, so it keeps its compact look.
     */
    private fun touchInset(shape: android.graphics.drawable.Drawable, horizontal: Boolean = false) =
        android.graphics.drawable.InsetDrawable(
            shape,
            if (horizontal) dp(TOUCH_INSET_DP) else 0,
            dp(TOUCH_INSET_DP),
            if (horizontal) dp(TOUCH_INSET_DP) else 0,
            dp(TOUCH_INSET_DP),
        )

    private fun modeToggle(label: Int, selected: Boolean, onTap: () -> Unit) =
        text(Ui.CAPTION, if (selected) Ui.ACCENT else Ui.INK_SECONDARY, bold = true).apply {
            setText(label)
            gravity = Gravity.CENTER
            minHeight = dp(Ui.TOUCH_DP)
            background = pressable(
                touchInset(
                    if (selected) {
                        rounded(Ui.ACCENT_SOFT, radiusDp = 20)
                    } else {
                        rounded(Ui.SURFACE, radiusDp = 20, stroke = Ui.BORDER)
                    },
                ),
            )
            setPadding(dp(16), 0, dp(16), 0)
            isSelected = selected
            setOnClickListener { onTap() }
        }

    private fun fab(iconId: Int, tint: Int, description: Int, onTap: () -> Unit) = ImageButton(
        this
    ).apply {
        setImageDrawable(icon(iconId, tint))
        background = pressable(rounded(Ui.SURFACE, radiusDp = 28))
        elevation = dpf(4f)
        contentDescription = getString(description)
        setOnClickListener { onTap() }
    }

    private fun roundIcon(iconId: Int, tint: Int, fill: Int, description: Int, onTap: () -> Unit) =
        ImageButton(this).apply {
            setImageDrawable(icon(iconId, tint))
            background = pressable(rounded(fill, radiusDp = 28))
            contentDescription = getString(description)
            layoutParams = LinearLayout.LayoutParams(dp(56), dp(56))
            setOnClickListener { onTap() }
        }

    private fun backButton(tint: Int, onTap: () -> Unit) = ImageButton(this).apply {
        setImageDrawable(icon(R.drawable.ic_arrow_back, tint))
        background = pressable(rounded(Color.TRANSPARENT, radiusDp = 24))
        contentDescription = getString(R.string.nav_back)
        setOnClickListener { onTap() }
    }

    private fun iconBubble(iconId: Int, tint: Int, fill: Int) = ImageView(this).apply {
        setImageDrawable(icon(iconId, tint, 20))
        scaleType = ImageView.ScaleType.CENTER
        background = rounded(fill, radiusDp = 20)
        layoutParams = LinearLayout.LayoutParams(dp(40), dp(40))
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    private fun dotIcon(color: Int) = View(this).apply {
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(color)
            setStroke(dp(2), Color.WHITE)
        }
    }

    private fun endpointRow(iconView: View, label: TextView) = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        val size = if (iconView is ImageView) 20 else 14
        addView(
            iconView,
            LinearLayout.LayoutParams(
                dp(size),
                dp(size)
            ).apply { marginStart = dp((20 - size) / 2 + 4) },
        )
        addView(
            label,
            LinearLayout.LayoutParams(0, WRAP, 1f).apply {
                marginStart = dp(12 + (20 - size) / 2)
            }
        )
    }

    private fun topRounded(color: Int, radiusDp: Int) = GradientDrawable().apply {
        setColor(color)
        val r = dpf(radiusDp.toFloat())
        cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
    }

    private fun showSnack(message: String) {
        ticker.removeCallbacks(hideSnack)
        snack.text = message
        snack.animate().cancel()
        snack.visibility = View.VISIBLE
        snack.alpha = 0f
        snack.translationY = dpf(8f)
        snack.animate().alpha(1f).translationY(0f).setDuration(180).start()
        ticker.postDelayed(hideSnack, SNACK_MS)
    }

    private fun <T : View> T.withMargins(
        top: Int = 0,
        bottom: Int = 0,
        start: Int = 0,
        end: Int = 0,
    ): T {
        val params = layoutParams as? LinearLayout.LayoutParams
        layoutParams = (params ?: LinearLayout.LayoutParams(MATCH, WRAP)).apply {
            topMargin = dp(top)
            bottomMargin = dp(bottom)
            marginStart = dp(start)
            marginEnd = dp(end)
        }
        return this
    }

    // ---- Text ----

    private fun placeTitle(p: Place): String = when (p.kind) {
        PlaceKind.ROOM -> getString(R.string.in_room_title, p.label)
        PlaceKind.EXIT -> getString(R.string.in_exit_title)
        PlaceKind.ELEVATOR -> getString(R.string.in_elevator_title)
        PlaceKind.STAIRS -> getString(R.string.in_stairs_title)
        PlaceKind.AED -> getString(R.string.in_aed_title)
        PlaceKind.RESTROOM_MEN -> getString(
            if (p.nodeIds.any(accessibleRestrooms()::contains)) {
                R.string.in_restroom_men_accessible
            } else {
                R.string.in_restroom_men
            },
        )
        PlaceKind.RESTROOM_WOMEN -> getString(
            if (p.nodeIds.any(accessibleRestrooms()::contains)) {
                R.string.in_restroom_women_accessible
            } else {
                R.string.in_restroom_women
            },
        )
        PlaceKind.RESTROOM_ACCESSIBLE -> getString(R.string.in_restroom_accessible)
    }

    private fun placeKind(p: Place, all: List<Place> = places): String {
        if (p.kind == PlaceKind.ROOM) {
            // The same number on several rooms: say which one this is.
            all.neighbourOf(p)?.takeIf { p.shared }?.let {
                return getString(R.string.in_near_room, roomKind(), it)
            }
            return if (p.approximate) {
                getString(R.string.in_room_approximate, roomKind())
            } else {
                roomKind()
            }
        }
        // A building's stairs and elevators say where they go.
        connectorAt(p)?.let { c ->
            val others = c.stops.keys.filter { it != floor?.id }
                .mapNotNull { building?.floor(it) }
                .sortedBy { it.level }
                .joinToString(", ") { ordinalFloor(it.level) }
            return getString(R.string.in_connector_kind, others)
        }
        val near = graph?.nearestRoomLabel(p.position)
        val base = mapName ?: getString(R.string.in_feature_kind)
        return if (near == null) base else getString(R.string.in_near_room, base, near)
    }

    /** The building's stairs or elevator that [p] (a stairs or elevator place) is a stop of. */
    private fun connectorAt(p: Place): Connector? {
        val f = floor ?: return null
        if (p.kind != PlaceKind.ELEVATOR && p.kind != PlaceKind.STAIRS) return null
        return building?.connectors?.firstOrNull { it.stops[f.id] == p.nodeIds.first() }
    }

    private fun roomKind(): String =
        mapName?.let { getString(R.string.in_room_kind_saved, it) }
            ?: getString(R.string.in_room_kind)

    private fun kindIcon(kind: PlaceKind) = when (kind) {
        PlaceKind.ROOM -> R.drawable.ic_door
        PlaceKind.EXIT -> R.drawable.ic_exit
        PlaceKind.ELEVATOR -> R.drawable.ic_elevator
        PlaceKind.STAIRS -> R.drawable.ic_stairs
        PlaceKind.AED -> R.drawable.ic_heart
        PlaceKind.RESTROOM_MEN -> R.drawable.ic_man
        PlaceKind.RESTROOM_WOMEN -> R.drawable.ic_woman
        PlaceKind.RESTROOM_ACCESSIBLE -> R.drawable.ic_accessible
    }

    private fun maneuverText(m: Maneuver, stepsUntil: Int): String = getString(
        when (m) {
            Maneuver.STRAIGHT -> R.string.in_go_straight
            Maneuver.TURN_LEFT -> R.string.in_turn_left
            Maneuver.TURN_RIGHT -> R.string.in_turn_right
            Maneuver.SLIGHT_LEFT -> R.string.in_bear_left
            Maneuver.SLIGHT_RIGHT -> R.string.in_bear_right
            Maneuver.U_TURN -> R.string.in_turn_around
            Maneuver.ARRIVE ->
                if (stepsUntil == 0) R.string.in_arrived else R.string.in_destination_ahead
        },
    )

    private fun pxToMeters(px: Double, k: Double) = px / k * stride

    private fun scenarioLabel(scenario: DemoScenario) = when (scenario) {
        DemoScenario.FOLLOW -> R.string.demo_follow
        DemoScenario.WRONG_TURN -> R.string.demo_wrong_turn
        DemoScenario.WRONG_WAY -> R.string.demo_wrong_way
    }

    /**
     * A feature shortcut. Exits and AEDs open the nearest one: in a hurry, the closest is the
     * answer. Elevators differ (banks serve different wings), so with more than one on the
     * map every elevator gets a pin and a row, and the user picks.
     */
    private fun chipFor(kind: PlaceKind, kinds: Set<PlaceKind>) =
        kind in kinds ||
            (kind == PlaceKind.RESTROOM_MEN && kinds.any { it in RESTROOM_KINDS })

    /** Doors of restrooms with the wheelchair sign (each is a men's or a women's too). */
    private fun accessibleRestrooms(): Set<String> =
        places.filter { it.kind == PlaceKind.RESTROOM_ACCESSIBLE }.flatMap { it.nodeIds }.toSet()

    /** Places pinned by a chooser (restrooms, elevators): a tap on a pin opens its place. */
    private var choicePlaces: List<Place> = emptyList()

    /**
     * The Restroom chip: Men or Women (and, as a switch, wheelchair accessible only) picks
     * which restrooms to show; every one on this floor that matches is pinned and listed,
     * nearest first. A row or a pin opens that restroom. The choice is remembered.
     */
    private fun openRestroomChooser() {
        val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        val accessibleOnly = prefs.getBoolean(PREF_RESTROOM_ACCESSIBLE, false)
        val kind = prefs.getString(PREF_RESTROOM, null)
            ?.let { name -> RESTROOM_KINDS.firstOrNull { it.name == name } }
            ?: PlaceKind.RESTROOM_MEN
        val accessible = accessibleRestrooms()
        val shown = places.filter {
            it.kind == kind && (!accessibleOnly || it.nodeIds.any(accessible::contains))
        }.sortedBy { walkPx[it.key] ?: Double.MAX_VALUE }
        stopNavigation(toBrowse = false)
        place = null
        map.route = emptyList()
        clearRoomTint()
        map.pin = null
        map.pinLabel = null
        choicePlaces = shown
        map.choicePins = shown.map { it.position }
        show(Screen.PLACE)
        if (shown.isNotEmpty()) map.fit(shown.map { it.position })
        // Men | Women: two halves of one control, the chosen one filled.
        fun segment(k: PlaceKind) = LinearLayout(this).apply {
            val on = k == kind
            val men = k == PlaceKind.RESTROOM_MEN
            gravity = Gravity.CENTER
            minimumHeight = dp(48)
            background = pressable(rounded(if (on) Ui.ACCENT else Color.TRANSPARENT, radiusDp = 14))
            val ink = if (on) Ui.ON_ACCENT else Ui.INK
            addView(
                ImageView(context).apply {
                    setImageDrawable(
                        icon(if (men) R.drawable.ic_man else R.drawable.ic_woman, ink, 20)
                    )
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                },
                LinearLayout.LayoutParams(dp(20), dp(20)),
            )
            addView(
                text(Ui.BODY, ink, bold = true).apply {
                    setText(
                        if (men) {
                            R.string.in_restroom_men_short
                        } else {
                            R.string.in_restroom_women_short
                        },
                    )
                },
                LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = dp(8) },
            )
            isSelected = on
            contentDescription = getString(
                if (men) R.string.in_restroom_men else R.string.in_restroom_women,
            )
            setOnClickListener {
                if (!on) {
                    prefs.edit().putString(PREF_RESTROOM, k.name).apply()
                    openRestroomChooser()
                }
            }
        }
        val segments = LinearLayout(this).apply {
            setPadding(dp(4), dp(4), dp(4), dp(4))
            background = rounded(Ui.SURFACE_RAISED, radiusDp = 18)
            RESTROOM_KINDS.forEachIndexed { i, k ->
                addView(
                    segment(k),
                    LinearLayout.LayoutParams(0, WRAP, 1f).apply { if (i > 0) marginStart = dp(4) },
                )
            }
        }
        // "Wheelchair accessible only": the sign and a switch, when this floor has any.
        val toggle = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(48)
            setPadding(dp(4), 0, 0, 0)
            background = pressable(rounded(Color.TRANSPARENT, radiusDp = 12))
            val switch = android.widget.Switch(context).apply {
                isChecked = accessibleOnly
                isClickable = false
                isFocusable = false
            }
            addView(
                ImageView(context).apply {
                    setImageDrawable(icon(R.drawable.ic_accessible, Ui.ACCENT, 20))
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                },
                LinearLayout.LayoutParams(dp(20), dp(20)),
            )
            addView(
                text(Ui.BODY).apply { setText(R.string.in_restroom_accessible_only) },
                LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = dp(12) },
            )
            addView(switch)
            contentDescription = getString(R.string.in_restroom_accessible_only)
            accessibilityDelegate = object : View.AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(
                    host: View,
                    info: android.view.accessibility.AccessibilityNodeInfo,
                ) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.isCheckable = true
                    info.isChecked = accessibleOnly
                }
            }
            setOnClickListener {
                prefs.edit().putBoolean(PREF_RESTROOM_ACCESSIBLE, !accessibleOnly).apply()
                openRestroomChooser()
            }
            visibility = shown(accessible.isNotEmpty())
        }
        val where = floor?.let { ordinalFloor(it.level) }
            ?: mapName
            ?: getString(R.string.in_building)
        val rows = if (shown.isEmpty()) {
            listOf(
                text(Ui.BODY, Ui.INK_SECONDARY).apply {
                    setText(R.string.in_restroom_none)
                }.withMargins(top = 8, bottom = 8),
            )
        } else {
            shown.map { resultRow(PlaceMatch(it, null)) }
        }
        setSheet(
            text(Ui.HEADING, bold = true).apply {
                setText(R.string.in_restroom)
                markHeading()
            },
            text(Ui.CAPTION, Ui.INK_SECONDARY).apply {
                text = resources.getQuantityString(
                    R.plurals.in_restroom_count,
                    shown.size,
                    shown.size,
                    where,
                )
            }.withMargins(top = 2, bottom = 12),
            segments,
            toggle.withMargins(top = 4),
            *rows.toTypedArray(),
        )
    }

    private fun openNearest(kind: PlaceKind) {
        val reachable = places.filter { it.kind == kind && walkPx[it.key] != null }
            .sortedBy { walkPx.getValue(it.key) }
        if (kind == PlaceKind.ELEVATOR && reachable.size > 1) return chooseAmong(reachable)
        search?.nearest(kind)?.let(::openPlace)
    }

    /** Pins every place in [choices] and lists them, nearest first; a pin or row opens one. */
    private fun chooseAmong(choices: List<Place>) {
        stopNavigation(toBrowse = false)
        place = null
        map.route = emptyList()
        clearRoomTint()
        map.pin = null
        map.pinLabel = null
        choicePlaces = choices
        map.choicePins = choices.map { it.position }
        show(Screen.PLACE)
        map.fit(choices.map { it.position })
        setSheet(
            text(Ui.TITLE, bold = true).apply {
                text = getString(R.string.in_choose_elevator, choices.size)
                markHeading()
            },
            text(Ui.CAPTION, Ui.INK_SECONDARY).apply {
                setText(R.string.in_choose_elevator_body)
            }.withMargins(top = 2, bottom = 8),
            *choices.map { resultRow(PlaceMatch(it, null)) }.toTypedArray(),
        )
    }

    private fun square(sizeDp: Int) = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))

    private fun wide() = LinearLayout.LayoutParams(MATCH, WRAP)

    private fun shown(visible: Boolean) = if (visible) View.VISIBLE else View.GONE

    private fun modeChipText(live: Boolean) =
        if (live) R.string.in_mode_chip_live else R.string.in_mode_chip_demo

    private fun TextView.setStartIcon(iconId: Int, tint: Int) {
        setCompoundDrawablesRelative(icon(iconId, tint, 20), null, null, null)
        compoundDrawablePadding = dp(12)
    }

    // ---- temi kiosk, paired by its QR code ----

    private fun onTemiButton() {
        if (TemiPairing.code == null) {
            startActivity(Intent(this, PairScanActivity::class.java))
            return
        }
        android.app.AlertDialog.Builder(this)
            .setTitle(R.string.paired_unpair_title)
            .setMessage(R.string.paired_unpair_body)
            .setPositiveButton(R.string.paired_unpair) { _, _ -> TemiPairing.unpair() }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /** The pairing whose walk already starts next to temi (once per scan). */
    private var temiStartFor: PairCode? = null

    /**
     * Just scanned temi's QR: the visitor stands beside it, so walks start from the corridor
     * point nearest temi, not from wherever the dot was. Once per pairing, and never mid-walk.
     */
    private fun startNextToTemi() {
        val code = TemiPairing.code ?: return
        if (temiStartFor == code) return
        val at = TemiPairing.robot?.at ?: return
        if (screen != Screen.BROWSE && screen != Screen.PLACE) return
        val base = baseGraph ?: return
        val node = base.nodes.values
            .filter { it.type in CORRIDOR_POINTS }
            .minByOrNull { it.position.distanceTo(at) } ?: return
        temiStartFor = code
        if (node.position.distanceTo(at) > MAX_TEMI_START_M * stepK / stride) return
        origin = null
        val g = base.startingAt(node.id)
        graph = g
        walkPx = distancesFrom(g, places)
        routeFrom.setText(R.string.in_next_to_temi)
        val kinds = search?.available().orEmpty()
        featureChips.forEach { (kind, view) -> view.visibility = shown(chipFor(kind, kinds)) }
        map.setPuck(node.position, durationMs = 500)
        prefs.edit().remove(originKey()).apply()
        awayAt = null
        if (screen == Screen.BROWSE) renderBrowseSheet()
        map.focus(node.position)
        showSnack(getString(R.string.in_origin_set, getString(R.string.in_next_to_temi_short)))
    }

    /** True when the paired temi serves the floor on screen. */
    private fun temiHere(): Boolean {
        val k = TemiPairing.kiosk ?: return false
        return building?.id == k.buildingId && floor?.id == k.floorId
    }

    private fun temiPairCard(): View {
        temiTitle = text(Ui.BODY, bold = true)
        temiDetail = text(Ui.CAPTION, Ui.INK_SECONDARY)
        temiActions = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        temiCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(Ui.SURFACE, radiusDp = 20)
            elevation = dpf(6f)
            setPadding(dp(16), dp(12), dp(16), dp(12))
            visibility = View.GONE
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            addView(
                LinearLayout(context).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    addView(iconBubble(R.drawable.ic_robot, Ui.ACCENT, Ui.ACCENT_SOFT))
                    addView(
                        LinearLayout(context).apply {
                            orientation = LinearLayout.VERTICAL
                            addView(temiTitle)
                            addView(temiDetail)
                        },
                        LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = dp(12) },
                    )
                },
            )
            addView(temiActions, LinearLayout.LayoutParams(MATCH, WRAP))
        }
        return temiCard
    }

    /** temi on the map, its route while it guides, and what it is doing, in the card. */
    private fun renderTemi() {
        if (!::temiCard.isInitialized) return
        val code = TemiPairing.code
        val here = temiHere()
        if (here) startNextToTemi()
        // The phone's own temi escort (dev screen) draws temi itself.
        if (temi == null) {
            val r = TemiPairing.robot.takeIf { here }
            map.robot = r?.at
            map.robotBearing = r?.bearing
        }
        val browsing = screen == Screen.BROWSE || screen == Screen.PLACE
        temiCard.visibility = shown(code != null && browsing)
        if (code == null) {
            temiStartFor = null
            clearTemiRoute()
            return
        }
        val s = TemiPairing.status
        val title = s?.title
        temiActions.removeAllViews()
        when {
            !TemiPairing.connected -> {
                temiTitle.setText(R.string.paired_lost)
                temiDetail.setText(R.string.paired_lost_detail)
            }
            !here -> {
                temiTitle.text = getString(R.string.paired_paired, code.name)
                temiDetail.setText(R.string.paired_other_floor)
            }
            s == null || s.phase == KioskPhase.IDLE -> {
                temiTitle.text = getString(R.string.paired_paired, code.name)
                temiDetail.setText(R.string.paired_idle)
            }
            s.phase == KioskPhase.CHOSEN -> {
                temiTitle.text = getString(R.string.paired_chosen, title)
                temiDetail.setText(R.string.paired_chosen_detail)
            }
            s.phase == KioskPhase.GUIDING -> {
                temiTitle.text = getString(R.string.paired_guiding, title)
                temiDetail.text = listOfNotNull(
                    s.remainingMeters?.let { getString(R.string.paired_to_go, it.roundToInt()) },
                    s.message,
                ).joinToString(" · ")
                temiAction(R.string.paired_stop, ButtonStyle.SECONDARY) {
                    TemiPairing.send(KioskMessage.Cancel)
                }
            }
            s.phase == KioskPhase.DOOR -> {
                temiTitle.setText(R.string.paired_door)
                temiDetail.setText(R.string.paired_door_detail)
                temiAction(R.string.paired_door_open, ButtonStyle.PRIMARY) {
                    TemiPairing.send(KioskMessage.Button(TemiGuide.DOOR_BUTTON))
                }
            }
            s.phase == KioskPhase.ARRIVED -> {
                temiTitle.text = getString(R.string.paired_arrived, title)
                temiDetail.setText(R.string.paired_arrived_detail)
            }
            else -> {
                temiTitle.setText(R.string.paired_returning)
                temiDetail.setText(R.string.paired_idle)
            }
        }
        // temi's route while browsing; the phone's own route wins once the user plans one.
        val route = s?.route.orEmpty()
        if (here && route.size >= 2 && browsing && TemiPairing.connected) {
            map.route = route
            map.pin = route.last()
            temiRouteShown = true
            // A new trip: show all of it once, with temi; after that the user moves the map.
            val trip = "${s?.placeKey}:${route.first()}"
            // After the floor (and the user's own place, which moves the camera) has loaded.
            if (trip != temiTrip && othersReady && map.bitmap != null) {
                temiTrip = trip
                map.fit(route + listOfNotNull(TemiPairing.robot?.at))
            }
        } else {
            clearTemiRoute()
        }
    }

    private fun clearTemiRoute() {
        if (!temiRouteShown) return
        temiRouteShown = false
        if (screen == Screen.BROWSE) {
            map.route = emptyList()
            map.pin = null
        }
    }

    private fun temiAction(label: Int, style: ButtonStyle, onTap: () -> Unit) {
        temiActions.addView(
            styledButton(style, getString(label)).apply { setOnClickListener { onTap() } },
            LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(10) },
        )
    }

    /** "Ask temi to take me": only with a paired temi on this floor that isn't busy. */
    private fun askTemiButton(p: Place, enabled: Boolean): View? {
        if (!TemiPairing.connected || !temiHere()) return null
        val phase = TemiPairing.status?.phase
        val busy = phase == KioskPhase.GUIDING || phase == KioskPhase.DOOR
        return styledButton(
            ButtonStyle.TONAL,
            getString(R.string.paired_ask),
            R.drawable.ic_robot,
        ).apply {
            isEnabled = enabled && !busy
            setOnClickListener {
                TemiPairing.send(KioskMessage.Request(p.key))
                showSnack(getString(R.string.paired_asked, placeTitle(p)))
            }
        }
    }

    companion object {
        /** temi farther than this from any corridor point: leave the start where it was. */
        private const val MAX_TEMI_START_M = 8.0
        private val CORRIDOR_POINTS = setOf(NodeType.JUNCTION, NodeType.START, NodeType.DEAD_END)

        /** Id of a [SavedMap] to navigate on; without it the bundled EH3 map opens. */
        const val EXTRA_MAP_ID = "edu.wisc.maplens.MAP_ID"

        /** A bundled building ([BuildingAssets]) and which of its floors to show. */
        const val EXTRA_BUILDING = "edu.wisc.maplens.BUILDING"
        const val EXTRA_FLOOR = "edu.wisc.maplens.FLOOR"

        /** Arriving from another floor: the stair or elevator node the user stepped out at. */
        const val EXTRA_FROM_NODE = "edu.wisc.maplens.FROM_NODE"

        /** ... and the place (key, e.g. "room:4610") on this floor they are walking to. */
        const val EXTRA_TO = "edu.wisc.maplens.TO"
        const val EXTRA_VIA = "edu.wisc.maplens.VIA"

        /**
         * Opened on the user's own floor to route to a place picked on another floor:
         * [EXTRA_GOTO_FLOOR] and the place key there, and whether to start walking at once.
         */
        const val EXTRA_GOTO_FLOOR = "edu.wisc.maplens.GOTO_FLOOR"
        const val EXTRA_GOTO = "edu.wisc.maplens.GOTO"
        const val EXTRA_GOTO_START = "edu.wisc.maplens.GOTO_START"

        /** Arriving from another floor mid-trip: carry the walk straight on, live or demo. */
        const val EXTRA_CONTINUE = "edu.wisc.maplens.CONTINUE"
        const val EXTRA_LIVE = "edu.wisc.maplens.LIVE"

        /** The live map heading on leaving the last floor: floors share a frame, so it holds. */
        const val EXTRA_HEADING = "edu.wisc.maplens.HEADING"

        /**
         * Opens floor [floor] of bundled building [buildingId] (null: the floor last used).
         * [fromNode] and [to] continue a walk that changed floors.
         */
        fun openBuilding(
            context: Context,
            buildingId: String,
            floor: String?,
            fromNode: String? = null,
            to: String? = null,
            via: ConnectorKind? = null,
            goto: Pair<String, String>? = null,
            gotoStart: Boolean = false,
            continueWalk: Boolean = false,
            live: Boolean = false,
            heading: Double? = null,
        ): Intent = Intent(context, IndoorNavActivity::class.java)
            .putExtra(EXTRA_BUILDING, buildingId)
            .apply {
                floor?.let { putExtra(EXTRA_FLOOR, it) }
                fromNode?.let { putExtra(EXTRA_FROM_NODE, it) }
                to?.let { putExtra(EXTRA_TO, it) }
                via?.let { putExtra(EXTRA_VIA, it.name) }
                goto?.let { (gotoFloor, key) ->
                    putExtra(EXTRA_GOTO_FLOOR, gotoFloor)
                    putExtra(EXTRA_GOTO, key)
                    putExtra(EXTRA_GOTO_START, gotoStart)
                }
                if (continueWalk) {
                    putExtra(EXTRA_CONTINUE, true)
                    putExtra(EXTRA_LIVE, live)
                    heading?.let { putExtra(EXTRA_HEADING, it) }
                }
            }

        /** Set when the map was saved just now, to confirm it on arrival. */
        const val EXTRA_JUST_SAVED = "edu.wisc.maplens.JUST_SAVED"

        fun open(context: Context, mapId: String): Intent =
            Intent(context, IndoorNavActivity::class.java).putExtra(EXTRA_MAP_ID, mapId)

        private const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        private const val PERF_TAG = "MapLensPerf"

        /** Facing further than this from the route's first stretch adds a turn step first. */
        private val ORIENT_MIN_RAD = Math.toRadians(40.0)

        /** From this much, the turn step says "turn around" rather than left or right. */
        private val ORIENT_AROUND_RAD = Math.toRadians(135.0)

        /** Within this of the route's way counts as facing it... */
        private val ORIENT_DONE_RAD = Math.toRadians(25.0)

        /** ...held this long, so swinging past it doesn't count. */
        private const val ORIENT_HOLD_MS = 450L

        /** While "Turn around" shows, re-check this often, once they turned this much. */
        private const val TURN_CHECK_MS = 300L
        private val TURN_CHECK_RAD = Math.toRadians(30.0)

        /** Walking this far along the route ends the turn step: they found the way. */
        private const val ORIENT_WALK_STEPS = 2.0

        /** Tap reach around an exit, elevator or AED, as a multiple of a door's. */
        private const val FEATURE_TAP_REACH = 2.5
        private const val FINGER_DP = 12f
        private const val FLOOR_PICKER_DP = 48
        private const val TOUCH_INSET_DP = 4
        private const val RESTROOM_PREFIX = "RESTROOM"
        private const val SLOW_UI_MS = 16.0
        private const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
        private const val STEP_PERMISSION = 8
        private const val CAMERA_PERMISSION = 9

        /** "Found room 3418" stays this long before the camera closes. */
        private const val SIGN_FOUND_MS = 900L

        /** Demo with temi: how long the walker stops halfway, and takes to open a door. */
        private const val DEMO_PAUSE_MS = 7_000L
        private const val DEMO_DOOR_MS = 3_000L
        private const val SNACK_MS = 3500L
        private const val THEN_WITHIN_STEPS = 25.0

        /** "Found it" shows this close to the room, m... */
        private const val FOUND_IT_METERS = 15.0

        /** ...or within this share of the route's end, whichever is nearer. */
        private const val FOUND_IT_ROUTE_SHARE = 0.5
        private const val SNAP_STEPS = 4.0
        private const val TAP_DOOR_DP = 10f
        private const val CORRIDOR_HALF_WIDTH_SHARE = 0.01
        private const val PREFS = "indoor_nav"
        private const val PREF_VOICE = "voice_on"
        private const val PREF_RESTROOM = "restroom_kind"
        private val RESTROOM_KINDS = listOf(
            PlaceKind.RESTROOM_MEN,
            PlaceKind.RESTROOM_WOMEN,
        )
        private const val PREF_RESTROOM_ACCESSIBLE = "restroom_accessible_only"

        /** Prefix of the remembered start for a map (see [originKey]). */
        private const val PREF_ORIGIN = "origin:"

        /** Rooms on other floors listed under a search, at most. */
        private const val OTHER_FLOOR_HITS = 8

        /** Starting Live from a carried heading: tries while the sensors warm, and how often. */
        private const val CARRY_TRIES = 10
        private const val CARRY_RETRY_MS = 200L

        private val ETA_GREEN get() = Ui.GUIDE_INK
        private val BANNER_GREEN get() = Ui.GUIDE
        private val BANNER_DARK get() = Ui.GUIDE_DEEP

        /** "Rerouting…": neutral dark grey, so it reads as a pause, not an instruction. */
        private val BANNER_GREY = Color.rgb(60, 64, 67)

        /** How long "Rerouting…" shows before the new route is swapped in. */
        private const val REROUTE_SHOW_MS = 900L

        /** With no way from here, wait this many steps before trying again. */
        private const val REROUTE_RETRY_STEPS = 8

        /** LOW confidence: amber dot, dark amber text on a soft amber chip. */
        private val CONF_LOW = Color.rgb(227, 116, 0)
        private val CONF_LOW_INK get() = if (Ui.dark) {
            Color.rgb(
                242,
                177,
                76
            )
        } else {
            Color.rgb(122, 62, 0)
        }
        private val CONF_LOW_SOFT get() = if (Ui.dark) {
            Color.rgb(
                46,
                37,
                22
            )
        } else {
            Color.rgb(254, 243, 224)
        }
        private val CONF_LOW_EDGE get() = if (Ui.dark) {
            Color.rgb(
                110,
                76,
                24
            )
        } else {
            Color.rgb(249, 203, 140)
        }

        /** HIGH steps in a row before the chip goes back from uncertain to on track. */
        private const val HIGH_HOLD_STEPS = 3
    }
}
