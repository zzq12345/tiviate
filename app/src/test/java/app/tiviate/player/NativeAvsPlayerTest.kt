package app.tiviate.player

import app.tiviate.data.DecoderMode
import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The system-player fallback is for AVS2/AVS3 on a television only; everything else keeps its settled route. */
class NativeAvsPlayerTest {
    private fun eligible(
        kind: TvAvs.Kind? = TvAvs.Kind.AVS2,
        tvBuild: Boolean = true,
        mode: DecoderMode? = DecoderMode.HARDWARE,
        hasDrm: Boolean = false,
        isDash: Boolean = false,
        isArchive: Boolean = false,
        hasExternalSubtitle: Boolean = false,
        url: String = "http://example.test/live.ts",
        hasUdpProxy: Boolean = true,
    ) = nativeAvsEligible(kind, tvBuild, mode, hasDrm, isDash, isArchive, hasExternalSubtitle, url, hasUdpProxy)

    @Test
    fun avs2AndAvs3OnTvAreEligible() {
        assertTrue(eligible())
        assertTrue(eligible(kind = TvAvs.Kind.AVS3, url = "rtp://239.0.0.1:1234"))
        assertTrue(eligible(url = "https://example.test/list.m3u8"))
        assertTrue(eligible(url = "file:///storage/emulated/0/avs2.ts"))
        assertTrue(eligible(mode = DecoderMode.DEFAULT))
        assertTrue(eligible(mode = DecoderMode.EXO))
    }

    @Test
    fun settledRoutesAreNeverTakenOver() {
        // AVS+ has its software fallback; other codecs keep Media3 recovery.
        assertFalse(eligible(kind = TvAvs.Kind.AVS_PLUS))
        assertFalse(eligible(kind = null))
        // Phone build, software/external decoder choices.
        assertFalse(eligible(tvBuild = false))
        assertFalse(eligible(mode = DecoderMode.SOFTWARE))
        assertFalse(eligible(mode = DecoderMode.EXTERNAL))
        // DASH/DRM recovery order is settled; archives and external subtitles
        // need Media3's machinery.
        assertFalse(eligible(hasDrm = true))
        assertFalse(eligible(isDash = true))
        assertFalse(eligible(url = "http://example.test/manifest.mpd"))
        assertFalse(eligible(isArchive = true))
        assertFalse(eligible(hasExternalSubtitle = true))
        // Link shapes the system player cannot be handed.
        assertFalse(eligible(url = "stalker://portal/channel"))
        assertFalse(eligible(url = "http://example.test/live.flv"))
        // Raw multicast only through a proxy (built-in local one counts).
        assertFalse(eligible(url = "rtp://239.0.0.1:1234", hasUdpProxy = false))
        assertFalse(eligible(url = "udp://239.0.0.1:1234", hasUdpProxy = false))
        assertTrue(eligible(url = "udp://@239.0.0.1:1234"))
    }

    @Test
    fun drmAndDashNeverGoNative() {
        // No MStar exception: the system player cannot play MPD/Widevine,
        // so DRM/DASH keep their settled Media3 route.
        assertFalse(eligible(hasDrm = true))
        assertFalse(eligible(isDash = true, url = "http://example.test/manifest.mpd"))
        assertFalse(eligible(url = "http://example.test/manifest.mpd"))
    }

    @Test
    fun nativeFailureAndHeaders() {
        assertEquals(NativeFailure.NETWORK, nativeFailureKind(1, -1004)) // MEDIA_ERROR_IO
        assertEquals(NativeFailure.SERVER_DIED, nativeFailureKind(100, 0)) // SERVER_DIED: own verdict, no retry into a crashed mediaserver
        assertTrue(isServerDiedCause(RuntimeException("wrap", RuntimeException("MediaCodec server died"))))
        assertFalse(isServerDiedCause(RuntimeException("connection reset")))
        assertEquals(NativeFailure.FORMAT, nativeFailureKind(1, -1010)) // UNSUPPORTED
        // Learned channel black tune: silent retry, no error card; SERVER_DIED never.
        assertTrue(nativeLearnedSilentRetry(true, NativeFailure.FORMAT))
        assertTrue(nativeLearnedSilentRetry(true, NativeFailure.NETWORK))
        assertFalse(nativeLearnedSilentRetry(true, NativeFailure.SERVER_DIED))
        assertFalse(nativeLearnedSilentRetry(false, NativeFailure.FORMAT))
        assertEquals(2_000L, NATIVE_RENDER_TIMEOUT_MS)
        assertEquals(3, NATIVE_NO_PICTURE_RETRIES)
        // Unlearned channels also retry silently (error card delayed), bounded.
        assertTrue(nativeSilentRetryAllowed(false, NativeFailure.FORMAT, 0))
        assertTrue(nativeSilentRetryAllowed(false, NativeFailure.NETWORK, 1))
        assertFalse(nativeSilentRetryAllowed(false, NativeFailure.FORMAT, NATIVE_UNLEARNED_SILENT_ROUNDS))
        assertTrue(nativeSilentRetryAllowed(true, NativeFailure.FORMAT, NATIVE_LEARNED_SILENT_ROUNDS - 1))
        assertFalse(nativeSilentRetryAllowed(true, NativeFailure.FORMAT, NATIVE_LEARNED_SILENT_ROUNDS))
        assertFalse(nativeSilentRetryAllowed(false, NativeFailure.SERVER_DIED, 0))
        val kept = nativeHeaders(mapOf("user-agent" to "Playlist"), "Default")
        assertEquals(mapOf("user-agent" to "Playlist"), kept)
        assertEquals("Default", nativeHeaders(emptyMap(), "Default")["User-Agent"])
    }

    @Test
    fun rtp2HttpDerivesOriginalMulticast() {
        assertEquals("rtp://239.77.1.16:5146", originalMulticastFromRtp2Http("http://192.168.31.1:5140/rtp/239.77.1.16:5146"))
        assertEquals("udp://239.0.0.1:1234", originalMulticastFromRtp2Http("https://host/udp/239.0.0.1:1234?x=1"))
        assertEquals(null, originalMulticastFromRtp2Http("http://host/live.ts"))
        assertEquals(null, originalMulticastFromRtp2Http("http://host/rtp/192.168.1.1:5146")) // not multicast
        assertEquals(null, originalMulticastFromRtp2Http("rtp://239.77.1.16:5146")) // already raw
        assertEquals(null, originalMulticastFromRtp2Http("http://host/rtp/239.77.1.16:99999"))
        // MStar AVS2: original group first, http unicast fallback.
        // Everyone else: unicast first, group as the no-picture retry.
        val unicast = "http://192.168.31.1:5140/rtp/239.77.1.16:5146"
        assertEquals(listOf("rtp://239.77.1.16:5146", unicast), nativeRtp2HttpAttempts(unicast, "rtp://239.77.1.16:5146", multicastFirst = true))
        assertEquals(listOf(unicast, "rtp://239.77.1.16:5146"), nativeRtp2HttpAttempts(unicast, "rtp://239.77.1.16:5146", multicastFirst = false))
        assertEquals(listOf(unicast), nativeRtp2HttpAttempts(unicast, null, multicastFirst = true))
    }

    @Test
    fun multicastParseAndRtpStrip() {
        assertEquals(MulticastTarget("rtp", "239.0.0.1", 1234, null), parseMulticast("rtp://@239.0.0.1:1234"))
        assertEquals(MulticastTarget("udp", "239.0.0.2", 5000, "10.0.0.1"), parseMulticast("udp://10.0.0.1@239.0.0.2:5000"))
        assertEquals(null, parseMulticast("http://example.test/live.ts"))
        val packet = ByteArray(12 + 188) { if (it == 0) 0x80.toByte() else if (it == 12) 0x47 else 0 }
        assertEquals(12 until 200, rtpPayload(packet, packet.size))
        assertEquals(null, rtpPayload(ByteArray(8), 8))
    }

    @Test
    fun picturedRouteFirstOnSwitchBack() {
        val unicast = "http://192.168.31.1:5140/rtp/239.77.1.16:5146"
        val group = "rtp://239.77.1.16:5146"
        // The form that pictured last time leads, whichever the default order was.
        assertEquals(listOf(unicast, group), nativeAttemptsPicturedFirst(listOf(group, unicast), unicast))
        assertEquals(listOf(group, unicast), nativeAttemptsPicturedFirst(listOf(unicast, group), group))
        assertEquals(listOf(group, unicast), nativeAttemptsPicturedFirst(listOf(group, unicast), null))
        assertEquals(listOf(group, unicast), nativeAttemptsPicturedFirst(listOf(group, unicast), "http://other.test/x"))
        assertEquals(true, nativeIsRawMulticast(group))
        assertEquals(true, nativeIsRawMulticast("udp://239.0.0.1:1234"))
        assertEquals(false, nativeIsRawMulticast(unicast))
    }

    @Test
    fun rawMulticastGroupFirstOnDirectRoute() {
        val group = "rtp://239.0.0.1:1234"
        val proxied = "http://192.168.31.1:5140/rtp/239.0.0.1:1234"
        // Direct route: firmware joins the group, proxy form is fallback.
        assertEquals(listOf(group, proxied), nativeMulticastAttempts(group, proxied, directFirst = true))
        assertEquals(listOf(group), nativeMulticastAttempts(group, null, directFirst = true))
        assertEquals(listOf(group), nativeMulticastAttempts(group, group, directFirst = true))
        // Off the direct route the settled proxied-first order stands.
        assertEquals(listOf(proxied, group), nativeMulticastAttempts(group, proxied, directFirst = false))
    }

    @Test
    fun failureRetainsInstanceExceptNoPictureAndServerDied() {
        // Alternate form / silent re-tune / next zap reuse the instance.
        assertTrue(nativeFailureRetainsInstance(NativeFailure.NETWORK, noPicture = false))
        assertTrue(nativeFailureRetainsInstance(NativeFailure.FORMAT, noPicture = false))
        // No-picture keeps its genuinely fresh player; a dead mediaserver
        // instance is never reused.
        assertFalse(nativeFailureRetainsInstance(NativeFailure.FORMAT, noPicture = true))
        assertFalse(nativeFailureRetainsInstance(NativeFailure.SERVER_DIED, noPicture = false))
        assertFalse(nativeFailureRetainsInstance(NativeFailure.SERVER_DIED, noPicture = true))
    }
}
