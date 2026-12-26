package app.tiviate.player

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.AvcConfig
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorInput
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.HevcConfig
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.TrackOutput
import java.io.ByteArrayOutputStream

/**
 * FLV for the TV build.
 *
 * Media3's own FLV extractor reads AVC video with AAC/MP3 sound, and trusts the file header's
 * audio/video flags. Live FLV as providers send it now is often HEVC (legacy CodecID 12), AV1
 * (13), VVC or AVS2 (14, told apart by the payload), Enhanced RTMP FourCC tags (`hvc1`, `av01`,
 * `vp09`, and the AVS spellings some encoders use), or a header that leaves a track out. This
 * extractor reads the tags itself and hands each picture to the box's hardware decoder for its
 * codec — AVS included, through [TvAvs] — so "unsupported FLV" stops meaning "not H.264".
 * The phone build keeps Media3's extractor unchanged.
 */
@OptIn(UnstableApi::class)
internal class TvFlvExtractor(
    private val avsMime: (TvAvs.Kind) -> String? = { TvAvs.mimeFor(it) },
) : Extractor {

    private var output: ExtractorOutput? = null
    private var started = false
    private var tracksEnded = false
    private var tagsSeen = 0
    private var firstTagMs = -1L
    private var lastTagMs = -1L
    /** Timestamp of the first actual sample: the zero samples are rebased to. */
    private var sampleBaseMs = -1L
    /** FLV timestamps are 32-bit ms and wrap every ~49.7 days of stream age. */
    private var wrapOffsetMs = 0L
    private var lastUnwrappedMs = -1L
    private var durationUs = C.TIME_UNSET
    private var metadataWidth = Format.NO_VALUE
    private var metadataHeight = Format.NO_VALUE
    private var metadataFrameRate = 0f

    private var videoTrack: TrackOutput? = null
    private var audioTrack: TrackOutput? = null
    private var videoFormat: Format? = null
    private var audioFormat: Format? = null
    private var video: VideoState? = null
    private var audioMime: String? = null

    private class VideoState(
        val kind: VideoKind,
        val mimeType: String,
        var nalUnitLength: Int = 4,
        var initializationData: List<ByteArray> = emptyList(),
        var width: Int = Format.NO_VALUE,
        var height: Int = Format.NO_VALUE,
        var frameRate: Float = 0f,
        var codecs: String? = null,
        var pixelWidthHeightRatio: Float = 1f,
        /** An AVS sequence header from the config tag, to ride with the first keyframe. */
        var prefix: ByteArray? = null,
        var configured: Boolean = false,
    )

    private enum class VideoKind(val label: String, val avs: TvAvs.Kind? = null) {
        AVC("H.264"), HEVC("H.265"), AV1("AV1"), VVC("H.266"), VP8("VP8"), VP9("VP9"),
        DOLBY_VISION("Dolby Vision"),
        AVS_PLUS("AVS+", TvAvs.Kind.AVS_PLUS), AVS2("AVS2", TvAvs.Kind.AVS2), AVS3("AVS3", TvAvs.Kind.AVS3),
        H263("H.263"),
    }

    override fun sniff(input: ExtractorInput): Boolean {
        val header = ByteArray(4)
        return try {
            input.peekFully(header, 0, 4, true) &&
                header[0] == 'F'.code.toByte() && header[1] == 'L'.code.toByte() && header[2] == 'V'.code.toByte()
        } finally {
            input.resetPeekPosition()
        }
    }

    override fun init(output: ExtractorOutput) {
        this.output = output
    }

    override fun read(input: ExtractorInput, seekPosition: PositionHolder): Int {
        if (!started) {
            if (!readHeader(input)) return Extractor.RESULT_END_OF_INPUT
            started = true
            output?.seekMap(SeekMap.Unseekable(durationUs))
        }
        val tagHeader = ByteArray(11)
        if (!input.readFully(tagHeader, 0, 11, true)) {
            endTracks()
            return Extractor.RESULT_END_OF_INPUT
        }
        val type = tagHeader[0].toInt() and 0x1F
        val size = u24(tagHeader, 1)
        val timestampMs = (u24(tagHeader, 4) or ((tagHeader[7].toInt() and 0xFF) shl 24)).toLong() and 0xFFFF_FFFFL
        if (size > MAX_TAG_BYTES) {
            endTracks()
            return Extractor.RESULT_END_OF_INPUT
        }
        val body = ByteArray(size)
        if (size > 0 && !input.readFully(body, 0, size, true)) {
            endTracks()
            return Extractor.RESULT_END_OF_INPUT
        }
        input.skipFully(4, true) // PreviousTagSize
        tagsSeen++
        if (type == TAG_AUDIO || type == TAG_VIDEO) {
            if (firstTagMs < 0) firstTagMs = timestampMs
            lastTagMs = timestampMs
        }
        when (type) {
            TAG_AUDIO -> if (body.isNotEmpty()) audioTag(body, timestampMs)
            TAG_VIDEO -> if (body.isNotEmpty()) videoTag(body, timestampMs)
            TAG_SCRIPT -> metadata(body)
        }
        maybeEndTracks()
        return Extractor.RESULT_CONTINUE
    }

    override fun seek(position: Long, timeUs: Long) {
        started = false
        // Without this, a seek back to the start (replay, archive restart) never called
        // endTracks again and preparation hung waiting for the track list.
        tracksEnded = false
        tagsSeen = 0
        firstTagMs = -1
        lastTagMs = -1
        sampleBaseMs = -1
        wrapOffsetMs = 0
        lastUnwrappedMs = -1
        durationUs = C.TIME_UNSET
        metadataWidth = Format.NO_VALUE
        metadataHeight = Format.NO_VALUE
        metadataFrameRate = 0f
        videoFormat = null
        audioFormat = null
        video = null
        audioMime = null
    }

    override fun release() = Unit

    private fun readHeader(input: ExtractorInput): Boolean {
        val header = ByteArray(9)
        if (!input.readFully(header, 0, 9, true)) return false
        if (header[0] != 'F'.code.toByte() || header[1] != 'L'.code.toByte() || header[2] != 'V'.code.toByte()) return false
        val dataOffset = u32(header, 5)
        if (dataOffset < 9 || dataOffset > 1024 * 1024) return false
        // Past any extra header bytes and PreviousTagSize0. The flags byte is not trusted:
        // tracks are whatever the tags actually carry.
        return input.skipFully((dataOffset - 9 + 4).toInt(), true)
    }

    private fun maybeEndTracks() {
        if (tracksEnded) return
        val both = videoFormat != null && audioFormat != null
        val oneForLongEnough = (videoFormat != null || audioFormat != null) &&
            (tagsSeen > 120 || (firstTagMs >= 0 && lastTagMs - firstTagMs > 2_000))
        if (both || oneForLongEnough) endTracks()
    }

    private fun endTracks() {
        if (tracksEnded) return
        tracksEnded = true
        output?.seekMap(SeekMap.Unseekable(durationUs))
        output?.endTracks()
    }

    private fun timeUs(timestampMs: Long, compositionMs: Int = 0): Long {
        // Rebase on the first sample, not the first tag: live FLV (Fengshows, say) sends its
        // script and codec-config tags stamped 0, then pictures stamped with the stream's age
        // (140,063,367 ms — 38 hours — when checked). Rebasing on the config tags put every
        // sample 38 hours into the future and nothing ever showed; PotPlayer rebases on the
        // first picture, and so does this.
        var unwrapped = timestampMs + wrapOffsetMs
        // A jump backwards of over half the 32-bit range is the wrap, not reordering
        // (audio/video interleave by seconds at most): without this every sample
        // after the wrap clamped to 0 and the picture froze for good.
        if (lastUnwrappedMs >= 0 && lastUnwrappedMs - unwrapped > 0x8000_0000L) {
            wrapOffsetMs += 0x1_0000_0000L
            unwrapped += 0x1_0000_0000L
        }
        if (unwrapped > lastUnwrappedMs) lastUnwrappedMs = unwrapped
        if (sampleBaseMs < 0) sampleBaseMs = unwrapped
        return ((unwrapped - sampleBaseMs + compositionMs).coerceAtLeast(0)) * 1_000L
    }

    // ------------------------------------------------------------------ metadata

    /** onMetaData's duration / width / height / framerate, read straight out of the AMF0 object. */
    private fun metadata(body: ByteArray) {
        fun number(key: String): Double? {
            val needle = key.toByteArray(Charsets.US_ASCII)
            var at = 0
            while (at + needle.size + 9 <= body.size) {
                if (needle.indices.all { body[at + it] == needle[it] } && body[at + needle.size].toInt() == 0) {
                    val bits = (0 until 8).fold(0L) { acc, i -> (acc shl 8) or (body[at + needle.size + 1 + i].toLong() and 0xFF) }
                    return Double.fromBits(bits)
                }
                at++
            }
            return null
        }
        number("duration")?.takeIf { it > 0 }?.let {
            durationUs = (it * 1_000_000).toLong()
            if (started) output?.seekMap(SeekMap.Unseekable(durationUs))
        }
        number("width")?.takeIf { it > 0 }?.let { metadataWidth = it.toInt() }
        number("height")?.takeIf { it > 0 }?.let { metadataHeight = it.toInt() }
        number("framerate")?.takeIf { it > 0 }?.let { metadataFrameRate = it.toFloat() }
    }

    // ------------------------------------------------------------------ audio

    private fun audioTag(body: ByteArray, timestampMs: Long) {
        val first = body[0].toInt() and 0xFF
        if (first shr 4 == 9) { // Enhanced RTMP audio
            val (packetType, at) = skipModEx(body, 1, first and 0x0F) ?: return
            if (packetType == PACKET_MULTITRACK_AUDIO) {
                multitrack(body, at, isAudio = true)?.let { (fourCc, trackPacketType, trackBody) ->
                    enhancedAudio(fourCc, trackPacketType, trackBody, timestampMs)
                }
                return
            }
            if (at + 4 > body.size) return
            enhancedAudio(fourCc(body, at), packetType, body.copyOfRange(at + 4, body.size), timestampMs)
            return
        }
        val channels = if (first and 1 != 0) 2 else 1
        val sampleRate = intArrayOf(5_512, 11_025, 22_050, 44_100)[(first shr 2) and 3]
        when (first shr 4) {
            10 -> { // AAC
                if (body.size < 2) return
                if (body[1].toInt() == 0) aacConfig(body.copyOfRange(2, body.size))
                else {
                    // Samples before any config tag were dropped and no audio track
                    // ever appeared; the header byte carries rate/channels meanwhile.
                    ensureAudioFormat(MimeTypes.AUDIO_AAC, sampleRate, channels)
                    audioSample(body.copyOfRange(2, body.size), timestampMs)
                }
            }
            2, 14 -> { // MP3
                ensureAudioFormat(MimeTypes.AUDIO_MPEG, if (first shr 4 == 14) 8_000 else sampleRate, channels)
                audioSample(body.copyOfRange(1, body.size), timestampMs)
            }
            0, 3 -> { // Linear PCM
                val encoding = if (first and 2 != 0) C.ENCODING_PCM_16BIT else C.ENCODING_PCM_8BIT
                ensureAudioFormat(MimeTypes.AUDIO_RAW, sampleRate, channels, pcmEncoding = encoding)
                audioSample(body.copyOfRange(1, body.size), timestampMs)
            }
            7 -> {
                ensureAudioFormat("audio/g711-alaw", 8_000, 1)
                audioSample(body.copyOfRange(1, body.size), timestampMs)
            }
            8 -> {
                ensureAudioFormat("audio/g711-mlaw", 8_000, 1)
                audioSample(body.copyOfRange(1, body.size), timestampMs)
            }
            // Speex, Nellymoser, ADPCM and the rest have no decoder on a TV box: left out.
        }
    }

    private fun enhancedAudio(fourCc: String, packetType: Int, body: ByteArray, timestampMs: Long) {
        when (fourCc.lowercase()) {
            "mp4a" -> if (packetType == 0) aacConfig(body) else if (packetType == 1) {
                ensureAudioFormat(MimeTypes.AUDIO_AAC, 48_000, 2)
                audioSample(body, timestampMs)
            }
            ".mp3" -> if (packetType == 1) {
                ensureAudioFormat(MimeTypes.AUDIO_MPEG, 44_100, 2)
                audioSample(body, timestampMs)
            }
            "opus" -> {
                if (packetType == 0) {
                    val channels = if (body.size > 9) body[9].toInt() and 0xFF else 2
                    val rate = if (body.size >= 16) u32le(body, 12) else 48_000
                    ensureAudioFormat(MimeTypes.AUDIO_OPUS, if (rate > 0) rate else 48_000, channels.coerceIn(1, 8), listOf(body))
                } else if (packetType == 1) {
                    ensureAudioFormat(MimeTypes.AUDIO_OPUS, 48_000, 2)
                    audioSample(body, timestampMs)
                }
            }
            "flac" -> {
                if (packetType == 0) {
                    // STREAMINFO (with or without the fLaC signature and block header in front).
                    val info = if (body.size >= 42 && fourCc(body, 0).equals("fLaC", ignoreCase = true)) {
                        body.copyOfRange(8, body.size)
                    } else body
                    var rate = 44_100
                    var channels = 2
                    if (info.size >= 18) {
                        rate = ((info[10].toInt() and 0xFF) shl 12) or ((info[11].toInt() and 0xFF) shl 4) or
                            ((info[12].toInt() and 0xFF) shr 4)
                        channels = ((info[12].toInt() shr 1) and 7) + 1
                    }
                    ensureAudioFormat(MimeTypes.AUDIO_FLAC, if (rate > 0) rate else 44_100, channels, listOf(body))
                } else if (packetType == 1) {
                    ensureAudioFormat(MimeTypes.AUDIO_FLAC, 44_100, 2)
                    audioSample(body, timestampMs)
                }
            }
            "ac-3" -> if (packetType == 1) {
                ensureAudioFormat(MimeTypes.AUDIO_AC3, 48_000, 2)
                audioSample(body, timestampMs)
            }
            "ec-3" -> if (packetType == 1) {
                ensureAudioFormat(MimeTypes.AUDIO_E_AC3, 48_000, 2)
                audioSample(body, timestampMs)
            }
        }
    }

    private fun aacConfig(config: ByteArray) {
        if (config.size < 2) return
        val objectType = (config[0].toInt() shr 3) and 0x1F
        val rateIndex = ((config[0].toInt() and 7) shl 1) or ((config[1].toInt() shr 7) and 1)
        var at = 2
        val sampleRate = if (rateIndex == 15 && config.size >= 5) {
            at = 5
            ((config[1].toInt() and 0x7F) shl 17) or ((config[2].toInt() and 0xFF) shl 9) or
                ((config[3].toInt() and 0xFF) shl 1) or ((config[4].toInt() shr 7) and 1)
        } else {
            AAC_SAMPLE_RATES.getOrElse(rateIndex) { 44_100 }
        }
        val channels = if (at <= config.size) {
            val shift = if (rateIndex == 15) 3 else 3
            ((config[at - 1].toInt() shr shift) and 0x0F).takeIf { it > 0 } ?: 2
        } else 2
        ensureAudioFormat(
            MimeTypes.AUDIO_AAC, sampleRate, channels.coerceIn(1, 8), listOf(config),
            codecs = "mp4a.40.$objectType",
        )
    }

    private fun ensureAudioFormat(
        mimeType: String,
        sampleRate: Int,
        channels: Int,
        initializationData: List<ByteArray> = emptyList(),
        codecs: String? = null,
        pcmEncoding: Int = Format.NO_VALUE,
    ) {
        if (audioFormat != null && audioMime == mimeType && initializationData.isEmpty()) return
        audioMime = mimeType
        val track = audioTrack ?: output?.track(2, C.TRACK_TYPE_AUDIO)?.also { audioTrack = it } ?: return
        val format = Format.Builder()
            .setId("flv-audio")
            .setContainerMimeType("video/x-flv")
            .setSampleMimeType(mimeType)
            .setCodecs(codecs)
            .setSampleRate(sampleRate)
            .setChannelCount(channels)
            .apply {
                if (initializationData.isNotEmpty()) setInitializationData(initializationData)
                if (pcmEncoding != Format.NO_VALUE) setPcmEncoding(pcmEncoding)
            }
            .build()
        if (format == audioFormat) return
        audioFormat = format
        track.format(format)
    }

    private fun audioSample(data: ByteArray, timestampMs: Long) {
        if (data.isEmpty() || audioFormat == null) return
        val track = audioTrack ?: return
        track.sampleData(ParsableByteArray(data), data.size)
        track.sampleMetadata(timeUs(timestampMs), C.BUFFER_FLAG_KEY_FRAME, data.size, 0, null)
    }

    // ------------------------------------------------------------------ video

    private fun videoTag(body: ByteArray, timestampMs: Long) {
        val first = body[0].toInt() and 0xFF
        if (first and 0x80 != 0) { // Enhanced RTMP video
            val frameType = (first shr 4) and 7
            if (frameType == 5) return // command frame
            val (packetType, at) = skipModEx(body, 1, first and 0x0F) ?: return
            if (packetType == PACKET_MULTITRACK_VIDEO) {
                multitrack(body, at, isAudio = false)?.let { (fourCc, trackPacketType, trackBody) ->
                    videoPacket(kindForFourCc(fourCc), trackPacketType, frameType, trackBody, 0, timestampMs, enhanced = true)
                }
                return
            }
            if (at + 4 > body.size) return
            videoPacket(kindForFourCc(fourCc(body, at)), packetType, frameType, body, at + 4, timestampMs, enhanced = true)
            return
        }
        val frameType = first shr 4
        if (frameType == 5) return
        when (val codec = first and 0x0F) {
            7, 12, 13, 14 -> {
                if (body.size < 2) return
                val packetType = body[1].toInt() and 0xFF
                var at = 2
                var compositionMs = 0
                // Composition time rides with coded frames — except AVS2 under CodecID 14, whose
                // frames start with a start code where the offset would be.
                if (packetType == 1 && body.size >= at + 3 && !isStartCode(body, at)) {
                    compositionMs = s24(body, at)
                    at += 3
                }
                val kind = when (codec) {
                    7 -> VideoKind.AVC
                    12 -> VideoKind.HEVC
                    13 -> VideoKind.AV1
                    else -> if (looksLikeAvs(body, at, packetType)) VideoKind.AVS2 else VideoKind.VVC
                }
                videoPacket(kind, packetType, frameType, body, at, timestampMs, compositionMs)
            }
            2 -> videoPacket(VideoKind.H263, 1, frameType, body, 1, timestampMs)
            // VP6 and screen video have no decoder on a TV box: left out.
        }
    }

    /** CodecID 14 is VVC in one extension and AVS2 in another; the payload tells them apart. */
    private fun looksLikeAvs(body: ByteArray, at: Int, packetType: Int): Boolean {
        if (packetType == 1) return isStartCode(body, at)
        // A VVC configuration record starts with version 1; an AVS2 sequence header (raw or the
        // struct some encoders write) does not look like one, and raw AVS starts with 00 00 01 B0.
        return isStartCode(body, at) || (body.getOrElse(at) { 0 }.toInt() and 0xFF) != 1
    }

    private fun kindForFourCc(fourCc: String): VideoKind? = when (fourCc.lowercase()) {
        "avc1" -> VideoKind.AVC
        "hvc1", "hev1" -> VideoKind.HEVC
        // Some encoders tag Dolby Vision in Enhanced RTMP FLV; the config/sample layout is
        // HEVC's, the track is labelled DV so the box's DV decoder (or base layer) takes it.
        "dvh1", "dvhe" -> VideoKind.DOLBY_VISION
        "av01" -> VideoKind.AV1
        "vvc1" -> VideoKind.VVC
        "vp08" -> VideoKind.VP8
        "vp09" -> VideoKind.VP9
        "cavs", "avs1", "avs+" -> VideoKind.AVS_PLUS
        "avs2", "avst" -> VideoKind.AVS2
        "avs3" -> VideoKind.AVS3
        else -> null
    }

    private fun videoPacket(
        kind: VideoKind?,
        packetType: Int,
        frameType: Int,
        body: ByteArray,
        at: Int,
        timestampMs: Long,
        compositionMs: Int = 0,
        enhanced: Boolean = false,
    ) {
        if (kind == null || at > body.size) return
        var data = body.copyOfRange(at, body.size)
        var composition = compositionMs
        // Enhanced CodedFrames (not CodedFramesX) carries an SI24 composition offset for
        // AVC/HEVC/VVC; legacy tags already had theirs read by the caller.
        if (enhanced && packetType == 1 && kind in setOf(VideoKind.AVC, VideoKind.HEVC, VideoKind.VVC, VideoKind.DOLBY_VISION) && data.size >= 3) {
            composition = s24(data, 0)
            data = data.copyOfRange(3, data.size)
        }
        when (packetType) {
            0 -> videoConfig(kind, data)
            1, 3 -> videoSample(kind, frameType, data, timestampMs, if (packetType == 3) 0 else composition)
            // 2: sequence end. 4: HDR metadata. 5: AV1 MPEG2TS descriptor. Nothing to play.
        }
    }

    private fun videoState(kind: VideoKind): VideoState? {
        video?.let { if (it.kind == kind) return it }
        val mime = when (kind) {
            VideoKind.AVC -> MimeTypes.VIDEO_H264
            VideoKind.HEVC -> MimeTypes.VIDEO_H265
            VideoKind.DOLBY_VISION -> MimeTypes.VIDEO_DOLBY_VISION
            VideoKind.AV1 -> MimeTypes.VIDEO_AV1
            VideoKind.VVC -> "video/vvc"
            VideoKind.VP8 -> MimeTypes.VIDEO_VP8
            VideoKind.VP9 -> MimeTypes.VIDEO_VP9
            VideoKind.H263 -> MimeTypes.VIDEO_H263
            else -> kind.avs?.let { avsMime(it) } ?: return null
        }
        return VideoState(kind, mime).also { video = it }
    }

    private fun videoConfig(kind: VideoKind, config: ByteArray) {
        val state = videoState(kind) ?: return
        when (kind) {
            VideoKind.AVC -> runCatching { AvcConfig.parse(ParsableByteArray(config)) }.getOrNull()?.let {
                state.nalUnitLength = it.nalUnitLengthFieldLength
                state.initializationData = it.initializationData
                state.width = it.width
                state.height = it.height
                state.codecs = it.codecs
                state.pixelWidthHeightRatio = it.pixelWidthHeightRatio
            }
            VideoKind.HEVC, VideoKind.DOLBY_VISION -> runCatching { HevcConfig.parse(ParsableByteArray(config)) }.getOrNull()?.let {
                state.nalUnitLength = it.nalUnitLengthFieldLength
                state.initializationData = it.initializationData
                state.width = it.width
                state.height = it.height
                state.codecs = if (kind == VideoKind.DOLBY_VISION) null else it.codecs
                state.pixelWidthHeightRatio = it.pixelWidthHeightRatio
            }
            VideoKind.AV1 -> state.initializationData = listOf(config)
            VideoKind.VVC -> {
                state.initializationData = listOf(config)
                if (config.size > 1) state.nalUnitLength = ((config[1].toInt() shr 6) and 3) + 1
            }
            VideoKind.AVS_PLUS, VideoKind.AVS2, VideoKind.AVS3 -> {
                // This kind's own sequence-header layout (AVS2/AVS3 differ
                // from AVS+; parsing them as AVS+ gave a nonsense size).
                val codes = AvsStartCodes.scan(config)
                AvsStartCodes.sequenceHeader(config, kind.avs ?: TvAvs.Kind.AVS_PLUS, codes)?.let { seq ->
                    state.width = seq.width
                    state.height = seq.height
                    state.frameRate = seq.frameRate
                    state.prefix = config
                    // csd-0 for vendor AVS decoders that ignore an in-band sequence header.
                    AvsStartCodes.sequenceHeaderBytes(config, codes)?.let { state.initializationData = listOf(it) }
                }
            }
            else -> Unit
        }
        state.configured = true
        emitVideoFormat(state)
    }

    private fun emitVideoFormat(state: VideoState) {
        val width = if (state.width > 0) state.width else metadataWidth
        val height = if (state.height > 0) state.height else metadataHeight
        if (width <= 0 || height <= 0) return // The decoder needs a real size; wait for config/metadata.
        val track = videoTrack ?: output?.track(1, C.TRACK_TYPE_VIDEO)?.also { videoTrack = it } ?: return
        val format = Format.Builder()
            .setId("flv-video")
            .setLabel(state.kind.label)
            .setContainerMimeType("video/x-flv")
            .setSampleMimeType(state.mimeType)
            .setCodecs(state.codecs)
            .setWidth(width)
            .setHeight(height)
            .setPixelWidthHeightRatio(state.pixelWidthHeightRatio)
            .apply {
                val frameRate = if (state.frameRate > 0) state.frameRate else metadataFrameRate
                if (frameRate > 0) setFrameRate(frameRate)
                // AVS allocate-on-input-ports decoders (MStar) size their input
                // buffers from maxInputSize; state it like the TS reader does.
                if (state.kind.avs != null) setMaxInputSize(width * height / 2)
                if (state.initializationData.isNotEmpty()) setInitializationData(state.initializationData)
            }
            .build()
        if (format == videoFormat) return
        videoFormat = format
        track.format(format)
    }

    private fun videoSample(
        kind: VideoKind,
        frameType: Int,
        data: ByteArray,
        timestampMs: Long,
        compositionMs: Int,
    ) {
        if (data.isEmpty()) return
        val state = videoState(kind) ?: return
        val composition = compositionMs
        val sample = when (kind) {
            VideoKind.AVC, VideoKind.HEVC, VideoKind.VVC, VideoKind.DOLBY_VISION -> annexB(data, state.nalUnitLength)
            VideoKind.AVS_PLUS, VideoKind.AVS2, VideoKind.AVS3 -> {
                val codes = AvsStartCodes.scan(data)
                AvsStartCodes.sequenceHeader(data, kind.avs ?: TvAvs.Kind.AVS_PLUS, codes)?.let { seq ->
                    if (state.initializationData.isEmpty()) {
                        AvsStartCodes.sequenceHeaderBytes(data, codes)?.let { state.initializationData = listOf(it) }
                    }
                    if (seq.width != state.width || seq.height != state.height) {
                        state.width = seq.width
                        state.height = seq.height
                        state.frameRate = seq.frameRate
                        state.configured = true
                        emitVideoFormat(state)
                    }
                }
                // CBR filler extensions carry no picture; the TS reader
                // strips them too (see AvsStartCodes.isFillerExtension).
                val stripped = AvsStartCodes.stripFillerExtensions(data, codes)
                val head = state.prefix
                if (head != null && !AvsStartCodes.has(data, AvsStartCodes.SEQUENCE_HEADER)) {
                    state.prefix = null
                    head + stripped
                } else stripped
            }
            else -> data
        }
        // The codec kind changed mid-stream (or no format yet): the old format must not
        // stay in front of the new codec's samples, or they are fed to the wrong decoder.
        if (videoFormat?.label != state.kind.label || videoFormat?.sampleMimeType != state.mimeType) {
            if (state.configured || metadataWidth > 0) emitVideoFormat(state)
            if (videoFormat?.label != state.kind.label || videoFormat?.sampleMimeType != state.mimeType) {
                return // No size yet: drop until the config tag arrives.
            }
        }
        val track = videoTrack ?: return
        val keyframe = frameType == 1 ||
            (kind.avs != null && AvsStartCodes.has(data, AvsStartCodes.INTRA_PICTURE))
        track.sampleData(ParsableByteArray(sample), sample.size)
        track.sampleMetadata(
            timeUs(timestampMs, composition),
            if (keyframe) C.BUFFER_FLAG_KEY_FRAME else 0,
            sample.size,
            0,
            null,
        )
    }

    /** Length-prefixed NAL units as Annex B, which is what the box's decoder is fed elsewhere. */
    private fun annexB(data: ByteArray, nalUnitLength: Int): ByteArray {
        if (data.size >= 4 && isStartCode(data, 0)) return data
        if (nalUnitLength !in 1..4) return data
        val out = ByteArrayOutputStream(data.size + 64)
        var at = 0
        while (at + nalUnitLength <= data.size) {
            var length = 0
            repeat(nalUnitLength) { length = (length shl 8) or (data[at + it].toInt() and 0xFF) }
            at += nalUnitLength
            if (length <= 0 || at + length > data.size) return data // Not length-prefixed after all.
            out.write(byteArrayOf(0, 0, 0, 1))
            out.write(data, at, length)
            at += length
        }
        return if (at == data.size && out.size() > 0) out.toByteArray() else data
    }

    // ------------------------------------------------------------------ Enhanced RTMP helpers

    /** Skips ModEx modifiers; returns the real packet type and where its body starts. */
    private fun skipModEx(body: ByteArray, start: Int, packetType: Int): Pair<Int, Int>? {
        var type = packetType
        var at = start
        while (type == 7) {
            if (at >= body.size) return null
            var size = (body[at].toInt() and 0xFF) + 1
            at++
            if (size == 256) {
                if (at + 2 > body.size) return null
                size = (((body[at].toInt() and 0xFF) shl 8) or (body[at + 1].toInt() and 0xFF)) + 1
                at += 2
            }
            at += size
            if (at >= body.size) return null
            type = body[at].toInt() and 0x0F
            at++
        }
        return type to at
    }

    /**
     * The default track (id 0, else the first) of a Multitrack packet:
     * its FourCC, packet type and body.
     */
    private fun multitrack(body: ByteArray, start: Int, isAudio: Boolean): Triple<String, Int, ByteArray>? {
        if (start >= body.size) return null
        val multitrackType = (body[start].toInt() shr 4) and 0x0F
        val packetType = body[start].toInt() and 0x0F
        var at = start + 1
        var fourCc: String? = null
        if (multitrackType != 2) { // ManyTracksManyCodecs carries a FourCC per track instead.
            if (at + 4 > body.size) return null
            fourCc = fourCc(body, at)
            at += 4
        }
        var first: Triple<String, Int, ByteArray>? = null
        while (at < body.size) {
            var trackFourCc = fourCc
            if (multitrackType == 2) {
                if (at + 4 > body.size) break
                trackFourCc = fourCc(body, at)
                at += 4
            }
            if (at >= body.size) break
            val trackId = body[at].toInt() and 0xFF
            at++
            val trackBody: ByteArray
            if (multitrackType == 0) { // OneTrack: the body runs to the end of the tag.
                trackBody = body.copyOfRange(at, body.size)
                at = body.size
            } else {
                if (at + 3 > body.size) break
                val size = u24(body, at)
                at += 3
                if (at + size > body.size) break
                trackBody = body.copyOfRange(at, at + size)
                at += size
            }
            val entry = Triple(trackFourCc ?: return null, packetType, trackBody)
            if (trackId == 0) return entry
            if (first == null) first = entry
        }
        return first
    }

    private companion object {
        const val TAG_AUDIO = 8
        const val TAG_VIDEO = 9
        const val TAG_SCRIPT = 18
        const val PACKET_MULTITRACK_AUDIO = 5
        const val PACKET_MULTITRACK_VIDEO = 6
        const val MAX_TAG_BYTES = 64 * 1024 * 1024
        val AAC_SAMPLE_RATES = intArrayOf(
            96_000, 88_200, 64_000, 48_000, 44_100, 32_000, 24_000, 22_050,
            16_000, 12_000, 11_025, 8_000, 7_350,
        )

        fun u24(data: ByteArray, at: Int): Int =
            ((data[at].toInt() and 0xFF) shl 16) or ((data[at + 1].toInt() and 0xFF) shl 8) or (data[at + 2].toInt() and 0xFF)

        fun s24(data: ByteArray, at: Int): Int {
            val value = u24(data, at)
            return if (value and 0x80_0000 != 0) value - 0x100_0000 else value
        }

        fun u32(data: ByteArray, at: Int): Long =
            (0 until 4).fold(0L) { acc, i -> (acc shl 8) or (data[at + i].toLong() and 0xFF) }

        fun u32le(data: ByteArray, at: Int): Int =
            (0 until 4).fold(0) { acc, i -> acc or ((data[at + i].toInt() and 0xFF) shl (8 * i)) }

        fun fourCc(data: ByteArray, at: Int): String =
            String(data, at, 4, Charsets.US_ASCII)

        fun isStartCode(data: ByteArray, at: Int): Boolean =
            at + 4 <= data.size && data[at].toInt() == 0 && data[at + 1].toInt() == 0 &&
                data[at + 2].toInt() == 1
    }
}
