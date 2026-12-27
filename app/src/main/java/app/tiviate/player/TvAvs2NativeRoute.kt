package app.tiviate.player

import app.tiviate.data.AppSettings
import app.tiviate.data.DecoderMode

/**
 * Global native decoding (DIYP mode): the switch in Settings → Playback → Decoder (TV only,
 * on by default on TV, off on phone). The DIYP pattern, fixed for every live channel: one
 * setDataSource hands the link to the system player (NuPlayer and the firmware's private
 * decoder chain, e.g. TCL/MStar) before Media3 reads the stream at all -- no codec
 * identification, no learned trial and error per zap, whatever the codec turns out to be.
 * Only when the system player cannot show the channel does Media3 (the public library) take
 * over, silently, with no error card in between ([nativeMedia3FallbackAllowed]). With the
 * switch off, Media3 leads again and only learned channels and the MStar AVS2 guard below
 * still take the system player. (Renamed from the old force-native-AVS2 switch; a value
 * stored under the old key is read as this one, see Settings.kt.)
 *
 * [nativeLiveFirst] is the zap-time decision (codec not known yet); [avs2ViaGlobalNative]
 * is the same switch seen after demux has identified AVS2. AVS2 is the case that forced
 * this route (below).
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
internal fun avs2ViaGlobalNative(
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
): Boolean = settings.avs.globalNativeDecoding &&
    kind == TvAvs.Kind.AVS2 &&
    nativeAvsEligible(kind, tvBuild, mode, hasDrm, isDash, isArchive, hasExternalSubtitle, url, hasUdpProxy)

/** One line for EventLog: proves the route really was the system player, and what the firmware exposed. */
internal fun nativeAvs2Diagnosis(
    decoderName: String?, url: String, globalNativeOn: Boolean,
    mtkMStarSoc: Boolean = false,
): String =
    "AVS2 native route: global-native-decoding=${if (globalNativeOn) "on" else "off"}, " +
        "mtk-mstar-soc=${if (mtkMStarSoc) "yes" else "no"}, " +
        "MediaCodec component=${decoderName ?: "none registered for apps"}, " +
        "link=${url.substringBefore("://", "").lowercase()}; " +
        if (decoderName == null) {
            "system MediaPlayer (vendor extractor + VPU) is the only AVS2 route; " +
                "if it stays black, the firmware needs its AVS2 decoder pushed"
        } else {
            "system MediaPlayer takes its own path to the chip"
        }

/**
 * The system player (private firmware route) could not show this AVS2
 * channel: may Media3 (the public library) take over? Only on the
 * global-native route (switch on) -- otherwise Media3 already had its turn
 * and handing back would loop. Never for an MStar AVS2 component: opening
 * it through MediaCodec is what crashes mediaserver on TCL, so there the
 * system player (and the opt-in named-decoder level) stays the only route.
 * Never after SERVER_DIED. Once per channel per run; "Try again" clears it
 * and the private route is tried first again. Pure, for tests.
 */
internal fun avs2Media3FallbackAllowed(
    kind: TvAvs.Kind?,
    failure: NativeFailure,
    globalNativeOn: Boolean,
    mStarNativeOnly: Boolean,
    alreadyFellBack: Boolean,
): Boolean = kind == TvAvs.Kind.AVS2 &&
    failure != NativeFailure.SERVER_DIED &&
    globalNativeOn && !mStarNativeOnly && !alreadyFellBack

/**
 * Fresh-player retries after a black-with-sound verdict. When Media3 is
 * waiting as the fallback (non-MStar), one fresh player is enough to tell
 * the display-plane race from a real refusal -- the full three plus the
 * silent rounds would sit black for the better part of a minute before the
 * public library ever got the channel. Where no fallback exists (MStar),
 * the settled three stay. Pure, for tests.
 */
internal fun nativeNoPictureRetryLimit(media3FallbackWaiting: Boolean): Int =
    if (media3FallbackWaiting) 1 else NATIVE_NO_PICTURE_RETRIES

/**
 * Global native decoding (DIYP mode) at zap time: with the switch on, every
 * TV live channel change goes straight to the system player before Media3
 * demux, whatever the codec turns out to be. Same gates as the AVS2 route
 * minus the codec: TV build, switch on, a decoder mode that did not forbid
 * the chip or demand another player (software / external-player modes never
 * take it), live only (no archive/catch-up/VOD), no DASH/MPD, DRM or
 * external subtitle, a link shape the system player can be handed. The
 * phone never takes it (tvBuild false, and the switch defaults off there).
 * Pure, for tests.
 */
internal fun nativeLiveFirst(
    settings: AppSettings,
    tvBuild: Boolean,
    mode: DecoderMode?,
    isLive: Boolean,
    hasDrm: Boolean,
    isDash: Boolean,
    hasExternalSubtitle: Boolean,
    url: String,
    hasUdpProxy: Boolean = false,
): Boolean = settings.avs.globalNativeDecoding && tvBuild && isLive &&
    nativeLiveEligible(mode, hasDrm, isDash, hasExternalSubtitle, url, hasUdpProxy)

/**
 * The system player could not show this channel: may Media3 (the public
 * library) take over silently instead of an error card? Yes for the
 * global-native live route (kind unknown yet, or AVS3) and the AVS2
 * route, on FORMAT and NETWORK alike. Never for an MStar AVS2 component
 * (MediaCodec opening it crashes mediaserver), never after SERVER_DIED,
 * and only once per tune -- a re-zap tries the private route first again.
 * Pure, for tests.
 */
internal fun nativeMedia3FallbackAllowed(
    kind: TvAvs.Kind?,
    failure: NativeFailure,
    globalNativeOn: Boolean,
    mStarNativeOnly: Boolean,
    alreadyFellBackThisTune: Boolean,
): Boolean = failure != NativeFailure.SERVER_DIED &&
    globalNativeOn && !mStarNativeOnly && !alreadyFellBackThisTune &&
    kind != TvAvs.Kind.AVS_PLUS
