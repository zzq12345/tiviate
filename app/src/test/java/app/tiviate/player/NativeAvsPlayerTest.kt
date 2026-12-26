package app.tiviate.player

import app.tiviate.data.DecoderMode
import org.junit.Assert.assertFalse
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
    ) = nativeAvsEligible(kind, tvBuild, mode, hasDrm, isDash, isArchive, hasExternalSubtitle, url)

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
    }
}
