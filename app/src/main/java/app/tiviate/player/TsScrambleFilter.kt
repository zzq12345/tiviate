package app.tiviate.player

import android.content.Context
import android.net.Uri
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * MPEG-TS with its scrambled elementary streams removed, for the system
 * player route.
 *
 * The owner's AVS2 3840x2160p50 sample that would not play (the other
 * thirteen 4K channels did) carries three tracks: clear AVS2 video, clear
 * AC-3, and an AV3A/Audio-Vivid track whose every TS packet is scrambled
 * (transport_scrambling_control 2/3, even/odd key; no PES prefix, no AATF
 * sync -- the payload is ciphertext). Nothing in the app handled scrambling:
 * Media3's AV3A reader never sees a frame sync so that track stays empty,
 * but the firmware's own player, handed the whole TS, can pick the
 * advertised Audio-Vivid track and fail the whole picture on it. The clear
 * picture and sound need no key: drop the scrambled packets and take the
 * scrambled stream out of the PMT, and what remains is an ordinary
 * AVS2 + AC-3 TS.
 *
 * Used only as a retry after the system player already failed the direct
 * link, so channels that play today keep their exact route.
 */

/** TS packet size; 192/204-byte variants are not broadcast here. */
internal const val TS_PACKET = 188

/** Whether a TS packet's payload is scrambled (transport_scrambling_control != 0). Pure. */
internal fun tsPacketScrambled(packet: ByteArray, offset: Int = 0): Boolean =
    packet.size - offset >= TS_PACKET &&
        packet[offset].toInt() == 0x47 &&
        (packet[offset + 3].toInt() and 0xC0) != 0

internal fun tsPacketPid(packet: ByteArray, offset: Int = 0): Int =
    ((packet[offset + 1].toInt() and 0x1F) shl 8) or (packet[offset + 2].toInt() and 0xFF)

/** MPEG-2 CRC-32 (poly 0x04C11DB7, init 0xFFFFFFFF, no final xor), as PMT sections carry. Pure. */
internal fun mpegCrc32(data: ByteArray, offset: Int, length: Int): Int {
    var crc = -1
    for (i in offset until offset + length) {
        crc = crc xor ((data[i].toInt() and 0xFF) shl 24)
        repeat(8) { crc = if (crc < 0) (crc shl 1) xor 0x04C11DB7 else crc shl 1 }
    }
    return crc
}

/**
 * Streaming TS filter: scrambled packets are dropped and, once a scrambled
 * PID is known, PMT sections are rewritten without that elementary stream
 * (section length and CRC fixed, packet re-stuffed). Everything else passes
 * byte-for-byte. Feed arbitrary chunks; [process] returns what may go out.
 */
internal class TsScrambleFilter {
    private var carry = ByteArray(0)
    private val scrambledPids = mutableSetOf<Int>()
    private val pmtPids = mutableSetOf<Int>()
    var droppedPackets = 0L
        private set

    fun process(chunk: ByteArray, length: Int = chunk.size): ByteArray {
        val data = if (carry.isEmpty()) chunk.copyOf(length) else carry + chunk.copyOf(length)
        // Resync on the first sync byte whose 188-step also syncs (or is the end).
        var start = 0
        while (start < data.size && !(data[start].toInt() == 0x47 &&
                (start + TS_PACKET >= data.size || data[start + TS_PACKET].toInt() == 0x47))
        ) start++
        val whole = (data.size - start) / TS_PACKET * TS_PACKET
        carry = data.copyOfRange(start + whole, data.size)
        val out = java.io.ByteArrayOutputStream(whole)
        var at = start
        while (at < start + whole) {
            val pid = tsPacketPid(data, at)
            when {
                tsPacketScrambled(data, at) -> {
                    scrambledPids += pid
                    droppedPackets++
                }
                pid == 0 -> {
                    notePat(data, at)
                    out.write(data, at, TS_PACKET)
                }
                pid in pmtPids && scrambledPids.isNotEmpty() ->
                    out.write(rewritePmt(data.copyOfRange(at, at + TS_PACKET)))
                else -> out.write(data, at, TS_PACKET)
            }
            at += TS_PACKET
        }
        return out.toByteArray()
    }

    /** PAT: remember the PMT PID(s) it names (program 0 is the NIT, skipped). */
    private fun notePat(packet: ByteArray, offset: Int) {
        val section = sectionOf(packet, offset) ?: return
        if (section.isEmpty() || section[0].toInt() != 0) return
        val length = sectionLength(section) ?: return
        var i = 8
        while (i + 4 <= length - 4 && i + 4 <= section.size) {
            val program = ((section[i].toInt() and 0xFF) shl 8) or (section[i + 1].toInt() and 0xFF)
            val pid = ((section[i + 2].toInt() and 0x1F) shl 8) or (section[i + 3].toInt() and 0xFF)
            if (program != 0) pmtPids += pid
            i += 4
        }
    }

    /** One PMT packet with scrambled elementary streams removed; unchanged when none match. */
    private fun rewritePmt(packet: ByteArray): ByteArray {
        val section = sectionOf(packet, 0) ?: return packet
        if (section.isEmpty() || section[0].toInt() != 2) return packet
        val length = sectionLength(section) ?: return packet
        if (length > section.size || length < 12 + 4) return packet
        val programInfoLength = ((section[10].toInt() and 0x0F) shl 8) or (section[11].toInt() and 0xFF)
        var i = 12 + programInfoLength
        val kept = java.io.ByteArrayOutputStream()
        kept.write(section, 0, i)
        var removed = false
        while (i + 5 <= length - 4) {
            val pid = ((section[i + 1].toInt() and 0x1F) shl 8) or (section[i + 2].toInt() and 0xFF)
            val esInfoLength = ((section[i + 3].toInt() and 0x0F) shl 8) or (section[i + 4].toInt() and 0xFF)
            val entryLength = 5 + esInfoLength
            if (i + entryLength > length - 4) return packet
            if (pid in scrambledPids) removed = true else kept.write(section, i, entryLength)
            i += entryLength
        }
        if (!removed) return packet
        val body = kept.toByteArray()
        // section_length counts everything after its own field, CRC included.
        val newLength = body.size - 3 + 4
        body[1] = ((body[1].toInt() and 0xF0) or (newLength shr 8)).toByte()
        body[2] = (newLength and 0xFF).toByte()
        val crc = mpegCrc32(body, 0, body.size)
        val sectionOut = body + byteArrayOf(
            (crc shr 24).toByte(), (crc shr 16).toByte(), (crc shr 8).toByte(), crc.toByte(),
        )
        // Rebuild the packet: same header (continuity included), pointer 0,
        // the shorter section, then 0xFF stuffing.
        val out = ByteArray(TS_PACKET) { 0xFF.toByte() }
        packet.copyInto(out, 0, 0, 4)
        // No adaptation field on the rewritten packet: payload only.
        out[3] = ((out[3].toInt() and 0xCF) or 0x10).toByte()
        out[4] = 0
        sectionOut.copyInto(out, 5, 0, minOf(sectionOut.size, TS_PACKET - 5))
        return out
    }

    /** The section carried by a payload-unit-start packet, or null. */
    private fun sectionOf(packet: ByteArray, offset: Int): ByteArray? {
        if (packet[offset + 1].toInt() and 0x40 == 0) return null
        val afc = (packet[offset + 3].toInt() shr 4) and 3
        var at = offset + 4
        if (afc == 2) return null
        if (afc == 3) at += 1 + (packet[at].toInt() and 0xFF)
        if (at >= offset + TS_PACKET) return null
        val pointer = packet[at].toInt() and 0xFF
        at += 1 + pointer
        if (at >= offset + TS_PACKET) return null
        return packet.copyOfRange(at, offset + TS_PACKET)
    }

    private fun sectionLength(section: ByteArray): Int? {
        if (section.size < 3) return null
        return 3 + (((section[1].toInt() and 0x0F) shl 8) or (section[2].toInt() and 0xFF))
    }
}

/**
 * Localhost re-serve of one TS link with scrambled streams stripped (see
 * [TsScrambleFilter]), for the system player retry. http/https are fetched
 * with the channel's headers; file/content are read locally. Range requests
 * are honoured by skipping, so a local film still seeks (approximately:
 * dropped packets shift offsets, which a TS demuxer tolerates by resync).
 */
internal class TsScrambleProxy(private val context: Context, private val http: OkHttpClient) {
    @Volatile private var server: ServerSocket? = null
    @Volatile private var session: ProxySession? = null
    @Volatile private var source: Triple<String, Map<String, String>, String>? = null

    @Synchronized
    fun start(url: String, headers: Map<String, String>, userAgent: String): String? {
        val scheme = url.substringBefore("://", "").lowercase()
        if (scheme !in setOf("http", "https", "file", "content")) return null
        val wanted = Triple(url, headers, userAgent)
        server?.takeIf { !it.isClosed && source == wanted }?.let {
            return "http://127.0.0.1:${it.localPort}/clear.ts"
        }
        stopLocked()
        return try {
            val srv = ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"))
            server = srv
            source = wanted
            Thread({ acceptLoop(srv, wanted) }, "ts-scramble-proxy").apply { isDaemon = true; start() }
            "http://127.0.0.1:${srv.localPort}/clear.ts"
        } catch (e: Exception) {
            app.tiviate.data.EventLog.problem("Player", "Scramble-filter proxy failed: ${e.message}")
            stopLocked()
            null
        }
    }

    private fun acceptLoop(srv: ServerSocket, wanted: Triple<String, Map<String, String>, String>) {
        while (!srv.isClosed) {
            val socket = try { srv.accept() } catch (e: Exception) { return }
            // Swap under the same lock stop() takes, so a client accepted
            // as the proxy stops cannot install a session stop() missed.
            val mine = synchronized(this) {
                if (srv.isClosed || server !== srv) null else {
                    // The previous client goes whole (socket and upstream
                    // stream), not just its socket: its serve thread may be
                    // parked reading the provider, holding the account's
                    // one connection beside the new client's.
                    session?.close()
                    ProxySession().also { session = it; it.track(socket) }
                }
            } ?: run { runCatching { socket.close() }; return }
            Thread({ serve(socket, wanted, mine) }, "ts-scramble-client").apply { isDaemon = true; start() }
        }
    }

    private fun serve(socket: Socket, wanted: Triple<String, Map<String, String>, String>, session: ProxySession) {
        val (url, headers, userAgent) = wanted
        try {
            socket.soTimeout = 15_000
            val reader = java.io.BufferedReader(java.io.InputStreamReader(socket.getInputStream()))
            reader.readLine() ?: return
            var rangeStart = 0L
            var headerLines = 0
            while (true) {
                val line = reader.readLine() ?: break
                if (line.isEmpty() || ++headerLines > 64) break
                if (line.startsWith("Range:", ignoreCase = true)) {
                    rangeStart = Regex("""bytes=(\d+)-""").find(line)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
                }
            }
            val opened = openSource(url, headers, userAgent, rangeStart) ?: run {
                socket.getOutputStream().write("HTTP/1.1 502 Bad Gateway\r\nConnection: close\r\n\r\n".toByteArray())
                return
            }
            // Tracked so stop/replacement closes the upstream read too;
            // refused (already stopped) means close it here and end.
            val input = session.track(opened) ?: run { runCatching { opened.close() }; return }
            val out = socket.getOutputStream()
            out.write(
                ("HTTP/1.1 200 OK\r\nContent-Type: video/mp2t\r\n" +
                    "Cache-Control: no-cache\r\nConnection: close\r\n\r\n").toByteArray(),
            )
            out.flush()
            val filter = TsScrambleFilter()
            val buffer = ByteArray(65_536)
            try {
              input.use { stream ->
                while (!socket.isClosed) {
                    val read = stream.read(buffer)
                    if (read < 0) break
                    val clear = filter.process(buffer, read)
                    if (clear.isNotEmpty()) out.write(clear)
                }
              }
            } finally {
                session.untrack(input)
            }
            if (filter.droppedPackets > 0) {
                app.tiviate.data.EventLog.note(
                    "Player",
                    "Scramble filter: dropped ${filter.droppedPackets} scrambled TS packets for the system player",
                )
            }
        } catch (e: Exception) {
            // Client left or source ended: ending the body lets recovery decide.
        } finally {
            runCatching { socket.close() }
        }
    }

    private fun openSource(url: String, headers: Map<String, String>, userAgent: String, rangeStart: Long): InputStream? {
        val scheme = url.substringBefore("://", "").lowercase()
        return try {
            when (scheme) {
                "http", "https" -> {
                    val request = Request.Builder().url(url)
                        .header("User-Agent", userAgent)
                        .apply {
                            headers.forEach { (k, v) -> if (!k.equals("User-Agent", true)) header(k, v) }
                            if (rangeStart > 0) header("Range", "bytes=$rangeStart-")
                        }
                        .build()
                    val response = http.newCall(request).execute()
                    if (!response.isSuccessful) {
                        response.close()
                        null
                    } else response.body?.byteStream() ?: run { response.close(); null }
                }
                "file" -> FileInputStream(File(Uri.parse(url).path ?: return null)).also { skipFully(it, rangeStart) }
                "content" -> context.contentResolver.openInputStream(Uri.parse(url))?.also { skipFully(it, rangeStart) }
                else -> null
            }
        } catch (e: Exception) {
            app.tiviate.data.EventLog.problem("Player", "Scramble filter could not open the link: ${e.message}")
            null
        }
    }

    private fun skipFully(stream: InputStream, bytes: Long) {
        var left = bytes
        while (left > 0) {
            val skipped = stream.skip(left)
            if (skipped <= 0) {
                if (stream.read() < 0) return
                left--
            } else left -= skipped
        }
    }

    @Synchronized
    fun stop() = stopLocked()

    private fun stopLocked() {
        session?.close()
        session = null
        server?.let { runCatching { it.close() } }
        server = null
        source = null
    }
}
