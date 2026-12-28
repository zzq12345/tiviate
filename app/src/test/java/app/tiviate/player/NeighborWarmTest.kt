package app.tiviate.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NeighborWarmTest {
    @Test
    fun onlyHttpHostsAreWarmed() {
        assertEquals("cdn.example.com", NeighborWarm.hostOf("https://user:pass@CDN.Example.com:8080/live/1.ts?t=1"))
        assertEquals("192.168.1.1", NeighborWarm.hostOf("http://192.168.1.1:4022/udp/239.1.1.1:1234"))
        assertNull("multicast is never pre-joined", NeighborWarm.hostOf("rtp://239.1.1.1:1234"))
        assertNull(NeighborWarm.hostOf("udp://@239.1.1.1:1234"))
        assertNull(NeighborWarm.hostOf("stalker://12/live?cmd=x"))
        assertNull(NeighborWarm.hostOf("not a url"))
    }

    @Test
    fun thePlayingHostAndDuplicatesAreSkipped() {
        assertEquals(
            listOf("b.example.com"),
            NeighborWarm.hostsToWarm(
                "http://a.example.com/1.ts",
                listOf("http://a.example.com/2.ts", "https://b.example.com/3.m3u8", "http://b.example.com/4.ts", "rtp://239.0.0.1:1"),
            ),
        )
        assertEquals(emptyList<String>(), NeighborWarm.hostsToWarm("rtp://239.0.0.1:1", listOf("rtp://239.0.0.2:1")))
    }
}
