package app.tiviate.data.sync

import app.tiviate.data.db.EpgOrigin
import app.tiviate.data.db.EpgSourceEntity
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** #8: only repeatedly failing guide sources back off, and only for scheduled/start updates. */
class EpgFailureBackoffTest {

    private val hour = 3_600_000L
    private fun source(id: Long = 1, url: String = "https://guide.example/epg.xml") =
        EpgSourceEntity(id = id, url = url, name = "Guide", origin = EpgOrigin.MANUAL)

    @Test
    fun firstFailuresAreAlwaysRetriedThenItBacksOff() {
        val backoff = EpgFailureBackoff()
        val s = source()
        assertFalse(backoff.shouldSkip(s, now = 0))
        backoff.recordFailure(s, now = 0)
        assertFalse("one failure: a start update still tries", backoff.shouldSkip(s, now = 0))
        backoff.recordFailure(s, now = 0)
        assertFalse("two failures: still tries", backoff.shouldSkip(s, now = 0))
        backoff.recordFailure(s, now = 0)
        assertTrue("three in a row: skipped for an hour", backoff.shouldSkip(s, now = hour - 1))
        assertFalse("after the hour it is tried again", backoff.shouldSkip(s, now = hour))
    }

    @Test
    fun furtherFailuresDoubleTheWindowUpToSixHours() {
        val backoff = EpgFailureBackoff()
        val s = source()
        repeat(3) { backoff.recordFailure(s, now = 0) }
        backoff.recordFailure(s, now = hour) // 4th: two hours from here
        assertTrue(backoff.shouldSkip(s, now = hour + 2 * hour - 1))
        assertFalse(backoff.shouldSkip(s, now = hour + 2 * hour))
        repeat(10) { backoff.recordFailure(s, now = 0) }
        assertTrue(backoff.shouldSkip(s, now = 6 * hour - 1))
        assertFalse("capped at six hours", backoff.shouldSkip(s, now = 6 * hour))
    }

    @Test
    fun successClearAndANewLinkAllResetIt() {
        val backoff = EpgFailureBackoff()
        val s = source()
        repeat(3) { backoff.recordFailure(s, now = 0) }
        assertTrue(backoff.shouldSkip(s, now = 0))
        assertFalse("same source, new link: not held back", backoff.shouldSkip(source(url = "https://other.example/epg.xml"), now = 0))
        assertFalse("another source is unaffected", backoff.shouldSkip(source(id = 2), now = 0))
        backoff.recordSuccess(s)
        assertFalse("a success clears it", backoff.shouldSkip(s, now = 0))
        repeat(3) { backoff.recordFailure(s, now = 0) }
        backoff.clear(s.id)
        assertFalse("re-enabling/re-choosing clears it", backoff.shouldSkip(s, now = 0))
    }
}
