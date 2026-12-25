package app.tiviate.core.sports

import java.io.IOException
import java.time.Instant
import okio.Buffer
import okio.BufferedSource
import okio.Source
import okio.buffer
import okio.source
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** EuroLeague's own games feed (GitHub #205), trimmed to the fields Tiviate reads. */
class EuroLeagueJsonTest {

    private fun ms(iso: String) = Instant.parse(iso).toEpochMilli()

    private fun fixture(): BufferedSource = javaClass.getResourceAsStream("/euroleague/games.json")!!.source().buffer()

    @Test
    fun aSeasonGivesFinalLiveComingUpAndUnconfirmedGames() {
        val games = EuroLeagueJson.games(fixture(), Leagues.EUROLEAGUE, ms("2026-12-24T21:00:00Z"))
        assertEquals(listOf("E2026_171", "E2026_180", "E2026_190", "E2026_210"), games.map { it.id })
        assertTrue(games.all { it.league == Leagues.EUROLEAGUE && !it.allDay && it.networks.isEmpty() })

        val (final, live, coming, tbd) = games
        assertEquals(GameState.POST, final.state)
        assertEquals("Final", final.status)
        assertEquals(ms("2026-12-23T19:45:00Z"), final.startMs)
        assertEquals("Olympiacos Piraeus v Real Madrid", final.title)
        assertEquals(Side("OLY", "Olympiacos Piraeus", "Olympiacos", listOf("Olympiacos Piraeus", "Olympiacos", "OLY"), "92", true), final.home)
        assertEquals("85", final.away?.score)
        // The feed's winner named a third club; the score decides.
        assertFalse(final.away!!.winner)

        assertEquals("started, points scored, not marked played: it is on", GameState.LIVE, live.state)
        assertEquals("Q3", live.status)
        assertEquals("48", live.home?.score)
        assertEquals(listOf("FC Barcelona", "Barcelona", "BAR"), live.home?.names)
        assertFalse(live.home!!.winner || live.away!!.winner)

        assertEquals(GameState.PRE, coming.state)
        assertNull(coming.status)
        assertTrue(coming.timeValid)

        assertEquals(GameState.PRE, tbd.state)
        assertFalse("the hour isn't confirmed yet", tbd.timeValid)
        assertEquals("TBD", tbd.status)
    }

    @Test
    fun theSeasonCodeFollowsTheJulyToJuneSeason() {
        assertEquals("E2026", EuroLeagueJson.seasonCode("20261224"))
        assertEquals("E2026", EuroLeagueJson.seasonCode("20270105"))
        assertEquals("E2025", EuroLeagueJson.seasonCode("20260630"))
        assertEquals("E2026", EuroLeagueJson.seasonCode("20260701"))
        assertEquals("E2025", EuroLeagueJson.seasonCode("20260524"))
    }

    @Test
    fun brokenOrEmptyAnswersGiveNoGames() {
        val now = ms("2026-12-24T21:00:00Z")
        for (answer in listOf("", "{}", "[]", """{"data":[]}""", """{"data":"none"}""", "<html>denied</html>", """{"data":[}""")) {
            assertEquals(answer, emptyList<Game>(), EuroLeagueJson.games(Buffer().writeUtf8(answer), Leagues.EUROLEAGUE, now))
        }
    }

    @Test
    fun aCutOffAnswerIsAnErrorNotAnEmptySeason() {
        val reset = object : Source by Buffer() {
            override fun read(sink: Buffer, byteCount: Long): Long = throw IOException("connection reset")
        }
        assertThrows(IOException::class.java) { EuroLeagueJson.games(reset.buffer(), Leagues.EUROLEAGUE, 0L) }
    }
}
