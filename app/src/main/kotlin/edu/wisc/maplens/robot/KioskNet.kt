package edu.wisc.maplens.robot

import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

/**
 * The kiosk's side of the phone link, running on temi: accepts any number of phones on [port]
 * (several visitors may scan the code), sends every [KioskMessage] to all of them, and hands
 * what they send to [onMessage] through [deliver] (the main thread on Android). A phone that
 * connects gets [greeting] first, so it knows the map and what temi is doing at once.
 */
class KioskServer(
    private val port: Int = RobotProtocol.DEFAULT_PORT,
    private val deliver: (Runnable) -> Unit,
    private val greeting: () -> List<KioskMessage>,
    private val onMessage: (KioskMessage) -> Unit,
    private val onClients: (Int) -> Unit = {},
) {
    private class Client(val socket: Socket, val out: OutputStreamWriter)

    private val clients = CopyOnWriteArrayList<Client>()
    private val io = Executors.newCachedThreadPool()
    private val writer = Executors.newSingleThreadExecutor()

    @Volatile private var server: ServerSocket? = null

    /** The port actually listened on (an ephemeral one in tests when [port] is 0). */
    @Volatile var boundPort: Int = -1
        private set

    val clientCount: Int get() = clients.size

    fun start() {
        if (server != null) return
        val s = ServerSocket().apply {
            reuseAddress = true
            bind(InetSocketAddress(port))
        }
        server = s
        boundPort = s.localPort
        io.execute {
            while (!s.isClosed) {
                val socket = runCatching { s.accept() }.getOrNull() ?: break
                // Joystick and pose lines are tiny: send each at once (no Nagle wait).
                runCatching { socket.tcpNoDelay = true }
                val client =
                    Client(socket, OutputStreamWriter(socket.getOutputStream(), Charsets.UTF_8))
                clients += client
                deliver { onClients(clients.size) }
                // Greeting built on the main thread, where the kiosk's state lives.
                deliver {
                    val lines = greeting().map(KioskProtocol::encode)
                    writer.execute { lines.forEach { write(client, it) } }
                }
                io.execute { read(client) }
            }
        }
    }

    private fun read(client: Client) {
        runCatching {
            BufferedReader(InputStreamReader(client.socket.getInputStream(), Charsets.UTF_8))
                .forEachLine { line ->
                    KioskProtocol.decode(line)?.let { m -> deliver { onMessage(m) } }
                }
        }
        drop(client)
    }

    fun send(message: KioskMessage) {
        if (clients.isEmpty()) return
        val line = KioskProtocol.encode(message)
        writer.execute { clients.forEach { write(it, line) } }
    }

    private fun write(client: Client, line: String) {
        runCatching {
            client.out.write(line)
            client.out.write("\n")
            client.out.flush()
        }.onFailure { drop(client) }
    }

    private fun drop(client: Client) {
        if (clients.remove(client)) {
            runCatching { client.socket.close() }
            deliver { onClients(clients.size) }
        }
    }

    fun stop() {
        runCatching { server?.close() }
        server = null
        clients.forEach { runCatching { it.socket.close() } }
        clients.clear()
        io.shutdownNow()
        writer.shutdownNow()
    }
}

/**
 * The phone's side: connects to the kiosk at [host]:[port] and hands its messages to
 * [onMessage] through [deliver]. [onState] gets true once connected and false when the link
 * drops or can't be made (with a reason).
 */
class KioskClient(
    private val host: String,
    private val port: Int,
    private val deliver: (Runnable) -> Unit,
    private val onMessage: (KioskMessage) -> Unit,
    private val onState: (connected: Boolean, error: String?) -> Unit,
) {
    private val io = Executors.newSingleThreadExecutor()
    private val reader = Executors.newSingleThreadExecutor()

    @Volatile private var socket: Socket? = null

    @Volatile private var out: OutputStreamWriter? = null

    val connected: Boolean get() = socket?.isConnected == true && out != null

    fun connect(timeoutMs: Int = CONNECT_TIMEOUT_MS) {
        io.execute {
            val s = runCatching {
                // Outside apply {}: inside it `port` would be Socket.port.
                val address = InetSocketAddress(host, port)
                Socket().apply {
                    tcpNoDelay = true
                    connect(address, timeoutMs)
                }
            }.getOrElse {
                deliver { onState(false, it.message ?: "can't reach $host:$port") }
                return@execute
            }
            socket = s
            out = OutputStreamWriter(s.getOutputStream(), Charsets.UTF_8)
            write(KioskProtocol.encode(KioskMessage.Hello("MapLens phone")))
            deliver { onState(true, null) }
            reader.execute {
                runCatching {
                    BufferedReader(InputStreamReader(s.getInputStream(), Charsets.UTF_8))
                        .forEachLine { line ->
                            KioskProtocol.decode(line)?.let { m -> deliver { onMessage(m) } }
                        }
                }
                if (socket === s) {
                    socket = null
                    out = null
                    deliver { onState(false, null) }
                }
            }
        }
    }

    fun send(message: KioskMessage) {
        val line = KioskProtocol.encode(message)
        io.execute { write(line) }
    }

    private fun write(line: String) {
        val w = out ?: return
        runCatching {
            w.write(line)
            w.write("\n")
            w.flush()
        }
    }

    fun close() {
        val s = socket
        socket = null
        out = null
        io.execute { runCatching { s?.close() } }
    }

    private companion object {
        const val CONNECT_TIMEOUT_MS = 5_000
    }
}
