package app.tiviate.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
    fun autoProfileNoComponentHiddenSoc() {
        // Export firmware: every identity field generic (socHit false),
        // but no AVS2 component registered -- still private-firmware.
        val p = RouteSelfCheck.autoProfile(socHit = false, avs2Decoder = null)
        assertTrue(p.multicastFirstFirmware)
        assertTrue(p.avs2NativeOnly)
        assertFalse(p.namedFallbackUsable)
        assertFalse(p.multicastProvenBad)
    }

    @Test
    fun autoProfileOpenComponentStaysMedia3() {
        val p = RouteSelfCheck.autoProfile(socHit = false, avs2Decoder = "c2.amlogic.avs2.decoder")
        assertFalse(p.multicastFirstFirmware)
        assertFalse(p.avs2NativeOnly)
        assertTrue(p.namedFallbackUsable)
    }

    @Test
    fun autoProfileRuntimeEvidenceProvesAndRevokes() {
        val pictured = RouteSelfCheck.autoProfile(
            socHit = false, avs2Decoder = "c2.amlogic.avs2.decoder",
            runtime = RouteSelfCheck.RuntimeEvidence(multicastPictured = 3),
        )
        assertTrue(pictured.multicastFirstFirmware)
        val revoked = RouteSelfCheck.autoProfile(
            socHit = true, avs2Decoder = null,
            runtime = RouteSelfCheck.RuntimeEvidence(multicastFailed = 2),
        )
        assertFalse(revoked.multicastFirstFirmware)
        assertTrue(revoked.multicastProvenBad)
        assertTrue(revoked.avs2NativeOnly)
    }

    @Test
    fun runtimeEvidenceMinedFromDiary() {
        val text = """
            12-28 06:00:01 Player: Live: LAN multicast; trying original multicast rtp://239.0.0.1:5000 directly first, http unicast kept as fallback
            12-28 06:00:02 Player: AVS2: system native player is showing the picture (900 ms from tune)
            12-28 06:01:01 Player: Live: LAN multicast; trying original multicast rtp://239.0.0.2:5000 directly first, http unicast kept as fallback
            12-28 06:01:05 Player: Live: original multicast failed; trying rtp2http http unicast fallback
            12-28 06:01:06 Player: Live: system native player is showing the picture (5200 ms from tune)
        """.trimIndent()
        val e = RouteSelfCheck.runtimeEvidence(text)
        assertEquals(1, e.multicastPictured)
        assertEquals(1, e.multicastFailed)
        assertEquals(2, e.nativePictured)
        assertEquals(900L, e.fastestNativeMs)
    }

    @Test
    fun autoAppliedLinesShown() {
        val lines = RouteSelfCheck.lines(
            globalNative = true, namedFallback = false, udpProxy = null,
            socHit = false, socIdentity = emptyList(),
            decoders = mapOf("AVS2" to null),
            recentEvents = emptyList(),
            runtime = RouteSelfCheck.RuntimeEvidence(nativePictured = 2, fastestNativeMs = 900),
        ).joinToString("\n")
        assertTrue(lines.contains("Auto-applied by the player"))
        assertTrue(lines.contains("multicast-first firmware: yes"))
        assertTrue(lines.contains("original rtp/udp goes to the system player first"))
        assertTrue(lines.contains("fastest 900 ms"))
    }

    @Test
    fun recentEventsFilteredAndCapped() {
        val text = (1..30).joinToString("\n") { "line $it native" } + "\nunrelated"
        val recent = RouteSelfCheck.recentRouteEvents(text)
        assertTrue(recent.size == 12)
        assertTrue(recent.last().contains("line 30"))
    }
}
