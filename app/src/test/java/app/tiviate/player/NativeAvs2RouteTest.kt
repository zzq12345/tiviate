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

/** Force the system player for AVS2: on by default on TV, off on phone, AVS2 only, and only ever on the routes MediaPlayer can take. */
@RunWith(RobolectricTestRunner::class)
class NativeAvs2RouteTest {

    private fun viaSwitch(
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
        assertFalse(viaSwitch(on = false))
        assertEquals("a fresh install with no stored choice",
            app.tiviate.BuildConfig.FORM_FACTOR == "tv", forceNativeAvs2(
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
        // No other codec is forced native, so none falls back from a forced
        // native attempt either: unknown codec and AVS3/AVS+ keep Media3.
        assertFalse(allowed(kind = TvAvs.Kind.AVS3))
        assertFalse(allowed(kind = TvAvs.Kind.AVS_PLUS))
        assertFalse(allowed(kind = null))
        // A shorter private verdict when the public library is waiting.
        assertEquals(1, nativeNoPictureRetryLimit(media3FallbackWaiting = true))
        assertEquals(NATIVE_NO_PICTURE_RETRIES, nativeNoPictureRetryLimit(media3FallbackWaiting = false))
    }

    @Test
    fun avs2OnATvTakesTheSystemPlayer() {
        assertTrue(viaSwitch())
        assertTrue(viaSwitch(mode = DecoderMode.DEFAULT))
        assertTrue(viaSwitch(url = "https://example.test/list.m3u8"))
        assertTrue(viaSwitch(url = "rtp://239.0.0.1:1234"))
        assertTrue(viaSwitch(url = "file:///storage/emulated/0/avs2.ts"))
    }

    @Test
    fun onlyAvs2AndOnlyWhereTheSystemPlayerWorks() {
        assertFalse(viaSwitch(kind = TvAvs.Kind.AVS3))
        assertFalse(viaSwitch(kind = TvAvs.Kind.AVS_PLUS))
        assertFalse("unknown codec is never forced native before demux", viaSwitch(kind = null))
        assertFalse(viaSwitch(tvBuild = false))
        assertFalse(viaSwitch(mode = DecoderMode.SOFTWARE))
        assertFalse(viaSwitch(mode = DecoderMode.EXTERNAL))
        assertFalse(viaSwitch(hasDrm = true))
        assertFalse(viaSwitch(isDash = true))
        assertFalse(viaSwitch(isArchive = true))
        assertFalse(viaSwitch(hasExternalSubtitle = true))
        assertFalse(viaSwitch(url = "http://example.test/manifest.mpd"))
        assertFalse(viaSwitch(url = "http://example.test/live.flv"))
        assertFalse(viaSwitch(url = "stalker://portal/channel"))
        assertFalse("raw multicast still needs a proxy", viaSwitch(url = "rtp://239.0.0.1:1234", hasUdpProxy = false))
    }

    @Test
    fun diagnosisNamesTheRoute() {
        val none = nativeAvs2Diagnosis(null, "http://example.test/live.ts", true)
        assertTrue(none, "force-system-player=on" in none)
        assertTrue(none, "none registered for apps" in none)
        assertTrue(none, "system MediaPlayer" in none)
        val named = nativeAvs2Diagnosis("OMX.MS.AVS2.Decoder", "rtp://239.0.0.1:1234", false)
        assertTrue(named, "force-system-player=off" in named)
        assertTrue(named, "OMX.MS.AVS2.Decoder" in named)
    }
}
