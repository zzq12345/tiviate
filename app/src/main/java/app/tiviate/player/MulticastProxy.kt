package app.tiviate.player

import android.content.Context
import android.net.wifi.WifiManager
import java.io.BufferedReader
import java.io.Closeable
import java.io.InputStreamReader
import java.net.DatagramPacket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.MulticastSocket
import java.net.ServerSocket
import java.net.Socket

/**
 * Built-in multicast-to-HTTP proxy: rtp:// / udp:// channels join the group
 * here and are re-served as localhost MPEG-TS, so Media3 and the system
 * MediaPlayer can both play them without a configured udpxy. RTP headers
 * are stripped; raw UDP datagrams pass through. One channel at a time.
 */
internal data class MulticastTarget(val scheme: String, val group: String, val port: Int, val source: String?)

internal fun parseMulticast(url: String): MulticastTarget? {
    val m = Regex("""(?i)^(rtp|udp)://(?:([^@/]+)@|@)?(\[[0-9a-fA-F:]+\]|[^/:?#]+):(\d{1,5})(?:[/?#].*)?$""")
        .matchEntire(url.trim()) ?: return null
    val port = m.groupValues[4].toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
    return MulticastTarget(
        scheme = m.groupValues[1].lowercase(),
        group = m.groupValues[3].removeSurrounding("[", "]"),
        port = port,
        source = m.groupValues[2].ifEmpty { null },
    )
}

/** Payload offset/length inside an RTP packet, or null when malformed. Pure, for tests. */
internal fun rtpPayload(data: ByteArray, length: Int): IntRange? {
    if (length < 12) return null
    val b0 = data[0].toInt() and 0xFF
    if (b0 ushr 6 != 2) return null
    var offset = 12 + (b0 and 0x0F) * 4
    if (offset > length) return null
    if (b0 and 0x10 != 0) { // extension header
        if (offset + 4 > length) return null
        val words = ((data[offset + 2].toInt() and 0xFF) shl 8) or (data[offset + 3].toInt() and 0xFF)
        offset += 4 + words * 4
        if (offset > length) return null
    }
    var end = length
    if (b0 and 0x20 != 0) { // padding: last byte counts padding bytes
        val pad = data[length - 1].toInt() and 0xFF
        if (pad == 0 || pad > length - offset) return null
        end -= pad
    }
    return if (end > offset) offset until end else null
}

/**
 * The resources of one localhost-proxy client (its socket, the group socket
 * or upstream stream it opened). Closing the client socket alone does not
 * unblock a serve thread parked in a group receive or an upstream read, so
 * a replaced/stopped client kept its multicast join / provider connection
 * alive beside the next client's -- two connections on a single-connection
 * account, and a leaked thread per reconnect. Everything a serve thread
 * opens is tracked here and closed together; tracking after close refuses
 * (and the caller closes the resource itself).
 */
internal class ProxySession {
    private val lock = Any()
    private val resources = mutableSetOf<Closeable>()
    private var closed = false

    /** [resource] when tracked, null when this session already closed. */
    fun <T : Closeable> track(resource: T): T? = synchronized(lock) {
        if (closed) null else resource.also { resources += it }
    }

    fun untrack(resource: Closeable) = synchronized(lock) { resources -= resource }

    fun close() {
        val copy = synchronized(lock) {
            closed = true
            resources.toList().also { resources.clear() }
        }
        copy.forEach { runCatching { it.close() } }
    }
}

internal class MulticastProxy(context: Context) {
    private val appContext = context.applicationContext
    @Volatile private var server: ServerSocket? = null
    @Volatile private var target: MulticastTarget? = null
    @Volatile private var session: ProxySession? = null
    private var lock: WifiManager.MulticastLock? = null

    @Synchronized
    fun start(url: String): String? {
        val wanted = parseMulticast(url) ?: return null
        server?.takeIf { !it.isClosed && target == wanted }?.let {
            return "http://127.0.0.1:${it.localPort}/multicast.ts"
        }
        stopLocked()
        return try {
            val srv = ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"))
            server = srv
            target = wanted
            acquireLock()
            Thread({ acceptLoop(srv, wanted) }, "multicast-proxy").apply { isDaemon = true; start() }
            app.tiviate.data.EventLog.note("Player", "${wanted.scheme.uppercase()} multicast ${wanted.group}:${wanted.port} via local proxy")
            "http://127.0.0.1:${srv.localPort}/multicast.ts"
        } catch (e: Exception) {
            app.tiviate.data.EventLog.problem("Player", "Local multicast proxy failed: ${e.message}")
            stopLocked()
            null
        }
    }

    private fun acquireLock() {
        runCatching {
            val wifi = appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            lock = wifi?.createMulticastLock("xivimate-multicast")?.apply {
                setReferenceCounted(false)
                acquire()
            }
        }
    }

    private fun acceptLoop(srv: ServerSocket, wanted: MulticastTarget) {
        while (!srv.isClosed) {
            val socket = try { srv.accept() } catch (e: Exception) { return }
            // Swap under the same lock stop() takes, so a client accepted
            // as the proxy stops cannot install a session stop() missed.
            val mine = synchronized(this) {
                if (srv.isClosed || server !== srv) null else {
                    // The previous client goes whole (socket and group
                    // join), not just its socket: its serve thread may be
                    // parked in receive().
                    session?.close()
                    ProxySession().also { session = it; it.track(socket) }
                }
            } ?: run { runCatching { socket.close() }; return }
            Thread({ serve(socket, wanted, mine) }, "multicast-client").apply { isDaemon = true; start() }
        }
    }

    private fun serve(socket: Socket, wanted: MulticastTarget, session: ProxySession) {
        var joined: MulticastSocket? = null
        try {
            socket.soTimeout = 10_000
            // Each datagram is written as it arrives (~1.3 KB of TS): Nagle on
            // the localhost socket could hold a packet for a delayed ACK,
            // adding avoidable jitter before the player's first frame.
            socket.tcpNoDelay = true
            // Join the group before reading the request headers: the IGMP join
            // (and the wait for the group's next packet) then overlaps the
            // client's GET instead of starting serially after it.
            val group = InetAddress.getByName(wanted.group)
            joined = MulticastSocket(null).apply {
                reuseAddress = true
                receiveBufferSize = 2 * 1024 * 1024
                bind(InetSocketAddress(wanted.port))
                soTimeout = 10_000
                joinGroup(InetSocketAddress(group, wanted.port), null)
            }
            if (session.track(joined) == null) return // stopped/replaced while joining
            val reader = BufferedReader(InputStreamReader(socket.getInputStream()))
            reader.readLine() ?: return
            var headerLines = 0
            while (true) {
                val line = reader.readLine() ?: break
                if (line.isEmpty() || ++headerLines > 64) break
            }
            val out = socket.getOutputStream()
            out.write(
                ("HTTP/1.1 200 OK\r\nContent-Type: video/mp2t\r\n" +
                    "Cache-Control: no-cache\r\nConnection: close\r\n\r\n").toByteArray(),
            )
            out.flush()
            // Silence is not end-of-stream: only stop() closing the socket ends
            // the receive loop, so a quiet group does not drop the HTTP body.
            joined.soTimeout = 0
            val buffer = ByteArray(65_536)
            while (!socket.isClosed) {
                val packet = DatagramPacket(buffer, buffer.size)
                joined.receive(packet)
                if (wanted.source != null && packet.address.hostAddress != wanted.source) continue
                if (wanted.scheme == "rtp") {
                    val payload = rtpPayload(packet.data, packet.length) ?: continue
                    out.write(packet.data, payload.first, payload.last - payload.first + 1)
                } else {
                    out.write(packet.data, 0, packet.length)
                }
            }
        } catch (e: Exception) {
            // Client left, group silent or socket closed on channel change:
            // ending the HTTP body lets the player's own recovery decide.
        } finally {
            joined?.let { ms ->
                session.untrack(ms)
                runCatching { ms.leaveGroup(InetSocketAddress(InetAddress.getByName(wanted.group), wanted.port), null) }
                runCatching { ms.close() }
            }
            runCatching { socket.close() }
        }
    }

    @Synchronized
    fun stop() = stopLocked()

    private fun stopLocked() {
        session?.close(); session = null
        runCatching { server?.close() }; server = null
        target = null
        runCatching { if (lock?.isHeld == true) lock?.release() }
        lock = null
    }
}
