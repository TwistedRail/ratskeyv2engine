package com.ratskey.v2.data.profile

import com.ratskey.engine.AdaptiveWordModel
import com.ratskey.v2.data.EmoteCatalog
import java.io.IOException
import java.util.TreeSet

/** Shared structural limits for the JSON-only profile format. Store validation is separate. */
internal object ProfileArchiveValidation {
    const val MAX_BYTES = 8 * 1024 * 1024
    private const val MAX_THEMES = 1024
    private const val MAX_NAME_BYTES = 4096
    private const val MAX_THEME_JSON_BYTES = 256 * 1024
    private const val MAX_EMOTES = 32_768
    private const val MAX_LANGUAGES = 64
    private const val MAX_LANGUAGE_BYTES = 32
    private const val MAX_PERSONAL_WORDS = 65_536
    private const val MAX_WORD_CHARS = AdaptiveWordModel.MAX_WORD_LENGTH
    private const val MAX_SETTINGS = 1024
    private const val MAX_SETTING_KEY_BYTES = 256
    private const val MAX_SETTING_STRING_BYTES = 4096

    fun validate(archive: ProfileArchive) {
        archive.themes?.let { themes ->
            valid(themes.size <= MAX_THEMES)
            val names = TreeSet(String.CASE_INSENSITIVE_ORDER)
            for (theme in themes) {
                valid(theme.name.isNotBlank() && names.add(theme.name))
                text(theme.name, MAX_NAME_BYTES)
                valid(theme.profileJson.isNotBlank() && theme.baselineJson.isNotBlank())
                text(theme.profileJson, MAX_THEME_JSON_BYTES)
                text(theme.baselineJson, MAX_THEME_JSON_BYTES)
            }
        }
        archive.emotes?.let { emotes ->
            valid(emotes.size <= MAX_EMOTES)
            val seen = HashSet<String>()
            for (emote in emotes) {
                valid(emote.isNotBlank() && emote.length <= EmoteCatalog.MAX_TEXT_LENGTH && seen.add(emote))
                text(emote, EmoteCatalog.MAX_TEXT_LENGTH * 3)
            }
        }
        archive.personalDictionary?.let { dictionary ->
            valid(dictionary.size <= MAX_LANGUAGES)
            val languages = TreeSet(String.CASE_INSENSITIVE_ORDER)
            var total = 0
            for ((language, words) in dictionary) {
                valid(language.isNotBlank() && languages.add(language))
                text(language, MAX_LANGUAGE_BYTES)
                valid(words.size <= MAX_PERSONAL_WORDS - total)
                total += words.size
                val seen = HashSet<String>()
                for (word in words) {
                    valid(word.isNotBlank() && word.length <= MAX_WORD_CHARS && seen.add(word))
                    text(word, MAX_WORD_CHARS * 3)
                }
            }
        }
        archive.rankings?.let { rankings ->
            valid(rankings.size <= AdaptiveWordModel.MAX_ENTRIES)
            val model = AdaptiveWordModel()
            for (entry in rankings) {
                valid(model.restore(entry))
                text(entry.language, MAX_LANGUAGE_BYTES)
                text(entry.word, MAX_WORD_CHARS * 3)
            }
        }
        archive.settings?.let { settings ->
            valid(settings.values.size <= MAX_SETTINGS)
            settings.activeTheme?.let { valid(it.isNotBlank()); text(it, MAX_NAME_BYTES) }
            for ((key, value) in settings.values) {
                valid(key.isNotBlank())
                text(key, MAX_SETTING_KEY_BYTES)
                when (value) {
                    is Boolean, is Int -> Unit
                    is String -> text(value, MAX_SETTING_STRING_BYTES)
                    else -> valid(false)
                }
            }
        }
    }

    private fun text(value: String, limit: Int) {
        valid(value.length <= limit && isPersistableText(value))
        valid(value.toByteArray(Charsets.UTF_8).size <= limit)
    }

    // SharedPreferences ultimately persists strings in XML. Reject illegal XML 1.0
    // code points, including NUL and unpaired UTF-16 surrogates, without normalization.
    fun isPersistableText(text: String): Boolean {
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

    private fun valid(condition: Boolean) {
        if (!condition) throw IOException("Invalid profile field or size")
    }
}
