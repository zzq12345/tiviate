package app.tiviate.ui.guide

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.History
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import app.tiviate.core.catchup.Catchup
import app.tiviate.data.db.ChannelEntity
import app.tiviate.data.db.ProgrammeEntity
import app.tiviate.ui.LocalGraph
import app.tiviate.ui.components.formatTime
import app.tiviate.ui.t
import app.tiviate.ui.theme.Tokens
import kotlinx.coroutines.flow.first

private const val DAY = 86_400_000L
private val ON_AIR get() = if (Tokens.IsTv) Tokens.Raised else Color(0xFF0F1A2E)

/**
 * [channel]'s programmes, from as far back as its archive (or [pastDays] of guide) reaches to two days ahead.
 * Reloaded every five minutes of [now].
 */
@Composable
fun rememberChannelProgrammes(channel: ChannelEntity?, pastDays: Int, now: Long, guessCatchup: Boolean = false): List<ProgrammeEntity> {
    val graph = LocalGraph.current
    val ref = channel?.epgRef
    val archive = channel != null && Catchup.supported(Catchup.effectiveType(channel.catchupType, channel.catchupSource, guessCatchup), channel.catchupSource)
    val back = maxOf(pastDays, if (archive) channel?.catchupDays?.takeIf { it > 0 } ?: Catchup.DEFAULT_DAYS else 0)
    // produceState keeps the previous value while a new key's query runs: tag the list
    // with its ref so the previous channel's programmes never show (or get acted on)
    // under the new channel. A same-ref five-minute reload keeps showing the old list.
    val loaded by produceState<Pair<String?, List<ProgrammeEntity>>>(null to emptyList(), ref, back, now / 300_000) {
        // A failed query shows "No programme information" and retries at the next
        // five-minute reload, instead of crashing the guide.
        value = ref to if (ref == null) emptyList() else runCatching {
            var list = graph.db.epg().programmesFor(listOf(ref), now - back * DAY, now + 2 * DAY)
            // GitHub #142: a Stalker portal's guide holds about a day of the past; the archive's other days come from it now.
            // A failed fill keeps the list already read rather than blanking the channel.
            if (archive && channel != null && runCatching { graph.stalkerPastDays.fill(channel, back) }.getOrDefault(false)) {
                list = graph.db.epg().programmesFor(listOf(ref), now - back * DAY, now + 2 * DAY)
            }
            list
        }.getOrDefault(emptyList())
    }
    return if (loaded.first == ref) loaded.second else emptyList()
}

/** Where a channel's list starts: the programme on air, else the next one, else the last. */
fun onAirIndex(programmes: List<ProgrammeEntity>, now: Long): Int =
    programmes.indexOfFirst { it.stopMs > now }.let { if (it < 0) programmes.lastIndex else it }

/**
 * Centre item [index] in this list's viewport (GitHub #213: the phone's programme list opens on
 * what's on, centred, and follows it when the next programme starts). Row heights vary (a day
 * heading, a wrapped title, a description), so the row is measured where it lands and the list
 * scrolled by the difference, instead of guessing a number of rows of context above. Near either
 * end of the list there may not be enough programmes to centre it; it then sits as close as the
 * list can scroll.
 */
suspend fun LazyListState.centerOnItem(index: Int, animate: Boolean) {
    if (index < 0) return
    fun delta(): Float? {
        val info = layoutInfo
        val item = info.visibleItemsInfo.firstOrNull { it.index == index } ?: return null
        if (item.size <= 0) return null
        val viewportCentre = (info.viewportStartOffset + info.viewportEndOffset) / 2f
        return item.offset + item.size / 2f - viewportCentre
    }
    // Already on screen (the next programme starting under the centred one): one smooth scroll.
    // Only then: on opening or switching channel the layout still describes the previous list,
    // whose row heights say nothing about this one, so those go through scrollToItem and measure.
    if (animate) delta()?.let {
        if (kotlin.math.abs(it) >= 1f) animateScrollBy(it)
        return
    }
    if (animate) animateScrollToItem(index) else scrollToItem(index)
    // The row is measured on the next layout pass (on opening, the list may not be laid out yet,
    // and until it is, the layout still describes the previous channel's list). It has landed
    // when the row is the first visible one, or the list is scrolled as far as it goes.
    fun settledDelta(): Float? {
        val info = layoutInfo
        val first = info.visibleItemsInfo.firstOrNull() ?: return null
        if (first.index != index && info.visibleItemsInfo.last().index != info.totalItemsCount - 1) return null
        return delta()
    }
    val by = (kotlinx.coroutines.withTimeoutOrNull(1_000) {
        androidx.compose.runtime.snapshotFlow { settledDelta() }.first { it != null }
    } ?: delta()) ?: return
    if (kotlin.math.abs(by) >= 1f) {
        if (animate) animateScrollBy(by)
        else scrollBy(by)
    }
}

/**
 * One channel's programmes as a list (GitHub issue #5): day, time, title, and ↺ on what can be watched again
 * from the archive. [selected]: the remote's place in it (TV); [onClick]: a tap (touch screens).
 */
@Composable
fun ChannelProgrammes(
    channel: ChannelEntity?,
    programmes: List<ProgrammeEntity>,
    now: Long,
    selected: Int?,
    state: LazyListState,
    modifier: Modifier = Modifier,
    /** Settings → Playback → Try catch-up even when the playlist says nothing about it (PR #39). */
    guessCatchup: Boolean = false,
    /** Phones (GitHub #146, trmdi): two lines of each programme's description under its title. */
    descriptions: Boolean = false,
    onClick: ((ProgrammeEntity) -> Unit)? = null,
) {
    Box(modifier.testTag("guide_channel_programmes")) {
        if (channel == null || programmes.isEmpty()) {
            Text(t("No programme information"), modifier = Modifier.align(Alignment.Center), style = TextStyle(color = Tokens.TextSecondary, fontSize = Tokens.BodySize))
            return@Box
        }
        LazyColumn(state = state, modifier = Modifier.fillMaxSize(), userScrollEnabled = onClick != null, contentPadding = PaddingValues(vertical = 4.dp)) {
            itemsIndexed(programmes, key = { _, p -> p.id }) { i, p ->
                Column {
                    val day = dayLabel(p.startMs, now)
                    if (i == 0 || dayLabel(programmes[i - 1].startMs, now) != day) {
                        Text(day, modifier = Modifier.padding(start = 12.dp, top = 8.dp, bottom = 4.dp), style = TextStyle(color = Tokens.Cyan, fontSize = Tokens.CaptionSize, fontWeight = FontWeight.SemiBold))
                    }
                    // Never focusable: on a TV the guide takes the remote's keys in one place.
                    ProgrammeLine(channel, p, now, i == selected, guessCatchup, descriptions, if (onClick == null) Modifier else Modifier.focusProperties { canFocus = false }.clickable { onClick(p) })
                }
            }
        }
    }
}

@Composable
private fun ProgrammeLine(channel: ChannelEntity, p: ProgrammeEntity, now: Long, selected: Boolean, guessCatchup: Boolean, descriptions: Boolean, modifier: Modifier) {
    val live = p.startMs <= now && now < p.stopMs
    val replay = Catchup.available(Catchup.effectiveType(channel.catchupType, channel.catchupSource, guessCatchup), channel.catchupSource, channel.catchupDays, p.startMs, p.stopMs, now)
    Row(
        modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp)
            .background(if (selected) Tokens.Raised else if (live) ON_AIR else Color.Transparent, Tokens.SmallShape)
            .then(if (selected) Modifier.border(1.dp, Tokens.Selector.copy(alpha = 0.45f), Tokens.SmallShape).testTag("guide_programme_selected") else Modifier)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            formatTime(p.startMs), modifier = Modifier.width(56.dp),
            style = TextStyle(color = if (live) Tokens.Cyan else Tokens.TextSecondary, fontSize = Tokens.CaptionSize, fontWeight = FontWeight.SemiBold),
        )
        if (replay) Icon(Icons.Rounded.History, contentDescription = t("Catch-up"), tint = Tokens.Cyan, modifier = Modifier.size(14.dp))
        androidx.compose.foundation.layout.Column(Modifier.weight(1f)) {
            Text(
                // GitHub #33: a long title wraps (up to three lines) instead of being cut.
                p.title, maxLines = 3, overflow = TextOverflow.Ellipsis,
                style = TextStyle(
                    color = if (p.stopMs <= now && !selected) Tokens.TextSecondary else Tokens.Text,
                    fontSize = Tokens.BodySize, fontWeight = if (live || selected) FontWeight.SemiBold else FontWeight.Normal,
                ),
            )
            if (descriptions) p.description?.takeIf { it.isNotBlank() }?.let {
                Text(it, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("programme_description"), style = TextStyle(color = Tokens.TextSecondary, fontSize = Tokens.CaptionSize))
            }
        }
    }
}

/** "TV guide · This channel" above the TV guide: Up from the top row reaches them, Left and Right switch, a click picks one. */
@Composable
internal fun GuideTabs(listView: Boolean, focused: Boolean, onPick: (list: Boolean) -> Unit) {
    val cable = LocalCableGuide.current
    Row(
        Modifier.padding(start = 4.dp, bottom = 6.dp).then(if (focused) Modifier.testTag("guide_tabs_focused") else Modifier),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        for ((label, list) in listOf(t("TV guide") to false, t("This channel") to true)) {
            val on = list == listView
            Text(
                label,
                modifier = Modifier
                    .focusProperties { canFocus = false }
                    .clickable { onPick(list) }
                    .testTag(if (list) "guide_tab_this_channel" else "guide_tab_tv_guide")
                    .background(if (on && focused) { if (cable) CableStyle.Highlight else Tokens.Selector } else if (on) { if (cable) CableStyle.Cell else Tokens.Raised } else Color.Transparent, Tokens.PillShape)
                    .then(if (on && focused) Modifier.border(if (Tokens.IsTv) 3.dp else 2.dp, if (cable) CableStyle.Highlight else Tokens.Selector, Tokens.PillShape) else Modifier)
                    .padding(horizontal = 14.dp, vertical = 4.dp),
                style = TextStyle(
                    color = if (cable) CableStyle.Text else if (on && focused) Tokens.Background else if (on) Tokens.Text else Tokens.TextSecondary,
                    fontSize = Tokens.CaptionSize, fontWeight = FontWeight.SemiBold,
                ),
            )
        }
    }
}
