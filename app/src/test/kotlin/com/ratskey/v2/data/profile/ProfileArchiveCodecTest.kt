package com.ratskey.v2.data.profile

import com.ratskey.engine.AdaptiveWordModel
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.IOException

class ProfileArchiveCodecTest {
    private fun encode(archive: ProfileArchive) = ByteArrayOutputStream().also {
        ProfileArchiveCodec.write(archive, it)
    }.toByteArray()

    private fun decode(bytes: ByteArray) =
        ProfileArchiveCodec.read(ByteArrayInputStream(bytes))

    private fun malformed(block: () -> Unit) {
        try {
            block()
            fail("Malformed archive unexpectedly accepted")
        } catch (_: IOException) {
            // All codec rejection paths use IOException or an IO subtype.
        }
    }

    private fun raw(mask: Int, version: Int = 1, block: DataOutputStream.() -> Unit = {}): ByteArray {
        val out = ByteArrayOutputStream()
        DataOutputStream(out).apply {
            writeInt(0x524b5052)
            writeInt(version)
            writeInt(mask)
            block()
        }
        return out.toByteArray()
    }

    private fun DataOutputStream.text(value: String) {
        val bytes = value.toByteArray(Charsets.UTF_8)
        writeInt(bytes.size)
        write(bytes)
    }

    @Test fun roundTripAllSectionsPreservesWhitespaceUnicodeAndTypedValues() {
        val theme = ProfileTheme("Noël 🌈", """{"name":"Noël 🌈"}""", """{"name":"Noël 🌈","key":1}""")
        val emotes = listOf("  (^_^)  ", "حَبّ", "🫠\n\t")
        val rank = AdaptiveWordModel.Entry("es", "mañana", 1900, 42)
        val archive = ProfileArchive(
            themes = listOf(theme),
            emotes = emotes,
            personalDictionary = mapOf("en" to listOf("One", "Two"), "fr" to listOf("être")),
            rankings = listOf(rank),
            settings = ProfileSettings(
                mapOf("key_sound" to true, "settings_custom_accent" to -1, "layout_en" to "default", "blank" to ""),
                theme.name,
            ),
        )
        val restored = decode(encode(archive))
        assertEquals(ProfileSection.entries.toSet(), restored.sections())
        assertEquals(archive, restored)
        assertArrayEquals(encode(archive), encode(restored))
    }

    @Test fun selectiveExportDistinguishesAbsentAndEmptySections() {
        val a = ProfileTheme("A", "{}", "{}")
        val b = ProfileTheme("B", "{}", "{}")
        val archive = ProfileArchive(
            themes = listOf(a, b),
            emotes = emptyList(),
            personalDictionary = emptyMap(),
            rankings = emptyList(),
            settings = ProfileSettings(emptyMap(), "B"),
        )
        val selected = archive.selected(setOf(ProfileSection.THEMES, ProfileSection.EMOTES), setOf("A"))
        val restored = decode(encode(selected))
        assertEquals(setOf(ProfileSection.THEMES, ProfileSection.EMOTES), restored.sections())
        assertEquals(listOf(a), restored.themes)
        assertEquals(emptyList<String>(), restored.emotes)
        assertNull(restored.personalDictionary)
        assertNull(restored.rankings)
        assertNull(restored.settings)
        val noThemes = archive.selected(setOf(ProfileSection.THEMES), emptySet())
        assertEquals(emptyList<ProfileTheme>(), decode(encode(noThemes)).themes)
        assertEquals(ProfileArchive(), decode(encode(ProfileArchive())))
        val settingsOnly = archive.selected(setOf(ProfileSection.SETTINGS), setOf("B"))
        assertNull(settingsOnly.themes)
        assertEquals("B", settingsOnly.settings?.activeTheme)
    }

    @Test fun deterministicOrderingForSetsAndMaps() {
        val recordA = ProfileTheme("A", "{}", "{}")
        val recordB = ProfileTheme("B", "{}", "{}")
        val rankA = AdaptiveWordModel.Entry("en", "apple", 20, 1L)
        val rankB = AdaptiveWordModel.Entry("fr", "amour", 40, 2L)
        val first = ProfileArchive(
            themes = listOf(recordB, recordA), emotes = listOf("B", "A"),
            personalDictionary = linkedMapOf("fr" to listOf("amour"), "en" to listOf("Zoo", "One")),
            rankings = listOf(rankB, rankA),
            settings = ProfileSettings(linkedMapOf("z" to true, "a" to 3), null),
        )
        val second = ProfileArchive(
            themes = listOf(recordA, recordB), emotes = listOf("A", "B"),
            personalDictionary = linkedMapOf("en" to listOf("One", "Zoo"), "fr" to listOf("amour")),
            rankings = listOf(rankA, rankB),
            settings = ProfileSettings(linkedMapOf("a" to 3, "z" to true), null),
        )
        assertArrayEquals(encode(first), encode(second))
    }

    @Test fun rejectsCorruptHeaderUnknownSectionsAndTrailingData() {
        malformed { decode(raw(1, version = 99)) }
        malformed { decode(raw(32)) }
        malformed { decode(raw(-1)) }
        malformed { decode(ByteArray(12)) }
        malformed { decode(raw(0) + 0) }
        malformed { decode(raw(2) { writeInt(-1) }) }
        malformed { decode(raw(2) { writeInt(Int.MAX_VALUE) }) }
        malformed { decode(raw(2) { writeInt(1); writeInt(Int.MAX_VALUE) }) }
    }

    @Test fun rejectsEveryTruncationOfSmallValidArchive() {
        val bytes = encode(ProfileArchive(
            themes = listOf(ProfileTheme("A", "{}", "{}")),
            emotes = listOf("(^_^)"),
            settings = ProfileSettings(mapOf("flag" to true, "name" to "x", "count" to 1), "A"),
        ))
        for (size in bytes.indices) malformed { decode(bytes.copyOf(size)) }
        assertTrue(decode(bytes).sections().size == 3)
    }

    @Test fun rejectsMalformedUtf8AndXmlUnsafeTextBothDirections() {
        // Overlong UTF-8, UTF-8 encoding of an unpaired surrogate, truncated sequence,
        // NUL and XML noncharacters: none may reach a persistent store.
        val invalid = listOf(
            byteArrayOf(0xc0.toByte(), 0x80.toByte()),
            byteArrayOf(0xed.toByte(), 0xa0.toByte(), 0x80.toByte()),
            byteArrayOf(0xe2.toByte(), 0x82.toByte()),
            byteArrayOf(0),
            byteArrayOf(0xef.toByte(), 0xbf.toByte(), 0xbf.toByte()),
        )
        for (bytes in invalid) malformed {
            decode(raw(2) { writeInt(1); writeInt(bytes.size); write(bytes) })
        }
        for (text in listOf("x\u0000", "x\u0007", "x\uD800", "x\uDC00", "x\uFFFE", "a\uFFFF")) {
            malformed { encode(ProfileArchive(emotes = listOf(text))) }
        }
        val value = "x\n\t\r😀"
        assertEquals(listOf(value), decode(encode(ProfileArchive(emotes = listOf(value)))).emotes)
    }

    @Test fun rejectsDuplicateFieldsAndInvalidRankings() {
        malformed {
            decode(raw(1) {
                writeInt(2)
                repeat(2) {
                    text(if (it == 0) "Theme" else "THEME")
                    text("{}"); text("{}")
                }
            })
        }
        malformed {
            decode(raw(16) {
                writeBoolean(false); writeInt(2)
                repeat(2) { text("same"); writeByte(2); writeInt(it) }
            })
        }
        malformed {
            decode(raw(4) {
                writeInt(2)
                repeat(2) { text("en"); writeInt(0) }
            })
        }
        malformed {
            decode(raw(8) {
                writeInt(1); text("en"); text("UPPER"); writeInt(50); writeLong(12)
            })
        }
        malformed {
            decode(raw(8) {
                writeInt(2)
                repeat(2) { text("en"); text("lower"); writeInt(20); writeLong(10) }
            })
        }
        malformed {
            encode(ProfileArchive(themes = listOf(ProfileTheme("A", "{}", "{}"), ProfileTheme("a", "{}", "{}"))))
        }
        malformed { encode(ProfileArchive(emotes = listOf("same", "same"))) }
        malformed {
            encode(ProfileArchive(rankings = listOf(AdaptiveWordModel.Entry("en", "word", 0, 12))))
        }
    }

    @Test fun rejectsNonCanonicalFlagsAndUnsupportedSettingTypes() {
        malformed { decode(raw(16) { writeByte(2) }) }
        malformed {
            decode(raw(16) {
                writeBoolean(false); writeInt(1); text("flag"); writeByte(1); writeByte(2)
            })
        }
        malformed {
            decode(raw(16) {
                writeBoolean(false); writeInt(1); text("bad"); writeByte(9)
            })
        }
        val destination = ByteArrayOutputStream().apply { write(42) }
        malformed { ProfileArchiveCodec.write(ProfileArchive(settings = ProfileSettings(mapOf("long" to 1L), null)), destination) }
        assertArrayEquals(byteArrayOf(42), destination.toByteArray())
    }

    @Test fun rejectsOverlongFieldsAndTotalArchiveSizeWithoutWritingPartialFile() {
        malformed { encode(ProfileArchive(emotes = listOf("x".repeat(513)))) }
        malformed { encode(ProfileArchive(themes = listOf(ProfileTheme("t", "x".repeat(256 * 1024 + 1), "{}")))) }
        val large = "x".repeat(256 * 1024)
        val themeList = List(17) { ProfileTheme("theme-$it", large, large) }
        val destination = ByteArrayOutputStream()
        malformed { ProfileArchiveCodec.write(ProfileArchive(themes = themeList), destination) }
        assertEquals(0, destination.size())

        val oversized = raw(1) {
            writeInt(themeList.size)
            for (theme in themeList) {
                text(theme.name); text(theme.profileJson); text(theme.baselineJson)
            }
        }
        assertTrue(oversized.size > ProfileArchiveCodec.MAX_BYTES)
        var consumed = 0
        val input = object : ByteArrayInputStream(oversized) {
            override fun read(): Int = super.read().also { if (it >= 0) consumed++ }
            override fun read(bytes: ByteArray, offset: Int, length: Int): Int =
                super.read(bytes, offset, length).also { if (it >= 0) consumed += it }
        }
        malformed { ProfileArchiveCodec.read(input) }
        assertTrue(consumed <= ProfileArchiveCodec.MAX_BYTES + 1)
    }

    @Test fun exactArchiveLimitIsAcceptedButOneMoreByteIsNot() {
        val large = "x".repeat(256 * 1024)
        val names = List(16) { "theme-$it" }
        val overhead = 12 + 4 + names.sumOf { 12 + it.length }
        val themes = names.mapIndexed { index, name ->
            ProfileTheme(name, large, if (index == 0) large.dropLast(overhead) else large)
        }.sortedBy { it.name }
        // Each of the 32 JSON fields reaches its field limit except the first
        // baseline, shortened by precisely the header/name/length overhead.
        val bytes = encode(ProfileArchive(themes = themes))
        assertEquals(ProfileArchiveCodec.MAX_BYTES, bytes.size)
        assertEquals(themes, decode(bytes).themes)
        malformed { decode(bytes + 0) }
    }

    @Test fun streamsRemainCallerOwned() {
        var closed = false
        val input = object : ByteArrayInputStream(raw(0)) {
            override fun close() { closed = true }
        }
        assertEquals(ProfileArchive(), ProfileArchiveCodec.read(input))
        assertTrue(!closed)
        val output = object : ByteArrayOutputStream() {
            override fun close() { closed = true }
        }
        ProfileArchiveCodec.write(ProfileArchive(), output)
        assertTrue(!closed)
        assertArrayEquals(raw(0), output.toByteArray())
    }
}
