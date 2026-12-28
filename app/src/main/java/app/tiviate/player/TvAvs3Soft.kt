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
 * AVS3 software decoding is cancelled (owner, 2026-12-24, after repeated
 * cross-compile failures): AVS3 is hardware-only, the third-party libuavs3d.so is
 * no longer packaged or linked, and this renderer is no longer installed
 * in either player. The class remains only so old references compile;
 * [available] is always false and it never claims a format.
 */
@OptIn(UnstableApi::class)
internal object TvAvs3Soft {

    val available: Boolean = false

    @JvmStatic external fun nativeCreate(threads: Int): Long
    @JvmStatic external fun nativeDecode(handle: Long, data: ByteArray, ptsUs: Long)
    @JvmStatic external fun nativeFlush(handle: Long)
    @JvmStatic external fun nativeReset(handle: Long)
    @JvmStatic external fun nativePeek(handle: Long, meta: IntArray): Long
    @JvmStatic external fun nativePoll(
        handle: Long, yPlane: ByteBuffer, uPlane: ByteBuffer, vPlane: ByteBuffer,
    ): Long
    @JvmStatic external fun nativeDelete(handle: Long)
}

@OptIn(UnstableApi::class)
internal class TvAvs3SoftRenderer(
    allowedJoiningTimeMs: Long,
    eventHandler: Handler?,
    eventListener: VideoRendererEventListener?,
    maxDroppedFramesToNotify: Int,
    /** "Always software" decoder choice: claim AVS3 even with a hardware decoder registered. */
    private val claimAllAvs: Boolean = false,
) : DecoderVideoRenderer(allowedJoiningTimeMs, eventHandler, eventListener, maxDroppedFramesToNotify) {

    override fun getName(): String = "TvAvs3SoftRenderer"

    override fun supportsFormat(format: Format): Int =
        RendererCapabilities.create(C.FORMAT_UNSUPPORTED_TYPE)

    override fun createDecoder(
        format: Format,
        cryptoConfig: CryptoConfig?,
    ): TvAvs3SoftDecoder = TvAvs3SoftDecoder()

    // Never claims a format (see above), so this is unreachable; release
    // anyway -- ownership of the buffer passes to the renderer, and the
    // old no-op here is what made AVS+ software pictures black (the base
    // class has no GL path for a plain SurfaceView; TvAvsSoft now writes
    // the frame into the surface itself).
    override fun renderOutputBufferToSurface(outputBuffer: VideoDecoderOutputBuffer, surface: Surface) {
        outputBuffer.release()
    }

    override fun setDecoderOutputMode(outputMode: Int) = Unit

    override fun canReuseDecoder(
        decoderName: String,
        oldFormat: Format,
        newFormat: Format,
    ): DecoderReuseEvaluation =
        DecoderReuseEvaluation(
            decoderName, oldFormat, newFormat,
            if (oldFormat.sampleMimeType == newFormat.sampleMimeType) {
                DecoderReuseEvaluation.REUSE_RESULT_YES_WITHOUT_RECONFIGURATION
            } else {
                DecoderReuseEvaluation.REUSE_RESULT_NO
            },
            0,
        )
}

@OptIn(UnstableApi::class)
@Suppress("UNCHECKED_CAST")
internal class TvAvs3SoftDecoder :
    SimpleDecoder<DecoderInputBuffer, VideoDecoderOutputBuffer, DecoderException>(
        Array(INPUT_BUFFERS) { DecoderInputBuffer(DecoderInputBuffer.BUFFER_REPLACEMENT_MODE_NORMAL) },
        // SimpleDecoder fills null slots via createOutputBuffer(), whose owner is this decoder.
        (arrayOfNulls<VideoDecoderOutputBuffer>(OUTPUT_BUFFERS) as Array<VideoDecoderOutputBuffer>),
    ), DecoderOutputBuffer.Owner<VideoDecoderOutputBuffer> {

    // Media3 1.11 SimpleDecoder no longer implements Owner itself; its
    // releaseOutputBuffer is protected, so expose it for the buffers.
    override fun releaseOutputBuffer(outputBuffer: VideoDecoderOutputBuffer) {
        super.releaseOutputBuffer(outputBuffer)
    }

    // Never created: the library is not loaded (available is always false and the
    // renderer never claims a format), so calling nativeCreate here would throw
    // UnsatisfiedLinkError if this dead class were ever instantiated.
    private var handle: Long = 0
    private val meta = IntArray(2)

    init {
        setInitialInputBufferSize(INITIAL_INPUT_SIZE)
    }

    override fun getName(): String = "TvAvs3SoftDecoder"

    override fun createInputBuffer(): DecoderInputBuffer =
        DecoderInputBuffer(DecoderInputBuffer.BUFFER_REPLACEMENT_MODE_NORMAL)

    override fun createOutputBuffer(): VideoDecoderOutputBuffer = VideoDecoderOutputBuffer(this)

    override fun createUnexpectedDecodeException(error: Throwable): DecoderException =
        DecoderException("AVS3 software decoder failed", error)

    override fun decode(
        inputBuffer: DecoderInputBuffer,
        outputBuffer: VideoDecoderOutputBuffer,
        reset: Boolean,
    ): DecoderException? {
        if (handle == 0L) return DecoderException("libuavs3d unavailable on this ABI")
        if (reset) TvAvs3Soft.nativeReset(handle)
        if (inputBuffer.isEndOfStream) {
            TvAvs3Soft.nativeFlush(handle)
        } else {
            val data = inputBuffer.data
            if (data != null && data.hasRemaining()) {
                val bytes = ByteArray(data.remaining())
                data.duplicate().get(bytes)
                TvAvs3Soft.nativeDecode(handle, bytes, inputBuffer.timeUs)
            }
        }
        val pts = TvAvs3Soft.nativePeek(handle, meta)
        if (pts == Long.MIN_VALUE) {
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
            VideoDecoderOutputBuffer.COLORSPACE_BT709,
        )
        val planes = checkNotNull(outputBuffer.yuvPlanes) { "YUV planes not initialized" }
        val framePts = TvAvs3Soft.nativePoll(handle, planes[0], planes[1], planes[2])
        outputBuffer.timeUs = if (framePts != Long.MIN_VALUE) framePts else pts
        return null
    }

    override fun release() {
        super.release()
        if (handle != 0L) {
            TvAvs3Soft.nativeDelete(handle)
            handle = 0
        }
    }

    private companion object {
        const val INPUT_BUFFERS = 4
        const val OUTPUT_BUFFERS = 4
        const val INITIAL_INPUT_SIZE = 1024 * 1024
        // N1-class boxes: two frame threads leave a core for audio/UI.
        const val THREADS = 2
    }
}
