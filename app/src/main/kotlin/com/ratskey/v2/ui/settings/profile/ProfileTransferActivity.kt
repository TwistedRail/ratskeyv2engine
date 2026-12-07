package com.ratskey.v2.ui.settings.profile

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.res.ColorStateList
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast
import com.ratskey.v2.R
import com.ratskey.v2.data.profile.ProfileArchive
import com.ratskey.v2.data.profile.ProfileImportReport
import com.ratskey.v2.data.profile.ProfileOpenException
import com.ratskey.v2.data.profile.ProfileOpenFailure
import com.ratskey.v2.data.profile.ProfileRepository
import com.ratskey.v2.data.profile.ProfileSection
import com.ratskey.v2.ui.settings.applySettingsInsets
import com.ratskey.v2.ui.settings.designsystem.SettingsChrome
import com.ratskey.v2.ui.settings.designsystem.SettingsTokens
import java.lang.ref.WeakReference
import java.util.concurrent.Executors

/** Private settings surface; a document picker is only opened on a user action.
 * File reads, validation, snapshots and writes run away from the IME/UI thread. */
class ProfileTransferActivity : Activity() {
    private class Draft {
        var themeNames = emptyList<String>()
        var namesLoaded = false
        val exportSections = linkedSetOf<ProfileSection>()
        val exportThemes = linkedSetOf<String>()
        var importArchive: ProfileArchive? = null
        val importSections = linkedSetOf<ProfileSection>()
        val importThemes = linkedSetOf<String>()
        var pendingExport: ByteArray? = null
        var pendingImportUri: Uri? = null
        var status = ""
        val worker = Executors.newSingleThreadExecutor()
        var owner: WeakReference<ProfileTransferActivity>? = null
        var pendingCompletion: ((ProfileTransferActivity) -> Unit)? = null
        var busy = false
        var closed = false
    }

    private val repository by lazy { ProfileRepository(applicationContext) }
    private lateinit var draft: Draft
    private lateinit var chrome: SettingsChrome
    private lateinit var body: LinearLayout
    private lateinit var scroll: ScrollView
    private val busy get() = draft.busy

    override fun onCreate(savedInstanceState: Bundle?) {
        SettingsChrome.applyActivityTheme(this)
        super.onCreate(savedInstanceState)
        SettingsChrome.applySystemBars(this)
        @Suppress("DEPRECATION")
        val retained = lastNonConfigurationInstance as? Draft
        draft = retained ?: Draft()
        draft.owner = WeakReference(this)
        chrome = SettingsChrome(this)
        val root = chrome.column().apply {
            setBackgroundColor(chrome.tokens.background)
            setPadding(chrome.dp(16), chrome.dp(8), chrome.dp(16), chrome.dp(16))
        }
        root.addView(chrome.appBar(getString(R.string.profile_transfer_title),
            getString(R.string.action_back)) { back() })
        body = chrome.column()
        scroll = ScrollView(this).apply {
            isFillViewport = true
            addView(body)
        }
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        root.applySettingsInsets(chrome, 16, 8, 16, 16)
        setContentView(root)
        render()
        val completion = draft.pendingCompletion
        draft.pendingCompletion = null
        completion?.invoke(this)
        if (!busy && draft.importArchive == null && !draft.namesLoaded) loadNames()
    }

    // Keep a confirmed picker draft only in memory across config changes, not in Bundle
    // or a background file; after process death the user can choose again.
    @Suppress("DEPRECATION")
    override fun onRetainNonConfigurationInstance(): Any = draft

    override fun onBackPressed() { back() }

    private fun back() {
        if (busy) {
            Toast.makeText(this, R.string.profile_busy_note, Toast.LENGTH_SHORT).show()
            return
        }
        if (draft.importArchive != null) cancelImport() else finish()
    }

    override fun onDestroy() {
        // A configuration change keeps the bounded draft and its in-flight operation.
        // A final close permits already-confirmed writes to complete but drops callbacks.
        if (draft.owner?.get() === this) draft.owner = null
        if (!isChangingConfigurations) {
            draft.closed = true
            draft.pendingCompletion = null
            draft.pendingExport = null
            draft.pendingImportUri = null
            draft.worker.shutdown()
        }
        super.onDestroy()
    }

    private fun sectionLabel(section: ProfileSection): String = getString(when (section) {
        ProfileSection.THEMES -> R.string.profile_section_themes
        ProfileSection.EMOTES -> R.string.profile_section_emotes
        ProfileSection.PERSONAL_DICTIONARY -> R.string.profile_section_dictionary
        ProfileSection.RANKINGS -> R.string.profile_section_rankings
        ProfileSection.SETTINGS -> R.string.profile_section_settings
    })

    private fun sectionCount(source: ProfileArchive, section: ProfileSection): Int = when (section) {
        ProfileSection.THEMES -> source.themes.orEmpty().size
        ProfileSection.EMOTES -> source.emotes.orEmpty().size
        ProfileSection.PERSONAL_DICTIONARY -> source.personalDictionary.orEmpty().values.sumOf { it.size }
        ProfileSection.RANKINGS -> source.rankings.orEmpty().size
        ProfileSection.SETTINGS -> source.settings?.values?.size ?: 0
    }

    private fun render() {
        val y = scroll.scrollY
        body.removeAllViews()
        body.addView(chrome.text(getString(R.string.profile_transfer_note), 14f, muted = true))
        if (draft.status.isNotEmpty()) body.addView(chrome.text(draft.status, 14f).apply {
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        })
        val source = draft.importArchive
        val exporting = source == null
        val names = source?.themes?.map { it.name } ?: if (exporting) draft.themeNames else emptyList()
        val offered = (source?.sections() ?: ProfileSection.entries.toSet())
            .filter { it != ProfileSection.THEMES || names.isNotEmpty() }.toSet()
        val sections = if (exporting) draft.exportSections else draft.importSections
        val themes = if (exporting) draft.exportThemes else draft.importThemes
        sections.retainAll(offered)
        themes.retainAll(names.toSet())
        if (themes.isEmpty()) sections.remove(ProfileSection.THEMES)

        val card = chrome.card(body, getString(if (exporting) R.string.profile_export_heading else R.string.profile_import_heading))
        val ready = !busy && (!exporting || draft.namesLoaded) && draft.pendingExport == null
        val allRow = chrome.row().apply {
            addView(chrome.button(getString(R.string.profile_select_all)) {
                sections.clear(); sections.addAll(offered)
                themes.clear(); themes.addAll(names)
                render()
            }.apply { isEnabled = ready }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(chrome.button(getString(R.string.profile_clear_selection)) {
                sections.clear(); themes.clear()
                render()
            }.apply { isEnabled = ready }, LinearLayout.LayoutParams(0, -2, 1f))
        }
        chrome.addRow(card, allRow)
        val sectionViews = mutableMapOf<ProfileSection, CheckBox>()
        val themeViews = mutableMapOf<String, CheckBox>()
        lateinit var submit: View
        var syncing = false
        fun sync() {
            syncing = true
            sectionViews.forEach { (section, control) -> control.isChecked = section in sections }
            themeViews.forEach { (name, control) -> control.isChecked = name in themes }
            submit.isEnabled = ready && sections.isNotEmpty()
            syncing = false
        }
        for (section in ProfileSection.entries) {
            if (!exporting && section !in checkNotNull(source).sections()) continue
            val label = if (source == null) sectionLabel(section)
                else getString(R.string.profile_item_count, sectionLabel(section), sectionCount(source, section))
            val control = choice(label, section in sections, ready && section in offered)
            sectionViews[section] = control
            control.setOnCheckedChangeListener { _, checked ->
                if (!syncing) {
                    if (checked) sections.add(section) else sections.remove(section)
                    if (section == ProfileSection.THEMES) {
                        themes.clear()
                        if (checked) themes.addAll(names)
                    }
                    sync()
                }
            }
            chrome.addRow(card, control)
            if (section == ProfileSection.THEMES) {
                if (names.isEmpty()) card.addView(chrome.text(getString(R.string.profile_theme_none), 13f, muted = true))
                else {
                    card.addView(chrome.text(getString(R.string.profile_theme_select), 13f, muted = true))
                    for (name in names) {
                        val child = choice(name, name in themes, ready).apply {
                            setPaddingRelative(chrome.dp(36), chrome.dp(3), chrome.dp(12), chrome.dp(3))
                        }
                        themeViews[name] = child
                        child.setOnCheckedChangeListener { _, checked ->
                            if (!syncing) {
                                if (checked) themes.add(name) else themes.remove(name)
                                if (themes.isEmpty()) sections.remove(ProfileSection.THEMES)
                                else sections.add(ProfileSection.THEMES)
                                sync()
                            }
                        }
                        card.addView(child, LinearLayout.LayoutParams(-1, -2))
                    }
                }
            }
        }
        submit = chrome.button(getString(if (exporting) R.string.profile_export_selected else R.string.profile_import_selected)) {
            if (sections.isEmpty()) return@button
            val selected = sections.toSet()
            val selectedThemes = themes.toSet()
            if (exporting) prepareExport(selected, selectedThemes)
            else confirmImport(checkNotNull(source), selected, selectedThemes)
        }
        chrome.addRow(card, submit)
        sync()

        if (exporting) {
            val card2 = chrome.card(body)
            chrome.addRow(card2, chrome.button(getString(R.string.profile_import_file)) { openImport() }
                .apply { isEnabled = !busy && draft.pendingExport == null })
        } else {
            body.addView(chrome.button(getString(R.string.profile_import_cancel)) { cancelImport() }
                .apply { isEnabled = !busy }, LinearLayout.LayoutParams(-1, -2))
        }
        chrome.styleTree(body)
        if (y > 0) scroll.post { scroll.scrollTo(0, y) }
    }

    private fun choice(label: String, checked: Boolean, enabled: Boolean) = CheckBox(this).apply {
        text = label
        isAllCaps = false
        textSize = 15f
        typeface = chrome.typeface()
        setTextColor(chrome.tokens.primaryText)
        buttonTintList = ColorStateList.valueOf(chrome.tokens.highlightText)
        minHeight = chrome.dp(48)
        gravity = Gravity.CENTER_VERTICAL
        setPaddingRelative(chrome.dp(14), chrome.dp(3), chrome.dp(12), chrome.dp(3))
        isEnabled = enabled
        isChecked = checked
    }

    private fun <T> runJob(
        message: Int,
        action: () -> T,
        finished: (ProfileTransferActivity, Result<T>) -> Unit,
    ) {
        if (busy || draft.closed) return
        val retained = draft
        retained.busy = true
        retained.status = getString(message)
        render()
        retained.worker.execute {
            val result = runCatching(action)
            Handler(Looper.getMainLooper()).post {
                if (retained.closed) return@post
                retained.busy = false
                val deliver: (ProfileTransferActivity) -> Unit = { activity ->
                    finished(activity, result)
                    if (!activity.isFinishing && !activity.isDestroyed) {
                        activity.render()
                        if (!activity.busy) {
                            val uri = retained.pendingImportUri
                            retained.pendingImportUri = null
                            uri?.let(activity::readImport)
                        }
                    }
                }
                val current = retained.owner?.get()
                if (current == null || current.isFinishing || current.isDestroyed)
                    retained.pendingCompletion = deliver
                else deliver(current)
            }
        }
    }

    private fun loadNames() {
        val previousStatus = draft.status
        runJob(R.string.profile_loading, { repository.themeNames() }) { current, result ->
            current.draft.namesLoaded = result.isSuccess
            current.draft.themeNames = result.getOrDefault(emptyList())
            current.draft.status = if (result.isSuccess) previousStatus else current.getString(R.string.profile_export_failed)
        }
    }

    private fun prepareExport(sections: Set<ProfileSection>, themes: Set<String>) {
        runJob(R.string.profile_export_preparing, { repository.encode(sections, themes) }) { current, result ->
            val bytes = result.getOrNull()
            if (bytes == null) {
                current.draft.status = current.getString(R.string.profile_export_failed)
                return@runJob
            }
            current.draft.pendingExport = bytes
            current.draft.status = ""
            @Suppress("DEPRECATION")
            val launched = runCatching {
                current.startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("application/json")
                    .putExtra(Intent.EXTRA_TITLE, "RatsKey-profile.ratskeyprofile.json"), EXPORT)
            }.isSuccess
            if (!launched) {
                current.draft.pendingExport = null
                current.draft.status = current.getString(R.string.profile_export_failed)
            }
        }
    }

    private fun openImport() {
        if (busy) return
        @Suppress("DEPRECATION")
        val launched = runCatching {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("*/*"), IMPORT)
        }.isSuccess
        if (!launched) {
            draft.status = getString(R.string.profile_import_invalid)
            render()
        }
    }

    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data.takeIf { resultCode == RESULT_OK }
        when (requestCode) {
            EXPORT -> {
                val bytes = draft.pendingExport
                draft.pendingExport = null
                if (uri == null) { render(); return }
                if (bytes == null) {
                    draft.status = getString(R.string.profile_export_retry)
                    render()
                    return
                }
                runJob(R.string.profile_export_writing, {
                    contentResolver.openOutputStream(uri, "wt")?.use { it.write(bytes) }
                        ?: error("No output stream")
                }) { current, result ->
                    current.draft.status = current.getString(if (result.isSuccess) R.string.profile_export_done else R.string.profile_export_failed)
                }
            }
            IMPORT -> if (uri != null) {
                if (busy) draft.pendingImportUri = uri else readImport(uri)
            }
        }
    }

    private fun readImport(uri: Uri) {
        runJob(R.string.profile_loading, {
            val stream = try { contentResolver.openInputStream(uri) }
            catch (_: Exception) { throw ProfileOpenException(ProfileOpenFailure.FILE_ACCESS) }
                ?: throw ProfileOpenException(ProfileOpenFailure.FILE_ACCESS)
            stream.use(repository::decode)
        }) { current, result ->
            val source = result.getOrNull()
            if (source == null) {
                current.draft.status = current.openFailureText(result.exceptionOrNull())
            } else {
                current.draft.importArchive = source
                current.draft.importSections.clear()
                current.draft.importSections.addAll(source.sections())
                current.draft.importThemes.clear()
                current.draft.importThemes.addAll(source.themes.orEmpty().map { it.name })
                current.draft.status = ""
                current.scroll.scrollTo(0, 0)
            }
        }
    }

    private fun openFailureText(error: Throwable?): String {
        val failure = error as? ProfileOpenException
        return when (failure?.reason) {
            ProfileOpenFailure.FILE_ACCESS -> getString(R.string.profile_import_file_access)
            ProfileOpenFailure.VERSION -> getString(R.string.profile_import_version)
            ProfileOpenFailure.SECTION -> getString(R.string.profile_import_section_invalid,
                failure.section?.let(::sectionLabel) ?: getString(R.string.profile_import_heading))
            else -> getString(R.string.profile_import_invalid)
        }
    }

    private fun confirmImport(source: ProfileArchive, sections: Set<ProfileSection>, names: Set<String>) {
        val list = sections.joinToString(" · ", transform = ::sectionLabel)
        AlertDialog.Builder(this).setTitle(R.string.profile_confirm_title)
            .setMessage("$list\n\n" + getString(R.string.profile_confirm_note))
            .setNegativeButton(R.string.action_cancel, null)
            .setPositiveButton(R.string.profile_import_selected) { _, _ ->
                runJob(R.string.profile_import_working, { repository.importSelected(source, sections, names) }) { current, result ->
                    val report = result.getOrNull()
                    if (report == null) {
                        current.draft.status = current.getString(R.string.profile_import_uncertain)
                    } else {
                        current.draft.status = current.reportText(report)
                        if (report.failed.isEmpty()) {
                            current.draft.importArchive = null
                            current.draft.importSections.clear()
                            current.draft.importThemes.clear()
                            current.draft.namesLoaded = false
                            // Refresh names after import; when settings accent changed, recreate chrome.
                            if (current.chrome.tokens != SettingsTokens.forContext(current)) current.recreate()
                            else current.loadNames()
                        } else {
                            current.draft.importSections.retainAll(report.failed)
                            if (ProfileSection.THEMES !in report.failed) current.draft.importThemes.clear()
                        }
                    }
                }
            }.show().also(chrome::styleDialog)
    }

    private fun reportText(report: ProfileImportReport) = buildList {
        if (report.completed.isEmpty()) add(getString(R.string.profile_import_none))
        else add(getString(R.string.profile_import_finished, report.completed.joinToString(" · ", transform = ::sectionLabel)))
        if (report.failed.isNotEmpty())
            add(getString(R.string.profile_import_failed_sections, report.failed.joinToString(" · ", transform = ::sectionLabel)))
        if (report.renamedThemes > 0) add(getString(R.string.profile_import_renamed, report.renamedThemes))
        if (report.skippedActiveTheme) add(getString(R.string.profile_import_skipped_active))
        if (report.skippedRankings > 0) add(getString(R.string.profile_import_skipped_rankings, report.skippedRankings))
    }.joinToString("\n")

    private fun cancelImport() {
        draft.importArchive = null
        draft.importSections.clear()
        draft.importThemes.clear()
        draft.status = ""
        if (!draft.namesLoaded) loadNames() else render()
    }

    private companion object {
        const val EXPORT = 701
        const val IMPORT = 702
    }
}
