package app.tiviate.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** TV build: a DASH manifest with raw `&` in its URLs is repaired instead of refused. */
class TvDashManifestTest {

    @Test
    fun rawAmpersandInSegmentUrlIsEscaped() {
        // The screenshot's fault: "unterminated entity ref" from a query string written as-is.
        val mpd = """<MPD><Period><AdaptationSet><Representation><BaseURL>seg.m4s?token=abc&expires=99&sig=x</BaseURL></Representation></AdaptationSet></Period></MPD>"""
        assertEquals(
            """<MPD><Period><AdaptationSet><Representation><BaseURL>seg.m4s?token=abc&amp;expires=99&amp;sig=x</BaseURL></Representation></AdaptationSet></Period></MPD>""",
            TvMpdRepair.repair(mpd),
        )
    }

    @Test
    fun rawAmpersandInAttributeIsEscapedAndValidEntitiesPass() {
        val mpd = """<MPD><Period><AdaptationSet><SegmentTemplate media="v/${'$'}Number${'$'}.m4s?a=1&b=2&amp;c=3" initialization="init.m4s?x=&lt;y&gt;"/></AdaptationSet></Period></MPD>"""
        assertEquals(
            """<MPD><Period><AdaptationSet><SegmentTemplate media="v/${'$'}Number${'$'}.m4s?a=1&amp;b=2&amp;c=3" initialization="init.m4s?x=&lt;y&gt;"/></AdaptationSet></Period></MPD>""",
            TvMpdRepair.repair(mpd),
        )
    }

    @Test
    fun htmlEntitiesBecomeCharactersAndUnknownStayLiteral() {
        assertEquals(
            "<MPD><ProgramInformation><Title>Tom &#160;&#169; Jerry &amp;unknown;</Title></ProgramInformation></MPD>",
            TvMpdRepair.repair("<MPD><ProgramInformation><Title>Tom &nbsp;&copy; Jerry &unknown;</Title></ProgramInformation></MPD>"),
        )
    }

    @Test
    fun numericReferencesPassAndForbiddenOnesAreReplaced() {
        assertEquals(
            "<MPD><Title>&#65;&#x42;\uFFFD</Title></MPD>",
            TvMpdRepair.repair("<MPD><Title>&#65;&#x42;&#0;</Title></MPD>"),
        )
    }

    @Test
    fun commentsCdataAndDeclarationsAreLeftAlone() {
        val mpd = """<?xml version="1.0"?><!-- a & b --><MPD><Title><![CDATA[x & y < z]]></Title></MPD>"""
        assertEquals(mpd, TvMpdRepair.repair(mpd))
        assertNull(TvMpdRepair.repair(mpd.toByteArray(Charsets.UTF_8)))
    }

    @Test
    fun junkAroundTheManifestIsDropped() {
        assertEquals(
            """<?xml version="1.0"?><MPD></MPD>""",
            TvMpdRepair.repair("""Warning: something<br /><?xml version="1.0"?><MPD></MPD>trailing"""),
        )
    }

    @Test
    fun strayLessThanAndControlCharactersAreRepaired() {
        assertEquals(
            "<MPD><Title>a &lt; b</Title></MPD>",
            TvMpdRepair.repair("<MPD><Title>a < b\u0001</Title></MPD>"),
        )
    }
}
