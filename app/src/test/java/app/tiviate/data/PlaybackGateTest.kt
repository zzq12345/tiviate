package app.tiviate.data

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Guide downloads hold new starts only while a tune is in its first seconds. */
class PlaybackGateTest {

    @Test
    fun tuningWindowIsBoundedAndFinishingClearsIt() {
        PlaybackGate.tuningFinished()
        assertFalse(PlaybackGate.isTuning(10_000))
        PlaybackGate.tuningStarted(10_000)
        assertTrue(PlaybackGate.isTuning(10_000))
        assertTrue(PlaybackGate.isTuning(10_000 + PlaybackGate.TUNING_WINDOW_MS - 1))
        // A channel that never pictures holds nothing back past the window.
        assertFalse(PlaybackGate.isTuning(10_000 + PlaybackGate.TUNING_WINDOW_MS))
        PlaybackGate.tuningFinished()
        assertFalse(PlaybackGate.isTuning(10_100))
    }

    @Test
    fun awaitReturnsAtOnceWhenNothingTunesAndIsBoundedWhenItDoes() = runBlocking {
        PlaybackGate.tuningFinished()
        val idleStart = System.currentTimeMillis()
        PlaybackGate.awaitTuningClear(4_000)
        assertTrue(System.currentTimeMillis() - idleStart < 1_000)
        PlaybackGate.tuningStarted()
        val heldStart = System.currentTimeMillis()
        PlaybackGate.awaitTuningClear(200)
        val held = System.currentTimeMillis() - heldStart
        assertTrue("held briefly: $held", held >= 150)
        assertTrue("but bounded: $held", held < 2_000)
        PlaybackGate.tuningFinished()
    }
}
