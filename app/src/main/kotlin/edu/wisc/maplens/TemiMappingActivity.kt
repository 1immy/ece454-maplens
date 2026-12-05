package edu.wisc.maplens

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import edu.wisc.maplens.robot.KioskMessage
import edu.wisc.maplens.robot.MapAction
import edu.wisc.maplens.robot.TemiPairing
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Developer → temi map creation: make temi's own map of a floor from a phone. Pair with temi
 * (scan the code on temi's setup screen, where staff turn on "Let a phone drive temi"), then
 * drive temi with the joystick while its map grows on screen, and save it.
 *
 * temi can't use the poster as its map: its lidar needs a map it made itself, once per floor.
 * Afterwards temi's setup lines that map up with the poster ("Line up temi's map").
 */
class TemiMappingActivity : Activity() {
    private val main = Handler(Looper.getMainLooper())
    private lateinit var connection: TextView
    private lateinit var pairButton: android.widget.Button
    private lateinit var mapView: TemiGridView
    private lateinit var mapCaption: TextView
    private lateinit var notice: TextView
    private var shownPng: String? = null

    private val listener = object : TemiPairing.Listener {
        override fun onTemi() = render()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(layout())
    }

    override fun onResume() {
        super.onResume()
        TemiPairing.addListener(listener)
        render()
    }

    override fun onPause() {
        super.onPause()
        TemiPairing.removeListener(listener)
        joy.stop()
    }

    // ---- Layout ----

    private fun layout(): View {
        connection = text(Ui.BODY, Ui.INK)
        pairButton = styledButton(ButtonStyle.TONAL, "", R.drawable.ic_camera).apply {
            setOnClickListener {
                if (TemiPairing.code == null) {
                    startActivity(
                        Intent(context, PairScanActivity::class.java)
                            .putExtra(PairScanActivity.EXTRA_STAY, true),
                    )
                } else {
                    TemiPairing.unpair()
                }
            }
        }
        mapView = TemiGridView(this)
        mapCaption = text(Ui.CAPTION, Ui.INK, bold = true).apply {
            background = rounded(Ui.SURFACE, radiusDp = 12)
            setPadding(dp(10), dp(6), dp(10), dp(6))
        }
        notice = text(Ui.CAPTION, Ui.INK_SECONDARY).apply {
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        val back = ImageButton(this).apply {
            setImageDrawable(icon(R.drawable.ic_arrow_back, Ui.INK))
            background = pressable(rounded(Ui.BACKGROUND, radiusDp = 24))
            contentDescription = getString(R.string.tm_back)
            setOnClickListener { finish() }
        }
        val pad = JoystickView(this) { forward, turn -> joy.set(forward, turn) }
        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(action(R.string.tm_new, ButtonStyle.SECONDARY, ::confirmNew), row())
            addView(
                action(R.string.tm_continue, ButtonStyle.SECONDARY) { send(MapAction.CONTINUE) },
                row(8)
            )
            addView(action(R.string.tm_save, ButtonStyle.PRIMARY, ::askSave), row(8))
            addView(action(R.string.tm_home, ButtonStyle.TONAL) { send(MapAction.HOME) }, row(8))
        }
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Ui.BACKGROUND)
            setPadding(dp(16), dp(8), dp(16), dp(16))
            padForSystemBars()
            addView(
                LinearLayout(context).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    addView(back, LinearLayout.LayoutParams(dp(48), dp(48)))
                    addView(
                        text(Ui.HEADING, bold = true).apply {
                            setText(R.string.tm_title)
                            markHeading()
                        },
                        LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(8) },
                    )
                },
            )
            addView(
                LinearLayout(context).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    background = rounded(Ui.SURFACE, radiusDp = 16)
                    setPadding(dp(14), dp(10), dp(10), dp(10))
                    addView(connection, LinearLayout.LayoutParams(0, -2, 1f))
                    addView(
                        pairButton,
                        LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) }
                    )
                },
                row(8),
            )
            addView(
                FrameLayout(context).apply {
                    background = rounded(Color.rgb(203, 213, 225), radiusDp = 16)
                    clipToOutline = true
                    addView(mapView, FrameLayout.LayoutParams(-1, -1))
                    addView(
                        mapCaption,
                        FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.START).apply {
                            setMargins(dp(10), dp(10), dp(10), dp(10))
                        },
                    )
                },
                LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = dp(10) },
            )
            addView(notice, row(8))
            addView(
                text(Ui.CAPTION, Ui.INK_SECONDARY).apply { setText(R.string.tm_tips) },
                row(4),
            )
            addView(
                LinearLayout(context).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    addView(pad, LinearLayout.LayoutParams(dp(176), dp(176)))
                    addView(
                        actions,
                        LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(16) }
                    )
                },
                row(12),
            )
            addView(
                LinearLayout(context).apply {
                    addView(
                        action(
                            R.string.tm_set_home,
                            ButtonStyle.SECONDARY
                        ) { send(MapAction.SET_HOME) },
                        LinearLayout.LayoutParams(0, -2, 1f),
                    )
                    addView(
                        action(
                            R.string.tm_editor,
                            ButtonStyle.SECONDARY
                        ) { send(MapAction.EDITOR) },
                        LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(8) },
                    )
                },
                row(8),
            )
        }
    }

    private fun action(label: Int, style: ButtonStyle, onTap: () -> Unit) =
        styledButton(style, getString(label)).apply {
            textSize = Ui.CAPTION + 1
            setOnClickListener { onTap() }
        }

    private fun row(top: Int = 0) = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(top) }

    // ---- State ----

    private fun render() {
        val code = TemiPairing.code
        val k = TemiPairing.kiosk
        connection.text = when {
            code == null -> getString(R.string.tm_not_paired)
            !TemiPairing.connected -> getString(R.string.tm_lost)
            else -> getString(R.string.tm_paired, k?.name ?: code.name)
        }
        pairButton.text = getString(if (code == null) R.string.tm_scan else R.string.tm_unpair)
        val map = TemiPairing.map
        if (map != null && map.png != shownPng) {
            shownPng = map.png
            val bytes = Base64.decode(map.png, Base64.DEFAULT)
            mapView.setMap(BitmapFactory.decodeByteArray(bytes, 0, bytes.size), map)
        }
        mapView.pose = TemiPairing.temiPose
        mapCaption.visibility = if (map != null) View.VISIBLE else View.GONE
        if (map != null) {
            val w = map.widthPx * map.metersPerPixel
            val h = map.heightPx * map.metersPerPixel
            val state = getString(
                when (map.locked) {
                    true -> R.string.tm_locked
                    false -> R.string.tm_mapping
                    null -> R.string.tm_unknown
                },
            )
            mapCaption.text =
                getString(R.string.tm_caption, map.name, state, w.roundToInt(), h.roundToInt())
        }
        notice.text = TemiPairing.notice?.text ?: getString(
            if (code == null) R.string.tm_hint_pair else R.string.tm_hint_drive,
        )
        notice.setTextColor(if (TemiPairing.notice?.ok == false) Ui.DANGER else Ui.INK_SECONDARY)
    }

    private fun send(action: MapAction, name: String? = null) {
        if (!TemiPairing.connected) return toast(getString(R.string.tm_hint_pair))
        TemiPairing.send(KioskMessage.Mapping(action, name))
    }

    private fun confirmNew() {
        AlertDialog.Builder(this)
            .setTitle(R.string.tm_new_title)
            .setMessage(R.string.tm_new_body)
            .setPositiveButton(R.string.tm_new) { _, _ -> send(MapAction.NEW) }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun askSave() {
        val field = EditText(this).apply {
            setText(getString(R.string.tm_default_name, TemiPairing.kiosk?.floorId ?: ""))
            setSelectAllOnFocus(true)
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.tm_save_title)
            .setView(
                FrameLayout(this).apply {
                    setPadding(dp(24), dp(8), dp(24), 0)
                    addView(field)
                },
            )
            .setPositiveButton(
                R.string.tm_save
            ) { _, _ -> send(MapAction.SAVE, field.text.toString()) }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun toast(t: String) = android.widget.Toast.makeText(
        this,
        t,
        android.widget.Toast.LENGTH_SHORT
    ).show()

    /** Sends the held stick about ten times a second; temi stops on its own when they stop. */
    private val joy = object : Runnable {
        private var forward = 0.0
        private var turn = 0.0
        private var running = false

        fun set(f: Double, t: Double) {
            forward = f
            turn = t
            val held = hypot(f, t) > DEAD_ZONE
            if (held && !running) {
                running = true
                main.post(this)
            } else if (!held && running) {
                stop()
            }
        }

        fun stop() {
            if (!running) return
            running = false
            main.removeCallbacks(this)
            TemiPairing.send(KioskMessage.Joy(0.0, 0.0))
        }

        override fun run() {
            if (!running) return
            TemiPairing.send(KioskMessage.Joy(forward, turn))
            main.postDelayed(this, JOY_MS)
        }
    }

    private companion object {
        const val JOY_MS = 100L
        const val DEAD_ZONE = 0.12
    }
}

/** temi's map as temi sends it, fitted to the view, with temi drawn as an arrow. */
internal class TemiGridView(context: Context) : View(context) {
    private var bitmap: Bitmap? = null
    private var state: KioskMessage.MapState? = null
    private val imagePaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val arrow = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(0, 137, 123) }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 3 * resources.displayMetrics.density
    }
    private val empty = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Ui.INK_SECONDARY
        textSize = 14 * resources.displayMetrics.scaledDensity
        textAlign = Paint.Align.CENTER
    }

    var pose: KioskMessage.TemiPose? = null
        set(value) {
            field = value
            invalidate()
        }

    fun setMap(b: Bitmap?, s: KioskMessage.MapState) {
        bitmap = b
        state = s
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val b = bitmap
        val s = state
        if (b == null || s == null) {
            canvas.drawText(context.getString(R.string.tm_no_map), width / 2f, height / 2f, empty)
            return
        }
        val scale = min(width.toFloat() / b.width, height.toFloat() / b.height)
        val left = (width - b.width * scale) / 2
        val top = (height - b.height * scale) / 2
        canvas.save()
        canvas.translate(left, top)
        canvas.scale(scale, scale)
        canvas.drawBitmap(b, 0f, 0f, imagePaint)
        canvas.restore()
        val p = pose ?: return
        // temi metres → image pixels (y up in temi's frame, down on screen).
        val px = left + ((p.x - s.originX) / s.metersPerPixel * scale).toFloat()
        val py = top + ((s.heightPx - (p.y - s.originY) / s.metersPerPixel) * scale).toFloat()
        val r = 10 * resources.displayMetrics.density
        val path = Path().apply {
            // Yaw is counter-clockwise from +x; the screen's y runs down.
            fun at(angle: Double, d: Float) =
                Pair(px + (cos(angle) * d).toFloat(), py - (sin(angle) * d).toFloat())
            val (x0, y0) = at(p.yaw, r * 1.6f)
            val (x1, y1) = at(p.yaw + 2.5, r)
            val (x2, y2) = at(p.yaw - 2.5, r)
            moveTo(x0, y0)
            lineTo(x1, y1)
            lineTo(x2, y2)
            close()
        }
        canvas.drawPath(path, arrow)
        canvas.drawPath(path, ring)
    }
}

/**
 * A thumb stick: drag from the middle; up is forward, left turns left. [onMove] gets forward
 * and turn from -1 to 1, and zeros when let go.
 */
internal class JoystickView(
    context: Context,
    private val onMove: (forward: Double, turn: Double) -> Unit,
) : View(context) {
    private val base = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Ui.SURFACE_RAISED }
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Ui.BORDER
        style = Paint.Style.STROKE
        strokeWidth = 2 * resources.displayMetrics.density
    }
    private val thumb = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Ui.ACCENT }
    private var dx = 0f
    private var dy = 0f

    init {
        contentDescription = context.getString(R.string.tm_joystick)
        isClickable = true
    }

    override fun onDraw(canvas: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        val r = min(cx, cy) - edge.strokeWidth
        canvas.drawCircle(cx, cy, r, base)
        canvas.drawCircle(cx, cy, r, edge)
        canvas.drawCircle(cx + dx, cy + dy, r * 0.38f, thumb)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val cx = width / 2f
        val cy = height / 2f
        val r = min(cx, cy) * 0.62f
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                var x = e.x - cx
                var y = e.y - cy
                val d = hypot(x, y)
                if (d > r) {
                    x *= r / d
                    y *= r / d
                }
                dx = x
                dy = y
                onMove((-y / r).toDouble(), (-x / r).toDouble())
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                dx = 0f
                dy = 0f
                onMove(0.0, 0.0)
            }
        }
        invalidate()
        return true
    }
}
