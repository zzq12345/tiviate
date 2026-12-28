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
    fun xmlEvidenceBothSpellingsAndExclusions() {
        val xml = RouteSelfCheck.xmlEvidence(
            mapOf(
                "/vendor/etc/media_codecs_mtk.xml" to """
                    <MediaCodecs>
                      <MediaCodec name="c2.mtk.avs2.decoder">
                        <Type name="video/avs2"/>
                      </MediaCodec>
                      <MediaCodec name="OMX.MTK.AVS2.Decoder" type="video/x-avs2"/>
                      <MediaCodec name="c2.mtk.avs2.encoder">
                        <Type name="video/avs2"/>
                      </MediaCodec>
                      <!-- <MediaCodec name="c2.mtk.avs2.ghost" type="video/avs2"/> -->
                      <MediaCodec name="c2.mtk.hevc.decoder">
                        <Type name="video/hevc"/>
                      </MediaCodec>
                      <MediaCodec name="c2.mtk.unified.decoder">
                        <Type name="video/avst"/>
                      </MediaCodec>
                    </MediaCodecs>
                """.trimIndent(),
                "/system/etc/media_codecs.xml" to """
                    <MediaCodec name="c2.mtk.avs2.decoder" type="video/avs2"/>
                """.trimIndent(),
            ),
        )
        assertEquals(2, xml.scannedFiles)
        assertEquals(
            listOf("c2.mtk.avs2.decoder", "OMX.MTK.AVS2.Decoder"),
            xml.avs2Components,
        )
        assertEquals(
            listOf("/vendor/etc/media_codecs_mtk.xml", "/system/etc/media_codecs.xml"),
            xml.avs2Files,
        )
        assertTrue(xml.avs2Declared)
    }

    @Test
    fun xmlDeclaredButNotRegisteredStaysNativeOnly() {
        val xml = RouteSelfCheck.XmlEvidence(
            scannedFiles = 3,
            avs2Components = listOf("c2.mtk.avs2.decoder"),
            avs2Files = listOf("/vendor/etc/media_codecs_mtk.xml"),
        )
        // Declaration alone never opens MediaCodec or the named fallback.
        val p = RouteSelfCheck.autoProfile(socHit = false, avs2Decoder = null, xml = xml)
        assertTrue(p.multicastFirstFirmware)
        assertTrue(p.avs2NativeOnly)
        assertFalse(p.namedFallbackUsable)
        assertTrue(p.reason.contains("declared") || p.reason.contains("declares"))
        assertTrue(p.reason.contains("none registered for apps"))
        val lines = RouteSelfCheck.lines(
            globalNative = true, namedFallback = true, udpProxy = null,
            socHit = false, socIdentity = emptyList(),
            decoders = mapOf("AVS2" to null),
            recentEvents = emptyList(),
            xml = xml,
        ).joinToString("\n")
        assertTrue(lines.contains("scanned 3 media_codecs*.xml"))
        assertTrue(lines.contains("XML declares AVS2: c2.mtk.avs2.decoder"))
        assertTrue(lines.contains("declared but none registered for apps"))
    }

    @Test
    fun xmlNoDeclarationAndUnreadable() {
        val none = RouteSelfCheck.lines(
            globalNative = true, namedFallback = false, udpProxy = null,
            socHit = true, socIdentity = emptyList(),
            decoders = mapOf("AVS2" to null),
            recentEvents = emptyList(),
            xml = RouteSelfCheck.XmlEvidence(scannedFiles = 2),
        ).joinToString("\n")
        assertTrue(none.contains("XML declares AVS2: no"))
        assertTrue(none.contains("AVS2 is firmware-private"))
        val unreadable = RouteSelfCheck.lines(
            globalNative = true, namedFallback = false, udpProxy = null,
            socHit = true, socIdentity = emptyList(),
            decoders = mapOf("AVS2" to "c2.amlogic.avs2.decoder"),
            recentEvents = emptyList(),
            xml = RouteSelfCheck.XmlEvidence(unreadableFiles = 1),
        ).joinToString("\n")
        assertTrue(unreadable.contains("no media_codecs*.xml readable"))
        assertTrue(unreadable.contains("registry decides"))
    }

    @Test
    fun recentEventsFilteredAndCapped() {
        val text = (1..30).joinToString("\n") { "line $it native" } + "\nunrelated"
        val recent = RouteSelfCheck.recentRouteEvents(text)
        assertTrue(recent.size == 12)
        assertTrue(recent.last().contains("line 30"))
    }

    private fun snapshot(
        component: String? = null,
        nativeOnly: Boolean = true,
        probedAt: Long = 1_000_000L,
        fingerprint: String = "fp|mt9653",
    ) = DeviceCodecProfile(
        hasAvs2Component = component != null,
        avs2ComponentName = component,
        isMtkMStarSoc = true,
        xmlDeclaredAvs2 = true,
        xmlScannedFiles = 3,
        xmlUnreadableFiles = 0,
        xmlAvs2Components = listOf("c2.mtk.avs2.decoder"),
        xmlAvs2Files = listOf("/vendor/etc/media_codecs_mtk.xml"),
        supportsTunneling = false,
        nativePlayerAvailable = true,
        multicastFirstFirmware = true,
        avs2NativeOnly = nativeOnly,
        namedFallbackUsable = component != null,
        multicastProvenBad = false,
        reason = "declared but none registered for apps (filtered/private)",
        multicastPictured = 2,
        multicastFailed = 0,
        nativePictured = 5,
        fastestNativeMs = 900,
        fingerprint = fingerprint,
        probedAt = probedAt,
    )

    @Test
    fun snapshotEncodeDecodeRoundTrip() {
        val snap = snapshot()
        assertEquals(snap, CodecProfiler.decode(CodecProfiler.encode(snap)))
        assertEquals(null, CodecProfiler.decode("version=99\n"))
        assertEquals(null, CodecProfiler.decode("garbage"))
    }

    @Test
    fun snapshotRetainedThirtyDaysThenReprobes() {
        val snap = snapshot()
        val day = 24L * 60 * 60 * 1000
        assertTrue(CodecProfiler.isFresh(snap, snap.fingerprint, snap.probedAt + 29 * day))
        assertTrue(CodecProfiler.isFresh(snap, snap.fingerprint, snap.probedAt + 30 * day))
        assertFalse(CodecProfiler.isFresh(snap, snap.fingerprint, snap.probedAt + 31 * day))
        // Firmware OTA changed identity: re-probe even inside 30 days.
        assertFalse(CodecProfiler.isFresh(snap, "fp|new-ota", snap.probedAt + day))
        // Clock set far backwards: do not trust a future snapshot.
        assertFalse(CodecProfiler.isFresh(snap, snap.fingerprint, snap.probedAt - 2 * day))
        assertEquals(7L, CodecProfiler.ageDays(snap, snap.probedAt + 7 * day))
    }

    @Test
    fun snapshotRouteNeverOpensMStarComponent() {
        // No component (hidden/private): native.
        assertEquals(Avs2Route.NATIVE_PLAYER, CodecProfiler.routeForAvs2(snapshot()))
        // Registered MStar/MTK component: still native, never MediaCodec.
        assertEquals(
            Avs2Route.NATIVE_PLAYER,
            CodecProfiler.routeForAvs2(snapshot(component = "OMX.MS.AVS2.Decoder", nativeOnly = false)),
        )
        assertEquals(
            Avs2Route.NATIVE_PLAYER,
            CodecProfiler.routeForAvs2(snapshot(component = "c2.mtk.avs2.decoder", nativeOnly = false)),
        )
        // Genuinely openable component stays Media3 hardware.
        assertEquals(
            Avs2Route.EXO_HARDWARE,
            CodecProfiler.routeForAvs2(snapshot(component = "c2.amlogic.avs2.decoder", nativeOnly = false)),
        )
    }

    @Test
    fun runtimeMergeNeverErasesProof() {
        val merged = RouteSelfCheck.mergeRuntime(
            RouteSelfCheck.RuntimeEvidence(multicastPictured = 3, nativePictured = 5, fastestNativeMs = 900),
            RouteSelfCheck.RuntimeEvidence(multicastFailed = 1, fastestNativeMs = 700),
        )
        assertEquals(3, merged.multicastPictured)
        assertEquals(1, merged.multicastFailed)
        assertEquals(5, merged.nativePictured)
        assertEquals(700L, merged.fastestNativeMs)
    }
}
