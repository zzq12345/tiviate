package app.tiviate.data

import androidx.sqlite.db.SimpleSQLiteQuery

/**
 * One place that decides which channels a category shows and in what order, so the list, the
 * guide, zapping and "position of the playing channel" always agree.
 */
object ChannelQuery {

    /** While a kids profile is on (Settings → Profiles): only its groups' channels, anywhere (the channel table as `c`). */
    const val KIDS_OK =
        "(NOT EXISTS (SELECT 1 FROM kids_group) OR EXISTS (SELECT 1 FROM kids_group kg WHERE kg.playlistId = c.playlistId AND kg.name = c.groupName))"

    /** Channels the viewer hasn't hidden, in groups they haven't hidden (the channel table as `c`). */
    const val VISIBLE =
        "c.hidden = 0 AND (c.groupName IS NULL OR c.groupName NOT IN " +
            "(SELECT gp.name FROM group_pref gp WHERE gp.playlistId = c.playlistId AND gp.hidden = 1)) AND " + KIDS_OK

    data class Parts(val from: String, val where: String, val orderBy: String, val args: List<Any>)

    fun parts(playlistId: Long, category: Category, sort: ChannelSort, includeHidden: Boolean = false): Parts {
        val visible = if (includeHidden) "1 = 1" else VISIBLE
        val hiddenOnly = if (includeHidden) "1 = 1" else "c.hidden = 0 AND $KIDS_OK"
        return when (category) {
            Category.All -> Parts(fromFor(sort), "c.playlistId = ? AND $visible", orderFor(sort), listOf(playlistId))
            is Category.Group -> Parts(fromFor(sort), "c.playlistId = ? AND $hiddenOnly AND c.groupName = ?", orderFor(sort), listOf(playlistId, category.name))
            Category.Favorites -> Parts(
                "channel c JOIN favorite f ON f.playlistId = c.playlistId AND f.stableKey = c.stableKey",
                "c.playlistId = ? AND $hiddenOnly", favoritesOrder(sort), listOf(playlistId),
            )
            // Every enabled playlist's favourites ([playlistId] isn't used): in the viewer's own order across playlists
            // (Juan Carlos), then playlist by playlist, each in its own order. Sorted by name or number, that order rules.
            Category.AllFavorites -> Parts(
                "channel c JOIN favorite f ON f.playlistId = c.playlistId AND f.stableKey = c.stableKey JOIN playlist p ON p.id = c.playlistId",
                "p.enabled = 1 AND $hiddenOnly",
                (if (sort == ChannelSort.NAME || sort == ChannelSort.NUMBER) "" else "f.globalPosition IS NULL, f.globalPosition, ") + "p.sortIndex, p.id, " + favoritesOrder(sort),
                emptyList(),
            )
            // GitHub #139: every enabled playlist's channels ([playlistId] isn't used), playlist by playlist in their order.
            Category.AllChannels -> Parts(
                fromFor(sort) + " JOIN playlist p ON p.id = c.playlistId", "p.enabled = 1 AND $visible", "p.sortIndex, p.id, " + orderFor(sort), emptyList(),
            )
            // imd-tv idea (0.7.4): every channel with an archive (a type, a link or days of catch-up).
            Category.CatchUp -> Parts(
                fromFor(sort), "c.playlistId = ? AND $visible AND (c.catchupType IS NOT NULL OR c.catchupSource IS NOT NULL OR COALESCE(c.catchupDays, 0) > 0)",
                orderFor(sort), listOf(playlistId),
            )
            // Every enabled playlist's history ([playlistId] isn't used), newest first.
            Category.AllRecent -> Parts(
                "channel c JOIN history h ON h.playlistId = c.playlistId AND h.stableKey = c.stableKey JOIN playlist p ON p.id = c.playlistId",
                "p.enabled = 1 AND $hiddenOnly", "h.lastWatchedAt DESC", emptyList(),
            )
            Category.Recent -> Parts(
                "channel c JOIN history h ON h.playlistId = c.playlistId AND h.stableKey = c.stableKey",
                "c.playlistId = ? AND $hiddenOnly", "h.lastWatchedAt DESC", listOf(playlistId),
            )
            // An own group holds channels of every enabled playlist ([playlistId] isn't used), in the viewer's order.
            is Category.Custom -> Parts(
                "channel c JOIN custom_group_member m ON m.playlistId = c.playlistId AND m.stableKey = c.stableKey JOIN playlist p ON p.id = c.playlistId",
                "m.groupId = ? AND p.enabled = 1 AND $hiddenOnly", "m.position, p.sortIndex, c.sortIndex", listOf(category.id),
            )
        }
    }

    /**
     * [foldRepeats]: a channel listed several times shows once (its first row): the repeats carry the "#k" key
     * suffix [app.tiviate.core.match.StableKeyAssigner] gives them. [foldQuality] (#202, this build): a channel listed once
     * per quality shows once too, as its best variant (highest foldRank, then earliest row); the other variants
     * stay reachable as its sources. Quality folding supersedes repeat folding — applied together, the best
     * variant could be a "#k" repeat and both filters would hide the channel altogether.
     * [qualityFirst] (upstream GitHub #202, 0 = off): of a channel's quality copies in this list (one playlist's rows of one quality family) only the
     * one that best suits that rank shows, in its own place; a copy alone in the list stays. [foldQuality] supersedes it too:
     * both fold the same copies, and applying both could hide the channel altogether.
     */
    fun select(
        playlistId: Long, category: Category, sort: ChannelSort, columns: String = "c.*", includeHidden: Boolean = false, foldRepeats: Boolean = false,
        foldQuality: Boolean = false, qualityFirst: Int = 0, limit: Int = 0, offset: Int = 0,
    ): SimpleSQLiteQuery {
        val p = parts(playlistId, category, sort, includeHidden)
        if (foldQuality) {
            val where = "${p.where} AND ${representative(category)}"
            val cap = if (limit > 0) " LIMIT $limit" + (if (offset > 0) " OFFSET $offset" else "") else ""
            return SimpleSQLiteQuery("SELECT $columns FROM ${p.from} WHERE $where ORDER BY ${p.orderBy}$cap", p.args.toTypedArray())
        }
        val listed = if (foldRepeats) "${p.where} AND $NOT_A_REPEAT" else p.where
        val cap = if (limit > 0) " LIMIT $limit" + (if (offset > 0) " OFFSET $offset" else "") else ""
        if (qualityFirst <= 0) return SimpleSQLiteQuery("SELECT $columns FROM ${p.from} WHERE $listed ORDER BY ${p.orderBy}$cap", p.args.toTypedArray())
        // The better copy must be in the same list: the list's own conditions, asked of it (as `q`) with the same arguments.
        val fitC = fit("c", qualityFirst)
        val fitQ = fit("q", qualityFirst)
        val better = "NOT EXISTS (SELECT 1 FROM channel q WHERE q.playlistId = c.playlistId AND q.qualityFamily = c.qualityFamily AND q.id != c.id " +
            "AND ${listed.replace(OUTER, "q.")} AND ($fitQ > $fitC OR ($fitQ = $fitC AND (q.sortIndex < c.sortIndex OR (q.sortIndex = c.sortIndex AND q.id < c.id)))))"
        val where = "$listed AND (c.qualityFamily IS NULL OR $better)"
        return SimpleSQLiteQuery("SELECT $columns FROM ${p.from} WHERE $where ORDER BY ${p.orderBy}$cap", (p.args + p.args).toTypedArray())
    }

    /**
     * The row kept for a foldKey: no visible variant of the same channel in this list beats it. Inside a group
     * only that group's variants compete (the same channel may show in another group too); in All, a variant in
     * a hidden group doesn't suppress the visible one, and a hidden best variant lets the next best show.
     */
    private fun representative(category: Category): String {
        val scope = if (category is Category.Group) "o.groupName = c.groupName"
        else "(o.groupName IS NULL OR o.groupName NOT IN (SELECT gp.name FROM group_pref gp WHERE gp.playlistId = o.playlistId AND gp.hidden = 1))"
        return "(c.foldKey IS NULL OR NOT EXISTS (SELECT 1 FROM channel o " +
            "WHERE o.playlistId = c.playlistId AND o.foldKey = c.foldKey AND o.id != c.id AND o.hidden = 0 AND $scope AND $KIDS_OK_O " +
            "AND (o.foldRank > c.foldRank OR (o.foldRank = c.foldRank AND (o.sortIndex < c.sortIndex OR (o.sortIndex = c.sortIndex AND o.id < c.id))))))"
    }

    /** [KIDS_OK] for the competing variant row `o`. */
    private const val KIDS_OK_O =
        "(NOT EXISTS (SELECT 1 FROM kids_group) OR EXISTS (SELECT 1 FROM kids_group kg WHERE kg.playlistId = o.playlistId AND kg.name = o.groupName))"

    /** [app.tiviate.core.match.QualityFamily.fit] in SQL, for the channel table as [t]. */
    private fun fit(t: String, preferred: Int) = "(CASE WHEN $t.qualityRank <= $preferred THEN 100 + $t.qualityRank ELSE 100 - $t.qualityRank END)"

    private val OUTER = Regex("""c\.""")

    // shortcut: up to 999 rows of one channel, far beyond any real multi-source list.
    private const val NOT_A_REPEAT = "NOT (c.stableKey GLOB '*#[0-9]' OR c.stableKey GLOB '*#[0-9][0-9]' OR c.stableKey GLOB '*#[0-9][0-9][0-9]')"

    private fun fromFor(sort: ChannelSort) =
        if (sort == ChannelSort.MOST_WATCHED) "channel c LEFT JOIN history h ON h.playlistId = c.playlistId AND h.stableKey = c.stableKey" else "channel c"

    /** Favorites: as added or moved ("My order"), or by name or number (Sort favorites). */
    private fun favoritesOrder(sort: ChannelSort) = when (sort) {
        ChannelSort.NAME, ChannelSort.NUMBER -> orderFor(sort)
        else -> "f.position, f.addedAt"
    }

    fun orderFor(sort: ChannelSort): String = when (sort) {
        ChannelSort.PLAYLIST -> "c.sortIndex"
        ChannelSort.NAME -> "c.name COLLATE NOCASE, c.sortIndex"
        ChannelSort.NUMBER -> "c.number, c.sortIndex"
        ChannelSort.NEWEST -> "c.addedAt DESC, c.sortIndex"
        ChannelSort.MOST_WATCHED -> "COALESCE(h.totalWatchSec, 0) DESC, c.sortIndex"
        ChannelSort.MANUAL -> "COALESCE(c.customSort, c.sortIndex), c.sortIndex"
    }
}
