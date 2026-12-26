package app.tiviate.data

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.tiviate.data.db.ChannelEntity
import app.tiviate.data.db.PlaylistEntity
import app.tiviate.data.db.PlaylistType
import app.tiviate.data.db.TiviateDatabase
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Sorting, hiding, reordering, renaming and custom groups, as the lists and zapping see them. */
@RunWith(AndroidJUnit4::class)
class OrganiseTest {

    private val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), TiviateDatabase::class.java)
        .allowMainThreadQueries().build()
    private val sort = MutableStateFlow(ChannelSort.PLAYLIST)
    private val repo = ChannelRepository(db, clock = { 1_000L }, sortSetting = sort)

    @After
    fun tearDown() = db.close()

    /** Playlist order: A(News, #4) B(Sports, #3) C(News, #2) D(News, #1); D is the newest. */
    private suspend fun seed(prefixes: String? = null): Long {
        val pid = db.playlists().insert(PlaylistEntity(name = "P", type = PlaylistType.M3U_URL, url = "u", namePrefixes = prefixes))
        db.channels().insertAll(
            listOf("A" to "News", "B" to "Sports", "C" to "News", "D" to "News").mapIndexed { i, (n, g) ->
                ChannelEntity(
                    playlistId = pid, stableKey = n, number = 4 - i, name = if (n == "C") "c lower" else n, groupName = g,
                    logoUrl = null, streamUrl = "s$n", tvgId = null, tvgName = null, userAgent = null, referrer = null,
                    epgRef = null, logoFallback = null, catchupDays = null, sortIndex = i + 1, syncStamp = 1,
                    originalName = "UK: $n", addedAt = (i + 1) * 10L,
                )
            },
        )
        return pid
    }

    private suspend fun keys(pid: Long, category: Category, includeHidden: Boolean = false) =
        repo.list(pid, category, includeHidden).map { it.stableKey }

    @Test
    fun sortSettingChangesTheOrderOfEveryList() = runBlocking {
        val pid = seed()
        assertEquals(listOf("A", "B", "C", "D"), keys(pid, Category.All))
        sort.value = ChannelSort.NAME
        assertEquals(listOf("A", "B", "C", "D"), keys(pid, Category.All)) // "c lower" sorts without case
        sort.value = ChannelSort.NUMBER
        assertEquals(listOf("D", "C", "B", "A"), keys(pid, Category.All))
        sort.value = ChannelSort.NEWEST
        assertEquals(listOf("D", "C", "A"), keys(pid, Category.Group("News")))
        db.history().record(pid, "B", nowMs = 1, watchedSec = 50)
        db.history().record(pid, "C", nowMs = 2, watchedSec = 5)
        sort.value = ChannelSort.MOST_WATCHED
        assertEquals(listOf("B", "C", "A", "D"), keys(pid, Category.All))
        // Zapping follows the same order.
        val b = repo.byKey(pid, "B")!!
        assertEquals("C", repo.neighbor(pid, Category.All, b, forward = true)?.stableKey)
    }

    @Test
    fun hiddenChannelLeavesListsAndZappingButNotTheManager() = runBlocking {
        val pid = seed()
        repo.setHidden(pid, listOf("C"), hidden = true)
        assertEquals(listOf("A", "B", "D"), keys(pid, Category.All))
        assertEquals(listOf("A", "D"), keys(pid, Category.Group("News")))
        assertEquals(listOf("A", "C", "D"), keys(pid, Category.Group("News"), includeHidden = true))
        val a = repo.byKey(pid, "A")!!
        assertEquals("D", repo.neighbor(pid, Category.Group("News"), a, forward = true)?.stableKey)
        repo.showAllChannels(pid)
        assertEquals(listOf("A", "B", "C", "D"), keys(pid, Category.All))
    }

    @Test
    fun hiddenGroupLeavesAllChannelsAndTheGroupList() = runBlocking {
        val pid = seed()
        repo.setGroupHidden(pid, "Sports", hidden = true)
        assertEquals(listOf("A", "C", "D"), keys(pid, Category.All))
        assertEquals(listOf("News"), repo.groups(pid).first().map { it.name })
        val manage = repo.allGroups(pid).first()
        assertTrue(manage.single { it.name == "Sports" }.hidden)
        repo.renameGroup(pid, "News", "My news")
        assertEquals("My news", repo.groups(pid).first().single().shownName)
    }

    @Test
    fun reorderInsideAGroupKeepsOtherChannelsInPlace() = runBlocking {
        val pid = seed()
        sort.value = ChannelSort.MANUAL
        repo.reorder(pid, Category.Group("News"), listOf("D", "A", "C"))
        assertEquals(listOf("D", "A", "C"), keys(pid, Category.Group("News")))
        assertEquals(listOf("D", "B", "A", "C"), keys(pid, Category.All))
    }

    @Test
    fun favoritesKeepTheChosenOrder() = runBlocking {
        val pid = seed()
        listOf("A", "B", "C").forEach { repo.toggleFavorite(pid, it) }
        repo.reorder(pid, Category.Favorites, listOf("C", "A", "B"))
        assertEquals(listOf("C", "A", "B"), keys(pid, Category.Favorites))
    }

    @Test
    fun customGroupHoldsChosenChannelsInOrder() = runBlocking {
        val pid = seed()
        val id = repo.createCustomGroup(pid, "  Mine  ")!!
        assertEquals("Mine", repo.customGroups().first().single().name)
        repo.addToCustomGroup(id, pid, listOf("C", "A"))
        val group = Category.Custom(id, "Mine")
        assertEquals(listOf("C", "A"), keys(pid, group))
        repo.reorder(pid, group, listOf("A", "C"))
        assertEquals(listOf("A", "C"), keys(pid, group))
        repo.removeFromCustomGroup(id, pid, listOf("A"))
        assertEquals(listOf(pid to "C"), repo.customGroupMembers(id))
        repo.deleteCustomGroup(id)
        assertTrue(repo.customGroups().first().isEmpty())
        assertTrue(repo.customGroupMembers(id).isEmpty())
    }

    /** A user's wish: own groups shared by every playlist, holding channels of any of them. */
    @Test
    fun anOwnGroupHoldsChannelsOfEveryPlaylistAndShowsInEach() = runBlocking {
        val first = seed()
        val second = seed()
        val id = repo.createCustomGroup(first, "Sport")!!
        repo.addToCustomGroup(id, first, listOf("B"))
        repo.addToCustomGroup(id, second, listOf("B", "D"))
        val group = Category.Custom(id, "Sport")
        // The same list whichever playlist is open, each channel with its own playlist (it plays from there).
        val fromFirst = repo.list(first, group).map { it.playlistId to it.stableKey }
        assertEquals(listOf(first to "B", second to "B", second to "D"), fromFirst)
        assertEquals(fromFirst, repo.list(second, group).map { it.playlistId to it.stableKey })
        assertEquals("zapping goes on into the other playlist", second, repo.neighbor(first, group, repo.byKey(first, "B")!!, forward = true)!!.playlistId)
        assertEquals(1, repo.customGroups().first().size)

        repo.reorderCustomGroup(id, listOf(second to "D", first to "B", second to "B"))
        assertEquals(listOf(second to "D", first to "B", second to "B"), repo.list(first, group).map { it.playlistId to it.stableKey })
        repo.setHidden(repo.list(first, group, includeHidden = true), true)
        assertTrue("each hidden in its own playlist", repo.byKey(first, "B")!!.hidden && repo.byKey(second, "D")!!.hidden && !repo.byKey(first, "D")!!.hidden)
        repo.setHidden(repo.list(first, group, includeHidden = true), false)

        // A disabled playlist's channels step out; a deleted one's leave the group, which stays for the others.
        db.playlists().setEnabled(second, false)
        assertEquals(listOf(first to "B"), repo.list(first, group).map { it.playlistId to it.stableKey })
        db.playlists().setEnabled(second, true)
        db.organise().clearMembersOfPlaylist(first)
        db.organise().clearCustomGroups(first)
        assertEquals(listOf(second to "D", second to "B"), repo.customGroupMembers(id))
        assertEquals("made in the deleted playlist, still holding others' channels", 1, repo.customGroups().first().size)
        db.organise().clearMembersOfPlaylist(second)
        db.organise().clearCustomGroups(first)
        assertTrue("empty and its playlist gone: deleted", repo.customGroups().first().isEmpty())
    }

    /** Each playlist's own "Sports" stays in its playlist; a group that mixes playlists shows in every one. */
    @Test
    fun aPlaylistShowsItsOwnGroupsTheOnesWithItsChannelsAndMixedOnes() = runBlocking {
        val first = seed()
        val second = seed()
        val third = seed()
        val firstsOwn = repo.createCustomGroup(first, "Sports")!!
        repo.addToCustomGroup(firstsOwn, first, listOf("A"))
        val secondsOwn = repo.createCustomGroup(second, "Sports")!!
        repo.addToCustomGroup(secondsOwn, second, listOf("B"))
        val mixed = repo.createCustomGroup(first, "Mix")!!
        repo.addToCustomGroup(mixed, first, listOf("C"))
        repo.addToCustomGroup(mixed, second, listOf("D"))
        suspend fun shown(pid: Long) = repo.customGroupsIn(pid).first().map { it.id }.toSet()
        assertEquals(setOf(firstsOwn, mixed), shown(first))
        assertEquals(setOf(secondsOwn, mixed), shown(second))
        assertEquals(setOf(mixed), shown(third))
        assertEquals("the pickers offer all of them", 3, repo.customGroups().first().size)
        val empty = repo.createCustomGroup(third, "New")!!
        assertEquals("an empty group shows where it was made", setOf(mixed, empty), shown(third))
    }

    /** Counts row writes per table from now on, so a reorder can be held to only-changed rows (#8). */
    private fun countWrites(vararg tables: String): (String) -> Int {
        val sql = db.openHelper.writableDatabase
        sql.execSQL("CREATE TABLE write_log (what TEXT)")
        for (table in tables) for (event in listOf("INSERT", "UPDATE")) {
            sql.execSQL("CREATE TRIGGER count_${table}_$event AFTER $event ON $table BEGIN INSERT INTO write_log VALUES ('$table'); END")
        }
        return { what ->
            db.openHelper.readableDatabase.query("SELECT COUNT(*) FROM write_log WHERE what = '$what'")
                .use { it.moveToFirst(); it.getInt(0) }
        }
    }

    @Test
    fun reorderWritesOnlyTheRowsThatChange() = runBlocking {
        val pid = seed()
        sort.value = ChannelSort.MANUAL
        repo.reorder(pid, Category.All, listOf("A", "B", "C", "D")) // first reorder pins the whole list
        listOf("A", "B", "C").forEach { repo.toggleFavorite(pid, it) }
        repo.reorder(pid, Category.Favorites, listOf("A", "B", "C"))
        val writes = countWrites("channel", "favorite")
        repo.reorder(pid, Category.All, listOf("B", "A", "C", "D")) // swap neighbours
        assertEquals("only the swapped channels are written", 2, writes("channel"))
        assertEquals(listOf("B", "A", "C", "D"), keys(pid, Category.All))
        repo.reorder(pid, Category.All, listOf("B", "A", "C", "D")) // same order again
        assertEquals("repeating the same order writes nothing", 2, writes("channel"))
        repo.reorder(pid, Category.Favorites, listOf("B", "A", "C"))
        assertEquals("only the swapped favourites are written", 2, writes("favorite"))
        assertEquals(listOf("B", "A", "C"), keys(pid, Category.Favorites))
        repo.reorder(pid, Category.Favorites, listOf("B", "A", "C"))
        assertEquals(2, writes("favorite"))
    }

    @Test
    fun globalFavoritesReorderWritesOnlyChangedAndClearsLeftOut() = runBlocking {
        val pid = seed()
        listOf("A", "B", "C").forEach { repo.toggleFavorite(pid, it) }
        repo.reorder(pid, Category.Favorites, listOf("A", "B", "C")) // their own order, for those left out below
        repo.reorderGlobalFavorites(listOf(pid to "B", pid to "A", pid to "C"))
        assertEquals(listOf("B", "A", "C"), keys(pid, Category.AllFavorites))
        val writes = countWrites("favorite")
        repo.reorderGlobalFavorites(listOf(pid to "B", pid to "A", pid to "C"))
        assertEquals("same global order writes nothing", 0, writes("favorite"))
        repo.reorderGlobalFavorites(listOf(pid to "C")) // A and B left out: their places are cleared
        assertEquals(3, writes("favorite"))
        val places = db.favorites().globalPositions().associate { it.stableKey to it.globalPosition }
        assertEquals(mapOf("A" to null, "B" to null, "C" to 0), places)
        assertEquals(listOf("C", "A", "B"), keys(pid, Category.AllFavorites))
    }

    @Test
    fun hidingGroupsIsOneBatchedWriteAndKeepsTheirOtherChoices() = runBlocking {
        val pid = seed()
        repo.renameGroup(pid, "News", "My news")
        repo.reorderGroups(pid, listOf("News", "Sports"))
        val writes = countWrites("group_pref")
        repo.setGroupsHidden(pid, listOf("News", "Sports"), hidden = true)
        assertEquals("both groups written once", 2, writes("group_pref"))
        repo.setGroupsHidden(pid, listOf("News", "Sports"), hidden = true)
        assertEquals("already hidden: nothing written", 2, writes("group_pref"))
        repo.setGroupsHidden(pid, listOf("News"), hidden = false)
        assertEquals(3, writes("group_pref"))
        val news = repo.allGroups(pid).first().single { it.name == "News" }
        assertEquals("My news", news.label)
        assertEquals(0, news.position)
        assertTrue(!news.hidden)
        assertTrue(repo.allGroups(pid).first().single { it.name == "Sports" }.hidden)
    }

    @Test
    fun renameThenRestoreUsesTheNamesEditor() = runBlocking {
        val pid = seed(prefixes = "UK:")
        val a = repo.byKey(pid, "A")!!
        repo.renameChannel(a, "  Mine ")
        assertEquals("Mine", repo.byKey(pid, "A")!!.name)
        assertTrue(repo.byKey(pid, "A")!!.renamed)
        repo.renameChannel(a, "   ") // blank names are ignored
        assertEquals("Mine", repo.byKey(pid, "A")!!.name)
        repo.restoreChannelName(repo.byKey(pid, "A")!!)
        assertEquals("A", repo.byKey(pid, "A")!!.name)
    }
}
