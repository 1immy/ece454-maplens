package edu.wisc.maplens.temi

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.net.wifi.p2p.WifiP2pConfig
import android.net.wifi.p2p.WifiP2pManager
import android.os.Build
import android.os.Looper
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import java.net.Inet4Address
import java.net.NetworkInterface
import java.security.SecureRandom

/** QR codes for temi's screen. */
object QrCodes {
    /** [text] as a black-on-white QR code [sizePx] square, no quiet zone (the card adds one). */
    fun bitmap(text: String, sizePx: Int): Bitmap {
        val matrix = QRCodeWriter().encode(
            text,
            BarcodeFormat.QR_CODE,
            sizePx,
            sizePx,
            mapOf(EncodeHintType.MARGIN to 0),
        )
        val pixels = IntArray(matrix.width * matrix.height) { i ->
            if (matrix.get(i % matrix.width, i / matrix.width)) Color.BLACK else Color.WHITE
        }
        return Bitmap.createBitmap(pixels, matrix.width, matrix.height, Bitmap.Config.ARGB_8888)
    }
}

/** temi's addresses on the local network. */
object Network {
    /**
     * What temi's QR code says: its Wi-Fi address (else its Wi-Fi Direct group's), the port,
     * the floor, and the group's name and password when it has one. Null without a network.
     */
    fun pairCode(
        buildingId: String,
        floorId: String,
        name: String
    ): edu.wisc.maplens.robot.PairCode? {
        val group = WifiDirectGroup.current
        val host = wifiAddress() ?: group?.let { WifiDirectGroup.OWNER_ADDRESS } ?: return null
        return edu.wisc.maplens.robot.PairCode(
            host = host,
            port = edu.wisc.maplens.robot.RobotProtocol.DEFAULT_PORT,
            buildingId = buildingId,
            floorId = floorId,
            name = name,
            network = group?.network,
            passphrase = group?.passphrase,
        )
    }

    /**
     * temi's IPv4 address on Wi-Fi (the lab network or a phone's hotspot), or null without one.
     * Wi-Fi Direct's own interface (p2p…) is left out: phones reach that at the group address.
     */
    fun wifiAddress(): String? = runCatching {
        NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback && !it.name.startsWith("p2p") }
            .sortedBy { if (it.name.startsWith("wlan")) 0 else 1 }
            .flatMap { it.inetAddresses.toList() }
            .firstOrNull { it is Inet4Address && it.isSiteLocalAddress }
            ?.hostAddress
    }.getOrNull()
}

/**
 * temi's own Wi-Fi Direct group, so a visitor's phone can join temi straight from the QR code:
 * no hotspot to set up, and the phone keeps its own internet. Android 10+ (temi V3 runs 11)
 * lets an app open a group with a name and password it chooses; both go in the QR code.
 *
 * Untested on temi's hardware so far: if the group can't be opened, the QR code carries only
 * temi's Wi-Fi address, and phones must be on the same network.
 */
object WifiDirectGroup {
    /** Where the group owner (temi) always is inside its own group. */
    const val OWNER_ADDRESS = "192.168.49.1"

    data class Group(val network: String, val passphrase: String)

    @Volatile var current: Group? = null
        private set

    @Volatile var lastError: String? = null
        private set

    private const val PERMISSION_REQUEST = 41

    /** Opens the group (asking for the location permission Wi-Fi Direct needs, once). */
    fun open(activity: Activity, done: (Group?) -> Unit) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return fail("Android 10+ only", done)
        val permission = if (Build.VERSION.SDK_INT >= 33) {
            Manifest.permission.NEARBY_WIFI_DEVICES
        } else {
            Manifest.permission.ACCESS_FINE_LOCATION
        }
        if (activity.checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED) {
            activity.requestPermissions(arrayOf(permission), PERMISSION_REQUEST)
            return fail("waiting for permission", done)
        }
        val manager = activity.getSystemService(WifiP2pManager::class.java)
            ?: return fail("no Wi-Fi Direct", done)
        val channel = manager.initialize(activity, Looper.getMainLooper(), null)
            ?: return fail("no Wi-Fi Direct channel", done)
        val (name, pass) = credentials(activity)
        val config = WifiP2pConfig.Builder()
            .setNetworkName(name)
            .setPassphrase(pass)
            .build()
        val created = object : WifiP2pManager.ActionListener {
            override fun onSuccess() {
                current = Group(name, pass)
                lastError = null
                done(current)
            }

            override fun onFailure(reason: Int) = fail("createGroup failed ($reason)", done)
        }
        // A group left over from before would keep the old name: drop it first.
        @Suppress("MissingPermission")
        manager.removeGroup(
            channel,
            object : WifiP2pManager.ActionListener {
                override fun onSuccess() {
                    create(manager, channel, config, created)
                }

                override fun onFailure(reason: Int) {
                    create(manager, channel, config, created)
                }
            },
        )
    }

    @Suppress("MissingPermission")
    private fun create(
        manager: WifiP2pManager,
        channel: WifiP2pManager.Channel,
        config: WifiP2pConfig,
        listener: WifiP2pManager.ActionListener,
    ) {
        runCatching { manager.createGroup(channel, config, listener) }
            .onFailure { listener.onFailure(-1) }
    }

    private fun fail(reason: String, done: (Group?) -> Unit) {
        current = null
        lastError = reason
        done(null)
    }

    /** Fixed per temi, so a phone that joined once can join again. */
    private fun credentials(context: Context): Pair<String, String> {
        val prefs = context.getSharedPreferences("kiosk_p2p", Context.MODE_PRIVATE)
        val saved = prefs.getString("name", null) to prefs.getString("pass", null)
        if (saved.first != null && saved.second != null) return saved.first!! to saved.second!!
        val random = SecureRandom()
        val letters = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        fun pick(n: Int) = String(CharArray(n) { letters[random.nextInt(letters.length)] })
        // Wi-Fi Direct names must start "DIRECT-" and two more characters.
        val name = "DIRECT-ML-temi-${pick(4)}"
        val pass = pick(12)
        prefs.edit().putString("name", name).putString("pass", pass).apply()
        return name to pass
    }
}
