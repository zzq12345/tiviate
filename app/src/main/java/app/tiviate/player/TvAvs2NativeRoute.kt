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

/**
 * A channel already learned native may go straight there on the next tune
 * only through the same build gate as a fresh identification: learning
 * must not widen the route. A box channel that pictured through the
 * system-player fallback keeps the public library first next zap (switch
 * off by default), a TV channel with the switch turned off returns to
 * Media3, and the phone never goes native -- the one exception is MStar
 * AVS2, whose MediaCodec HAL crashes mediaserver in every AVS2 build.
 * Pure, for tests.
 */
internal fun learnedNativeDirect(
    kind: TvAvs.Kind?,
    route: Avs2Route,
    forceSwitchOn: Boolean,
    mStarNativeOnly: Boolean,
): Boolean = when (kind) {
    TvAvs.Kind.AVS2 -> avs2SystemPlayerFirst(route, forceSwitchOn, mStarNativeOnly)
    TvAvs.Kind.AVS3 -> route == Avs2Route.PRIVATE_FIRST && forceSwitchOn
    else -> false
}

/**
 * Live multicast on the TV private route goes straight to the system
 * player, codec unknown and unidentified (DIYP's global-native shape):
 * the firmware joins the group itself, so there is no Media3 demux, no
 * local-proxy trial and no decoder probe in front of the picture. This
 * is the one unknown-codec exception to codec-first -- ordinary unknown
 * m3u8/MPD never probe native -- and it stays inside every settled gate:
 * TV private build only (box keeps the public library first, phone has
 * no native route), switch on, live only, no DASH/DRM/external subtitle,
 * no software/external decoder choice. A short native failure hands the
 * channel to Media3 through the local proxy. Pure, for tests.
 */
internal fun directMulticastNative(
    route: Avs2Route,
    forceSwitchOn: Boolean,
    tvBuild: Boolean,
    mode: DecoderMode?,
    isLive: Boolean,
    hasDrm: Boolean,
    isDash: Boolean,
    hasExternalSubtitle: Boolean,
    url: String,
): Boolean = route == Avs2Route.PRIVATE_FIRST && forceSwitchOn && tvBuild && isLive &&
    nativeIsRawMulticast(url) &&
    nativeLiveEligible(mode, hasDrm, isDash, hasExternalSubtitle, url, hasUdpProxy = true)

/**
 * A live channel already proved to picture through the system player
 * (this run, or the persisted engine+line verdict with the same link
 * form) goes straight native on a re-zap, codec unknown included: the
 * proof replaces identification. TV private route and switch on only --
 * a box keeps the public library first even for a channel its fallback
 * pictured, and a changed link form is a new line that re-earns it.
 * Pure, for tests.
 */
internal fun provenNativeDirect(
    route: Avs2Route,
    forceSwitchOn: Boolean,
    tvBuild: Boolean,
    mode: DecoderMode?,
    isLive: Boolean,
    hasDrm: Boolean,
    isDash: Boolean,
    hasExternalSubtitle: Boolean,
    url: String,
    picturedForm: LinkForm?,
    picturedThisRun: Boolean,
): Boolean = route == Avs2Route.PRIVATE_FIRST && forceSwitchOn && tvBuild && isLive &&
    (picturedThisRun || picturedForm == linkForm(url)) &&
    nativeLiveEligible(mode, hasDrm, isDash, hasExternalSubtitle, url, hasUdpProxy = true)

/**
 * Global native decoding (DIYP mode) at zap time, independent of the
 * force-system-player switch above: with it on, every eligible live
 * channel change goes straight to the system player before Media3 demux,
 * whatever the codec turns out to be -- no identification first. Default
 * on only on the TV private-route build; the box (public route) defaults
 * off but may opt in, and the phone (route NONE) never takes it even if a
 * stored/imported value says on. Same settled gates as the other native
 * routes, plus live-rewind: TV-interface build, live only (no
 * archive/catch-up/VOD), no DASH/MPD, DRM or external subtitle, no
 * software/external decoder mode, a link shape the system player can be
 * handed. With it off, nothing here widens the codec-first route: the
 * force switch keeps deciding AVS2/AVS3 exactly as before, and turning
 * the force switch off does not block this route. Pure, for tests.
 */
internal fun globalNativeLiveFirst(
    settings: AppSettings,
    route: Avs2Route,
    tvBuild: Boolean,
    mode: DecoderMode?,
    isLive: Boolean,
    hasDrm: Boolean,
    isDash: Boolean,
    hasExternalSubtitle: Boolean,
    url: String,
    hasUdpProxy: Boolean = false,
    liveRewind: Boolean = false,
): Boolean = settings.avs.globalNativeDecoding && route != Avs2Route.NONE &&
    tvBuild && isLive && !liveRewind &&
    nativeLiveEligible(mode, hasDrm, isDash, hasExternalSubtitle, url, hasUdpProxy)

/**
 * Global native decoding seen after demux has identified AVS2 (the zap
 * itself was gated, e.g. a start position): the same independent switch,
 * so an identified AVS2 picture still takes the system player even with
 * the force switch off. Phone (route NONE) never; every other gate is
 * [nativeAvsEligible]'s. Pure, for tests.
 */
internal fun globalNativeAvs2(
    settings: AppSettings,
    route: Avs2Route,
    kind: TvAvs.Kind?,
    tvBuild: Boolean,
    mode: DecoderMode?,
    hasDrm: Boolean,
    isDash: Boolean,
    isArchive: Boolean,
    hasExternalSubtitle: Boolean,
    url: String,
    hasUdpProxy: Boolean = false,
): Boolean = settings.avs.globalNativeDecoding && route != Avs2Route.NONE &&
    kind == TvAvs.Kind.AVS2 &&
    nativeAvsEligible(kind, tvBuild, mode, hasDrm, isDash, isArchive, hasExternalSubtitle, url, hasUdpProxy)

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
    decoderName: String?, url: String, forced: Boolean, globalNativeOn: Boolean = false,
): String =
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
 * AVS2/AVS3 whitelist (DIYP comparison, 27 Dec): a link that itself names
 * the codec -- a bounded avs2/avs3 path token (`/avs2/`, `cctv4k-avs2.ts`,
 * `live_avs3.m3u8`) or an explicit codec parameter (`?codec=avs2`,
 * `?vcodec=video/avs3`, `?avs2=1`) -- goes straight to the system player
 * on the private route, with no Media3 demux in front of it. This is the
 * lightweight identification that costs no network: no probe fetch (a
 * probe can spend a single-use token), no manifest, no decoder init.
 * Deliberately narrow: a hostname containing "avs2", a random id that
 * merely contains the letters (`xavs2y`), and a token parameter's value
 * never whitelist a channel -- ordinary m3u8/MPD keep the codec-first
 * Media3 start. A whitelist guess that pictures wrong is unlearned by
 * the native failure path and Media3 takes over silently. Pure, for tests.
 */
internal fun avsWhitelistKind(url: String): TvAvs.Kind? {
    val lower = url.lowercase().substringBefore('#')
    val param = Regex("""[?&](?:codec|vcodec|video_codec|videocodec|format)=(?:video%2f|video/)?(c?avs[23])(?![a-z0-9])""")
        .find(lower)?.groupValues?.get(1)
    if (param != null) return if (param.endsWith("3")) TvAvs.Kind.AVS3 else TvAvs.Kind.AVS2
    if (Regex("""[?&]avs3(?:=|&|$)""").containsMatchIn(lower)) return TvAvs.Kind.AVS3
    if (Regex("""[?&]avs2(?:=|&|$)""").containsMatchIn(lower)) return TvAvs.Kind.AVS2
    // Path only: the authority (host) naming avs2 says nothing about the stream.
    val path = lower.substringBefore('?')
        .replace(Regex("""^[a-z][a-z0-9+.-]*://[^/]*"""), "")
    if (Regex("""(^|[^a-z0-9])c?avs3([^a-z0-9]|$)""").containsMatchIn(path)) return TvAvs.Kind.AVS3
    if (Regex("""(^|[^a-z0-9])c?avs2([^a-z0-9]|$)""").containsMatchIn(path)) return TvAvs.Kind.AVS2
    return null
}

/**
 * Learned-table fingerprint: the stream's identity without the playlist.
 * The channel key (playlistId:stableKey) dies when a playlist is deleted
 * and re-added, and the same AVS2 source listed by two playlists learned
 * twice; DIYP-style, the route is remembered by the stream itself.
 * Canonical form: an rtp2http/udpxy unicast collapses to its original
 * multicast group (the same channel in either form hits one entry),
 * userinfo and default ports go, volatile query parameters (tokens,
 * signatures, expiries, session ids) are stripped so a re-issued link
 * still matches, and what remains is SHA-256 hashed -- the stored table
 * never carries a raw URL or token into settings/backup. Null for a
 * link with no scheme to canonicalise. Pure, for tests.
 */
internal fun nativeStreamFingerprint(url: String): String? {
    val derived = originalMulticastFromRtp2Http(url)
    val canonical = if (derived != null) {
        derived
    } else {
        val scheme = url.substringBefore("://", "").lowercase()
        if (scheme.isEmpty()) return null
        val rest = url.substringAfter("://").substringBefore('#')
        val authority = rest.substringBefore('/').substringBefore('?')
            .substringAfterLast('@').lowercase()
            .removeSuffix(if (scheme == "http") ":80" else if (scheme == "https") ":443" else "\u0000")
        val pathAndQuery = rest.removePrefix(rest.substringBefore('/').substringBefore('?'))
        val path = pathAndQuery.substringBefore('?').trimEnd('/').ifEmpty { "/" }
        val volatile = setOf(
            "token", "play_token", "access_token", "auth", "authkey", "key", "sign", "signature",
            "expires", "expire", "exp", "ts", "timestamp", "time", "session", "sessionid", "sid",
            "hdnea", "hmac", "nonce", "random", "rand", "uid", "user", "username", "account",
            "password", "passwd", "secret", "st", "e", "t",
        )
        val query = pathAndQuery.substringAfter('?', "")
            .split('&').filter { it.isNotEmpty() }
            .filter { it.substringBefore('=').lowercase() !in volatile }
            .sorted().joinToString("&")
        "$scheme://$authority$path" + if (query.isEmpty()) "" else "?$query"
    }
    val digest = java.security.MessageDigest.getInstance("SHA-256")
        .digest(canonical.toByteArray(Charsets.UTF_8))
    return "fp:" + digest.joinToString("") { "%02x".format(it) }.take(24)
}

/**
 * The learned native kind for this tune: by channel key first, then by
 * stream fingerprint of the link (and its alternatives), so a re-added
 * playlist or a second listing of the same AVS2 source still goes
 * straight native. Pure, for tests.
 */
internal fun learnedNativeKind(
    channels: Map<String, TvAvs.Kind>,
    channelKey: String,
    urls: List<String>,
): TvAvs.Kind? = channels[channelKey]
    ?: urls.firstNotNullOfOrNull { url -> nativeStreamFingerprint(url)?.let { channels[it] } }

/**
 * Short failure verdict (DIYP comparison): the system player gets the
 * fast prepare/render timeouts whenever another route is waiting behind
 * it -- a generic unknown-codec probe, or an identified/whitelisted/
 * learned AVS2/AVS3 whose silent Media3 fallback exists. Where no
 * fallback exists (MStar AVS2, whose MediaCodec HAL crashes
 * mediaserver) the settled patience stays: cutting that verdict short
 * only cycles silent retries faster into the same firmware race.
 * Pure, for tests.
 */
internal fun nativeVerdictFastFail(
    kind: TvAvs.Kind?,
    genericProbe: Boolean,
    media3FallbackWaiting: Boolean,
): Boolean = genericProbe ||
    // A proved generic channel (multicast / unknown codec) short-fails
    // too: Media3 is waiting behind it exactly as for AVS2/AVS3, and the
    // settled patience only ever belonged to MStar AVS2, which has no
    // fallback and so never sets media3FallbackWaiting.
    ((kind == TvAvs.Kind.AVS2 || kind == TvAvs.Kind.AVS3 || kind == null) && media3FallbackWaiting)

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
