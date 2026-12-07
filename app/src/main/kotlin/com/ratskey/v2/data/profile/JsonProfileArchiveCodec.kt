package com.ratskey.v2.data.profile

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import com.google.gson.Strictness
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import com.google.gson.stream.JsonWriter
import com.ratskey.engine.AdaptiveWordModel
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.io.OutputStreamWriter
import java.io.Reader
import java.io.StringReader
import java.math.BigDecimal
import java.nio.charset.CodingErrorAction

/**
 * Human-readable RatsKey profile, independent of APK ID/build or Android JSON classes.
 * Theme records are actual nested objects. Selection is represented by absent sections;
 * empty arrays/maps are still present sections. Caller-owned streams remain open.
 *
 * Strict streaming parsing bounds nesting and allocation before building a tree and
 * rejects duplicate keys even inside theme records. The shared structural validator enforces
 * size, text, collection bounds and ranking model invariants.
 */
internal object JsonProfileArchiveCodec {
    private const val FORMAT = "RatsKeyProfile"
    private const val VERSION = 1
    private const val MAX_DEPTH = 20
    private const val MAX_NODES = 524_288
    private const val MAX_ITEMS = 65_536
    private const val MAX_THEME_BYTES = 256 * 1024
    private const val MAX_NUMBER_CHARS = 128
    private val topKeys = setOf("format", "version", "themes", "emotes", "personalDictionary", "rankings", "settings")

    fun read(input: InputStream): ProfileArchive {
        // Use a reporting decoder instead of silently replacing malformed UTF-8 with U+FFFD.
        val decoder = Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        val root = parse(InputStreamReader(LimitedInput(input), decoder)).obj()
        keys(root, topKeys, setOf("format", "version"))
        checkFormat(root.field("format").text() == FORMAT)
        checkFormat(root.field("version").integer() == VERSION, "Unsupported JSON profile version")
        val archive = ProfileArchive(
            themes = root.get("themes")?.array()?.map { it.obj().let { theme ->
                keys(theme, setOf("name", "profile", "baseline"))
                ProfileTheme(theme.field("name").text(), theme.field("profile").obj().toString(),
                    theme.field("baseline").obj().toString())
            } },
            emotes = root.get("emotes")?.array()?.map { it.text() },
            personalDictionary = root.get("personalDictionary")?.obj()?.entrySet()?.associate { (language, words) ->
                language to words.array().map { it.text() }
            },
            rankings = root.get("rankings")?.array()?.map { it.obj().let { rank ->
                keys(rank, setOf("language", "word", "strength", "updatedAt"))
                AdaptiveWordModel.Entry(rank.field("language").text(), rank.field("word").text(),
                    rank.field("strength").integer(), rank.field("updatedAt").longInteger())
            } },
            settings = root.get("settings")?.obj()?.let { settings ->
                keys(settings, setOf("values", "activeTheme"))
                ProfileSettings(
                    settings.field("values").obj().entrySet().associate { (key, element) ->
                        val primitive = element.primitive()
                        key to when {
                            primitive.isBoolean -> primitive.asBoolean
                            primitive.isNumber -> primitive.integer()
                            primitive.isString -> primitive.text()
                            else -> invalid()
                        }
                    },
                    settings.field("activeTheme").let { if (it.isJsonNull) null else it.text() },
                )
            },
        )
        validateArchive(archive)
        return archive
    }

    /** Validate and encode into bounded temporary memory before touching the destination. */
    fun write(archive: ProfileArchive, output: OutputStream) {
        validateArchive(archive)
        checkWriteBudget(archive)
        val themeNodes = intArrayOf(MAX_NODES)
        val root = JsonObject().apply {
            addProperty("format", FORMAT)
            addProperty("version", VERSION)
            archive.themes?.let { themes ->
                add("themes", JsonArray().apply {
                    themes.forEach { theme ->
                        add(JsonObject().apply {
                            addProperty("name", theme.name)
                            add("profile", parseTheme(theme.profileJson, themeNodes))
                            add("baseline", parseTheme(theme.baselineJson, themeNodes))
                        })
                    }
                })
            }
            archive.emotes?.let { add("emotes", strings(it)) }
            archive.personalDictionary?.let { dictionary ->
                add("personalDictionary", JsonObject().apply {
                    dictionary.toSortedMap().forEach { (language, words) -> add(language, strings(words)) }
                })
            }
            archive.rankings?.let { ranks ->
                add("rankings", JsonArray().apply {
                    ranks.forEach { rank ->
                        add(JsonObject().apply {
                            addProperty("language", rank.language)
                            addProperty("word", rank.word)
                            addProperty("strength", rank.strength)
                            addProperty("updatedAt", rank.updatedAt)
                        })
                    }
                })
            }
            archive.settings?.let { settings ->
                add("settings", JsonObject().apply {
                    add("values", JsonObject().apply {
                        settings.values.toSortedMap().forEach { (key, value) ->
                            when (value) {
                                is Boolean -> addProperty(key, value)
                                is Int -> addProperty(key, value)
                                is String -> addProperty(key, value)
                                else -> invalid()
                            }
                        }
                    })
                    add("activeTheme", settings.activeTheme?.let(::JsonPrimitive) ?: JsonNull.INSTANCE)
                })
            }
        }
        // Check the writer's complete combined tree against the same parser limits.
        validateTree(root, 0, intArrayOf(MAX_NODES))
        val buffer = ByteArrayOutputStream()
        val target = OutputStreamWriter(LimitedOutput(buffer), Charsets.UTF_8.newEncoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT))
        val writer = JsonWriter(target).apply {
            strictness = Strictness.STRICT
            setIndent("  ")
            serializeNulls = true
            isHtmlSafe = false
        }
        writeValue(writer, root)
        writer.flush()
        target.write("\n")
        target.flush()
        buffer.writeTo(output)
    }

    /**
     * Exact structure and decoded value comparison, not JSON spelling equality.
     * Different safe escaping, property order, whitespace or 1 versus 1.0 does
     * not justify rejecting an otherwise identical ThemeStore record.
     */
    fun equivalentThemeJson(a: String, b: String): Boolean = try {
        equivalent(parseTheme(a), parseTheme(b))
    } catch (_: Exception) { false }

    private fun equivalent(a: JsonElement, b: JsonElement): Boolean = when {
        a.isJsonNull -> b.isJsonNull
        a.isJsonObject && b.isJsonObject -> {
            val ao = a.asJsonObject
            val bo = b.asJsonObject
            ao.keySet() == bo.keySet() && ao.entrySet().all { (key, value) -> equivalent(value, bo.get(key)) }
        }
        a.isJsonArray && b.isJsonArray -> {
            a.asJsonArray.size() == b.asJsonArray.size() &&
                a.asJsonArray.indices().all { equivalent(a.asJsonArray[it], b.asJsonArray[it]) }
        }
        a.isJsonPrimitive && b.isJsonPrimitive -> {
            val ap = a.asJsonPrimitive
            val bp = b.asJsonPrimitive
            when {
                ap.isNumber && bp.isNumber -> decimal(ap.asString).compareTo(decimal(bp.asString)) == 0
                ap.isBoolean && bp.isBoolean -> ap.asBoolean == bp.asBoolean
                ap.isString && bp.isString -> ap.asString == bp.asString
                else -> false
            }
        }
        else -> false
    }

    private fun JsonArray.indices() = 0 until size()

    private fun parseTheme(text: String, nodes: IntArray = intArrayOf(MAX_NODES)): JsonObject {
        checkFormat(text.length <= MAX_THEME_BYTES && ProfileArchiveValidation.isPersistableText(text) &&
            text.toByteArray(Charsets.UTF_8).size <= MAX_THEME_BYTES, "Invalid profile theme")
        return parse(StringReader(text), nodes).obj()
    }

    private fun validateArchive(archive: ProfileArchive) =
        ProfileArchiveValidation.validate(archive)

    /** Reject an excessive aggregate before creating trees, not only when the writer
     * eventually hits the byte cap. Actual UTF-8/escaping/indent size is checked below. */
    private fun checkWriteBudget(archive: ProfileArchive) {
        var remaining = ProfileArchiveValidation.MAX_BYTES
        fun count(text: String) {
            checkFormat(text.length <= remaining, "Profile exceeds size limit")
            remaining -= text.length
        }
        archive.themes?.forEach { count(it.name); count(it.profileJson); count(it.baselineJson) }
        archive.emotes?.forEach(::count)
        archive.personalDictionary?.forEach { (language, words) ->
            count(language)
            words.forEach(::count)
        }
        archive.rankings?.forEach { count(it.language); count(it.word) }
        archive.settings?.let { settings ->
            settings.activeTheme?.let(::count)
            settings.values.forEach { (key, value) -> count(key); if (value is String) count(value) }
        }
    }

    private fun strings(values: List<String>) = JsonArray().apply { values.forEach(::add) }

    private fun keys(value: JsonObject, accepted: Set<String>, required: Set<String> = accepted) {
        checkFormat(value.keySet().all { it in accepted } && value.keySet().containsAll(required))
    }

    private fun JsonObject.field(name: String) = get(name) ?: invalid()
    private fun JsonElement.obj(): JsonObject = if (isJsonObject) asJsonObject else invalid()
    private fun JsonElement.array(): JsonArray = if (isJsonArray) asJsonArray else invalid()
    private fun JsonElement.primitive(): JsonPrimitive = if (isJsonPrimitive) asJsonPrimitive else invalid()
    private fun JsonElement.text(): String = primitive().let { if (it.isString) it.asString else invalid() }
    private fun JsonElement.integer(): Int = primitive().let {
        checkFormat(it.isNumber)
        it.asString.toIntOrNull() ?: invalid()
    }
    private fun JsonElement.longInteger(): Long = primitive().let {
        checkFormat(it.isNumber)
        it.asString.toLongOrNull() ?: invalid()
    }

    private fun parse(input: Reader, nodes: IntArray = intArrayOf(MAX_NODES)): JsonElement = try {
        val reader = JsonReader(input).apply { strictness = Strictness.STRICT }
        val result = readValue(reader, 0, nodes)
        checkFormat(reader.peek() == JsonToken.END_DOCUMENT, "Unexpected data after profile")
        result
    } catch (_: IOException) {
        // Do not retain parser paths, user-provided property names or values in errors.
        invalid()
    } catch (_: IllegalStateException) {
        invalid()
    } catch (_: NumberFormatException) {
        invalid()
    }

    private fun readValue(reader: JsonReader, depth: Int, nodes: IntArray): JsonElement {
        checkFormat(nodes[0]-- > 0, "Profile exceeds structure limit")
        return when (reader.peek()) {
            JsonToken.BEGIN_OBJECT -> {
                checkFormat(depth < MAX_DEPTH)
                reader.beginObject()
                val obj = JsonObject()
                while (reader.hasNext()) {
                    checkFormat(obj.size() < MAX_ITEMS)
                    val name = reader.nextName()
                    checkFormat(ProfileArchiveValidation.isPersistableText(name) && !obj.has(name), "Duplicate or invalid profile key")
                    obj.add(name, readValue(reader, depth + 1, nodes))
                }
                reader.endObject()
                obj
            }
            JsonToken.BEGIN_ARRAY -> {
                checkFormat(depth < MAX_DEPTH)
                reader.beginArray()
                val array = JsonArray()
                while (reader.hasNext()) {
                    checkFormat(array.size() < MAX_ITEMS)
                    array.add(readValue(reader, depth + 1, nodes))
                }
                reader.endArray()
                array
            }
            JsonToken.STRING -> JsonPrimitive(reader.nextString().also {
                checkFormat(ProfileArchiveValidation.isPersistableText(it), "Invalid profile text")
            })
            JsonToken.NUMBER -> JsonPrimitive(reader.nextString().let { number ->
                decimal(number) // Bound number length/exponent before using it.
                LexicalNumber(number)
            })
            JsonToken.BOOLEAN -> JsonPrimitive(reader.nextBoolean())
            JsonToken.NULL -> { reader.nextNull(); JsonNull.INSTANCE }
            else -> invalid()
        }
    }

    private fun decimal(value: String): BigDecimal {
        checkFormat(value.length <= MAX_NUMBER_CHARS)
        val number = value.toBigDecimalOrNull() ?: invalid()
        checkFormat(number.scale() in -1024..1024, "Profile number exceeds limit")
        return number
    }

    /** Keep the number's lexical representation for exact Int/Long type validation. */
    private class LexicalNumber(private val text: String) : Number() {
        override fun toByte() = toInt().toByte()
        override fun toShort() = toInt().toShort()
        override fun toInt() = text.toBigDecimal().toInt()
        override fun toLong() = text.toBigDecimal().toLong()
        override fun toFloat() = text.toFloat()
        override fun toDouble() = text.toDouble()
        override fun toString() = text
    }

    private fun validateTree(value: JsonElement, depth: Int, nodes: IntArray) {
        checkFormat(nodes[0]-- > 0)
        if (value.isJsonObject) {
            checkFormat(depth < MAX_DEPTH && value.asJsonObject.size() <= MAX_ITEMS)
            value.asJsonObject.entrySet().forEach { (key, child) ->
                checkFormat(ProfileArchiveValidation.isPersistableText(key))
                validateTree(child, depth + 1, nodes)
            }
        } else if (value.isJsonArray) {
            checkFormat(depth < MAX_DEPTH && value.asJsonArray.size() <= MAX_ITEMS)
            value.asJsonArray.forEach { validateTree(it, depth + 1, nodes) }
        } else if (value.isJsonPrimitive) {
            val p = value.asJsonPrimitive
            if (p.isString) checkFormat(ProfileArchiveValidation.isPersistableText(p.asString))
            if (p.isNumber) decimal(p.asString)
        }
    }

    private fun writeValue(writer: JsonWriter, value: JsonElement) {
        when {
            value.isJsonNull -> writer.nullValue()
            value.isJsonObject -> {
                writer.beginObject()
                value.asJsonObject.entrySet().forEach { (key, child) ->
                    writer.name(key)
                    writeValue(writer, child)
                }
                writer.endObject()
            }
            value.isJsonArray -> {
                writer.beginArray()
                value.asJsonArray.forEach { writeValue(writer, it) }
                writer.endArray()
            }
            else -> {
                val p = value.asJsonPrimitive
                when {
                    p.isBoolean -> writer.value(p.asBoolean)
                    p.isNumber -> writer.value(p.asNumber)
                    else -> writer.value(p.asString)
                }
            }
        }
    }

    private fun invalid(): Nothing = throw IOException("Invalid JSON profile")
    private fun checkFormat(valid: Boolean, message: String = "Invalid JSON profile") {
        if (!valid) throw IOException(message)
    }

    private class LimitedInput(private val source: InputStream) : InputStream() {
        private var remaining = ProfileArchiveValidation.MAX_BYTES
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
            if (remaining == 0) return read() // EOF or one sentinel proving oversize.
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
        private var remaining = ProfileArchiveValidation.MAX_BYTES
        override fun write(value: Int) {
            checkFormat(remaining > 0, "Profile exceeds size limit")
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
