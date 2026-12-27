package app.tiviate.player

import app.tiviate.data.AppSettings
import app.tiviate.data.DecoderMode

/**
 * The "Force system player first" switch (Settings → Playback → Decoder), on by default on TV:
 * a live channel demux has identified as AVS2/AVS3 is handed to the system player (the
 * firmware's private decoder, e.g. TCL/MStar); anything else -- H.264/HEVC m3u8, MPD and
 * every unknown codec -- goes straight to Media3 (the public library) with no native probe
 * in front of it. Probing every zap through the system player first cost 4-8 spinner turns
 * on ordinary m3u8 channels (owner, 27 Dec), so the codec is checked first: Media3 demux
 * identifies it, and only AVS2/AVS3 cut over to the private route. A channel already
 * learned AVS2/AVS3 still goes straight there without re-demuxing.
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
/**
 * Which AVS2 route a build takes first (owner, 27 Dec, three builds):
 * phone "none" -- no AVS2 at all; TV "private" -- the firmware's private
 * route (system player) first, Media3 fallback; box "public" -- Media3
 * (the public library) with the chip's native hardware decoder first, the
 * system player only when that cannot show the picture. The one exception
 * on the box is an MStar AVS2 component, whose MediaCodec HAL crashes
 * mediaserver: safety keeps that on the system player in every build that
 * supports AVS2. Pure, for tests.
 */
internal enum class Avs2Route { NONE, PRIVATE_FIRST, PUBLIC_FIRST }

internal fun avs2Route(buildValue: String): Avs2Route = when (buildValue) {
    "private" -> Avs2Route.PRIVATE_FIRST
    "public" -> Avs2Route.PUBLIC_FIRST
    else -> Avs2Route.NONE
}

/** AVS2 goes to the system player before Media3 demux/decoder in this build. */
internal fun avs2SystemPlayerFirst(route: Avs2Route, forceSwitchOn: Boolean, mStarNativeOnly: Boolean): Boolean =
    when (route) {
        Avs2Route.NONE -> false
        // TV: private route first by default (switch on); switch off keeps
        // only the MStar safety route. Box: public library first (switch
        // off by default); turning the switch on opts into private-first.
        Avs2Route.PRIVATE_FIRST, Avs2Route.PUBLIC_FIRST -> forceSwitchOn || mStarNativeOnly
    }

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
internal fun nativeAvs2Diagnosis(decoderName: String?, url: String, forced: Boolean): String =
    "AVS2 native route: force-system-player=${if (forced) "on" else "off"}, " +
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
 * native-first route (switch on) -- otherwise Media3 already had its turn
 * and handing back would loop. Never for an MStar AVS2 component: opening
 * it through MediaCodec is what crashes mediaserver on TCL, so there the
 * system player (and the opt-in named-decoder level) stays the only route.
 * Never after SERVER_DIED. Once per channel per run; "Try again" clears it
 * and the private route is tried first again. Pure, for tests.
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
internal fun nativeNoPictureRetryLimit(media3FallbackWaiting: Boolean, generic: Boolean = false): Int = when {
    // Generic unknown-codec probe: no fresh-player retry at all -- Media3
    // is waiting and a second identical probe only spins longer.
    generic && media3FallbackWaiting -> 0
    media3FallbackWaiting -> 1
    else -> NATIVE_NO_PICTURE_RETRIES
}

/**
 * Identified AVS2/AVS3 native-first (owner, 27 Dec): check the codec first --
 * only AVS2/AVS3 take the system player (private route); an unknown or
 * non-AVS codec (ordinary m3u8 H.264/HEVC, MPD) never probes it and goes
 * straight to Media3, which is what makes those zaps picture fast. Same
 * gates as the AVS2 route: TV build, switch on, a decoder mode that did
 * not forbid the chip or demand another player, live only (no
 * archive/VOD), no DASH/DRM/external subtitle, a link shape the system
 * player can be handed. Pure, for tests.
 */
internal fun nativeLiveFirst(
    settings: AppSettings,
    kind: TvAvs.Kind?,
    tvBuild: Boolean,
    mode: DecoderMode?,
    isLive: Boolean,
    hasDrm: Boolean,
    isDash: Boolean,
    hasExternalSubtitle: Boolean,
    url: String,
    hasUdpProxy: Boolean = false,
): Boolean = (kind == TvAvs.Kind.AVS2 || kind == TvAvs.Kind.AVS3) &&
    settings.avs.forceNativeAvs2 && tvBuild && isLive &&
    nativeLiveEligible(mode, hasDrm, isDash, hasExternalSubtitle, url, hasUdpProxy)

/**
 * The system player could not show this channel: may Media3 (the public
 * library) take over silently instead of an error card? Yes for the
 * identified-AVS2/AVS3 native route and the forced AVS2
 * route, on FORMAT and NETWORK alike. Never for an MStar AVS2 component
 * (MediaCodec opening it crashes mediaserver), never after SERVER_DIED,
 * and only once per tune -- a re-zap tries the private route first again.
 * Pure, for tests.
 */
internal fun nativeMedia3FallbackAllowed(
    kind: TvAvs.Kind?,
    failure: NativeFailure,
    forceSwitchOn: Boolean,
    mStarNativeOnly: Boolean,
    alreadyFellBackThisTune: Boolean,
): Boolean = failure != NativeFailure.SERVER_DIED &&
    forceSwitchOn && !mStarNativeOnly && !alreadyFellBackThisTune &&
    kind != TvAvs.Kind.AVS_PLUS

/**
 * Learned native channels persisted across restarts, AVS2 and AVS3 alike:
 * a plain key is AVS2 (the stored form before AVS3 learning), an "avs3:"
 * prefix is AVS3. Learning at demux identification (not only at first
 * picture) means the next zap -- and the next app start -- goes straight
 * to the system player with no Media3 demux in front of it: that is the
 * fast AVS2/AVS3 picture. Pure, for tests.
 */
internal fun encodeLearnedNative(channels: Map<String, TvAvs.Kind>): Set<String> =
    channels.entries
        .filter { it.value == TvAvs.Kind.AVS2 || it.value == TvAvs.Kind.AVS3 }
        .map { (key, kind) -> if (kind == TvAvs.Kind.AVS3) "avs3:$key" else key }
        .toSet()

/**
 * How long an AVS picture may buffer with data downloaded but no frame out before
 * the next route takes it (tick watch). AVS2/AVS3 on a TV/box build: 3 s -- the
 * system player is waiting as the fallback (the box build's public-library-first
 * failure cut), and 3 s of downloaded stream with no frame is a decoder verdict,
 * not a slow start; the old 6 s sat black that much longer on every such zap.
 * AVS+ keeps 6 s: its next route is a software decoder starting up, and a slow
 * hardware init must not be abandoned into it. Phone keeps 6 s (no native route
 * to cut to). Pure, for tests.
 */
internal fun avsStuckLimitMs(kind: TvAvs.Kind?, tvBuild: Boolean): Long =
    if (tvBuild && (kind == TvAvs.Kind.AVS2 || kind == TvAvs.Kind.AVS3)) 3_000L else 6_000L

internal fun decodeLearnedNative(stored: Set<String>): Map<String, TvAvs.Kind> =
    stored.associate { entry ->
        if (entry.startsWith("avs3:")) entry.removePrefix("avs3:") to TvAvs.Kind.AVS3
        else entry to TvAvs.Kind.AVS2
    }

/**
 * Per-channel cap on silent native re-tune rounds, with a cooldown once the
 * cap is spent. [SilentBudget] alone resets on every zap, so A->B->A handed
 * a black channel a fresh ten rounds each return and the zap loop could
 * hammer the firmware player (and a single-connection account) forever.
 * This gate survives zaps: at most [maxRounds] silent rounds per channel,
 * then [cooldownMs] with no silent rounds at all -- the tune switches lines
 * or shows the error card instead. A pictured frame clears the channel, as
 * does an explicit "Try again"; a direct native attempt on a fresh zap is
 * not gated (one user-chosen try), only the silent re-tunes behind it are.
 * Pure apart from the caller-supplied clock, for tests.
 */
internal class NativeRouteGate(
    private val maxRounds: Int = NATIVE_LEARNED_SILENT_ROUNDS,
    private val cooldownMs: Long = NATIVE_ROUTE_COOLDOWN_MS,
    private val maxKeys: Int = 512,
) {
    private class Entry(var rounds: Int = 0, var cooldownUntilMs: Long = 0L)

    // Insertion-ordered so the eldest channel is pruned first past the cap.
    private val entries = LinkedHashMap<String, Entry>()

    /** Spend one silent round for [key] at [nowMs]; false = cap spent, cooling down. */
    fun tryRound(key: String, nowMs: Long): Boolean {
        val entry = entries.getOrPut(key) { Entry() }
        if (entry.cooldownUntilMs > nowMs) return false
        if (entry.cooldownUntilMs != 0L) {
            // Cooldown served: a fresh allowance, not a permanent ban.
            entry.cooldownUntilMs = 0L
            entry.rounds = 0
        }
        if (entry.rounds >= maxRounds) {
            entry.cooldownUntilMs = nowMs + cooldownMs
            return false
        }
        entry.rounds++
        if (entry.rounds >= maxRounds) entry.cooldownUntilMs = nowMs + cooldownMs
        prune()
        return true
    }

    fun coolingDown(key: String, nowMs: Long): Boolean =
        (entries[key]?.cooldownUntilMs ?: 0L) > nowMs

    fun remainingCooldownMs(key: String, nowMs: Long): Long =
        ((entries[key]?.cooldownUntilMs ?: 0L) - nowMs).coerceAtLeast(0L)

    /** Pictured on this channel, or the viewer explicitly retries: forget it. */
    fun clear(key: String) {
        entries.remove(key)
    }

    fun clearAll() {
        entries.clear()
    }

    private fun prune() {
        while (entries.size > maxKeys) {
            val eldest = entries.keys.firstOrNull() ?: return
            entries.remove(eldest)
        }
    }
}

/** No silent native rounds for a channel that spent its cap: one minute. */
internal const val NATIVE_ROUTE_COOLDOWN_MS = 60_000L
