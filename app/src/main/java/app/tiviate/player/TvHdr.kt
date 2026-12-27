package app.tiviate.player

import android.media.MediaCodecList
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.mediacodec.MediaCodecInfo
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil

/**
 * HDR identification and decoder-by-name, self-written on public Media3 (the FongMi custom build's
 * Dolby Vision output policy and DV-to-HDR10+ conversion live in its private media3 fork; the
 * public 1.11.2 factory has neither, so nothing here pretends to convert. What public Media3 can
 * do, and this does: recognise Dolby Vision profile/level from the codecs string, hand the track
 * to the box's DV decoder when it registered one, fall back to the HEVC/AV1 base layer for the
 * compatible profiles when the viewer says the display has no DV, label HDR10/HDR10+/HLG/Vivid
 * honestly, and put a viewer-chosen decoder name first in the compatible list).
 */
@OptIn(UnstableApi::class)
internal object TvHdr {

    /** Dolby Vision profile/level as the codecs string states them (`dvhe.08.06` = profile 8, level 6). */
    data class DvProfile(val profile: Int, val level: Int, val av1Base: Boolean) {
        /**
         * Profiles whose base layer is a plain HEVC (or AV1) picture another decoder can show:
         * 7 (dual layer, HDR10 base), 8 (single layer, HDR10/HLG/SDR compatible base) and
         * 10 (AV1 base). Profile 5 is IPTPQc2 with no compatible base: an HEVC decoder would
         * show wrong colours, so it is never handed over as HEVC.
         */
        val baseLayerCompatible: Boolean get() = profile == 7 || profile == 8 || profile == 10

        val label: String get() = "Dolby Vision P$profile"
    }

    // Codecs strings may list several codecs ("mp4a.40.2,dvhe.08.06"); the DV entry is not
    // always first, so it is searched for, not anchored.
    private val DV_CODEC = Regex("""(?:^|[\s,])(dvhe|dvh1|dva1|dav1)\.(\d{1,2})\.(\d{1,2})""")

    fun dvProfile(format: Format?): DvProfile? {
        if (format == null) return null
        val codecs = format.codecs?.lowercase()
        val match = codecs?.let { DV_CODEC.find(it) }
        if (match != null) {
            val (fourCc, profile, level) = match.destructured
            return DvProfile(profile.toInt(), level.toInt(), fourCc == "dva1" || fourCc == "dav1")
        }
        // The mime alone (some DASH/HLS manifests give no codecs) still says Dolby Vision,
        // just not which profile: profile 0 = unknown, never assumed base-layer compatible.
        if (format.sampleMimeType == MimeTypes.VIDEO_DOLBY_VISION) return DvProfile(0, 0, false)
        return null
    }

    fun isDolbyVisionMime(mimeType: String?): Boolean = mimeType == MimeTypes.VIDEO_DOLBY_VISION

    /**
     * HDR kind for the stats/info line, most specific first. HDR10+ and Vivid dynamic metadata
     * ride in SEI the format may not declare, so a label the extractor attached (or the runtime
     * detection below) wins over the plain PQ transfer both share with HDR10.
     */
    fun hdrLabel(format: Format?): String? {
        if (format == null) return detectedLabel
        dvProfile(format)?.let { return it.label }
        val label = format.label.orEmpty()
        if (label.contains("HDR Vivid", ignoreCase = true)) return "HDR Vivid"
        if (label.contains("HDR10+", ignoreCase = true) || label.contains("HDR10Plus", ignoreCase = true)) return "HDR10+"
        return when (format.colorInfo?.colorTransfer) {
            // PQ alone is not HDR10: HDR10 is BT.2020 primaries with PQ. A PQ/BT.709 stream
            // (some cameras/encoders) labelled HDR10 sent the viewer hunting a TV setting
            // that was never going to light up. Unset primaries keep the old label.
            C.COLOR_TRANSFER_ST2084 -> detectedLabel?.takeIf { it == "HDR10+" || it == "HDR Vivid" }
                ?: if (format.colorInfo?.colorSpace == C.COLOR_SPACE_BT709 ||
                    format.colorInfo?.colorSpace == C.COLOR_SPACE_BT601
                ) "PQ" else "HDR10"
            C.COLOR_TRANSFER_HLG -> "HLG"
            else -> detectedLabel
        }
    }

    /** Colour description for the stats line: "BT.2020 PQ limited", "BT.709 SDR full", or null. */
    fun colorLabel(format: Format?): String? {
        val info = format?.colorInfo ?: return null
        val space = when (info.colorSpace) {
            C.COLOR_SPACE_BT2020 -> "BT.2020"
            C.COLOR_SPACE_BT709 -> "BT.709"
            C.COLOR_SPACE_BT601 -> "BT.601"
            else -> return null
        }
        val transfer = when (info.colorTransfer) {
            C.COLOR_TRANSFER_ST2084 -> "PQ"
            C.COLOR_TRANSFER_HLG -> "HLG"
            C.COLOR_TRANSFER_SDR -> "SDR"
            C.COLOR_TRANSFER_GAMMA_2_2 -> "gamma 2.2"
            C.COLOR_TRANSFER_LINEAR -> "linear"
            else -> null
        }
        val range = when (info.colorRange) {
            C.COLOR_RANGE_LIMITED -> "limited"
            C.COLOR_RANGE_FULL -> "full"
            else -> null
        }
        return listOfNotNull(space, transfer, range).joinToString(" ")
    }

    // Dynamic-metadata kinds seen in the elementary stream (HEVC SEI) while a channel plays.
    // The format was already handed to the renderer by then; relabelling it mid-stream would
    // reconfigure the decoder, so the stats line reads it from here instead. Cleared when a
    // new channel starts (Media3Engine.play), so it never leaks onto the next channel.
    @Volatile
    var detectedLabel: String? = null
        private set

    fun noteDetected(label: String) {
        if (detectedLabel != label) {
            detectedLabel = label
            app.tiviate.data.EventLog.note(
                "Player",
                "HEVC $label dynamic metadata in SEI: passed to the box decoder unchanged " +
                    "(no software tone-mapping; the box/display pipeline decides)",
            )
        }
    }

    fun clearDetected() {
        detectedLabel = null
    }

    /**
     * Decoder names this device registered, for the by-name choice: video or audio, hardware
     * first within each kind as the platform lists them. Names only; whether a name can take a
     * given stream is decided again by the selector at playback time.
     */
    /** Registered names by kind, probed once: the registry is static at
     *  runtime and the settings picker asks on every visit. */
    private val decoderNamesCache = mutableMapOf<Boolean, List<String>>()

    fun decoderNames(video: Boolean): List<String> =
        synchronized(decoderNamesCache) {
            decoderNamesCache.getOrPut(video) {
                runCatching {
                    val prefix = if (video) "video/" else "audio/"
                    MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
                        .filter { !it.isEncoder && it.supportedTypes.any { type -> type.lowercase().startsWith(prefix) } }
                        .map { it.name }
                        .distinct()
                        .sortedBy { name -> !isHardwareName(name) }
                }.getOrDefault(emptyList())
            }
        }

    /** Platform software codecs name themselves (`c2.android.*`, `OMX.google.*`); the rest is the chip's. */
    internal fun isHardwareName(name: String): Boolean {
        val lower = name.lowercase()
        return !lower.startsWith("c2.android.") && !lower.startsWith("omx.google.") &&
            !lower.startsWith("c2.google.") && "ffmpeg" !in lower
    }

    /**
     * The viewer's chosen decoder name first, the rest in their existing order. A name that is
     * not in the compatible list changes nothing: the preference never makes an incompatible
     * codec selectable (same rule as FongMi's preferred-decoder selector).
     */
    fun preferredFirst(infos: List<MediaCodecInfo>, preferred: String?): List<MediaCodecInfo> =
        preferredFirstBy(infos, preferred) { it.name }

    internal fun <T> preferredFirstBy(infos: List<T>, preferred: String?, nameOf: (T) -> String): List<T> {
        if (preferred.isNullOrBlank() || infos.size < 2 || nameOf(infos.first()) == preferred) return infos
        val chosen = infos.filter { nameOf(it) == preferred }
        if (chosen.isEmpty()) return infos
        return chosen + infos.filterNot { nameOf(it) == preferred }
    }

    /**
     * Decoders to offer for a Dolby Vision track under the viewer's policy. [policy] is
     * [app.tiviate.data.DolbyVisionPolicy]: AUTO and ASSUME_SUPPORTED offer the box's DV
     * decoders (ASSUME_SUPPORTED also scans component names for a DV decoder the platform
     * registered under another mime, some boxes do); ASSUME_UNSUPPORTED offers none here --
     * the track selector then picks a non-DV rendition when the manifest has one, and the
     * base-layer fallback in the selector covers the single-rendition compatible profiles.
     */
    /** DV decoder lists by (policy, secure, tunneling): queried on every
     *  player build (and every multi-view tile), registry static. */
    private val dvDecodersCache =
        mutableMapOf<Triple<app.tiviate.data.DolbyVisionPolicy, Boolean, Boolean>, List<MediaCodecInfo>>()

    fun dolbyVisionDecoders(policy: app.tiviate.data.DolbyVisionPolicy, secure: Boolean, tunneling: Boolean): List<MediaCodecInfo> =
        synchronized(dvDecodersCache) {
            dvDecodersCache.getOrPut(Triple(policy, secure, tunneling)) {
                dolbyVisionDecodersUncached(policy, secure, tunneling)
            }
        }

    private fun dolbyVisionDecodersUncached(policy: app.tiviate.data.DolbyVisionPolicy, secure: Boolean, tunneling: Boolean): List<MediaCodecInfo> {
        if (policy == app.tiviate.data.DolbyVisionPolicy.ASSUME_UNSUPPORTED) return emptyList()
        val registered = runCatching {
            MediaCodecUtil.getDecoderInfos(MimeTypes.VIDEO_DOLBY_VISION, secure, tunneling)
        }.getOrDefault(emptyList())
        if (registered.isNotEmpty() || policy == app.tiviate.data.DolbyVisionPolicy.AUTO) return registered
        // ASSUME_SUPPORTED on a box that registered its DV decoder under HEVC: find it by name
        // among the HEVC decoders and offer it for the DV mime anyway. If it truly cannot take
        // the stream, decoder fallback reports it instead of the track being unplayable unseen.
        return runCatching {
            MediaCodecUtil.getDecoderInfos(MimeTypes.VIDEO_H265, secure, tunneling)
                .filter { name ->
                    val lower = name.name.lowercase()
                    "dolby" in lower || "dvhe" in lower || "dvh1" in lower || ".dv." in lower || lower.endsWith(".dv")
                }
        }.getOrDefault(emptyList())
    }
}
