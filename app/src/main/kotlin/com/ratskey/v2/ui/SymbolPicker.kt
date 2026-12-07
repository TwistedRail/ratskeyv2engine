package com.ratskey.v2.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.text.method.ScrollingMovementMethod
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.AbsListView
import android.widget.BaseAdapter
import android.widget.GridView
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.PopupWindow
import android.widget.ScrollView
import com.ratskey.v2.R
import com.ratskey.v2.data.EmoteCatalog
import com.ratskey.v2.data.EmojiCategory
import com.ratskey.v2.data.KeyboardTheme
import com.ratskey.v2.data.SymbolCatalog
import com.ratskey.v2.data.SymbolEntry
import com.ratskey.v2.data.SymbolRecents
import com.ratskey.v2.data.ThemeFill
import java.util.concurrent.Executors
import kotlin.math.roundToInt

/**
 * Compact, paged symbol browser. The IME owns the keyboard, query destination and outer height.
 * This browser retains each tab's loaded state and scroll offset until explicitly closed.
 */
class SymbolPicker(
    context: Context,
    initialMode: String,
    private val theme: KeyboardTheme,
    private val insert: (String) -> Boolean,
    private val dismiss: () -> Unit,
    private val startSearch: (String) -> Unit,
    private val onSectionChanged: (String) -> Unit = {},
    private val searchQuery: String? = null,
    private val allowHistory: () -> Boolean = { false },
    private val createEmote: (() -> Unit)? = null,
    private val editEmote: ((String) -> Unit)? = null,
    private val templateEmote: ((String) -> Unit)? = null,
    private val allowEmoteCopy: () -> Boolean = { false },
    private val onEmoteLibraryChanged: () -> Unit = {},
) : LinearLayout(context), AutoCloseable {
    private class TabState(val mode: String) {
        var filter = if (mode == "unicode") "block:Mathematical Operators" else "all"
        val results = IncrementalResults<SymbolEntry>(144)
        var firstPosition = 0
        var firstTop = 0
        var filterScroll = 0
        var restorePending = false
        var started = false
        var status = ""
        var firstCustom: String? = null
    }

    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val catalog = SymbolCatalog(context.applicationContext)
    private val emotes = EmoteCatalog(context)
    private var knownCustomEmotes = emotes.customSnapshot()
    private val recents = SymbolRecents(context)
    private val preferences = context.getSharedPreferences("keyboard_preferences", Context.MODE_PRIVATE)
    private val tokens = NativeUiTokens.from(theme)

    private val tabs = listOf("emoji" to context.getString(R.string.symbol_emoji), "unicode" to context.getString(R.string.symbol_unicode), "emotes" to context.getString(R.string.symbol_emotes))
    private val states = tabs.associate { (value, _) -> value to TabState(value).apply { if (searchQuery != null) filter = "all" } }
    var currentMode: String = initialMode.takeIf { it in states } ?: "emoji"
        private set
    private val state get() = states.getValue(currentMode)
    private val entries get() = state.results.items
    private var closed = false
    private var selectingTab = false
    private var filterGeneration = 0L
    private var managementPopup: PopupWindow? = null

    private val tabButtons = mutableMapOf<String, TextView>()
    private val filters = LinearLayout(context).apply {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    private val addEmoteButton = button(context.getString(R.string.picker_add_emote),
        context.getString(R.string.picker_add_emote_description)) {
        if (!closed && currentMode == "emotes" && allowHistory()) createEmote?.invoke()
    }.apply { visibility = View.GONE }
    private val terminalStatus = TextView(context).apply {
        textSize = 12f
        setTextColor(tokens.mutedText)
        gravity = Gravity.CENTER_VERTICAL
        isSingleLine = true
        ellipsize = TextUtils.TruncateAt.END
        setPadding(dp(4), 0, dp(4), 0)
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }

    private var metrics = pickerMetrics(resources.displayMetrics.widthPixels)

    private val emojiFont by lazy {
        Typeface.createFromAsset(context.assets, "emoji/NotoColorEmoji.ttf")
    }

    private val grid = GridView(context).apply {
        numColumns = metrics.columns
        stretchMode = GridView.STRETCH_COLUMN_WIDTH
        horizontalSpacing = dp(metrics.gapDp)
        verticalSpacing = dp(metrics.gapDp)
        clipToPadding = false
        isVerticalScrollBarEnabled = false
        setOnItemClickListener { _, _, position, _ ->
            val selectedMode = currentMode
            entries.getOrNull(position)?.let { entry ->
                if (!closed && selectedMode == "emotes" && emotes.isStaleCustomEntry(entry)) {
                    refreshCollections()
                } else if (!closed && insert(entry.text) && allowHistory()) recents.record(selectedMode, entry)
            }
        }
        setOnItemLongClickListener { _, anchor, position, _ -> longPress(anchor, position) }
    }

    // Incremental additions retain stable IDs, including across per-tab transitions.
    private val stableIds = mutableMapOf<Pair<String, SymbolEntry>, Long>()
    private var nextId = 1L

    private val adapter = object : BaseAdapter() {
        override fun getCount() = entries.size
        override fun getItem(position: Int) = entries[position]
        override fun hasStableIds() = true
        override fun getItemId(position: Int): Long =
            stableIds.getOrPut(currentMode to entries[position]) { nextId++ }

        override fun getView(position: Int, old: View?, parent: ViewGroup?): View {
            val cell = (old as? TextView) ?: TextView(context).apply {
                gravity = Gravity.CENTER
                includeFontPadding = false
                background = RippleDrawable(
                    ColorStateList.valueOf(tokens.pressedSurface),
                    null,
                    ThemeSurface(tokens.contentSurface, ThemeFill.solid(tokens.contentSurface),
                        dp(NativeUiTokens.pickerCellCornerDp).toFloat()),
                )
                setPadding(dp(2), dp(2), dp(2), dp(2))
            }
            val entry = entries[position]
            val emote = currentMode == "emotes"
            cell.typeface = if (currentMode == "emoji") emojiFont else Typeface.DEFAULT
            cell.textSize = metrics.glyphSp.toFloat()
            cell.maxLines = if (emote) 2 else 1
            cell.ellipsize = TextUtils.TruncateAt.END
            cell.setTextColor(tokens.primaryText)
            val display = when (currentMode) {
                "unicode" -> displayUnicode(entry.text, cell)
                "emotes" -> EmoteCatalog.compactPreview(entry.text)
                else -> entry.text
            }
            if (currentMode == "unicode" && display != entry.text && !display.startsWith("◌")) {
                cell.textSize = 10f
                cell.setTextColor(tokens.mutedText)
            }
            cell.text = display
            cell.contentDescription = entry.description
            cell.layoutParams = AbsListView.LayoutParams(-1, dp(metrics.cellHeightDp))
            return cell
        }
    }

    init {
        layoutDirection = resources.configuration.layoutDirection
        orientation = VERTICAL
        background = ThemeSurface(tokens.background, tokens.backgroundFill)
        setPadding(dp(NativeUiTokens.panelPaddingDp), 0, dp(NativeUiTokens.panelPaddingDp), 0)

        val header = row()
        val tabRow = row()
        (if (searchQuery == null) tabs else tabs.sortedBy { if (it.first == initialMode) 0 else 1 }).forEach { (mode, label) ->
            val tab = button(label) { switchMode(mode) }
            tabButtons[mode] = tab
            tabRow.addView(tab, LayoutParams(0, -1, 1f))
        }
        // Share the available header evenly; retain a scroll fallback when a narrow
        // viewport or enlarged system text cannot accommodate all three labels.
        tabRow.minimumWidth = tabButtons.values.maxOf {
            maxOf(dp(48), kotlin.math.ceil(it.paint.measureText(it.text.toString())).toInt() +
                it.paddingLeft + it.paddingRight)
        } * tabs.size
        val tabScroll = horizontal(tabRow).apply { isFillViewport = true }
        header.addView(tabScroll, LayoutParams(0, -1, 1f))
        if (searchQuery == null) header.addView(searchButton(), LayoutParams(dp(48), -1))
        header.addView(button("×", context.getString(R.string.picker_close_symbol_picker)) { dismiss() }, LayoutParams(dp(48), -1))
        addView(header, LayoutParams(-1, dp(NativeUiTokens.pickerHeaderHeightDp)))
        updateTabs()

        // Keep Add visible regardless of the filter-chip scroll position.
        val filterBar = row().apply {
            addView(horizontal(filters), LayoutParams(0, -1, 1f))
            addView(addEmoteButton, LayoutParams(-2, -1))
        }
        addView(filterBar, LayoutParams(-1, dp(48)))
        if (searchQuery != null) {
            filterBar.visibility = View.GONE
            addView(button(searchQuery, context.getString(R.string.picker_edit_query, searchQuery)) {
                if (!closed) startSearch(currentMode)
            }, LayoutParams(-1, dp(48)))
        }
        grid.adapter = adapter
        grid.setOnScrollListener(object : AbsListView.OnScrollListener {
            override fun onScrollStateChanged(view: AbsListView, scrollState: Int) {
                if (scrollState != AbsListView.OnScrollListener.SCROLL_STATE_IDLE)
                    dismissManagementPopup()
            }
            override fun onScroll(view: AbsListView, first: Int, visible: Int, total: Int) {
                if (selectingTab || closed) return
                if (visible > 0 && total > 0 && first + visible + 36 >= total) fetchMore(state)
            }
        })
        addView(grid, LayoutParams(-1, 0, 1f))
        // A one-line detail/status area remains fixed; details never alter grid or outer height.
        addView(terminalStatus, LayoutParams(-1,
            dp((24 * resources.configuration.fontScale.coerceAtLeast(1f)).roundToInt())))
        rebuildFilters()
        load(state)
    }

    private fun dp(value: Int) = (resources.displayMetrics.density * value).roundToInt()

    private fun row() = LinearLayout(context).apply {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }

    private fun horizontal(content: LinearLayout) = HorizontalScrollView(context).apply {
        isHorizontalScrollBarEnabled = false
        addView(content)
    }

    private fun button(label: String, description: String = label, action: () -> Unit) =
        TextView(context).apply {
            text = label
            contentDescription = description
            textSize = 13f
            minWidth = dp(48)
            minHeight = dp(48)
            gravity = Gravity.CENTER
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(8), 0, dp(8), 0)
            isFocusable = true
            isClickable = true
            setOnClickListener { action() }
            setButtonAppearance(this, false)
        }

    private fun searchButton() = ImageButton(context).apply {
        contentDescription = context.getString(R.string.action_search)
        minimumWidth = dp(48)
        minimumHeight = dp(48)
        scaleType = ImageView.ScaleType.CENTER
        setImageResource(R.drawable.ic_picker_search)
        setColorFilter(tokens.primaryText)
        isFocusable = true
        isClickable = true
        setOnClickListener { if (!closed) startSearch(currentMode) }
        setButtonAppearance(this, false)
    }

    private fun setButtonAppearance(button: View, selected: Boolean) {
        button.isSelected = selected
        if (button is TextView) button.setTextColor(if (selected) tokens.selectedText else tokens.primaryText)
        val radius = dp(NativeUiTokens.pickerChipCornerDp).toFloat()
        val ripple = RippleDrawable(
            ColorStateList.valueOf(tokens.pressedSurface),
            if (selected) ThemeSurface(
                tokens.selectedSurface,
                ThemeFill.solid(tokens.selectedSurface),
                radius,
                tokens.highlightText,
                dp(NativeUiTokens.borderDp).toFloat(),
            ) else null,
            ThemeSurface(tokens.controlSurface, ThemeFill.solid(tokens.controlSurface), radius),
        )
        // Paint a smaller chip without reducing the control's accessible 48dp hit area.
        button.background = InsetDrawable(ripple, dp(2), dp(4), dp(2), dp(4))
        button.setPadding(dp(8), 0, dp(8), 0)
    }

    private fun updateTabs() {
        tabButtons.forEach { (mode, view) -> setButtonAppearance(view, mode == currentMode) }
    }

    private fun pickerMetrics(widthPx: Int) = NativeUiTokens.pickerGrid(
        (widthPx / resources.displayMetrics.density).roundToInt(),
        emotes = currentMode == "emotes",
        density = when (theme.appearance.density) {
            com.ratskey.v2.data.SymbolDensity.COMPACT -> PickerDensity.COMPACT
            com.ratskey.v2.data.SymbolDensity.COMFORTABLE -> PickerDensity.COMFORTABLE
            null -> if (preferences.getString("picker_density", "compact") == "comfortable")
                PickerDensity.COMFORTABLE else PickerDensity.COMPACT
        },
        fontScale = resources.configuration.fontScale,
    )

    private fun updateGridMetrics(widthPx: Int) {
        val next = pickerMetrics(widthPx)
        if (metrics == next) return
        metrics = next
        grid.numColumns = next.columns
        grid.horizontalSpacing = dp(next.gapDp)
        grid.verticalSpacing = dp(next.gapDp)
        adapter.notifyDataSetChanged()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w > 0 && w != oldw) {
            rememberScroll(state)
            updateGridMetrics(w)
            restoreScroll(state)
        }
    }

    private fun rememberScroll(tab: TabState) {
        if (grid.childCount > 0) {
            tab.firstPosition = grid.firstVisiblePosition
            tab.firstTop = grid.getChildAt(0).top
        }
    }

    private fun restoreScroll(tab: TabState) {
        if (tab.results.items.isNotEmpty()) {
            grid.setSelectionFromTop(tab.firstPosition.coerceAtMost(tab.results.items.lastIndex), tab.firstTop)
        }
    }

    private fun switchMode(mode: String) {
        if (closed || mode == currentMode || mode !in states) return
        dismissManagementPopup()
        selectingTab = true
        rememberScroll(state)
        state.filterScroll = (filters.parent as? HorizontalScrollView)?.scrollX ?: 0
        currentMode = mode
        onSectionChanged(mode)
        updateTabs()
        rebuildFilters(restoreTabScroll = true)
        updateGridMetrics(width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels)
        terminalStatus.text = state.status
        if (!state.started) load(state)
        else {
            adapter.notifyDataSetChanged()
            restoreScroll(state)
        }
        selectingTab = false
    }

    private fun setFilter(value: String) {
        if (state.filter == value) return
        dismissManagementPopup()
        state.filter = value
        state.firstCustom = null
        rebuildFilters()
        load(state)
    }

    private fun filterButton(label: String, value: String) {
        val control = button(label) { setFilter(value) }
        setButtonAppearance(control, state.filter == value)
        filters.addView(control, LayoutParams(-2, -1))
    }

    private fun rebuildFilters(restoreTabScroll: Boolean = false) {
        val generation = ++filterGeneration
        filters.removeAllViews()
        refreshAddControl()
        if (searchQuery != null) return
        when (currentMode) {
            "emoji" -> {
                filterButton(context.getString(R.string.symbol_all), "all")
                filterButton(context.getString(R.string.symbol_recent), "recent")
                filterButton(context.getString(R.string.symbol_frequent), "frequent")
                EmojiCategory.entries.forEach { category ->
                    filterButton(context.emojiCategoryLabel(category), "group:${category.catalogId}")
                }
            }
            "unicode" -> {
                filterButton(context.getString(R.string.picker_math), "block:Mathematical Operators")
                filterButton(context.getString(R.string.symbol_all), "all")
                filters.addView(button(context.getString(R.string.picker_blocks)) { showBlocks() }, LayoutParams(-2, -1))
                filterButton("CP437", "oem")
                filterButton("CP1252", "win")
                filterButton(context.getString(R.string.symbol_recent), "recent")
                filterButton(context.getString(R.string.symbol_frequent), "frequent")
                if (state.filter.startsWith("block:") && state.filter != "block:Mathematical Operators")
                    filterButton(state.filter.substringAfter("block:"), state.filter)
            }
            else -> {
                filterButton(context.getString(R.string.symbol_all), "all")
                filterButton(context.getString(R.string.picker_custom_emotes), "custom")
                filterButton(context.getString(R.string.symbol_recent), "recent")
                filterButton(context.getString(R.string.symbol_frequent), "frequent")
            }
        }
        val tab = state
        val scroller = filters.parent as? HorizontalScrollView
        scroller?.post {
            if (closed || state !== tab || generation != filterGeneration) return@post
            val selected = (0 until filters.childCount)
                .map { filters.getChildAt(it) }.firstOrNull { it.isSelected }
            val position = if (restoreTabScroll) tab.filterScroll else selected?.left ?: 0
            scroller.scrollTo(position, 0)
        }
    }

    private fun showBlocks() {
        val request = ++filterGeneration
        worker.execute {
            val blocks = runCatching { catalog.blocks() }
            main.post {
                if (closed || currentMode != "unicode" || request != filterGeneration) return@post
                if (blocks.isFailure) {
                    terminalStatus.text = context.getString(R.string.picker_unicode_blocks_unavailable)
                    return@post
                }
                filters.removeAllViews()
                filters.addView(button(context.getString(R.string.action_back)) { rebuildFilters() }, LayoutParams(-2, -1))
                blocks.getOrDefault(emptyList()).forEach { block -> filterButton(block, "block:$block") }
                (filters.parent as? HorizontalScrollView)?.scrollTo(0, 0)
            }
        }
    }

    private fun load(tab: TabState, preservePosition: Boolean = false) {
        if (closed) return
        if (preservePosition && state === tab) rememberScroll(tab)
        tab.results.reset()
        if (!preservePosition) {
            tab.firstPosition = 0
            tab.firstTop = 0
        }
        tab.restorePending = preservePosition
        tab.started = true
        fetchMore(tab)
        if (state === tab) {
            adapter.notifyDataSetChanged()
            if (!preservePosition) grid.setSelection(0)
        }
    }

    private fun refreshAddControl() {
        addEmoteButton.visibility =
            if (searchQuery == null && currentMode == "emotes" && createEmote != null && allowHistory())
                View.VISIBLE else View.GONE
    }

    /** Reveal a just-saved entry at the top of Custom even for a multi-page library. */
    internal fun showCreatedEmote(text: String) {
        if (closed || searchQuery != null || currentMode != "emotes") return
        knownCustomEmotes = emotes.customSnapshot()
        state.filter = "custom"
        state.firstCustom = text
        rebuildFilters()
        load(state)
    }

    /** Refresh collection views after returning from search; unchanged catalog browsing stays put. */
    fun refreshCollections() {
        if (closed) return
        dismissManagementPopup()
        refreshAddControl()
        val custom = emotes.customSnapshot()
        val customChanged = custom != knownCustomEmotes
        knownCustomEmotes = custom
        states.values.forEach { tab ->
            if (tab.started && (tab.filter == "recent" || tab.filter == "frequent" ||
                (tab.mode == "emotes" && customChanged))) {
                load(tab, preservePosition = true)
            }
        }
    }

    private fun fetchMore(tab: TabState) {
        if (closed) return
        val request = tab.results.next() ?: return
        val filter = tab.filter
        val firstCustom = tab.firstCustom
        if (request.offset == 0) setStatus(tab, context.getString(R.string.symbol_loading))
        worker.execute {
            val result = runCatching {
                when (filter) {
                    "recent" -> availableHistory(tab.mode, recents.recent(tab.mode)).drop(request.offset).take(request.count)
                    "frequent" -> availableHistory(tab.mode, recents.frequent(tab.mode)).drop(request.offset).take(request.count)
                    else -> when (tab.mode) {
                        "emoji" -> catalog.emojiPage(searchQuery.orEmpty(), filter.substringAfter("group:", "").toIntOrNull(),
                            request.offset, request.count)
                        "unicode" -> catalog.unicodePage(searchQuery.orEmpty(), filter, request.offset, request.count)
                        else -> emotes.page(searchQuery.orEmpty(), request.offset, request.count,
                            customOnly = filter == "custom", firstCustom = firstCustom)
                    }
                }
            }
            main.post {
                if (closed || !tab.results.accept(request, result.getOrDefault(emptyList()))) return@post
                if (request.offset == 0) {
                    setStatus(tab, when {
                        result.isFailure -> context.getString(R.string.symbol_unavailable)
                        tab.results.items.isEmpty() && filter in setOf("recent", "frequent") -> context.getString(R.string.picker_no_selections_yet)
                        tab.results.items.isEmpty() && filter == "custom" -> context.getString(R.string.picker_no_custom_emotes)
                        tab.results.items.isEmpty() -> context.getString(R.string.picker_no_symbols)
                        else -> ""
                    })
                } else if (result.isFailure) setStatus(tab, context.getString(R.string.picker_unable_to_load_more))
                if (state === tab) {
                    adapter.notifyDataSetChanged()
                    if (request.offset == 0 || tab.restorePending) {
                        if (tab.restorePending && tab.firstPosition >= tab.results.items.size &&
                            result.getOrDefault(emptyList()).size == request.count) {
                            fetchMore(tab)
                        } else {
                            restoreScroll(tab)
                            tab.restorePending = false
                        }
                    }
                } else if (tab.restorePending && tab.firstPosition >= tab.results.items.size &&
                    result.getOrDefault(emptyList()).size == request.count) {
                    fetchMore(tab)
                } else {
                    tab.restorePending = false
                }
            }
        }
    }

    private fun availableHistory(mode: String, history: List<SymbolEntry>): List<SymbolEntry> =
        if (mode == "emotes") history.filterNot(emotes::isStaleCustomEntry) else history

    internal fun dismissManagementPopup(): Boolean {
        val popup = managementPopup ?: return false
        managementPopup = null
        popup.dismiss()
        return true
    }

    private enum class ManagementAction(val labelRes: Int, val iconRes: Int) {
        COPY(R.string.action_copy, R.drawable.ic_emote_copy),
        EDIT(R.string.action_edit, R.drawable.ic_emote_edit),
        DELETE(R.string.action_delete, R.drawable.ic_emote_delete),
        CONFIRM_DELETE(R.string.picker_emote_delete_confirm, R.drawable.ic_emote_delete),
        CANCEL(R.string.action_cancel, R.drawable.ic_emote_cancel),
        TEMPLATE(R.string.picker_emote_use_template, R.drawable.ic_emote_template),
    }

    private fun longPress(anchor: View, position: Int): Boolean {
        val entry = entries.getOrNull(position) ?: return false
        val tab = state
        if (currentMode != "emotes") return details(position)
        if (emotes.isStaleCustomEntry(entry)) {
            refreshCollections()
            return true
        }
        details(position) // Keep the existing description in the footer.
        // Recheck at every action. The anchor/row may have been invalidated by a
        // filter change, a restarted private editor, or a concurrent profile import.
        fun valid() = !closed && isShown && state === tab && anchor.isAttachedToWindow &&
            entries.getOrNull(position) == entry && !emotes.isStaleCustomEntry(entry)
        fun mutableCustom() = valid() && allowHistory() && emotes.isCustomEntry(entry)
        val custom = emotes.isCustomEntry(entry)
        val actions = buildList<Pair<ManagementAction, () -> Unit>> {
            if (allowEmoteCopy()) add(ManagementAction.COPY to {
                if (valid() && allowEmoteCopy()) {
                    val success = runCatching {
                        val clipboard = context.getSystemService(ClipboardManager::class.java)
                            ?: return@runCatching false
                        // Explicit user action, exact catalog text only. Never read the clipboard.
                        clipboard.setPrimaryClip(ClipData.newPlainText(
                            context.getString(R.string.symbol_emotes), entry.text))
                        true
                    }.getOrDefault(false)
                    setStatus(tab, context.getString(if (success) R.string.picker_emote_copied
                        else R.string.picker_emote_copy_failed))
                }
            })
            if (allowHistory()) {
                if (custom && editEmote != null) {
                    add(ManagementAction.EDIT to {
                        if (mutableCustom()) editEmote.invoke(entry.text)
                    })
                    add(ManagementAction.DELETE to {
                        if (mutableCustom()) showManagementPopup(anchor,
                            context.getString(R.string.picker_emote_delete_prompt), listOf(
                                ManagementAction.CONFIRM_DELETE to {
                                    if (mutableCustom()) {
                                        if (emotes.remove(entry.text)) {
                                            recents.remove("emotes", entry.text)
                                            if (tab.firstCustom == entry.text) tab.firstCustom = null
                                            onEmoteLibraryChanged()
                                            refreshCollections()
                                        } else setStatus(tab, context.getString(R.string.picker_emote_change_failed))
                                    }
                                },
                                ManagementAction.CANCEL to {},
                            ))
                    })
                } else if (!custom && templateEmote != null) {
                    add(ManagementAction.TEMPLATE to {
                        if (valid() && allowHistory() && !emotes.isCustomEntry(entry))
                            templateEmote.invoke(entry.text)
                    })
                }
            }
        }
        if (actions.isNotEmpty()) showManagementPopup(anchor, null, actions, previewText = entry.text)
        return true
    }

    /** A read-only viewport that can pan in both directions without wrapping emote art. */
    private fun emotePreview(value: String) = object : TextView(context) {
        override fun onTouchEvent(event: MotionEvent): Boolean {
            // Keep the gesture in the art viewport instead of scrolling the action list.
            if (event.actionMasked == MotionEvent.ACTION_DOWN)
                parent?.requestDisallowInterceptTouchEvent(true)
            val handled = super.onTouchEvent(event)
            if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL)
                parent?.requestDisallowInterceptTouchEvent(false)
            return handled
        }
    }.apply {
        text = value
        typeface = Typeface.MONOSPACE
        textSize = 18f
        setTextColor(tokens.primaryText)
        gravity = Gravity.TOP or Gravity.LEFT
        setSingleLine(false)
        setHorizontallyScrolling(true)
        ellipsize = null
        movementMethod = ScrollingMovementMethod.getInstance()
        isVerticalScrollBarEnabled = true
        isHorizontalScrollBarEnabled = true
        setPadding(dp(12), dp(12), dp(12), dp(12))
        background = ThemeSurface(tokens.contentSurface, tokens.contentFill,
            dp(NativeUiTokens.pickerChipCornerDp).toFloat(), tokens.border, dp(1).toFloat())
    }

    /** Nonfocusable like the IME's existing menu, so opening it never swaps editors. */
    private fun showManagementPopup(
        anchor: View,
        title: String?,
        actions: List<Pair<ManagementAction, () -> Unit>>,
        previewText: String? = null,
    ) {
        dismissManagementPopup()
        if (closed || !isShown || !anchor.isAttachedToWindow) return
        val visible = Rect()
        if (!getLocalVisibleRect(visible) || visible.isEmpty) return
        // Give wide pickers separate preview/action lanes; stack them on smaller phones.
        // All measured content still uses the existing on-screen placement and scroll fallback.
        val sideBySide = previewText != null && visible.width() >= dp(480)
        val popupWidth = dp(if (sideBySide) 520 else 300).coerceAtMost(visible.width())
        val padding = dp(6)
        val gap = dp(10)
        val innerWidth = (popupWidth - 2 * padding).coerceAtLeast(1)
        val actionWidth = if (sideBySide) dp(290) else innerWidth
        val column = LinearLayout(context).apply { orientation = VERTICAL }
        if (title != null) column.addView(TextView(context).apply {
            text = title
            textSize = 14f
            setTextColor(tokens.primaryText)
            setPadding(dp(8), dp(8), dp(8), dp(4))
        }, LayoutParams(-1, -2))
        actions.forEachIndexed { index, (item, action) ->
            val label = context.getString(item.labelRes)
            column.addView(button(label) {
                dismissManagementPopup()
                action()
            }.apply {
                isSingleLine = false
                maxLines = Int.MAX_VALUE
                ellipsize = null
                textSize = 26f
                minHeight = dp(72)
                gravity = Gravity.LEFT or Gravity.CENTER_VERTICAL
                setPadding(dp(12), dp(8), dp(12), dp(8))
                val icon = context.getDrawable(item.iconRes)?.mutate()?.apply {
                    setTint(tokens.primaryText)
                    setBounds(0, 0, dp(26), dp(26))
                }
                setCompoundDrawables(icon, null, null, null)
                compoundDrawablePadding = dp(12)
            }, LayoutParams(-1, -2).apply {
                // The chip already has a 4dp inset on each side of its height.
                // Add 16dp separation to triple the visual gap between items.
                if (index > 0) topMargin = dp(16)
            })
        }
        column.measure(
            MeasureSpec.makeMeasureSpec(actionWidth, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED),
        )
        val actionHeight = column.measuredHeight
        val panel = LinearLayout(context).apply {
            orientation = if (sideBySide) HORIZONTAL else VERTICAL
            setPadding(padding, padding, padding, padding)
        }
        if (previewText != null) {
            val viewport = emotePreview(previewText)
            val viewportWidth = if (sideBySide) innerWidth - actionWidth - gap else innerWidth
            val innerHeight = (visible.height() - 2 * padding).coerceAtLeast(1)
            val maxPreviewHeight = if (sideBySide) {
                maxOf(dp(120), actionHeight).coerceAtMost(innerHeight)
            } else {
                // Keep the controls visible when possible. A genuinely tiny picker
                // gets an independently scrollable preview and scrollable popup.
                (innerHeight - actionHeight - gap).coerceIn(dp(64), dp(156)).coerceAtMost(innerHeight)
            }
            viewport.minHeight = minOf(dp(64), maxPreviewHeight)
            viewport.measure(
                MeasureSpec.makeMeasureSpec(viewportWidth, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(maxPreviewHeight, MeasureSpec.AT_MOST),
            )
            val viewportHeight = if (sideBySide) maxPreviewHeight else viewport.measuredHeight
            panel.addView(viewport, LayoutParams(viewportWidth, viewportHeight).apply {
                if (sideBySide) marginEnd = gap else bottomMargin = gap
            })
        }
        panel.addView(column, LayoutParams(actionWidth, -2))
        // IME windows can report misleading space below an anchor. Measure the
        // whole popup and bound it by the actually visible picker.
        panel.measure(
            MeasureSpec.makeMeasureSpec(popupWidth, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED),
        )
        val popupHeight = panel.measuredHeight.coerceAtMost(visible.height())
        if (popupHeight <= 0) return
        val content: View = if (panel.measuredHeight > popupHeight) ScrollView(context).apply {
            addView(panel, ViewGroup.LayoutParams(-1, -2))
        } else panel
        val window = PopupWindow(content, popupWidth, popupHeight, false).apply {
            setBackgroundDrawable(ThemeSurface(tokens.background, tokens.backgroundFill,
                dp(NativeUiTokens.pickerChipCornerDp).toFloat(), tokens.highlightText, dp(1).toFloat()))
            isOutsideTouchable = true
            inputMethodMode = PopupWindow.INPUT_METHOD_NOT_NEEDED
            elevation = dp(4).toFloat()
        }
        val pickerLocation = IntArray(2).also(::getLocationOnScreen)
        val anchorLocation = IntArray(2).also(anchor::getLocationOnScreen)
        val offset = EmoteMenuPlacement.offset(
            visible.width(), visible.height(),
            anchorLocation[0] - pickerLocation[0] - visible.left,
            anchorLocation[1] - pickerLocation[1] - visible.top,
            anchor.width, anchor.height, popupWidth, popupHeight,
        )
        managementPopup = window
        window.setOnDismissListener { if (managementPopup === window) managementPopup = null }
        // An editor can be detached by the system while a long-press is being handled.
        try {
            window.showAsDropDown(anchor, offset.x, offset.y, Gravity.LEFT)
        } catch (_: android.view.WindowManager.BadTokenException) {
            dismissManagementPopup()
        }
    }

    override fun onDetachedFromWindow() {
        dismissManagementPopup()
        super.onDetachedFromWindow()
    }

    private fun setStatus(tab: TabState, value: String) {
        tab.status = value
        if (state === tab) terminalStatus.text = value
    }

    private fun details(position: Int): Boolean {
        val entry = entries.getOrNull(position) ?: return false
        val tab = state
        setStatus(tab, entry.description)
        if (currentMode == "unicode") {
            worker.execute {
                val description = runCatching { catalog.details(entry) }.getOrDefault(entry.description)
                main.post {
                    if (!closed && state === tab && entry in entries)
                        setStatus(tab, description.replace("\n", " · "))
                }
            }
        }
        return true
    }

    private fun displayUnicode(text: String, view: TextView): String {
        if (text.codePointCount(0, text.length) != 1) return text
        val cp = text.codePointAt(0)
        val type = Character.getType(cp)
        return when {
            type in setOf(Character.NON_SPACING_MARK.toInt(), Character.ENCLOSING_MARK.toInt(),
                Character.COMBINING_SPACING_MARK.toInt()) -> "◌$text"
            Character.isWhitespace(cp) || Character.isSpaceChar(cp) ||
                type in setOf(Character.CONTROL.toInt(), Character.FORMAT.toInt(),
                    Character.UNASSIGNED.toInt(), Character.PRIVATE_USE.toInt()) ||
                !view.paint.hasGlyph(text) -> "U+" + cp.toString(16).uppercase().padStart(4, '0')
            else -> text
        }
    }

    override fun close() {
        if (closed) return
        dismissManagementPopup()
        closed = true
        states.values.forEach { it.results.reset() }
        worker.execute { catalog.close() }
        worker.shutdown()
    }
}
