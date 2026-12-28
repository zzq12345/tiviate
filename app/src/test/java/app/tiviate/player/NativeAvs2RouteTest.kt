package app.tiviate.player

import app.tiviate.data.AppSettings
import app.tiviate.data.AvsPrefs
import app.tiviate.data.DecoderMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The AVS2 system-player switch: on by default on TV, and only ever on the routes MediaPlayer can take. */
@RunWith(RobolectricTestRunner::class)
class NativeAvs2RouteTest {

    private fun forced(
        on: Boolean = true,
        kind: TvAvs.Kind? = TvAvs.Kind.AVS2,
        tvBuild: Boolean = true,
        mode: DecoderMode? = DecoderMode.HARDWARE,
        hasDrm: Boolean = false,
        isDash: Boolean = false,
        isArchive: Boolean = false,
        hasExternalSubtitle: Boolean = false,
        url: String = "http://example.test/live.ts",
        hasUdpProxy: Boolean = true,
    ) = forceNativeAvs2(
        AppSettings(avs = AvsPrefs(forceNativeAvs2 = on)), kind, tvBuild, mode,
        hasDrm, isDash, isArchive, hasExternalSubtitle, url, hasUdpProxy,
    )

    @Test
    fun onByDefaultOnTv() {
        assertFalse(forced(on = false))
        assertEquals("a fresh install with no stored choice (TV private-first only)",
            app.tiviate.BuildConfig.AVS2_ROUTE == "private", forceNativeAvs2(
                AppSettings(), TvAvs.Kind.AVS2, true, DecoderMode.HARDWARE,
                false, false, false, false, "http://example.test/live.ts", true,
            ))
    }

    @Test
    fun media3TakesOverWhenThePrivateRouteFails() {
        fun allowed(
            kind: TvAvs.Kind? = TvAvs.Kind.AVS2,
            failure: NativeFailure = NativeFailure.FORMAT,
            on: Boolean = true,
            mStar: Boolean = false,
            already: Boolean = false,
        ) = avs2Media3FallbackAllowed(kind, failure, on, mStar, already)
        assertTrue("format verdict on a non-MStar box", allowed())
        assertTrue("system player could not open the source", allowed(failure = NativeFailure.NETWORK))
        assertFalse("mediaserver already crashed", allowed(failure = NativeFailure.SERVER_DIED))
        assertFalse("MStar MediaCodec crashes mediaserver: never Media3", allowed(mStar = true))
        assertFalse("switch off: Media3 already had its turn", allowed(on = false))
        assertFalse("once per channel per run", allowed(already = true))
        assertFalse(allowed(kind = TvAvs.Kind.AVS3))
        assertFalse(allowed(kind = null))
        // The generalized live route: unknown codec and AVS3 also fall back
        // silently to Media3; MStar/SERVER_DIED/switch-off never do.
        fun liveAllowed(kind: TvAvs.Kind? = null, failure: NativeFailure = NativeFailure.FORMAT,
                        on: Boolean = true, mStar: Boolean = false, already: Boolean = false) =
            nativeMedia3FallbackAllowed(kind, failure, on, mStar, already)
        assertTrue(liveAllowed())
        assertTrue(liveAllowed(kind = TvAvs.Kind.AVS3))
        assertTrue(liveAllowed(failure = NativeFailure.NETWORK))
        assertFalse(liveAllowed(failure = NativeFailure.SERVER_DIED))
        assertFalse(liveAllowed(mStar = true))
        assertFalse(liveAllowed(on = false))
        assertFalse(liveAllowed(already = true))
        assertFalse(liveAllowed(kind = TvAvs.Kind.AVS_PLUS))
        // A shorter private verdict when the public library is waiting.
        assertEquals(1, nativeNoPictureRetryLimit(media3FallbackWaiting = true))
        assertEquals(NATIVE_NO_PICTURE_RETRIES, nativeNoPictureRetryLimit(media3FallbackWaiting = false))
        assertEquals(0, nativeNoPictureRetryLimit(media3FallbackWaiting = true, generic = true))
    }

    @Test
    fun avs2OnATvTakesTheSystemPlayer() {
        assertTrue(forced())
        assertTrue(forced(mode = DecoderMode.DEFAULT))
        assertTrue(forced(url = "https://example.test/list.m3u8"))
        assertTrue(forced(url = "rtp://239.0.0.1:1234"))
        assertTrue(forced(url = "file:///storage/emulated/0/avs2.ts"))
    }

    @Test
    fun onlyAvs2AndOnlyWhereTheSystemPlayerWorks() {
        assertFalse(forced(kind = TvAvs.Kind.AVS3))
        assertFalse(forced(kind = TvAvs.Kind.AVS_PLUS))
        assertFalse(forced(kind = null))
        assertFalse(forced(tvBuild = false))
        assertFalse(forced(mode = DecoderMode.SOFTWARE))
        assertFalse(forced(mode = DecoderMode.EXTERNAL))
        assertFalse(forced(hasDrm = true))
        assertFalse(forced(isDash = true))
        assertFalse(forced(isArchive = true))
        assertFalse(forced(hasExternalSubtitle = true))
        assertFalse(forced(url = "http://example.test/manifest.mpd"))
        assertFalse(forced(url = "http://example.test/live.flv"))
        assertFalse(forced(url = "stalker://portal/channel"))
        assertFalse("raw multicast still needs a proxy", forced(url = "rtp://239.0.0.1:1234", hasUdpProxy = false))
    }

    @Test
    fun onlyIdentifiedAvs2Avs3NativeFirst() {
        fun live(on: Boolean = true, kind: TvAvs.Kind? = TvAvs.Kind.AVS2, tvBuild: Boolean = true,
                 mode: DecoderMode? = DecoderMode.HARDWARE,
                 isLive: Boolean = true, hasDrm: Boolean = false, isDash: Boolean = false,
                 hasExternalSubtitle: Boolean = false, url: String = "http://example.test/live.ts") =
            nativeLiveFirst(AppSettings(avs = AvsPrefs(forceNativeAvs2 = on)), kind, tvBuild, mode, isLive,
                hasDrm, isDash, hasExternalSubtitle, url, hasUdpProxy = true)
        assertTrue(live())
        assertTrue(live(kind = TvAvs.Kind.AVS3))
        assertTrue(live(url = "https://example.test/list.m3u8"))
        assertTrue(live(url = "rtp://239.0.0.1:1234"))
        assertTrue(live(url = "rtsp://example.test/live"))
        // Codec checked first: unknown / non-AVS (ordinary m3u8, MPD) never
        // probes the system player -- straight to Media3, no spinner turns.
        assertFalse(live(kind = null))
        assertFalse(live(kind = null, url = "https://example.test/list.m3u8"))
        assertFalse(live(kind = TvAvs.Kind.AVS_PLUS))
        assertFalse(live(on = false))
        assertFalse(live(tvBuild = false))
        assertFalse(live(isLive = false))
        assertFalse(live(mode = DecoderMode.SOFTWARE))
        assertFalse(live(mode = DecoderMode.EXTERNAL))
        assertFalse(live(hasDrm = true))
        assertFalse(live(isDash = true))
        assertFalse(live(hasExternalSubtitle = true))
        assertFalse(live(url = "http://example.test/manifest.mpd"))
        assertFalse(live(url = "http://example.test/live.flv"))
        assertFalse(live(url = "stalker://portal/channel"))
    }

    @Test
    fun diagnosisNamesTheRoute() {
        val none = nativeAvs2Diagnosis(null, "http://example.test/live.ts", true)
        assertTrue(none, "force-system-player=on" in none)
        assertTrue(none, "global-native-decoding=off" in none)
        val global = nativeAvs2Diagnosis(null, "http://example.test/live.ts", false, globalNativeOn = true)
        assertTrue(global, "force-system-player=off" in global)
        assertTrue(global, "global-native-decoding=on" in global)
        assertTrue(none, "none registered for apps" in none)
        assertTrue(none, "system MediaPlayer" in none)
        val named = nativeAvs2Diagnosis("OMX.MS.AVS2.Decoder", "rtp://239.0.0.1:1234", false)
        assertTrue(named, "force-system-player=off" in named)
        assertTrue(named, "OMX.MS.AVS2.Decoder" in named)
    }

    @Test
    fun learnedAvs2Avs3SurviveRestart() {
        val learned = mapOf(
            "chan-a" to TvAvs.Kind.AVS2,
            "chan-b" to TvAvs.Kind.AVS3,
            "chan-c" to TvAvs.Kind.AVS_PLUS,
        )
        // AVS+ is never learned native; AVS3 carries its prefix, AVS2 stays
        // the plain stored form older versions wrote.
        assertEquals(setOf("chan-a", "avs3:chan-b"), encodeLearnedNative(learned))
        assertEquals(
            mapOf("chan-a" to TvAvs.Kind.AVS2, "chan-b" to TvAvs.Kind.AVS3),
            decodeLearnedNative(setOf("chan-a", "avs3:chan-b")),
        )
    }

    /** Whitelist: only a link that itself names AVS2/AVS3 goes straight native. */
    @Test
    fun avsWhitelistNamesTheCodec() {
        assertEquals(TvAvs.Kind.AVS2, avsWhitelistKind("http://host/live/avs2/cctv4k.ts"))
        assertEquals(TvAvs.Kind.AVS2, avsWhitelistKind("http://host/cctv4k-avs2.m3u8"))
        assertEquals(TvAvs.Kind.AVS3, avsWhitelistKind("http://host/live_avs3.ts?token=abc"))
        assertEquals(TvAvs.Kind.AVS2, avsWhitelistKind("rtp://239.0.0.1:1234/avs2"))
        assertEquals(TvAvs.Kind.AVS2, avsWhitelistKind("http://host/live.ts?codec=avs2"))
        assertEquals(TvAvs.Kind.AVS3, avsWhitelistKind("http://host/live.ts?vcodec=video%2favs3&x=1"))
        assertEquals(TvAvs.Kind.AVS2, avsWhitelistKind("http://host/live.ts?avs2=1"))
        // Ordinary links, hostnames and lookalike ids never whitelist.
        assertEquals(null, avsWhitelistKind("http://host/live/cctv1.m3u8"))
        assertEquals(null, avsWhitelistKind("http://avs2.example.test/live.ts"))
        assertEquals(null, avsWhitelistKind("http://host/xavs2y/live.ts"))
        assertEquals(null, avsWhitelistKind("http://host/live.ts?token=avs2secret"))
        assertEquals(null, avsWhitelistKind("http://host/manifest.mpd"))
    }

    /** Fingerprint: same stream, re-issued token / twin form / re-added playlist still hits. */
    @Test
    fun nativeFingerprintIsTheStreamNotThePlaylist() {
        val a = nativeStreamFingerprint("http://host:80/live/cctv4k.ts?token=AAA&quality=4k")
        val b = nativeStreamFingerprint("http://user:pass@host/live/cctv4k.ts?quality=4k&token=BBB&expires=999")
        assertEquals(a, b)
        assertTrue(a!!.startsWith("fp:"))
        // rtp2http unicast and its original multicast are one entry.
        assertEquals(
            nativeStreamFingerprint("rtp://239.77.1.16:5146"),
            nativeStreamFingerprint("http://192.168.31.1:5140/rtp/239.77.1.16:5146"),
        )
        // A different stream is a different fingerprint; no scheme, none.
        assertTrue(a != nativeStreamFingerprint("http://host/live/cctv1.ts?quality=4k"))
        assertEquals(null, nativeStreamFingerprint("live/cctv4k.ts"))
        // Lookup by fingerprint when the channel key is new (re-added playlist).
        val learned = mapOf(a to TvAvs.Kind.AVS2)
        assertEquals(
            TvAvs.Kind.AVS2,
            learnedNativeKind(learned, "9:new-key", listOf("http://host/live/cctv4k.ts?quality=4k&token=CCC")),
        )
        assertEquals(null, learnedNativeKind(learned, "9:new-key", listOf("http://host/live/other.ts")))
        // Fingerprint entries survive the stored encode/decode round trip.
        assertEquals(learned, decodeLearnedNative(encodeLearnedNative(learned)))
    }

    /** Short verdict only where another route waits behind the system player. */
    @Test
    fun shortVerdictOnlyWithFallbackWaiting() {
        assertTrue(nativeVerdictFastFail(null, genericProbe = true, media3FallbackWaiting = false))
        assertTrue(nativeVerdictFastFail(TvAvs.Kind.AVS2, genericProbe = false, media3FallbackWaiting = true))
        assertTrue(nativeVerdictFastFail(TvAvs.Kind.AVS3, genericProbe = false, media3FallbackWaiting = true))
        // MStar AVS2: no fallback, settled patience.
        assertFalse(nativeVerdictFastFail(TvAvs.Kind.AVS2, genericProbe = false, media3FallbackWaiting = false))
        assertFalse(nativeVerdictFastFail(TvAvs.Kind.AVS_PLUS, genericProbe = false, media3FallbackWaiting = true))
        // A proved generic channel short-fails too: Media3 waits behind it.
        assertTrue(nativeVerdictFastFail(null, genericProbe = false, media3FallbackWaiting = true))
        assertFalse(nativeVerdictFastFail(null, genericProbe = false, media3FallbackWaiting = false))
    }

    /** Three builds (27 Dec): phone no AVS2, TV private first, box public first. */
    @Test
    fun threeBuildAvs2Routes() {
        assertEquals(Avs2Route.NONE, avs2Route("none"))
        assertEquals(Avs2Route.PRIVATE_FIRST, avs2Route("private"))
        assertEquals(Avs2Route.PUBLIC_FIRST, avs2Route("public"))
        // Phone: never system-player-first, not even for an MStar component.
        assertFalse(avs2SystemPlayerFirst(Avs2Route.NONE, forceSwitchOn = true, mStarNativeOnly = true))
        // TV: switch on by default -> private first; off keeps MStar safety only.
        assertTrue(avs2SystemPlayerFirst(Avs2Route.PRIVATE_FIRST, forceSwitchOn = true, mStarNativeOnly = false))
        assertFalse(avs2SystemPlayerFirst(Avs2Route.PRIVATE_FIRST, forceSwitchOn = false, mStarNativeOnly = false))
        assertTrue(avs2SystemPlayerFirst(Avs2Route.PRIVATE_FIRST, forceSwitchOn = false, mStarNativeOnly = true))
        // Box: switch off by default -> Media3 public library + chip decoder
        // first; MStar safety and an explicit switch-on still lead private.
        assertFalse(avs2SystemPlayerFirst(Avs2Route.PUBLIC_FIRST, forceSwitchOn = false, mStarNativeOnly = false))
        assertTrue(avs2SystemPlayerFirst(Avs2Route.PUBLIC_FIRST, forceSwitchOn = false, mStarNativeOnly = true))
        assertTrue(avs2SystemPlayerFirst(Avs2Route.PUBLIC_FIRST, forceSwitchOn = true, mStarNativeOnly = false))
    }

    /** Box public-first failure cut: AVS2/AVS3 buffered-with-data-no-frame judges in 3 s on TV/box, AVS+ and phone keep 6 s. */
    @Test
    fun avsStuckVerdictIsFasterOnlyWhereNativeWaits() {
        assertEquals(3_000L, avsStuckLimitMs(TvAvs.Kind.AVS2, tvBuild = true))
        assertEquals(3_000L, avsStuckLimitMs(TvAvs.Kind.AVS3, tvBuild = true))
        assertEquals(6_000L, avsStuckLimitMs(TvAvs.Kind.AVS_PLUS, tvBuild = true))
        assertEquals(6_000L, avsStuckLimitMs(TvAvs.Kind.AVS2, tvBuild = false))
        assertEquals(6_000L, avsStuckLimitMs(null, tvBuild = true))
    }

    /** Learned native never widens the build route: box public-first, switch-off and phone stay Media3. */
    @Test
    fun learnedNativeDirectKeepsBuildGate() {
        // TV private + switch on: learned AVS2/AVS3 straight native.
        assertTrue(learnedNativeDirect(TvAvs.Kind.AVS2, Avs2Route.PRIVATE_FIRST, true, false))
        assertTrue(learnedNativeDirect(TvAvs.Kind.AVS3, Avs2Route.PRIVATE_FIRST, true, false))
        // Switch off: back to Media3, MStar AVS2 safety excepted.
        assertFalse(learnedNativeDirect(TvAvs.Kind.AVS2, Avs2Route.PRIVATE_FIRST, false, false))
        assertTrue(learnedNativeDirect(TvAvs.Kind.AVS2, Avs2Route.PRIVATE_FIRST, false, true))
        assertFalse(learnedNativeDirect(TvAvs.Kind.AVS3, Avs2Route.PRIVATE_FIRST, false, true))
        // Box: public library first even though the fallback pictured it;
        // switch-on opts in, MStar safety leads either way.
        assertFalse(learnedNativeDirect(TvAvs.Kind.AVS2, Avs2Route.PUBLIC_FIRST, false, false))
        assertTrue(learnedNativeDirect(TvAvs.Kind.AVS2, Avs2Route.PUBLIC_FIRST, true, false))
        assertTrue(learnedNativeDirect(TvAvs.Kind.AVS2, Avs2Route.PUBLIC_FIRST, false, true))
        assertFalse(learnedNativeDirect(TvAvs.Kind.AVS3, Avs2Route.PUBLIC_FIRST, true, false))
        // Phone: never, not even MStar; AVS+/unknown never learned-direct.
        assertFalse(learnedNativeDirect(TvAvs.Kind.AVS2, Avs2Route.NONE, true, true))
        assertFalse(learnedNativeDirect(TvAvs.Kind.AVS_PLUS, Avs2Route.PRIVATE_FIRST, true, false))
        assertFalse(learnedNativeDirect(null, Avs2Route.PRIVATE_FIRST, true, false))
    }

    /** Live multicast direct on TV private only; ordinary unknown m3u8/MPD never probe native. */
    @Test
    fun directMulticastOnlyOnTvPrivateLive() {
        fun direct(
            route: Avs2Route = Avs2Route.PRIVATE_FIRST, on: Boolean = true, tvBuild: Boolean = true,
            mode: DecoderMode? = DecoderMode.HARDWARE, isLive: Boolean = true,
            hasDrm: Boolean = false, isDash: Boolean = false, hasExternalSubtitle: Boolean = false,
            url: String = "rtp://239.0.0.1:1234",
        ) = directMulticastNative(route, on, tvBuild, mode, isLive, hasDrm, isDash, hasExternalSubtitle, url)
        assertTrue(direct())
        assertTrue(direct(url = "udp://@239.0.0.1:1234"))
        // Codec-first boundary: unknown http lines are not multicast.
        assertFalse(direct(url = "https://example.test/list.m3u8"))
        assertFalse(direct(url = "https://example.test/manifest.mpd"))
        assertFalse(direct(url = "http://192.168.31.1:5140/rtp/239.77.1.16:5146"))
        assertFalse(direct(url = "rtsp://example.test/live"))
        // Box public-first and phone never direct; switch off neither.
        assertFalse(direct(route = Avs2Route.PUBLIC_FIRST))
        assertFalse(direct(route = Avs2Route.NONE))
        assertFalse(direct(on = false))
        assertFalse(direct(tvBuild = false))
        // Settled gates still apply.
        assertFalse(direct(isLive = false))
        assertFalse(direct(mode = DecoderMode.SOFTWARE))
        assertFalse(direct(mode = DecoderMode.EXTERNAL))
        assertFalse(direct(hasDrm = true))
        assertFalse(direct(isDash = true))
        assertFalse(direct(hasExternalSubtitle = true))
    }

    /** Proved-native generic channel straight native on re-zap; changed form / box / switch-off re-earn it. */
    @Test
    fun provenNativeDirectNeedsSameFormAndPrivateRoute() {
        fun proven(
            route: Avs2Route = Avs2Route.PRIVATE_FIRST, on: Boolean = true,
            url: String = "rtsp://example.test/live", picturedForm: LinkForm? = LinkForm.RTSP,
            picturedThisRun: Boolean = false,
        ) = provenNativeDirect(
            route, on, true, DecoderMode.HARDWARE, true,
            hasDrm = false, isDash = false, hasExternalSubtitle = false,
            url = url, picturedForm = picturedForm, picturedThisRun = picturedThisRun,
        )
        assertTrue("persisted engine+line verdict, same form", proven())
        assertTrue("pictured this run", proven(picturedForm = null, picturedThisRun = true))
        assertFalse("no proof yet: codec-first Media3", proven(picturedForm = null))
        assertFalse("line changed form: re-earns it", proven(url = "https://example.test/list.m3u8"))
        assertFalse("box keeps public library first", proven(route = Avs2Route.PUBLIC_FIRST))
        assertFalse("phone never", proven(route = Avs2Route.NONE))
        assertFalse("switch off", proven(on = false))
    }

    /** Silent rounds are capped per channel across zaps, then cool down; picture/Try again clears. */
    @Test
    fun nativeRouteGateCapsRoundsThenCoolsDown() {
        val gate = NativeRouteGate(maxRounds = 3, cooldownMs = 60_000L)
        assertTrue(gate.tryRound("chan-a", nowMs = 0L))
        assertTrue(gate.tryRound("chan-a", nowMs = 1_000L))
        // Another channel has its own allowance.
        assertTrue(gate.tryRound("chan-b", nowMs = 1_000L))
        assertTrue(gate.tryRound("chan-a", nowMs = 2_000L))
        // Cap spent: cooling down, no silent rounds until it serves.
        assertTrue(gate.coolingDown("chan-a", nowMs = 2_000L))
        assertFalse(gate.tryRound("chan-a", nowMs = 30_000L))
        assertEquals(32_000L, gate.remainingCooldownMs("chan-a", nowMs = 30_000L))
        // Cooldown served: fresh allowance, not a permanent ban.
        assertTrue(gate.tryRound("chan-a", nowMs = 62_000L))
        // Pictured / explicit retry clears the count at once.
        gate.clear("chan-a")
        assertFalse(gate.coolingDown("chan-a", nowMs = 62_000L))
        assertTrue(gate.tryRound("chan-a", nowMs = 62_000L))
        gate.clearAll()
        assertTrue(gate.tryRound("chan-b", nowMs = 62_000L))
    }

    /** Global native (DIYP mode): independent of the force switch; unknown codec straight native, gates intact, phone never. */
    @Test
    fun globalNativeEveryEligibleLiveZap() {
        fun global(
            on: Boolean = true, force: Boolean = false,
            route: Avs2Route = Avs2Route.PRIVATE_FIRST, tvBuild: Boolean = true,
            mode: DecoderMode? = DecoderMode.HARDWARE, isLive: Boolean = true,
            hasDrm: Boolean = false, isDash: Boolean = false,
            hasExternalSubtitle: Boolean = false,
            url: String = "https://example.test/list.m3u8", liveRewind: Boolean = false,
        ) = globalNativeLiveFirst(
            AppSettings(avs = AvsPrefs(forceNativeAvs2 = force, globalNativeDecoding = on)),
            route, tvBuild, mode, isLive, hasDrm, isDash, hasExternalSubtitle, url,
            hasUdpProxy = true, liveRewind = liveRewind,
        )
        // Unknown codec (ordinary m3u8) straight native, force switch off
        // does not block it; box may opt in.
        assertTrue(global())
        assertTrue(global(url = "http://example.test/live.ts"))
        assertTrue(global(url = "rtp://239.0.0.1:1234"))
        assertTrue(global(url = "rtsp://example.test/live"))
        assertTrue("box opted in", global(route = Avs2Route.PUBLIC_FIRST))
        // Default: TV private-route on, box/phone off.
        assertEquals(app.tiviate.BuildConfig.AVS2_ROUTE == "private",
            AppSettings().avs.globalNativeDecoding)
        assertEquals(app.tiviate.BuildConfig.AVS2_ROUTE == "private",
            globalNativeLiveFirst(AppSettings(), avs2Route(app.tiviate.BuildConfig.AVS2_ROUTE),
                tvBuild = true, DecoderMode.HARDWARE, isLive = true, hasDrm = false,
                isDash = false, hasExternalSubtitle = false,
                url = "https://example.test/list.m3u8", hasUdpProxy = true))
        // Off: codec-first unchanged -- unknown never probes, identified
        // AVS2/AVS3 still cut over only through the force switch.
        assertFalse(global(on = false))
        assertFalse(global(on = false, force = true))
        assertTrue(nativeLiveFirst(
            AppSettings(avs = AvsPrefs(forceNativeAvs2 = true, globalNativeDecoding = false)),
            TvAvs.Kind.AVS2, true, DecoderMode.HARDWARE, true,
            hasDrm = false, isDash = false, hasExternalSubtitle = false,
            url = "http://example.test/live.ts", hasUdpProxy = true))
        assertFalse("global off does not widen unknown codec", nativeLiveFirst(
            AppSettings(avs = AvsPrefs(forceNativeAvs2 = true, globalNativeDecoding = false)),
            null, true, DecoderMode.HARDWARE, true,
            hasDrm = false, isDash = false, hasExternalSubtitle = false,
            url = "https://example.test/list.m3u8", hasUdpProxy = true))
        // Phone never, even stored on; settled gates all hold.
        assertFalse(global(route = Avs2Route.NONE))
        assertFalse(global(tvBuild = false))
        assertFalse(global(isLive = false))
        assertFalse(global(liveRewind = true))
        assertFalse(global(mode = DecoderMode.SOFTWARE))
        assertFalse(global(mode = DecoderMode.EXTERNAL))
        assertFalse(global(hasDrm = true))
        assertFalse(global(isDash = true))
        assertFalse(global(hasExternalSubtitle = true))
        assertFalse(global(url = "http://example.test/manifest.mpd"))
        assertFalse(global(url = "http://example.test/live.flv"))
        assertFalse(global(url = "stalker://portal/channel"))
        // Identified AVS2 after demux: global alone leads it, force off
        // notwithstanding; AVS+/unknown/phone/gates never.
        fun identified(kind: TvAvs.Kind? = TvAvs.Kind.AVS2, on: Boolean = true,
                       route: Avs2Route = Avs2Route.PUBLIC_FIRST, isArchive: Boolean = false) =
            globalNativeAvs2(
                AppSettings(avs = AvsPrefs(forceNativeAvs2 = false, globalNativeDecoding = on)),
                route, kind, tvBuild = true, DecoderMode.HARDWARE,
                hasDrm = false, isDash = false, isArchive = isArchive,
                hasExternalSubtitle = false, url = "http://example.test/live.ts",
                hasUdpProxy = true)
        assertTrue(identified())
        assertFalse(identified(on = false))
        assertFalse(identified(kind = TvAvs.Kind.AVS3))
        assertFalse(identified(kind = null))
        assertFalse(identified(route = Avs2Route.NONE))
        assertFalse(identified(isArchive = true))
        // Failure fallback: either switch on allows silent Media3 takeover;
        // MStar/SERVER_DIED/already-fell-back never (engine passes force||global).
        assertTrue(nativeMedia3FallbackAllowed(null, NativeFailure.FORMAT, true, false, false))
        assertFalse(nativeMedia3FallbackAllowed(null, NativeFailure.SERVER_DIED, true, false, false))
        assertFalse(nativeMedia3FallbackAllowed(TvAvs.Kind.AVS2, NativeFailure.FORMAT, true, true, false))
        assertFalse(nativeMedia3FallbackAllowed(null, NativeFailure.FORMAT, true, false, true))
    }
}
