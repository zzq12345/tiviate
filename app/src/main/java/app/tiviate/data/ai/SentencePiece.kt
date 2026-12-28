package app.tiviate.data.ai

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream

/**
 * SentencePiece unigram tokenizer, pure Kotlin/JVM (only `java.*`), written for the OPUS-MT
 * (Marian) English→Chinese models whose `source.spm` / `target.spm` are SentencePiece
 * `ModelProto` protobufs and whose `vocab.json` maps piece text to token id.
 *
 * Why hand-rolled instead of a tokenizer library:
 * - The reference SentencePiece is a C++ library; on Android that means shipping a JNI `.so`
 *   per ABI (this app still targets armeabi-v7a boxes such as the N1), growing the APK and the
 *   build for what is, at inference time, a small stable algorithm.
 * - The pure-JVM tokenizer libraries are mostly BPE/WordPiece oriented or drag in a large
 *   dependency tree; none is a drop-in unigram SentencePiece reader.
 * - What we actually need is a narrow subset: read the piece list with scores out of the
 *   protobuf, run unigram Viterbi encoding, and detokenize generated pieces. The protobuf
 *   wire format is stable and simple enough to parse directly, and the model files are
 *   already downloaded by the caller, so no native code and no extra dependency is needed.
 *
 * What is implemented:
 * - Minimal protobuf wire-format parsing of `ModelProto`: field 1 is the repeated
 *   `SentencePiece` message (field 1 = piece string, field 2 = score float,
 *   field 3 = type enum). Every other field (trainer/normalizer specs, self-test data, …)
 *   is skipped by wire type, so unknown/future fields do not break parsing. Malformed input
 *   throws [IOException] with the offset and field involved.
 * - Unigram Viterbi encoding: the input is whitespace-normalized, a dummy prefix `▁`
 *   (U+2581) is added and remaining spaces become `▁`, then the maximum-total-score
 *   segmentation over NORMAL / USER_DEFINED pieces is found. Piece lookup uses a compact
 *   trie frozen into flat arrays, so encoding a ≤220-char subtitle line is
 *   O(chars × max piece length) with a small constant and the model itself stays light
 *   enough for a 1 GB box.
 * - Detokenization: `▁` back to space, byte pieces (`<0xXX>`) decoded as UTF-8, control
 *   pieces dropped, and a simple cleanup of spaces around CJK text/punctuation.
 *
 * Marian/OPUS conventions: [encode] adds **no BOS** and **no EOS**; appending the EOS id
 * (and any language tag) is the caller's job, as is mapping pieces through `vocab.json`
 * (see [encodeIds]).
 *
 * Known simplifications / risks:
 * - The normalizer's `precompiled_charsmap` (SentencePiece's NFKC-like character mapping
 *   stored in the model) is **not** applied. Full-width letters, ligatures, compatibility
 *   characters or decomposed accents therefore tokenize differently from the reference
 *   tokenizer (often as unknown/byte pieces) instead of being folded first. Plain ASCII /
 *   common CJK subtitle text is unaffected. If a model turns out to need it, the caller can
 *   pre-normalize with `java.text.Normalizer` (NFKC) before calling [encode].
 * - No lower-casing: OPUS en→zh source models are case-sensitive; if a future model card
 *   says otherwise, lower-case in the caller.
 * - USER_DEFINED pieces compete by score like NORMAL pieces; reference SentencePiece gives
 *   them longest-match priority. OPUS single-pair models rarely contain any.
 * - No sampling / n-best / BPE: unigram argmax only, which is what Marian inference uses.
 *
 * Instances are immutable after construction and safe to share between threads; [encode]
 * only allocates per-call arrays sized by the input.
 */
class SentencePiece private constructor(
    /** All pieces in model order; the index is the piece id inside the `.spm` file. */
    val pieces: List<Piece>,
) {

    /** One `SentencePiece` message: surface form, unigram log-score and [type]. */
    data class Piece(val text: String, val score: Float, val type: Int)

    // Compact trie over the matchable pieces (NORMAL + USER_DEFINED), frozen into flat
    // arrays: node i owns edges [nodeEdgeStart[i], nodeEdgeStart[i+1]) in edgeChar /
    // edgeTarget, sorted by char for binary search. terminalScore[i] is NaN when no piece
    // ends at node i. This avoids one HashMap per node, which for a 32k–65k piece OPUS
    // vocab would cost far more heap than a low-end box should spend on a tokenizer.
    private val nodeEdgeStart: IntArray
    private val edgeChar: CharArray
    private val edgeTarget: IntArray
    private val terminalScore: FloatArray
    private val terminalPiece: Array<String?>
    private val maxPieceLength: Int

    /** Text of the first UNKNOWN piece (type 2), or `"<unk>"` when the model has none. */
    val unknownPieceText: String

    // Byte-fallback pieces by byte value: "<0xC3>" (type 6) -> 0xC3. Empty for models
    // trained without byte_fallback (the usual OPUS case).
    private val bytePieceByValue: Map<Int, String>

    // Score given to an unknown character node: SentencePiece uses min_score - 10
    // (kUnkPenalty), so a real piece almost always beats going unknown.
    private val unknownScore: Double

    // Piece text -> type, for dropping CONTROL/UNUSED pieces while detokenizing.
    private val typeByPiece: Map<String, Int>

    init {
        // Dedupe matchable pieces keeping the best score; empty/control/unknown/byte pieces
        // never match literal input text.
        val matchable = HashMap<String, Float>()
        var minScore = Float.POSITIVE_INFINITY
        var unknownText: String? = null
        val bytePieces = HashMap<Int, String>()
        val types = HashMap<String, Int>()
        for (piece in pieces) {
            if (piece.text.isNotEmpty() && piece.text !in types) types[piece.text] = piece.type
            when (piece.type) {
                TYPE_NORMAL, TYPE_USER_DEFINED -> {
                    if (piece.text.isEmpty()) continue
                    val prev = matchable[piece.text]
                    if (prev == null || piece.score > prev) matchable[piece.text] = piece.score
                    if (piece.score < minScore) minScore = piece.score
                }
                TYPE_UNKNOWN -> if (unknownText == null && piece.text.isNotEmpty()) {
                    unknownText = piece.text
                }
                TYPE_BYTE -> parseBytePiece(piece.text)?.let { bytePieces[it] = piece.text }
                else -> Unit // CONTROL / UNUSED / future types: never matched, never emitted.
            }
        }
        unknownPieceText = unknownText ?: "<unk>"
        bytePieceByValue = bytePieces
        typeByPiece = types
        unknownScore = if (minScore.isFinite()) minScore.toDouble() - UNK_PENALTY else -UNK_PENALTY

        // Build the trie with transient maps, then freeze it into flat arrays.
        val children = ArrayList<HashMap<Char, Int>>()
        val termScore = ArrayList<Float>()
        val termPiece = ArrayList<String?>()
        children.add(HashMap()); termScore.add(Float.NaN); termPiece.add(null) // node 0 = root
        var longest = 0
        for ((text, score) in matchable) {
            if (text.length > longest) longest = text.length
            var node = 0
            for (c in text) {
                val next = children[node][c]
                node = if (next != null) {
                    next
                } else {
                    val created = children.size
                    children[node][c] = created
                    children.add(HashMap()); termScore.add(Float.NaN); termPiece.add(null)
                    created
                }
            }
            termScore[node] = score
            termPiece[node] = text
        }
        maxPieceLength = longest
        val nodeCount = children.size
        nodeEdgeStart = IntArray(nodeCount + 1)
        var edgeCount = 0
        for (i in 0 until nodeCount) {
            nodeEdgeStart[i] = edgeCount
            edgeCount += children[i].size
        }
        nodeEdgeStart[nodeCount] = edgeCount
        edgeChar = CharArray(edgeCount)
        edgeTarget = IntArray(edgeCount)
        for (i in 0 until nodeCount) {
            var at = nodeEdgeStart[i]
            for ((c, target) in children[i].entries.sortedBy { it.key }) {
                edgeChar[at] = c
                edgeTarget[at] = target
                at++
            }
        }
        terminalScore = FloatArray(nodeCount) { termScore[it] }
        terminalPiece = Array(nodeCount) { termPiece[it] }
    }

    /**
     * Encodes [text] into pieces (no BOS/EOS added; see class doc).
     *
     * Unknown characters: following reference SentencePiece, an unknown node is only
     * offered at a position where no single-character piece matches, so known characters
     * (including the `▁` word marker) are never swallowed into an unknown run. When the
     * model has byte-fallback pieces covering the character's UTF-8 bytes, the character
     * is emitted as those `<0xXX>` pieces (lossless, and present in `vocab.json` for such
     * models); otherwise a run of consecutive unknown characters collapses into a single
     * [unknownPieceText] piece, matching SentencePiece's merged-unknown output.
     */
    fun encode(text: String): List<String> {
        val normalized = normalize(text)
        if (normalized.isEmpty()) return emptyList()
        val n = normalized.length
        val best = DoubleArray(n + 1) { Double.NEGATIVE_INFINITY }
        val prevPos = IntArray(n + 1) { -1 }
        val prevPiece = arrayOfNulls<String>(n + 1) // null segment = unknown character
        best[0] = 0.0

        for (pos in 0 until n) {
            val base = best[pos]
            if (base == Double.NEGATIVE_INFINITY) continue
            val codePoint = normalized.codePointAt(pos)
            val charLen = Character.charCount(codePoint)

            // Walk the trie for every piece starting at pos, remembering whether a
            // single-character piece exists (it suppresses the unknown node).
            var node = 0
            var hasSingleCharPiece = false
            val limit = minOf(n, pos + maxPieceLength)
            var end = pos
            while (end < limit) {
                node = childOf(node, normalized[end]) ?: break
                end++
                val score = terminalScore[node]
                if (!score.isNaN()) {
                    if (end - pos == charLen) hasSingleCharPiece = true
                    val candidate = base + score
                    // >= (within epsilon) prefers the longer piece on an exact tie,
                    // which keeps token counts down and the result deterministic.
                    if (candidate >= best[end] - EPSILON) {
                        best[end] = candidate
                        prevPos[end] = pos
                        prevPiece[end] = terminalPiece[node]
                    }
                }
            }

            if (!hasSingleCharPiece) {
                val endUnknown = pos + charLen
                val candidate = base + unknownScore
                if (candidate > best[endUnknown] + EPSILON) {
                    best[endUnknown] = candidate
                    prevPos[endUnknown] = pos
                    prevPiece[endUnknown] = null
                }
            }
        }
        check(best[n] != Double.NEGATIVE_INFINITY) { "SentencePiece: no segmentation for input" }

        // Backtrack into segments, then expand unknown characters.
        val segments = ArrayList<String?>() // piece text, or null + unknown substring below
        val unknownText = ArrayList<String?>()
        var at = n
        while (at > 0) {
            val from = prevPos[at]
            check(from >= 0) { "SentencePiece: broken backpointer at $at" }
            val piece = prevPiece[at]
            segments.add(piece)
            unknownText.add(if (piece == null) normalized.substring(from, at) else null)
            at = from
        }
        val out = ArrayList<String>(segments.size)
        var pendingUnknown = false
        for (i in segments.size - 1 downTo 0) {
            val piece = segments[i]
            if (piece != null) {
                if (pendingUnknown) {
                    out.add(unknownPieceText)
                    pendingUnknown = false
                }
                out.add(piece)
            } else {
                val bytePieces = bytePiecesFor(unknownText[i]!!)
                if (bytePieces != null) {
                    if (pendingUnknown) {
                        out.add(unknownPieceText)
                        pendingUnknown = false
                    }
                    out.addAll(bytePieces)
                } else {
                    pendingUnknown = true // merge the whole unknown run into one piece
                }
            }
        }
        if (pendingUnknown) out.add(unknownPieceText)
        return out
    }

    /**
     * [encode] plus id mapping through the model's `vocab.json` ([vocab] is piece -> id).
     * A piece missing from [vocab] (should not happen for a matched `.spm`/`vocab.json`
     * pair) maps to [unkId]. No BOS/EOS is added; the caller appends EOS.
     */
    fun encodeIds(text: String, vocab: Map<String, Int>, unkId: Int): List<Int> =
        encode(text).map { vocab[it] ?: unkId }

    /**
     * Detokenizes generated [pieces] back to text: CONTROL/UNUSED pieces of this model are
     * dropped, then the shared cleanup in [Companion.detokenizePieces] applies.
     */
    fun detokenize(pieces: List<String>): String =
        detokenizePieces(pieces.filter { piece ->
            val type = typeByPiece[piece]
            type != TYPE_CONTROL && type != TYPE_UNUSED
        })

    /**
     * Detokenizes generated [ids] through [idToPiece] (the inverse of `vocab.json`).
     * Ids with no piece (e.g. an EOS id the caller forgot to strip, if it is absent from
     * the map) are skipped rather than rendered.
     */
    fun detokenizeIds(ids: List<Int>, idToPiece: Map<Int, String>): String =
        detokenize(ids.mapNotNull { idToPiece[it] })

    /** Byte-fallback pieces for one unknown character, or null when not fully covered. */
    private fun bytePiecesFor(unknownChar: String): List<String>? {
        if (bytePieceByValue.isEmpty()) return null
        val bytes = unknownChar.toByteArray(Charsets.UTF_8)
        val out = ArrayList<String>(bytes.size)
        for (b in bytes) {
            out.add(bytePieceByValue[b.toInt() and 0xFF] ?: return null)
        }
        return out
    }

    /** Trie child lookup by binary search over the node's sorted edges. */
    private fun childOf(node: Int, c: Char): Int? {
        var lo = nodeEdgeStart[node]
        var hi = nodeEdgeStart[node + 1] - 1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val edge = edgeChar[mid]
            when {
                edge < c -> lo = mid + 1
                edge > c -> hi = mid - 1
                else -> return edgeTarget[mid]
            }
        }
        return null
    }

    companion object {
        // SentencePiece.Type enum values from sentencepiece_model.proto.
        const val TYPE_NORMAL = 1
        const val TYPE_UNKNOWN = 2
        const val TYPE_CONTROL = 3
        const val TYPE_USER_DEFINED = 4
        const val TYPE_UNUSED = 5
        const val TYPE_BYTE = 6

        private const val META_SPACE = '▁' // U+2581, SentencePiece's word-boundary marker
        private const val UNK_PENALTY = 10.0
        private const val EPSILON = 1e-9

        /**
         * Parses a `source.spm` / `target.spm` file's bytes.
         * @throws IOException if the bytes are not a well-formed ModelProto with pieces.
         */
        @Throws(IOException::class)
        fun fromModelProto(bytes: ByteArray): SentencePiece {
            val reader = ProtoReader(bytes, 0, bytes.size)
            val pieces = ArrayList<Piece>()
            while (reader.hasMore()) {
                val (field, wire) = reader.readTag()
                if (field == 1) {
                    if (wire != WIRE_LENGTH_DELIMITED) {
                        throw IOException(
                            "SentencePiece model: pieces field 1 has wire type $wire, " +
                                "expected length-delimited at offset ${reader.pos}",
                        )
                    }
                    val sub = reader.readSubMessage()
                    pieces.add(parsePiece(sub))
                } else {
                    reader.skip(field, wire)
                }
            }
            if (pieces.isEmpty()) {
                throw IOException(
                    "SentencePiece model: no pieces found (${bytes.size} bytes); " +
                        "not a SentencePiece ModelProto?",
                )
            }
            return SentencePiece(pieces)
        }

        /** Convenience for [fromModelProto] over a stream (the stream is not closed). */
        @Throws(IOException::class)
        fun fromInputStream(input: InputStream): SentencePiece =
            fromModelProto(input.readBytes())

        /**
         * Model-independent detokenization: drops `<s>` / `</s>` / `<pad>`, decodes
         * `<0xXX>` byte pieces as UTF-8 (malformed sequences become U+FFFD), turns `▁`
         * back into spaces, trims, and cleans up spaces that SentencePiece spacing leaves
         * inside Chinese text (between CJK characters and around CJK/ASCII punctuation).
         * A literal piece that merely looks like `<0xXX>` is decoded too — that is also
         * what reference SentencePiece decode does with byte pieces.
         */
        fun detokenizePieces(pieces: List<String>): String {
            val raw = StringBuilder()
            val pendingBytes = ByteArrayOutputStream()
            fun flushBytes() {
                if (pendingBytes.size() > 0) {
                    raw.append(String(pendingBytes.toByteArray(), Charsets.UTF_8))
                    pendingBytes.reset()
                }
            }
            for (piece in pieces) {
                if (piece == "<s>" || piece == "</s>" || piece == "<pad>") continue
                val byteValue = parseBytePiece(piece)
                if (byteValue != null) {
                    pendingBytes.write(byteValue)
                } else {
                    flushBytes()
                    for (c in piece) raw.append(if (c == META_SPACE) ' ' else c)
                }
            }
            flushBytes()
            return cleanSpaces(raw.toString())
        }

        private fun parsePiece(reader: ProtoReader): Piece {
            var text = ""
            var score = 0f
            var type = TYPE_NORMAL // proto default for SentencePiece.type
            while (reader.hasMore()) {
                val (field, wire) = reader.readTag()
                when (field) {
                    1 -> {
                        if (wire != WIRE_LENGTH_DELIMITED) {
                            throw IOException(
                                "SentencePiece model: piece field 1 has wire type $wire, " +
                                    "expected length-delimited at offset ${reader.pos}",
                            )
                        }
                        text = reader.readString()
                    }
                    2 -> {
                        if (wire != WIRE_FIXED32) {
                            throw IOException(
                                "SentencePiece model: score field 2 has wire type $wire, " +
                                    "expected fixed32 at offset ${reader.pos}",
                            )
                        }
                        score = reader.readFloat()
                    }
                    3 -> {
                        if (wire != WIRE_VARINT) {
                            throw IOException(
                                "SentencePiece model: type field 3 has wire type $wire, " +
                                    "expected varint at offset ${reader.pos}",
                            )
                        }
                        type = reader.readVarint().toInt()
                    }
                    else -> reader.skip(field, wire)
                }
            }
            return Piece(text, score, type)
        }

        /**
         * SentencePiece surface normalization minus the charsmap (see class doc): every
         * whitespace run (including NBSP / full-width space, and a literal `▁` in the
         * input) collapses to one space, the ends are trimmed, then the dummy prefix is
         * added and spaces become `▁`. Blank input normalizes to "".
         */
        private fun normalize(text: String): String {
            val collapsed = StringBuilder(text.length)
            var pendingSpace = false
            for (c in text) {
                if (c == META_SPACE || c.isWhitespace() || Character.isSpaceChar(c)) {
                    if (collapsed.isNotEmpty()) pendingSpace = true
                } else {
                    if (pendingSpace) {
                        collapsed.append(' ')
                        pendingSpace = false
                    }
                    collapsed.append(c)
                }
            }
            if (collapsed.isEmpty()) return ""
            val out = StringBuilder(collapsed.length + 1)
            out.append(META_SPACE)
            for (c in collapsed) out.append(if (c == ' ') META_SPACE else c)
            return out.toString()
        }

        /** Value of a `<0xXX>` byte piece, or null when [piece] is not one. */
        private fun parseBytePiece(piece: String): Int? {
            if (piece.length != 6 || piece[0] != '<' || piece[1] != '0' ||
                (piece[2] != 'x' && piece[2] != 'X') || piece[5] != '>'
            ) {
                return null
            }
            val hi = hexValue(piece[3]) ?: return null
            val lo = hexValue(piece[4]) ?: return null
            return (hi shl 4) or lo
        }

        private fun hexValue(c: Char): Int? = when (c) {
            in '0'..'9' -> c - '0'
            in 'a'..'f' -> c - 'a' + 10
            in 'A'..'F' -> c - 'A' + 10
            else -> null
        }

        private const val NO_SPACE_BEFORE = "，。！？；：、,.!?;:%）】」』”’…·"
        private const val NO_SPACE_AFTER = "（【「『“‘"

        // Full-width punctuation after which a space before CJK text is also dropped
        // ("你好， 世界" -> "你好，世界"); ASCII equivalents keep their space.
        private const val NO_SPACE_AFTER_BEFORE_CJK = "，。！？；：、）】」』”’"

        private fun isCjk(c: Char): Boolean {
            val code = c.code
            return code in 0x3400..0x4DBF || // CJK ext A
                code in 0x4E00..0x9FFF || // CJK unified
                code in 0xF900..0xFAFF || // CJK compatibility ideographs
                code in 0x3040..0x30FF // hiragana + katakana
        }

        /**
         * Collapses space runs to one space and drops the space where Chinese typesetting
         * has none: before closing punctuation, after opening punctuation, and between two
         * CJK characters. A space between CJK and Latin/digits is kept (readable in mixed
         * subtitles, e.g. "我是 John").
         */
        private fun cleanSpaces(raw: String): String {
            val out = StringBuilder(raw.length)
            var i = 0
            while (i < raw.length) {
                val c = raw[i]
                if (c != ' ') {
                    out.append(c)
                    i++
                    continue
                }
                // One space run: decide from the neighbours on both sides.
                var next = i
                while (next < raw.length && raw[next] == ' ') next++
                val prev = if (out.isEmpty()) null else out[out.length - 1]
                val following = if (next < raw.length) raw[next] else null
                val keep = prev != null && following != null &&
                    following !in NO_SPACE_BEFORE &&
                    prev !in NO_SPACE_AFTER &&
                    !(isCjk(prev) && isCjk(following)) &&
                    !(prev in NO_SPACE_AFTER_BEFORE_CJK && isCjk(following))
                if (keep) out.append(' ')
                i = next
            }
            return out.toString().trim()
        }
    }
}

private const val WIRE_VARINT = 0
private const val WIRE_FIXED64 = 1
private const val WIRE_LENGTH_DELIMITED = 2
private const val WIRE_FIXED32 = 5

/**
 * Minimal protobuf wire-format reader over a byte range. Only what ModelProto parsing
 * needs; every malformed case throws [IOException] naming the offset instead of returning
 * garbage. Group wire types (3/4, deprecated and never used by SentencePiece) are rejected.
 */
private class ProtoReader(
    private val bytes: ByteArray,
    var pos: Int,
    private val limit: Int,
) {
    fun hasMore(): Boolean = pos < limit

    /** Reads a field tag, returning (field number, wire type). */
    fun readTag(): Pair<Int, Int> {
        val at = pos
        val tag = readVarint()
        val field = (tag ushr 3).toInt()
        val wire = (tag and 0x7).toInt()
        if (field <= 0) {
            throw IOException("SentencePiece model: invalid field number $field at offset $at")
        }
        return field to wire
    }

    fun readVarint(): Long {
        var result = 0L
        var shift = 0
        while (true) {
            if (pos >= limit) {
                throw IOException("SentencePiece model: truncated varint at offset $pos")
            }
            val b = bytes[pos++].toInt() and 0xFF
            if (shift >= 64) {
                throw IOException("SentencePiece model: varint too long at offset ${pos - 1}")
            }
            result = result or ((b and 0x7F).toLong() shl shift)
            if (b and 0x80 == 0) return result
            shift += 7
        }
    }

    /** Reads a length prefix and validates it against the bytes actually remaining. */
    private fun readLength(what: String): Int {
        val at = pos
        val length = readVarint()
        if (length < 0 || length > limit - pos) {
            throw IOException(
                "SentencePiece model: $what length $length exceeds " +
                    "${limit - pos} remaining bytes at offset $at",
            )
        }
        return length.toInt()
    }

    /** Reads a length-delimited sub-message as a reader bounded to its bytes. */
    fun readSubMessage(): ProtoReader {
        val length = readLength("sub-message")
        val sub = ProtoReader(bytes, pos, pos + length)
        pos += length
        return sub
    }

    fun readString(): String {
        val length = readLength("string")
        val text = String(bytes, pos, length, Charsets.UTF_8)
        pos += length
        return text
    }

    /** Little-endian fixed32 as a float (protobuf `float`). */
    fun readFloat(): Float {
        if (limit - pos < 4) {
            throw IOException("SentencePiece model: truncated float at offset $pos")
        }
        val bits = (bytes[pos].toInt() and 0xFF) or
            ((bytes[pos + 1].toInt() and 0xFF) shl 8) or
            ((bytes[pos + 2].toInt() and 0xFF) shl 16) or
            ((bytes[pos + 3].toInt() and 0xFF) shl 24)
        pos += 4
        return Float.fromBits(bits)
    }

    /** Skips one field value of the given wire type (unknown fields, specs we ignore). */
    fun skip(field: Int, wire: Int) {
        when (wire) {
            WIRE_VARINT -> readVarint()
            WIRE_FIXED64 -> skipBytes(field, 8)
            WIRE_LENGTH_DELIMITED -> {
                // Not `pos += readLength(...)`: readLength advances pos itself, and
                // Kotlin reads pos before evaluating the right-hand side.
                val length = readLength("field $field")
                pos += length
            }
            WIRE_FIXED32 -> skipBytes(field, 4)
            else -> throw IOException(
                "SentencePiece model: unsupported wire type $wire for field $field " +
                    "at offset $pos",
            )
        }
    }

    private fun skipBytes(field: Int, count: Int) {
        if (limit - pos < count) {
            throw IOException(
                "SentencePiece model: truncated field $field " +
                    "($count bytes) at offset $pos",
            )
        }
        pos += count
    }
}
