package app.tiviate.data.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream

/** X-05: a guide download / decompression is bounded, so a hostile source can't fill the storage. */
class BoundedGuideTest {
    @Test
    fun boundedStreamFailsPastTheLimit() {
        val ok = BoundedInputStream(ByteArrayInputStream(ByteArray(100)), 100)
        assertEquals(100, ok.readBytes().size)
        val over = BoundedInputStream(ByteArrayInputStream(ByteArray(101)), 100)
        try {
            over.readBytes()
            fail("past the limit must fail")
        } catch (e: SyncException) {
            assertTrue(e.message!!.contains("too large"))
        }
    }

    @Test
    fun guideCapsAreSane() {
        assertTrue(EpgSyncer.MAX_GUIDE_BYTES in 64L * 1024 * 1024..1024L * 1024 * 1024)
        assertTrue(EpgSyncer.MAX_GUIDE_XML_BYTES >= EpgSyncer.MAX_GUIDE_BYTES)
        assertTrue(EpgSyncer.GUIDE_CALL_TIMEOUT_MS in 60_000L..30 * 60_000L)
    }
}
