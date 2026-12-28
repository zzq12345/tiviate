package app.tiviate.player

import android.app.UiModeManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.media.MediaCodecList
import android.os.Build
import android.os.Handler
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.RendererCapabilities
import androidx.media3.exoplayer.mediacodec.MediaCodecInfo
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil
import androidx.media3.exoplayer.video.MediaCodecVideoRenderer
import androidx.media3.exoplayer.video.VideoRendererEventListener
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.TrackOutput
import androidx.media3.extractor.ts.ElementaryStreamReader
import androidx.media3.extractor.ts.TsPayloadReader
import java.io.ByteArrayOutputStream

/**
 * AVS+ / AVS2 / AVS3 on the TV build.
 *
 * Android has no standard AVS MIME type and Media3's TS reader drops the AVS stream types, so a
 * box whose chip decodes AVS in hardware never got the chance. The TV build therefore recognises
 * the PMT stream types itself (0x42 AVS+, 0xD2 AVS2, 0xD4 AVS3), asks the box which MIME type its
 * own decoder registered for that codec (Amlogic registers `video/avs` and `video/avs2`; other
 * vendors differ), and hands the elementary stream to that decoder unchanged. Some TV firmware
 * (TCL/MStar) decodes AVS2 in its native player but does not register an AVS MIME type for
 * third-party apps: the component is then found by name, or -- on a television only -- the
 * vendor's unified video decoder is tried under one of the MIME types it did register, with
 * [TvAvsVideoRenderer] forcing that component for the AVS-labelled track so an AVC/HEVC
 * decoder cannot take the picture instead.
 *
 * With no hardware decoder registered the track is still emitted, under the canonical MIME type
 * (`video/avs`, `video/avs2`, `video/avs3`). Only AVS+ has a bundled FFmpeg software decoder
 * (patched cavs; see TvAvsSoft.kt -- Jellyfin's FFmpeg is audio-only and cannot take a
 * picture); AVS2/AVS3 software decoding is cancelled (owner, 2026-12-24) and those kinds are
 * hardware-only. Hardware stays first: the MediaCodec renderer is ordered before the software
 * one. Only when the AVS+ box decoder is registered but fails to open (or opens and never
 * produces a picture) is AVS+ forced to software for the rest of the run ([forceSoftware]):
 * the player rebuilds with the software renderer in front and the track relabelled canonical,
 * instead of reconnecting into the same failing decoder. An AVS2/AVS3 hardware failure has
 * no software route and is logged as such ([noteNoSoftwareFallback]).
 */
@OptIn(UnstableApi::class)
internal object TvAvs {

    enum class Kind(
        val streamType: Int,
        val label: String,
        /** Canonical MIME type, used when the box has no hardware decoder. */
        val canonicalMime: String,
        val candidates: List<String>,
    ) {
        AVS_PLUS(0x42, "AVS+", "video/avs", listOf("video/avs", "video/cavs", "video/x-cavs", "video/avs-plus", "video/avsplus")),
        AVS2(0xD2, "AVS2", "video/avs2", listOf("video/avs2", "video/x-avs2", "video/avst")),
        AVS3(0xD4, "AVS3", "video/avs3", listOf("video/avs3", "video/x-avs3")),
    }

    fun kindForStreamType(streamType: Int): Kind? = Kind.entries.firstOrNull { it.streamType == streamType }

    /**
     * Which AVS kind a PMT entry carries, from its stream_type and ES descriptors.
     * The standard types (0x42/0xD2/0xD4) win. Some muxers instead carry AVS as
     * private data (0x06, or a user-private 0x80-0xFF type) named only by a
     * registration descriptor (tag 0x05) format_identifier -- "AVSV" is the
     * SMPTE-registered identifier for AVS video, and "AVS2"/"AVS3"/"CAVS" are
     * the spellings vendor muxers write. Without this those tracks were dropped
     * as unknown private data: sound, black screen, on a box that decodes AVS.
     * A registration identifier naming AVS is trusted even on a known non-AVS
     * video stream_type (muxers that reuse 0x1B for AVS exist), but a standard
     * AVS stream_type wins over it: some muxers write the generic "AVSV"
     * identifier on AVS2/AVS3 entries too, and that must not relabel them AVS+.
     */
    fun kindForPmt(streamType: Int, descriptors: ByteArray?): Kind? =
        kindForStreamType(streamType) ?: kindForDescriptors(descriptors)
            ?: if (streamType == 0x06 || streamType in 0x80..0xFF) {
                avs2VideoDescriptor(descriptors)
            } else {
                null
            }

    /**
     * AVS2 from its PMT video descriptor (GY/T 420 AVS2_video_descriptor,
     * tag 0x40, length 5: profile, level, extension layer, frame-rate code,
     * chroma, sample precision) when a muxer carried the picture as private
     * data instead of stream_type 0xD2. Tag 0x40 is also DVB's
     * network_name_descriptor, so this is only trusted on a private
     * stream_type and only when every field validates as AVS2 (the owner's
     * 3840x2160p50 sample carries `40 05 22 66 00 31 5F`: Main10 profile
     * 0x22, level 0x66, frame-rate code 6 = 50 fps, 4:2:0, 10-bit); a
     * five-character network name does not pass those checks.
     */
    internal fun avs2VideoDescriptor(descriptors: ByteArray?): Kind? {
        if (descriptors == null) return null
        var i = 0
        while (i + 2 <= descriptors.size) {
            val tag = descriptors[i].toInt() and 0xFF
            val length = descriptors[i + 1].toInt() and 0xFF
            if (i + 2 + length > descriptors.size) break
            if (tag == 0x40 && length == 5) {
                val profile = descriptors[i + 2].toInt() and 0xFF
                val extensionLayer = descriptors[i + 4].toInt() and 0xFF
                val frameRateCode = (descriptors[i + 5].toInt() shr 3) and 0x0F
                val chroma = descriptors[i + 5].toInt() and 0x03
                val samplePrecision = (descriptors[i + 6].toInt() shr 5) and 0x07
                val reserved = descriptors[i + 6].toInt() and 0x1F
                if (profile in AVS2_PROFILES && extensionLayer == 0 &&
                    frameRateCode in 1..13 && chroma in 1..2 &&
                    samplePrecision in 1..2 && reserved == 0x1F
                ) {
                    return Kind.AVS2
                }
            }
            i += 2 + length
        }
        return null
    }

    /** AVS2 profile_id values (Main Picture / Main / Main10 / Main 4:2:2 / Main10 4:2:2). */
    private val AVS2_PROFILES = setOf(0x12, 0x20, 0x22, 0x30, 0x32)

    /** The AVS kind a registration descriptor (tag 0x05) names, or null. */
    internal fun kindForDescriptors(descriptors: ByteArray?): Kind? {
        if (descriptors == null) return null
        var i = 0
        while (i + 2 <= descriptors.size) {
            val tag = descriptors[i].toInt() and 0xFF
            val length = descriptors[i + 1].toInt() and 0xFF
            // A declared length running past the descriptor block is a broken
            // PMT: stop instead of reading the bytes after it as a descriptor.
            if (i + 2 + length > descriptors.size) break
            if (tag == 0x05 && length >= 4 && i + 6 <= descriptors.size) {
                val id = descriptors.copyOfRange(i + 2, i + 6).toString(Charsets.US_ASCII).lowercase()
                when (id) {
                    "avs2" -> return Kind.AVS2
                    "avs3" -> return Kind.AVS3
                    // AVSV: SMPTE-registered AVS video identifier (AVS1/AVS+ broadcast).
                    "avsv", "cavs", "avs ", "avs+", "avsp", "avs1" -> return Kind.AVS_PLUS
                }
            }
            i += 2 + length
        }
        return null
    }

    /**
     * Which AVS kind an emitted [Format] is, from its label (the TS/FLV readers
     * label AVS tracks "AVS+"/"AVS2"/"AVS3", optionally " HDR Vivid") or MIME
     * type (canonical or a vendor spelling). The label matters when the box
     * registered one unified `video/avs` decoder for every kind: the MIME type
     * alone cannot say whether this picture is AVS+ or AVS2.
     */
    fun kindForFormat(label: String?, mimeType: String?): Kind? {
        val name = label?.trim()?.uppercase()
        if (name != null) {
            if (name.startsWith("AVS2")) return Kind.AVS2
            if (name.startsWith("AVS3")) return Kind.AVS3
            if (name.startsWith("AVS+") || name.startsWith("CAVS")) return Kind.AVS_PLUS
        }
        val mime = mimeType?.lowercase() ?: return null
        if (!isAvsMime(mime)) return null
        return when {
            "avs2" in mime -> Kind.AVS2
            "avs3" in mime -> Kind.AVS3
            else -> Kind.AVS_PLUS
        }
    }

    /**
     * Kinds whose box decoder failed this run and which now route to the FFmpeg
     * software renderer. Runtime only, never persisted: the next app start tries
     * the hardware again, and changing the decoder mode clears it.
     */
    private val softwareForced = java.util.Collections.synchronizedSet(mutableSetOf<Kind>())

    fun isSoftwareForced(kind: Kind?): Boolean = kind != null && kind in softwareForced

    fun anySoftwareForced(): Boolean = softwareForced.isNotEmpty()

    /** Route [kind] to software from now on; false when it already was, or
     * when the kind has no software decoder (AVS2/AVS3 are hardware-only). */
    fun forceSoftware(kind: Kind): Boolean =
        kind == Kind.AVS_PLUS && softwareForced.add(kind)

    fun clearSoftwareForced() {
        softwareForced.clear()
        noSoftwareNoted.clear()
    }

    private val noSoftwareNoted = java.util.Collections.synchronizedSet(mutableSetOf<Kind>())

    /** Event-log, once per kind per run, that an AVS2/AVS3 picture has no
     * software fallback: the box decoder is the only route. */
    fun noteNoSoftwareFallback(kind: Kind, reason: String) {
        if (kind == Kind.AVS_PLUS || !noSoftwareNoted.add(kind)) return
        app.tiviate.data.EventLog.note(
            "Player",
            "${kind.label}: $reason; no software decoder for ${kind.label} (hardware-only), " +
                "the box decoder is the only route",
        )
    }

    fun isAvsMime(mimeType: String?): Boolean {
        val mime = mimeType?.lowercase() ?: return false
        return mime.startsWith("video/") && ("avs" in mime || "cavs" in mime)
    }

    private val probed = mutableMapOf<Kind, String?>()
    private val probedDecoder = mutableMapOf<Kind, String?>()
    /** getCapabilitiesForType results by (component, type): the registry does not
     * change at runtime, and re-querying it on every probe/supportsFormat is
     * binder work on the playback path. Nulls are cached too (a type the
     * component rejects stays rejected), hence the wrapper. */
    private val capabilitiesCache =
        mutableMapOf<Pair<String, String>, android.media.MediaCodecInfo.CodecCapabilities?>()
    /** The probed component as a MediaCodecInfo, by (kind, secure). */
    private val decoderInfoCache = mutableMapOf<Pair<Kind, Boolean>, MediaCodecInfo>()

    /** Set from the renderer factory's context; gates the generic vendor-decoder fallback. */
    @Volatile
    private var tvDevice = false

    /**
     * The MIME type to label [kind] with: the one this box's hardware decoder registered when it
     * has one, otherwise the canonical type so the FFmpeg software decoder can take it.
     */
    @Synchronized
    fun mimeFor(kind: Kind): String {
        // Forced to software after a hardware failure: label canonical so the
        // software renderer claims it whatever spelling the box registered.
        if (isSoftwareForced(kind)) return kind.canonicalMime
        if (kind !in probed) {
            val chosen = probe(kind)
            probed[kind] = chosen?.first
            probedDecoder[kind] = chosen?.second
            val mime = chosen?.first
            if (chosen != null && mime != null) {
                app.tiviate.data.EventLog.note(
                    "Player",
                    "${kind.label}: box decoder ${chosen.second} ($mime)" +
                        (if (isAvsMime(mime)) "" else " -- no AVS MIME type registered, " +
                            "the AVS-labelled track is routed to this component under its registered type") +
                        if (isMStarDecoder(chosen.second)) " -- MStar decoder: tunneling disabled " +
                            "(allocate-on-ports/loaded-to-idle quirks, plain surface path)" else "",
                )
            } else if (kind == Kind.AVS_PLUS) {
                app.tiviate.data.EventLog.note(
                    "Player",
                    "${kind.label}: no hardware decoder on this box, FFmpeg software fallback (${kind.canonicalMime})",
                )
            } else {
                noteNoSoftwareFallback(kind, "no hardware decoder on this box")
            }
        }
        return probed[kind] ?: kind.canonicalMime
    }

    /**
     * Whether a decoder name is the box vendor's own (chip) decoder rather than a
     * software one. Android 9 boxes (E900V22C / S905L3A) predate
     * `isHardwareAccelerated`, and Media3's name heuristic does not flag every
     * vendor OMX component, so a registered AVS chip decoder was probed as
     * "no hardware decoder" and the 1080 picture never reached it.
     */
    internal fun isVendorDecoder(name: String): Boolean {
        val n = name.lowercase()
        return !n.startsWith("omx.google.") && !n.startsWith("c2.android.") &&
            !n.startsWith("c2.google.") && ".sw." !in n && "ffmpeg" !in n
    }

    private fun probe(kind: Kind): Pair<String, String>? {
        // Chip decoders only: a software AVS decoder would not keep up with a TV
        // picture. ALL_CODECS, not REGULAR: some vendor firmware registers the
        // AVS component only as an alias, which REGULAR_CODECS hides. Every
        // vendor video decoder is listed, not just AVS-typed ones: TCL/MStar
        // firmware decodes AVS2 in the native player while registering no AVS
        // MIME type (or only a component name that says avs2), so filtering by
        // MIME type first found nothing and the HTTP TS picture stayed black
        // on a television that decodes the same stream natively over RTP.
        val codecInfos = runCatching {
            MediaCodecList(MediaCodecList.ALL_CODECS).codecInfos
                .filter { !it.isEncoder && isVendorDecoder(it.name) }
        }.getOrDefault(emptyList())
        val hardware = codecInfos
            .map { it.name to it.supportedTypes.map { type -> type.lowercase() } }
            .filter { (_, types) -> types.any { it.startsWith("video/") } }
        // Declared maximum picture size per component. A TV often registers
        // several instances of the same decoder (a 1080-capped one beside the
        // 4K one); choosing by list order alone sent a 3840x2160 AVS2 picture
        // to a component that cannot take it -- black on a set whose native
        // player decodes the same stream (TCL 75V2, DIYP native).
        val maxSizes = mutableMapOf<String, Pair<Int, Int>>()
        val capabilityScores = mutableMapOf<String, Int>()
        for (info in codecInfos) {
            var bestSize = 0 to 0
            var bestScore = 0
            for (type in info.supportedTypes.filter { it.startsWith("video/") }) {
                val caps = capabilities(info, type) ?: continue
                val video = caps.videoCapabilities ?: continue
                val size = video.supportedWidths.upper to video.supportedHeights.upper
                if (size.first.toLong() * size.second > bestSize.first.toLong() * bestSize.second) {
                    bestSize = size
                }
                bestScore = maxOf(bestScore, capabilityScore(type, caps))
            }
            maxSizes[info.name] = bestSize
            capabilityScores[info.name] = bestScore
        }
        val relevant = hardware.filter { (name, types) ->
            types.any { isAvsMime(it) } || nameNamesKind(name, kind)
        }
        if (relevant.isNotEmpty()) {
            app.tiviate.data.EventLog.note(
                "Player",
                "${kind.label}: box AVS decoders " +
                    relevant.joinToString { (name, types) ->
                        "$name ${types.filter { it.startsWith("video/") }}" +
                            (maxSizes[name]?.takeIf { it.first > 0 }?.let { " max ${it.first}x${it.second}" } ?: "")
                    },
            )
        }
        val chosen = chooseDecoder(kind, hardware, allowGenericVendor = tvDevice, maxSizes = maxSizes, capabilityScores = capabilityScores)
        if (chosen == null && hardware.isNotEmpty()) {
            // No route found: name what the box does register, so the next
            // report shows whether an AVS component exists under a spelling
            // this probe does not know yet.
            app.tiviate.data.EventLog.note(
                "Player",
                "${kind.label}: no AVS decoder registered; vendor video decoders " +
                    hardware.joinToString { (name, types) -> "$name ${types.filter { it.startsWith("video/") }}" },
            )
        }
        return chosen
    }

    /** Cached [android.media.MediaCodecInfo.getCapabilitiesForType]. */
    private fun capabilities(
        info: android.media.MediaCodecInfo,
        type: String,
    ): android.media.MediaCodecInfo.CodecCapabilities? =
        synchronized(capabilitiesCache) {
            val key = info.name to type
            if (key in capabilitiesCache) capabilitiesCache[key]
            else runCatching { info.getCapabilitiesForType(type) }.getOrNull()
                .also { capabilitiesCache[key] = it }
        }

    /**
     * How well a component's declared capabilities cover broadcast AVS: a
     * 3840x2160 picture at 50/60 fps and 10-bit, not just a 4K width. A TV
     * registering a 4K30 instance beside the 4K60 one was picked by width
     * alone, and the 4K50 Main10 stream (the owner's AVS2 sample) then went
     * to a component that cannot take it. areSizeAndRateSupported is the
     * vendor's own answer; 10-bit shows as a Main10 profile level (HEVC
     * alias type) or a P010 colour format where the firmware declares one.
     */
    private fun capabilityScore(
        type: String,
        caps: android.media.MediaCodecInfo.CodecCapabilities,
    ): Int {
        val video = caps.videoCapabilities ?: return 0
        var score = 0
        fun sizeAndRate(width: Int, height: Int, rate: Double): Boolean =
            runCatching { video.areSizeAndRateSupported(width, height, rate) }.getOrDefault(false)
        when {
            sizeAndRate(3840, 2160, 60.0) -> score += 80
            sizeAndRate(3840, 2160, 50.0) -> score += 70
            sizeAndRate(3840, 2160, 30.0) -> score += 40
            sizeAndRate(1920, 1080, 60.0) -> score += 25
            sizeAndRate(1920, 1080, 50.0) -> score += 20
        }
        val tenBit = caps.colorFormats?.contains(COLOR_FORMAT_YUV_P010) == true ||
            (type == MimeTypes.VIDEO_H265 && caps.profileLevels?.any {
                it.profile == android.media.MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10 ||
                    it.profile == android.media.MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10HDR10 ||
                    it.profile == android.media.MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10HDR10Plus
            } == true)
        if (tenBit) score += 15
        return score
    }

    /** CodecCapabilities.COLOR_FormatYUVP010 (API 33); the value is inlined,
     * so naming it literally keeps old boxes parsing this class. */
    private const val COLOR_FORMAT_YUV_P010 = 54

    /**
     * Replace the factory's plain [MediaCodecVideoRenderer] in [out] with
     * [TvAvsVideoRenderer], keeping its place (ahead of the software
     * renderers). Extension renderers behind it are untouched.
     */
    fun installVideoRenderer(
        out: MutableList<Renderer>,
        context: Context,
        mediaCodecSelector: MediaCodecSelector,
        enableDecoderFallback: Boolean,
        eventHandler: Handler,
        eventListener: VideoRendererEventListener,
        allowedVideoJoiningTimeMs: Long,
        allowHardwareAvs: Boolean = true,
        avoidedDecoders: () -> Set<String> = { emptySet() },
        mStarAvs2NativeOnly: () -> Boolean = { false },
    ) {
        tvDevice = (context.getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager)?.currentModeType ==
            Configuration.UI_MODE_TYPE_TELEVISION ||
            context.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
        if (tvDevice) {
            // A probe that ran before the television was known (extractor or
            // settings first) cached "no decoder" without the generic vendor
            // fallback, and that answer stuck for the whole run: the AVS2
            // track stayed canonical and decoderless on a TV that decodes it.
            // Forget only the empty answers; a found decoder stays found.
            synchronized(this) {
                val empty = probed.filterValues { it == null }.keys.toList()
                empty.forEach { probed.remove(it); probedDecoder.remove(it) }
            }
        }
        val index = out.indexOfFirst { it is MediaCodecVideoRenderer }
        if (index < 0) return
        out[index] = TvAvsVideoRenderer(
            MediaCodecVideoRenderer.Builder(context)
                .setMediaCodecSelector(mediaCodecSelector)
                .setAllowedJoiningTimeMs(allowedVideoJoiningTimeMs)
                .setEnableDecoderFallback(enableDecoderFallback)
                .setEventHandler(eventHandler)
                .setEventListener(eventListener)
                .setMaxDroppedFramesToNotify(50),
            allowHardwareAvs,
            avoidedDecoders,
            mStarAvs2NativeOnly,
        )
    }

    /**
     * Which registered MIME type to label [kind] with, given the box's hardware decoders as
     * (name, supported types). Exact spellings first. Then a decoder whose own name names the
     * codec (several vendors register one unified AVS decoder under the generic `video/avs`
     * while the component name still says avs2/avs3; TCL/MStar firmware may register the
     * AVS2 component under an AVC/HEVC type only, or not name AVS in any type at all).
     * Then that generic unified AVS decoder itself: labelling AVS2 `video/avs2` when the box
     * only registered `video/avs` left the track with no decoder at all in native-hardware
     * mode -- sound, no picture, on a chip that decodes AVS2 fine. Last, on a television
     * only ([allowGenericVendor]), the TV vendor's unified video decoder under its HEVC/AVC
     * type: the native player on such a set decodes AVS2 through the same VPU, but no AVS
     * component is exposed to third-party apps, so the AVS-labelled track is routed to that
     * component explicitly ([TvAvsVideoRenderer]) instead of never reaching the hardware.
     * The generic decoder is the chip's video engine either way; if it truly cannot take
     * the stream it errors and the fallback chain reports it, instead of silence.
     */
    internal fun chooseMime(
        kind: Kind,
        hardware: List<Pair<String, List<String>>>,
        allowGenericVendor: Boolean = false,
    ): String? = chooseDecoder(kind, hardware, allowGenericVendor)?.first

    /** [chooseMime] with the component that must take the track: (MIME type, decoder name). */
    internal fun chooseDecoder(
        kind: Kind,
        hardware: List<Pair<String, List<String>>>,
        allowGenericVendor: Boolean = false,
        maxSizes: Map<String, Pair<Int, Int>> = emptyMap(),
        capabilityScores: Map<String, Int> = emptyMap(),
    ): Pair<String, String>? {
        // Among instances of one decoder prefer the plain (non-secure,
        // non-tunnelled) component with the largest declared picture: the
        // 1080-capped or secure instance listed first cannot take a
        // 3840x2160 AVS2 picture the 4K instance beside it decodes fine.
        fun score(name: String): Int {
            val n = name.lowercase()
            var score = 0
            if ("secure" !in n) score += 100
            if ("tunnel" !in n) score += 50
            val (width, height) = maxSizes[name] ?: (0 to 0)
            if (width >= 3840 && height >= 2160) score += 40
            else if (width >= 1920 && height >= 1080) score += 20
            else if (width > 0) score += 5
            // Declared size/rate/10-bit coverage (see capabilityScore): the
            // 4K60 Main10 instance must beat the 4K30 one beside it.
            score += capabilityScores[name] ?: 0
            return score
        }
        fun best(candidates: List<Pair<String, List<String>>>) =
            candidates.maxByOrNull { score(it.first) }
        val types = hardware.flatMap { it.second }.distinct()
        for (mime in (kind.candidates + types.filter { namesCodec(it, kind) }).distinct()) {
            best(hardware.filter { mime in it.second })?.let { return mime to it.first }
        }
        best(hardware.filter { (name, _) -> nameNamesKind(name, kind) })?.let { (name, supported) ->
            aliasMime(supported)?.let { return it to name }
        }
        if (kind != Kind.AVS_PLUS) {
            for (mime in listOf("video/avs", "video/cavs", "video/avst", "video/x-cavs")) {
                best(hardware.filter { mime in it.second })?.let { return mime to it.first }
            }
        }
        if (allowGenericVendor) {
            hardware
                .filter { (name, supported) ->
                    val n = name.lowercase()
                    // Any vendor component, whatever the SoC vendor calls
                    // itself: the token list missed spellings such as
                    // OMX.MS.HEVC.Decoder (MStar) and c2.vendor.*, and the
                    // generic route then never engaged on that television.
                    // Google/FFmpeg software stays out via isVendorDecoder.
                    isVendorDecoder(name) &&
                        ("decoder" in n || "dec" in n || "vdec" in n) &&
                        "secure" !in n && "tunnel" !in n &&
                        supported.any { it == MimeTypes.VIDEO_H265 || it == MimeTypes.VIDEO_H264 }
                }
                .maxByOrNull { (name, supported) ->
                    var total = score(name)
                    if (MimeTypes.VIDEO_H265 in supported) total += 2
                    if (MimeTypes.VIDEO_H264 in supported) total += 2
                    if (MimeTypes.VIDEO_MPEG2 in supported) total += 1
                    if ("video" in name.lowercase()) total += 1
                    if (TV_VENDOR_TOKENS.any { it in name.lowercase() }) total += 1
                    total
                }
                ?.let { (name, supported) -> aliasMime(supported)?.let { return it to name } }
        }
        return null
    }

    /** MStar-lineage component: OMX.MS.* / c2.ms.* on older TCL firmware, and
     * OMX.MTK.* / c2.mtk.* / mediatek on the MediaTek TV line that absorbed
     * MStar (Pentonic, e.g. MT9653 in the Thunderbird 鹏7 2025). Its AVS
     * decoders declare requires-allocate-on-input/output-ports +
     * requires-loaded-to-idle-after-allocation (media_codecs.xml, TCL 75V2:
     * OMX.MS.AVS2.Decoder video/avs2) and no tunneled playback; forcing the
     * tunnelled display-plane path on them is the suspected mediaserver
     * crash (SIGSEGV) in the owner's log. Never tunnel an AVS picture whose
     * selected decoder is MStar-lineage, at any size. */
    internal fun isMStarDecoder(name: String?): Boolean {
        val n = name?.lowercase() ?: return false
        return n.startsWith("omx.ms.") || n.startsWith("c2.ms.") || "mstar" in n ||
            n.startsWith("omx.mtk.") || n.startsWith("c2.mtk.") ||
            "mediatek" in n || "mtk" in n
    }

    /** MediaTek/MStar-lineage TV SoCs (Pentonic family) whose firmware often
     * registers no AVS2 MediaCodec component for third-party apps at all, so
     * [selectedDecoderName] is null and the decoder-name gate alone never
     * opens. Recognised from the Build identity fields instead: MT9653
     * (鹏7 2025, Build.HARDWARE=mt9653, board platform mt5879), MT9652,
     * MT9679, MT5895 and kin. Export firmware (e.g. TCL C3Q) often leaves
     * Build.BOARD generic and writes the real platform only in
     * ro.board.platform=mt5879, so the property values join the Build
     * fields. Pure over the fields plus [properties], for tests. */
    internal fun isMtkMStarSoc(
        hardware: String?, device: String?, board: String?, product: String?,
        properties: List<String?> = emptyList(),
    ): Boolean {
        val fields = (listOfNotNull(hardware, device, board, product) +
            properties.filterNotNull()).map { it.lowercase() }
        return MTK_MSTAR_SOC_TOKENS.any { token -> fields.any { token in it } }
    }

    /** [isMtkMStarSoc] for this device: Build fields plus the platform
     * system properties, read reflectively (android.os.SystemProperties is
     * hidden API); any failure just leaves that property out. */
    internal fun isMtkMStarSoc(): Boolean = isMtkMStarSoc(
        Build.HARDWARE, Build.DEVICE, Build.BOARD, Build.PRODUCT,
        listOf("ro.board.platform", "ro.hardware", "ro.product.board")
            .map { systemProperty(it) },
    )

    /** Raw identity values behind [isMtkMStarSoc], for the no-ADB route
     *  self-check: export firmware (TCL C3Q) hides the platform in
     *  ro.board.platform, so the viewer must see what was actually read. */
    internal fun socIdentityLines(): List<String> = listOf(
        "Build.HARDWARE=${Build.HARDWARE} BOARD=${Build.BOARD}",
        "Build.DEVICE=${Build.DEVICE} PRODUCT=${Build.PRODUCT}",
        "ro.board.platform=${systemProperty("ro.board.platform") ?: "-"} " +
            "ro.hardware=${systemProperty("ro.hardware") ?: "-"} " +
            "ro.product.board=${systemProperty("ro.product.board") ?: "-"}",
    )

    private fun systemProperty(key: String): String? = runCatching {
        Class.forName("android.os.SystemProperties")
            .getMethod("get", String::class.java, String::class.java)
            .invoke(null, key, "") as? String
    }.getOrNull()?.takeIf { it.isNotBlank() }

    private val MTK_MSTAR_SOC_TOKENS = listOf(
        "mt9653", "mt9652", "mt9679", "mt5895", "mt5879", "mt5876", "mt9618",
    )

    /**
     * TCL/MStar AVS2 must not open through MediaCodec at all: on the owner's
     * TCL 75V2 the plain `video/avs2` route reaches OMX.MS.AVS2.Decoder and
     * its HAL (MS_MFC_AVSDec_Init) SIGSEGVs mediaserver during configure/start,
     * before any black-screen fallback can run. The system MediaPlayer route
     * is the only AVS2 route on such firmware. AVS+/AVS3 and every other
     * vendor (Amlogic included) keep their existing MediaCodec paths.
     */
    internal fun mStarAvs2NativeOnly(kind: Kind?, decoderName: String?): Boolean =
        kind == Kind.AVS2 && isMStarDecoder(decoderName)

    /** Selector order for an AVS MIME: the probed component first (on TCL
     * that is OMX.MS.AVS2.Decoder for video/avs2), then the rest unchanged.
     * The platform list order alone could offer another vendor component
     * first and the known-good AVS2 decoder never got created. */
    internal fun <T> probedFirst(items: List<T>, nameOf: (T) -> String, probedName: String?): List<T> {
        if (probedName == null) return items
        val (first, rest) = items.partition { nameOf(it) == probedName }
        return first + rest
    }

    /** The probed component for the kind [mime] names, for selector ordering. */
    fun probedDecoderForMime(mime: String): String? {
        val kind = Kind.entries.firstOrNull { mime.lowercase() in it.candidates || namesCodec(mime, it) }
            ?: return null
        return selectedDecoderName(kind)
    }

    /** The component probed for [kind], for the event log and tunneling gate. */
    fun selectedDecoderName(kind: Kind?): String? {
        if (kind == null) return null
        mimeFor(kind)
        return probedDecoder[kind]
    }

    /** Tunneled AVS components per kind, queried once (the registry does not
     * change at runtime). Only AVS MIME types are queried: an alias type
     * (AVC/HEVC) would answer with that codec's tunneled decoders, which say
     * nothing about tunneled AVS playback. */
    private val tunneledAvsCache = mutableMapOf<Kind, Set<String>>()

    /** Component names the firmware itself declares for tunneled playback of
     * [kind] (`MediaCodecUtil.getDecoderInfos(mime, secure=false, tunneling=true)`
     * filters by the component's tunneled-playback capability). Empty on
     * firmware with no tunneled AVS variant -- e.g. TCL 75V2 registers
     * OMX.MS.AVS2.Decoder for plain `video/avs2` only (media_codecs.xml), so
     * the plain decoder is the route, never a forced tunnel. */
    internal fun tunneledDecoderNames(kind: Kind): Set<String> =
        synchronized(tunneledAvsCache) { tunneledAvsCache[kind] } ?: run {
            mimeFor(kind)
            val mimes = (kind.candidates + listOfNotNull(probed[kind]?.takeIf { isAvsMime(it) })).distinct()
            val names = mimes.flatMap { mime ->
                runCatching { MediaCodecUtil.getDecoderInfos(mime, false, true) }
                    .getOrDefault(emptyList())
            }.map { it.name }.filterNot { isMStarDecoder(it) }.toSet()
            synchronized(tunneledAvsCache) { tunneledAvsCache[kind] = names }
            names
        }

    /**
     * Whether an AVS picture may be tunnelled on [decoderName], by the
     * component's real declared capability -- not by picture size. The old
     * rule guessed tunneling from 3840x2160, which forced firmware with only
     * a plain `video/avs2` decoder (TCL/MStar) into a tunnelled path it never
     * declared. Now [decoderName] must be in [tunneledDecoders] (the
     * firmware's own tunneled list for the kind); with no tunneled component
     * the plain decoder takes the picture. An MStar decoder never tunnels
     * (see [isMStarDecoder]), even if a future firmware listed it.
     */
    internal fun avsTunnelingSupported(decoderName: String?, tunneledDecoders: Set<String>): Boolean =
        decoderName != null && !isMStarDecoder(decoderName) && decoderName in tunneledDecoders

    /** [avsTunnelingSupported] for the decoder actually selected for [kind]. */
    internal fun avsTunnelingSupportedFor(kind: Kind?): Boolean =
        kind != null && avsTunnelingSupported(selectedDecoderName(kind), tunneledDecoderNames(kind))

    /** TV SoC vendors whose native player decodes AVS through a unified VPU component. */
    private val TV_VENDOR_TOKENS = listOf(
        "mstar", "omx.ms", "c2.ms", "sigmastar", "mediatek", "mtk", "realtek", "tcl",
        "hisilicon", "hisi", "novatek", "amlogic",
    )

    /** The registered type to configure a named/generic AVS component under. */
    private fun aliasMime(supported: List<String>): String? =
        supported.firstOrNull { isAvsMime(it) }
            ?: supported.firstOrNull { it == MimeTypes.VIDEO_H265 }
            ?: supported.firstOrNull { it == MimeTypes.VIDEO_H264 }
            ?: supported.firstOrNull { it.startsWith("video/") }

    /** Whether a decoder component name itself names [kind] (avs2 / avs-2 / avs20 spellings). */
    internal fun nameNamesKind(name: String, kind: Kind): Boolean {
        val n = name.lowercase()
        return when (kind) {
            Kind.AVS_PLUS -> listOf("avsplus", "avs_plus", "avs-plus", "cavs", "avs1").any { it in n } &&
                !nameNamesKind(n, Kind.AVS2) && !nameNamesKind(n, Kind.AVS3)
            Kind.AVS2 -> listOf("avs2", "avs-2", "avs_2", "avs20").any { it in n }
            Kind.AVS3 -> listOf("avs3", "avs-3", "avs_3", "avs30").any { it in n }
        }
    }

    /**
     * Whether a registered MIME type itself names [kind] (vendor spellings beyond the exact
     * candidates, e.g. `video/vnd.vendor.avs2`). The generic unified spellings (`video/avs`,
     * `video/cavs`, `video/avst`) deliberately do not name AVS2/AVS3 here: [chooseDecoder]
     * only falls back to those after a decoder whose component name names the codec.
     */
    private fun namesCodec(mime: String, kind: Kind): Boolean {
        val type = mime.lowercase()
        if (!isAvsMime(type)) return false
        return when (kind) {
            Kind.AVS_PLUS -> (listOf("avsplus", "avs_plus", "avs-plus", "cavs", "avs1").any { it in type }) &&
                !namesCodec(type, Kind.AVS2) && !namesCodec(type, Kind.AVS3)
            Kind.AVS2 -> listOf("avs2", "avs-2", "avs_2", "avs20").any { it in type }
            Kind.AVS3 -> listOf("avs3", "avs-3", "avs_3", "avs30").any { it in type }
        }
    }

    /**
     * The component chosen for [kind] as a [MediaCodecInfo], queried under the MIME type it
     * registered (which may be an AVC/HEVC alias on TCL/MStar firmware). Null when no
     * hardware route was probed for the kind.
     */
    fun decoderInfoFor(kind: Kind, secure: Boolean): MediaCodecInfo? {
        // supportsFormat/getDecoderInfos call this per format change; the
        // probed component does not change at runtime, so answer from cache
        // instead of re-querying the codec registry each time.
        synchronized(decoderInfoCache) { decoderInfoCache[kind to secure] }?.let { return it }
        mimeFor(kind)
        val mime = probed[kind] ?: return null
        val name = probedDecoder[kind] ?: return null
        val pool = runCatching { MediaCodecUtil.getDecoderInfos(mime, secure, false) }
            .getOrDefault(emptyList())
            .ifEmpty {
                if (secure) runCatching { MediaCodecUtil.getDecoderInfos(mime, false, false) }
                    .getOrDefault(emptyList())
                else emptyList()
            }
        return pool.firstOrNull { it.name == name }?.also {
            synchronized(decoderInfoCache) { decoderInfoCache[kind to secure] = it }
        }
    }

    /** The box hardware MIME for [kind], or null when it registered none. */
    fun hardwareMime(kind: Kind): String? {
        mimeFor(kind)
        return probed[kind]
    }

    fun decodersFor(mime: String) = runCatching {
        MediaCodecUtil.getDecoderInfos(mime, false, false)
    }.getOrDefault(emptyList())

    fun hasSoftwareDecoder(mime: String?): Boolean =
        mime != null && decodersFor(mime).any { !it.hardwareAccelerated }
}

/**
 * The MediaCodec video renderer, with AVS format support decided by the
 * presence of the box's own AVS decoder instead of its declared capability
 * table. Vendor firmware (E900V22C / S905L3A, Android 9) declares AVS
 * capabilities that reject 1920x1080 at broadcast frame rates, so Media3
 * marked the track FORMAT_EXCEEDS_CAPABILITIES and never opened the chip
 * decoder that decodes AVS+ 1080i and AVS2 1080 fine: sound, black screen.
 * When the selector offers a vendor AVS decoder the format is handled;
 * on firmware that registers no AVS MIME type (TCL/MStar) the probed
 * component is forced for the AVS-labelled track even though the track
 * carries its AVC/HEVC alias type, and no other AVC/HEVC decoder may take
 * it. Tunneling is claimed only when the selected component is in the
 * firmware's own tunneled list for the kind (see
 * [TvAvs.tunneledDecoderNames]) -- never guessed from picture size, and
 * never on an MStar decoder -- so firmware with only a plain `video/avs2`
 * decoder (TCL 75V2) keeps the plain surface path, and the 1080-line
 * tunneling rule cannot take an untunnelable AVS picture away either.
 * Non-AVS formats keep the stock judgement exactly.
 */
@OptIn(UnstableApi::class)
internal class TvAvsVideoRenderer(
    builder: Builder,
    private val allowHardwareAvs: Boolean = true,
    private val avoidedDecoders: () -> Set<String> = { emptySet() },
    /** Current request may go to the system player (engine decides: TV, mode, no DRM/DASH/archive). */
    private val mStarAvs2NativeOnly: () -> Boolean = { false },
) : MediaCodecVideoRenderer(builder) {

    /**
     * MStar AVS2 is refused here, at track selection -- after demux has
     * identified the picture, before any MediaCodec is created/configured.
     * The engine then hands the channel to the system MediaPlayer. Opening
     * OMX.MS.AVS2.Decoder first and falling back after an error is too late:
     * its HAL crashes mediaserver inside configure/start.
     */
    private fun refuseMStarAvs2(kind: TvAvs.Kind?): Boolean =
        allowHardwareAvs && kind == TvAvs.Kind.AVS2 && !TvAvs.isSoftwareForced(kind) &&
            mStarAvs2NativeOnly() &&
            TvAvs.mStarAvs2NativeOnly(kind, TvAvs.selectedDecoderName(kind))


    protected override fun supportsFormat(mediaCodecSelector: MediaCodecSelector, format: Format): Int {
        val kind = TvAvs.kindForFormat(format.label, format.sampleMimeType)
        val mime = format.sampleMimeType
        if (kind != null && mime != null && !TvAvs.isSoftwareForced(kind)) {
            if (refuseMStarAvs2(kind)) {
                return RendererCapabilities.create(C.FORMAT_UNSUPPORTED_SUBTYPE)
            }
            val chosen = if (allowHardwareAvs) TvAvs.decoderInfoFor(kind, false) else null
            // Tunneled only if the chosen component itself declares tunneled
            // AVS playback; no tunneled component -> plain decoder.
            val tunneling = if (TvAvs.avsTunnelingSupported(chosen?.name, TvAvs.tunneledDecoderNames(kind))) {
                RendererCapabilities.TUNNELING_SUPPORTED
            } else {
                RendererCapabilities.TUNNELING_NOT_SUPPORTED
            }
            if (chosen != null && chosen.name !in avoidedDecoders()) {
                return RendererCapabilities.create(
                    C.FORMAT_HANDLED,
                    RendererCapabilities.ADAPTIVE_NOT_SEAMLESS,
                    tunneling,
                    RendererCapabilities.HARDWARE_ACCELERATION_SUPPORTED,
                    RendererCapabilities.DECODER_SUPPORT_PRIMARY,
                )
            }
            if (!TvAvs.isAvsMime(mime)) {
                // An AVS track under an AVC/HEVC alias type (TCL/MStar): only
                // the probed component may take it. The stock judgement would
                // hand it to an ordinary AVC/HEVC decoder, which cannot decode
                // AVS2 -- and in "always software" mode that is exactly the
                // wrong decoder, so the track is unsupported here instead.
                return RendererCapabilities.create(C.FORMAT_UNSUPPORTED_SUBTYPE)
            }
            val decoders = runCatching {
                mediaCodecSelector.getDecoderInfos(mime, false, false)
            }.getOrDefault(emptyList())
            if (decoders.any { it.hardwareAccelerated || TvAvs.isVendorDecoder(it.name) }) {
                // No probed component: claim tunneling only if a decoder that
                // would take it is in the firmware's tunneled list for the kind
                // (an MStar AVS decoder in the list must not claim it either).
                val tunneled = TvAvs.tunneledDecoderNames(kind)
                val fallbackTunneling = if (decoders.any {
                        (it.hardwareAccelerated || TvAvs.isVendorDecoder(it.name)) &&
                            TvAvs.avsTunnelingSupported(it.name, tunneled)
                    }
                ) RendererCapabilities.TUNNELING_SUPPORTED else RendererCapabilities.TUNNELING_NOT_SUPPORTED
                return RendererCapabilities.create(
                    C.FORMAT_HANDLED,
                    RendererCapabilities.ADAPTIVE_NOT_SEAMLESS,
                    fallbackTunneling,
                    RendererCapabilities.HARDWARE_ACCELERATION_SUPPORTED,
                    RendererCapabilities.DECODER_SUPPORT_PRIMARY,
                )
            }
        }
        return super.supportsFormat(mediaCodecSelector, format)
    }

    protected override fun getDecoderInfos(
        mediaCodecSelector: MediaCodecSelector,
        format: Format,
        requiresSecureDecoder: Boolean,
    ): MutableList<MediaCodecInfo> {
        val kind = TvAvs.kindForFormat(format.label, format.sampleMimeType)
        // Belt and braces: even if a stale track selection asks, no MStar
        // AVS2 component is ever offered for creation.
        if (refuseMStarAvs2(kind)) return mutableListOf()
        if (kind != null && allowHardwareAvs && !TvAvs.isSoftwareForced(kind)) {
            val chosen = TvAvs.decoderInfoFor(kind, requiresSecureDecoder)
            if (chosen != null && chosen.name !in avoidedDecoders()) {
                if (!TvAvs.isAvsMime(format.sampleMimeType)) {
                    // Alias type: the chosen component alone, never the other
                    // AVC/HEVC decoders the selector would offer for that type.
                    return mutableListOf(chosen)
                }
                val rest = super.getDecoderInfos(mediaCodecSelector, format, requiresSecureDecoder)
                    .filterNot { it.name == chosen.name }
                return (listOf(chosen) + rest).toMutableList()
            }
        }
        return super.getDecoderInfos(mediaCodecSelector, format, requiresSecureDecoder)
    }
}

/** What an AVS sequence header says about the picture. */
internal data class AvsSequence(
    val profile: Int,
    val level: Int,
    val width: Int,
    val height: Int,
    val frameRate: Float,
    /** sample_precision code from the sequence header (1 = 8-bit, 2 = 10-bit in AVS2/AVS3). */
    val samplePrecision: Int = 0,
    /** progressive_sequence: false for interlaced broadcast (AVS+ CAVS is usually 1080i). */
    val progressive: Boolean = true,
)

/** Start codes shared by AVS+, AVS2 and AVS3. */
internal object AvsStartCodes {
    const val SEQUENCE_HEADER = 0xB0
    const val INTRA_PICTURE = 0xB3
    const val INTER_PICTURE = 0xB6
    const val USER_DATA = 0xB2
    const val EXTENSION = 0xB5

    /** Every `00 00 01 xx` start code in [data], as (offset, code). One pass;
     * callers with a picture-sized buffer reuse the result (see
     * [AvsElementaryReader.packetFinished]) instead of rescanning per question:
     * a 4K50 PES is ~200 KB, and four scans of it per picture is real GC and
     * CPU on a low-end box. */
    fun scan(data: ByteArray): List<Pair<Int, Int>> {
        val out = mutableListOf<Pair<Int, Int>>()
        var i = 0
        val limit = data.size - 4
        while (i <= limit) {
            if (data[i].toInt() != 0) {
                i++
            } else if (data[i + 1].toInt() == 0 && data[i + 2].toInt() == 1) {
                out += i to (data[i + 3].toInt() and 0xFF)
                i += 4
            } else {
                i++
            }
        }
        return out
    }

    fun has(data: ByteArray, code: Int): Boolean {
        var i = 0
        val limit = data.size - 4
        while (i <= limit) {
            if (data[i].toInt() != 0) i++
            else if (data[i + 1].toInt() == 0 && data[i + 2].toInt() == 1) {
                if ((data[i + 3].toInt() and 0xFF) == code) return true
                i += 4
            } else i++
        }
        return false
    }

    /** The sequence-header unit in [data] (start code included), for csd-0 / re-attachment. */
    fun sequenceHeaderBytes(data: ByteArray, codes: List<Pair<Int, Int>> = scan(data)): ByteArray? {
        val index = codes.indexOfFirst { it.second == SEQUENCE_HEADER }
        if (index < 0) return null
        val end = codes.getOrNull(index + 1)?.first ?: data.size
        return data.copyOfRange(codes[index].first, end)
    }

    /**
     * Whether the extension unit at [offset]..[end] is CBR filler: reserved
     * extension_id 0xF filled with 0xFF/0x01 bytes. Broadcast AVS2 encoders
     * pad most pictures this way to hold a constant rate -- in the owner's
     * 3840x2160p50 sample 232 of 396 pictures carry one, 13 MB of the
     * 34 MB video stream, up to 84 KB in a single picture. It carries no
     * picture information; feeding it to the box decoder (under an HEVC
     * alias type on TCL firmware, where the component is not even being
     * addressed as AVS) only makes every input buffer bigger and slower,
     * and a filler unit after a sequence header would bloat csd-0 the same
     * way. Only the exact filler shape is recognised, so a real extension
     * (display, HDR Vivid) is never dropped.
     */
    fun isFillerExtension(data: ByteArray, offset: Int, end: Int): Boolean {
        if (end - offset < 8) return false
        for (i in offset + 4 until offset + 8) {
            if (data[i].toInt() and 0xFF != 0xFF) return false
        }
        for (i in offset + 8 until end) {
            if (data[i].toInt() != 1) return false
        }
        return true
    }

    /** [data] with filler extension units removed; unchanged (same array) when there are none. */
    fun stripFillerExtensions(data: ByteArray, codes: List<Pair<Int, Int>> = scan(data)): ByteArray {
        var out: ByteArrayOutputStream? = null
        var copied = 0
        for ((index, unit) in codes.withIndex()) {
            val (offset, code) = unit
            val end = codes.getOrNull(index + 1)?.first ?: data.size
            if (code == EXTENSION && isFillerExtension(data, offset, end)) {
                val stream = out ?: ByteArrayOutputStream(data.size).also { out = it }
                stream.write(data, copied, offset - copied)
                copied = end
            }
        }
        val stream = out ?: return data
        stream.write(data, copied, data.size - copied)
        return stream.toByteArray()
    }

    /**
     * Codec-specific data for csd-0: the sequence header plus the extension
     * units (0xB5: sequence/display extension, HDR Vivid metadata) that
     * immediately follow it, up to the first picture or user-data unit.
     * Several vendor decoders initialise from csd-0 alone and never see the
     * in-band extension units, so a header-only csd left them with the wrong
     * profile/colour setup. (0xB5 is an extension, never a keyframe; 0xB6 is
     * an inter picture, P or B, and is not flagged keyframe either.) Filler
     * extensions are skipped, not copied into csd-0.
     */
    fun csdBytes(data: ByteArray, codes: List<Pair<Int, Int>> = scan(data)): ByteArray? {
        val index = codes.indexOfFirst { it.second == SEQUENCE_HEADER }
        if (index < 0) return null
        var out: ByteArrayOutputStream? = null
        var copied = codes[index].first
        var end = data.size
        for (i in index + 1 until codes.size) {
            if (codes[i].second != EXTENSION) {
                end = codes[i].first
                break
            }
            val unitEnd = codes.getOrNull(i + 1)?.first ?: data.size
            if (isFillerExtension(data, codes[i].first, unitEnd)) {
                val stream = out ?: ByteArrayOutputStream().also { out = it }
                stream.write(data, copied, codes[i].first - copied)
                copied = unitEnd
            }
        }
        val stream = out ?: return data.copyOfRange(codes[index].first, end)
        stream.write(data, copied, end - copied)
        return stream.toByteArray()
    }

    /**
     * The sequence header in [data], if any. The head layout is NOT the same
     * for the three kinds, and parsing AVS2/AVS3 with the AVS+ layout gave a
     * nonsense size (the owner's AVS2-P2 Main10 3840x2160p50 sample parsed as
     * width 10307, height 0, 29.97 fps): the decoder was configured with that
     * size, maxInputSize came out 0, the 4K tunneling claim never fired, and
     * PTS interpolation used the wrong rate -- sound, black screen, on a set
     * whose native player decodes the same stream. Per kind, after
     * profile/level/progressive_sequence:
     *  - AVS+: width(14), height(14), chroma_format(2), sample_precision(3),
     *    aspect_ratio(4), frame_rate_code(4).
     *  - AVS2: field_coded_sequence(1), width, height, chroma,
     *    sample_precision, encoding_precision(3) when profile is 0x22
     *    (Main10), aspect, frame rate.
     *  - AVS3: field_coded_sequence(1), library_picture_enable(2) +
     *    reserved(1), width, reserved(1), height, chroma, sample_precision,
     *    encoding_precision(3) when profile is 0x22, reserved(1), aspect,
     *    frame rate.
     * [codes] lets a caller that already scanned the buffer reuse that scan.
     */
    fun sequenceHeader(
        data: ByteArray,
        kind: TvAvs.Kind = TvAvs.Kind.AVS_PLUS,
        codes: List<Pair<Int, Int>> = scan(data),
    ): AvsSequence? {
        val at = codes.firstOrNull { it.second == SEQUENCE_HEADER }?.first ?: return null
        val start = at + 4
        if (start + (if (kind == TvAvs.Kind.AVS3) 9 else 8) > data.size) return null
        val bits = BitReader(data, start)
        val profile = bits.read(8)
        val level = bits.read(8)
        val progressive = bits.read(1) != 0 // progressive_sequence
        val fieldCoded = kind != TvAvs.Kind.AVS_PLUS && bits.read(1) != 0
        if (kind == TvAvs.Kind.AVS3) bits.read(3) // library_picture_enable(2) + reserved(1)
        val width = bits.read(14)
        if (kind == TvAvs.Kind.AVS3) bits.read(1) // reserved
        val height = bits.read(14)
        if (width <= 0 || height <= 0) return null
        bits.read(2) // chroma_format
        val samplePrecision = bits.read(3)
        if (kind != TvAvs.Kind.AVS_PLUS && profile == 0x22) bits.read(3) // encoding_precision
        if (kind == TvAvs.Kind.AVS3) bits.read(1) // reserved
        bits.read(4) // aspect_ratio
        val frameRate = FRAME_RATES.getOrElse(bits.read(4)) { 0f }
        return AvsSequence(
            profile, level, width, height, frameRate, samplePrecision,
            progressive && !fieldCoded,
        )
    }

    private val FRAME_RATES = floatArrayOf(
        0f, 24000f / 1001f, 24f, 25f, 30000f / 1001f, 30f, 50f, 60000f / 1001f, 60f,
        100f, 120f, 200f, 240f, 300f, 0f, 0f,
    )

    private class BitReader(private val data: ByteArray, start: Int) {
        private var bit = start * 8

        fun read(count: Int): Int {
            var value = 0
            repeat(count) {
                val byte = data.getOrElse(bit / 8) { 0 }.toInt()
                value = (value shl 1) or ((byte shr (7 - bit % 8)) and 1)
                bit++
            }
            return value
        }
    }
}

/**
 * One AVS elementary stream from MPEG-TS, reassembled into access units (one picture each)
 * and handed to the box's decoder. A PES packet is *usually* one picture, but AVS2 broadcast
 * muxers also split a large picture over several PES packets (same PTS, or none on the
 * continuation) and pack several pictures into one PES; feeding either shape to a vendor
 * decoder as-is gives sound and no picture. So pictures are split on their start codes,
 * continuations are joined, and a picture is emitted when the next one starts (or the next
 * PES carries a different PTS). Units are never reordered: a sequence/extension/user-data
 * unit that follows picture data stays at the end of that picture's AU (the stream order a
 * vendor decoder parses), instead of being moved to the head of the next AU, where an AU
 * starting with an extension start code instead of a picture start code left AVS+ broadcast
 * pictures green. An interlaced sequence (AVS+ CAVS 1080i) codes one frame as two field
 * pictures, usually in one PES under one PTS; the pair is kept in one AU, as feeding a
 * vendor decoder a lone field also came out green. The latest sequence header is kept: it goes into the format
 * as csd-0 (several vendor AVS decoders only initialise from codec-specific data, not from
 * an in-band header) and is prepended to any keyframe that arrives without one. The format
 * waits for the first sequence header, so the decoder is configured with the real size;
 * pictures before the first keyframe are dropped, as they cannot be decoded anyway.
 */
@OptIn(UnstableApi::class)
internal class AvsElementaryReader(
    private val kind: TvAvs.Kind,
    private val mimeType: String,
    /** The PMT registration descriptor named HDR Vivid ("cuvv") before any picture arrived. */
    private val vividDeclared: Boolean = false,
) : ElementaryStreamReader {

    private var output: TrackOutput? = null
    private var formatId: String? = null
    private var sequence: AvsSequence? = null
    private var sequenceBytes: ByteArray? = null
    private var formatEmitted = false
    private var seenKeyframe = false
    private var packetTimeUs = C.TIME_UNSET
    private val packet = ByteArrayOutputStream()
    /** Sequence header / extension / user data waiting to ride with the next picture. */
    private var prefix: ByteArray? = null
    /** The picture being assembled, its PTS and whether it is a keyframe. */
    private var pending: ByteArrayOutputStream? = null
    private var pendingTimeUs = C.TIME_UNSET
    private var pendingKeyframe = false
    /** Picture headers in [pending] (2 for an interlaced field pair) and the PES it started in. */
    private var pendingPictures = 0
    private var pendingPacket = -1L
    private var packetSerial = 0L
    /** Last format actually emitted, so stuffing-only sequence repeats do not restart the decoder. */
    private var emittedFormat: Triple<AvsSequence, Boolean, List<Byte>>? = null
    /** PTS of the last picture started, for interpolating pictures packed into one PES. */
    private var lastPictureTimeUs = C.TIME_UNSET
    /** HDR Vivid dynamic metadata seen in this stream (extension data, or the PMT said so). */
    private var hdrVivid: Boolean = vividDeclared

    override fun createTracks(extractorOutput: ExtractorOutput, idGenerator: TsPayloadReader.TrackIdGenerator) {
        idGenerator.generateNewId()
        formatId = idGenerator.formatId
        output = extractorOutput.track(idGenerator.trackId, C.TRACK_TYPE_VIDEO)
    }

    override fun seek() {
        packet.reset()
        prefix = null
        pending = null
        pendingTimeUs = C.TIME_UNSET
        pendingPictures = 0
        lastPictureTimeUs = C.TIME_UNSET
        seenKeyframe = false
        packetTimeUs = C.TIME_UNSET
    }

    override fun packetStarted(pesTimeUs: Long, flags: Int) {
        packet.reset()
        packetSerial++
        packetTimeUs = pesTimeUs
        // A new PTS means the picture being assembled is complete. A continuation PES repeats
        // the PTS (or carries none), so it must not flush a half picture to the decoder.
        if (pending != null && pesTimeUs != C.TIME_UNSET && pesTimeUs != pendingTimeUs) flushPending()
    }

    override fun consume(data: ParsableByteArray) {
        val left = data.bytesLeft()
        if (left <= 0) return
        if (packet.size() > MAX_PACKET_BYTES) {
            data.skipBytes(left)
            return
        }
        val bytes = ByteArray(left)
        data.readBytes(bytes, 0, left)
        packet.write(bytes)
    }

    override fun packetFinished() {
        val data = packet.toByteArray()
        packet.reset()
        if (data.isEmpty()) return
        // One scan for every question below (HDR Vivid, sequence header, csd,
        // unit walk): rescanning a ~200 KB 4K PES four times per picture was
        // the low-end box's GC/CPU, for answers already in hand.
        val codes = AvsStartCodes.scan(data)
        if (!hdrVivid && codes.any { it.second == AvsStartCodes.EXTENSION } &&
            TvHdrVivid.inAvs(data, codes)
        ) {
            hdrVivid = true
            app.tiviate.data.EventLog.note("Player", "${kind.label} HDR Vivid metadata: passed to the box decoder unchanged")
            sequence?.let { emitFormat(it) } // re-label the track (and give it HDR colour info)
        }
        // Only a PES carrying a sequence header needs it parsed (most carry
        // none), and with this stream's own kind layout, not AVS+'s.
        if (codes.any { it.second == AvsStartCodes.SEQUENCE_HEADER }) {
            AvsStartCodes.sequenceHeader(data, kind, codes)?.let { seq ->
                val bytes = AvsStartCodes.csdBytes(data, codes)
                // The unit runs to the next start code, so it can carry a varying amount of
                // stuffing (0x80 / zero bytes) from one GOP to the next. That is not a format
                // change: re-emitting the format for it restarted the vendor decoder every GOP
                // and flashed green. Compare with the stuffing trimmed (the csd itself is kept
                // as first seen, untrimmed, since a sequence header may legitimately end in 0x00).
                if (seq != sequence || trimmed(bytes) != trimmed(sequenceBytes)) {
                    sequence = seq
                    if (bytes != null) sequenceBytes = bytes
                    emitFormat(seq)
                }
            }
        }
        if (codes.isEmpty()) {
            // No start code at all: raw continuation of the picture being assembled.
            pending?.write(data)
            return
        }
        // Walk the units in stream order, never reordering them. A sequence/extension/
        // user-data unit after picture data stays at the end of that picture's AU: moving it
        // to the head of the next AU (the old prefix behaviour) made every AVS+ AU start
        // with an extension start code instead of a picture start code, and the box decoder
        // answered with a green picture. Only units seen with no picture being assembled
        // (their own PES, or before the first picture) ride as prefix on the next picture.
        // Bytes before the first start code continue the picture being assembled.
        val lead = codes.first().first
        if (lead > 0) pending?.write(data, 0, lead)
        var firstPictureInPacket = true
        for ((index, unit) in codes.withIndex()) {
            val (offset, code) = unit
            val end = codes.getOrNull(index + 1)?.first ?: data.size
            val bytes = data.copyOfRange(offset, end)
            when (code) {
                AvsStartCodes.INTRA_PICTURE, AvsStartCodes.INTER_PICTURE -> {
                    // Interlaced field pair: the second field of a frame arrives in the same
                    // PES (or a PES repeating the frame PTS) and belongs in the same AU.
                    // Splitting it out fed the decoder lone fields, which came out green.
                    val current = pending
                    val fieldPair = current != null && sequence?.progressive == false &&
                        pendingPictures == 1 &&
                        (pendingPacket == packetSerial ||
                            (packetTimeUs != C.TIME_UNSET && packetTimeUs == pendingTimeUs))
                    if (fieldPair) {
                        prefix?.let { current.write(it) }
                        prefix = null
                        current.write(bytes)
                        pendingPictures++
                        if (code == AvsStartCodes.INTRA_PICTURE) pendingKeyframe = true
                    } else {
                        flushPending()
                        val timeUs = when {
                            firstPictureInPacket && packetTimeUs != C.TIME_UNSET -> packetTimeUs
                            lastPictureTimeUs != C.TIME_UNSET -> lastPictureTimeUs + frameDurationUs()
                            else -> packetTimeUs
                        }
                        lastPictureTimeUs = timeUs
                        pending = ByteArrayOutputStream().apply {
                            prefix?.let { write(it) }
                            write(bytes)
                        }
                        prefix = null
                        pendingTimeUs = timeUs
                        pendingKeyframe = code == AvsStartCodes.INTRA_PICTURE
                        pendingPictures = 1
                        pendingPacket = packetSerial
                    }
                    firstPictureInPacket = false
                }
                else -> {
                    // CBR filler extension: no picture information, and in
                    // the owner's AVS2 sample it is 38% of the video bytes.
                    // It never reaches the decoder or the next picture.
                    if (code == AvsStartCodes.EXTENSION &&
                        AvsStartCodes.isFillerExtension(data, offset, end)
                    ) {
                        continue
                    }
                    val current = pending
                    if (current != null) current.write(bytes)
                    else prefix = (prefix ?: ByteArray(0)) + bytes
                }
            }
        }
    }

    override fun endOfInputReached() {
        packetFinished()
        flushPending()
    }

    private fun frameDurationUs(): Long {
        val rate = sequence?.frameRate ?: 0f
        return if (rate > 0f) (1_000_000f / rate).toLong() else 40_000L
    }

    private fun flushPending() {
        val current = pending ?: return
        pending = null
        pendingPictures = 0
        if (!formatEmitted) return // No sequence header yet: the size is unknown, wait for a keyframe.
        if (!pendingKeyframe && !seenKeyframe) return
        if (pendingKeyframe) seenKeyframe = true
        var sample = current.toByteArray()
        // A keyframe without its sequence header cannot start a vendor decoder; the header
        // may have ridden with an earlier (dropped) picture, so put the latest one back.
        val header = sequenceBytes
        if (pendingKeyframe && header != null && !AvsStartCodes.has(sample, AvsStartCodes.SEQUENCE_HEADER)) {
            sample = header + sample
        }
        val track = output ?: return
        // PesReader hands us PTS only (DTS just anchors its timestamp
        // adjuster); AUs go out in decode order with their presentation
        // times, B-pictures included, which is what MediaCodec expects.
        // A picture whose PES carried no PTS steps from the last one.
        val timeUs = if (pendingTimeUs != C.TIME_UNSET) pendingTimeUs
            else if (lastPictureTimeUs != C.TIME_UNSET) lastPictureTimeUs + frameDurationUs()
            else C.TIME_UNSET
        track.sampleData(ParsableByteArray(sample), sample.size)
        track.sampleMetadata(
            timeUs,
            if (pendingKeyframe) C.BUFFER_FLAG_KEY_FRAME else 0,
            sample.size,
            0,
            null,
        )
    }

    /** [bytes] without trailing stuffing (0x00 / 0x80), for change detection only. */
    private fun trimmed(bytes: ByteArray?): List<Byte> =
        bytes?.toList()?.dropLastWhile { it.toInt() == 0 || it.toInt() == -128 } ?: emptyList()

    private fun emitFormat(seq: AvsSequence) {
        // Never re-emit an unchanged format: ExoPlayer reconfigures (restarts) the decoder
        // for it, which is a green flash on a vendor AVS decoder.
        val key = Triple(seq, hdrVivid, trimmed(sequenceBytes))
        if (key == emittedFormat) return
        emittedFormat = key
        formatEmitted = true
        // Demux evidence in the event log: the TS reader produced this
        // MIME (video/avs2 on TCL) at this size, so a black screen after
        // this line is decoder/surface, not demux failing to name AVS2.
        app.tiviate.data.EventLog.note(
            "Player",
            "${kind.label}: demux format $mimeType ${seq.width}x${seq.height}" +
                (if (seq.frameRate > 0) " ${seq.frameRate}fps" else "") +
                " maxInputSize=${seq.width * seq.height / 2}",
        )
        output?.format(
            Format.Builder()
                .setId(formatId)
                .setLabel(if (hdrVivid) "${kind.label} HDR Vivid" else kind.label)
                .setContainerMimeType(MimeTypes.VIDEO_MP2T)
                .setSampleMimeType(mimeType)
                .setWidth(seq.width)
                .setHeight(seq.height)
                .apply {
                    if (seq.frameRate > 0) setFrameRate(seq.frameRate)
                    // A 3840x2160 AVS2 keyframe in the owner's sample is
                    // ~625 KB at 37 Mb/s; under an HEVC alias type Media3's
                    // own max-input-size estimate can undersize the input
                    // buffers for such a picture. State a size that fits at
                    // every AVS size, not only 4K: MStar AVS decoders declare
                    // requires-allocate-on-input-ports, so the codec allocates
                    // its input buffers from this size and an undersized or
                    // absent value truncates the picture it is handed.
                    setMaxInputSize(seq.width * seq.height / 2)
                    // csd-0: several vendor AVS decoders initialise only from codec-specific
                    // data and ignore an in-band sequence header, staying black without it.
                    sequenceBytes?.let { setInitializationData(listOf(it)) }
                    // Without colour info the decoder/display pipeline treats the picture as SDR
                    // and the Vivid metadata has nothing to act on.
                    if (hdrVivid) setColorInfo(TvHdrVivid.vividColorInfo)
                }
                .build(),
        )
    }

    private companion object {
        /** Past this a PES packet is broken (or not one picture); it is dropped, not buffered. */
        const val MAX_PACKET_BYTES = 32 * 1024 * 1024
    }
}
