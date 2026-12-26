package app.tiviate.ui.player

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Test

/** TV channel panel: the leftmost channel column fits about ten Han characters; the preview keeps its width. */
class ChannelPanelLayoutTest {
    @Test
    fun deeperInChannelsWidenTimetableNarrowsPreviewUnchanged() {
        val first = TvChannelPanelLayout.widths(960.dp, programmes = true, groupsVisible = true)
        val deeper = TvChannelPanelLayout.widths(960.dp, programmes = true, groupsVisible = false)
        // 960 dp design width: 20 / 35 / 45, then 35 / 20 / 45.
        assertEquals(192f, first.groups.value, 0.01f)
        assertEquals(336f, first.channels.value, 0.01f)
        assertEquals(432f, first.right.value, 0.01f)
        assertEquals(0f, deeper.groups.value, 0.01f)
        // Same channel width at both levels: 336 dp less logo (42), spacing (12) and
        // row padding (20) leaves 262 dp, about ten Han characters at TV body size
        // even with the font scaled up.
        assertEquals(first.channels.value, deeper.channels.value, 0.01f)
        assertEquals(192f, deeper.programmes.value, 0.01f)
        // The right-hand preview column does not move.
        assertEquals(first.right.value, deeper.right.value, 0.01f)
        assertEquals(960f, deeper.channels.value + deeper.programmes.value + deeper.right.value, 0.01f)
    }
}
