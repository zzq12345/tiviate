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
}
