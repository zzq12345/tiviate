package app.tiviate.ui.player

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Test

/** TV channel panel: about eight Han characters on the left, a wider timetable, a narrower preview. */
class ChannelPanelLayoutTest {
    @Test
    fun eightCharactersWiderTimetableNarrowerPreview() {
        val first = TvChannelPanelLayout.widths(960.dp, programmes = true, groupsVisible = true)
        val deeper = TvChannelPanelLayout.widths(960.dp, programmes = true, groupsVisible = false)
        // 960 dp design width: 30 / 30 / 40 at both levels.
        assertEquals(288f, first.groups.value, 0.01f)
        assertEquals(288f, first.channels.value, 0.01f)
        assertEquals(384f, first.right.value, 0.01f)
        assertEquals(0f, deeper.groups.value, 0.01f)
        // Same channel width at both levels: 288 dp less logo (42), spacing (12) and
        // row padding (20) leaves 214 dp, about eight Han characters at TV body size
        // with the font scaled up.
        assertEquals(first.channels.value, deeper.channels.value, 0.01f)
        // The timetable widens from the ten-character layout's 192 dp, and the
        // preview column narrows from its 432 dp, staying put between levels.
        assertEquals(288f, deeper.programmes.value, 0.01f)
        assertEquals(first.right.value, deeper.right.value, 0.01f)
        assertEquals(960f, deeper.channels.value + deeper.programmes.value + deeper.right.value, 0.01f)
    }

    @Test
    fun previewTakesSixtyPercentOfRightColumnHeight() {
        // 960 dp design width is 540 dp tall: the picture reserves 60% (324 dp),
        // the channel name and EPG details under it get the lower 40% (216 dp).
        val preview = TvChannelPanelLayout.previewHeight(960.dp)
        assertEquals(324f, preview.value, 0.01f)
        assertEquals(216f, 540f - preview.value, 0.01f)
    }
}
