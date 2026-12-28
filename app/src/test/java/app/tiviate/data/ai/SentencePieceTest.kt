package app.tiviate.data.ai

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * SentencePiece unigram tokenizer: hand-built ModelProto bytes, no Android runtime and no
 * real model file needed. The byte builders below write raw protobuf wire format, the same
 * layout `source.spm` / `target.spm` use.
 */
class SentencePieceTest {

    // ---- protobuf wire-format builders -------------------------------------

    private fun varint(value: Long): ByteArray {
        val out = ByteArrayOutputStream()
        var v = value
        do {
            var b = (v and 0x7F).toInt()
            v = v ushr 7
            if (v != 0L) b = b or 0x80
            out.write(b)
        } while (v != 0L)
        return out.toByteArray()
    }

    private fun tag(field: Int, wire: Int): ByteArray =
        varint(((field shl 3) or wire).toLong())

    private fun lengthDelimited(field: Int, payload: ByteArray): ByteArray =
        tag(field, 2) + varint(payload.size.toLong()) + payload

    /** One ModelProto.pieces entry; null score/type are omitted (proto defaults). */
    private fun piece(
        text: String,
        score: Float? = null,
        type: Int? = null,
        extra: ByteArray = byteArrayOf(),
    ): ByteArray {
        var message = lengthDelimited(1, text.toByteArray(Charsets.UTF_8))
        if (score != null) {
            val bits = score.toRawBits()
            message += tag(2, 5) + byteArrayOf(
                bits.toByte(),
                (bits shr 8).toByte(),
                (bits shr 16).toByte(),
                (bits shr 24).toByte(),
            )
        }
        if (type != null) message += tag(3, 0) + varint(type.toLong())
        message += extra
        return lengthDelimited(1, message)
    }

    private fun model(vararg pieces: ByteArray): ByteArray =
        pieces.fold(byteArrayOf()) { acc, next -> acc + next }

    // ---- toy models ----------------------------------------------------------

    private val english: SentencePiece = SentencePiece.fromModelProto(
        model(
            piece("⁇", 0f, SentencePiece.TYPE_UNKNOWN),
            piece("<s>", 0f, SentencePiece.TYPE_CONTROL),
            piece("</s>", 0f, SentencePiece.TYPE_CONTROL),
            piece("<pad>", 0f, SentencePiece.TYPE_CONTROL),
            piece("▁", -3f, SentencePiece.TYPE_NORMAL),
            piece("▁hello", -1f, SentencePiece.TYPE_NORMAL),
            piece("▁Hello", -1.1f, SentencePiece.TYPE_NORMAL),
            piece("▁world", -1.2f, SentencePiece.TYPE_NORMAL),
            piece("▁hell", -2f, SentencePiece.TYPE_NORMAL),
            piece("o", -2f, SentencePiece.TYPE_NORMAL),
            piece("▁wor", -2.5f, SentencePiece.TYPE_NORMAL),
            piece("ld", -2.5f, SentencePiece.TYPE_NORMAL),
            piece("▁hi", -1f, SentencePiece.TYPE_NORMAL),
            piece("▁the", -0.5f, SentencePiece.TYPE_NORMAL),
            piece("▁cat", -1f, SentencePiece.TYPE_NORMAL),
            piece("s", -3f, SentencePiece.TYPE_NORMAL),
            piece("!", -2f, SentencePiece.TYPE_NORMAL),
            piece(",", -2f, SentencePiece.TYPE_NORMAL),
            piece("▁a", -1f, SentencePiece.TYPE_NORMAL),
            piece("b", -1f, SentencePiece.TYPE_NORMAL),
            piece("▁ab", -10f, SentencePiece.TYPE_NORMAL),
            piece("a", -5f, SentencePiece.TYPE_NORMAL),
            piece("h", -5f, SentencePiece.TYPE_NORMAL),
            piece("e", -5f, SentencePiece.TYPE_NORMAL),
            piece("l", -5f, SentencePiece.TYPE_NORMAL),
            piece("w", -5f, SentencePiece.TYPE_NORMAL),
            piece("r", -5f, SentencePiece.TYPE_NORMAL),
            piece("d", -5f, SentencePiece.TYPE_NORMAL),
            piece("▁Xivimate", -0.1f, SentencePiece.TYPE_USER_DEFINED),
            // A tempting score that must never win: UNUSED pieces do not match.
            piece("▁unused", 100f, SentencePiece.TYPE_UNUSED),
        ),
    )

    private val byteFallback: SentencePiece = SentencePiece.fromModelProto(
        model(
            piece("⁇", 0f, SentencePiece.TYPE_UNKNOWN),
            piece("▁", -3f, SentencePiece.TYPE_NORMAL),
            piece("▁hello", -1f, SentencePiece.TYPE_NORMAL),
            // é = UTF-8 C3 A9, 🙂 = UTF-8 F0 9F 99 82.
            piece("<0xC3>", 0f, SentencePiece.TYPE_BYTE),
            piece("<0xA9>", 0f, SentencePiece.TYPE_BYTE),
            piece("<0xF0>", 0f, SentencePiece.TYPE_BYTE),
            piece("<0x9F>", 0f, SentencePiece.TYPE_BYTE),
            piece("<0x99>", 0f, SentencePiece.TYPE_BYTE),
            piece("<0x82>", 0f, SentencePiece.TYPE_BYTE),
        ),
    )

    private val chinese: SentencePiece = SentencePiece.fromModelProto(
        model(
            piece("⁇", 0f, SentencePiece.TYPE_UNKNOWN),
            piece("▁", -3f, SentencePiece.TYPE_NORMAL),
            piece("▁你好", -1f, SentencePiece.TYPE_NORMAL),
            piece("▁世界", -1f, SentencePiece.TYPE_NORMAL),
            piece("你", -4f, SentencePiece.TYPE_NORMAL),
            piece("好", -4f, SentencePiece.TYPE_NORMAL),
            piece("世", -4f, SentencePiece.TYPE_NORMAL),
            piece("界", -4f, SentencePiece.TYPE_NORMAL),
            piece("。", -2f, SentencePiece.TYPE_NORMAL),
            piece("，", -2f, SentencePiece.TYPE_NORMAL),
        ),
    )

    // ---- parsing -------------------------------------------------------------

    @Test
    fun parsesPiecesScoresTypesAndSkipsUnknownFields() {
        val bytes = model(
            // Unknown fields inside a piece message are skipped.
            piece("⁇", 0f, SentencePiece.TYPE_UNKNOWN, extra = tag(99, 0) + varint(7)),
            piece("▁hello", -1.5f, SentencePiece.TYPE_NORMAL),
            // Omitted score/type fall back to the proto defaults (0 / NORMAL).
            piece("▁x"),
        ) +
            // ModelProto-level fields we ignore: trainer spec (2, message),
            // plus varint / fixed64 / fixed32 fields from a future version.
            lengthDelimited(2, byteArrayOf(1, 2, 3)) +
            tag(100, 0) + varint(123456) +
            tag(101, 1) + ByteArray(8) +
            tag(102, 5) + ByteArray(4)

        val parsed = SentencePiece.fromModelProto(bytes)
        assertEquals(3, parsed.pieces.size)
        assertEquals("⁇", parsed.pieces[0].text)
        assertEquals(SentencePiece.TYPE_UNKNOWN, parsed.pieces[0].type)
        assertEquals("⁇", parsed.unknownPieceText)
        assertEquals("▁hello", parsed.pieces[1].text)
        assertEquals(-1.5f, parsed.pieces[1].score, 0f)
        assertEquals(0f, parsed.pieces[2].score, 0f)
        assertEquals(SentencePiece.TYPE_NORMAL, parsed.pieces[2].type)
    }

    @Test
    fun parsesFromInputStream() {
        val bytes = model(piece("▁hi", -1f, SentencePiece.TYPE_NORMAL))
        val parsed = SentencePiece.fromInputStream(ByteArrayInputStream(bytes))
        assertEquals(listOf("▁hi"), parsed.encode("hi"))
    }

    @Test
    fun malformedModelsThrowIoException() {
        assertIoException(byteArrayOf()) // empty
        assertIoException(byteArrayOf(0x80.toByte())) // truncated varint tag
        assertIoException(tag(1, 2) + varint(100) + byteArrayOf(1, 2)) // length overruns file
        assertIoException(tag(7, 6)) // invalid wire type
        assertIoException(lengthDelimited(2, byteArrayOf())) // valid, but no pieces
        // Piece text with the wrong wire type.
        assertIoException(lengthDelimited(1, tag(1, 0) + varint(3)))
        // Score with the wrong wire type.
        assertIoException(
            lengthDelimited(1, lengthDelimited(1, "▁a".toByteArray(Charsets.UTF_8)) + tag(2, 0) + varint(1)),
        )
        // Truncated float score.
        assertIoException(
            lengthDelimited(1, lengthDelimited(1, "▁a".toByteArray(Charsets.UTF_8)) + tag(2, 5) + byteArrayOf(1, 2)),
        )
    }

    private fun assertIoException(bytes: ByteArray) {
        try {
            SentencePiece.fromModelProto(bytes)
            fail("expected IOException for ${bytes.size} malformed bytes")
        } catch (e: IOException) {
            assertTrue("message should explain the failure", !e.message.isNullOrEmpty())
        }
    }

    // ---- encoding --------------------------------------------------------------

    @Test
    fun encodesEnglishByBestTotalScoreNotGreedyLongest() {
        assertEquals(listOf("▁hello", "▁world"), english.encode("hello world"))
        assertEquals(listOf("▁Hello", "▁world"), english.encode("Hello world"))
        assertEquals(listOf("▁the", "▁cat", "s"), english.encode("the cats"))
        // ▁ab exists but scores -10; ▁a + b (-2) must win over the greedy longest match.
        assertEquals(listOf("▁a", "b"), english.encode("ab"))
        // USER_DEFINED pieces match; UNUSED pieces never do.
        assertEquals(listOf("▁Xivimate"), english.encode("Xivimate"))
        assertFalse(english.encode("unused").contains("▁unused"))
    }

    @Test
    fun normalizesWhitespaceAndAddsDummyPrefix() {
        assertEquals(listOf("▁hello", "▁world"), english.encode("  hello \n\t  world  "))
        assertEquals(listOf("▁hello", "▁world"), english.encode("hello\u00A0world"))
        assertEquals(emptyList<String>(), english.encode(""))
        assertEquals(emptyList<String>(), english.encode("   \n "))
    }

    @Test
    fun unknownCharactersMergeIntoOneUnknownPiece() {
        // The ▁ before the emoji is a known piece and is not swallowed into the unknown.
        assertEquals(listOf("▁hello", "▁", "⁇"), english.encode("hello 🙂"))
        // A run of unknown characters collapses to a single unknown piece.
        assertEquals(listOf("▁", "⁇", "▁hello"), english.encode("🙂🙂 hello"))
    }

    @Test
    fun byteFallbackExpandsUnknownCharactersLosslessly() {
        assertEquals(
            listOf("▁hello", "▁", "<0xC3>", "<0xA9>"),
            byteFallback.encode("hello é"),
        )
        // A surrogate pair is one unknown character: four byte pieces, not two halves.
        assertEquals(
            listOf("▁", "<0xF0>", "<0x9F>", "<0x99>", "<0x82>"),
            byteFallback.encode("🙂"),
        )
        // Byte pieces do not match their literal text in the input.
        assertFalse(byteFallback.encode("<0xC3>").contains("<0xC3>"))
    }

    @Test
    fun encodesCjk() {
        assertEquals(listOf("▁你好", "▁世界", "。"), chinese.encode("你好 世界。"))
    }

    @Test
    fun encodeIdsMapsThroughVocabWithoutBosOrEos() {
        val vocab = mapOf("⁇" to 0, "▁hello" to 10, "▁world" to 11)
        assertEquals(listOf(10, 11), english.encodeIds("hello world", vocab, unkId = 0))
        // Pieces missing from vocab.json fall back to unkId; nothing is prepended/appended.
        assertEquals(listOf(10, 0, 0), english.encodeIds("hello cats", vocab, unkId = 0))
    }

    @Test
    fun encodesALongSubtitleLine() {
        val line = "hello world ".repeat(18).trim() // 215 chars, near the 220 cap
        assertEquals(36, english.encode(line).size)
    }

    // ---- detokenizing ------------------------------------------------------------

    @Test
    fun detokenizeRoundTripsEnglish() {
        assertEquals("hello world!", english.detokenize(english.encode("hello world!")))
        assertEquals("Hello, world!", english.detokenize(listOf("▁Hello", ",", "▁world", "!")))
        // Control pieces from generation are dropped, not rendered.
        assertEquals("hi", english.detokenize(listOf("<s>", "▁hi", "</s>", "<pad>")))
    }

    @Test
    fun detokenizeRoundTripsByteFallback() {
        assertEquals("hello é", byteFallback.detokenize(byteFallback.encode("hello é")))
        assertEquals("🙂", byteFallback.detokenize(byteFallback.encode("🙂")))
    }

    @Test
    fun detokenizeCleansUpChineseSpacing() {
        assertEquals("你好世界。", chinese.detokenize(chinese.encode("你好 世界。")))
        assertEquals("你好世界。", chinese.detokenize(listOf("▁你", "好", "▁世", "界", "。")))
        assertEquals("你好，世界！", chinese.detokenize(listOf("▁你好", "，", "▁世界", "！")))
        // A space between Chinese and Latin text is kept for readability.
        assertEquals("你好 world", chinese.detokenize(listOf("▁你好", "▁world")))
    }

    @Test
    fun detokenizeIdsSkipsUnmappedIds() {
        val idToPiece = mapOf(1 to "<s>", 2 to "▁hi", 3 to "▁there", 4 to "</s>")
        assertEquals("hi there", english.detokenizeIds(listOf(1, 2, 3, 4), idToPiece))
        assertEquals("hi", english.detokenizeIds(listOf(2, 99), idToPiece))
    }
}
