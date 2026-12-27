package app.tiviate.ui.player

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Test

/** TV channel panel: approved 610 / 680 / 650 proportions (left / timetable / preview). */
class ChannelPanelLayoutTest {
    @Test
    fun approvedProportionsLeftMiddlePreview() {
        val first = TvChannelPanelLayout.widths(960.dp, programmes = true, groupsVisible = true)
        val deeper = TvChannelPanelLayout.widths(960.dp, programmes = true, groupsVisible = false)
        // 960 dp design width: 610 / 680 / 650 of 1940 = about 301.86 / 336.49 / 321.65 dp.
        assertEquals(301.86f, first.groups.value, 0.01f)
        assertEquals(336.49f, first.channels.value, 0.01f)
        assertEquals(321.65f, first.right.value, 0.01f)
        assertEquals(0f, deeper.groups.value, 0.01f)
        assertEquals(301.86f, deeper.channels.value, 0.01f)
        // The timetable takes the middle share; the preview column
        // stays put between levels.
        assertEquals(336.49f, deeper.programmes.value, 0.01f)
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
