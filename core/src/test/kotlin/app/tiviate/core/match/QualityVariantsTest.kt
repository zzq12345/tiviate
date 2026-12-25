package app.tiviate.core.match

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** #202: a channel listed once per quality shares one fold key; the best variant ranks highest. */
class QualityVariantsTest {

    @Test
    fun qualityVariantsShareOneKey() {
        val keys = listOf("BBC One SD", "BBC One", "BBC One HD", "BBC One FHD", "BBC One 4K", "BBC One 1080p50")
            .map(QualityVariants::key)
        assertEquals(1, keys.toSet().size)
        assertEquals("bbc one", keys.first())
    }

    @Test
    fun chineseQualityTagsShareOneKeyAndRank() {
        val names = listOf("CCTV-1 标清", "CCTV-1 高清", "CCTV-1 超高清", "CCTV-1")
        assertEquals(1, names.map(QualityVariants::key).toSet().size)
        assertEquals(listOf(0, 2, 4, 1), names.map(QualityVariants::rank))
        assertEquals(3, QualityVariants.rank("CCTV-1 全高清"))
        assertEquals(3, QualityVariants.rank("CCTV-1 藍光"))
        assertEquals(0, QualityVariants.rank("CCTV-1 標清"))
    }

    @Test
    fun ranksFrom4kDownToSd() {
        val names = listOf("Sky Sports SD", "Sky Sports", "Sky Sports HD", "Sky Sports 1080p50", "Sky Sports 4K")
        assertEquals(listOf(0, 1, 2, 3, 4), names.map(QualityVariants::rank))
        assertEquals(0, QualityVariants.rank("Sky Sports 480p50"))
    }

    @Test
    fun differentCountriesAndChannelsStayApart() {
        assertNotEquals(QualityVariants.key("UK | BBC One HD"), QualityVariants.key("US | BBC One HD"))
        assertEquals(QualityVariants.key("UK | BBC One HD"), QualityVariants.key("UK: BBC One SD"))
        assertNotEquals(QualityVariants.key("BBC One HD"), QualityVariants.key("BBC Two HD"))
        assertNotEquals(QualityVariants.key("HBO 2 HD"), QualityVariants.key("HBO HD"))
    }

    @Test
    fun aBareTagOrSeparatorHasNoKey() {
        assertNull(QualityVariants.key("HD"))
        assertNull(QualityVariants.key("--- 4K ---"))
        assertNull(QualityVariants.key("高清"))
    }
}
