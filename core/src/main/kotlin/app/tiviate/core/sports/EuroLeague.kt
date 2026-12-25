package app.tiviate.core.sports

import app.tiviate.core.meta.array
import app.tiviate.core.meta.obj
import app.tiviate.core.meta.reader
import app.tiviate.core.meta.string
import app.tiviate.core.xmltv.XmltvTime
import com.squareup.moshi.JsonReader
import okio.Buffer
import okio.BufferedSource

/**
 * EuroLeague's own games feed (`api-live.euroleague.net/v2/competitions/E/seasons/{season}/games`),
 * the one its site reads: a whole season at once (`{"data":[…],"total":402}`), each game with
 * `identifier` ("E2026_123"), `utcDate`, `played`, `gameStatus` and `local`/`road` clubs with scores.
 * ESPN has no EuroLeague scoreboard, so Sports reads this instead (GitHub #205).
 */
object EuroLeagueJson {

    /**
     * The season code for a day (`yyyyMMdd`, as Sports asks days): the competition code plus the
     * season's start year — E2026 for 2026-27. A season runs July to June, so January to June
     * belong to the season that started the year before.
     */
    fun seasonCode(date: String): String {
        val year = date.take(4).toIntOrNull() ?: return "E"
        val month = date.drop(4).take(2).toIntOrNull() ?: 1
        return "E${if (month >= 7) year else year - 1}"
    }

    /**
     * The games of one answer for [league], their state as of [nowMs]. Anything wrong in the answer
     * gives no games; an IOException while reading [src] is thrown, so the caller can keep its last
     * games (as [EspnJson.games]).
     */
    fun games(src: BufferedSource, league: String, nowMs: Long): List<Game> {
        val body = Buffer().apply { writeAll(src) }
        return runCatching { read(body, league, nowMs) }.getOrDefault(emptyList())
    }

    private const val LIVE_WINDOW_MS = 4 * 3_600_000L

    private class Club(val code: String?, val name: String?, val abbreviated: String?, val editorial: String?, val tvCode: String?)
    private class Team(val club: Club?, val score: Int?, val partials: List<Int?>)
    private class Raw(
        val id: String?, val utcDate: String?, val date: String?, val played: Boolean,
        val confirmedDate: Boolean, val confirmedHour: Boolean, val gameStatus: String?,
        val home: Team?, val away: Team?,
    )

    private fun read(src: BufferedSource, league: String, nowMs: Long): List<Game> {
        val r = reader(src)
        val out = ArrayList<Game>()
        obj(r) { name ->
            if (name == "data") {
                array(r) { game(raw(r), league, nowMs)?.let(out::add) }
                true
            } else false
        }
        return out
    }

    private fun raw(r: JsonReader): Raw {
        var id: String? = null
        var gameCode: String? = null
        var utcDate: String? = null
        var date: String? = null
        var played = false
        var confirmedDate = true
        var confirmedHour = true
        var gameStatus: String? = null
        var home: Team? = null
        var away: Team? = null
        obj(r) { n ->
            when (n) {
                "identifier" -> id = string(r)
                "gameCode" -> gameCode = string(r)
                "utcDate" -> utcDate = string(r)
                "date" -> date = string(r)
                "played" -> played = string(r) == "true"
                "confirmedDate" -> confirmedDate = string(r) != "false"
                "confirmedHour" -> confirmedHour = string(r) != "false"
                "gameStatus" -> gameStatus = string(r)
                "local" -> home = team(r)
                "road" -> away = team(r)
                else -> return@obj false
            }
            true
        }
        return Raw(id ?: gameCode, utcDate, date, played, confirmedDate, confirmedHour, gameStatus, home, away)
    }

    private fun team(r: JsonReader): Team {
        var club: Club? = null
        var score: Int? = null
        val partials = ArrayList<Int?>()
        obj(r) { n ->
            when (n) {
                "club" -> club = club(r)
                "score" -> score = string(r)?.toIntOrNull()
                "partials" -> obj(r) { p ->
                    if (p.startsWith("partials")) {
                        // partials1..partials4 (extraPeriods is an object, skipped by string()).
                        while (partials.size < 4) partials += null
                        p.removePrefix("partials").toIntOrNull()?.takeIf { it in 1..4 }
                            ?.let { partials[it - 1] = string(r)?.toIntOrNull() } ?: r.skipValue()
                        true
                    } else false
                }
                else -> return@obj false
            }
            true
        }
        return Team(club, score, partials)
    }

    private fun club(r: JsonReader): Club {
        var code: String? = null
        var name: String? = null
        var abbreviated: String? = null
        var editorial: String? = null
        var tvCode: String? = null
        obj(r) { n ->
            when (n) {
                "code" -> code = string(r)
                "name" -> name = string(r)
                "abbreviatedName" -> abbreviated = string(r)
                "editorialName" -> editorial = string(r)
                "tvCode" -> tvCode = string(r)
                else -> return@obj false
            }
            true
        }
        return Club(code, name, abbreviated, editorial, tvCode)
    }

    private fun game(raw: Raw, league: String, nowMs: Long): Game? {
        val id = raw.id ?: return null
        val start = time(raw.utcDate) ?: time(raw.date) ?: return null
        val home = side(raw.home) ?: return null
        val away = side(raw.away) ?: return null
        val statusText = raw.gameStatus?.trim()?.ifEmpty { null }
        val postponed = statusText?.lowercase()?.let { "postpon" in it || "cancel" in it || "suspend" in it } == true
        val scoring = listOf(raw.home, raw.away).any { t ->
            (t?.score ?: 0) > 0 || t?.partials.orEmpty().any { (it ?: 0) > 0 }
        }
        val state = when {
            raw.played -> GameState.POST
            postponed -> GameState.PRE
            statusText?.lowercase()?.let { "live" in it || "progress" in it || "playing" in it } == true -> GameState.LIVE
            // Started, points on the board, not marked played: it is on (the feed's gameStatus
            // stays "Confirmed" through a game, so the score is what says so).
            start <= nowMs && nowMs - start <= LIVE_WINDOW_MS && scoring -> GameState.LIVE
            else -> GameState.PRE
        }
        val timeValid = raw.confirmedDate && raw.confirmedHour && !postponed
        val status = when (state) {
            GameState.POST -> "Final"
            GameState.LIVE -> quarter(raw) ?: "Live"
            GameState.PRE -> when {
                postponed -> statusText
                !timeValid -> "TBD"
                else -> null
            }
        }
        // The feed's `winner` names the season's champion on every game of the Final Four, so the
        // winner comes from the score, and only once played.
        fun won(mine: Int?, theirs: Int?) = state == GameState.POST && mine != null && theirs != null && mine > theirs
        return Game(
            id = id,
            league = league,
            startMs = start,
            endMs = null,
            allDay = false,
            state = state,
            status = status,
            title = "${home.name} v ${away.name}",
            home = home.copy(winner = won(raw.home?.score, raw.away?.score)),
            away = away.copy(winner = won(raw.away?.score, raw.home?.score)),
            networks = emptyList(),
            timeValid = timeValid,
        )
    }

    private fun side(team: Team?): Side? {
        val club = team?.club ?: return null
        val name = club.name ?: club.editorial ?: club.abbreviated ?: return null
        val short = club.abbreviated ?: club.editorial ?: name
        val names = listOfNotNull(club.name, club.abbreviated, club.editorial, club.tvCode).distinct()
        return Side(club.code, name, short, names, team.score?.toString(), winner = false)
    }

    /** "Q3" from the quarter scores: the last quarter with points in it (overtime: "OT"). */
    private fun quarter(raw: Raw): String? {
        val played = (1..4).lastOrNull { q ->
            listOf(raw.home, raw.away).any { (it?.partials?.getOrNull(q - 1) ?: 0) > 0 }
        } ?: return null
        return "Q$played"
    }

    // utcDate is UTC ("2026-12-24T19:45:00Z"); the digits alone give it, as in EspnJson.
    private fun time(iso: String?): Long? = iso?.let { XmltvTime.parse(it.filter(Char::isDigit).take(14)) }
}
