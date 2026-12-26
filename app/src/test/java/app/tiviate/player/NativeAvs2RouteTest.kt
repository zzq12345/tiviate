package app.tiviate.player

import app.tiviate.data.AppSettings
import app.tiviate.data.AvsPrefs
import app.tiviate.data.DecoderMode
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The AVS2 system-player switch: off by default, and only ever on the routes MediaPlayer can take. */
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
    fun offByDefault() {
        assertFalse(forced(on = false))
        assertFalse("a fresh install with no stored choice", forceNativeAvs2(
            AppSettings(), TvAvs.Kind.AVS2, true, DecoderMode.HARDWARE,
            false, false, false, false, "http://example.test/live.ts", true,
        ))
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
