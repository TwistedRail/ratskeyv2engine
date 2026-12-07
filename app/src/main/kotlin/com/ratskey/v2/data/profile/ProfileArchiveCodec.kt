package com.ratskey.v2.data.profile

import com.ratskey.engine.AdaptiveWordModel
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.InputStream
import java.io.IOException
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.util.TreeSet

/**
 * Version 1 of the portable RatsKey profile. No filenames, executable content, Java
 * object serialization or recursive parser: a header, presence mask, and bounded
 * length-prefixed UTF-8 fields in fixed section order.
 *
 * Callers retain ownership of streams. Store-specific validation happens before
 * applying any selected section; the codec only constructs a validated archive.
 */
internal object ProfileArchiveCodec {
    const val MAX_BYTES = 8 * 1024 * 1024
    private const val MAGIC = 0x524b5052 // "RKPR"
    private const val VERSION = 1
    private const val THEMES = 1
    private const val EMOTES = 2
    private const val DICTIONARY = 4
    private const val RANKINGS = 8
    private const val SETTINGS = 16
    private const val ALL_SECTIONS = 31

    private const val MAX_THEMES = 1024
    private const val MAX_NAME_BYTES = 4096
    private const val MAX_THEME_JSON_BYTES = 256 * 1024
    private const val MAX_EMOTES = 32_768
    private const val MAX_EMOTE_CHARS = 512
    private const val MAX_EMOTE_BYTES = 3 * MAX_EMOTE_CHARS
    private const val MAX_LANGUAGES = 64
    private const val MAX_LANGUAGE_BYTES = 32
    private const val MAX_PERSONAL_WORDS = 65_536
    private const val MAX_WORD_CHARS = AdaptiveWordModel.MAX_WORD_LENGTH
    private const val MAX_WORD_BYTES = 3 * MAX_WORD_CHARS
    private const val MAX_SETTINGS = 1024
    private const val MAX_SETTING_KEY_BYTES = 256
    private const val MAX_SETTING_STRING_BYTES = 4096

    /**
     * Reads at most MAX_BYTES plus one sentinel byte; rejects trailing bytes and
     * all declared lengths/counts exceeding their limits before any allocation.
     */
    fun read(input: InputStream): ProfileArchive {
        val data = DataInputStream(BufferedInputStream(LimitedInput(input)))
        checkFormat(data.readInt() == MAGIC, "Not a RatsKey profile")
        checkFormat(data.readInt() == VERSION, "Unsupported profile version")
        val mask = data.readInt()
        checkFormat(mask and ALL_SECTIONS == mask, "Unknown profile sections")
        val archive = ProfileArchive(
            themes = if (mask and THEMES != 0) data.readThemes() else null,
            emotes = if (mask and EMOTES != 0) data.readEmotes() else null,
            personalDictionary = if (mask and DICTIONARY != 0) data.readDictionary() else null,
            rankings = if (mask and RANKINGS != 0) data.readRankings() else null,
            settings = if (mask and SETTINGS != 0) data.readSettings() else null,
        )
        checkFormat(data.read() == -1, "Unexpected data after profile")
        return archive
    }

    /**
     * Completes structural/size validation in bounded memory before touching the
     * destination. A failed validation does not write any part of the archive.
     */
    fun write(archive: ProfileArchive, output: OutputStream) {
        val buffer = ByteArrayOutputStream()
        val data = DataOutputStream(LimitedOutput(buffer))
        data.writeInt(MAGIC)
        data.writeInt(VERSION)
        data.writeInt(
            (if (archive.themes != null) THEMES else 0) or
                (if (archive.emotes != null) EMOTES else 0) or
                (if (archive.personalDictionary != null) DICTIONARY else 0) or
                (if (archive.rankings != null) RANKINGS else 0) or
                (if (archive.settings != null) SETTINGS else 0),
        )
        archive.themes?.let { data.writeThemes(it) }
        archive.emotes?.let { data.writeEmotes(it) }
        archive.personalDictionary?.let { data.writeDictionary(it) }
        archive.rankings?.let { data.writeRankings(it) }
        archive.settings?.let { data.writeSettings(it) }
        buffer.writeTo(output)
    }

    private fun DataInputStream.readThemes(): List<ProfileTheme> {
        val count = readCount(MAX_THEMES)
        val names = TreeSet(String.CASE_INSENSITIVE_ORDER)
        return List(count) {
            val name = readText(MAX_NAME_BYTES).also {
                checkFormat(it.isNotBlank() && names.add(it), "Invalid or duplicate profile theme")
            }
            val profile = readText(MAX_THEME_JSON_BYTES)
            val baseline = readText(MAX_THEME_JSON_BYTES)
            checkFormat(profile.isNotBlank() && baseline.isNotBlank(), "Empty profile theme")
            ProfileTheme(name, profile, baseline)
        }
    }

    private fun DataOutputStream.writeThemes(themes: List<ProfileTheme>) {
        writeCount(themes.size, MAX_THEMES)
        val names = TreeSet(String.CASE_INSENSITIVE_ORDER)
        for (theme in themes.sortedBy { it.name }) {
            checkFormat(theme.name.isNotBlank() && names.add(theme.name), "Invalid or duplicate profile theme")
            checkFormat(theme.profileJson.isNotBlank() && theme.baselineJson.isNotBlank(), "Empty profile theme")
            writeText(theme.name, MAX_NAME_BYTES)
            writeText(theme.profileJson, MAX_THEME_JSON_BYTES)
            writeText(theme.baselineJson, MAX_THEME_JSON_BYTES)
        }
    }

    private fun DataInputStream.readEmotes(): List<String> {
        val count = readCount(MAX_EMOTES)
        val seen = HashSet<String>()
        return List(count) {
            readText(MAX_EMOTE_BYTES).also {
                checkFormat(it.isNotBlank() && it.length <= MAX_EMOTE_CHARS && seen.add(it), "Invalid or duplicate emote")
            }
        }
    }

    private fun DataOutputStream.writeEmotes(emotes: List<String>) {
        writeCount(emotes.size, MAX_EMOTES)
        val seen = HashSet<String>()
        for (emote in emotes.sorted()) {
            checkFormat(emote.isNotBlank() && emote.length <= MAX_EMOTE_CHARS && seen.add(emote), "Invalid or duplicate emote")
            writeText(emote, MAX_EMOTE_BYTES)
        }
    }

    private fun DataInputStream.readDictionary(): Map<String, List<String>> {
        val count = readCount(MAX_LANGUAGES)
        val languages = TreeSet(String.CASE_INSENSITIVE_ORDER)
        var total = 0
        val result = LinkedHashMap<String, List<String>>()
        repeat(count) {
            val language = readText(MAX_LANGUAGE_BYTES)
            checkFormat(language.isNotBlank() && languages.add(language), "Invalid or duplicate dictionary language")
            val words = readCount(MAX_PERSONAL_WORDS - total)
            total += words
            val seen = HashSet<String>()
            result[language] = List(words) {
                readText(MAX_WORD_BYTES).also {
                    checkFormat(it.isNotBlank() && it.length <= MAX_WORD_CHARS && seen.add(it), "Invalid or duplicate dictionary word")
                }
            }
        }
        return result
    }

    private fun DataOutputStream.writeDictionary(dictionary: Map<String, List<String>>) {
        writeCount(dictionary.size, MAX_LANGUAGES)
        val languages = TreeSet(String.CASE_INSENSITIVE_ORDER)
        var total = 0
        for ((language, words) in dictionary.toSortedMap()) {
            checkFormat(language.isNotBlank() && languages.add(language), "Invalid or duplicate dictionary language")
            writeText(language, MAX_LANGUAGE_BYTES)
            writeCount(words.size, MAX_PERSONAL_WORDS - total)
            total += words.size
            val seen = HashSet<String>()
            for (word in words.sorted()) {
                checkFormat(word.isNotBlank() && word.length <= MAX_WORD_CHARS && seen.add(word), "Invalid or duplicate dictionary word")
                writeText(word, MAX_WORD_BYTES)
            }
        }
    }

    private fun DataInputStream.readRankings(): List<AdaptiveWordModel.Entry> {
        val count = readCount(AdaptiveWordModel.MAX_ENTRIES)
        val model = AdaptiveWordModel()
        return List(count) {
            AdaptiveWordModel.Entry(
                readText(MAX_LANGUAGE_BYTES),
                readText(MAX_WORD_BYTES),
                readInt(),
                readLong(),
            ).also { checkFormat(model.restore(it), "Invalid or duplicate ranking entry") }
        }
    }

    private fun DataOutputStream.writeRankings(rankings: List<AdaptiveWordModel.Entry>) {
        writeCount(rankings.size, AdaptiveWordModel.MAX_ENTRIES)
        val model = AdaptiveWordModel()
        for (entry in rankings.sortedWith(compareBy({ it.language }, { it.word }))) {
            checkFormat(model.restore(entry), "Invalid or duplicate ranking entry")
            writeText(entry.language, MAX_LANGUAGE_BYTES)
            writeText(entry.word, MAX_WORD_BYTES)
            writeInt(entry.strength)
            writeLong(entry.updatedAt)
        }
    }

    private fun DataInputStream.readSettings(): ProfileSettings {
        val activeTheme = if (readFlag()) readText(MAX_NAME_BYTES).also {
            checkFormat(it.isNotBlank(), "Empty active theme name")
        } else null
        val count = readCount(MAX_SETTINGS)
        val values = LinkedHashMap<String, Any>()
        repeat(count) {
            val key = readText(MAX_SETTING_KEY_BYTES)
            checkFormat(key.isNotBlank() && !values.containsKey(key), "Invalid or duplicate setting key")
            values[key] = when (readUnsignedByte()) {
                1 -> readFlag()
                2 -> readInt()
                3 -> readText(MAX_SETTING_STRING_BYTES)
                else -> throw IOException("Unknown profile setting type")
            }
        }
        return ProfileSettings(values, activeTheme)
    }

    private fun DataOutputStream.writeSettings(settings: ProfileSettings) {
        writeBoolean(settings.activeTheme != null)
        settings.activeTheme?.let {
            checkFormat(it.isNotBlank(), "Empty active theme name")
            writeText(it, MAX_NAME_BYTES)
        }
        writeCount(settings.values.size, MAX_SETTINGS)
        for ((key, value) in settings.values.toSortedMap()) {
            checkFormat(key.isNotBlank(), "Empty profile setting key")
            writeText(key, MAX_SETTING_KEY_BYTES)
            when (value) {
                is Boolean -> {
                    writeByte(1)
                    writeBoolean(value)
                }
                is Int -> {
                    writeByte(2)
                    writeInt(value)
                }
                is String -> {
                    writeByte(3)
                    writeText(value, MAX_SETTING_STRING_BYTES)
                }
                else -> throw IOException("Unknown profile setting type")
            }
        }
    }

    private fun DataInputStream.readFlag(): Boolean = when (readUnsignedByte()) {
        0 -> false
        1 -> true
        else -> throw IOException("Invalid profile flag")
    }

    private fun DataInputStream.readCount(limit: Int): Int = readInt().also {
        checkFormat(it in 0..limit, "Profile field exceeds its size limit")
    }

    private fun DataOutputStream.writeCount(count: Int, limit: Int) {
        checkFormat(count in 0..limit, "Profile field exceeds its size limit")
        writeInt(count)
    }

    private fun DataInputStream.readText(limit: Int): String {
        val bytes = ByteArray(readCount(limit))
        readFully(bytes)
        val text = Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes)).toString()
        checkFormat(isPersistableText(text), "Invalid profile text")
        return text
    }

    private fun DataOutputStream.writeText(text: String, limit: Int) {
        // Avoid allocating a large byte array for data that cannot possibly fit.
        checkFormat(text.length <= limit, "Profile field exceeds its size limit")
        checkFormat(isPersistableText(text), "Invalid profile text")
        val bytes = text.toByteArray(Charsets.UTF_8)
        writeCount(bytes.size, limit)
        write(bytes)
    }

    // SharedPreferences ultimately persists strings in XML. Reject illegal XML 1.0
    // code points, including NUL and unpaired UTF-16 surrogates, without normalization.
    internal fun isPersistableText(text: String): Boolean {
        var index = 0
        while (index < text.length) {
            val point = text.codePointAt(index)
            if (point != 9 && point != 10 && point != 13 && point !in 0x20..0xd7ff &&
                point !in 0xe000..0xfffd && point !in 0x10000..0x10ffff
            ) return false
            index += Character.charCount(point)
        }
        return true
    }

    private fun checkFormat(valid: Boolean, message: String) {
        if (!valid) throw IOException(message)
    }

    private class LimitedInput(private val source: InputStream) : InputStream() {
        private var remaining = MAX_BYTES

        override fun read(): Int {
            val next = source.read()
            if (next >= 0) {
                checkFormat(remaining > 0, "Profile exceeds size limit")
                remaining--
            }
            return next
        }

        override fun read(bytes: ByteArray, offset: Int, length: Int): Int {
            if (length == 0) return 0
            if (remaining == 0) return read() // EOF or one sentinel byte proving oversize.
            val count = source.read(bytes, offset, minOf(length, remaining))
            if (count > 0) remaining -= count
            else if (count == 0) {
                val next = read()
                if (next < 0) return -1
                bytes[offset] = next.toByte()
                return 1
            }
            return count
        }
    }

    private class LimitedOutput(private val destination: OutputStream) : OutputStream() {
        private var remaining = MAX_BYTES

        override fun write(value: Int) {
            checkFormat(remaining >= 1, "Profile exceeds size limit")
            destination.write(value)
            remaining--
        }

        override fun write(bytes: ByteArray, offset: Int, length: Int) {
            checkFormat(length in 0..remaining, "Profile exceeds size limit")
            destination.write(bytes, offset, length)
            remaining -= length
        }
    }
}
