package edu.wisc.maplens.temi

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.os.SystemClock
import android.util.Base64
import edu.wisc.maplens.R
import edu.wisc.maplens.model.FloorGraph
import edu.wisc.maplens.model.PixelPoint
import edu.wisc.maplens.robot.KioskMessage
import edu.wisc.maplens.robot.MapAction
import edu.wisc.maplens.robot.MapAlignment
import edu.wisc.maplens.robot.OccupancyGrid
import edu.wisc.maplens.robot.RobotCommand
import edu.wisc.maplens.robot.RobotEvent
import edu.wisc.maplens.robot.RobotHub
import edu.wisc.maplens.robot.SyntheticTemiMap
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executor
import kotlin.math.ceil

/**
 * Map creation driven from a developer's phone, on temi's side of the kiosk: the joystick,
 * temi's mapping steps, and temi's map as it grows, sent to the phone every few seconds.
 * Only while staff allow it on temi's setup screen ([KioskDev]).
 *
 * In the simulator (the temi build on a phone) the "map" is made from the poster's corridors
 * near wherever the pretend temi has been driven, so it grows as you drive.
 */
class KioskMapping(
    private val context: Context,
    private val work: Executor,
    private val post: (Runnable) -> Unit,
    private val send: (KioskMessage) -> Unit,
    /** The real temi, or null in the simulator. */
    private val sdk: () -> TemiSdkLink?,
    /** The simulator's frame and the floor, to grow its pretend map. */
    private val simulated: () -> Pair<FloorGraph, MapAlignment>?,
    /** temi is guiding or about to: no driving then. */
    private val busy: () -> Boolean,
) {
    private var lastNoticeMs = 0L
    private var lastMapMs = 0L
    private var lastPoseMs = 0L

    /** When the phone last drove temi: reading temi's map then stalls the robot, so wait. */
    private var lastJoyMs = 0L
    private var reading = false
    private val visited = mutableListOf<PixelPoint>()

    /** Whether temi's grid rows run up in y (from the line-up), for drawing it the right way. */
    var rowsUp = true

    fun onPhone(m: KioskMessage) {
        when (m) {
            is KioskMessage.Joy -> {
                if (!allowed()) return
                if (busy()) return refuse(context.getString(R.string.dev_busy))
                if (m.forward == 0.0 && m.turn == 0.0) {
                    // Let go: stop now rather than coast out the last joystick command.
                    lastJoyMs = 0L
                    lastMapMs = SystemClock.uptimeMillis() - MAP_MS + AFTER_DRIVE_MS
                    RobotHub.send(RobotCommand.Stop)
                } else {
                    lastJoyMs = SystemClock.uptimeMillis()
                    RobotHub.send(RobotCommand.Joy(m.forward, m.turn))
                }
            }
            is KioskMessage.Mapping -> if (allowed()) act(m.action, m.name)
            else -> Unit
        }
    }

    /** temi's pose, to the phone a few times a second while mapping is allowed. */
    fun onPose(e: RobotEvent.Pose, simAt: PixelPoint?) {
        if (!KioskDev.allowed) return
        simAt?.let { p -> if (visited.none { it.distanceTo(p) < VISIT_STEP_PX }) visited += p }
        val now = SystemClock.uptimeMillis()
        if (now - lastPoseMs < POSE_MS) return
        lastPoseMs = now
        send(KioskMessage.TemiPose(e.x, e.y, e.yaw))
    }

    /** Called often: sends temi's map every few seconds while a phone may watch. */
    fun tick(phones: Int) {
        if (phones == 0 || !KioskDev.allowed || reading) return
        val now = SystemClock.uptimeMillis()
        if (now - lastMapMs < MAP_MS) return
        // getMapData is heavy on temi (the whole grid through its service): never mid-drive.
        if (now - lastJoyMs < DRIVING_MS) return
        lastMapMs = now
        reading = true
        work.execute {
            val state = runCatching { readState() }.getOrNull()
            post(
                Runnable {
                    reading = false
                    state?.let(send)
                },
            )
        }
    }

    private fun readState(): KioskMessage.MapState? {
        val link = sdk()
        val (grid, name, locked) = if (link != null) {
            val map = link.readMap().getOrNull() ?: return null
            Triple(map.grid.withRowsUp(rowsUp), map.name, link.mapLocked)
        } else {
            val (graph, frame) = simulated() ?: return null
            val around = visited.toList()
            val reach = SIM_REACH_M * frame.scale
            val grid = SyntheticTemiMap.build(graph, frame) { p ->
                around.any { it.distanceTo(p) < reach }
            } ?: return null
            Triple(grid, context.getString(R.string.dev_sim_map), false)
        }
        return encode(grid, name, locked)
    }

    private fun act(action: MapAction, name: String?) {
        val link = sdk()
        if (link == null) {
            // The simulator: a fresh pretend map, or just say what temi would do.
            when (action) {
                MapAction.NEW -> {
                    visited.clear()
                    notice(context.getString(R.string.dev_new_done), true)
                }
                MapAction.HOME -> notice(context.getString(R.string.dev_home_sim), true)
                else -> notice(context.getString(R.string.dev_sim_only), false)
            }
            lastMapMs = 0
            return
        }
        work.execute {
            val (ok, text) = runCatching {
                when (action) {
                    MapAction.NEW -> code(link.newMap(), R.string.dev_new_done)
                    MapAction.CONTINUE -> code(link.continueMapping(), R.string.dev_continue_done)
                    MapAction.SAVE -> code(
                        link.saveMap(name?.takeIf { it.isNotBlank() } ?: "MapLens"),
                        R.string.dev_save_done,
                    )
                    MapAction.HOME -> {
                        link.goHome(RobotHub.setup.speed)
                        true to context.getString(R.string.dev_home_done)
                    }
                    MapAction.SET_HOME -> if (link.setHomeBase()) {
                        true to context.getString(R.string.dev_set_home_done)
                    } else {
                        false to context.getString(R.string.dev_failed, "saveLocation")
                    }
                    MapAction.EDITOR -> {
                        link.openMapEditor()
                        true to context.getString(R.string.dev_editor_done)
                    }
                }
            }.getOrElse { false to (it.message ?: it.toString()) }
            post(Runnable { notice(text, ok) })
            lastMapMs = 0
        }
    }

    /** temi's answer codes: 200 done; 304 already so; 403 no permission; 429 too fast. */
    private fun code(c: Int, done: Int): Pair<Boolean, String> = when (c) {
        200, 304 -> true to context.getString(done)
        403 -> false to context.getString(R.string.dev_no_permission)
        429 -> false to context.getString(R.string.dev_too_fast)
        else -> false to context.getString(R.string.dev_failed, c.toString())
    }

    private fun allowed(): Boolean {
        if (KioskDev.allowed) return true
        refuse(context.getString(R.string.dev_not_allowed))
        return false
    }

    /** Refusals at most every couple of seconds (the joystick sends ten a second). */
    private fun refuse(text: String) {
        val now = SystemClock.uptimeMillis()
        if (now - lastNoticeMs < NOTICE_MS) return
        lastNoticeMs = now
        notice(text, false)
    }

    private fun notice(text: String, ok: Boolean) = send(KioskMessage.Notice(text, ok))

    companion object {
        private const val MAP_MS = 5_000L

        /** Joystick within this long counts as still driving. */
        private const val DRIVING_MS = 1_500L

        /** After letting go, the map follows this soon. */
        private const val AFTER_DRIVE_MS = 1_000L
        private const val POSE_MS = 150L
        private const val NOTICE_MS = 2_000L
        private const val SIM_REACH_M = 9.0
        private const val VISIT_STEP_PX = 10.0
        private const val MAX_IMAGE_PX = 640

        /**
         * [grid] as a small PNG for the phone, y up: walls dark, free floor white, unknown
         * grey. Big grids are shrunk; a wall anywhere in a block wins, so thin walls stay.
         */
        fun encode(grid: OccupancyGrid, name: String, locked: Boolean?): KioskMessage.MapState {
            val k = ceil(maxOf(grid.width, grid.height).toDouble() / MAX_IMAGE_PX).toInt()
                .coerceAtLeast(1)
            val w = (grid.width + k - 1) / k
            val h = (grid.height + k - 1) / k
            val pixels = IntArray(w * h)
            for (iy in 0 until h) {
                for (ix in 0 until w) {
                    var wall = false
                    var free = false
                    // Image row 0 is the top: the highest y.
                    val upTop = (h - 1 - iy) * k
                    for (dy in 0 until k) {
                        val up = upTop + dy
                        if (up >= grid.height) continue
                        val row = if (grid.rowsUp) up else grid.height - 1 - up
                        for (dx in 0 until k) {
                            val col = ix * k + dx
                            if (col >= grid.width) continue
                            if (grid.isWall(
                                    col,
                                    row
                                )
                            ) {
                                wall = true
                            } else if (grid.isFree(col, row)) free = true
                        }
                    }
                    pixels[iy * w + ix] = when {
                        wall -> WALL
                        free -> Color.WHITE
                        else -> UNKNOWN
                    }
                }
            }
            val bitmap = Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
            val bytes = ByteArrayOutputStream().also {
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
            }.toByteArray()
            return KioskMessage.MapState(
                name = name,
                locked = locked,
                png = Base64.encodeToString(bytes, Base64.NO_WRAP),
                originX = grid.originX,
                originY = grid.originY,
                metersPerPixel = grid.resolution * k,
                widthPx = w,
                heightPx = h,
            )
        }

        private val WALL = Color.rgb(30, 41, 59)
        private val UNKNOWN = Color.rgb(203, 213, 225)
    }
}
