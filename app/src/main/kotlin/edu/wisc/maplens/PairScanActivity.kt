package edu.wisc.maplens

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import edu.wisc.maplens.robot.PairCode
import edu.wisc.maplens.robot.TemiPairing
import edu.wisc.maplens.robot.WifiDirectJoin
import java.util.concurrent.Executors

/**
 * Pairs the phone with a temi kiosk: point the camera at the QR code on temi's screen (or open
 * a `maplens://temi?…` link, e.g. from the phone's own camera app). Once temi answers, the
 * navigation screen opens on temi's floor, with temi on the map.
 */
class PairScanActivity : ComponentActivity() {
    private lateinit var preview: PreviewView
    private lateinit var status: TextView
    private val analysis = Executors.newSingleThreadExecutor()
    private val reader = QRCodeReader()
    private val hints = mapOf(DecodeHintType.TRY_HARDER to true)

    @Volatile private var found = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        preview = PreviewView(this).apply { scaleType = PreviewView.ScaleType.FILL_CENTER }
        status = text(Ui.BODY, Ui.ON_SNACK).apply {
            setText(R.string.pair_point)
            gravity = Gravity.CENTER
            background = rounded(Ui.SNACK, radiusDp = 20)
            setPadding(dp(20), dp(14), dp(20), dp(14))
        }
        val close = styledButton(ButtonStyle.DARK, getString(R.string.pair_cancel)).apply {
            setOnClickListener { finish() }
        }
        setContentView(
            FrameLayout(this).apply {
                setBackgroundColor(android.graphics.Color.BLACK)
                addView(preview, FrameLayout.LayoutParams(-1, -1))
                // A square to aim at, like a QR scanner.
                addView(
                    View(context).apply {
                        background = rounded(
                            android.graphics.Color.TRANSPARENT,
                            radiusDp = 24,
                            stroke = android.graphics.Color.WHITE,
                        )
                    },
                    FrameLayout.LayoutParams(dp(240), dp(240), Gravity.CENTER),
                )
                addView(
                    LinearLayout(context).apply {
                        orientation = LinearLayout.VERTICAL
                        setPadding(dp(20), dp(20), dp(20), dp(28))
                        addView(status, LinearLayout.LayoutParams(-1, -2))
                        addView(
                            close,
                            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) }
                        )
                        padForSystemBars(top = false)
                    },
                    FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM),
                )
            },
        )
        // Opened from a temi link: no camera needed.
        intent?.data?.toString()?.let(PairCode::parse)?.let { return connect(it) }
        askThenStart()
    }

    override fun onDestroy() {
        super.onDestroy()
        analysis.shutdownNow()
    }

    private fun askThenStart() {
        val needed = listOf(Manifest.permission.CAMERA, WifiDirectJoin.permission())
            .filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (needed.isEmpty()) {
            startCamera()
        } else {
            requestPermissions(
                needed.toTypedArray(),
                PERMISSIONS
            )
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onRequestPermissionsResult(
        code: Int,
        permissions: Array<out String>,
        results: IntArray
    ) {
        super.onRequestPermissionsResult(code, permissions, results)
        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            startCamera()
        } else {
            status.setText(R.string.pair_no_camera)
        }
    }

    private fun startCamera() {
        val pending = ProcessCameraProvider.getInstance(this)
        pending.addListener({
            val provider = runCatching { pending.get() }.getOrNull() ?: return@addListener
            val view = Preview.Builder().build()
                .also { it.surfaceProvider = preview.surfaceProvider }
            val frames = ImageAnalysis.Builder()
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build()
                .also { it.setAnalyzer(analysis, ::read) }
            provider.unbindAll()
            runCatching {
                provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, view, frames)
            }.onFailure { status.setText(R.string.pair_no_camera) }
        }, mainExecutor)
    }

    /** Camera thread: look for a MapLens temi code in the frame's brightness plane. */
    private fun read(image: ImageProxy) {
        image.use { frame ->
            if (found) return
            val plane = frame.planes[0]
            val w = frame.width
            val h = frame.height
            val stride = plane.rowStride
            val buffer = plane.buffer
            val bytes = ByteArray(w * h)
            for (row in 0 until h) {
                buffer.position(row * stride)
                buffer.get(bytes, row * w, w)
            }
            val source = PlanarYUVLuminanceSource(bytes, w, h, 0, 0, w, h, false)
            val bitmap = BinaryBitmap(HybridBinarizer(source))
            val text = runCatching { reader.decode(bitmap, hints).text }
                .getOrNull() ?: return
            val code = PairCode.parse(text) ?: return
            found = true
            runOnUiThread { connect(code) }
        }
    }

    private fun connect(code: PairCode) {
        status.text = getString(R.string.pair_connecting, code.name)
        TemiPairing.pair(
            this,
            code,
            progress = { status.text = it },
        ) { error ->
            if (isFinishing) return@pair
            if (error != null) {
                status.text = getString(R.string.pair_failed, error)
                found = false
                return@pair
            }
            // Opened from a screen that wants temi (map creation): back to it.
            if (intent.getBooleanExtra(EXTRA_STAY, false)) return@pair finish()
            val kiosk = TemiPairing.kiosk
            startActivity(
                Intent(this, IndoorNavActivity::class.java)
                    .putExtra(
                        IndoorNavActivity.EXTRA_BUILDING,
                        kiosk?.buildingId ?: code.buildingId
                    )
                    .putExtra(IndoorNavActivity.EXTRA_FLOOR, kiosk?.floorId ?: code.floorId)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP),
            )
            finish()
        }
    }

    companion object {
        /** Pair and return to the screen that opened the scanner, instead of the map. */
        const val EXTRA_STAY = "edu.wisc.maplens.PAIR_STAY"
        private const val PERMISSIONS = 31
    }
}
