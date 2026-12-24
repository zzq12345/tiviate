package app.tiviate.player

import androidx.media3.common.C
import androidx.media3.common.ColorInfo
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Dolby Vision profile identification, HDR labels and decoder-by-name ordering. */
@RunWith(RobolectricTestRunner::class)
class TvHdrTest {

    private fun format(mime: String, codecs: String? = null, color: ColorInfo? = null, label: String? = null): Format =
        Format.Builder().setSampleMimeType(mime).setCodecs(codecs).setColorInfo(color).setLabel(label).build()

    @Test
    fun dolbyVisionProfilesParseAndCompat() {
        TvHdr.clearDetected()
        val p8 = TvHdr.dvProfile(format(MimeTypes.VIDEO_DOLBY_VISION, "dvhe.08.06"))
        assertEquals(8, p8?.profile)
        assertEquals(6, p8?.level)
        assertTrue(p8!!.baseLayerCompatible)
        assertEquals("Dolby Vision P8", TvHdr.hdrLabel(format(MimeTypes.VIDEO_DOLBY_VISION, "dvhe.08.06")))

        val p5 = TvHdr.dvProfile(format(MimeTypes.VIDEO_DOLBY_VISION, "dvh1.05.06"))
        assertEquals(5, p5?.profile)
        assertFalse(p5!!.baseLayerCompatible)

        val p7 = TvHdr.dvProfile(format(MimeTypes.VIDEO_DOLBY_VISION, "dvhe.07.06"))
        assertTrue(p7!!.baseLayerCompatible)

        // The DV entry is not always first in the codecs string.
        assertEquals(8, TvHdr.dvProfile(format(MimeTypes.VIDEO_DOLBY_VISION, "mp4a.40.2,dvhe.08.06"))?.profile)

        // Mime alone: Dolby Vision, profile unknown, never assumed compatible.
        val unknown = TvHdr.dvProfile(format(MimeTypes.VIDEO_DOLBY_VISION))
        assertEquals(0, unknown?.profile)
        assertFalse(unknown!!.baseLayerCompatible)

        assertNull(TvHdr.dvProfile(format(MimeTypes.VIDEO_H265, "hvc1.2.4.L153")))
    }

    @Test
    fun hdrLabelsAndColour() {
        TvHdr.clearDetected()
        val pq = ColorInfo.Builder()
            .setColorSpace(C.COLOR_SPACE_BT2020).setColorTransfer(C.COLOR_TRANSFER_ST2084)
            .setColorRange(C.COLOR_RANGE_LIMITED).build()
        assertEquals("HDR10", TvHdr.hdrLabel(format(MimeTypes.VIDEO_H265, color = pq)))
        assertEquals("BT.2020 PQ limited", TvHdr.colorLabel(format(MimeTypes.VIDEO_H265, color = pq)))
        assertEquals("HDR10+", TvHdr.hdrLabel(format(MimeTypes.VIDEO_H265, color = pq, label = "HDR10+")))
        val hlg = ColorInfo.Builder()
            .setColorSpace(C.COLOR_SPACE_BT2020).setColorTransfer(C.COLOR_TRANSFER_HLG)
            .setColorRange(C.COLOR_RANGE_LIMITED).build()
        assertEquals("HLG", TvHdr.hdrLabel(format(MimeTypes.VIDEO_H265, color = hlg)))
        // PQ with BT.709 primaries is not HDR10.
        val pq709 = ColorInfo.Builder()
            .setColorSpace(C.COLOR_SPACE_BT709).setColorTransfer(C.COLOR_TRANSFER_ST2084)
            .setColorRange(C.COLOR_RANGE_LIMITED).build()
        assertEquals("PQ", TvHdr.hdrLabel(format(MimeTypes.VIDEO_H265, color = pq709)))
        assertNull(TvHdr.hdrLabel(format(MimeTypes.VIDEO_H264)))
        assertNull(TvHdr.colorLabel(format(MimeTypes.VIDEO_H264)))
    }

    @Test
    fun hdr10PlusSeiIsNotVivid() {
        // ST 2094-40 SEI: payload type 4, T.35 B5 003C 0001 04...
        val payload = byteArrayOf(0xB5.toByte(), 0x00, 0x3C, 0x00, 0x01, 0x04, 0x01, 0x02)
        val sei = byteArrayOf(0, 0, 1, (39 shl 1).toByte(), 1, 4, payload.size.toByte()) + payload +
            byteArrayOf(0x80.toByte())
        assertTrue(TvHdrVivid.hdr10PlusInHevc(sei))
        assertFalse(TvHdrVivid.inHevc(sei))
    }

    @Test
    fun preferredDecoderNameFirstOnlyWhenCompatible() {
        val infos = listOf("OMX.vendor.hevc", "c2.android.hevc", "OMX.other.hevc")
        assertEquals(
            listOf("c2.android.hevc", "OMX.vendor.hevc", "OMX.other.hevc"),
            TvHdr.preferredFirstBy(infos, "c2.android.hevc") { it },
        )
        // A name outside the compatible list changes nothing.
        assertEquals(infos, TvHdr.preferredFirstBy(infos, "OMX.absent.hevc") { it })
        assertEquals(infos, TvHdr.preferredFirstBy(infos, null) { it })
        assertTrue(TvHdr.isHardwareName("OMX.amlogic.hevc.decoder"))
        assertFalse(TvHdr.isHardwareName("c2.android.hevc.decoder"))
    }
}
