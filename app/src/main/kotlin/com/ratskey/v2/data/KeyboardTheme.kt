package com.ratskey.v2.data

import android.content.Context
import android.graphics.Color
import com.ratskey.v2.data.profile.JsonProfileArchiveCodec
import com.ratskey.v2.data.profile.ProfileArchiveValidation
import com.ratskey.v2.data.profile.ProfileCollectionRules
import com.ratskey.v2.data.profile.ProfileTheme
import java.util.TreeSet
import org.json.JSONObject

data class KeyboardTheme(
    val name: String,
    val deck: Int,
    val key: Int,
    val function: Int,
    val text: Int,
    val accent: Int,
    val border: Int,
    val gradientEnd: Int,
    val gradient: String,
    val pressed: Int = accent,
    val deckFill: ThemeFill = ThemeFill.solid(deck),
    val keyFill: ThemeFill = ThemeFill.legacy(key, gradientEnd, gradient),
    val functionFill: ThemeFill = ThemeFill.legacy(function, gradientEnd, gradient),
    val appearance: AppearanceProfile = AppearanceProfile(),
) {
    companion object {
        /** Original near-black native palette; no change to existing profile definitions. */
        fun carbon() = KeyboardTheme(
            name = "Carbon",
            deck = 0xff0c0c0e.toInt(),
            key = 0xff18181b.toInt(),
            function = 0xff252529.toInt(),
            text = 0xfff5f5f6.toInt(),
            accent = 0xffbcbcc3.toInt(),
            border = 0xff35353b.toInt(),
            gradientEnd = 0xff18181b.toInt(),
            gradient = "Solid",
            pressed = 0xff48484f.toInt(),
        )
    }
}

internal object ThemeSelectionDefaults {
    fun initialName(freshInstall: Boolean, emptyPreferences: Boolean, carbonAvailable: Boolean) =
        if (freshInstall && emptyPreferences && carbonAvailable) "Carbon" else "Graphite"
}

class ThemeStore(context: Context) {
    private val prefs = context.getSharedPreferences("keyboard_themes", Context.MODE_PRIVATE)

    @Suppress("DEPRECATION")
    private val freshInstall by lazy {
        runCatching {
            val info = context.packageManager.getPackageInfo(context.packageName, 0)
            info.firstInstallTime > 0L && info.firstInstallTime == info.lastUpdateTime
        }.getOrDefault(false)
    }

    private fun color(value: String) = Color.parseColor(value)

    private val allPresets =
        listOf(
            KeyboardTheme(
                "Graphite",
                color("#161B24"),
                color("#242D3A"),
                color("#2F3A4C"),
                Color.WHITE,
                color("#3B82F6"),
                color("#354052"),
                color("#16202E"),
                "Solid",
            ),
            KeyboardTheme(
                "Classic",
                color("#E5E7EB"),
                color("#FFFFFF"),
                color("#CBD5E1"),
                color("#172033"),
                color("#1D4ED8"),
                color("#94A3B8"),
                color("#D1D5DB"),
                "Solid",
            ),
            KeyboardTheme(
                "Purple",
                color("#21152F"),
                color("#493367"),
                color("#624581"),
                Color.WHITE,
                color("#C084FC"),
                color("#8060A0"),
                color("#372052"),
                "Vertical",
            ),
            KeyboardTheme(
                "Ice cream",
                color("#F6E8DC"),
                color("#FFF6EE"),
                color("#DFBDB7"),
                color("#3E2930"),
                color("#BE5270"),
                color("#E4C8C4"),
                color("#F0D7D5"),
                "Vertical",
            ),
        ) +
            listOf(
                KeyboardTheme.carbon(),
                palette(
                    "Typewriter", "#CFC1A9", "#EDE3CF", "#D1C4AC",
                    "#26231D", "#3F5040", "#5C5547", "#B9AE9A",
                ).copy(
                    appearance = AppearanceProfile(
                        keyFont = FontChoice("courier-prime"),
                        candidateFont = FontChoice("courier-prime"),
                        keys = KeyAppearance(2f, 1.5f, .7f),
                        firstTrail = TrailSettings(color = 0xff795027.toInt()),
                        secondTrail = TrailSettings(color = 0xff3f6a65.toInt()),
                    )
                ),
                palette(
                    "Neon", "#10101B", "#202038", "#303056",
                    "#F0EFFC", "#70F9FF", "#55477A", "#365784",
                ).copy(
                    appearance = AppearanceProfile(
                        firstTrail = TrailSettings(TrailStyle.NEON, 0xff70f9ff.toInt(), glow = 80, fadeMs = 380),
                        secondTrail = TrailSettings(TrailStyle.NEON, 0xffff78ca.toInt(), glow = 80, fadeMs = 380),
                    )
                ),
                palette(
                    "Raccoon", "#202426", "#343B3D", "#485152",
                    "#F2F4F1", "#D6B982", "#616B6B", "#64706C",
                ).copy(
                    appearance = AppearanceProfile(
                        firstTrail = TrailSettings(TrailStyle.EMOJI, 0xffe8d8b7.toInt(), glyph = "🦝", spacingDp = 24f, fadeMs = 450),
                        secondTrail = TrailSettings(TrailStyle.EMOJI, 0xffe8d8b7.toInt(), glyph = "🐾", spacingDp = 24f, fadeMs = 450),
                    )
                ),
                palette(
                    "Awareness",
                    "#2c242a",
                    "#66515c",
                    "#52434e",
                    "#ffffff",
                    "#f6a8c5",
                    "#947680",
                    "#9a637c",
                ),
                palette(
                    "Classic (original)",
                    "#242424",
                    "#494949",
                    "#333333",
                    "#ffffff",
                    "#c9c9c9",
                    "#666666",
                    "#777777",
                ),
                palette(
                    "Ice cream (original)",
                    "#f1c7b9",
                    "#966e75",
                    "#795b67",
                    "#ffffff",
                    "#ffe6ce",
                    "#b08a91",
                    "#c98091",
                ),
                palette(
                    "Paper",
                    "#dedfe4",
                    "#ffffff",
                    "#d6dce6",
                    "#242632",
                    "#455e92",
                    "#b9bec9",
                    "#bbcee9",
                ),
                palette(
                    "Plum",
                    "#382738",
                    "#64475d",
                    "#513c50",
                    "#ffedf7",
                    "#e5a9d0",
                    "#86667e",
                    "#815777",
                ),
                palette(
                    "Tokyo",
                    "#1a1b26",
                    "#24283b",
                    "#292e42",
                    "#c0caf5",
                    "#7aa2f7",
                    "#414868",
                    "#414868",
                ),
                palette(
                    "Hacker",
                    "#0b0c16",
                    "#151828",
                    "#163327",
                    "#ddf7ff",
                    "#82fb9c",
                    "#2d503e",
                    "#25523d",
                ),
                palette(
                    "Gruvbox",
                    "#282828",
                    "#3c3836",
                    "#302e2b",
                    "#d4be98",
                    "#7daea3",
                    "#665c54",
                    "#504945",
                ),
                palette(
                    "Emerald",
                    "#0f2024",
                    "#20363a",
                    "#1c4641",
                    "#e0f3ec",
                    "#71e3bc",
                    "#385652",
                    "#315a51",
                ),
            )

    // Existing custom names keep precedence over newly introduced optional presets.
    val presets: List<KeyboardTheme>
        get() = presetsFor(prefs.all.keys)

    private fun presetsFor(keys: Set<String>): List<KeyboardTheme> {
        val customNames = keys.mapNotNull { key ->
            key.takeIf { it.startsWith("profile:") }?.removePrefix("profile:")
        }
        return allPresets.filterIndexed { index, theme ->
            index < 4 || customNames.none { it.equals(theme.name, ignoreCase = true) }
        }
    }

    private fun palette(
        name: String,
        deck: String,
        key: String,
        function: String,
        text: String,
        accent: String,
        border: String,
        pressed: String,
    ) =
        KeyboardTheme(
            name,
            color(deck),
            color(key),
            color(function),
            color(text),
            color(accent),
            color(border),
            color(key),
            "Solid",
            color(pressed),
        )

    // A profile key and its embedded name must agree; otherwise editing/renaming the
    // decoded name could overwrite an unrelated entry. Keep unreadable records in storage.
    private fun readRecord(name: String, raw: Any?): KeyboardTheme? =
        (raw as? String)?.let {
            try {
                decode(it).takeIf { theme -> theme.name == name }
            } catch (_: Exception) {
                null
            }
        }

    private fun readString(key: String): String? =
        try {
            prefs.getString(key, null)
        } catch (_: ClassCastException) {
            null
        }

    private fun profile(name: String): KeyboardTheme? =
        readRecord(name, readString("profile:$name"))

    fun active(): KeyboardTheme = synchronized(mutationLock) {
        // Persist an initial choice only when absent, not when an existing record is corrupt.
        // Existing installs retain Graphite; custom names shadow optional presets.
        val name = readString("active") ?: if (!prefs.contains("active")) {
            ThemeSelectionDefaults.initialName(
                freshInstall,
                prefs.all.isEmpty(),
                presets.any { it.name == "Carbon" },
            ).also { prefs.edit().putString("active", it).apply() }
        } else null
        // The live keyboard needs one profile, not a decoded copy of the entire library.
        // Retain the original precedence of the four legacy presets.
        allPresets.take(4).firstOrNull { it.name == name }
            ?: name?.let(::profile)
            ?: presets.firstOrNull { it.name == name }
            ?: allPresets.first()
    }

    fun profiles(): List<KeyboardTheme> {
        val records = prefs.all
        return presetsFor(records.keys) +
            records.entries
                .filter { it.key.startsWith("profile:") }
                .mapNotNull { readRecord(it.key.removePrefix("profile:"), it.value) }
                .sortedBy { it.name }
    }

    /** A malformed or orphaned record reserves its name rather than becoming writable space. */
    fun isNameAvailable(name: String): Boolean = synchronized(mutationLock) {
        isNameAvailable(name, excluding = null)
    }

    private fun isNameAvailable(name: String, excluding: String?): Boolean =
        name.isNotBlank() && prefs.all.keys.let { keys ->
            presetsFor(keys).none { it.name.equals(name, true) } &&
                keys.none { key ->
                    val storedName = when {
                        key.startsWith("profile:") -> key.removePrefix("profile:")
                        key.startsWith("original:") -> key.removePrefix("original:")
                        else -> null
                    }
                    storedName != null && storedName != excluding && storedName.equals(name, true)
                }
        }

    /** Suitable for a generic UI warning; never exposes names, payloads or editor contents. */
    fun hasStorageIssue(): Boolean = synchronized(mutationLock) {
        val records = prefs.all
        val availablePresets = presetsFor(records.keys)
        records.any { (key, raw) ->
            when {
                key.startsWith("profile:") -> readRecord(key.removePrefix("profile:"), raw) == null
                key.startsWith("original:") -> {
                    val name = key.removePrefix("original:")
                    !records.containsKey("profile:$name") || readRecord(name, raw) == null
                }
                key == "active" -> {
                    val name = raw as? String
                    name == null || (availablePresets.none { it.name == name } &&
                        readRecord(name, records["profile:$name"]) == null)
                }
                else -> false
            }
        }
    }

    fun select(name: String) = synchronized(mutationLock) {
        require(presets.any { it.name == name } || profile(name) != null)
        prefs.edit().putString("active", name).apply()
    }

    fun isCustom(name: String) =
        profile(name) != null && presets.none { it.name == name }

    fun original(name: String): KeyboardTheme? =
        readRecord(name, readString("original:$name"))

    fun duplicate(source: KeyboardTheme, name: String, activate: Boolean = true) =
        create(source.copy(name = name), source, activate)

    /**
     * Create the edited profile and its immutable reset baseline together. One edit means
     * neither an intermediate unedited profile nor an orphaned baseline is published.
     * Like other theme changes, apply() persists asynchronously.
     */
    fun create(theme: KeyboardTheme, baseline: KeyboardTheme, activate: Boolean = true) =
        synchronized(mutationLock) {
            require(isNameAvailable(theme.name, excluding = null))
            // Encode both before opening the edit to keep validation failures mutation-free.
            val profileJson = encode(theme)
            val baselineJson = encode(baseline.copy(name = theme.name))
            prefs.edit()
                .putString("original:${theme.name}", baselineJson)
                .putString("profile:${theme.name}", profileJson)
                .also { if (activate) it.putString("active", theme.name) }
                .apply()
        }

    fun rename(oldName: String, newName: String) = synchronized(mutationLock) {
        require(isCustom(oldName))
        if (oldName == newName) return@synchronized
        require(isNameAvailable(newName, excluding = oldName))
        val current = checkNotNull(profile(oldName))
        val original = original(oldName)
        check(original != null || !prefs.contains("original:$oldName"))
        val editor =
            prefs
                .edit()
                .remove("profile:$oldName")
                .remove("original:$oldName")
                .putString("profile:$newName", encode(current.copy(name = newName)))
                .putString("original:$newName", encode((original ?: current).copy(name = newName)))
        if (readString("active") == oldName) editor.putString("active", newName)
        editor.apply()
    }

    fun save(theme: KeyboardTheme, activate: Boolean = true) = synchronized(mutationLock) {
        require(theme.name.isNotBlank() && presets.none { it.name == theme.name })
        val name = theme.name
        val current = profile(name)
        if (current == null) {
            check(!prefs.contains("profile:$name") && !prefs.contains("original:$name"))
            create(theme, theme, activate)
            return@synchronized
        }
        val original = original(name)
        check(original != null || !prefs.contains("original:$name"))
        val editor = prefs.edit()
        if (original == null) {
            // Legacy custom profiles had no baseline; preserve the pre-edit appearance.
            editor.putString("original:$name", encode(current))
        }
        editor.putString("profile:$name", encode(theme))
        if (activate) editor.putString("active", name)
        editor.apply()
    }

    fun delete(name: String) = synchronized(mutationLock) {
        if (presets.any { it.name == name }) return@synchronized
        val editor = prefs.edit().remove("profile:$name").remove("original:$name")
        if (readString("active") == name) editor.putString("active", allPresets.first().name)
        editor.apply()
    }

    /** Export only valid, visible custom profiles; malformed keys remain reserved. */
    internal fun backupThemeNames(): List<String> = synchronized(mutationLock) {
        val records = prefs.all
        val reservedPresets = presetsFor(records.keys).mapTo(HashSet()) { it.name }
        records.keys.asSequence().filter { it.startsWith("profile:") }.map { it.removePrefix("profile:") }
            .filter { it !in reservedPresets && readRecord(it, records["profile:$it"]) != null }
            .sorted().toList()
    }

    internal fun backupThemes(names: Set<String>): List<ProfileTheme> = synchronized(mutationLock) {
        val records = prefs.all
        val reservedPresets = presetsFor(records.keys).mapTo(HashSet()) { it.name }
        names.sorted().map { name ->
            require(name !in reservedPresets) { "Not a custom theme" }
            val theme = requireNotNull(readRecord(name, records["profile:$name"])) { "Theme unavailable" }
            // Legacy profiles predate the reset baseline; export their current appearance as baseline.
            val baseline = readRecord(name, records["original:$name"]) ?: theme
            ProfileTheme(name, encode(theme), encode(baseline))
        }
    }

    /** A custom active name is transferable only together with its exact backing record. */
    internal fun backupActiveName(includedCustomThemes: Set<String>): String? = synchronized(mutationLock) {
        val name = readString("active") ?: if (!prefs.contains("active")) {
            ThemeSelectionDefaults.initialName(freshInstall, prefs.all.isEmpty(), presets.any { it.name == "Carbon" })
        } else null
        val active = allPresets.take(4).firstOrNull { it.name == name }
            ?: name?.let(::profile)
            ?: presets.firstOrNull { it.name == name }
            ?: allPresets.first()
        // Same effective default as active(), but a snapshot has no side effects.
        active.name.takeIf { it in includedCustomThemes || presets.any { preset -> preset.name == it } }
    }

    private fun decodeBackup(name: String, json: String): KeyboardTheme {
        ProfileCollectionRules.checkThemeJsonDepth(json)
        val theme = try { decode(json) }
        catch (_: Exception) { throw IllegalArgumentException("Invalid profile theme") }
        // Backup format v1 contains canonical, complete ThemeStore JSON. Reject malformed
        // or lossy normalized records rather than silently assigning fallback appearance.
        require(theme.name == name && JsonProfileArchiveCodec.equivalentThemeJson(encode(theme), json) &&
            theme.gradient.length <= 64 && ProfileArchiveValidation.isPersistableText(theme.gradient) &&
            ProfileArchiveValidation.isPersistableText(theme.appearance.firstTrail.glyph) &&
            ProfileArchiveValidation.isPersistableText(theme.appearance.secondTrail.glyph)) {
            "Invalid profile theme"
        }
        return theme
    }

    internal fun validateBackupThemes(records: List<ProfileTheme>) {
        val names = TreeSet(String.CASE_INSENSITIVE_ORDER)
        records.forEach { record ->
            require(ProfileCollectionRules.validName(record.name) && names.add(record.name)) { "Invalid theme name" }
            decodeBackup(record.name, record.profileJson)
            decodeBackup(record.name, record.baselineJson)
        }
    }

    internal data class BackupMergeResult(val success: Boolean, val nameMapping: Map<String, String>, val renamed: Int)

    /** Whole theme section in one edit. No existing profile/baseline is overwritten. */
    internal fun mergeBackupThemes(incoming: List<ProfileTheme>): BackupMergeResult {
        validateBackupThemes(incoming)
        // Decode outside the mutation lock. Existing and new name allocation remains locked.
        val pending = incoming.sortedBy { it.name }.map { record ->
            decodeBackup(record.name, record.profileJson) to decodeBackup(record.name, record.baselineJson)
        }
        return synchronized(mutationLock) {
            val stored = prefs.all
            val reserved = TreeSet(String.CASE_INSENSITIVE_ORDER).apply {
                addAll(allPresets.map { it.name })
                addAll(stored.keys.mapNotNull {
                    when {
                        it.startsWith("profile:") -> it.removePrefix("profile:")
                        it.startsWith("original:") -> it.removePrefix("original:")
                        else -> null
                    }
                })
            }
            val visiblePresets = presetsFor(stored.keys).mapTo(HashSet()) { it.name }
            val existingNames = stored.keys.asSequence().filter { it.startsWith("profile:") }
                .map { it.removePrefix("profile:") }.filter { it !in visiblePresets }.sorted().toMutableList()
            val decodedExisting = mutableMapOf<String, Pair<KeyboardTheme, KeyboardTheme>?>()
            val newRecords = linkedMapOf<String, Pair<String, String>>()
            val selectedNames = TreeSet(String.CASE_INSENSITIVE_ORDER).apply { addAll(pending.map { it.first.name }) }
            val assigned = TreeSet(String.CASE_INSENSITIVE_ORDER)
            val names = linkedMapOf<String, String>()
            var renamed = 0
            for ((theme, baseline) in pending) {
                // Search all generated suffixes, even if an earlier imported copy was
                // deleted. Reimporting an identical profile is always idempotent.
                val identical = existingNames.firstOrNull { candidate ->
                    if (candidate in assigned ||
                        (candidate in selectedNames && !candidate.equals(theme.name, ignoreCase = true)) ||
                        !ProfileCollectionRules.matchesImportedName(candidate, theme.name)) false
                    else {
                        val old = if (decodedExisting.containsKey(candidate)) decodedExisting[candidate]
                        else {
                            val current = readRecord(candidate, stored["profile:$candidate"])
                            val original = if (stored.containsKey("original:$candidate"))
                                readRecord(candidate, stored["original:$candidate"]) else current
                            (if (current == null || original == null) null else current to original).also {
                                decodedExisting[candidate] = it
                            }
                        }
                        old != null && encode(old.first.copy(name = theme.name)) == encode(theme) &&
                            encode(old.second.copy(name = theme.name)) == encode(baseline)
                    }
                }
                if (identical != null) {
                    names[theme.name] = identical
                    assigned.add(identical)
                    continue
                }
                var name = theme.name
                if (name in reserved) {
                    var ordinal = 1
                    do { name = ProfileCollectionRules.importedName(theme.name, ordinal++) }
                    while (name in reserved || name in selectedNames)
                    renamed++
                }
                reserved.add(name)
                existingNames.add(name)
                val actual = theme.copy(name = name) to baseline.copy(name = name)
                decodedExisting[name] = actual
                newRecords[name] = encode(actual.first) to encode(actual.second)
                names[theme.name] = name
                assigned.add(name)
            }
            if (newRecords.isEmpty()) return@synchronized BackupMergeResult(true, names, 0)
            val editor = prefs.edit()
            newRecords.forEach { (name, pair) ->
                editor.putString("profile:$name", pair.first).putString("original:$name", pair.second)
            }
            if (!editor.commit()) {
                // commit() may already have updated this process's preferences in memory.
                val rollback = prefs.edit()
                newRecords.keys.forEach { rollback.remove("profile:$it").remove("original:$it") }
                rollback.commit()
                BackupMergeResult(false, emptyMap(), 0)
            } else BackupMergeResult(true, names, renamed)
        }
    }

    internal enum class BackupActiveResult { SELECTED, UNAVAILABLE, FAILED }

    /** Activate only an available preset or a local theme proven identical to source evidence.
     * On partial retry, the source record permits finding the imported copy without trusting an
     * alias that might now belong to an unrelated theme. Identity and mutation share one lock. */
    internal fun selectBackupActive(
        sourceName: String,
        evidence: ProfileTheme?,
        preferredName: String?,
    ): BackupActiveResult {
        val expected = evidence?.let {
            require(it.name == sourceName) { "Invalid active theme evidence" }
            decodeBackup(it.name, it.profileJson) to decodeBackup(it.name, it.baselineJson)
        }
        return synchronized(mutationLock) {
            val visiblePresets = presets.mapTo(HashSet()) { it.name }
            val name = if (expected == null) {
                sourceName.takeIf { it in visiblePresets }
            } else {
                val stored = prefs.all
                val candidates = stored.keys.asSequence().filter { it.startsWith("profile:") }
                    .map { it.removePrefix("profile:") }
                    .filter { it !in visiblePresets && ProfileCollectionRules.matchesImportedName(it, sourceName) }
                    .sorted().toList()
                fun matches(candidate: String): Boolean {
                    val current = readRecord(candidate, stored["profile:$candidate"])
                    val original = if (stored.containsKey("original:$candidate"))
                        readRecord(candidate, stored["original:$candidate"]) else current
                    return current != null && original != null &&
                        encode(current.copy(name = sourceName)) == encode(expected.first) &&
                        encode(original.copy(name = sourceName)) == encode(expected.second)
                }
                when {
                    preferredName != null && preferredName in candidates && matches(preferredName) -> preferredName
                    sourceName in candidates && matches(sourceName) -> sourceName
                    // Several identical aliases could be independent selected themes with
                    // different names. Without a receipt or exact name, do not guess.
                    else -> candidates.filter(::matches).singleOrNull()
                }
            } ?: return@synchronized BackupActiveResult.UNAVAILABLE
            commitBackupActive(name)
        }
    }

    private fun commitBackupActive(name: String): BackupActiveResult {
        val old = prefs.all["active"]
        if (old == name) return BackupActiveResult.SELECTED
        if (prefs.edit().putString("active", name).commit()) return BackupActiveResult.SELECTED
        // Restore an existing malformed value as well rather than dropping user data.
        val rollback = prefs.edit()
        when (old) {
            null -> rollback.remove("active")
            is String -> rollback.putString("active", old)
            is Int -> rollback.putInt("active", old)
            is Long -> rollback.putLong("active", old)
            is Float -> rollback.putFloat("active", old)
            is Boolean -> rollback.putBoolean("active", old)
            is Set<*> -> rollback.putStringSet("active", old.filterIsInstance<String>().toSet())
        }
        rollback.commit()
        return BackupActiveResult.FAILED
    }

    // All ThemeStore instances share the same process's preferences and name space.
    private companion object {
        val mutationLock = Any()
    }

    internal fun encode(t: KeyboardTheme) =
        JSONObject()
            .apply {
                put("name", t.name)
                put("deck", t.deck)
                put("key", t.key)
                put("function", t.function)
                put("text", t.text)
                put("accent", t.accent)
                put("border", t.border)
                put("gradientEnd", t.gradientEnd)
                put("gradient", t.gradient)
                put("pressed", t.pressed)
                put("deckFill", encodeFill(t.deckFill))
                put("keyFill", encodeFill(t.keyFill))
                put("functionFill", encodeFill(t.functionFill))
                put("appearance", AppearanceProfileJson.encode(t.appearance))
            }
            .toString()

    internal fun decode(text: String) =
        JSONObject(text).let {
            KeyboardTheme(
                it.getString("name"),
                it.getInt("deck"),
                it.getInt("key"),
                it.getInt("function"),
                it.getInt("text"),
                it.getInt("accent"),
                it.getInt("border"),
                it.getInt("gradientEnd"),
                it.getString("gradient"),
                it.optInt("pressed", it.getInt("accent")),
                decodeFill(it.optJSONObject("deckFill"), ThemeFill.solid(it.getInt("deck"))),
                decodeFill(
                    it.optJSONObject("keyFill"),
                    ThemeFill.legacy(
                        it.getInt("key"),
                        it.getInt("gradientEnd"),
                        it.getString("gradient"),
                    ),
                ),
                decodeFill(
                    it.optJSONObject("functionFill"),
                    ThemeFill.legacy(
                        it.getInt("function"),
                        it.getInt("gradientEnd"),
                        it.getString("gradient"),
                    ),
                ),
                AppearanceProfileJson.decode(it.optJSONObject("appearance")),
            )
        }

    private fun encodeFill(f: ThemeFill) =
        JSONObject().apply {
            put("mode", f.mode.name)
            put("continuous", f.continuous)
            put("angle", f.angle)
            put("x", f.centerX)
            put("y", f.centerY)
            put("radius", f.radius)
            put("colors", org.json.JSONArray(f.colors))
            put("positions", org.json.JSONArray(f.positions))
        }

    private fun decodeFill(json: JSONObject?, fallback: ThemeFill): ThemeFill =
        if (json == null) fallback
        else
            runCatching {
                    fun ints(name: String) =
                        json.getJSONArray(name).let { a -> List(a.length()) { a.getInt(it) } }
                    ThemeFill(
                        FillMode.valueOf(json.getString("mode")),
                        json.getBoolean("continuous"),
                        json.getInt("angle"),
                        json.getInt("x"),
                        json.getInt("y"),
                        json.getInt("radius"),
                        ints("colors"),
                        ints("positions"),
                    )
                }
                .getOrDefault(fallback)
}
