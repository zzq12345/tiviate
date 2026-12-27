package app.tiviate.player

import org.junit.Assert.assertTrue
import org.junit.Test

class RouteSelfCheckTest {
    @Test
    fun c3qNoComponentAllThreeRoutes() {
        val lines = RouteSelfCheck.lines(
            globalNative = true, namedFallback = true, udpProxy = null,
            socHit = true,
            socIdentity = listOf("ro.board.platform=mt5879 ro.hardware=- ro.product.board=-"),
            decoders = mapOf("AVS+" to "c2.mtk.avs.decoder", "AVS2" to null, "AVS3" to null),
            recentEvents = listOf("12-28 06:00:00 Player: AVS2 native route: mtk-mstar-soc=yes"),
        ).joinToString("\n")
        assertTrue(lines.contains("Route 1"))
        assertTrue(lines.contains("mtk-mstar-soc): yes"))
        assertTrue(lines.contains("ro.board.platform=mt5879"))
        assertTrue(lines.contains("original rtp/udp goes to the system player first"))
        assertTrue(lines.contains("Route 2"))
        assertTrue(lines.contains("AVS2 decoder: none registered for apps"))
        assertTrue(lines.contains("switch has no effect"))
        assertTrue(lines.contains("Route 3"))
        assertTrue(lines.contains("built-in local proxy"))
        assertTrue(lines.contains("mtk-mstar-soc=yes"))
    }

    @Test
    fun mstarComponentGuardAndUdpxy() {
        val lines = RouteSelfCheck.lines(
            globalNative = false, namedFallback = false, udpProxy = "192.168.1.1:4022",
            socHit = false, socIdentity = emptyList(),
            decoders = mapOf("AVS2" to "OMX.MS.AVS2.Decoder"),
            recentEvents = emptyList(),
        ).joinToString("\n")
        assertTrue(lines.contains("never opened through MediaCodec"))
        assertTrue(lines.contains("overrides local proxy"))
        assertTrue(lines.contains("none yet"))
    }

    @Test
    fun recentEventsFilteredAndCapped() {
        val text = (1..30).joinToString("\n") { "line $it native" } + "\nunrelated"
        val recent = RouteSelfCheck.recentRouteEvents(text)
        assertTrue(recent.size == 12)
        assertTrue(recent.last().contains("line 30"))
    }
}
