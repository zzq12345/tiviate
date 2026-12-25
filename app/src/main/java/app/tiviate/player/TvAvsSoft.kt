package app.tiviate.player

import android.os.Handler
import android.view.Surface
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.util.UnstableApi
import androidx.media3.decoder.CryptoConfig
import androidx.media3.decoder.DecoderException
import androidx.media3.decoder.DecoderInputBuffer
import androidx.media3.decoder.DecoderOutputBuffer
import androidx.media3.decoder.SimpleDecoder
import androidx.media3.decoder.VideoDecoderOutputBuffer
import androidx.media3.exoplayer.DecoderReuseEvaluation
import androidx.media3.exoplayer.RendererCapabilities
import androidx.media3.exoplayer.video.DecoderVideoRenderer
import androidx.media3.exoplayer.video.VideoRendererEventListener
import java.nio.ByteBuffer

/**
 * AVS+ software fallback via a minimal static FFmpeg built in Actions
 * (tools/build-avs-ffmpeg.sh: cavs patched for the AVS+ broadcast
 * profile; DRA audio shares the bridge), statically linked into
 * libavssoftbridge.so. AVS2/AVS3 software decoding is cancelled (owner,
 * 2026-12-24): those kinds are hardware-only and this renderer never
 * claims them. This replaces nothing: Jellyfin's
 * media3-ffmpeg-decoder is audio-only (its video renderer is a stub), so it
 * stays for AC3/DTS and this renderer carries AVS pictures the chip cannot.
 *
 * Hardware stays first: appended after
 * the MediaCodec renderer, and claims only when the box registered no
 * hardware decoder for that kind (the AVS+ canonical label `video/avs` is
 * also a common vendor hardware spelling, hence the explicit hardware
 * check) -- or when that decoder failed to open / produced no picture and
 * the kind was forced to software ([TvAvs.forceSoftware]), in which case
 * the engine rebuilds with this renderer in front. Builds without the
 * FFmpeg prefix (local, phone) link stubs, [available] is false, and
 * nothing is claimed.
 */
@OptIn(UnstableApi::class)
internal object TvAvsSoft {

    val available: Boolean by lazy {
        // Never silent: a load failure here (16 KB page alignment, wrong ABI)
        // used to leave AVS+ with no renderer and nothing in the event log.
        runCatching {
            System.loadLibrary("avssoftbridge")
            val probe = nativeCreate(0, 1)
            if (probe != 0L) nativeDelete(probe)
            if (probe == 0L) {
                app.tiviate.data.EventLog.problem(
                    "Player",
                    "AVS+ software decoder unavailable in this build (bridge probe returned 0)",
                )
            }
            probe != 0L
        }.getOrElse { e ->
            app.tiviate.data.EventLog.problem(
                "Player",
                "AVS+ software decoder failed to load: ${e.javaClass.simpleName}: ${e.message}",
            )
            false
        }
    }

    /** A software decoder for [kind] is actually linked in: AVS+ only. */
    fun availableFor(kind: TvAvs.Kind): Boolean =
        available && kind == TvAvs.Kind.AVS_PLUS

    fun kindIndex(kind: TvAvs.Kind): Int {
        require(kind == TvAvs.Kind.AVS_PLUS) { "no software decoder for ${kind.label}" }
        return 0
    }

    @JvmStatic external fun nativeCreate(kind: Int, threads: Int): Long

    /** 0 when the picture was accepted; a negative FFmpeg error when it was not. */
    @JvmStatic external fun nativeDecode(handle: Long, data: ByteArray, ptsUs: Long): Int
    @JvmStatic external fun nativeFlush(handle: Long)
    @JvmStatic external fun nativeReset(handle: Long)
    @JvmStatic external fun nativePeek(handle: Long, meta: IntArray): Long
    @JvmStatic external fun nativePoll(
        handle: Long, yPlane: ByteBuffer, uPlane: ByteBuffer, vPlane: ByteBuffer,
    ): Long
    @JvmStatic external fun nativeDelete(handle: Long)

    /**
     * Write one YUV420P frame straight into [surface]'s ANativeWindow as
     * YV12 (the compositor converts to RGB), RGBA conversion as fallback.
     * False when the surface could not be locked/written.
     */
    @JvmStatic external fun nativeRenderToSurface(
        surface: Surface, yPlane: ByteBuffer, uPlane: ByteBuffer, vPlane: ByteBuffer,
        width: Int, height: Int, yStride: Int, uvStride: Int,
    ): Boolean
}

/**
 * Whether one software decoder may carry on from [oldFormat] to [newFormat].
 * Same MIME type is not enough: the patched cavs decoder refuses a width or
 * height change outright ("Width/height changing in BAVS"), and every
 * keyframe AU after an HD<->SD channel switch then errored in the bridge
 * and was dropped -- sound, black screen, forever. A size change must
 * recreate the decoder.
 */
internal fun canReuseAvsSoftDecoder(oldFormat: Format, newFormat: Format): Boolean =
    oldFormat.sampleMimeType == newFormat.sampleMimeType &&
        oldFormat.width == newFormat.width &&
        oldFormat.height == newFormat.height

@OptIn(UnstableApi::class)
internal class TvAvsSoftRenderer(
    allowedJoiningTimeMs: Long,
    eventHandler: Handler?,
    eventListener: VideoRendererEventListener?,
    maxDroppedFramesToNotify: Int,
    /** "Always software" decoder choice: claim AVS+ even with a hardware decoder. */
    private val claimAllAvs: Boolean = false,
) : DecoderVideoRenderer(allowedJoiningTimeMs, eventHandler, eventListener, maxDroppedFramesToNotify) {

    override fun getName(): String = "TvAvsSoftRenderer"

    override fun supportsFormat(format: Format): Int {
        val kind = TvAvs.kindForFormat(format.label, format.sampleMimeType)
        return if (TvAvsSoft.available && kind == TvAvs.Kind.AVS_PLUS &&
            (claimAllAvs || TvAvs.isSoftwareForced(kind) || TvAvs.hardwareMime(kind) == null)
        ) {
            RendererCapabilities.create(C.FORMAT_HANDLED)
        } else {
            RendererCapabilities.create(C.FORMAT_UNSUPPORTED_TYPE)
        }
    }

    override fun createDecoder(
        format: Format,
        cryptoConfig: CryptoConfig?,
    ): TvAvsSoftDecoder {
        val kind = checkNotNull(TvAvs.kindForFormat(format.label, format.sampleMimeType))
        return TvAvsSoftDecoder(kind, format)
    }

    private var renderFailNoted = false

    /**
     * The picture itself. PlayerView here is a plain SurfaceView (not the
     * GL surface view), so DecoderVideoRenderer hands every decoded YUV
     * frame to this method in SURFACE_YUV mode -- there is no base-class
     * GL path rendering it. This used to be a no-op: frames were decoded,
     * timed and silently swallowed (and never released, wedging the
     * 4-buffer output pool), which is exactly "black screen, sound plays"
     * on every AVS+ channel the software decoder carried. Ownership of
     * [outputBuffer] passes to us: release it whatever happens.
     */
    override fun renderOutputBufferToSurface(outputBuffer: VideoDecoderOutputBuffer, surface: Surface) {
        try {
            val planes = outputBuffer.yuvPlanes
            val strides = outputBuffer.yuvStrides
            val rendered = planes != null && planes.size >= 3 && strides != null && strides.size >= 3 &&
                outputBuffer.width > 0 && outputBuffer.height > 0 &&
                TvAvsSoft.nativeRenderToSurface(
                    surface, planes[0], planes[1], planes[2],
                    outputBuffer.width, outputBuffer.height, strides[0], strides[1],
                )
            if (!rendered && !renderFailNoted) {
                renderFailNoted = true
                app.tiviate.data.EventLog.problem(
                    "Player",
                    "AVS+ software decoder could not write its picture to the surface " +
                        "(${outputBuffer.width}x${outputBuffer.height})",
                )
            }
        } finally {
            outputBuffer.release()
        }
    }

    override fun setDecoderOutputMode(outputMode: Int) = Unit

    override fun canReuseDecoder(
        decoderName: String,
        oldFormat: Format,
        newFormat: Format,
    ): DecoderReuseEvaluation =
        DecoderReuseEvaluation(
            decoderName, oldFormat, newFormat,
            if (canReuseAvsSoftDecoder(oldFormat, newFormat)) {
                DecoderReuseEvaluation.REUSE_RESULT_YES_WITHOUT_RECONFIGURATION
            } else {
                DecoderReuseEvaluation.REUSE_RESULT_NO
            },
            0,
        )
}

@OptIn(UnstableApi::class)
@Suppress("UNCHECKED_CAST")
internal class TvAvsSoftDecoder(private val kind: TvAvs.Kind, format: Format? = null) :
    SimpleDecoder<DecoderInputBuffer, VideoDecoderOutputBuffer, DecoderException>(
        Array(INPUT_BUFFERS) { DecoderInputBuffer(DecoderInputBuffer.BUFFER_REPLACEMENT_MODE_NORMAL) },
        (arrayOfNulls<VideoDecoderOutputBuffer>(OUTPUT_BUFFERS) as Array<VideoDecoderOutputBuffer>),
    ), DecoderOutputBuffer.Owner<VideoDecoderOutputBuffer> {

    override fun releaseOutputBuffer(outputBuffer: VideoDecoderOutputBuffer) {
        super.releaseOutputBuffer(outputBuffer)
    }

    private var handle: Long = TvAvsSoft.nativeCreate(TvAvsSoft.kindIndex(kind), THREADS)
    private val meta = IntArray(2)
    private var decodeErrorNoted = false
    // Pictures fed vs frames out, for the event log: a soft decoder that
    // takes pictures and never gives one back (phone AVS.ts: spinner, no
    // error) must say so in the log instead of leaving nothing to go on.
    private var picturesFed = 0
    private var framesOut = 0
    private var noFrameNoted = false
    // The YUV the bridge hands back is 8-bit 4:2:0 in the stream's own primaries; telling
    // the GL renderer BT.709 for a BT.2020 (HDR Vivid / UHD AVS+) picture washed it out.
    private val colorSpace: Int = when (format?.colorInfo?.colorSpace) {
        C.COLOR_SPACE_BT2020 -> VideoDecoderOutputBuffer.COLORSPACE_BT2020
        C.COLOR_SPACE_BT601 -> VideoDecoderOutputBuffer.COLORSPACE_BT601
        else -> VideoDecoderOutputBuffer.COLORSPACE_BT709
    }

    init {
        setInitialInputBufferSize(INITIAL_INPUT_SIZE)
    }

    override fun getName(): String = "TvAvsSoftDecoder-${kind.label}"

    override fun createInputBuffer(): DecoderInputBuffer =
        DecoderInputBuffer(DecoderInputBuffer.BUFFER_REPLACEMENT_MODE_NORMAL)

    override fun createOutputBuffer(): VideoDecoderOutputBuffer = VideoDecoderOutputBuffer(this)

    override fun createUnexpectedDecodeException(error: Throwable): DecoderException =
        DecoderException("${kind.label} software decoder failed", error)

    override fun decode(
        inputBuffer: DecoderInputBuffer,
        outputBuffer: VideoDecoderOutputBuffer,
        reset: Boolean,
    ): DecoderException? {
        if (handle == 0L) return DecoderException("FFmpeg AVS decoder unavailable in this build")
        if (reset) TvAvsSoft.nativeReset(handle)
        if (inputBuffer.isEndOfStream) {
            TvAvsSoft.nativeFlush(handle)
        } else {
            val data = inputBuffer.data
            if (data != null && data.hasRemaining()) {
                val bytes = ByteArray(data.remaining())
                data.duplicate().get(bytes)
                picturesFed++
                val result = TvAvsSoft.nativeDecode(handle, bytes, inputBuffer.timeUs)
                if (result < 0 && !decodeErrorNoted) {
                    decodeErrorNoted = true
                    app.tiviate.data.EventLog.problem(
                        "Player",
                        "${kind.label} software decoder rejected a picture (FFmpeg error $result); " +
                            "the bridge rebuilds it and retries",
                    )
                }
            }
        }
        // Long.MIN_VALUE is the bridge's "no frame queued" sentinel. A frame's own PTS
        // may legitimately be negative (pre-roll before the stream clock's zero); treating
        // any negative PTS as "no frame" left that frame at the head of the native queue
        // forever -- frozen picture, and every later frame piling up behind it in memory.
        val pts = TvAvsSoft.nativePeek(handle, meta)
        if (pts == Long.MIN_VALUE || meta[0] <= 0 || meta[1] <= 0) {
            if (!noFrameNoted && framesOut == 0 && picturesFed >= NO_FRAME_PICTURES) {
                noFrameNoted = true
                app.tiviate.data.EventLog.problem(
                    "Player",
                    "${kind.label} software decoder fed $picturesFed pictures, no frame out yet " +
                        "(handle ${if (handle == 0L) "missing" else "open"})",
                )
            }
            if (inputBuffer.isEndOfStream) {
                outputBuffer.addFlag(C.BUFFER_FLAG_END_OF_STREAM)
            } else {
                outputBuffer.shouldBeSkipped = true
            }
            return null
        }
        val width = meta[0]
        val height = meta[1]
        outputBuffer.initForYuvFrame(
            width, height, width, (width + 1) / 2,
            colorSpace,
        )
        val planes = checkNotNull(outputBuffer.yuvPlanes) { "YUV planes not initialized" }
        val framePts = TvAvsSoft.nativePoll(handle, planes[0], planes[1], planes[2])
        outputBuffer.timeUs = if (framePts != Long.MIN_VALUE) framePts else pts
        if (framesOut++ == 0) {
            app.tiviate.data.EventLog.note(
                "Player",
                "${kind.label} software decoder first frame ${width}x$height after $picturesFed pictures",
            )
        }
        return null
    }

    override fun release() {
        super.release()
        if (handle != 0L) {
            TvAvsSoft.nativeDelete(handle)
            handle = 0
        }
    }

    private companion object {
        const val INPUT_BUFFERS = 4
        const val OUTPUT_BUFFERS = 4
        const val INITIAL_INPUT_SIZE = 1024 * 1024

        /** ~2 s of pictures with none out is a wedged decoder, not B-frame delay (2). */
        const val NO_FRAME_PICTURES = 50

        // One FFmpeg thread: cavs declares OTHER_THREADS only (its own
        // internal threadpool does the parallel work), so asking FFmpeg
        // for frame/slice threading bought nothing and risked the legacy
        // decode callback running under a threading wrapper it never
        // declared support for.
        const val THREADS = 1
    }
}
