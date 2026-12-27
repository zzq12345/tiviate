package app.tiviate.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

/** The SMB connection kept idle between an extractor's opens (SmbDataSource). */
class SmbIdleCacheTest {
    @Test
    fun onlyTheSameKeyAndOnlyWhileFresh() {
        val cache = IdleConnectionCache<String>(30_000)
        assertNull(cache.offer("nas|share|tv", "conn", nowMs = 1_000))
        assertNull("another server/share/login never reuses it", cache.take("other|share|tv", nowMs = 2_000))
        assertEquals("conn", cache.take("nas|share|tv", nowMs = 2_000))
        assertNull("handed out once", cache.take("nas|share|tv", nowMs = 2_000))
        assertNull(cache.offer("nas|share|tv", "conn2", nowMs = 3_000))
        assertNull("stale after the idle minute", cache.take("nas|share|tv", nowMs = 33_000))
    }

    @Test
    fun offerReturnsWhatMustClose() {
        val cache = IdleConnectionCache<String>(30_000)
        assertNull(cache.offer("a", "first", nowMs = 0))
        // Slot busy with a fresh connection: the offered one is closed by the caller.
        assertEquals("second", cache.offer("b", "second", nowMs = 1_000))
        assertEquals("first", cache.take("a", nowMs = 2_000))
        // A stale held connection is replaced, and returned for closing.
        assertNull(cache.offer("a", "old", nowMs = 0))
        assertEquals("old", cache.offer("b", "new", nowMs = 31_000))
        assertEquals("new", cache.take("b", nowMs = 32_000))
        assertSame(null, cache.take("b", nowMs = 32_000))
    }
}
