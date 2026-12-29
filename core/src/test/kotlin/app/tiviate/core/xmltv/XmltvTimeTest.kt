package app.tiviate.core.xmltv

import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class XmltvTimeTest {

    private fun ms(iso: String) = Instant.parse(iso).toEpochMilli()

    @Test
    fun positiveOffset() = assertEquals(ms("2026-10-23T10:00:00Z"), XmltvTime.parse("20261023120000 +0200"))

    @Test
    fun noOffsetIsUtc() = assertEquals(ms("2026-10-23T12:00:00Z"), XmltvTime.parse("20261023120000"))

    @Test
    fun minutePrecisionNegativeOffset() = assertEquals(ms("2026-10-23T17:00:00Z"), XmltvTime.parse("202610231200 -0500"))

    @Test
    fun offsetWithoutSpace() = assertEquals(ms("2026-10-23T06:30:00Z"), XmltvTime.parse("20261023120000+0530"))

    @Test
    fun impossibleDatesAndOffsetsAreNull() {
        assertNull(XmltvTime.parse("20260231000000 +0000")) // 31 Feb used to roll into March
        assertNull(XmltvTime.parse("20230229000000 +0000")) // not a leap year
        assertEquals(ms("2024-02-29T00:00:00Z"), XmltvTime.parse("20240229000000 +0000"))
        assertNull(XmltvTime.parse("20261023120000 +9999"))
        assertNull(XmltvTime.parse("20261023120000 +0800junk"))
        assertEquals(ms("2026-10-23T04:00:00Z"), XmltvTime.parse("20261023120000 +08:00"))
    }

    @Test
    fun offsetWithAColon() = assertEquals(ms("2026-10-23T10:00:00Z"), XmltvTime.parse("20261023120000 +02:00"))

    @Test
    fun garbageIsNull() {
        assertNull(XmltvTime.parse("not a time"))
        assertNull(XmltvTime.parse(""))
    }
}
