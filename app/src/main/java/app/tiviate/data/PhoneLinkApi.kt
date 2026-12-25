package app.tiviate.data

/**
 * The machine-readable side of "Easier with your phone" (GitHub #140): `GET /openapi.json` describes
 * [PhoneLink], and `POST /mcp` speaks MCP (JSON-RPC 2.0, stateless: no session, no server-sent
 * events) so an AI assistant on the home network can set the TV up. Both live only while a phone
 * page is shown on the TV, and /mcp asks for the same code as the page, checked by [PhoneLink]
 * with its lockout, as an `Authorization: Bearer <code>` header (or `X-Tiviate-Code`, or `?code=`).
 *
 * The tools are the page's own handlers, nothing new: add_playlist and set_api_keys hand the screen
 * the same fields the form does, and the organise/ask tools run the same actions as /api. Which
 * tools exist depends on the screen that is open. Backup, restore and Wi-Fi sync stay off MCP:
 * they carry or replace the whole setup, credentials included, so they stay on the phone page the
 * viewer opened for them.
 *
 * JSON is read and written here rather than with org.json, so PhoneLink stays plain-JVM testable.
 * Values are Map<String, Any?> / List<Any?> / String / Double / Boolean / null.
 */
internal object PhoneLinkApi {

    /** The tools this page offers an AI, by the screen that is open. */
    fun toolNames(form: PhoneLink.Form, hasAsk: Boolean): List<String> =
        tools(form, if (hasAsk) ({ "{}" }) else null) {}.map { it.name }

    /**
     * One MCP request body answered: the HTTP status and the JSON-RPC answer, or null for a
     * notification (202, no body). The code was already checked by [PhoneLink].
     */
    fun mcp(
        body: String, form: PhoneLink.Form,
        onAsk: ((Map<String, String>) -> String)?, onReceive: (Map<String, String>) -> Unit,
    ): Pair<Int, String?> {
        val request = runCatching { parseJson(body) }.getOrNull() as? Map<*, *>
            ?: return 200 to rpcError(null, -32700, "Parse error: one JSON-RPC request object is expected.")
        val id = request["id"]
        val method = request["method"] as? String
            ?: return 200 to rpcError(id, -32600, "Invalid request: no method.")
        if ("id" !in request) return 202 to null // a notification (notifications/initialized and friends)
        val params = request["params"] as? Map<*, *> ?: emptyMap<String, Any?>()
        val tools = tools(form, onAsk, onReceive)
        return 200 to when (method) {
            "initialize" -> rpcResult(id, initialize(params, form, tools))
            "ping" -> rpcResult(id, emptyMap<String, Any?>())
            "tools/list" -> rpcResult(id, mapOf("tools" to tools.map { it.schema() }))
            "tools/call" -> callTool(id, params, tools, form)
            else -> rpcError(id, -32601, "Method not found: $method. This server offers initialize, ping, tools/list and tools/call.")
        }
    }

    private val PROTOCOL_VERSIONS = listOf("2024-11-05", "2025-03-26", "2025-06-18", "2025-11-25")

    private fun initialize(params: Map<*, *>, form: PhoneLink.Form, tools: List<Tool>): Map<String, Any?> {
        val asked = params["protocolVersion"] as? String
        return mapOf(
            "protocolVersion" to (asked?.takeIf { it in PROTOCOL_VERSIONS } ?: "2025-03-26"),
            "capabilities" to mapOf("tools" to mapOf("listChanged" to false)),
            "serverInfo" to mapOf("name" to "${app.tiviate.APP_NAME} phone link", "version" to "1"),
            "instructions" to "This is the ${form.name.lowercase()} phone page of ${app.tiviate.APP_NAME} on a TV, " +
                "open only while that screen is shown there. Tools act on the TV at once: " +
                (if (tools.isEmpty()) "this page offers no tools." else tools.joinToString(", ") { it.name } + ".") +
                " Ask the viewer for any playlist details or keys; never invent them, and tell the viewer to check the TV after a change.",
        )
    }

    private fun callTool(id: Any?, params: Map<*, *>, tools: List<Tool>, form: PhoneLink.Form): String {
        val name = params["name"] as? String
        val tool = tools.firstOrNull { it.name == name }
            ?: return rpcError(
                id, -32602,
                "Unknown tool: ${name ?: "(none)"}. The ${form.name.lowercase()} page offers: " +
                    tools.joinToString(", ") { it.name }.ifEmpty { "no tools" } + ".",
            )
        val arguments = params["arguments"] as? Map<*, *> ?: emptyMap<String, Any?>()
        val fields = arguments.entries.mapNotNull { (k, v) ->
            val key = k as? String ?: return@mapNotNull null
            if (key == "code" || v == null) null else key to fieldValue(key, v)
        }.toMap()
        val (text, isError) = runCatching { tool.run(fields) }
            .getOrElse { "Failed on the TV: ${it.message ?: it.javaClass.simpleName}" to true }
        return rpcResult(
            id,
            mapOf("content" to listOf(mapOf("type" to "text", "text" to text)), "isError" to isError),
        )
    }

    /** A tool argument as the form field the existing handlers take. */
    private fun fieldValue(key: String, value: Any): String = when (value) {
        is String -> value
        // The organiser's switches are "1"/"0", as its page sends them.
        is Boolean -> if (key == "hidden") (if (value) "1" else "0") else value.toString()
        is Double -> if (value == value.toLong().toDouble()) value.toLong().toString() else value.toString()
        else -> writeJson(value) // an object or list (a backup JSON, say) travels as its JSON text
    }

    private fun rpcResult(id: Any?, result: Any?): String =
        writeJson(mapOf("jsonrpc" to "2.0", "id" to id, "result" to result))

    private fun rpcError(id: Any?, code: Int, message: String): String =
        writeJson(mapOf("jsonrpc" to "2.0", "id" to id, "error" to mapOf("code" to code, "message" to message)))

    // --- The tools, per screen ---

    private class Property(val name: String, val type: String, val description: String, val enum: List<String>? = null)

    private class Tool(
        val name: String, val description: String,
        val properties: List<Property>, val required: List<String> = emptyList(),
        val readOnly: Boolean = false,
        /** The answer text, and whether it is an error the AI should act on. */
        val run: (Map<String, String>) -> Pair<String, Boolean>,
    ) {
        fun schema(): Map<String, Any?> = mapOf(
            "name" to name,
            "description" to description,
            "inputSchema" to mapOf(
                "type" to "object",
                "properties" to properties.associate { p ->
                    p.name to mutableMapOf<String, Any?>("type" to p.type, "description" to p.description)
                        .apply { p.enum?.let { put("enum", it) } }
                },
                "required" to required,
                "additionalProperties" to false,
            ),
            "annotations" to mapOf("readOnlyHint" to readOnly, "destructiveHint" to false, "openWorldHint" to false),
        )
    }

    private fun ok(text: String) = text to false
    private fun err(text: String) = text to true

    /** An /api answer that failed ({"error":...}) is a tool error, so the AI doesn't report success. */
    private fun askAnswer(answer: String): Pair<String, Boolean> {
        val parsed = runCatching { parseJson(answer) }.getOrNull() as? Map<*, *>
        return answer to (parsed?.containsKey("error") == true)
    }

    private fun tools(
        form: PhoneLink.Form,
        onAsk: ((Map<String, String>) -> String)?,
        onReceive: (Map<String, String>) -> Unit,
    ): List<Tool> {
        fun askTool(
            name: String, description: String, action: String,
            properties: List<Property>, required: List<String> = emptyList(), readOnly: Boolean = false,
        ) = Tool(name, description, properties, required, readOnly) { fields ->
            askAnswer(onAsk!!(fields + ("action" to action)))
        }

        return when (form) {
            PhoneLink.Form.PLAYLIST -> listOf(
                Tool(
                    "add_playlist",
                    "Add a playlist to the TV (Xtream Codes login, M3U link, M3U file text, or Stalker portal), " +
                        "as the Add playlist screen's phone page does. The playlist then loads on the TV.",
                    listOf(
                        Property("type", "string", "What is being sent.", listOf("xtream", "m3u", "file", "stalker")),
                        Property("server", "string", "xtream: the provider's address, as http://provider.example:8080"),
                        Property("username", "string", "xtream: the account's user."),
                        Property("password", "string", "xtream: the account's password."),
                        Property("url", "string", "m3u: the playlist address (http or https)."),
                        Property("m3u", "string", "file: the M3U file's whole text."),
                        Property("filename", "string", "file: the file's name, for the playlist's name."),
                        Property("portal", "string", "stalker: the portal address, as http://portal.example/c/"),
                        Property("mac", "string", "stalker: the MAC address, as 00:1A:79:12:34:56."),
                        Property("sn", "string", "stalker: the serial number (optional)."),
                        Property("device_id", "string", "stalker: the device ID (optional)."),
                        Property("name", "string", "The playlist's name (optional)."),
                    ),
                    required = listOf("type"),
                ) { fields ->
                    val type = fields["type"]?.trim()?.lowercase()
                    fun blank(key: String) = fields[key].isNullOrBlank()
                    val problem = when (type) {
                        "xtream" -> if (blank("server") || blank("username") || blank("password"))
                            "server, username and password are all required for xtream." else null
                        "m3u" -> if (fields["url"]?.trim()?.let { it.startsWith("http://") || it.startsWith("https://") } != true)
                            "url must start with http:// or https://." else null
                        "file" -> if (fields["m3u"]?.contains("#EXTINF") != true)
                            "m3u must be the text of an M3U playlist (with #EXTINF lines)." else null
                        "stalker" -> if (blank("portal") || blank("mac"))
                            "portal and mac are required for stalker." else null
                        else -> "type must be xtream, m3u, file or stalker."
                    }
                    if (problem != null) err(problem) else {
                        onReceive(fields + ("type" to type!!))
                        ok("Sent to the TV; the playlist loads there. Ask the viewer to check the TV.")
                    }
                },
            )
            PhoneLink.Form.KEYS -> listOf(
                Tool(
                    "set_api_keys",
                    "Save the viewer's own API keys on the TV, as the API keys screen's phone page does. " +
                        "Fields left out or empty stay as they are.",
                    listOf(
                        Property("tmdb", "string", "The TMDB key."),
                        Property("omdb", "string", "The OMDb key."),
                        Property("opensubtitles", "string", "The OpenSubtitles key."),
                        Property("ai", "string", "The AI service's key."),
                        Property("drive_id", "string", "The Google Drive client ID, for Sync."),
                        Property("drive_secret", "string", "The Google Drive client secret, for Sync."),
                    ),
                ) { fields ->
                    if (fields.values.all { it.isBlank() }) err("Give at least one key; empty fields change nothing.")
                    else {
                        onReceive(fields)
                        ok("Keys sent to the TV and saved there. Ask the viewer to check the TV.")
                    }
                },
            )
            PhoneLink.Form.GUIDE -> listOf(
                Tool(
                    "add_guide_link",
                    "Add a TV guide (XMLTV) link to the TV, as the EPG screen's phone page does.",
                    listOf(Property("guide", "string", "The guide address (http or https), e.g. https://example.com/guide.xml.gz")),
                    required = listOf("guide"),
                ) { fields ->
                    val link = (fields["guide"] ?: fields["url"]).orEmpty().trim()
                    if (!link.startsWith("http://", ignoreCase = true) && !link.startsWith("https://", ignoreCase = true)) {
                        err("guide must be an http:// or https:// address.")
                    } else {
                        onReceive(mapOf("guide" to link))
                        ok("Guide link sent to the TV; it loads with the next guide update.")
                    }
                },
            )
            PhoneLink.Form.ORGANISE -> if (onAsk == null) emptyList() else listOf(
                askTool(
                    "list_groups", "The active playlist's groups, with their labels, hidden state and channel counts.",
                    "groups", emptyList(), readOnly = true,
                ),
                askTool(
                    "hide_group", "Hide or show a group on the TV.",
                    "hideGroup",
                    listOf(
                        Property("name", "string", "The group's name, as list_groups gives it."),
                        Property("hidden", "boolean", "true hides it, false shows it."),
                    ),
                    required = listOf("name", "hidden"),
                ),
                askTool(
                    "rename_group", "Rename a group on the TV (empty label: its original name).",
                    "renameGroup",
                    listOf(
                        Property("name", "string", "The group's name, as list_groups gives it."),
                        Property("label", "string", "The new name shown on the TV."),
                    ),
                    required = listOf("name", "label"),
                ),
                askTool(
                    "move_group", "Move a group one place up (-1) or down (1) in the TV's list.",
                    "moveGroup",
                    listOf(
                        Property("name", "string", "The group's name, as list_groups gives it."),
                        Property("by", "integer", "-1 moves it up, 1 down."),
                    ),
                    required = listOf("name", "by"),
                ),
                askTool(
                    "list_channels", "A group's channels, hidden ones too, with their keys and favourite state.",
                    "channels",
                    listOf(Property("group", "string", "The group's name, as list_groups gives it.")),
                    required = listOf("group"), readOnly = true,
                ),
                askTool(
                    "hide_channel", "Hide or show a channel on the TV.",
                    "hideChannel",
                    listOf(
                        Property("key", "string", "The channel's key, as list_channels gives it."),
                        Property("hidden", "boolean", "true hides it, false shows it."),
                    ),
                    required = listOf("key", "hidden"),
                ),
                askTool(
                    "rename_channel", "Rename a channel on the TV (empty name: its original name).",
                    "renameChannel",
                    listOf(
                        Property("key", "string", "The channel's key, as list_channels gives it."),
                        Property("name", "string", "The new name shown on the TV."),
                    ),
                    required = listOf("key", "name"),
                ),
                askTool(
                    "toggle_favorite", "Make a channel a favourite, or undo that; the answer says which it is now.",
                    "favorite",
                    listOf(Property("key", "string", "The channel's key, as list_channels gives it.")),
                    required = listOf("key"),
                ),
                askTool(
                    "add_guide", "Add a TV guide (XMLTV) link to the TV.",
                    "addGuide",
                    listOf(Property("url", "string", "The guide address (http or https).")),
                    required = listOf("url"),
                ),
            )
            PhoneLink.Form.ASK -> if (onAsk == null) emptyList() else listOf(
                Tool(
                    "ask_assistant",
                    "Ask the TV's own assistant (it can play channels, change settings and answer about the app); " +
                        "its answer is shown on the TV too.",
                    listOf(Property("q", "string", "The question, in the viewer's words (1000 characters at most).")),
                    required = listOf("q"),
                ) { fields ->
                    val q = fields["q"].orEmpty().trim()
                    if (q.isEmpty()) err("q is required.") else askAnswer(onAsk(mapOf("action" to "ask", "q" to q)))
                },
            )
            // Wi-Fi sync is device to device; no tools for an AI (see the class note).
            PhoneLink.Form.SYNC -> emptyList()
            // A sync code is the key to the viewer's whole setup; joining is the viewer's own
            // act on the phone page, never an AI tool (like backup/restore and Wi-Fi sync).
            PhoneLink.Form.SYNC_CODE -> emptyList()
        }
    }

    // --- OpenAPI ---

    /** The OpenAPI 3 document for this page, as served at GET /openapi.json. */
    fun openApiJson(form: PhoneLink.Form, hasAsk: Boolean): String {
        val name = app.tiviate.APP_NAME
        val paths = linkedMapOf<String, Any?>(
            "/" to mapOf(
                "get" to mapOf(
                    "operationId" to "getPhonePage",
                    "summary" to "The phone page",
                    "parameters" to listOf(
                        mapOf(
                            "name" to "code", "in" to "query", "required" to false,
                            "description" to "Fills the code field in (the QR code on the TV carries it).",
                            "schema" to mapOf("type" to "string"),
                        ),
                    ),
                    "responses" to mapOf("200" to response("The page, in the TV's language.", "text/html")),
                ),
            ),
            "/send" to mapOf(
                "post" to mapOf(
                    "operationId" to "sendToTv",
                    "summary" to "Send a playlist, API keys or a guide link to the TV",
                    "description" to "On the playlist, keys and guide pages. The code travels in the form body. " +
                        "On the organise, ask and sync pages this is accepted but does nothing.",
                    "requestBody" to formBody("SendForm"),
                    "responses" to codeResponses("Taken; the TV shows it (a playlist then loads)."),
                ),
            ),
        )
        if (hasAsk) {
            paths["/api"] = mapOf(
                "post" to mapOf(
                    "operationId" to "runCommand",
                    "summary" to "Run a command on the TV (organise, ask or Wi-Fi sync pages)",
                    "description" to "The code and an action travel in the form body; the answer is the action's JSON. " +
                        "See docs/openapi.yaml in the project for every action and field.",
                    "requestBody" to formBody("ApiForm"),
                    "responses" to codeResponses("The action's JSON answer."),
                ),
            )
        }
        paths["/openapi.json"] = mapOf(
            "get" to mapOf(
                "operationId" to "getOpenApi",
                "summary" to "This document",
                "responses" to mapOf("200" to response("The OpenAPI document for the page that is open.", "application/json")),
            ),
        )
        paths["/mcp"] = mapOf(
            "post" to mapOf(
                "operationId" to "mcp",
                "summary" to "MCP (JSON-RPC 2.0) for AI assistants",
                "description" to "Stateless MCP: initialize, ping, tools/list and tools/call. The tools are the ones " +
                    "this screen offers (x-mcp-tools). The TV's code goes in an Authorization: Bearer header " +
                    "(or X-Tiviate-Code, or ?code=); wrong codes count towards the same lockout as the page. " +
                    "Notifications answer 202 with no body; there is no GET stream (405).",
                "security" to listOf(mapOf("PhoneCode" to emptyList<String>())),
                "requestBody" to mapOf(
                    "required" to true,
                    "content" to mapOf(
                        "application/json" to mapOf("schema" to mapOf("\$ref" to "#/components/schemas/McpRequest")),
                    ),
                ),
                "responses" to mapOf(
                    "200" to response("The JSON-RPC answer (a result, or an error object).", "application/json"),
                    "202" to mapOf("description" to "A notification was taken; no body."),
                    "403" to response("The code is not the one on the TV. Nothing was done.", "application/json"),
                    "413" to response("The body is over 40 MiB.", "application/json"),
                    "429" to response("Too many wrong codes; wait, then try again.", "application/json"),
                ),
            ),
            "get" to mapOf(
                "operationId" to "mcpNoStream",
                "summary" to "No server-sent events here",
                "responses" to mapOf("405" to response("MCP here is POST only.", "application/json")),
            ),
        )
        return writeJson(
            mapOf(
                "openapi" to "3.0.3",
                "info" to mapOf(
                    "title" to "$name phone link",
                    "version" to "1",
                    "description" to "The small HTTP API $name serves on the local network while a screen shows " +
                        "\"Easier with your phone\": the address and code are on the TV (first free port 8765-8775, " +
                        "only while that page is shown). This screen is the ${form.name.lowercase()} page. " +
                        "Writes ask for the code shown on the TV: 4 digits, or the fixed code (6+ digits) chosen in " +
                        "Settings. Five wrong codes lock every code out for 30 s, twice as long after each five more " +
                        "(up to an hour). Plain HTTP on the local network: use it only on a network you trust, " +
                        "and never forward the port to the internet.",
                ),
                "servers" to listOf(mapOf("url" to "/", "description" to "This TV, at the address it shows.")),
                "security" to emptyList<Any?>(),
                "x-phone-form" to form.name.lowercase(),
                "x-mcp-tools" to toolNames(form, hasAsk),
                "paths" to paths,
                "components" to mapOf(
                    "securitySchemes" to mapOf(
                        "PhoneCode" to mapOf(
                            "type" to "http", "scheme" to "bearer",
                            "description" to "The code shown on the TV (the fixed code, when one is set).",
                        ),
                    ),
                    "schemas" to schemas(hasAsk),
                ),
            ),
        )
    }

    private fun response(description: String, type: String): Map<String, Any?> = mapOf(
        "description" to description,
        "content" to mapOf(type to mapOf("schema" to mapOf("type" to if (type == "text/html") "string" else "object"))),
    )

    private fun formBody(schema: String): Map<String, Any?> = mapOf(
        "required" to true,
        "content" to mapOf(
            "application/x-www-form-urlencoded" to mapOf("schema" to mapOf("\$ref" to "#/components/schemas/$schema")),
        ),
    )

    private fun codeResponses(ok: String): Map<String, Any?> = mapOf(
        "200" to response(ok, "application/json"),
        "403" to response("The code is not the one on the TV. Nothing was done.", "application/json"),
        "413" to response("The body is over 40 MiB.", "application/json"),
        "429" to response("Too many wrong codes; the body says how long to wait.", "application/json"),
    )

    private fun schemas(hasAsk: Boolean): Map<String, Any?> {
        fun text(description: String) = mapOf("type" to "string", "description" to description)
        val schemas = linkedMapOf<String, Any?>(
            "Code" to mapOf(
                "type" to "string", "pattern" to "^[0-9]{4,12}$",
                "description" to "The code shown on the TV (4 digits, or the fixed code of 6+ digits).",
            ),
            "SendForm" to mapOf(
                "type" to "object",
                "required" to listOf("code"),
                "properties" to mapOf(
                    "code" to mapOf("\$ref" to "#/components/schemas/Code"),
                    "type" to mapOf(
                        "type" to "string", "enum" to listOf("xtream", "m3u", "file", "stalker"),
                        "description" to "Playlist page: what is being sent.",
                    ),
                    "server" to text("xtream: the provider's address."),
                    "username" to text("xtream: the account's user."),
                    "password" to text("xtream: the account's password."),
                    "url" to text("m3u: the playlist address (http or https)."),
                    "m3u" to text("file: the M3U file's text."),
                    "filename" to text("file: the picked file's name."),
                    "portal" to text("stalker: the portal address."),
                    "mac" to text("stalker: the MAC address."),
                    "sn" to text("stalker: the serial number (optional)."),
                    "device_id" to text("stalker: the device ID (optional)."),
                    "name" to text("The playlist's name (optional)."),
                    "tmdb" to text("Keys page: the TMDB key."),
                    "omdb" to text("Keys page: the OMDb key."),
                    "opensubtitles" to text("Keys page: the OpenSubtitles key."),
                    "ai" to text("Keys page: the AI service's key."),
                    "drive_id" to text("Keys page: the Google Drive client ID, for Sync."),
                    "drive_secret" to text("Keys page: the Google Drive client secret, for Sync."),
                    "guide" to text("Guide page: the guide (XMLTV) link."),
                    "sync_code" to text("Sync code page: the 16-character sync code (dashes and spaces allowed), for joining the setup of the viewer's other devices."),
                ),
            ),
            "McpRequest" to mapOf(
                "type" to "object",
                "required" to listOf("jsonrpc", "method"),
                "properties" to mapOf(
                    "jsonrpc" to mapOf("type" to "string", "enum" to listOf("2.0")),
                    "id" to mapOf("description" to "The request id (absent: a notification, answered 202)."),
                    "method" to mapOf(
                        "type" to "string",
                        "enum" to listOf("initialize", "ping", "tools/list", "tools/call", "notifications/initialized"),
                    ),
                    "params" to mapOf(
                        "type" to "object",
                        "description" to "initialize: protocolVersion, capabilities, clientInfo. " +
                            "tools/call: name and arguments, as tools/list describes them.",
                    ),
                ),
            ),
        )
        if (hasAsk) {
            schemas["ApiForm"] = mapOf(
                "type" to "object",
                "required" to listOf("code", "action"),
                "properties" to mapOf(
                    "code" to mapOf("\$ref" to "#/components/schemas/Code"),
                    "action" to text(
                        "Organise: groups, hideGroup, renameGroup, moveGroup, channels, hideChannel, renameChannel, " +
                            "favorite, backup, restore, addGuide. Ask: ask. Wi-Fi sync: sync_get, sync_put.",
                    ),
                ),
                "additionalProperties" to mapOf("type" to "string"),
            )
        }
        return schemas
    }

    // --- JSON, small and strict ---

    fun parseJson(text: String): Any? = JsonParser(text).parse()

    fun writeJson(value: Any?): String = StringBuilder().also { writeJson(it, value) }.toString()

    private fun writeJson(out: StringBuilder, value: Any?) {
        when (value) {
            null -> out.append("null")
            is String -> writeJsonString(out, value)
            is Boolean -> out.append(value)
            is Int, is Long -> out.append(value)
            is Double -> out.append(
                if (value == value.toLong().toDouble() && kotlin.math.abs(value) < 1e15) value.toLong().toString()
                else value.toString(),
            )
            is Map<*, *> -> {
                out.append('{')
                var first = true
                for ((k, v) in value) {
                    if (!first) out.append(',')
                    first = false
                    writeJsonString(out, k.toString())
                    out.append(':')
                    writeJson(out, v)
                }
                out.append('}')
            }
            is List<*> -> {
                out.append('[')
                value.forEachIndexed { i, v -> if (i > 0) out.append(','); writeJson(out, v) }
                out.append(']')
            }
            else -> writeJsonString(out, value.toString())
        }
    }

    private fun writeJsonString(out: StringBuilder, text: String) {
        out.append('"')
        for (c in text) {
            when (c) {
                '"' -> out.append("\\\"")
                '\\' -> out.append("\\\\")
                '\n' -> out.append("\\n")
                '\r' -> out.append("\\r")
                '\t' -> out.append("\\t")
                '\b' -> out.append("\\b")
                '\u000C' -> out.append("\\f")
                else -> if (c < ' ') out.append("\\u%04x".format(c.code)) else out.append(c)
            }
        }
        out.append('"')
    }

    private class JsonParser(private val text: String) {
        private var at = 0

        fun parse(): Any? {
            val value = value(0)
            skipSpace()
            require(at == text.length) { "trailing characters" }
            return value
        }

        private fun skipSpace() {
            while (at < text.length && text[at] in " \t\n\r") at++
        }

        private fun peek(): Char {
            skipSpace()
            require(at < text.length) { "unexpected end" }
            return text[at]
        }

        private fun value(depth: Int): Any? {
            require(depth <= 100) { "too deeply nested" }
            return when (peek()) {
                '{' -> {
                    at++
                    val map = LinkedHashMap<String, Any?>()
                    if (peek() == '}') { at++; return map }
                    while (true) {
                        val key = string()
                        require(peek() == ':') { "expected :" }
                        at++
                        map[key] = value(depth + 1)
                        when (peek()) {
                            ',' -> at++
                            '}' -> { at++; return map }
                            else -> throw IllegalArgumentException("expected , or }")
                        }
                    }
                }
                '[' -> {
                    at++
                    val list = mutableListOf<Any?>()
                    if (peek() == ']') { at++; return list }
                    while (true) {
                        list.add(value(depth + 1))
                        when (peek()) {
                            ',' -> at++
                            ']' -> { at++; return list }
                            else -> throw IllegalArgumentException("expected , or ]")
                        }
                    }
                }
                '"' -> string()
                't' -> literal("true", true)
                'f' -> literal("false", false)
                'n' -> literal("null", null)
                else -> number()
            }
        }

        private fun literal(word: String, value: Any?): Any? {
            require(text.startsWith(word, at)) { "bad literal" }
            at += word.length
            return value
        }

        private fun number(): Double {
            val start = at
            while (at < text.length && text[at] in "-+0123456789.eE") at++
            return text.substring(start, at).toDoubleOrNull()
                ?: throw IllegalArgumentException("bad number")
        }

        private fun string(): String {
            require(peek() == '"') { "expected a string" }
            at++
            val out = StringBuilder()
            while (true) {
                require(at < text.length) { "unterminated string" }
                when (val c = text[at++]) {
                    '"' -> return out.toString()
                    '\\' -> {
                        require(at < text.length) { "unterminated escape" }
                        when (val e = text[at++]) {
                            '"', '\\', '/' -> out.append(e)
                            'b' -> out.append('\b')
                            'f' -> out.append('\u000C')
                            'n' -> out.append('\n')
                            'r' -> out.append('\r')
                            't' -> out.append('\t')
                            'u' -> {
                                require(at + 4 <= text.length) { "bad unicode escape" }
                                val hex = text.substring(at, at + 4)
                                out.append(hex.toIntOrNull(16)?.toChar()
                                    ?: throw IllegalArgumentException("bad unicode escape"))
                                at += 4
                            }
                            else -> throw IllegalArgumentException("bad escape: $e")
                        }
                    }
                    else -> out.append(c)
                }
            }
        }
    }
}
