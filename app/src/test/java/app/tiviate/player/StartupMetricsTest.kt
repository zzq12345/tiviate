package app.tiviate.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Startup breakdown: first marks only, restarts counted, reported once per tune. */
class StartupMetricsTest {

    @Test
    fun breakdownIsFirstMarksAndRestartCount() {
        val m = StartupMetrics()
        assertNull(m.finish(1_000, "Media3")) // never begun
        m.begin(1_000)
        m.start(1_100)
        m.tracks(1_600)
        m.tracks(1_900) // a later track change is not the identification time
        m.decoder(1_800)
        m.start(2_500) // a fallback restart: counted, prepare mark stays first
        assertEquals(
            "Startup (Media3): total=2000ms prepare=+100ms tracks=+600ms decoder=+800ms starts=2",
            m.finish(3_000, "Media3"),
        )
        assertNull(m.finish(3_100, "Media3")) // once per tune
        m.begin(5_000)
        m.start(5_050)
        m.nativePrepared(5_900)
        assertEquals(
            "Startup (native): total=1200ms prepare=+50ms nativePrepared=+900ms starts=1",
            m.finish(6_200, "native"),
        )
    }

    @Test
    fun dashLoadMarksAreFirstOnlyAndStaleOnesDropped() {
        val m = StartupMetrics()
        m.begin(10_000)
        m.start(10_050)
        m.load("manifest", 9_500, 400) // stamped before this tune: the last channel's callback
        m.load("manifest", 10_300, 240)
        m.load("manifest", 12_300, 200) // a refresh is not startup
        m.load("timeSync", 10_900, 580)
        m.load("init", 11_100, 180)
        m.load("mediaStart", 11_120)
        m.tracks(10_350)
        m.decoder(11_600)
        assertEquals(
            "Startup (Media3): total=3000ms prepare=+50ms tracks=+350ms decoder=+1600ms" +
                " manifest=+300ms(240ms) timeSync=+900ms(580ms) init=+1100ms(180ms) mediaStart=+1120ms starts=1",
            m.finish(13_000, "Media3"),
        )
        m.begin(20_000) // load marks do not carry into the next tune
        m.start(20_040)
        assertEquals(
            "Startup (Media3): total=500ms prepare=+40ms starts=1",
            m.finish(20_500, "Media3"),
        )
    }
}
