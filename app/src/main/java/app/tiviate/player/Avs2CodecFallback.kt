package app.tiviate.player

import android.media.MediaCodec
import android.media.MediaFormat
import android.os.Handler
import android.os.Looper
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.TextureView
import androidx.media3.ui.PlayerView
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.ByteBuffer
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Second-level AVS2 fallback (Settings → Playback → Decoder, off by default):
 * the system MediaPlayer already failed with a format / no-picture verdict and
 * the rtp2http retries are spent, so the TS is pulled with OkHttp, demuxed
 * here, and the AVS2 elementary stream is fed straight to the named firmware
 * component (e.g. OMX.MS.AVS2.Decoder) on the PlayerView surface.
 *
 * Video only: no audio, subtitles or timeshift on this route, and the event
 * log says so. NETWORK failures never come here (reconnect owns those) and
 * SERVER_DIED never comes here (mediaserver already crashed once; opening the
 * component again risks another SIGSEGV). The switch is off by default
 * because on TCL/MStar firmware this very component's HAL crashed mediaserver
 * through the ordinary MediaCodec route -- it is an explicit opt-in retry.
 */

/** Pure gate, for tests. */
internal fun avs2CodecFallbackAllowed(
    switchOn: Boolean,
    failure: NativeFailure,
    kind: TvAvs.Kind?,
    url: String,
    decoderName: String?,
): Boolean {
    val scheme = url.substringBefore("://", "").lowercase()
    return switchOn &&
        failure == NativeFailure.FORMAT &&
        kind == TvAvs.Kind.AVS2 &&
        decoderName != null &&
        (scheme == "http" || scheme == "https")
}

/** One PES worth of AVS2 elementary stream with its presentation time. */
internal data class Avs2AccessUnit(val data: ByteArray, val ptsUs: Long)

/** 90 kHz PTS to microseconds: pts * 100 / 9 (not 10000 / 9). Pure, for tests. */
internal fun avs2PtsUs(pts90k: Long): Long = pts90k * 100 / 9

/**
 * Minimal MPEG-TS demuxer for the AVS2 video PID: PAT -> PMT (stream_type
 * 0xD2, or a private type named AVS2 by its registration descriptor, via
 * [TvAvs.kindForPmt]) -> PES assembly. Everything else is dropped.
 */
internal class Avs2TsDemuxer {
    private var pmtPid = -1
    private var videoPid = -1
    private val pes = ByteArrayOutputStream()
    private var pesPtsUs = 0L
    private var pesOpen = false

    val foundVideo: Boolean get() = videoPid >= 0

    /** Feed one 188-byte TS packet; returns a completed access unit, if any. */
    fun feed(packet: ByteArray, offset: Int = 0): Avs2AccessUnit? {
        if (packet.size - offset < 188 || packet[offset].toInt() != 0x47) return null
        val pusi = packet[offset + 1].toInt() and 0x40 != 0
        val pid = ((packet[offset + 1].toInt() and 0x1F) shl 8) or (packet[offset + 2].toInt() and 0xFF)
        val adaptation = (packet[offset + 3].toInt() shr 4) and 0x03
        var pos = offset + 4
        if (adaptation == 0 || adaptation == 2) return null // reserved / adaptation only
        if (adaptation == 3) {
            val length = packet[pos].toInt() and 0xFF
            pos += 1 + length
            if (pos >= offset + 188) return null
        }
        return when (pid) {
            0 -> { readPat(packet, pos, offset + 188, pusi); null }
            pmtPid -> { readPmt(packet, pos, offset + 188, pusi); null }
            videoPid -> readPes(packet, pos, offset + 188, pusi)
            else -> null
        }
    }

    private fun sectionStart(packet: ByteArray, pos: Int, end: Int, pusi: Boolean): Int {
        if (!pusi) return -1
        val pointer = packet[pos].toInt() and 0xFF
        val start = pos + 1 + pointer
        return if (start < end) start else -1
    }

    private fun readPat(packet: ByteArray, pos: Int, end: Int, pusi: Boolean) {
        val start = sectionStart(packet, pos, end, pusi)
        if (start < 0 || start + 12 > end || packet[start].toInt() != 0x00) return
        val sectionLength = ((packet[start + 1].toInt() and 0x0F) shl 8) or (packet[start + 2].toInt() and 0xFF)
        var i = start + 8
        val limit = minOf(end, start + 3 + sectionLength - 4)
        while (i + 4 <= limit) {
            val program = ((packet[i].toInt() and 0xFF) shl 8) or (packet[i + 1].toInt() and 0xFF)
            val pid = ((packet[i + 2].toInt() and 0x1F) shl 8) or (packet[i + 3].toInt() and 0xFF)
            if (program != 0) pmtPid = pid
            i += 4
        }
    }

    private fun readPmt(packet: ByteArray, pos: Int, end: Int, pusi: Boolean) {
        val start = sectionStart(packet, pos, end, pusi)
        if (start < 0 || start + 12 > end || packet[start].toInt() != 0x02) return
        val sectionLength = ((packet[start + 1].toInt() and 0x0F) shl 8) or (packet[start + 2].toInt() and 0xFF)
        val programInfoLength = ((packet[start + 10].toInt() and 0x0F) shl 8) or (packet[start + 11].toInt() and 0xFF)
        var i = start + 12 + programInfoLength
        val limit = minOf(end, start + 3 + sectionLength - 4)
        while (i + 5 <= limit) {
            val streamType = packet[i].toInt() and 0xFF
            val pid = ((packet[i + 1].toInt() and 0x1F) shl 8) or (packet[i + 2].toInt() and 0xFF)
            val esInfoLength = ((packet[i + 3].toInt() and 0x0F) shl 8) or (packet[i + 4].toInt() and 0xFF)
            val descriptors = if (i + 5 + esInfoLength <= end) {
                packet.copyOfRange(i + 5, i + 5 + esInfoLength)
            } else null
            if (TvAvs.kindForPmt(streamType, descriptors) == TvAvs.Kind.AVS2) videoPid = pid
            i += 5 + esInfoLength
        }
    }

    private fun readPes(packet: ByteArray, pos: Int, end: Int, pusi: Boolean): Avs2AccessUnit? {
        var completed: Avs2AccessUnit? = null
        var start = pos
        if (pusi) {
            if (pesOpen && pes.size() > 0) completed = Avs2AccessUnit(pes.toByteArray(), pesPtsUs)
            pes.reset()
            pesOpen = false
            // PES header: 00 00 01, stream_id, length(2), then optional fields.
            if (end - pos < 9 ||
                packet[pos].toInt() != 0 || packet[pos + 1].toInt() != 0 || packet[pos + 2].toInt() != 1
            ) return completed
            val flags = packet[pos + 7].toInt() and 0xFF
            val headerLength = packet[pos + 8].toInt() and 0xFF
            pesPtsUs = if (flags and 0x80 != 0 && end - pos >= 14) {
                val b = { index: Int -> packet[pos + index].toLong() and 0xFF }
                val pts = ((b(9) shr 1) and 0x07 shl 30) or (b(10) shl 22) or
                    ((b(11) shr 1) and 0x7F shl 15) or (b(12) shl 7) or ((b(13) shr 1) and 0x7F)
                avs2PtsUs(pts)
            } else 0L
            start = pos + 9 + headerLength
            if (start > end) return completed
            pesOpen = true
        }
        if (pesOpen && start < end) pes.write(packet, start, end - start)
        return completed
    }

    /** Flush the last PES at end of stream, so a short file keeps its final frame. */
    fun flush(): Avs2AccessUnit? {
        if (!pesOpen || pes.size() == 0) return null
        pesOpen = false
        val unit = Avs2AccessUnit(pes.toByteArray(), pesPtsUs)
        pes.reset()
        return unit
    }
}

/**
 * OkHttp pull -> [Avs2TsDemuxer] -> named MediaCodec -> PlayerView surface.
 * One worker thread; callbacks on the main thread. [stop] cancels the call
 * and releases the codec, and a session counter makes late callbacks inert.
 */
internal class Avs2CodecPlayer(
    private val http: OkHttpClient,
    private val onRenderingStart: (width: Int, height: Int) -> Unit,
    private val onError: (String) -> Unit,
    private val onEnded: () -> Unit,
) {
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var session = 0
    @Volatile private var call: okhttp3.Call? = null
    private var worker: Thread? = null
    private var holder: SurfaceHolder? = null
    private var textureSurface: Surface? = null
    @Volatile private var surface: Surface? = null

    val active: Boolean get() = worker?.isAlive == true

    private val holderCallback = object : SurfaceHolder.Callback {
        override fun surfaceCreated(h: SurfaceHolder) {
            if (h === holder) surface = h.surface
        }
        override fun surfaceChanged(h: SurfaceHolder, format: Int, width: Int, height: Int) {
            if (h === holder) surface = h.surface
        }
        override fun surfaceDestroyed(h: SurfaceHolder) {
            if (h === holder) surface = null
        }
    }

    /** Point at [view]'s surface (guide ⇄ fullscreen), or detach with null. */
    fun attach(view: PlayerView?) {
        holder?.removeCallback(holderCallback)
        holder = null
        textureSurface?.release()
        textureSurface = null
        surface = null
        when (val surfaceView = view?.videoSurfaceView) {
            is SurfaceView -> {
                holder = surfaceView.holder.also { it.addCallback(holderCallback) }
                runCatching { holder?.setSizeFromLayout() }
                if (holder?.surface?.isValid == true) surface = holder?.surface
            }
            is TextureView -> surfaceView.surfaceTexture?.let {
                textureSurface = Surface(it)
                surface = textureSurface
            }
            else -> Unit
        }
    }

    fun start(url: String, headers: Map<String, String>, userAgent: String, decoderName: String, mime: String) {
        stop()
        val mine = ++session
        app.tiviate.data.EventLog.note(
            "Player",
            "AVS2 codec fallback: named decoder $decoderName ($mime) after the system player " +
                "failed; video only, no audio/subtitles/timeshift on this route",
        )
        worker = Thread({ run(mine, url, headers, userAgent, decoderName, mime) }, "avs2-codec-fallback")
            .also { it.isDaemon = true; it.start() }
    }

    fun stop() {
        session++
        call?.cancel()
        call = null
        worker?.interrupt()
        worker = null
    }

    private fun fail(mine: Int, why: String) {
        if (mine != session) return
        main.post { if (mine == session) onError(why) }
    }

    private fun run(
        mine: Int,
        url: String,
        headers: Map<String, String>,
        userAgent: String,
        decoderName: String,
        mime: String,
    ) {
        var codec: MediaCodec? = null
        try {
            val request = Request.Builder().url(url)
                .header("User-Agent", userAgent)
                .apply { headers.forEach { (name, value) -> if (!name.equals("User-Agent", true)) header(name, value) } }
                .build()
            val response = http.newCall(request).also { call = it }.execute()
            if (!response.isSuccessful) {
                fail(mine, "AVS2 codec fallback: HTTP ${response.code} from the source")
                return
            }
            val body = response.body ?: run {
                fail(mine, "AVS2 codec fallback: empty response from the source")
                return
            }
            val demuxer = Avs2TsDemuxer()
            var rendering = false
            var pictureWidth = 0
            var pictureHeight = 0
            var firstPtsUs = -1L
            var startWallMs = 0L
            val pending = ArrayDeque<Avs2AccessUnit>()

            fun ensureCodec(unit: Avs2AccessUnit): Boolean {
                if (codec != null) return true
                val sequence = AvsStartCodes.sequenceHeader(unit.data, TvAvs.Kind.AVS2) ?: return false
                val target = surface?.takeIf { it.isValid } ?: run {
                    fail(mine, "AVS2 codec fallback: no surface to decode to")
                    return false
                }
                val created = runCatching { MediaCodec.createByCodecName(decoderName) }.getOrElse {
                    fail(mine, "AVS2 codec fallback: cannot create $decoderName: ${it.message}")
                    return false
                }
                val format = MediaFormat.createVideoFormat(mime, sequence.width, sequence.height)
                format.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, sequence.width * sequence.height / 2)
                if (sequence.frameRate > 0) format.setFloat(MediaFormat.KEY_FRAME_RATE, sequence.frameRate)
                AvsStartCodes.csdBytes(unit.data)?.let {
                    format.setByteBuffer("csd-0", ByteBuffer.wrap(it))
                }
                runCatching {
                    created.configure(format, target, null, 0)
                    created.start()
                }.getOrElse {
                    runCatching { created.release() }
                    fail(mine, "AVS2 codec fallback: $decoderName configure/start failed: ${it.message}")
                    return false
                }
                codec = created
                pictureWidth = sequence.width
                pictureHeight = sequence.height
                app.tiviate.data.EventLog.note(
                    "Player",
                    "AVS2 codec fallback: $decoderName configured ${sequence.width}x${sequence.height} " +
                        "${sequence.frameRate}fps, plain surface path (no tunneling)",
                )
                return true
            }

            fun drain(endOfStream: Boolean) {
                val active = codec ?: return
                val info = MediaCodec.BufferInfo()
                while (mine == session) {
                    val index = runCatching { active.dequeueOutputBuffer(info, 0) }.getOrDefault(-1)
                    if (index < 0) break
                    // Pace by PTS against the wall clock so a fast pull does
                    // not play the picture at download speed.
                    if (firstPtsUs < 0 && info.presentationTimeUs > 0) {
                        firstPtsUs = info.presentationTimeUs
                        startWallMs = System.currentTimeMillis()
                    }
                    if (firstPtsUs >= 0 && !endOfStream) {
                        val dueMs = startWallMs + (info.presentationTimeUs - firstPtsUs) / 1000
                        val waitMs = dueMs - System.currentTimeMillis()
                        if (waitMs in 1..500) Thread.sleep(waitMs)
                    }
                    val render = info.size > 0
                    runCatching { active.releaseOutputBuffer(index, render) }
                    if (render && !rendering) {
                        rendering = true
                        main.post { if (mine == session) onRenderingStart(pictureWidth, pictureHeight) }
                        app.tiviate.data.EventLog.note(
                            "Player",
                            "AVS2 codec fallback: $decoderName is showing the picture (video only, no audio)",
                        )
                    }
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                }
            }

            fun queue(unit: Avs2AccessUnit): Boolean {
                val active = codec ?: return false
                var offset = 0
                while (offset < unit.data.size && mine == session) {
                    val index = runCatching { active.dequeueInputBuffer(10_000) }.getOrDefault(-1)
                    if (index < 0) {
                        drain(false)
                        continue
                    }
                    val buffer = active.getInputBuffer(index) ?: return false
                    val chunk = minOf(buffer.capacity(), unit.data.size - offset)
                    buffer.clear()
                    buffer.put(unit.data, offset, chunk)
                    active.queueInputBuffer(index, 0, chunk, unit.ptsUs, 0)
                    offset += chunk
                    drain(false)
                }
                return mine == session
            }

            fun feed(unit: Avs2AccessUnit): Boolean {
                if (!ensureCodec(unit)) {
                    // No sequence header yet: keep a few units, drop the rest.
                    if (pending.size < 8) pending.addLast(unit)
                    return true
                }
                while (pending.isNotEmpty()) {
                    if (!queue(pending.removeFirst())) return false
                }
                return queue(unit)
            }

            body.byteStream().use { input ->
                val packet = ByteArray(188)
                while (mine == session) {
                    if (!readPacket(input, packet)) break
                    demuxer.feed(packet)?.let { if (!feed(it)) return }
                }
            }
            if (mine != session) return
            demuxer.flush()?.let { feed(it) }
            // EOS + flush so the last frames are not dropped.
            codec?.let { active ->
                val index = runCatching { active.dequeueInputBuffer(10_000) }.getOrDefault(-1)
                if (index >= 0) {
                    runCatching {
                        active.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                    }
                }
                drain(true)
                runCatching { active.flush() }
            }
            if (!demuxer.foundVideo) {
                fail(mine, "AVS2 codec fallback: no AVS2 track in the TS from this link")
            } else if (!rendering) {
                fail(mine, "AVS2 codec fallback: $decoderName produced no picture")
            } else {
                main.post { if (mine == session) onEnded() }
            }
        } catch (e: Exception) {
            if (mine == session && e !is InterruptedException) {
                fail(mine, "AVS2 codec fallback failed: ${e.javaClass.simpleName}: ${e.message}")
            }
        } finally {
            codec?.let {
                runCatching { it.stop() }
                runCatching { it.release() }
            }
            call = null
        }
    }

    /** Read one sync-aligned 188-byte packet; false at end of stream. */
    private fun readPacket(input: InputStream, packet: ByteArray): Boolean {
        var first = input.read()
        while (first != -1 && first != 0x47) first = input.read()
        if (first == -1) return false
        packet[0] = 0x47
        var read = 1
        while (read < 188) {
            val count = input.read(packet, read, 188 - read)
            if (count < 0) return false
            read += count
        }
        return true
    }
}
