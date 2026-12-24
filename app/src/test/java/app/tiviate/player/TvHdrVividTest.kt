package app.tiviate.player

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** TV build: HDR Vivid (CUVA) metadata recognised in HEVC SEI, AVS extension data and the PMT. */
@RunWith(RobolectricTestRunner::class)
class TvHdrVividTest {

    private val vividT35 = byteArrayOf(0x26, 0x00, 0x04, 0x00, 0x05, 0x01, 0x02, 0x03)

    @Test
    fun hevcSeiCarryingCuvaMetadataIsVivid() {
        // Prefix SEI NAL (type 39): payload type 4, payload = CUVA T.35 signature + metadata.
        val sei = byteArrayOf(0, 0, 1, (39 shl 1).toByte(), 1, 4, vividT35.size.toByte()) + vividT35 +
            byteArrayOf(0x80.toByte())
        assertTrue(TvHdrVivid.inHevc(sei))
        // HDR10+ SEI (US country, Samsung provider) is not Vivid.
        val hdr10plus = byteArrayOf(0, 0, 1, (39 shl 1).toByte(), 1, 4, 8, 0xB5.toByte(), 0x00, 0x3C, 0x00, 0x01, 0x04, 0x01, 0x02, 0x80.toByte())
        assertFalse(TvHdrVivid.inHevc(hdr10plus))
        // A VCL NAL whose slice data happens to hold the bytes is not SEI.
        val slice = byteArrayOf(0, 0, 1, (1 shl 1).toByte(), 1) + vividT35
        assertFalse(TvHdrVivid.inHevc(slice))
    }

    @Test
    fun avsExtensionCarryingCuvaMetadataIsVivid() {
        val extension = byteArrayOf(0, 0, 1, 0xB5.toByte(), 0x55) + vividT35
        assertTrue(TvHdrVivid.inAvs(extension))
        // Another extension (id/type not 5/5) with the same bytes is not the Vivid extension.
        val other = byteArrayOf(0, 0, 1, 0xB5.toByte(), 0x22) + vividT35
        assertFalse(TvHdrVivid.inAvs(other))
    }

    @Test
    fun pmtRegistrationCuvvDeclaresVivid() {
        val descriptors = byteArrayOf(0x05, 0x04) + "cuvv".toByteArray(Charsets.US_ASCII) +
            byteArrayOf(0x0A, 0x04) + "eng".toByteArray(Charsets.US_ASCII) + byteArrayOf(0)
        assertTrue(TvHdrVivid.inTsDescriptors(descriptors))
        assertFalse(TvHdrVivid.inTsDescriptors(byteArrayOf(0x05, 0x04) + "GA94".toByteArray(Charsets.US_ASCII)))
        assertFalse(TvHdrVivid.inTsDescriptors(null))
    }

    @Test
    fun vividFormatLabelsAndColour() {
        TvHdr.clearDetected()
        val vivid = Format.Builder().setSampleMimeType("video/avs3").setLabel("AVS3 HDR Vivid")
            .setColorInfo(TvHdrVivid.vividColorInfo).build()
        assertEquals("HDR Vivid", TvHdrVivid.hdrLabel(vivid))
        assertEquals(C.COLOR_SPACE_BT2020, vivid.colorInfo?.colorSpace)
        assertEquals(C.COLOR_TRANSFER_ST2084, vivid.colorInfo?.colorTransfer)
        val sdr = Format.Builder().setSampleMimeType(MimeTypes.VIDEO_H265).build()
        assertEquals(null, TvHdrVivid.hdrLabel(sdr))
    }
}
