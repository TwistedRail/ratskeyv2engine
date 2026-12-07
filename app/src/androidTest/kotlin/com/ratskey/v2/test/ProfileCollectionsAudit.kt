package com.ratskey.v2.test

import android.content.Context
import android.content.ContextWrapper
import com.ratskey.v2.data.EmoteCatalog
import com.ratskey.v2.data.KeyboardTheme
import com.ratskey.v2.data.ThemeStore
import com.ratskey.v2.data.profile.JsonProfileArchiveCodec
import com.ratskey.v2.data.profile.ProfileArchiveValidation
import com.ratskey.v2.data.profile.ProfileCollections
import com.ratskey.v2.data.profile.ProfileSection
import com.ratskey.v2.data.profile.ProfileSettings
import java.io.ByteArrayOutputStream
import java.util.UUID

/** Real Android preference/JSON roundtrip in disposable, isolated names; never edit live stores. */
internal object ProfileCollectionsAudit {
    fun run(context: Context): String {
        val token = UUID.randomUUID().toString()
        val source = isolated(context, "rk_profile_${token}_source")
        val target = isolated(context, "rk_profile_${token}_target")
        try {
            val sourceThemes = ThemeStore(source)
            val targetThemes = ThemeStore(target)
            val baseline = KeyboardTheme.carbon().copy(name = "Checkpoint theme")
            val edited = baseline.copy(accent = 0xff55aa99.toInt())
            sourceThemes.create(edited, baseline)
            val localTheme = baseline.copy(accent = 0xffdb03a5.toInt())
            targetThemes.create(localTheme, localTheme)
            // A pre-existing orphaned reset record must never be overwritten.
            val occupiedName = "Checkpoint theme (imported)"
            target.pref("keyboard_themes").edit()
                .putString("original:$occupiedName", "malformed baseline").commit()

            val sourceEmotes = EmoteCatalog(source)
            check(sourceEmotes.save("  (ツ)  "))
            check(sourceEmotes.save(" 🦊 "))
            val multiline = "  /\\_/\\  \n ( o.o ) \n\n\t > ^ <  \n"
            check(sourceEmotes.save(multiline))
            val targetEmotes = EmoteCatalog(target)
            check(targetEmotes.save("local emote"))
            check(targetEmotes.save("  (ツ)  "))

            source.pref("personal_dictionary").edit().putStringSet("en", setOf("Test", "Backupword")).commit()
            target.pref("personal_dictionary").edit().putStringSet("en", setOf("test", "Localword")).commit()
            source.pref("keyboard_preferences").edit().putString("language", "en")
                .putInt("font_key", 23).putLong("adaptive_word_ranking_reset_revision", 15L).commit()
            target.pref("keyboard_preferences").edit().putString("language", "fr")
                .putInt("font_key", 14).putLong("adaptive_word_ranking_reset_revision", 77L)
                .putString("unrelated", "local").commit()

            val sections = setOf(ProfileSection.THEMES, ProfileSection.EMOTES,
                ProfileSection.PERSONAL_DICTIONARY, ProfileSection.SETTINGS)
            val snapshot = ProfileCollections(source).snapshot(sections, setOf(edited.name))
            val encoded = ByteArrayOutputStream().also { JsonProfileArchiveCodec.write(snapshot, it) }.toByteArray()
            check(encoded.size in 1..ProfileArchiveValidation.MAX_BYTES)
            val profile = JsonProfileArchiveCodec.read(encoded.inputStream())
            check(profile.copy(themes = null) == snapshot.copy(themes = null))
            check(profile.themes!!.size == snapshot.themes!!.size)
            for ((a, b) in profile.themes!!.zip(snapshot.themes!!)) {
                check(a.name == b.name && JsonProfileArchiveCodec.equivalentThemeJson(a.profileJson, b.profileJson) &&
                    JsonProfileArchiveCodec.equivalentThemeJson(a.baselineJson, b.baselineJson))
            }
            check(profile.sections() == sections)
            check(JsonProfileArchiveCodec.equivalentThemeJson(profile.themes!!.single().profileJson, sourceThemes.encode(edited)))
            check(JsonProfileArchiveCodec.equivalentThemeJson(profile.themes!!.single().baselineJson, sourceThemes.encode(baseline)))
            check(profile.settings!!.activeTheme == edited.name)
            check(profile.settings!!.values["font_key_large"] == 46)
            check(!profile.settings!!.values.containsKey("adaptive_word_ranking_reset_revision"))
            val store = ProfileCollections(target)

            // Invalid data in any selected section prevents writes even to valid sections.
            val invalid = profile.copy(settings = ProfileSettings(mapOf("diagnostic_text" to "invalid"), null))
            val originalState = store.snapshot(sections, setOf(localTheme.name))
            check(runCatching { store.importSelected(invalid) }.exceptionOrNull() is IllegalArgumentException)
            check(store.snapshot(sections, setOf(localTheme.name)) == originalState)
            val badTheme = profile.copy(themes = listOf(profile.themes!!.single().copy(profileJson = "[".repeat(17) + "]".repeat(17))))
            check(runCatching { store.importSelected(badTheme) }.exceptionOrNull() is IllegalArgumentException)
            check(store.snapshot(sections, setOf(localTheme.name)) == originalState)

            // Theme-only transfer preserves active selection while adding a new collision-safe copy.
            val themeOnly = profile.selected(setOf(ProfileSection.THEMES), setOf(edited.name))
            val first = store.importSelected(themeOnly)
            check(first.completed == setOf(ProfileSection.THEMES) && first.failed.isEmpty())
            check(first.renamedThemes == 1)
            check(targetThemes.active() == localTheme)
            val imported = "Checkpoint theme (imported 2)"
            check(store.themeNames() == listOf(edited.name, imported))
            check(targetThemes.original(imported) == baseline.copy(name = imported))
            check(target.pref("keyboard_themes").getString("original:$occupiedName", null) == "malformed baseline")

            // A settings-only retry must not resolve an unrelated custom by name. Exact
            // source evidence from the complete archive finds the previously renamed copy.
            val settingsOnly = profile.selected(setOf(ProfileSection.SETTINGS), emptySet())
            val withoutProof = store.importSelected(settingsOnly)
            check(withoutProof.completed == setOf(ProfileSection.SETTINGS) && withoutProof.skippedActiveTheme)
            check(targetThemes.active() == localTheme)
            val withProof = store.importSelected(settingsOnly, profile.themes!!.single())
            check(withProof.completed == setOf(ProfileSection.SETTINGS) && !withProof.skippedActiveTheme)
            check(targetThemes.active() == edited.copy(name = imported))

            val settingsOnlyExport = ProfileCollections(source).snapshot(setOf(ProfileSection.SETTINGS), emptySet())
            check(settingsOnlyExport.settings!!.activeTheme == null)
            sourceThemes.select("Graphite")
            val presetSettings = ProfileCollections(source).snapshot(setOf(ProfileSection.SETTINGS), emptySet())
            check(presetSettings.settings!!.activeTheme == "Graphite")
            check(!store.importSelected(presetSettings).skippedActiveTheme && targetThemes.active().name == "Graphite")
            sourceThemes.select(edited.name)

            val report = store.importSelected(profile)
            check(report.completed == sections && report.failed.isEmpty() && report.renamedThemes == 0)
            check(!report.skippedActiveTheme)
            check(targetThemes.active() == edited.copy(name = imported))
            check(targetThemes.original(imported) == baseline.copy(name = imported))
            check(store.themeNames() == listOf(edited.name, imported))
            check(targetEmotes.customSnapshot() == setOf("local emote", "  (ツ)  ", " 🦊 ", multiline))
            check(target.pref("personal_dictionary").getStringSet("en", emptySet()) ==
                setOf("test", "Localword", "Backupword"))
            val settings = target.pref("keyboard_preferences")
            check(settings.getString("language", null) == "en" && settings.getInt("font_key_large", 0) == 46)
            check(!settings.contains("font_key") && settings.getLong("adaptive_word_ranking_reset_revision", 0L) == 77L)
            check(settings.getString("unrelated", null) == "local")
            val merged = store.snapshot(sections, store.themeNames().toSet())
            check(store.importSelected(profile).renamedThemes == 0)
            check(store.snapshot(sections, store.themeNames().toSet()) == merged)

            // Editing and deleting custom records never replaces built-ins or other custom values.
            check(targetEmotes.replace(" 🦊 ", "🦊  "))
            check(!targetEmotes.replace("🦊  ", "  (ツ)  "))
            check(!targetEmotes.remove("(◕‿◕)"))
            check(targetEmotes.remove("🦊  "))
            check(!targetEmotes.remove("🦊  "))
            check(targetEmotes.customSnapshot() == setOf("local emote", "  (ツ)  ", multiline))
            return "PASS isolated profile collections: strict prevalidation, selective themes, protected collision/baseline, idempotent merge, typed settings, exact emote edit/remove"
        } finally {
            for (fixture in listOf(source, target)) for (name in listOf(
                "keyboard_themes", "emotes", "personal_dictionary", "keyboard_preferences",
            )) fixture.pref(name).edit().clear().commit()
        }
    }

    private fun isolated(context: Context, prefix: String) = object : ContextWrapper(context) {
        override fun getApplicationContext(): Context = this
        override fun getSharedPreferences(name: String, mode: Int) =
            baseContext.getSharedPreferences("${prefix}_$name", mode)
    }

    private fun Context.pref(name: String) = getSharedPreferences(name, Context.MODE_PRIVATE)
}
