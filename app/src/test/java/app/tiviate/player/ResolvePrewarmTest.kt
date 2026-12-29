package app.tiviate.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ResolvePrewarmTest {

    @Before
    fun setUp() = ResolvePrewarm.clear()

    @Test
    fun phpResolversAreWarmedDirectStreamsAreNot() {
        assertTrue(ResolvePrewarm.isResolverUrl("http://127.0.0.1:8080/fenghuangshow.php?id=fhzw"))
        assertTrue(ResolvePrewarm.isResolverUrl("http://192.168.1.1:8080/play?id=12"))
        assertTrue(ResolvePrewarm.isResolverUrl("https://example.com/live.php"))
        assertFalse("direct HLS", ResolvePrewarm.isResolverUrl("https://cdn.example.com/live/1.m3u8?token=x"))
        assertFalse("direct DASH", ResolvePrewarm.isResolverUrl("https://cdn.example.com/live/1.mpd"))
        assertFalse("direct TS", ResolvePrewarm.isResolverUrl("http://cdn.example.com/live/1.ts"))
        assertFalse("direct FLV", ResolvePrewarm.isResolverUrl("http://cdn.example.com/live/1.flv?id=2"))
        assertFalse("no query, no extension: left alone", ResolvePrewarm.isResolverUrl("http://cdn.example.com/live/channel1"))
        assertFalse("multicast", ResolvePrewarm.isResolverUrl("rtp://239.0.0.1:1234"))
        assertFalse("stalker", ResolvePrewarm.isResolverUrl("stalker://12/live?cmd=x"))
    }

    @Test
    fun directStreamLandingIsFinal() {
        assertTrue(ResolvePrewarm.isDirectStreamUrl("https://cdn.example.com/a/b.m3u8?token=y"))
        assertTrue(ResolvePrewarm.isDirectStreamUrl("http://cdn.example.com/a/b.ts"))
        assertFalse(ResolvePrewarm.isDirectStreamUrl("http://127.0.0.1:8080/x.php?id=1"))
    }

    @Test
    fun cacheHonoursTtlAndEviction() {
        val url = "http://127.0.0.1:8080/x.php?id=1"
        ResolvePrewarm.store(url, "https://cdn.example.com/1.m3u8", nowMs = 1_000)
        assertEquals("https://cdn.example.com/1.m3u8", ResolvePrewarm.cached(url, nowMs = 1_000 + ResolvePrewarm.TTL_MS))
        assertNull("past the TTL the address is not trusted", ResolvePrewarm.cached(url, nowMs = 1_001 + ResolvePrewarm.TTL_MS))
        ResolvePrewarm.store(url, "https://cdn.example.com/1.m3u8", nowMs = 5_000)
        ResolvePrewarm.evict(url)
        assertNull(ResolvePrewarm.cached(url, nowMs = 5_000))
        ResolvePrewarm.store(url, url, nowMs = 5_000)
        assertNull("a resolver resolving to itself keeps nothing", ResolvePrewarm.cached(url, nowMs = 5_000))
    }

    @Test
    fun cacheIsCappedLeastRecentlyUsedFirst() {
        repeat(ResolvePrewarm.MAX_ENTRIES + 5) { i ->
            ResolvePrewarm.store("http://127.0.0.1/x.php?id=$i", "https://cdn.example.com/$i.m3u8", nowMs = i.toLong())
        }
        assertEquals(ResolvePrewarm.MAX_ENTRIES, ResolvePrewarm.size())
        assertNull(ResolvePrewarm.cached("http://127.0.0.1/x.php?id=0", nowMs = 100))
        assertEquals(
            "https://cdn.example.com/${ResolvePrewarm.MAX_ENTRIES + 4}.m3u8",
            ResolvePrewarm.cached("http://127.0.0.1/x.php?id=${ResolvePrewarm.MAX_ENTRIES + 4}", nowMs = 100),
        )
    }
}
