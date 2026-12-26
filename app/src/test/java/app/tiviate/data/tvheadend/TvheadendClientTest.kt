package app.tiviate.data.tvheadend

import androidx.test.ext.junit.runners.AndroidJUnit4
import app.tiviate.data.db.PlaylistType
import app.tiviate.data.sync.SyncException
import app.tiviate.data.sync.SyncHarness
import app.tiviate.data.sync.text
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith

/** A Tvheadend server as a playlist: its channels in their tags, its guide behind its login, and its recordings. */
@RunWith(AndroidJUnit4::class)
class TvheadendClientTest {
    private val h = SyncHarness()

    @After
    fun tearDown() = h.close()

    private val tagsJson = """{"entries":[
        {"uuid":"tag-news","enabled":true,"name":"News"},
        {"uuid":"tag-sport","enabled":true,"name":"Sport"},
        {"uuid":"tag-off","enabled":false,"name":"Off"}],"total":3}"""

    private val channelsJson = """{"entries":[
        {"uuid":"uuid-1","enabled":true,"name":"News One","number":2,"icon":"imagecache/7","tags":["tag-news","tag-sport"]},
        {"uuid":"uuid-2","enabled":false,"name":"Hidden","number":1,"tags":["tag-news"]},
        {"uuid":"uuid-3","enabled":true,"name":"Film Four","number":0,"tags":[]}],"total":3}"""

    /** The server as Tvheadend answers by default: a Digest challenge first, the answer once it is met. */
    private fun requireDigest(bodies: Map<String, String>) {
        h.server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.getHeader("Authorization") == null) {
                    return MockResponse().setResponseCode(401)
                        .setHeader("WWW-Authenticate", """Digest realm="tvheadend", nonce="abc123", qop="auth", algorithm=MD5""")
                }
                val path = request.path.orEmpty().substringBefore('?')
                return bodies[path]?.let { text(it) } ?: MockResponse().setResponseCode(404)
            }
        }
    }

    @Test
    fun channelAndTagGridsParse() {
        val channels = TvheadendClient.parseChannels(channelsJson)
        assertEquals(listOf("News One", "Hidden", "Film Four"), channels.map { it.name })
        assertEquals(2, channels[0].number)
        assertEquals("no number on the server", null, channels[2].number)
        assertEquals(listOf("tag-news", "tag-sport"), channels[0].tagUuids)
        assertEquals("imagecache/7", channels[0].icon)
        assertEquals(listOf(true, false, true), channels.map { it.enabled })
        val tags = TvheadendClient.parseTags(tagsJson)
        assertEquals(listOf("News", "Sport", "Off"), tags.map { it.name })
        assertEquals(listOf(true, true, false), tags.map { it.enabled })
        assertEquals("an answer that is not a grid reads as nothing", emptyList<TvheadendChannel>(), TvheadendClient.parseChannels("<html>no</html>"))
    }

    @Test
    fun recordingGridParses() {
        val recordings = TvheadendClient.parseRecordings(
            """{"entries":[{"uuid":"dvr-1","disp_title":"The News","disp_subtitle":"Late","disp_description":"What happened.",
            "channelname":"News One","start":1792756800,"stop":1792760400,"status":"scheduled"}],"total":1}""",
        )
        val r = recordings.single()
        assertEquals(listOf("dvr-1", "The News", "Late", "News One", "scheduled"), listOf(r.uuid, r.title, r.subtitle, r.channelName, r.status))
        assertEquals(1792756800L to 1792760400L, r.startSec to r.stopSec)
    }

    @Test
    fun serverAddressesNormalise() {
        assertEquals("http://192.168.1.10:9981", TvheadendClient.normalizeServer("192.168.1.10"))
        assertEquals("http://192.168.1.10:9981", TvheadendClient.normalizeServer(" http://192.168.1.10/ "))
        assertEquals("http://tv.example:9981", TvheadendClient.normalizeServer("http://user:secret@tv.example:9981/"))
        assertEquals("a proxy keeps its port and path", "https://tv.example/tvh", TvheadendClient.normalizeServer("https://tv.example/tvh/"))
        assertEquals("http://tv.example:80", TvheadendClient.normalizeServer("http://tv.example:80"))
        assertEquals("http://192.168.1.10:9981/xmltv/channels", TvheadendClient.xmltvUrl("192.168.1.10"))
    }

    /** The worked example of RFC 2617: the Digest answer a server checks. */
    @Test
    fun theDigestAnswerMatchesTheRfcExample() {
        val header = TvheadendAuth.digestHeader(
            username = "Mufasa",
            password = "Circle Of Life",
            method = "GET",
            uri = "/dir/index.html",
            params = mapOf(
                "realm" to "testrealm@host.com",
                "nonce" to "dcd98b7102dd2f0e8b11d0f600bfb0c093",
                "qop" to "auth",
                "algorithm" to "MD5",
            ),
            cnonce = "0a4f113b",
        )!!
        assertTrue(header, header.contains("""response="6629fae729477af97433c1d8f34e1b56""""))
        assertTrue(header, header.contains("qop=auth") && header.contains("nc=00000001"))
        assertNull("no nonce, no answer", TvheadendAuth.digestHeader("u", "p", "GET", "/", mapOf("realm" to "r"), "c"))
    }

    @Test
    fun aDigestChallengeIsAnsweredAndRecordingsBook() {
        requireDigest(
            mapOf(
                "/api/channel/grid" to channelsJson,
                "/api/dvr/entry/grid" to """{"entries":[{"uuid":"dvr-1","disp_title":"The News","start":1,"stop":2}],"total":1}""",
                "/api/dvr/entry/create_by_event" to """{"uuid":"dvr-2"}""",
            ),
        )
        val client = TvheadendClient(h.http, h.url("/"), "user", "secret")
        assertEquals(3, client.channels().size)
        val answered = List(h.server.requestCount) { h.server.takeRequest() }
        assertEquals("the challenge, then the answer", 2, answered.size)
        val auth = answered[1].getHeader("Authorization").orEmpty()
        assertTrue(auth, auth.startsWith("Digest ") && auth.contains("""username="user"""") && auth.contains("response="))
        assertTrue(auth, auth.contains("""uri="/api/channel/grid?start=0&limit=1000""""))

        assertEquals("The News", client.listRecordings().single().title)
        assertEquals("dvr-2", client.scheduleRecording(42))
        val booked = List(h.server.requestCount - 2) { h.server.takeRequest().path.orEmpty() }
        assertTrue(booked.toString(), booked.any { it.startsWith("/api/dvr/entry/create_by_event?event_id=42") })
    }

    @Test
    fun aLoginTheServerRefusesSaysSo() {
        h.server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                MockResponse().setResponseCode(401)
                    .setHeader("WWW-Authenticate", """Digest realm="tvheadend", nonce="abc123", qop="auth", algorithm=MD5""")
        }
        try {
            TvheadendClient(h.http, h.url("/"), "user", "wrong").channels()
            fail("loaded with a refused login")
        } catch (e: SyncException) {
            assertTrue(e.message, e.message!!.contains("username and password"))
        }
    }

    @Test
    fun channelsSyncInTheirTagsAndTheGuideLoadsWithTheLogin() = runBlocking {
        requireDigest(
            mapOf(
                "/api/channeltag/grid" to tagsJson,
                "/api/channel/grid" to channelsJson,
                "/xmltv/channels" to """<?xml version="1.0" encoding="UTF-8"?><tv>
                    <channel id="uuid-1"><display-name>News One</display-name></channel>
                    <programme start="20261023093000 +0000" stop="20261023103000 +0000" channel="uuid-1"><title>Morning News</title></programme>
                    </tv>""",
            ),
        )
        val repo = h.repo()
        val id = repo.addTvheadend("Home", h.url("/"), "user", "secret")
        val added = h.db.playlists().get(id)!!
        assertEquals(PlaylistType.TVHEADEND, added.type)
        assertEquals("the login in the Xtream columns", "user" to "secret", added.xtreamUser to added.xtreamPass)
        assertEquals(false to false, added.loadMovies to added.loadSeries)

        val result = h.playlistSyncer().sync(id)
        assertEquals("one disabled channel left out", 1, result.skipped)
        assertTrue(result.detectedEpgUrl, result.detectedEpgUrl!!.endsWith("/xmltv/channels"))
        val rows = h.db.channels().allInPlaylist(id)
        assertEquals(listOf("News One", "News One", "Film Four"), rows.map { it.name })
        assertEquals(listOf("News", "Sport", null), rows.map { it.groupName })
        assertEquals(listOf("h:uuid-1", "h:uuid-1@tag-sport", "h:uuid-3"), rows.map { it.stableKey })
        assertEquals(2, rows[0].number)
        assertEquals("uuid-1", rows[0].tvgId)
        assertTrue(rows[0].streamUrl, rows[0].streamUrl.contains("user:secret@") && rows[0].streamUrl.endsWith("/stream/channel/uuid-1"))
        assertEquals(
            "the Basic header the player sends",
            "Basic dXNlcjpzZWNyZXQ=",
            app.tiviate.core.m3u.StoredHeaders.decode(rows[0].headers)["Authorization"],
        )
        assertTrue(rows[0].logoUrl, rows[0].logoUrl!!.contains("user:secret@") && rows[0].logoUrl!!.endsWith("/imagecache/7"))

        h.epgSyncer().syncForPlaylist(id)
        val news = rows.first()
        val ref = h.db.channels().allInPlaylist(id).first { it.stableKey == news.stableKey }.epgRef
        assertTrue("linked by uuid: $ref", ref.orEmpty().endsWith(":uuid-1"))
        assertEquals(listOf("Morning News"), h.db.epg().programmesFor(listOf(ref!!), 0, Long.MAX_VALUE).map { it.title })

        repo.updateTvheadend(id, "Home", "192.168.1.10", "user2", "secret2")
        val edited = h.db.playlists().get(id)!!
        assertEquals("http://192.168.1.10:9981", edited.url)
        assertEquals("the old guide link goes with the old server", null, edited.detectedEpgUrl)
    }

    @Test
    fun signalReadingMatchesThePlayingChannel() {
        val subs = """{"entries":[{"channel":"翡翠台","service":"DVB-T #0/HK/602MHz/翡翠台","state":"Running"}]}"""
        val inputs = """{"entries":[
            {"input":"Other : DVB-T #1","stream":"586MHz in HK","subs":1,"signal":1000,"signal_scale":1,"snr":1000,"snr_scale":1},
            {"input":"Tuner : DVB-T #0","stream":"602MHz in HK","subs":1,"signal":65535,"signal_scale":1,"snr":27900,"snr_scale":2}]}"""
        val sig = TvheadendClient.parseSignal(subs, inputs, "翡翠台")!!
        assertEquals(602.0, sig.frequencyMHz!!, 0.0)
        assertEquals(100, sig.signalPercent)
        assertEquals(27.9, sig.snrDb!!, 0.001)
        assertNull(TvheadendClient.parseSignal(subs, inputs, "Other"))
    }
}
