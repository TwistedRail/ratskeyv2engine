package com.ratskey.v2.data.profile

import android.content.Context
import com.ratskey.v2.data.AdaptiveWordStore
import com.ratskey.v2.ime.TypingPreferences
import com.ratskey.v2.layout.LayoutRepository
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.IOException

internal data class ProfileImportReport(
    val completed: Set<ProfileSection>,
    val failed: Set<ProfileSection>,
    val renamedThemes: Int,
    val skippedActiveTheme: Boolean,
    val skippedRankings: Int,
)

internal enum class ProfileOpenFailure { FILE_ACCESS, FORMAT, VERSION, SECTION }
internal class ProfileOpenException(val reason: ProfileOpenFailure, val section: ProfileSection? = null) :
    IOException("Profile could not be opened: ${reason.name}")

/** Called only from a settings worker, after explicit user actions. No host editor access. */
internal class ProfileRepository(context: Context) {
    private val app = context.applicationContext
    private val collections by lazy { ProfileCollections(app) }
    private val rankings by lazy { AdaptiveWordStore.get(app) }
    private val languages by lazy { LayoutRepository(app).languages.map { it.code }.toSet() }

    fun themeNames(): List<String> = collections.themeNames()

    fun encode(sections: Set<ProfileSection>, themeNames: Set<String>): ByteArray {
        require(sections.isNotEmpty())
        val archive = collections.snapshot(sections, themeNames).copy(
            rankings = if (ProfileSection.RANKINGS in sections) rankings.snapshotForProfile() else null,
        )
        require(archive.sections() == sections)
        validate(archive)
        return ByteArrayOutputStream().also { JsonProfileArchiveCodec.write(archive, it) }.toByteArray()
    }

    fun decode(input: InputStream): ProfileArchive {
        val archive = try { JsonProfileArchiveCodec.read(input) }
        catch (error: Exception) {
            // Fixed reasons only. Never surface parser exceptions, field values or saved words.
            if (error.message == "Unsupported JSON profile version")
                throw ProfileOpenException(ProfileOpenFailure.VERSION)
            throw ProfileOpenException(ProfileOpenFailure.FORMAT)
        }
        validate(archive)
        return archive
    }

    private fun validate(archive: ProfileArchive) {
        if (archive.sections().isEmpty()) throw ProfileOpenException(ProfileOpenFailure.FORMAT)
        val names = archive.themes.orEmpty().map { it.name }.toSet()
        for (section in archive.sections()) {
            try {
                if (section == ProfileSection.RANKINGS) {
                    rankings.validateProfileEntries(checkNotNull(archive.rankings), languages)
                } else collections.validate(archive.selected(setOf(section), names))
            } catch (_: Exception) {
                throw ProfileOpenException(ProfileOpenFailure.SECTION, section)
            }
        }
    }

    /** All selected data is validated before touching stores; explicit sections are independent
     * durable merges. A persistence failure is reported per section, never silently hidden. */
    fun importSelected(
        source: ProfileArchive,
        sections: Set<ProfileSection>,
        themeNames: Set<String>,
    ): ProfileImportReport = synchronized(importLock) {
        val archive = source.selected(sections, themeNames)
        require(archive.sections() == sections)
        validate(archive)
        val activeEvidence = source.themes?.firstOrNull { it.name == archive.settings?.activeTheme }
        val other = if (archive.sections().any { it != ProfileSection.RANKINGS })
            collections.importSelected(archive.copy(rankings = null), activeEvidence)
        else null
        val completed = other?.completed.orEmpty().toMutableSet()
        val failed = other?.failed.orEmpty().toMutableSet()
        var skippedRankings = 0
        archive.rankings?.let { entries ->
            val result = runCatching { rankings.importProfileEntries(entries, languages) }.getOrNull()
            if (result?.committed == true) {
                skippedRankings = result.skipped
                completed += ProfileSection.RANKINGS
                // Invalidate any live ledger/recognition candidates that refer to the previous
                // ranking generation; do not transfer this process-local sentinel in a profile.
                val prefs = app.getSharedPreferences("keyboard_preferences", Context.MODE_PRIVATE)
                val key = TypingPreferences.ADAPTIVE_RESET_REVISION_KEY
                prefs.edit().putLong(key, prefs.getLong(key, 0L) + 1L).apply()
            } else failed += ProfileSection.RANKINGS
        }
        // Defensive: report a missing receipt as a failed section rather than success.
        failed += sections - completed - failed
        ProfileImportReport(completed, failed, other?.renamedThemes ?: 0,
            other?.skippedActiveTheme ?: false, skippedRankings)
    }

    private companion object { val importLock = Any() }
}
