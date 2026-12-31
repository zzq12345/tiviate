package app.tiviate.player

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class P2pResolverTest {
    @Test fun p2pSchemes() {
        assertTrue(P2pResolver.isP2p("tvbus://channel"))
        assertTrue(P2pResolver.isP2p("sop://channel"))
        assertTrue(P2pResolver.isP2p("TVBUS://channel"))
    }

    @Test fun otherSchemesUntouched() {
        assertFalse(P2pResolver.isP2p("rtp://239.0.0.1:1234"))
        assertFalse(P2pResolver.isP2p("rtsp://example.com/live"))
        assertFalse(P2pResolver.isP2p("https://example.com/live.m3u8"))
        assertFalse(P2pResolver.isP2p("udp://239.0.0.1:1234"))
    }
}
