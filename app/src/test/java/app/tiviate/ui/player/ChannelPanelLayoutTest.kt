package app.tiviate.ui.player

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Test

/** TV channel panel: approved 440 / 750 / 730 proportions (left / timetable / preview). */
class ChannelPanelLayoutTest {
    @Test
    fun approvedProportionsLeftMiddlePreview() {
        val first = TvChannelPanelLayout.widths(960.dp, programmes = true, groupsVisible = true)
        val deeper = TvChannelPanelLayout.widths(960.dp, programmes = true, groupsVisible = false)
        // 960 dp design width: 440 / 750 / 730 of 1920 = 220 / 375 / 365 dp.
        assertEquals(220f, first.groups.value, 0.01f)
        assertEquals(375f, first.channels.value, 0.01f)
        assertEquals(365f, first.right.value, 0.01f)
        assertEquals(0f, deeper.groups.value, 0.01f)
        assertEquals(220f, deeper.channels.value, 0.01f)
        // The timetable takes the wide middle share; the preview column
        // stays put between levels.
        assertEquals(375f, deeper.programmes.value, 0.01f)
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
