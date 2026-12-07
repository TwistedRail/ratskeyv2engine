package com.ratskey.v2.data.profile

import android.content.Context
import android.content.SharedPreferences
import com.ratskey.engine.DictionaryWordKey
import com.ratskey.v2.data.DictionaryRepository
import com.ratskey.v2.data.EmoteCatalog
import com.ratskey.v2.data.ThemeStore
import com.ratskey.v2.layout.LayoutRepository
import com.ratskey.v2.ui.KeyboardTypography

internal data class CollectionImportResult(
    val completed: Set<ProfileSection>,
    val failed: Set<ProfileSection>,
    val renamedThemes: Int,
    val skippedActiveTheme: Boolean,
)

/** Selected profile sections without the asynchronously owned adaptive ranking model. Worker only. */
internal class ProfileCollections(context: Context) {
    private val app = context.applicationContext
    private val themes = ThemeStore(app)
    private val emotes = EmoteCatalog(app)
    private val dictionaries = DictionaryRepository(app, useSystemDictionary = false)
    private val preferences = app.getSharedPreferences("keyboard_preferences", Context.MODE_PRIVATE)
    private val languages = LayoutRepository(app).languages.associateBy { it.code }
    private val rules = ProfileSettingsRules(languages.keys,
        languages.values.filter { it.latin }.mapTo(HashSet()) { it.code })

    fun themeNames(): List<String> = themes.backupThemeNames()

    fun snapshot(sections: Set<ProfileSection>, themeNames: Set<String>): ProfileArchive {
        val themeRecords = if (ProfileSection.THEMES in sections) themes.backupThemes(themeNames) else null
        val archive = ProfileArchive(
            themes = themeRecords,
            emotes = if (ProfileSection.EMOTES in sections) emotes.customSnapshot().sorted() else null,
            personalDictionary = if (ProfileSection.PERSONAL_DICTIONARY in sections)
                dictionaries.backupOwnedWords(languages.values.toList()) else null,
            settings = if (ProfileSection.SETTINGS in sections)
                ProfileSettings(rules.snapshot(preferences.all),
                    themes.backupActiveName(themeRecords.orEmpty().mapTo(HashSet()) { it.name })) else null,
        )
        // An invalid/malformed local record cannot cause us to emit an unrestorable file.
        validate(archive)
        return archive
    }

    /** All supplied non-ranking data must be semantically valid before any writes begin. */
    fun validate(archive: ProfileArchive) {
        archive.themes?.let(themes::validateBackupThemes)
        archive.emotes?.let { EmoteCatalog.validateBackup(it) }
        archive.personalDictionary?.forEach { (code, words) ->
            val language = requireNotNull(languages[code]) { "Unsupported profile dictionary language" }
            require(words.toSet().size == words.size &&
                words.all { DictionaryWordKey.isSwipeable(it, language.rules.mapping) }) {
                "Invalid profile dictionary"
            }
        }
        archive.settings?.let { settings ->
            rules.validate(settings.values)
            require(settings.activeTheme == null || ProfileCollectionRules.validName(settings.activeTheme)) {
                "Invalid active theme"
            }
        }
    }

    /**
     * Each section makes one preference edit under its store's mutation lock where applicable.
     * An I/O failure can leave earlier successful sections applied; report per-section outcome.
     * Never silently overwrite a conflicting theme nor replace existing dictionary/emote entries.
     */
    fun importSelected(archive: ProfileArchive, activeThemeEvidence: ProfileTheme? = null): CollectionImportResult {
        validate(archive)
        val selectedEvidence = archive.themes?.firstOrNull { it.name == archive.settings?.activeTheme }
        // The caller may provide the source record even if its section was removed for a
        // partial retry. Validate identity and content before any selected preferences mutate.
        activeThemeEvidence?.let {
            require(it.name == archive.settings?.activeTheme && (selectedEvidence == null || it == selectedEvidence)) {
                "Invalid active theme evidence"
            }
            themes.validateBackupThemes(listOf(it))
        }
        val evidence = selectedEvidence ?: activeThemeEvidence
        val complete = linkedSetOf<ProfileSection>()
        val failed = linkedSetOf<ProfileSection>()
        var renamed = 0
        var skippedActive = false
        var nameMapping = emptyMap<String, String>()
        fun result(section: ProfileSection, success: Boolean) {
            if (success) complete.add(section) else failed.add(section)
        }

        archive.themes?.let { incoming ->
            val merged = runCatching { themes.mergeBackupThemes(incoming) }.getOrNull()
            result(ProfileSection.THEMES, merged?.success == true)
            if (merged?.success == true) {
                renamed = merged.renamed
                nameMapping = merged.nameMapping
            }
        }
        archive.emotes?.let { incoming ->
            result(ProfileSection.EMOTES, runCatching { emotes.mergeBackup(incoming) }.getOrDefault(false))
        }
        archive.personalDictionary?.let { incoming ->
            result(ProfileSection.PERSONAL_DICTIONARY, runCatching {
                dictionaries.mergeBackupOwnedWords(incoming.mapKeys { (code, _) -> languages.getValue(code) })
            }.getOrDefault(false))
        }
        archive.settings?.let { settings ->
            var applied = runCatching { importSettings(settings.values) }.getOrDefault(false)
            settings.activeTheme?.let { sourceName ->
                // A failed theme import must not activate an existing, unrelated theme with
                // the same name. Otherwise resolve an exact local identity from the source
                // record (or an available non-custom preset when no record was exported).
                if (!applied || (ProfileSection.THEMES in failed &&
                        archive.themes?.any { it.name == sourceName } == true)) {
                    skippedActive = true
                } else {
                    val activation = runCatching {
                        themes.selectBackupActive(sourceName, evidence, nameMapping[sourceName])
                    }.getOrDefault(ThemeStore.BackupActiveResult.FAILED)
                    skippedActive = activation != ThemeStore.BackupActiveResult.SELECTED
                    if (activation == ThemeStore.BackupActiveResult.FAILED) applied = false
                }
            }
            result(ProfileSection.SETTINGS, applied)
        }
        return CollectionImportResult(complete, failed, renamed, skippedActive)
    }

    private fun importSettings(values: Map<String, Any>): Boolean {
        // The typed allowlist has already been checked. Preserve unrelated preferences
        // (including ranking-generation markers) and remove the obsolete key-size alias
        // only when importing its canonical replacement.
        val editedKeys = values.keys + if (KeyboardTypography.KEY in values) setOf("font_key") else emptySet()
        val previous = preferences.all.filterKeys { it in editedKeys }
        val editor = preferences.edit()
        values.forEach { (key, value) -> editor.putValue(key, value) }
        if (KeyboardTypography.KEY in values) editor.remove("font_key")
        if (editor.commit()) return true
        val rollback = preferences.edit()
        editedKeys.forEach { key -> rollback.putValue(key, previous[key]) }
        rollback.commit()
        return false
    }

    private fun SharedPreferences.Editor.putValue(key: String, value: Any?) {
        // Long/Float/Set could occur in a corrupted old preference and may only be
        // restored during rollback. The archive allowlist accepts none of them.
        when (value) {
            null -> remove(key)
            is Boolean -> putBoolean(key, value)
            is Int -> putInt(key, value)
            is String -> putString(key, value)
            is Float -> putFloat(key, value)
            is Long -> putLong(key, value)
            is Set<*> -> putStringSet(key, value.filterIsInstance<String>().toSet())
            else -> error("Unsupported preference type")
        }
    }
}
