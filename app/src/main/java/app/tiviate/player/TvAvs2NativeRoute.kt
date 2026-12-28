package app.tiviate.player

import app.tiviate.data.AppSettings
import app.tiviate.data.DecoderMode

/**
 * Force the system player for AVS2: the switch in Settings → Playback → Decoder (TV only,
 * on by default on TV, off on phone). Once demux has identified AVS2, the channel is handed
 * to the system MediaPlayer (NuPlayer and the firmware's private decoder chain, e.g.
 * TCL/MStar) before Media3 tries to show it; only when the system player cannot show the
 * channel does Media3 (the public library) take over, silently, with no error card in
 * between ([avs2Media3FallbackAllowed]). With the switch off, Media3 leads again and only
 * learned channels and the MStar AVS2 guard still take the system player. No other codec
 * is forced native, and nothing is handed over before the codec is known. (A value stored
 * under the later global-native key is read as this switch, see Settings.kt.)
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

/** One line for EventLog: proves the route really was the system player, and what the firmware exposed. */
internal fun nativeAvs2Diagnosis(
    decoderName: String?, url: String, forceSwitchOn: Boolean,
): String =
    "AVS2 native route: force-system-player=${if (forceSwitchOn) "on" else "off"}, " +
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
 * force-system-player route (switch on) -- otherwise Media3 already had
 * its turn and handing back would loop. Never for an MStar AVS2
 * component: opening it through MediaCodec is what crashes mediaserver on
 * TCL, so there the system player (and the opt-in named-decoder level)
 * stays the only route. Never after SERVER_DIED. Once per channel per
 * run; "Try again" clears it and the private route is tried first again.
 * Pure, for tests.
 */
internal fun avs2Media3FallbackAllowed(
    kind: TvAvs.Kind?,
    failure: NativeFailure,
    forceSwitchOn: Boolean,
    mStarNativeOnly: Boolean,
    alreadyFellBack: Boolean,
): Boolean = kind == TvAvs.Kind.AVS2 &&
    failure != NativeFailure.SERVER_DIED &&
    forceSwitchOn && !mStarNativeOnly && !alreadyFellBack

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
