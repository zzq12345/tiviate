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
        mStarAvs2NativeOnly: Boolean = false,
    ) = nativeAvsEligible(kind, tvBuild, mode, hasDrm, isDash, isArchive, hasExternalSubtitle, url, hasUdpProxy, mStarAvs2NativeOnly)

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
    fun mStarAvs2DrmAndDashGoNative() {
        // MStar AVS2 MediaCodec crashes mediaserver even for DRM/DASH:
        // system player takes them, failure reports unsupported format.
        assertTrue(eligible(hasDrm = true, mStarAvs2NativeOnly = true))
        assertTrue(eligible(isDash = true, url = "http://example.test/manifest.mpd", mStarAvs2NativeOnly = true))
        // Archive/external subtitle and FLV still keep Media3; non-MStar unchanged.
        assertFalse(eligible(hasDrm = true, isArchive = true, mStarAvs2NativeOnly = true))
        assertFalse(eligible(isDash = true, hasExternalSubtitle = true, mStarAvs2NativeOnly = true))
        assertFalse(eligible(url = "http://example.test/live.flv", mStarAvs2NativeOnly = true))
        assertFalse(eligible(hasDrm = true))
    }

    @Test
    fun nativeFailureAndHeaders() {
        assertEquals(NativeFailure.NETWORK, nativeFailureKind(1, -1004)) // MEDIA_ERROR_IO
        assertEquals(NativeFailure.SERVER_DIED, nativeFailureKind(100, 0)) // SERVER_DIED: own verdict, no retry into a crashed mediaserver
        assertTrue(isServerDiedCause(RuntimeException("wrap", RuntimeException("MediaCodec server died"))))
        assertFalse(isServerDiedCause(RuntimeException("connection reset")))
        assertEquals(NativeFailure.FORMAT, nativeFailureKind(1, -1010)) // UNSUPPORTED
        val kept = nativeHeaders(mapOf("user-agent" to "Playlist"), "Default")
        assertEquals(mapOf("user-agent" to "Playlist"), kept)
        assertEquals("Default", nativeHeaders(emptyMap(), "Default")["User-Agent"])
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
}
