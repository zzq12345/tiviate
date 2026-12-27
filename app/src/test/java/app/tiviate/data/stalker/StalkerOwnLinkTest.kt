package app.tiviate.data.stalker

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** "Some Stalker portals work, some don't" (Reddit, report 305): which link a portal channel plays first, and the swap. */
@RunWith(RobolectricTestRunner::class)
class StalkerOwnLinkTest {
    private fun live(playlist: Long, cmd: String, temp: Boolean?) = StalkerLinks.link(StalkerLinks.of(playlist, cmd, "1", temp))!!

    @Test
    fun aChannelPlaysItsOwnLinkUnlessThePortalAsksForCreateLink() {
        assertTrue("use_http_tmp_link 0: as a MAG box, its own link", StalkerLinks.prefersOwn(live(801, "ffmpeg http://h.example/u/p/1", temp = false)))
        assertFalse("use_http_tmp_link 1: create_link's", StalkerLinks.prefersOwn(live(801, "ffmpeg http://h.example/u/p/2", temp = true)))
        assertFalse("the portal didn't say: create_link's, as before", StalkerLinks.prefersOwn(live(801, "ffmpeg http://h.example/u/p/3", temp = null)))
        assertFalse("a placeholder has no own link", StalkerLinks.prefersOwn(live(801, "ffrt http://localhost/ch/4_", temp = false)))
        assertNull(StalkerLinks.ownLink("ffrt3 http://127.0.0.1:80/ch/5_"))
        assertEquals("http://h.example/u/p/6", StalkerLinks.ownLink("ffmpeg http://h.example/u/p/6"))
    }

    @Test
    fun theOtherLinkIsTriedOnceAndThePortalLearnsIt() {
        val first = live(901, "ffmpeg http://h.example:80/u/p/3521", temp = null)
        val link = StalkerLinks.of(901, first.cmd, "1", null)
        assertTrue("create_link's refused: its own next", StalkerLinks.failed(link))
        assertTrue(StalkerLinks.prefersOwn(first))
        StalkerLinks.played(link)
        // Another channel of the same portal starts with its own link.
        val second = live(901, "ffmpeg http://h.example:80/u/p/3522", temp = null)
        assertTrue(StalkerLinks.prefersOwn(second))
        // Its own link failing too: back to create_link's, and no more swinging.
        assertFalse(StalkerLinks.failed(StalkerLinks.of(901, second.cmd, "1", null)))
        assertFalse(StalkerLinks.prefersOwn(second))
    }

    @Test
    fun anOwnLinkTheServerRefusesGivesWayToCreateLink() {
        val ch = live(903, "ffmpeg http://h.example/u/p/77?play_token=old", temp = false)
        assertTrue(StalkerLinks.prefersOwn(ch))
        assertTrue(StalkerLinks.failed(StalkerLinks.of(903, ch.cmd, "1", false)))
        assertFalse(StalkerLinks.prefersOwn(ch))
    }

    @Test
    fun aReopenPastZeroReusesThisTunesLinkAndZeroAsksAfresh() {
        val link = StalkerLinks.of(904, "ffmpeg http://h.example/film.mkv", "9", null)
        var resolves = 0
        var headerReads = 0
        val oldResolve = StalkerLinks.resolve
        val oldHeaders = StalkerLinks.headers
        try {
            StalkerLinks.resolve = { resolves++; "http://cdn.example/film.mkv?token=$resolves" }
            StalkerLinks.headers = { headerReads++; mapOf("Cookie" to "mac=x") }
            // Tune: fresh. Moov/cues seek and seek back: this tune's link, no new create_link.
            assertEquals("http://cdn.example/film.mkv?token=1", StalkerLinks.resolveForOpen(link, 0, nowMs = 1_000))
            assertEquals("http://cdn.example/film.mkv?token=1", StalkerLinks.resolveForOpen(link, 50_000_000, nowMs = 2_000))
            assertEquals("http://cdn.example/film.mkv?token=1", StalkerLinks.resolveForOpen(link, 1_024, nowMs = 3_000))
            assertEquals(1, resolves)
            // A reconnect at 0 always asks afresh: a refused link is never retried from cache.
            assertEquals("http://cdn.example/film.mkv?token=2", StalkerLinks.resolveForOpen(link, 0, nowMs = 4_000))
            // Past the cache minute a reopen asks afresh too.
            assertEquals("http://cdn.example/film.mkv?token=3", StalkerLinks.resolveForOpen(link, 50_000_000, nowMs = 70_000))
            assertEquals(mapOf("Cookie" to "mac=x"), StalkerLinks.headersCached(link, nowMs = 70_000))
            assertEquals(mapOf("Cookie" to "mac=x"), StalkerLinks.headersCached(link, nowMs = 71_000))
            assertEquals(1, headerReads)
            // A refused link drops both caches at once.
            StalkerLinks.failed(link)
            assertEquals("http://cdn.example/film.mkv?token=4", StalkerLinks.resolveForOpen(link, 50_000_000, nowMs = 72_000))
            StalkerLinks.headersCached(link, nowMs = 72_000)
            assertEquals(2, headerReads)
        } finally {
            StalkerLinks.resolve = oldResolve
            StalkerLinks.headers = oldHeaders
        }
    }

    @Test
    fun aPlaceholderCommandHasNothingToSwapTo() {
        assertFalse(StalkerLinks.failed(StalkerLinks.of(902, "ffrt http://localhost/ch/12_", "1", null)))
        assertFalse(StalkerLinks.failed("http://not.a.portal/link"))
    }
}
