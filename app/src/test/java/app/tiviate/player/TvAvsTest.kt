package app.tiviate.player

import androidx.media3.common.C
import androidx.media3.common.DataReader
import androidx.media3.common.Format
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.TrackOutput
import androidx.media3.extractor.ts.TsPayloadReader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** TV build: AVS+/AVS2/AVS3 in MPEG-TS, recognised and handed to the box's hardware decoder. */
@RunWith(RobolectricTestRunner::class)
class TvAvsTest {

    @Test
    fun streamTypesNameTheirCodec() {
        assertEquals(TvAvs.Kind.AVS_PLUS, TvAvs.kindForStreamType(0x42))
        assertEquals(TvAvs.Kind.AVS2, TvAvs.kindForStreamType(0xD2))
        assertEquals(TvAvs.Kind.AVS3, TvAvs.kindForStreamType(0xD4))
        assertEquals(null, TvAvs.kindForStreamType(0x1B))
    }

    @Test
    fun csdCarriesSequenceHeaderPlusExtensionsOnly() {
        fun unit(code: Int, payload: Int) = byteArrayOf(0, 0, 1, code.toByte(), payload.toByte())
        val data = unit(0xB0, 0x11) + unit(0xB5, 0x22) + unit(0xB5, 0x33) +
            unit(0xB2, 0x44) + unit(0xB3, 0x55)
        // Sequence header + following 0xB5 extensions; user data and the
        // intra picture stay out. 0xB5 is an extension, 0xB6 an inter
        // picture: neither is a keyframe start code.
        assertTrue(AvsStartCodes.csdBytes(data)!!.contentEquals(data.copyOfRange(0, 15)))
        assertEquals(0xB5, AvsStartCodes.EXTENSION)
        assertEquals(0xB6, AvsStartCodes.INTER_PICTURE)
    }

    @Test
    fun registrationDescriptorNamesPrivateAvs() {
        fun reg(id: String) = byteArrayOf(0x05, 4) + id.toByteArray(Charsets.US_ASCII)
        // Private data (0x06) named only by the registration descriptor.
        assertEquals(TvAvs.Kind.AVS_PLUS, TvAvs.kindForPmt(0x06, reg("AVSV")))
        assertEquals(TvAvs.Kind.AVS_PLUS, TvAvs.kindForPmt(0x06, reg("CAVS")))
        assertEquals(TvAvs.Kind.AVS2, TvAvs.kindForPmt(0x06, reg("AVS2")))
        assertEquals(TvAvs.Kind.AVS3, TvAvs.kindForPmt(0x86, reg("avs3")))
        // A standard AVS stream_type wins over the generic AVSV identifier.
        assertEquals(TvAvs.Kind.AVS2, TvAvs.kindForPmt(0xD2, reg("AVSV")))
        assertEquals(TvAvs.Kind.AVS3, TvAvs.kindForPmt(0xD4, reg("AVSV")))
        // Other registrations and truncated descriptors name nothing.
        assertEquals(null, TvAvs.kindForPmt(0x06, reg("AC-3")))
        assertEquals(null, TvAvs.kindForPmt(0x06, byteArrayOf(0x05, 4, 0x41)))
        assertEquals(null, TvAvs.kindForPmt(0x06, null))
        // Descriptor after another descriptor is still found.
        val after = byteArrayOf(0x0A, 4, 0x63, 0x68, 0x69, 0x00) + reg("AVS2")
        assertEquals(TvAvs.Kind.AVS2, TvAvs.kindForPmt(0x06, after))
    }

    @Test
    fun formatLabelNamesTheKindUnderAUnifiedMime() {
        // One unified video/avs hardware decoder: the label says which kind it is.
        assertEquals(TvAvs.Kind.AVS2, TvAvs.kindForFormat("AVS2", "video/avs"))
        assertEquals(TvAvs.Kind.AVS3, TvAvs.kindForFormat("AVS3 HDR Vivid", "video/avs"))
        assertEquals(TvAvs.Kind.AVS_PLUS, TvAvs.kindForFormat("AVS+", "video/avs"))
        assertEquals(TvAvs.Kind.AVS2, TvAvs.kindForFormat(null, "video/avs2"))
        assertEquals(TvAvs.Kind.AVS_PLUS, TvAvs.kindForFormat(null, "video/cavs"))
        assertEquals(null, TvAvs.kindForFormat(null, "video/avc"))
        assertEquals(null, TvAvs.kindForFormat("H.264", "video/avc"))
    }

    @Test
    fun forcedSoftwareRelabelsCanonical() {
        try {
            assertTrue(TvAvs.forceSoftware(TvAvs.Kind.AVS_PLUS))
            assertTrue(!TvAvs.forceSoftware(TvAvs.Kind.AVS_PLUS)) // already forced: no second rebuild
            assertTrue(TvAvs.isSoftwareForced(TvAvs.Kind.AVS_PLUS))
            assertEquals("video/avs", TvAvs.mimeFor(TvAvs.Kind.AVS_PLUS))
            // AVS2/AVS3 software decoding is cancelled: hardware-only, never forced.
            assertTrue(!TvAvs.forceSoftware(TvAvs.Kind.AVS2))
            assertTrue(!TvAvs.forceSoftware(TvAvs.Kind.AVS3))
            assertTrue(!TvAvs.isSoftwareForced(TvAvs.Kind.AVS2))
        } finally {
            TvAvs.clearSoftwareForced()
        }
        assertTrue(!TvAvs.anySoftwareForced())
    }

    @Test
    fun canonicalMimesNameTheSoftwareFallback() {
        // Canonical labels: AVS+ so the bundled FFmpeg cavs decoder can take it;
        // AVS2/AVS3 are hardware-only but keep their canonical label when the
        // box registered no decoder, instead of the picture being dropped.
        assertEquals("video/avs", TvAvs.Kind.AVS_PLUS.canonicalMime)
        assertEquals("video/avs2", TvAvs.Kind.AVS2.canonicalMime)
        assertEquals("video/avs3", TvAvs.Kind.AVS3.canonicalMime)
        assertEquals(TvAvs.Kind.AVS_PLUS.canonicalMime, TvAvs.mimeFor(TvAvs.Kind.AVS_PLUS))
    }

    @Test
    fun sequenceHeaderGivesThePictureSize() {
        val seq = AvsStartCodes.sequenceHeader(sequenceHeader(width = 1920, height = 1080, frameRateCode = 6))
        assertEquals(1920, seq?.width)
        assertEquals(1080, seq?.height)
        assertEquals(50f, seq?.frameRate)
    }

    @Test
    fun avs2Main10SequenceHeaderParsesWithItsOwnLayout() {
        // The owner's real AVS2-P2 Main10 sample head: profile 0x22, level
        // 0x66, 3840x2160p50, 10-bit. Parsed with the AVS+ layout this gave
        // width 10307 / height 0 / 29.97 fps and the picture stayed black.
        val head = byteArrayOf(
            0, 0, 1, 0xB0.toByte(), 0x22, 0x66, 0x8F.toByte(), 0x00,
            0x21, 0xC1.toByte(), 0x48, 0x59,
        )
        val seq = AvsStartCodes.sequenceHeader(head, TvAvs.Kind.AVS2)
        assertEquals(0x22, seq?.profile)
        assertEquals(3840, seq?.width)
        assertEquals(2160, seq?.height)
        assertEquals(50f, seq?.frameRate)
        assertEquals(2, seq?.samplePrecision) // 10-bit
        assertTrue(seq?.progressive == true)
        // The synthetic AVS2/AVS3 layouts round-trip too.
        val avs2 = AvsStartCodes.sequenceHeader(
            sequenceHeader(1920, 1080, 6, kind = TvAvs.Kind.AVS2), TvAvs.Kind.AVS2,
        )
        assertEquals(1920, avs2?.width)
        assertEquals(1080, avs2?.height)
        assertEquals(50f, avs2?.frameRate)
        val avs3 = AvsStartCodes.sequenceHeader(
            sequenceHeader(3840, 2160, 8, kind = TvAvs.Kind.AVS3), TvAvs.Kind.AVS3,
        )
        assertEquals(3840, avs3?.width)
        assertEquals(2160, avs3?.height)
        assertEquals(60f, avs3?.frameRate)
    }

    @Test
    fun avs2VideoDescriptorNamesPrivateAvs2() {
        // The owner's 3840x2160p50 sample PMT descriptor, verbatim:
        // tag 0x40, length 5, Main10 profile 0x22, level 0x66, frame-rate
        // code 6 (50 fps), 4:2:0, 10-bit. On a private stream_type it names
        // AVS2; on a known video stream_type tag 0x40 stays DVB's
        // network_name_descriptor and names nothing.
        val descriptor = byteArrayOf(0x40, 5, 0x22, 0x66, 0x00, 0x31, 0x5F)
        assertEquals(TvAvs.Kind.AVS2, TvAvs.kindForPmt(0x06, descriptor))
        assertEquals(TvAvs.Kind.AVS2, TvAvs.kindForPmt(0x86, descriptor))
        assertEquals(null, TvAvs.kindForPmt(0x1B, descriptor))
        // A five-character network name does not validate as AVS2.
        val networkName = byteArrayOf(0x40, 5) + "CCTV1".toByteArray(Charsets.US_ASCII)
        assertEquals(null, TvAvs.kindForPmt(0x06, networkName))
        // Truncated descriptor names nothing.
        assertEquals(null, TvAvs.kindForPmt(0x06, descriptor.copyOf(5)))
    }

    @Test
    fun cbrFillerExtensionNeverReachesTheDecoder() {
        // Broadcast AVS2 CBR padding: reserved extension filled with
        // 0xFF/0x01 (232 of 396 pictures in the owner's sample, up to
        // 84 KB each). It is stripped from the AU and from csd-0; a real
        // extension beside it is kept.
        val filler = byteArrayOf(0, 0, 1, 0xB5.toByte()) +
            ByteArray(4) { 0xFF.toByte() } + ByteArray(4096) { 1 }
        val display = byteArrayOf(0, 0, 1, 0xB5.toByte(), 0x22, 0x84.toByte(), 0x87.toByte())
        val seq = sequenceHeader(3840, 2160, 6, kind = TvAvs.Kind.AVS2)
        val csd = AvsStartCodes.csdBytes(seq + filler + display + picture(intra = true))
        assertTrue(csd!!.contentEquals(seq + display))
        assertTrue(
            AvsStartCodes.stripFillerExtensions(picture(intra = false) + filler)
                .contentEquals(picture(intra = false)),
        )
        // No filler: the same array comes back, no copy on the hot path.
        val plain = picture(intra = false) + display
        assertTrue(AvsStartCodes.stripFillerExtensions(plain) === plain)

        val output = Output()
        val reader = AvsElementaryReader(TvAvs.Kind.AVS2, "video/avs2")
        reader.createTracks(output, TsPayloadReader.TrackIdGenerator(1, 1))
        fun packet(timeUs: Long, data: ByteArray) {
            reader.packetStarted(timeUs, 0)
            reader.consume(ParsableByteArray(data))
            reader.packetFinished()
        }
        packet(0, seq + display + picture(intra = true))
        packet(20_000, picture(intra = false) + filler)
        reader.endOfInputReached()
        assertEquals(2, output.samples.size)
        assertTrue(output.sampleBytes[1].contentEquals(picture(intra = false)))
        // csd-0 is the sequence header plus the display extension only.
        assertTrue(output.formats.single().initializationData.single().contentEquals(seq + display))
    }

    @Test
    fun truncatedRegistrationDescriptorIsNotTrusted() {
        // Declared length runs past the descriptor block: the "AVS2" bytes
        // after it are not a descriptor and must not relabel the track.
        val truncated = byteArrayOf(0x05, 10) + "AVS2".toByteArray()
        assertEquals(null, TvAvs.kindForDescriptors(truncated))
        val valid = byteArrayOf(0x05, 4) + "AVS2".toByteArray()
        assertEquals(TvAvs.Kind.AVS2, TvAvs.kindForDescriptors(valid))
    }

    @Test
    fun softwareDecoderReuseNeedsTheSamePictureSize() {
        fun format(width: Int, height: Int) = Format.Builder()
            .setSampleMimeType("video/avs").setWidth(width).setHeight(height).build()
        // Same size: reuse. HD -> SD (720x576) or back: the patched cavs
        // decoder refuses a size change, so the decoder must be recreated.
        assertTrue(canReuseAvsSoftDecoder(format(720, 576), format(720, 576)))
        assertEquals(false, canReuseAvsSoftDecoder(format(1920, 1080), format(720, 576)))
        assertEquals(false, canReuseAvsSoftDecoder(format(720, 576), format(1920, 1080)))
    }

    @Test
    fun picturesWaitForASequenceHeaderAndAKeyframe() {
        val output = Output()
        val reader = AvsElementaryReader(TvAvs.Kind.AVS2, "video/avs2")
        reader.createTracks(output, TsPayloadReader.TrackIdGenerator(1, 1))

        fun packet(timeUs: Long, data: ByteArray) {
            reader.packetStarted(timeUs, 0)
            reader.consume(ParsableByteArray(data))
            reader.packetFinished()
        }

        packet(0, picture(intra = false)) // no sequence header yet, and not a keyframe
        assertTrue(output.formats.isEmpty())
        assertTrue(output.samples.isEmpty())

        packet(40_000, sequenceHeader(1920, 1080, 6, kind = TvAvs.Kind.AVS2) + picture(intra = true))
        assertEquals(listOf("video/avs2"), output.formats.map { it.sampleMimeType })
        assertEquals(1920, output.formats.single().width)
        // csd-0 carries the sequence header for vendor decoders that ignore it in-band.
        assertTrue(output.formats.single().initializationData.single().isNotEmpty())

        packet(80_000, picture(intra = false)) // next PTS flushes the keyframe
        assertEquals(1, output.samples.size)
        assertEquals(40_000L, output.samples.single().first)
        assertTrue(output.samples.single().second and C.BUFFER_FLAG_KEY_FRAME != 0)

        reader.endOfInputReached()
        assertEquals(2, output.samples.size)
        assertEquals(0, output.samples.last().second and C.BUFFER_FLAG_KEY_FRAME)
    }

    @Test
    fun aSequenceHeaderInItsOwnPacketRidesWithTheKeyframe() {
        val output = Output()
        val reader = AvsElementaryReader(TvAvs.Kind.AVS3, "video/avs3")
        reader.createTracks(output, TsPayloadReader.TrackIdGenerator(1, 1))

        fun packet(timeUs: Long, data: ByteArray) {
            reader.packetStarted(timeUs, 0)
            reader.consume(ParsableByteArray(data))
            reader.packetFinished()
        }

        packet(0, sequenceHeader(1280, 720, 5, kind = TvAvs.Kind.AVS3))
        packet(33_333, picture(intra = true))
        reader.endOfInputReached()
        assertEquals(1, output.samples.size)
        assertTrue(AvsStartCodes.has(output.sampleBytes.single(), AvsStartCodes.SEQUENCE_HEADER))
        assertTrue(AvsStartCodes.has(output.sampleBytes.single(), AvsStartCodes.INTRA_PICTURE))
    }

    @Test
    fun hdrVividExtensionInItsOwnPacketRidesWithThePicture() {
        val output = Output()
        val reader = AvsElementaryReader(TvAvs.Kind.AVS3, "video/avs3")
        reader.createTracks(output, TsPayloadReader.TrackIdGenerator(1, 1))
        fun packet(timeUs: Long, data: ByteArray) {
            reader.packetStarted(timeUs, 0)
            reader.consume(ParsableByteArray(data))
            reader.packetFinished()
        }
        packet(0, sequenceHeader(3840, 2160, 6, kind = TvAvs.Kind.AVS3))
        // hdr_dynamic_metadata_extension alone in a PES packet: kept, not dropped.
        packet(20_000, byteArrayOf(0, 0, 1, 0xB5.toByte(), 0x55, 0x26, 0x00, 0x04, 0x00, 0x05, 0x01))
        packet(40_000, picture(intra = true))
        reader.endOfInputReached()
        assertEquals(1, output.samples.size)
        assertTrue(AvsStartCodes.has(output.sampleBytes.single(), AvsStartCodes.EXTENSION))
        assertEquals("AVS3 HDR Vivid", output.formats.last().label)
        assertEquals(androidx.media3.common.C.COLOR_TRANSFER_ST2084, output.formats.last().colorInfo?.colorTransfer)
    }

    @Test
    fun unifiedAvsDecoderStillServesAvs2() {
        // A chip that decodes AVS2 but registers one unified decoder as video/avs only:
        // labelling the track video/avs2 left it decoderless in native-hardware mode.
        val hardware = listOf("OMX.vendor.avs2.decoder" to listOf("video/avs"))
        assertEquals("video/avs", TvAvs.chooseMime(TvAvs.Kind.AVS2, hardware))
        val generic = listOf("OMX.vendor.avs.decoder" to listOf("video/avs"))
        assertEquals("video/avs", TvAvs.chooseMime(TvAvs.Kind.AVS2, generic))
        val exact = listOf("OMX.vendor.avs2.decoder" to listOf("video/avs2"))
        assertEquals("video/avs2", TvAvs.chooseMime(TvAvs.Kind.AVS2, exact))
        assertEquals(null, TvAvs.chooseMime(TvAvs.Kind.AVS2, emptyList()))
    }

    @Test
    fun tclAvs2ComponentUnderAliasTypeStillServesAvs2() {
        // TCL/MStar: the native player decodes AVS2 (RTP multicast), but no
        // AVS MIME type is registered for third-party apps -- the component
        // name says avs2 and its registered type is an AVC/HEVC alias. The
        // HTTP TS track must be labelled with that alias and routed to that
        // component, not dropped as decoderless.
        val named = listOf("OMX.MSTAR.VIDEO.DECODER.AVS2" to listOf("video/avc", "video/hevc"))
        assertEquals("video/hevc" to "OMX.MSTAR.VIDEO.DECODER.AVS2", TvAvs.chooseDecoder(TvAvs.Kind.AVS2, named))
        val spelled = listOf("c2.mtk.avs-2.decoder" to listOf("video/x-avs-2"))
        assertEquals("video/x-avs-2", TvAvs.chooseMime(TvAvs.Kind.AVS2, spelled))
        // No AVS component exposed at all: on a television the vendor's
        // unified video decoder is tried under its HEVC type; off a
        // television (a phone) nothing is invented.
        val generic = listOf(
            "OMX.MStar.Video.Decoder" to listOf("video/avc", "video/hevc", "video/mpeg2"),
            "OMX.google.h264.decoder" to listOf("video/avc"),
        )
        assertEquals(null, TvAvs.chooseMime(TvAvs.Kind.AVS2, generic))
        assertEquals(
            "video/hevc" to "OMX.MStar.Video.Decoder",
            TvAvs.chooseDecoder(TvAvs.Kind.AVS2, generic, allowGenericVendor = true),
        )
        // An exact AVS registration still wins over the generic fallback.
        val exact = generic + ("OMX.vendor.avs2.decoder" to listOf("video/avs2"))
        assertEquals(
            "video/avs2" to "OMX.vendor.avs2.decoder",
            TvAvs.chooseDecoder(TvAvs.Kind.AVS2, exact, allowGenericVendor = true),
        )
    }

    @Test
    fun tcl4kAvs2PicksThe4kComponentAndTunnels() {
        // TCL 75V2: DIYP's native path decodes AVS2 3840x2160, Xivimate
        // showed nothing. The generic route must engage for MStar's actual
        // component spelling (OMX.MS.*, no "mstar" in the name), must pick
        // the 4K-capable instance over the 1080-capped one listed first,
        // and only a 4K AVS picture may tunnel (1080 AVS never does).
        val generic = listOf(
            "OMX.MS.HEVC.Decoder" to listOf("video/avc", "video/hevc"),
            "OMX.MS.VIDEO.Decoder" to listOf("video/avc", "video/hevc", "video/mpeg2"),
        )
        val sizes = mapOf(
            "OMX.MS.HEVC.Decoder" to (1920 to 1080),
            "OMX.MS.VIDEO.Decoder" to (3840 to 2160),
        )
        assertEquals(
            "video/hevc" to "OMX.MS.VIDEO.Decoder",
            TvAvs.chooseDecoder(TvAvs.Kind.AVS2, generic, allowGenericVendor = true, maxSizes = sizes),
        )
        // Same for an exact AVS registration with a secure instance first.
        val exact = listOf(
            "OMX.vendor.avs2.decoder.secure" to listOf("video/avs2"),
            "OMX.vendor.avs2.decoder" to listOf("video/avs2"),
        )
        assertEquals(
            "video/avs2" to "OMX.vendor.avs2.decoder",
            TvAvs.chooseDecoder(TvAvs.Kind.AVS2, exact),
        )
        // Tunneling by real declared capability, not picture size: only a
        // component in the firmware's tunneled list may tunnel.
        val tunneled = setOf("OMX.amlogic.avs2.decoder.tunnel", "OMX.MS.AVS2.Decoder")
        assertTrue(TvAvs.avsTunnelingSupported("OMX.amlogic.avs2.decoder.tunnel", tunneled))
        // Plain registered decoder (TCL OMX.MS.AVS2.Decoder video/avs2, no
        // tunneled variant): never tunnelled, even if listed; plain route.
        assertEquals(false, TvAvs.avsTunnelingSupported("OMX.MS.AVS2.Decoder", tunneled))
        assertEquals(false, TvAvs.avsTunnelingSupported("c2.ms.avs2.decoder", tunneled + "c2.ms.avs2.decoder"))
        // No tunneled component declared at all: nobody tunnels, any size.
        assertEquals(false, TvAvs.avsTunnelingSupported("OMX.amlogic.avs2.decoder", emptySet()))
        assertEquals(false, TvAvs.avsTunnelingSupported(null, tunneled))
        // Selector order: probed OMX.MS.AVS2.Decoder first for video/avs2.
        assertEquals(
            listOf("OMX.MS.AVS2.Decoder", "OMX.other.decoder"),
            TvAvs.probedFirst(listOf("OMX.other.decoder", "OMX.MS.AVS2.Decoder"), { it }, "OMX.MS.AVS2.Decoder"),
        )
        assertTrue(TvAvs.isMStarDecoder("OMX.MS.AVS2.Decoder"))
        assertEquals(false, TvAvs.isMStarDecoder("OMX.amlogic.avs2.decoder"))
        assertEquals(false, TvAvs.isMStarDecoder(null))
        // MediaTek TV line (MStar absorbed): MT9653-class firmware names its
        // components c2.mtk.* / OMX.MTK.* instead of OMX.MS.*.
        assertTrue(TvAvs.isMStarDecoder("c2.mtk.avs2.decoder"))
        assertTrue(TvAvs.isMStarDecoder("OMX.MTK.AVS2.Decoder"))
        assertTrue(TvAvs.isMStarDecoder("c2.mediatek.avc.decoder"))
        // SoC identity: MT9653 (鹏7 2025) often registers no AVS2 component
        // for apps, so the gate must also open from Build fields alone.
        assertTrue(TvAvs.isMtkMStarSoc("mt9653", "device", "mt5879", "product"))
        assertTrue(TvAvs.isMtkMStarSoc("MT9679", null, null, null))
        assertTrue(TvAvs.isMtkMStarSoc(null, null, "mt5895", null))
        assertEquals(false, TvAvs.isMtkMStarSoc("amlogic", "n1", "s905", "n1"))
        assertEquals(false, TvAvs.isMtkMStarSoc(null, null, null, null))
        // Export firmware (TCL C3Q): Build fields generic, real platform
        // only in ro.board.platform=mt5879 — properties must still hit.
        assertTrue(
            TvAvs.isMtkMStarSoc(
                "generic", "c3q", "generic", "c3q",
                listOf("mt5879", null, ""),
            ),
        )
        assertEquals(
            false,
            TvAvs.isMtkMStarSoc("amlogic", "n1", "s905", "n1", listOf("s905x", null)),
        )
        // MStar AVS2 only: system player before MediaCodec (HAL crashes
        // mediaserver in configure/start). Amlogic and other kinds unchanged.
        assertTrue(TvAvs.mStarAvs2NativeOnly(TvAvs.Kind.AVS2, "OMX.MS.AVS2.Decoder"))
        assertTrue(TvAvs.mStarAvs2NativeOnly(TvAvs.Kind.AVS2, "OMX.MS.HEVC.Decoder"))
        assertEquals(false, TvAvs.mStarAvs2NativeOnly(TvAvs.Kind.AVS2, "OMX.amlogic.avs2.decoder"))
        assertEquals(false, TvAvs.mStarAvs2NativeOnly(TvAvs.Kind.AVS3, "OMX.MS.AVS2.Decoder"))
        assertEquals(false, TvAvs.mStarAvs2NativeOnly(TvAvs.Kind.AVS_PLUS, "OMX.MS.AVS.Decoder"))
        assertEquals(false, TvAvs.mStarAvs2NativeOnly(null, "OMX.MS.AVS2.Decoder"))
        // Same declared 4K size: the instance whose capabilities cover
        // 4K50/60 10-bit beats the 4K30 one listed first.
        val rates = listOf(
            "OMX.vendor.avs2.decoder.4k30" to listOf("video/avs2"),
            "OMX.vendor.avs2.decoder.4k60" to listOf("video/avs2"),
        )
        val rateSizes = rates.associate { it.first to (3840 to 2160) }
        assertEquals(
            "video/avs2" to "OMX.vendor.avs2.decoder.4k60",
            TvAvs.chooseDecoder(
                TvAvs.Kind.AVS2, rates, maxSizes = rateSizes,
                capabilityScores = mapOf(
                    "OMX.vendor.avs2.decoder.4k30" to 40,
                    "OMX.vendor.avs2.decoder.4k60" to 95,
                ),
            ),
        )
    }

    @Test
    fun vendorAvsDecoderIsChipDecoderOnAndroid9() {
        // E900V22C (S905L3A, Android 9): the Amlogic AVS components are the
        // chip decoders even when hardwareAccelerated misses them; Google /
        // FFmpeg software components are not.
        assertTrue(TvAvs.isVendorDecoder("OMX.amlogic.avs.decoder"))
        assertTrue(TvAvs.isVendorDecoder("OMX.amlogic.avs2.decoder"))
        assertTrue(TvAvs.isVendorDecoder("c2.amlogic.avs2.decoder.hw"))
        assertEquals(false, TvAvs.isVendorDecoder("OMX.google.h264.decoder"))
        assertEquals(false, TvAvs.isVendorDecoder("c2.android.avc.decoder"))
        assertEquals(false, TvAvs.isVendorDecoder("OMX.ffmpeg.avs.decoder"))
    }

    @Test
    fun picturesPackedAndSplitAcrossPesAreReassembled() {
        val output = Output()
        val reader = AvsElementaryReader(TvAvs.Kind.AVS2, "video/avs2")
        reader.createTracks(output, TsPayloadReader.TrackIdGenerator(1, 1))
        fun packet(timeUs: Long, data: ByteArray) {
            reader.packetStarted(timeUs, 0)
            reader.consume(ParsableByteArray(data))
            reader.packetFinished()
        }
        // Two pictures in one PES: split, second PTS interpolated at 50 fps.
        packet(0, sequenceHeader(1920, 1080, 6, kind = TvAvs.Kind.AVS2) + picture(intra = true) + picture(intra = false))
        assertEquals(1, output.samples.size)
        // One picture split over two PES packets with the same PTS: joined, not flushed half.
        packet(40_000, picture(intra = false))
        packet(40_000, byteArrayOf(0x44, 0x55))
        assertEquals(2, output.samples.size)
        assertEquals(20_000L, output.samples[1].first)
        reader.endOfInputReached()
        assertEquals(3, output.samples.size)
        assertEquals(40_000L, output.samples[2].first)
        assertTrue(output.sampleBytes[2].takeLast(2).toByteArray().contentEquals(byteArrayOf(0x44, 0x55)))
    }

    @Test
    fun keyframeWithoutSequenceHeaderGetsTheLatestOne() {
        val output = Output()
        val reader = AvsElementaryReader(TvAvs.Kind.AVS2, "video/avs2")
        reader.createTracks(output, TsPayloadReader.TrackIdGenerator(1, 1))
        fun packet(timeUs: Long, data: ByteArray) {
            reader.packetStarted(timeUs, 0)
            reader.consume(ParsableByteArray(data))
            reader.packetFinished()
        }
        // Sequence header rides with a dropped inter picture; the keyframe arrives bare.
        packet(0, sequenceHeader(1920, 1080, 6, kind = TvAvs.Kind.AVS2) + picture(intra = false))
        packet(40_000, picture(intra = true))
        reader.endOfInputReached()
        assertEquals(1, output.samples.size)
        assertTrue(AvsStartCodes.has(output.sampleBytes.single(), AvsStartCodes.SEQUENCE_HEADER))
    }

    @Test
    fun interlacedFieldPairStaysInOneAccessUnit() {
        // AVS+ CAVS broadcast is 1080i: one frame is two field pictures in one PES under
        // one PTS. Splitting them fed the box decoder lone fields and came out green.
        val output = Output()
        val reader = AvsElementaryReader(TvAvs.Kind.AVS_PLUS, "video/avs")
        reader.createTracks(output, TsPayloadReader.TrackIdGenerator(1, 1))
        fun packet(timeUs: Long, data: ByteArray) {
            reader.packetStarted(timeUs, 0)
            reader.consume(ParsableByteArray(data))
            reader.packetFinished()
        }
        packet(0, sequenceHeader(1920, 1080, 3, progressive = false) +
            picture(intra = true) + picture(intra = true))
        packet(40_000, picture(intra = false) + picture(intra = false))
        reader.endOfInputReached()
        assertEquals(2, output.samples.size)
        assertEquals(listOf(0L, 40_000L), output.samples.map { it.first })
        // Both field picture headers ride in the first AU.
        assertEquals(2, AvsStartCodes.scan(output.sampleBytes[0])
            .count { it.second == AvsStartCodes.INTRA_PICTURE })
        assertTrue(output.samples[0].second and C.BUFFER_FLAG_KEY_FRAME != 0)
    }

    @Test
    fun extensionAfterPictureStaysWithThatPicture() {
        // Units must not be reordered: an extension/user-data unit after picture data used
        // to be moved to the head of the next AU, so the AU no longer started with a
        // picture start code and the vendor decoder answered green.
        val output = Output()
        val reader = AvsElementaryReader(TvAvs.Kind.AVS_PLUS, "video/avs")
        reader.createTracks(output, TsPayloadReader.TrackIdGenerator(1, 1))
        fun packet(timeUs: Long, data: ByteArray) {
            reader.packetStarted(timeUs, 0)
            reader.consume(ParsableByteArray(data))
            reader.packetFinished()
        }
        val extension = byteArrayOf(0, 0, 1, 0xB5.toByte(), 0x21, 0x22)
        packet(0, sequenceHeader(1920, 1080, 3) + picture(intra = true) + extension)
        packet(40_000, picture(intra = false))
        reader.endOfInputReached()
        assertEquals(2, output.samples.size)
        assertTrue(AvsStartCodes.has(output.sampleBytes[0], AvsStartCodes.EXTENSION))
        assertTrue(!AvsStartCodes.has(output.sampleBytes[1], AvsStartCodes.EXTENSION))
        // The second AU starts with its picture start code, nothing before it.
        assertEquals(AvsStartCodes.INTER_PICTURE, AvsStartCodes.scan(output.sampleBytes[1]).first().second)
        assertEquals(0, AvsStartCodes.scan(output.sampleBytes[1]).first().first)
    }

    @Test
    fun sequenceStuffingVariationDoesNotReemitFormat() {
        // The sequence unit runs to the next start code and can carry varying stuffing
        // per GOP; that must not re-emit the format and restart the decoder (green flash).
        val output = Output()
        val reader = AvsElementaryReader(TvAvs.Kind.AVS_PLUS, "video/avs")
        reader.createTracks(output, TsPayloadReader.TrackIdGenerator(1, 1))
        fun packet(timeUs: Long, data: ByteArray) {
            reader.packetStarted(timeUs, 0)
            reader.consume(ParsableByteArray(data))
            reader.packetFinished()
        }
        val seq = sequenceHeader(1920, 1080, 3)
        packet(0, seq + picture(intra = true))
        packet(40_000, seq + byteArrayOf(0x80.toByte(), 0, 0) + picture(intra = true))
        packet(80_000, seq + byteArrayOf(0x80.toByte(), 0x80.toByte(), 0, 0, 0) + picture(intra = true))
        reader.endOfInputReached()
        assertEquals(1, output.formats.size)
        assertEquals(3, output.samples.size)
        // Keyframes still carry a sequence header (prepended when it rode with the prior AU).
        assertTrue(output.sampleBytes.all { AvsStartCodes.has(it, AvsStartCodes.SEQUENCE_HEADER) })
    }

    companion object {
        /** 00 00 01 B0, then the kind's own head layout (see AvsStartCodes.sequenceHeader). */
        internal fun sequenceHeader(
            width: Int,
            height: Int,
            frameRateCode: Int,
            progressive: Boolean = true,
            kind: TvAvs.Kind = TvAvs.Kind.AVS_PLUS,
        ): ByteArray {
            val bits = StringBuilder()
            fun put(value: Int, count: Int) {
                for (i in count - 1 downTo 0) bits.append(if (value shr i and 1 != 0) '1' else '0')
            }
            val profile = if (kind == TvAvs.Kind.AVS_PLUS) 0x20 else 0x22
            put(profile, 8) // profile
            put(0x10, 8) // level
            put(if (progressive) 1 else 0, 1) // progressive_sequence
            if (kind != TvAvs.Kind.AVS_PLUS) put(0, 1) // field_coded_sequence
            if (kind == TvAvs.Kind.AVS3) put(0, 3) // library_picture_enable + reserved
            put(width, 14)
            if (kind == TvAvs.Kind.AVS3) put(0, 1) // reserved
            put(height, 14)
            put(1, 2) // chroma_format
            put(if (kind == TvAvs.Kind.AVS_PLUS) 1 else 2, 3) // sample_precision
            if (kind != TvAvs.Kind.AVS_PLUS) put(2, 3) // encoding_precision (profile 0x22)
            if (kind == TvAvs.Kind.AVS3) put(0, 1) // reserved
            put(1, 4) // aspect_ratio
            put(frameRateCode, 4)
            while (bits.length % 8 != 0) bits.append('0')
            val body = bits.chunked(8).map { it.toInt(2).toByte() }.toByteArray()
            return byteArrayOf(0, 0, 1, 0xB0.toByte()) + body
        }

        fun picture(intra: Boolean): ByteArray =
            byteArrayOf(0, 0, 1, if (intra) 0xB3.toByte() else 0xB6.toByte(), 0x11, 0x22, 0x33)
    }

    private class Output : ExtractorOutput {
        val formats = mutableListOf<Format>()
        val samples = mutableListOf<Pair<Long, Int>>()
        val sampleBytes = mutableListOf<ByteArray>()
        override fun track(id: Int, type: Int): TrackOutput = object : TrackOutput {
            override fun format(format: Format) { formats += format }
            override fun sampleData(input: DataReader, length: Int, allowEndOfInput: Boolean, sampleDataPart: Int): Int =
                input.read(ByteArray(length), 0, length)
            override fun sampleData(data: ParsableByteArray, length: Int, sampleDataPart: Int) {
                val bytes = ByteArray(length)
                data.readBytes(bytes, 0, length)
                sampleBytes += bytes
            }
            override fun sampleMetadata(timeUs: Long, flags: Int, size: Int, offset: Int, cryptoData: TrackOutput.CryptoData?) {
                samples += timeUs to flags
            }
        }
        override fun endTracks() {}
        override fun seekMap(seekMap: SeekMap) {}
    }
}
