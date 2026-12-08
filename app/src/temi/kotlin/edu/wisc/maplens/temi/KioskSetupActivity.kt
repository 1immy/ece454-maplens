package edu.wisc.maplens.temi

import android.app.Activity
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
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
import edu.wisc.maplens.model.FloorGraph
import edu.wisc.maplens.model.PixelPoint
import edu.wisc.maplens.model.edgePoints
import edu.wisc.maplens.nav.IndoorMapView
import edu.wisc.maplens.robot.Anchor
import edu.wisc.maplens.robot.AutoAlign
import edu.wisc.maplens.robot.CorridorField
import edu.wisc.maplens.robot.MapAlignment
import edu.wisc.maplens.robot.OccupancyGrid
import edu.wisc.maplens.robot.RobotHub
import edu.wisc.maplens.robot.SyntheticTemiMap
import edu.wisc.maplens.rounded
import edu.wisc.maplens.styledButton
import edu.wisc.maplens.text
import java.util.concurrent.Executors
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Staff setup for the kiosk on temi, once per floor (long press on the kiosk's logo):
 * 1. **Floor**: which floor this temi serves.
 * 2. **Dock**: tap where temi's charging dock is on the poster map.
 * 3. **Line up**: MapLens reads temi's own map (temi must have mapped this floor once, with
 *    temi's Map settings) and fits it onto the poster ([AutoAlign]); temi's corridors are drawn
 *    over the poster as dots to check by eye.
 * 4. **Check** (optional): drive temi somewhere, tap where it really is. Two or more such
 *    anchors replace the automatic fit ([MapAlignment.fit]).
 * 5. **Doors**: tap corridor doors temi must ask someone to open.
 *
 * Off temi, step 3 can line up a made-up temi map, to see the whole pipeline work on a phone.
 */
class KioskSetupActivity : Activity() {
    private enum class TapMode { NONE, DOCK, ANCHOR, DOOR }

    private val work = Executors.newSingleThreadExecutor()
    private lateinit var map: IndoorMapView
    private lateinit var controls: LinearLayout
    private var building: Building? = null
    private var floor: BuildingFloor? = null
    private var graph: FloorGraph? = null
    private var imageW = 2000
    private var imageH = 1076
    private var mode = TapMode.NONE
    private var status: String? = null
    private var busy = false
    private var scroller: ScrollView? = null

    private val sdk: TemiSdkLink? get() = RobotHub.link as? TemiSdkLink

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        RobotHub.load(this)
        map = IndoorMapView(this).apply { onMapTap = ::onTap }
        controls = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(28), dp(24), dp(28), dp(24))
        }
        setContentView(
            LinearLayout(this).apply {
                setBackgroundColor(Ui.BACKGROUND)
                addView(map, LinearLayout.LayoutParams(0, -1, 1f))
                addView(
                    ScrollView(context).apply {
                        background = rounded(Ui.SURFACE, radiusDp = 0)
                        elevation = dpf(6f)
                        addView(controls)
                        scroller = this
                    },
                    LinearLayout.LayoutParams(0, -1, 0.8f),
                )
            },
        )
        loadFloor()
    }

    override fun onDestroy() {
        super.onDestroy()
        work.shutdownNow()
    }

    private fun loadFloor() {
        val s = RobotHub.setup
        work.execute {
            val r = runCatching {
                val b = BuildingAssets.load(this, s.buildingId)
                val f = b.floor(s.floorId) ?: b.floors.first()
                Triple(b, f, FloorCache.floor(this, b, f))
            }
            runOnUiThread {
                r.onSuccess { (b, f, ready) ->
                    building = b
                    floor = f
                    graph = ready.graph
                    imageW = ready.image.width
                    imageH = ready.image.height
                    map.bitmap = ready.image
                    map.showAll(animate = false)
                    drawMarks()
                    render()
                }.onFailure { say(getString(R.string.kiosk_no_floor, it.message ?: "")) }
            }
        }
    }

    private fun pxPerMeterPrior(): Double = (floor?.stepLengthPx ?: 7.42) / STRIDE_M

    // ---- Taps ----

    private fun onTap(p: PixelPoint) {
        when (mode) {
            TapMode.DOCK -> {
                RobotHub.update(this) { it.copy(dock = p) }
                say(getString(R.string.setup_dock_set))
            }
            TapMode.ANCHOR -> {
                val pose = RobotHub.pose ?: return say(getString(R.string.setup_no_pose))
                RobotHub.update(this) {
                    it.copy(
                        anchors = it.anchors +
                            Anchor("tap ${it.anchors.size + 1}", p, pose.x, pose.y)
                    )
                }
                val fit = MapAlignment.fit(RobotHub.setup.anchors)
                say(
                    fit?.let { getString(R.string.setup_anchor_fit, it.rmsPx / it.scale) }
                        ?: getString(R.string.setup_anchor_one),
                )
            }
            TapMode.DOOR -> {
                val g = graph ?: return
                val node = g.nodes.values.minBy { it.position.distanceTo(p) }
                RobotHub.update(this) { it.copy(doorNodes = it.doorNodes + node.id) }
                say(getString(R.string.setup_door_added, node.id))
            }
            TapMode.NONE -> return
        }
        mode = TapMode.NONE
        drawMarks()
        render()
    }

    private fun drawMarks() {
        val s = RobotHub.setup
        val g = graph
        map.pin = s.dock
        map.checkpoints = s.anchors.map { it.map } +
            s.doorNodes.mapNotNull { g?.nodes?.get(it)?.position }
    }

    // ---- Line up ----

    /**
     * Debug builds: temi's map and saved locations to app storage, for fitting by hand on a
     * laptop (`adb shell run-as edu.wisc.maplens.temi cat files/temi-map.json`).
     */
    private fun dumpForDebug(temi: TemiMap) {
        if (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE == 0) {
            return
        }
        val g = temi.grid
        val bytes = ByteArray(g.cells.size) { i ->
            val v = g.cells[i]
            (if (v < 0) 255 else v.coerceIn(0, 100)).toByte()
        }
        java.io.File(filesDir, "temi-map.bin").writeBytes(bytes)
        val pose = RobotHub.pose
        val json = kotlinx.serialization.json.buildJsonObject {
            put("name", kotlinx.serialization.json.JsonPrimitive(temi.name))
            put("width", kotlinx.serialization.json.JsonPrimitive(g.width))
            put("height", kotlinx.serialization.json.JsonPrimitive(g.height))
            put("resolution", kotlinx.serialization.json.JsonPrimitive(g.resolution))
            put("originX", kotlinx.serialization.json.JsonPrimitive(g.originX))
            put("originY", kotlinx.serialization.json.JsonPrimitive(g.originY))
            pose?.let {
                put("poseX", kotlinx.serialization.json.JsonPrimitive(it.x))
                put("poseY", kotlinx.serialization.json.JsonPrimitive(it.y))
            }
            put(
                "locations",
                kotlinx.serialization.json.buildJsonObject {
                    temi.locations.forEach { (k, v) ->
                        put(
                            k,
                            kotlinx.serialization.json.JsonArray(
                                listOf(
                                    kotlinx.serialization.json.JsonPrimitive(v.first),
                                    kotlinx.serialization.json.JsonPrimitive(v.second),
                                ),
                            ),
                        )
                    }
                },
            )
        }
        java.io.File(filesDir, "temi-map.json").writeText(json.toString())
    }

    private fun lineUp(synthetic: Boolean) {
        val g = graph ?: return
        if (busy) return
        busy = true
        say(getString(R.string.setup_lining_up))
        render()
        val dock = RobotHub.setup.dock
        work.execute {
            val result = runCatching {
                val field = CorridorField(g.edges.map { g.edgePoints(it) }, imageW, imageH)
                val (grid, dockRobot) = if (synthetic) {
                    madeUpTemiMap(g, dock ?: g.nodes.getValue(g.startNodeId).position)
                } else {
                    val link = checkNotNull(sdk) { getString(R.string.setup_not_on_temi) }
                    val temi = link.readMap().getOrThrow()
                    runCatching { dumpForDebug(temi) }
                    // temi's dock: its saved home base, else where it stands (docked for setup).
                    val pose = RobotHub.pose
                    temi.grid to (temi.homeBase ?: pose?.let { it.x to it.y })
                }
                val anchor = if (dock != null && dockRobot != null) {
                    AutoAlign.Dock(dock, dockRobot.first, dockRobot.second)
                } else {
                    null
                }
                val fit = checkNotNull(AutoAlign.fit(grid, field, pxPerMeterPrior(), anchor)) {
                    getString(R.string.setup_too_little)
                }
                val dots = grid.withRowsUp(fit.rowsUp).corridorPoints()
                    .map { (x, y) -> fit.alignment.toMap(x, y) }
                Triple(fit, dots, synthetic)
            }
            runOnUiThread {
                busy = false
                result.onSuccess { (fit, dots, made) ->
                    map.overlay = dots
                    if (!made) {
                        RobotHub.update(this) {
                            it.copy(
                                fitted = fit.alignment,
                                fittedInliers = fit.inliers,
                                gridRowsUp = fit.rowsUp,
                            )
                        }
                    }
                    say(
                        getString(
                            if (fit.good) R.string.setup_fit_good else R.string.setup_fit_poor,
                            (fit.inliers * 100).roundToInt(),
                            fit.pxPerMeter,
                            fit.rotationDeg.roundToInt(),
                            fit.meanErrorM,
                        ) + if (made) "\n" + getString(R.string.setup_fit_made_up) else "",
                    )
                }.onFailure { say(it.message ?: it.toString()) }
                render()
            }
        }
    }

    /**
     * A temi map made from the poster's own corridors under a known turn and scale, with only
     * the corridors within 40 m of the dock "driven": for trying the line-up on a phone.
     */
    private fun madeUpTemiMap(
        g: FloorGraph,
        dock: PixelPoint,
    ): Pair<OccupancyGrid, Pair<Double, Double>> {
        val s = pxPerMeterPrior() * 0.94
        val t = Math.toRadians(33.0)
        val truth = MapAlignment.of(s * cos(t), s * sin(t), dock.x, dock.y)
        val grid = checkNotNull(
            SyntheticTemiMap.build(g, truth, resolution = 0.05) { it.distanceTo(dock) < 40 * s },
        ) { getString(R.string.setup_too_little) }
        return grid to truth.toRobot(dock)
    }

    // ---- Panel ----

    private fun render() {
        val s = RobotHub.setup
        controls.removeAllViews()
        controls.addView(
            LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(
                    text(Ui.TITLE, bold = true).apply { setText(R.string.setup_title) },
                    LinearLayout.LayoutParams(0, -2, 1f),
                )
                addView(button(ButtonStyle.PRIMARY, R.string.setup_done) { finish() })
            },
        )
        val link = RobotHub.link
        controls.addView(
            note(
                when {
                    link == null -> getString(R.string.setup_robot_none)
                    sdk == null -> getString(R.string.setup_robot_sim)
                    else -> getString(R.string.setup_robot_temi, link.state.name.lowercase())
                },
            ),
            spaced(8),
        )
        status?.let {
            controls.addView(
                text(Ui.BODY, Ui.INK).apply {
                    text = it
                    background = rounded(Ui.ACCENT_SOFT, radiusDp = 12)
                    setPadding(dp(14), dp(12), dp(14), dp(12))
                },
                spaced(12),
            )
        }

        section(R.string.setup_floor)
        building?.let { b ->
            controls.addView(
                LinearLayout(this).apply {
                    b.floors.forEach { f ->
                        addView(
                            textButton(
                                styleFor(f.id == s.floorId),
                                if (f.level == 0) "B" else f.id,
                            ) {
                                RobotHub.update(this@KioskSetupActivity) {
                                    it.copy(
                                        floorId = f.id,
                                        dock = null,
                                        fitted = null,
                                        anchors = emptyList(),
                                        doorNodes = emptySet()
                                    )
                                }
                                map.overlay = emptyList()
                                loadFloor()
                            },
                            LinearLayout.LayoutParams(0, dp(52), 1f).apply { marginEnd = dp(6) },
                        )
                    }
                },
                spaced(8),
            )
        }

        section(R.string.setup_step_dock)
        controls.addView(
            note(
                getString(
                    if (s.dock != null) R.string.setup_dock_done else R.string.setup_dock_todo
                )
            )
        )
        controls.addView(tapButton(TapMode.DOCK, R.string.setup_dock_tap), spaced(8))

        section(R.string.setup_step_align)
        controls.addView(
            note(
                s.fitted?.let {
                    getString(
                        R.string.setup_align_done,
                        ((s.fittedInliers ?: 0.0) * 100).roundToInt(),
                        it.scale,
                    )
                } ?: getString(R.string.setup_align_todo),
            ),
        )
        controls.addView(
            button(ButtonStyle.PRIMARY, R.string.setup_align) { lineUp(synthetic = false) }.apply {
                isEnabled = !busy && sdk != null
            },
            spaced(8),
        )
        if (sdk == null) {
            controls.addView(
                button(ButtonStyle.TONAL, R.string.setup_align_made_up) { lineUp(synthetic = true) }
                    .apply { isEnabled = !busy },
                spaced(8),
            )
        }

        section(R.string.setup_step_check)
        controls.addView(
            note(
                if (s.anchors.isEmpty()) {
                    getString(R.string.setup_check_todo)
                } else {
                    resources.getQuantityString(
                        R.plurals.setup_anchors,
                        s.anchors.size,
                        s.anchors.size
                    )
                },
            ),
        )
        controls.addView(tapButton(TapMode.ANCHOR, R.string.setup_check_tap), spaced(8))
        if (s.anchors.isNotEmpty()) {
            controls.addView(
                button(ButtonStyle.SECONDARY, R.string.setup_clear_anchors) {
                    RobotHub.update(this) { it.copy(anchors = emptyList()) }
                    drawMarks()
                    render()
                },
                spaced(8),
            )
        }

        section(R.string.setup_step_doors)
        controls.addView(
            note(
                if (s.doorNodes.isEmpty()) {
                    getString(R.string.setup_doors_none)
                } else {
                    s.doorNodes.sorted().joinToString(", ")
                },
            ),
        )
        controls.addView(tapButton(TapMode.DOOR, R.string.setup_door_tap), spaced(8))
        if (s.doorNodes.isNotEmpty()) {
            controls.addView(
                button(ButtonStyle.SECONDARY, R.string.setup_clear_doors) {
                    RobotHub.update(this) { it.copy(doorNodes = emptySet()) }
                    drawMarks()
                    render()
                },
                spaced(8),
            )
        }

        section(R.string.setup_step_phone)
        controls.addView(
            note(
                if (KioskDev.allowed) {
                    getString(R.string.setup_phone_on, KioskDev.minutesLeft)
                } else {
                    getString(R.string.setup_phone_off)
                },
            ),
        )
        controls.addView(
            button(
                if (KioskDev.allowed) ButtonStyle.SECONDARY else ButtonStyle.PRIMARY,
                if (KioskDev.allowed) R.string.setup_phone_stop else R.string.setup_phone_allow,
            ) {
                KioskDev.allow(!KioskDev.allowed)
                render()
            },
            spaced(8),
        )
        val b = building
        val f = floor
        val code = if (b != null && f != null) {
            Network.pairCode(b.id, f.id, getString(R.string.kiosk_name, f.id))
        } else {
            null
        }
        if (code != null && KioskDev.allowed) {
            controls.addView(
                android.widget.ImageView(this).apply {
                    setImageBitmap(QrCodes.bitmap(code.encode(), dp(160)))
                    background = rounded(android.graphics.Color.WHITE, radiusDp = 12)
                    setPadding(dp(8), dp(8), dp(8), dp(8))
                    contentDescription = getString(R.string.kiosk_qr_description)
                },
                LinearLayout.LayoutParams(dp(176), dp(176)).apply { topMargin = dp(12) },
            )
        }

        section(R.string.setup_step_pace)
        controls.addView(
            choiceRow(
                listOf(2.0, 3.0, 4.0),
                s.leadMeters,
                { getString(R.string.setup_lead, it) }
            ) { v ->
                RobotHub.update(this) { it.copy(leadMeters = v) }
            },
            spaced(8),
        )
        controls.addView(
            choiceRow(
                listOf(0.5, 0.6, 0.8),
                s.speed,
                { getString(R.string.setup_speed, it) }
            ) { v ->
                RobotHub.update(this) { it.copy(speed = v) }
            },
            spaced(8),
        )
        controls.addView(
            choiceRow(listOf(15.0, 20.0, 30.0), s.returnSeconds.toDouble(), {
                getString(R.string.setup_return, it.roundToInt())
            }) { v -> RobotHub.update(this) { it.copy(returnSeconds = v.roundToInt()) } },
            spaced(8),
        )
    }

    private fun section(title: Int) {
        controls.addView(
            text(Ui.CAPTION, Ui.INK_SECONDARY, bold = true).apply {
                setText(title)
                isAllCaps = true
                letterSpacing = 0.06f
            },
            spaced(28),
        )
    }

    private fun note(t: String): TextView = text(Ui.BODY, Ui.INK_SECONDARY).apply { text = t }

    private fun tapButton(m: TapMode, label: Int): View =
        button(if (mode == m) ButtonStyle.PRIMARY else ButtonStyle.SECONDARY, label) {
            mode = if (mode == m) TapMode.NONE else m
            if (mode != TapMode.NONE) say(getString(R.string.setup_tap_now))
            render()
        }

    private fun choiceRow(
        values: List<Double>,
        current: Double,
        label: (Double) -> String,
        onPick: (Double) -> Unit,
    ): View = LinearLayout(this).apply {
        values.forEach { v ->
            addView(
                textButton(
                    styleFor(kotlin.math.abs(v - current) < 1e-6),
                    label(v),
                ) {
                    onPick(v)
                    render()
                },
                LinearLayout.LayoutParams(0, dp(52), 1f).apply { marginEnd = dp(6) },
            )
        }
    }

    private fun button(style: ButtonStyle, label: Int, onTap: () -> Unit) =
        textButton(style, getString(label), onTap)

    private fun textButton(style: ButtonStyle, label: String, onTap: () -> Unit) =
        styledButton(style, label).apply { setOnClickListener { onTap() } }

    private fun styleFor(chosen: Boolean) =
        if (chosen) ButtonStyle.PRIMARY else ButtonStyle.SECONDARY

    /** A result or hint, shown at the top of the panel, scrolled into view. */
    private fun say(t: String) {
        status = t
        render()
        scroller?.post { scroller?.smoothScrollTo(0, 0) }
    }

    private fun spaced(top: Int) = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(top) }

    private companion object {
        const val STRIDE_M = 0.7
    }
}
