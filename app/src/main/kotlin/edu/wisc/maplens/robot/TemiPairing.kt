package edu.wisc.maplens.robot

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.wifi.p2p.WifiP2pConfig
import android.net.wifi.p2p.WifiP2pManager
import android.os.Build
import android.os.Handler
import android.os.Looper

/**
 * The phone's link to a temi kiosk, after scanning temi's QR code ([PairCode]). One at a time,
 * shared by the scanner (which makes it) and the navigation screen (which shows temi and its
 * route, and can ask temi to take the visitor somewhere). Main thread only.
 *
 * It first tries temi's address on the network the phone is already on; if that fails and the
 * code names temi's own Wi-Fi Direct group, the phone joins that group and tries again there.
 */
object TemiPairing {
    interface Listener {
        fun onTemi()
    }

    var code: PairCode? = null
        private set
    var kiosk: KioskMessage.Kiosk? = null
        private set
    var status: KioskMessage.Status? = null
        private set
    var robot: KioskMessage.Robot? = null
        private set
    var connected = false
        private set

    /** Map creation: temi's map so far, its own pose, and its last answer. */
    var map: KioskMessage.MapState? = null
        private set
    var temiPose: KioskMessage.TemiPose? = null
        private set
    var notice: KioskMessage.Notice? = null
        private set

    private var client: KioskClient? = null
    private val main = Handler(Looper.getMainLooper())
    private val listeners = mutableListOf<Listener>()

    fun addListener(l: Listener) {
        if (l !in listeners) listeners += l
    }

    fun removeListener(l: Listener) {
        listeners -= l
    }

    /**
     * Connects to the temi in [pair]. [progress] gets short updates ("Joining temi's Wi-Fi…");
     * [done] gets null once temi answered with its map, or why it couldn't connect.
     */
    fun pair(
        context: Context,
        pair: PairCode,
        progress: (String) -> Unit,
        done: (String?) -> Unit,
    ) {
        unpair()
        code = pair
        var finished = false
        fun finish(error: String?) {
            if (finished) return
            finished = true
            done(error)
        }
        attempt(pair.host, pair.port) { error ->
            if (error == null) return@attempt finish(null)
            val net = pair.network
            val pass = pair.passphrase
            if (net == null || pass == null) return@attempt finish(error)
            progress("Joining temi's Wi-Fi…")
            WifiDirectJoin.join(context, net, pass) { joined ->
                if (joined != null) return@join finish(joined)
                attempt(WIFI_DIRECT_OWNER, pair.port) { finish(it) }
            }
        }
        // Give up after a while either way.
        main.postDelayed({ if (!connected) finish("temi didn't answer") }, PAIR_TIMEOUT_MS)
    }

    /** One try at [host]: done(null) once temi has said which map it is on. */
    private fun attempt(host: String, port: Int, done: (String?) -> Unit) {
        client?.close()
        var answered = false
        val c = KioskClient(
            host,
            port,
            deliver = { main.post(it) },
            onMessage = { m ->
                when (m) {
                    is KioskMessage.Kiosk -> {
                        kiosk = m
                        if (!answered) {
                            answered = true
                            done(null)
                        }
                    }
                    is KioskMessage.Status -> status = m
                    is KioskMessage.Robot -> robot = m
                    is KioskMessage.MapState -> map = m
                    is KioskMessage.TemiPose -> temiPose = m
                    is KioskMessage.Notice -> notice = m
                    else -> Unit
                }
                changed()
            },
            onState = { ok, error ->
                connected = ok
                if (!ok && !answered) {
                    answered = true
                    done(error ?: "lost temi")
                }
                changed()
            },
        )
        client = c
        c.connect(CONNECT_TIMEOUT_MS)
    }

    fun send(message: KioskMessage) {
        client?.send(message)
    }

    fun unpair() {
        client?.close()
        client = null
        connected = false
        code = null
        kiosk = null
        status = null
        robot = null
        map = null
        temiPose = null
        notice = null
        changed()
    }

    private fun changed() = listeners.toList().forEach { it.onTemi() }

    private const val WIFI_DIRECT_OWNER = "192.168.49.1"
    private const val CONNECT_TIMEOUT_MS = 3_000
    private const val PAIR_TIMEOUT_MS = 25_000L
}

/**
 * Joins temi's own Wi-Fi Direct group by its name and password (from the QR code). Android 10+;
 * needs "Nearby devices" (Android 13+) or location (older), which the scanner asks for.
 * The phone keeps its normal Wi-Fi and mobile data alongside.
 */
object WifiDirectJoin {
    fun permission(): String =
        if (Build.VERSION.SDK_INT >= 33) {
            Manifest.permission.NEARBY_WIFI_DEVICES
        } else {
            Manifest.permission.ACCESS_FINE_LOCATION
        }

    fun allowed(context: Context): Boolean =
        context.checkSelfPermission(permission()) == PackageManager.PERMISSION_GRANTED

    /** [done] gets null when the join request was accepted, else why not. */
    @Suppress("MissingPermission")
    fun join(context: Context, network: String, passphrase: String, done: (String?) -> Unit) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            return done(
                "Android 10 or newer is needed"
            )
        }
        if (!allowed(context)) return done("MapLens needs the Nearby devices permission")
        val manager = context.getSystemService(WifiP2pManager::class.java)
            ?: return done("This phone has no Wi-Fi Direct")
        val channel = manager.initialize(context, Looper.getMainLooper(), null)
            ?: return done("Wi-Fi Direct is off")
        val config = WifiP2pConfig.Builder().setNetworkName(
            network
        ).setPassphrase(passphrase).build()
        runCatching {
            manager.connect(
                channel,
                config,
                object : WifiP2pManager.ActionListener {
                    override fun onSuccess() {
                        // Accepted; the link comes up a few seconds later.
                        Handler(Looper.getMainLooper()).postDelayed({ done(null) }, JOIN_SETTLE_MS)
                    }

                    override fun onFailure(reason: Int) {
                        done("Couldn't join temi's Wi-Fi ($reason)")
                    }
                },
            )
        }.onFailure { done(it.message ?: "Couldn't join temi's Wi-Fi") }
    }

    private const val JOIN_SETTLE_MS = 5_000L
}
