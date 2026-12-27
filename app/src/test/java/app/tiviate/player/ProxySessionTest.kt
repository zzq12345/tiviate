package app.tiviate.player

import java.io.Closeable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Localhost proxy clients: everything a serve thread opens closes together. */
class ProxySessionTest {
    private class Fake : Closeable {
        var closes = 0
        override fun close() { closes++ }
    }

    @Test
    fun closeClosesEverythingTrackedAndRefusesLateTracking() {
        val session = ProxySession()
        val socket = Fake()
        val upstream = Fake()
        assertTrue(session.track(socket) === socket)
        assertTrue(session.track(upstream) === upstream)
        session.close()
        assertEquals(1, socket.closes)
        assertEquals(1, upstream.closes)
        // A serve thread that opened its upstream after stop/replacement is
        // refused, so it closes the resource itself instead of leaking it.
        val late = Fake()
        assertNull(session.track(late))
        assertEquals(0, late.closes)
        // Closing again does not re-close.
        session.close()
        assertEquals(1, socket.closes)
    }

    @Test
    fun untrackedResourcesAreNotClosedByTheSession() {
        val session = ProxySession()
        val done = Fake()
        session.track(done)
        session.untrack(done)
        session.close()
        assertEquals(0, done.closes)
    }
}
