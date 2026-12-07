package com.ratskey.v2.data.profile

import com.ratskey.engine.AdaptiveWordModel
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

class JsonProfileArchiveCodecTest {
    private fun encode(archive: ProfileArchive) = ByteArrayOutputStream().also {
        JsonProfileArchiveCodec.write(archive, it)
    }.toByteArray()

    private fun decode(bytes: ByteArray) = JsonProfileArchiveCodec.read(ByteArrayInputStream(bytes))
    private fun decode(text: String) = decode(text.toByteArray(Charsets.UTF_8))

    private fun malformed(block: () -> Unit) {
        try {
            block()
            fail("Malformed archive unexpectedly accepted")
        } catch (_: IOException) {
            // Public codec errors contain safe fixed vocabulary, not profile values.
        }
    }

    private fun root(fields: String = "") =
        """{"format":"RatsKeyProfile","version":1$fields}"""

    private val archive = ProfileArchive(
        themes = listOf(ProfileTheme("Noël 🌈", """{"name":"Noël 🌈","keys":[1,2],"fill":{"enabled":true}}""",
            """{"name":"Noël 🌈","key":1.5}""")),
        emotes = listOf("  (^_^)  ", "حَبّ", "🫠\n\t", "A/B\\C"),
        personalDictionary = mapOf("en" to listOf("One", "Two"), "fr" to listOf("être")),
        rankings = listOf(AdaptiveWordModel.Entry("es", "mañana", 1900, 42)),
        settings = ProfileSettings(mapOf("key_sound" to true, "settings_custom_accent" to -1,
            "layout_en" to "default", "blank" to ""), "Noël 🌈"),
    )

    @Test fun readableJsonWritesThemesAsNestedObjects() {
        val encoded = encode(archive).toString(Charsets.UTF_8)
        assertTrue(encoded.startsWith("{\n  \"format\": \"RatsKeyProfile\","))
        assertTrue(encoded.contains("\"profile\": {\n"))
        assertTrue(encoded.contains("\"baseline\": {\n"))
        assertTrue(encoded.contains("Noël 🌈"))
        assertTrue(encoded.endsWith("\n"))
        assertFalse(encoded.contains("\"profile\": \""))
    }

    @Test fun allSectionsRoundTripExactUnicodeWhitespaceAndTypes() {
        val restored = decode(encode(archive))
        assertEquals(ProfileSection.entries.toSet(), restored.sections())
        assertEquals(archive, restored)
        assertArrayEquals(encode(archive), encode(restored))
        assertTrue(restored.settings!!.values["key_sound"] is Boolean)
        assertTrue(restored.settings!!.values["settings_custom_accent"] is Int)
        assertTrue(restored.settings!!.values["layout_en"] is String)
    }

    @Test fun extendedEmotesRoundTripAtExactLimit() {
        val art = ("  ░▒▓  \n").repeat(512).take(4096)
        assertEquals(4096, art.length)
        val longEmote = ProfileArchive(emotes = listOf(art, "界".repeat(4096)))
        assertEquals(longEmote, decode(encode(longEmote)))
        malformed { encode(ProfileArchive(emotes = listOf(art + "x"))) }
    }

    @Test fun presentEmptySectionsRemainDifferentFromAbsent() {
        val selected = ProfileArchive(emotes = emptyList(), settings = ProfileSettings(emptyMap(), null))
        val restored = decode(encode(selected))
        assertEquals(selected, restored)
        assertEquals(setOf(ProfileSection.EMOTES, ProfileSection.SETTINGS), restored.sections())
        assertNull(restored.themes)
        assertNull(restored.settings!!.activeTheme)
    }

    @Test fun themeEquivalenceIgnoresSafeSpellingButNotShapeOrValue() {
        assertTrue(JsonProfileArchiveCodec.equivalentThemeJson(
            """{"b": [1, true, "a\/b"], "a": {"n": 1.0, "s": "\u00e9"}}""",
            """{"a":{"s":"é","n":1},"b":[1.00,true,"a/b"]}""",
        ))
        assertFalse(JsonProfileArchiveCodec.equivalentThemeJson("""{"x":1}""", """{"x":"1"}"""))
        assertFalse(JsonProfileArchiveCodec.equivalentThemeJson("""{"x":[1,2]}""", """{"x":[2,1]}"""))
        assertFalse(JsonProfileArchiveCodec.equivalentThemeJson("""{"x":1}""", """{"x":2}"""))
        assertFalse(JsonProfileArchiveCodec.equivalentThemeJson("""{"x":1,"x":1}""", """{"x":1}"""))
        assertFalse(JsonProfileArchiveCodec.equivalentThemeJson("""{x:'a'}""", """{"x":"a"}"""))
    }

    @Test fun schemaRejectsUnknownDuplicateMissingAndWrongTypes() {
        val rejected = listOf(
            """{"version":1}""",
            """{"format":"other","version":1}""",
            """{"format":"RatsKeyProfile","version":2}""",
            """{"format":"RatsKeyProfile","version":"1"}""",
            """{"format":"RatsKeyProfile","version":1.0}""",
            root(""","version":1"""),
            root(""","unknown":[]"""),
            root(""","emotes":null"""),
            root(""","emotes":[3]"""),
            root(""","themes":[{"name":"T","profile":"{}","baseline":{}}]"""),
            root(""","themes":[{"name":"T","profile":{}}]"""),
            root(""","themes":[{"name":"T","profile":{"x":1,"x":2},"baseline":{}}]"""),
            root(""","settings":{"values":{},"activeTheme":null,"extra":1}"""),
            root(""","settings":{"values":{"x":null},"activeTheme":null}"""),
            root(""","settings":{"values":{"x":1.1},"activeTheme":null}"""),
            root(""","settings":{"values":{"x":1e0},"activeTheme":null}"""),
            root(""","settings":{"values":{"x":2147483648},"activeTheme":null}"""),
            root(""","rankings":[{"language":"en","word":"one","strength":1000,"updatedAt":9223372036854775808}]"""),
            root(""","personalDictionary":{"en":["a"],"en":["b"]}"""),
        )
        rejected.forEach { malformed { decode(it) } }
    }

    @Test fun strictGrammarUtf8SurrogatesTrailingAndDepth() {
        listOf(
            root() + " {}",
            root().dropLast(1),
            root().replace("\"format\"", "format"),
            root().replace("\"RatsKeyProfile\"", "'RatsKeyProfile'"),
            root().replace("\"version\"", "/*comment*/\"version\""),
            root(""","emotes":["\uD800"]"""),
            root(""","emotes":["\u0000"]"""),
            root(""","emotes":["\u0008"]"""),
            root(""","emotes":["a",]"""),
            root(""","themes":[{"name":"T","profile":{"x":""" + "[".repeat(21) +
                "0" + "]".repeat(21) + """},"baseline":{}}]"""),
        ).forEach { malformed { decode(it) } }
        val prefix = """{"format":"RatsKeyProfile","version":1,"emotes":["""".toByteArray()
        malformed { decode(prefix + byteArrayOf(0xc3.toByte(), 0x28) + """"]}""".toByteArray()) }
    }

    @Test fun duplicatesAndRankingsUseSharedStructuralValidation() {
        listOf(
            root(""","emotes":["x","x"]"""),
            root(""","emotes":["  "]"""),
            root(""","emotes":[""" + "\"" + "x".repeat(4097) + "\"]"),
            root(""","themes":[{"name":"A","profile":{},"baseline":{}},{"name":"a","profile":{},"baseline":{}}]"""),
            root(""","rankings":[{"language":"en","word":"one","strength":-1,"updatedAt":1}]"""),
            root(""","rankings":[{"language":"en","word":"one","strength":1000,"updatedAt":1},{"language":"en","word":"one","strength":1000,"updatedAt":2}]"""),
        ).forEach { malformed { decode(it) } }
    }

    @Test fun sizeLimitIncludesWhitespaceAndDoesNotConsumeUnboundedInput() {
        val prefix = root().toByteArray(Charsets.UTF_8)
        var consumed = 0
        val input = object : InputStream() {
            override fun read(): Int {
                val value = if (consumed < prefix.size) prefix[consumed].toInt() and 255 else 32
                consumed++
                return value
            }
            override fun read(bytes: ByteArray, offset: Int, length: Int): Int {
                repeat(length) { bytes[offset + it] = read().toByte() }
                return length
            }
        }
        malformed { JsonProfileArchiveCodec.read(input) }
        assertTrue(consumed <= ProfileArchiveValidation.MAX_BYTES + 1)
    }

    @Test fun invalidAndOversizeWriteDoNotTouchCallerDestination() {
        val destination = ByteArrayOutputStream().apply { write(1) }
        malformed {
            JsonProfileArchiveCodec.write(ProfileArchive(settings = ProfileSettings(mapOf("bad" to 1L), null)), destination)
        }
        malformed {
            JsonProfileArchiveCodec.write(ProfileArchive(themes = listOf(ProfileTheme("Theme", "{", "{}"))), destination)
        }
        // Backslashes in long distinct words double the JSON size but are small enough in
        // the structural model; the JSON byte limiter must still reject before any write.
        val words = List(65_536) { it.toString().padStart(5, '0') + "\\".repeat(59) }
        malformed {
            JsonProfileArchiveCodec.write(ProfileArchive(personalDictionary = mapOf("en" to words)), destination)
        }
        assertArrayEquals(byteArrayOf(1), destination.toByteArray())
    }

    @Test fun legacyBinaryHeaderIsRejected() {
        // RKPR magic + legacy binary version 1 and an empty presence mask.
        malformed { decode(byteArrayOf(0x52, 0x4b, 0x50, 0x52, 0, 0, 0, 1, 0, 0, 0, 0)) }
    }

    @Test fun outputRejectsExcessiveCombinedThemeNodesBeforeWriting() {
        val record = """{"x":[""" + List(30_000) { "0" }.joinToString(",") + "]}"
        val themes = List(10) { ProfileTheme("Theme $it", record, record) }
        val destination = ByteArrayOutputStream()
        malformed { JsonProfileArchiveCodec.write(ProfileArchive(themes = themes), destination) }
        assertEquals(0, destination.size())
    }

    @Test fun callerStreamsRemainOpen() {
        var closed = false
        val input = object : ByteArrayInputStream(root().toByteArray()) {
            override fun close() { closed = true }
        }
        assertEquals(ProfileArchive(), JsonProfileArchiveCodec.read(input))
        val output = object : OutputStream() {
            override fun write(value: Int) = Unit
            override fun close() { closed = true }
        }
        JsonProfileArchiveCodec.write(ProfileArchive(), output)
        assertFalse(closed)
    }
}
