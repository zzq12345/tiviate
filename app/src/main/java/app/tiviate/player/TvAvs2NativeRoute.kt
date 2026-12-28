package app.tiviate.player

import app.tiviate.data.AppSettings
import app.tiviate.data.DecoderMode

/**
 * The "Force system player for AVS2" switch (Settings → Playback → Decoder), off by default.
 *
 * AVS2 (GB/T 33475.2, TS stream_type 0xD2) is hardware-only: the FFmpeg build in this app
 * has no AVS2 decoder and Android registers no standard video/avs2 MIME. Some TV firmware
 * (TCL/MStar among them) decodes it only in the system MediaPlayer's own path -- vendor
 * extractor, VPU and display plane -- and exposes no usable AVS2 component to third-party
 * apps, or one whose HAL crashes mediaserver when MediaCodec opens it. The settled route in
 * [TvNativePlayer] already hands such a picture to [android.media.MediaPlayer]; this switch
 * makes that route the first choice as soon as demux identifies AVS2, instead of the last
 * resort after a black screen or a decoder error.
 *
 * All the ordinary gates still apply: TV build, a decoder mode that did not forbid the chip
 * or demand another player, no DASH/DRM/archive/external subtitle, and a link shape the
 * system player can be handed. Pure, for tests.
 */
internal fun forceNativeAvs2(
    settings: AppSettings,
    kind: TvAvs.Kind?,
    tvBuild: Boolean,
    mode: DecoderMode?,
    hasDrm: Boolean,
    isDash: Boolean,
    isArchive: Boolean,
    hasExternalSubtitle: Boolean,
    url: String,
    hasUdpProxy: Boolean = false,
): Boolean = settings.avs.forceNativeAvs2 &&
    kind == TvAvs.Kind.AVS2 &&
    nativeAvsEligible(kind, tvBuild, mode, hasDrm, isDash, isArchive, hasExternalSubtitle, url, hasUdpProxy)

/**
 * Global native decoding (DIYP mode) at zap time, independent of the
 * force-system-player switch: every eligible live channel change goes
 * straight to the system player before Media3 demux, whatever the codec.
 * TV build on by default, box off (may opt in), phone (route "none")
 * never. Gates: TV interface, live only (no archive/catch-up/VOD, no
 * live-rewind buffer), no DASH/MPD, DRM or external subtitle, no
 * software/external decoder mode, a link shape the system player can be
 * handed. Pure, for tests.
 */
internal fun globalNativeLiveFirst(
    settings: AppSettings,
    route: String,
    tvBuild: Boolean,
    mode: DecoderMode?,
    isLive: Boolean,
    hasDrm: Boolean,
    isDash: Boolean,
    hasExternalSubtitle: Boolean,
    url: String,
    hasUdpProxy: Boolean = false,
    liveRewind: Boolean = false,
): Boolean = settings.avs.globalNativeDecoding && route != "none" &&
    tvBuild && isLive && !liveRewind &&
    nativeLiveEligible(mode, hasDrm, isDash, hasExternalSubtitle, url, hasUdpProxy)

/** Global native seen after demux identified AVS2: the independent switch
 * still takes the system player even with the force switch off. Pure. */
internal fun globalNativeAvs2(
    settings: AppSettings,
    route: String,
    kind: TvAvs.Kind?,
    tvBuild: Boolean,
    mode: DecoderMode?,
    hasDrm: Boolean,
    isDash: Boolean,
    isArchive: Boolean,
    hasExternalSubtitle: Boolean,
    url: String,
    hasUdpProxy: Boolean = false,
): Boolean = settings.avs.globalNativeDecoding && route != "none" &&
    kind == TvAvs.Kind.AVS2 &&
    nativeAvsEligible(kind, tvBuild, mode, hasDrm, isDash, isArchive, hasExternalSubtitle, url, hasUdpProxy)

/** One line for EventLog: proves the route really was the system player, and what the firmware exposed. */
internal fun nativeAvs2Diagnosis(decoderName: String?, url: String, forced: Boolean, globalNativeOn: Boolean = false): String =
    "AVS2 native route: force-system-player=${if (forced) "on" else "off"}, " +
        "global-native-decoding=${if (globalNativeOn) "on" else "off"}, " +
        "MediaCodec component=${decoderName ?: "none registered for apps"}, " +
        "link=${url.substringBefore("://", "").lowercase()}; " +
        if (decoderName == null) {
            "system MediaPlayer (vendor extractor + VPU) is the only AVS2 route; " +
                "if it stays black, the firmware needs its AVS2 decoder pushed"
        } else {
            "system MediaPlayer takes its own path to the chip"
        }
