package app.tiviate.data

import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

class PhoneLinkTest {
    private val received = LinkedBlockingQueue<Map<String, String>>()
    private val link = PhoneLink(PhoneLink.Form.PLAYLIST) { received.add(it) }
    private val http = OkHttpClient()
    private val loopback: java.net.InetAddress = java.net.InetAddress.getLoopbackAddress()

    @After
    fun tearDown() = link.stop()

    private fun base() = "http://127.0.0.1:${link.port}"

    private fun send(vararg fields: Pair<String, String>): Int {
        val body = FormBody.Builder().apply { fields.forEach { (k, v) -> add(k, v) } }.build()
        return http.newCall(Request.Builder().url(base() + "/send").post(body).build()).execute().use { it.code }
    }

    @Test
    fun thePhonePageAsksForTheCodeAndThePlaylist() {
        assertTrue(link.start(8765..8775, loopback))
        assertTrue(link.port in 8765..8775)
        val page = http.newCall(Request.Builder().url(base() + "/?code=1234").build()).execute().use { it.body!!.string() }
        assertTrue(page.contains("name=\"code\""))
        assertTrue(page.contains("Xtream") && page.contains("M3U"))
    }

    /** Reddit (ImmediateArm7686): a Stalker portal sent from the phone never reached the TV; the page had no place for it. */
    @Test
    fun thePhonePageTakesAStalkerPortal() {
        assertTrue(link.start(8765..8775, loopback))
        val page = http.newCall(Request.Builder().url(base() + "/?code=1234").build()).execute().use { it.body!!.string() }
        assertTrue("a Stalker choice", page.contains("value=\"stalker\""))
        assertTrue("its portal and MAC fields", page.contains("name=\"portal\"") && page.contains("name=\"mac\""))
        assertTrue("shown when chosen", page.contains("'stalker'"))
    }

    @Test
    fun onlyTheRightCodeIsAccepted() {
        assertTrue(link.start(8765..8775, loopback))
        assertEquals(403, send("code" to ("000000".takeIf { it != link.code.value } ?: "111111"), "type" to "xtream"))
        assertTrue(received.isEmpty())
        assertEquals(200, send("code" to link.code.value, "type" to "xtream", "server" to "http://p.example:8080", "username" to "u", "password" to "p w&x"))
        val fields = received.poll(5, TimeUnit.SECONDS)!!
        assertEquals("xtream", fields["type"])
        assertEquals("p w&x", fields["password"])
        assertTrue("code" !in fields)
    }

    /** Guessing: after 5 wrong codes the TV shows a new one. */
    @Test
    fun wrongCodesChangeTheCode() {
        assertTrue(link.start(8765..8775, loopback))
        val first = link.code.value
        repeat(5) { send("code" to (if (first == "9999") "8888" else "9999")) }
        assertNotEquals(first, link.code.value)
    }

    /**
     * A code the viewer chose in Settings (Fixed code, GitHub #140): the TV keeps it, and wrong codes still lock
     * every code out for a while, as with a random one.
     */
    @Test
    fun aFixedCodeStaysThroughWrongCodes() {
        val now = AtomicLong(5_000)
        val fixed = PhoneLink(PhoneLink.Form.PLAYLIST, fixedCode = "123456", clock = { now.get() }) { received.add(it) }
        assertTrue(fixed.start(0..0, loopback))
        try {
            assertEquals("123456", fixed.code.value)
            fun post(vararg fields: Pair<String, String>) = http.newCall(
                Request.Builder().url("http://127.0.0.1:${fixed.port}/send")
                    .post(FormBody.Builder().apply { fields.forEach { (k, v) -> add(k, v) } }.build()).build(),
            ).execute().use { it.code to it.body.string() }
            repeat(5) { assertEquals(403, post("code" to "000000").first) }
            assertEquals("the code stays as the viewer set it", "123456", fixed.code.value)
            val (status, body) = post("code" to "123456")
            assertEquals("the right code is refused while locked", 429, status)
            assertTrue("the page is told how long to wait", "\"wait\":30" in body)
            now.addAndGet(30_000)
            assertEquals("the right code works once the wait is over", 200, post("code" to "123456", "type" to "xtream").first)
            assertEquals("xtream", received.poll(5, TimeUnit.SECONDS)!!["type"])
        } finally {
            fixed.stop()
        }
    }

    /** The phone's page takes a code as long as the viewer's (6+ digits), not 4. */
    @Test
    fun aFixedCodePageTakesItsLength() {
        val fixed = PhoneLink(PhoneLink.Form.PLAYLIST, fixedCode = "123456") {}
        assertTrue(fixed.start(0..0, loopback))
        try {
            val page = http.newCall(Request.Builder().url("http://127.0.0.1:${fixed.port}/").build()).execute().use { it.body!!.string() }
            assertTrue("the page lets all 6 digits be typed", page.contains("'maxlength', '6'"))
        } finally {
            fixed.stop()
        }
    }

    /** A server on any free port with a clock the test moves, so the lock is checked without waiting for it. */
    private val now = AtomicLong(5_000)
    private val guarded = PhoneLink(PhoneLink.Form.PLAYLIST, clock = { now.get() }) { received.add(it) }

    private fun post(vararg fields: Pair<String, String>): Pair<Int, String> {
        val body = FormBody.Builder().apply { fields.forEach { (k, v) -> add(k, v) } }.build()
        return http.newCall(Request.Builder().url("http://127.0.0.1:${guarded.port}/send").post(body).build()).execute().use { it.code to it.body.string() }
    }

    private fun wrongCode() = if (guarded.code.value == "000000") "111111" else "000000"

    /** Guessing (6 digits): after 5 wrong codes every code is refused for a while, even the right one. */
    @Test
    fun wrongCodesLockOutEveryCodeForAWhile() {
        assertTrue(guarded.start(0..0, loopback))
        try {
            repeat(5) { assertEquals(403, post("code" to wrongCode()).first) }
            val (status, body) = post("code" to guarded.code.value, "type" to "xtream")
            assertEquals("the right code is refused while locked", 429, status)
            assertTrue("the page is told how long to wait", "\"wait\":30" in body)
            now.addAndGet(29_000)
            assertEquals(429, post("code" to guarded.code.value).first)
            assertTrue("nothing reached the TV", received.isEmpty())
            now.addAndGet(1_000)
            assertEquals("the right code works once the wait is over", 200, post("code" to guarded.code.value, "type" to "xtream").first)
            assertEquals("xtream", received.poll(5, TimeUnit.SECONDS)!!["type"])
        } finally {
            guarded.stop()
        }
    }

    /** Each lock is twice as long as the last, up to an hour: about 35 guesses in the first hour, then 5 an hour. */
    @Test
    fun guessesPerHourStayFew() {
        assertTrue(guarded.start(0..0, loopback))
        try {
            val end = now.get() + 3_600_000
            var guesses = 0
            for (i in 0 until 200) {
                if (now.get() >= end) break
                val (status, body) = post("code" to wrongCode())
                if (status == 429) now.addAndGet(Regex("\"wait\":(\\d+)").find(body)!!.groupValues[1].toLong() * 1_000) else guesses++
            }
            assertEquals(35, guesses)
        } finally {
            guarded.stop()
        }
    }

    /** Guesses sent at the same moment still get only 5 tries at a code. */
    @Test
    fun guessesAtOnceStillGetFiveTries() {
        assertTrue(guarded.start(0..0, loopback))
        val pool = Executors.newFixedThreadPool(20)
        try {
            val wrong = wrongCode()
            val answers = (1..20).map { pool.submit<Int> { post("code" to wrong).first } }.map { it.get(10, TimeUnit.SECONDS) }
            assertEquals(5, answers.count { it == 403 })
            assertEquals(15, answers.count { it == 429 })
        } finally {
            pool.shutdownNow()
            guarded.stop()
        }
    }

    /** While locked every code is refused, so the TV answers at once instead of first reading (up to 40 MB of) a body. */
    @Test
    fun aLockedTvAnswersBeforeReadingTheBody() {
        assertTrue(guarded.start(0..0, loopback))
        try {
            repeat(5) { assertEquals(403, post("code" to wrongCode()).first) }
            java.net.Socket("127.0.0.1", guarded.port).use { s ->
                s.soTimeout = 5_000
                val started = System.nanoTime()
                s.getOutputStream().apply { write("POST /send HTTP/1.1\r\nHost: 127.0.0.1\r\nContent-Length: 40000000\r\n\r\n".toByteArray()); flush() }
                val status = s.getInputStream().bufferedReader().readLine()
                assertEquals("HTTP/1.1 429 Too Many Requests", status)
                assertTrue("answered promptly", System.nanoTime() - started < 3_000_000_000L)
            }
            now.addAndGet(30_000)
            assertEquals("the count of wrong codes is unchanged", 403, post("code" to wrongCode()).first)
        } finally {
            guarded.stop()
        }
    }

    /** The real user: a typo, then the right code, goes straight through and keeps the code on the TV. */
    @Test
    fun aTypoThenTheRightCodeGoesThrough() {
        assertTrue(guarded.start(0..0, loopback))
        try {
            val code = guarded.code.value
            assertEquals(403, post("code" to wrongCode()).first)
            assertEquals(200, post("code" to code, "type" to "m3u").first)
            assertEquals(code, guarded.code.value)
            assertFalse(received.poll(5, TimeUnit.SECONDS).isNullOrEmpty())
        } finally {
            guarded.stop()
        }
    }


    /** X-04: binds only the given (home-network) address, 6-digit random code, Host/Origin checked. */
    @Test
    fun bindsLocallyWithSixDigitCodeAndHostOriginChecks() {
        assertEquals(6, link.code.value.length)
        assertTrue(link.code.value.all { it.isDigit() })
        assertFalse("no bind address, no wildcard fallback", PhoneLink(PhoneLink.Form.PLAYLIST) {}.start(0..0, null))
        assertTrue(link.start(0..0, loopback))
        // A rebinding page's Host / Origin are refused before the code is even compared.
        val badHost = http.newCall(Request.Builder().url(base() + "/").header("Host", "evil.example").build())
            .execute().use { it.code }
        assertEquals(403, badHost)
        val badOrigin = http.newCall(
            Request.Builder().url(base() + "/send")
                .header("Origin", "http://evil.example")
                .post(FormBody.Builder().add("code", link.code.value).add("type", "xtream").build()).build(),
        ).execute().use { it.code }
        assertEquals(403, badOrigin)
        assertTrue("nothing reached the TV", received.isEmpty())
        // The phone's own page (local Host, same-site Origin) still works.
        val ok = http.newCall(
            Request.Builder().url(base() + "/send")
                .header("Origin", base())
                .post(FormBody.Builder().add("code", link.code.value).add("type", "xtream").build()).build(),
        ).execute().use { it.code }
        assertEquals(200, ok)
    }

    @Test
    fun formsAreDecoded() {
        assertEquals(mapOf("a" to "x y", "b" to "é&=", "c" to ""), PhoneLink.parseForm("a=x+y&b=%C3%A9%26%3D&c="))
    }

    /** Organise from your phone (0.7.4): the page's questions go to the TV only with the right code. */
    @Test
    fun theOrganiserAnswersOnlyWithTheRightCode() {
        val asked = LinkedBlockingQueue<Map<String, String>>()
        val organiser = PhoneLink(PhoneLink.Form.ORGANISE, onAsk = { f -> asked.add(f); """{"groups":[]}""" }) {}
        assertTrue(organiser.start(8765..8775, loopback))
        try {
            fun ask(code: String) = http.newCall(
                Request.Builder().url("http://127.0.0.1:${organiser.port}/api").post(FormBody.Builder().add("code", code).add("action", "groups").build()).build(),
            ).execute().use { it.code to it.body.string() }
            val wrong = if (organiser.code.value == "000000") "111111" else "000000"
            assertEquals(403, ask(wrong).first)
            assertTrue("nothing asked of the TV", asked.isEmpty())
            assertEquals(200 to """{"groups":[]}""", ask(organiser.code.value))
            assertEquals(mapOf("action" to "groups"), asked.poll(2, TimeUnit.SECONDS))
            val page = http.newCall(Request.Builder().url("http://127.0.0.1:${organiser.port}/").build()).execute().use { it.body.string() }
            assertTrue("its own page", "/api" in page && "Download backup" in page)
        } finally {
            organiser.stop()
        }
    }

    /** GitHub #140: an AI can discover what this screen offers, without the code (the document holds no data). */
    @Test
    fun theOpenApiDocumentDescribesThisPage() {
        assertTrue(link.start(0..0, loopback))
        val (status, body) = http.newCall(Request.Builder().url(base() + "/openapi.json").build())
            .execute().use { it.code to it.body.string() }
        assertEquals(200, status)
        val document = PhoneLinkApi.parseJson(body) as Map<*, *>
        assertEquals("3.0.3", document["openapi"])
        assertEquals("playlist", document["x-phone-form"])
        assertEquals(listOf("add_playlist"), document["x-mcp-tools"])
        val paths = (document["paths"] as Map<*, *>).keys
        assertTrue("/mcp" in paths && "/send" in paths)
        assertFalse("no /api on the playlist page", "/api" in paths)
    }

    private fun mcp(port: Int, code: String?, body: String): Pair<Int, String> {
        val request = Request.Builder().url("http://127.0.0.1:$port/mcp")
            .post(body.toRequestBody("application/json".toMediaType()))
        if (code != null) request.header("Authorization", "Bearer $code")
        return http.newCall(request.build()).execute().use { it.code to it.body.string() }
    }

    /** GitHub #140: MCP is gated by the same fixed code, and add_playlist hands the screen the form's fields. */
    @Test
    fun mcpNeedsTheCodeAndAddPlaylistReachesTheScreen() {
        val fixed = PhoneLink(PhoneLink.Form.PLAYLIST, fixedCode = "123456") { received.add(it) }
        assertTrue(fixed.start(0..0, loopback))
        try {
            val call = """{"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"add_playlist","arguments":{"type":"xtream","server":"http://p.example:8080","username":"u","password":"p w&x"}}}"""
            assertEquals("no code, no tool", 403, mcp(fixed.port, null, call).first)
            assertEquals("a wrong code, no tool", 403, mcp(fixed.port, "000000", call).first)
            assertTrue(received.isEmpty())

            val (initStatus, init) = mcp(
                fixed.port, "123456",
                """{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-03-26","capabilities":{},"clientInfo":{"name":"test","version":"1"}}}""",
            )
            assertEquals(200, initStatus)
            assertTrue(init.contains("\"protocolVersion\":\"2025-03-26\""))
            assertTrue(init.contains("add_playlist"))

            val (_, list) = mcp(fixed.port, "123456", """{"jsonrpc":"2.0","id":2,"method":"tools/list"}""")
            assertTrue(list.contains("\"name\":\"add_playlist\""))
            assertTrue(list.contains("\"inputSchema\""))

            val (callStatus, answer) = mcp(fixed.port, "123456", call)
            assertEquals(200, callStatus)
            assertTrue(answer.contains("\"isError\":false"))
            val fields = received.poll(5, TimeUnit.SECONDS)!!
            assertEquals("xtream", fields["type"])
            assertEquals("http://p.example:8080", fields["server"])
            assertEquals("p w&x", fields["password"])
            assertTrue("code" !in fields)

            // A playlist the screen would refuse is a tool error here, and nothing is sent.
            val (_, refused) = mcp(
                fixed.port, "123456",
                """{"jsonrpc":"2.0","id":4,"method":"tools/call","params":{"name":"add_playlist","arguments":{"type":"m3u","url":"ftp://x/list.m3u"}}}""",
            )
            assertTrue(refused.contains("\"isError\":true"))
            assertTrue(received.isEmpty())

            val (_, unknown) = mcp(
                fixed.port, "123456",
                """{"jsonrpc":"2.0","id":5,"method":"tools/call","params":{"name":"restore_setup","arguments":{}}}""",
            )
            assertTrue("no restore tool on this page", unknown.contains("-32602"))

            assertEquals(
                "a notification is taken with no answer",
                202, mcp(fixed.port, "123456", """{"jsonrpc":"2.0","method":"notifications/initialized"}""").first,
            )
            assertEquals(
                "no event stream to GET",
                405,
                http.newCall(Request.Builder().url("http://127.0.0.1:${fixed.port}/mcp").build()).execute().use { it.code },
            )
        } finally {
            fixed.stop()
        }
    }

    /** The organise tools run the same /api actions, booleans as the page's "1"/"0"; backup/restore stay off MCP. */
    @Test
    fun mcpOrganiseToolsRunTheApiActions() {
        val asked = LinkedBlockingQueue<Map<String, String>>()
        val organiser = PhoneLink(PhoneLink.Form.ORGANISE, onAsk = { f -> asked.add(f); """{"ok":true}""" }) {}
        assertTrue(organiser.start(0..0, loopback))
        try {
            val (_, list) = mcp(organiser.port, organiser.code.value, """{"jsonrpc":"2.0","id":1,"method":"tools/list"}""")
            assertTrue(list.contains("\"name\":\"list_groups\""))
            assertFalse("no backup or restore tool", list.contains("backup") || list.contains("restore"))
            val (status, answer) = mcp(
                organiser.port, organiser.code.value,
                """{"jsonrpc":"2.0","id":2,"method":"tools/call","params":{"name":"hide_group","arguments":{"name":"News","hidden":true}}}""",
            )
            assertEquals(200, status)
            assertTrue(answer.contains("\"isError\":false"))
            assertEquals(
                mapOf("action" to "hideGroup", "name" to "News", "hidden" to "1"),
                asked.poll(2, TimeUnit.SECONDS),
            )
        } finally {
            organiser.stop()
        }
    }

    /** The keys screen's tool hands the screen the same fields as its form. */
    @Test
    fun mcpSetApiKeysReachesTheScreen() {
        val keys = PhoneLink(PhoneLink.Form.KEYS, fixedCode = "123456") { received.add(it) }
        assertTrue(keys.start(0..0, loopback))
        try {
            val (status, answer) = mcp(
                keys.port, "123456",
                """{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"set_api_keys","arguments":{"tmdb":"k1","ai":"k2"}}}""",
            )
            assertEquals(200, status)
            assertTrue(answer.contains("\"isError\":false"))
            assertEquals(mapOf("tmdb" to "k1", "ai" to "k2"), received.poll(5, TimeUnit.SECONDS))
        } finally {
            keys.stop()
        }
    }
}
