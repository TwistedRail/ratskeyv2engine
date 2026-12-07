package com.ratskey.v2.data

import android.content.ContentValues
import android.content.Context
import android.content.SharedPreferences
import android.database.sqlite.SQLiteException
import android.provider.UserDictionary
import com.ratskey.engine.RankedLexicon
import com.ratskey.engine.DictionaryWordKey
import com.ratskey.engine.WordRecognitionEngine
import com.ratskey.v2.data.profile.ProfileCollectionRules
import com.ratskey.v2.layout.Language
import java.util.Locale

/** Called only by the recognition worker. Assets remain offline and immutable. */
class DictionaryRepository(
    private val context: Context,
    private val preferences: SharedPreferences =
        context.getSharedPreferences("personal_dictionary", Context.MODE_PRIVATE),
    private val useSystemDictionary: Boolean = true,
) {
    private val cache =
        object : LinkedHashMap<String, RankedLexicon>(4, .75f, true) {
            override fun removeEldestEntry(
                eldest: MutableMap.MutableEntry<String, RankedLexicon>?
            ): Boolean = size > 3
        }
    private val personalCache = mutableMapOf<String, RankedLexicon?>()

    fun engine(language: Language): WordRecognitionEngine {
        val dictionary =
            cache.getOrPut(language.code) {
                context.assets
                    .open("dictionaries/${language.dictionary}")
                    .reader(Charsets.UTF_8)
                    .use { RankedLexicon.read(it, language.rules.mapping, language.rules.locale) }
                    .also { require(it.size > 0) { "Empty dictionary for ${language.code}" } }
            }
        val personal =
            if (personalCache.containsKey(language.code)) personalCache[language.code]
            else {
                val loaded =
                    personalWords(language)
                        .takeIf { it.isNotEmpty() }
                        ?.let { RankedLexicon(it, language.rules.mapping, language.rules.locale) }
                personalCache[language.code] = loaded
                loaded
            }
        return WordRecognitionEngine(dictionary, language.rules, personal)
    }

    fun refreshPersonal(language: Language) {
        personalCache.remove(language.code)
    }

    /** Preserve the literal spelling, while treating canonical/case-equivalent entries as one. */
    fun saveWord(language: Language, word: String): Boolean = synchronized(saveLock) {
        if (!DictionaryWordKey.isSwipeable(word, language.rules.mapping)) return@synchronized false
        // Another IME/cache instance may have completed a prior explicit save.
        refreshPersonal(language)
        if (engine(language).containsWord(word)) return@synchronized true
        val previous = preferences.getStringSet(language.code, emptySet()).orEmpty().toSet()
        val next = previous + word
        // commit() is on the recognition worker. A failed write is not reported as a save.
        if (!preferences.edit().putStringSet(language.code, next).commit()) {
            preferences.edit().putStringSet(language.code, previous).commit()
            return@synchronized false
        }
        personalCache.remove(language.code)
        if (useSystemDictionary) try {
            val values = ContentValues().apply {
                put(UserDictionary.Words.WORD, word)
                put(UserDictionary.Words.FREQUENCY, 1)
                put(UserDictionary.Words.LOCALE, language.code)
                put(UserDictionary.Words.APP_ID, 0)
            }
            context.contentResolver.insert(UserDictionary.Words.CONTENT_URI, values)
        } catch (_: SecurityException) {} catch (_: IllegalArgumentException) {} catch (
            _: SQLiteException) {}
        true
    }

    /** App-owned entries only; no system dictionary access and no recognition asset load. */
    internal fun backupOwnedWords(languages: List<Language>): Map<String, List<String>> =
        synchronized(saveLock) {
            languages.sortedBy { it.code }.associate { language ->
                language.code to preferences.getStringSet(language.code, emptySet()).orEmpty().sorted()
            }.filterValues { it.isNotEmpty() }
        }

    /**
     * Merge all selected dictionaries in one preference commit under the same lock as
     * explicit word saving. Never mirror imported terms into Android's shared provider.
     */
    internal fun mergeBackupOwnedWords(entries: Map<Language, List<String>>): Boolean {
        require(entries.all { (language, words) ->
            words.all { DictionaryWordKey.isSwipeable(it, language.rules.mapping) }
        }) { "Invalid profile dictionary" }
        return synchronized(saveLock) {
            val previous = linkedMapOf<String, Set<String>?>()
            val merged = linkedMapOf<String, Set<String>>()
            for ((language, words) in entries) {
                val current = preferences.getStringSet(language.code, emptySet()).orEmpty().toSet()
                val next = ProfileCollectionRules.mergeOwnedWords(current, words, language.rules.locale)
                if (next != current) {
                    previous[language.code] = current.takeIf { preferences.contains(language.code) }
                    merged[language.code] = next
                }
            }
            if (merged.isEmpty()) return@synchronized true
            val editor = preferences.edit()
            merged.forEach { (key, value) -> editor.putStringSet(key, value) }
            val committed = editor.commit()
            if (!committed) {
                val rollback = preferences.edit()
                previous.forEach { (key, value) ->
                    if (value == null) rollback.remove(key) else rollback.putStringSet(key, value)
                }
                rollback.commit()
            }
            merged.keys.forEach(personalCache::remove)
            committed
        }
    }

    private fun personalWords(language: Language): List<String> {
        val words = LinkedHashSet(preferences.getStringSet(language.code, emptySet()).orEmpty())
        // Keep the legacy imported uppercase-name fallback, except for explicitly saved
        // app-owned words: their provider mirror must not make a language-local save global.
        val locallyOwned = mutableMapOf<String, Set<String>>()
        fun ownedByLocale(word: String, locale: String): Boolean {
            val code = locale.substringBefore('_').substringBefore('-')
            val caseLocale = Locale.forLanguageTag(code)
            val keys = locallyOwned.getOrPut(code) {
                preferences.getStringSet(code, emptySet()).orEmpty()
                    .map { DictionaryWordKey.normalize(it, caseLocale) }.toSet()
            }
            return DictionaryWordKey.normalize(word, caseLocale) in keys
        }
        if (useSystemDictionary) try {
            context.contentResolver
                .query(
                    UserDictionary.Words.CONTENT_URI,
                    arrayOf(UserDictionary.Words.WORD, UserDictionary.Words.LOCALE),
                    null,
                    null,
                    null,
                )
                ?.use { cursor ->
                    while (cursor.moveToNext()) {
                        val word = cursor.getString(0)
                        val locale = cursor.getString(1)
                        if (
                            !word.isNullOrEmpty() &&
                                '\n' !in word &&
                                '\r' !in word &&
                                locale != null &&
                                (locale == language.code ||
                                    locale.startsWith(language.code + "_") ||
                                    locale.startsWith(language.code + "-") ||
                                    (Character.isUpperCase(word[0]) && !ownedByLocale(word, locale)))
                        )
                            words.add(word)
                    }
                }
        } catch (_: SecurityException) {} catch (_: IllegalArgumentException) {} catch (
            _: SQLiteException) {}
        return words.toList()
    }
    companion object {
        private val saveLock = Any()
    }
}
