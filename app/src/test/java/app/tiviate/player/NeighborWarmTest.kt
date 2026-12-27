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
        // IPv6 literals keep their colons (the bracket form), port stripped.
        assertEquals("2001:db8::1", NeighborWarm.hostOf("http://[2001:db8::1]:8080/live/1.ts"))
        assertEquals("2001:db8::1" to 8080, NeighborWarm.endpointOf("http://[2001:db8::1]:8080/live/1.ts"))
        assertEquals("2001:db8::1" to 80, NeighborWarm.endpointOf("http://[2001:db8::1]/live/1.ts"))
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

    @Test
    fun endpointsCarryPortOrSchemeDefault() {
        assertEquals("cdn.example.com" to 8080, NeighborWarm.endpointOf("https://user:pass@CDN.Example.com:8080/live/1.ts?t=1"))
        assertEquals("192.168.1.1" to 4022, NeighborWarm.endpointOf("http://192.168.1.1:4022/udp/239.1.1.1:1234"))
        assertEquals("a.example.com" to 80, NeighborWarm.endpointOf("http://a.example.com/1.ts"))
        assertEquals("a.example.com" to 443, NeighborWarm.endpointOf("https://a.example.com/1.ts"))
        assertNull("multicast is never pre-joined or pre-connected", NeighborWarm.endpointOf("rtp://239.1.1.1:1234"))
        assertEquals(
            listOf("b.example.com" to 80),
            NeighborWarm.endpointsToWarm(
                "http://a.example.com/1.ts",
                listOf("http://a.example.com/2.ts", "http://b.example.com/3.ts", "rtp://239.0.0.1:1"),
            ),
        )
    }
}
