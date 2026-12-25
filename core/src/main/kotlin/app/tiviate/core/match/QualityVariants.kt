package app.tiviate.core.match

/**
 * One channel listed once per picture quality ("BBC One SD", "BBC One HD", "BBC One 4K";
 * "CCTV-1 标清", "CCTV-1 高清"): the key its variants share and how good each variant is.
 * Stored on the channel row at sync time (foldKey/foldRank), so lists can show one row per
 * channel — the best variant — with the rest as its sources ("Group quality variants", #202).
 */
object QualityVariants {

    // Chinese quality tags, best first; traditional spellings count the same. 超清 sits with
    // HD (panels use it for 720p/1080p alike, never for 4K), 蓝光/原画 with FHD.
    private val ZH_RANKS = listOf(
        4 to listOf("超高清"),
        3 to listOf("全高清", "蓝光", "藍光", "原画", "原畫"),
        2 to listOf("高清", "超清"),
        0 to listOf("标清", "標清", "流畅", "流暢"),
    )

    private val ZH_TAGS = Regex(ZH_RANKS.flatMap { it.second }.joinToString("|"))

    // "1080p50" / "720p60": the frame rate rides on the tag, so QualityTag's whole-word tags miss it.
    private val SIZED = Regex("""\b(2160|1080|720|576|480)[pi]\d{2}\b""", RegexOption.IGNORE_CASE)

    /** As [QualityTag.rank] (4 = 4K … 0 = SD, 1 = no tag), plus the Chinese tags and "1080p50" forms. */
    fun rank(name: String): Int {
        val zh = ZH_RANKS.firstOrNull { (_, tags) -> tags.any { it in name } }?.first
        val sized = SIZED.find(name)?.groupValues?.get(1)?.toInt()?.let {
            when {
                it >= 2160 -> 4
                it >= 1080 -> 3
                it >= 720 -> 2
                else -> 0
            }
        }
        val found = listOfNotNull(QualityTag.rank(name).takeIf { it != 1 }, zh, sized)
        // An SD tag with nothing better stays SD: the untagged default (1) must not lift it.
        return found.maxOrNull()?.takeIf { it > 1 } ?: if (0 in found) 0 else 1
    }

    // What normalize falls back to for a name that is only a quality tag ("HD", "--- 4K ---").
    private val BARE_TAG = Regex("""(?:hd|fhd|uhd|sd|hq|lq|4k|8k|hevc|h26[45]|x26[45]|hdr10?|\d{2,3}fps|\d{3,4}[pi])""")

    /**
     * The key a channel's quality variants share: its name without the quality tags
     * ([NameNormalizer.normalize] already drops HD/FHD/4K/HEVC/…), with its country prefix
     * kept so "UK | BBC One HD" never folds into "US | BBC One HD". Null when nothing of the
     * name is left (a separator row, a bare quality tag): such rows never fold.
     */
    fun key(name: String): String? {
        val base = NameNormalizer.normalize(ZH_TAGS.replace(SIZED.replace(name, " "), " "))
        if (base.none(Char::isLetter) || BARE_TAG.matches(base)) return null
        return NameNormalizer.country(name)?.let { "$it|$base" } ?: base
    }
}
