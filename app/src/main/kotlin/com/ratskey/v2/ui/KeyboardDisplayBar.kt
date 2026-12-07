package com.ratskey.v2.ui

import com.ratskey.v2.R

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.accessibility.AccessibilityNodeInfo
import kotlin.math.abs
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import com.ratskey.v2.data.KeyboardTheme
import com.ratskey.v2.data.FontRepository

/** Independent idle tools and a flat, ranked candidate strip. Reuses cells on each recognition. */
internal class KeyboardDisplayBar(context: Context) :
    LinearLayout(context) {
    companion object {
        const val SYSTEM_CONTROLS_KEY = "show_system_controls_page"
    }

    data class Item(
        val label: String,
        val action: () -> Unit,
        val enabled: Boolean = true,
        val description: String? = null,
        val sectionHeading: Boolean = false,
        val symbolResult: Boolean = false,
        val saveWord: Boolean = false,
    )

    enum class Mode {
        TOOLS,
        CANDIDATES,
        STATUS,
        SEARCH,
        EMOTE_DRAFT,
    }

    private val pool = mutableListOf<Cell>()
    private val fonts = FontRepository(context)
    private var normalFont = Typeface.DEFAULT
    private var emphasisFont = Typeface.DEFAULT_BOLD
    private var arabicFont = Typeface.DEFAULT
    private var arabicEmphasisFont = Typeface.DEFAULT_BOLD
    private val tools =
        ToolPages(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
    private val suggestions =
        LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER
        }
    private val scroll =
        HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            isFillViewport = true
            addView(suggestions, FrameLayout.LayoutParams(-2, -1))
        }
    private val searchPrefix = LinearLayout(context).apply {
        layoutDirection = View.LAYOUT_DIRECTION_LTR
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        visibility = View.GONE
    }
    private val emoteDraft = LinearLayout(context).apply {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        visibility = View.GONE
    }
    private val content =
        LinearLayout(context).apply {
            orientation = HORIZONTAL
            addView(tools, LayoutParams(0, -1, 1f))
            addView(searchPrefix, LayoutParams(-2, -1))
            addView(scroll, LayoutParams(0, -1, 1f))
            addView(emoteDraft, LayoutParams(0, -1, 1f))
        }
    private var theme: KeyboardTheme? = null
    private var tokens: NativeUiTokens? = null
    private var typography = KeyboardTypography()
    private var mode = Mode.TOOLS
    private var previousLabels = emptyList<String>()

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        addView(content, LayoutParams(0, -1, 1f))

    }

    private fun dp(n: Int) = (resources.displayMetrics.density * n).toInt()

    private fun ripple(theme: KeyboardTheme): RippleDrawable {
        val mask =
            GradientDrawable().apply {
                setColor(0xffffffff.toInt())
                cornerRadius = dp(6).toFloat()
            }
        return RippleDrawable(ColorStateList.valueOf(theme.pressed), null, mask)
    }

    fun appearance(theme: KeyboardTheme, typography: KeyboardTypography) {
        if (this.theme == theme && this.typography == typography) return
        this.theme = theme
        this.typography = typography
        tokens = NativeUiTokens.from(theme, typography)
        val choice = theme.appearance.candidateFont
        val emphasis = choice.copy(weight = maxOf(choice.weight, 700))
        normalFont = fonts.resolveForText(choice, "A")
        emphasisFont = fonts.resolveForText(emphasis, "A")
        arabicFont = fonts.resolveForText(choice, "سلام")
        arabicEmphasisFont = fonts.resolveForText(emphasis, "سلام")
        pool.forEach {
            it.background = ripple(theme)
            it.separatorColor = theme.border
        }
    }

    private var toolPages: List<List<Item>> = emptyList()
    private var page = 0

    fun renderTools(pages: List<List<Item>>) {
        toolPages = pages.filter { it.isNotEmpty() }
        page = page.coerceIn(0, (toolPages.size - 1).coerceAtLeast(0))
        render(Mode.TOOLS, toolPages.getOrElse(page) { emptyList() })
        tools.invalidate()
    }

    private fun changePage(delta: Int): Boolean {
        if (mode != Mode.TOOLS) return false
        val next = (page + delta).coerceIn(0, (toolPages.size - 1).coerceAtLeast(0))
        if (next == page) return false
        page = next
        renderTools(toolPages)
        tools.announceForAccessibility(context.getString(R.string.toolbar_page, page + 1, toolPages.size))
        return true
    }

    fun render(nextMode: Mode, items: List<Item>, preservePosition: Boolean = false) {
        val palette = theme ?: return
        if (mode != nextMode) {
            // Recycled views must not retain prior editor text or click closures.
            pool.forEach(::scrubCell)
            previousLabels = emptyList()
            tools.removeAllViews()
            suggestions.removeAllViews()
            searchPrefix.removeAllViews()
            emoteDraft.removeAllViews()
            mode = nextMode
        }
        tools.visibility = if (mode == Mode.TOOLS) View.VISIBLE else View.GONE
        searchPrefix.visibility = if (mode == Mode.SEARCH) View.VISIBLE else View.GONE
        scroll.visibility = if (mode == Mode.TOOLS || mode == Mode.EMOTE_DRAFT) View.GONE else View.VISIBLE
        emoteDraft.visibility = if (mode == Mode.EMOTE_DRAFT) View.VISIBLE else View.GONE
        val firstCandidate = items.indexOfFirst { !it.saveWord }
        for ((index, item) in items.withIndex()) {
            val pinned = mode == Mode.SEARCH && index < 2
            val parent = when {
                pinned -> searchPrefix
                mode == Mode.TOOLS -> tools
                mode == Mode.EMOTE_DRAFT -> emoteDraft
                else -> suggestions
            }
            val cell =
                pool.getOrNull(index)
                    ?: Cell(context).also {
                        it.background = ripple(palette)
                        pool.add(it)
                    }
            if (cell.parent !== parent) {
                (cell.parent as? LinearLayout)?.removeView(cell)
                parent.addView(cell)
            }
            val params = cell.layoutParams as? LayoutParams ?: LayoutParams(-2, -1)
            val width = when {
                pinned && index == 0 -> dp(42)
                pinned -> dp(96)
                mode == Mode.TOOLS -> 0
                mode == Mode.EMOTE_DRAFT && index == 0 -> dp(48)
                mode == Mode.EMOTE_DRAFT && index == 1 -> 0
                else -> -2
            }
            val weight = if (mode == Mode.TOOLS || mode == Mode.EMOTE_DRAFT && index == 1) 1f else 0f
            if (params.width != width || params.height != -1 || params.weight != weight) {
                params.width = width
                params.height = -1
                params.weight = weight
                cell.layoutParams = params
            }
            val primary = mode == Mode.CANDIDATES && index == firstCandidate
            val saveWord = mode == Mode.CANDIDATES && item.saveWord
            cell.ellipsize = if ((mode == Mode.SEARCH || mode == Mode.EMOTE_DRAFT) && index == 1) TextUtils.TruncateAt.START else TextUtils.TruncateAt.END
            cell.text = item.label
            cell.contentDescription = item.description ?: item.label
            if (android.os.Build.VERSION.SDK_INT >= 28) cell.isAccessibilityHeading = item.sectionHeading
            cell.textSize =
                when {
                    mode == Mode.CANDIDATES -> typography.candidateSp.toFloat()
                    mode == Mode.SEARCH && item.symbolResult -> 24f
                    mode == Mode.SEARCH && item.sectionHeading -> 11f
                    (mode == Mode.SEARCH || mode == Mode.EMOTE_DRAFT) && index == 0 -> 24f
                    else -> typography.toolbarSp.toFloat()
                }
            val draftAction = mode == Mode.EMOTE_DRAFT && index == 2
            val bold = primary || saveWord || item.sectionHeading || draftAction
            cell.typeface = if (fonts.containsArabic(item.label)) {
                if (bold) arabicEmphasisFont else arabicFont
            } else if (bold) emphasisFont else normalFont
            cell.setTextColor(when {
                primary || saveWord -> readableAccent(palette)
                item.sectionHeading -> tokens?.highlightText ?: palette.text
                !item.enabled && (mode == Mode.SEARCH || mode == Mode.EMOTE_DRAFT) -> tokens?.mutedText ?: palette.text
                draftAction -> readableAccent(palette)
                else -> palette.text
            })
            val glow = palette.appearance.textGlow
            val glowEnabled = glow.active(glow.candidates)
            cell.setShadowLayer(if (glowEnabled) glow.radiusDp * resources.displayMetrics.density else 0f,
                0f, 0f, if (glowEnabled) glow.shadowColor() else 0)
            cell.markerColor = if (primary) readableAccent(palette) else 0
            cell.separatorColor = palette.border
            cell.separator = index != items.lastIndex
            cell.setPadding(
                dp(if (pinned) 4 else if (mode == Mode.CANDIDATES) 15 else if (mode == Mode.SEARCH) 5 else 6),
                0,
                dp(if (pinned) 4 else if (mode == Mode.CANDIDATES) 15 else if (mode == Mode.SEARCH) 5 else 6),
                0,
            )
            cell.minWidth = when {
                mode == Mode.CANDIDATES -> dp(56)
                mode == Mode.SEARCH && !pinned && item.symbolResult -> dp(42)
                mode == Mode.EMOTE_DRAFT && index != 1 -> dp(48)
                else -> 0
            }
            cell.isEnabled = item.enabled
            cell.isClickable = item.enabled
            cell.setOnClickListener(
                if (item.enabled) View.OnClickListener { item.action() } else null
            )
            cell.visibility = View.VISIBLE
            cell.invalidate()
        }
        for (i in items.size until pool.size) {
            scrubCell(pool[i])
            pool[i].visibility = View.GONE
        }
        val labels = if (mode == Mode.SEARCH) items.drop(2).map { it.label } else items.map { it.label }
        if (!preservePosition && labels != previousLabels) scroll.scrollTo(0, 0)
        previousLabels = labels
    }

    fun clearRetainedItems() {
        pool.forEach(::scrubCell)
        previousLabels = emptyList()
        toolPages = emptyList()
    }

    private fun scrubCell(cell: Cell) {
        cell.text = ""
        cell.contentDescription = null
        cell.setOnClickListener(null)
        cell.isClickable = false
    }

    private fun readableAccent(theme: KeyboardTheme): Int {
        fun luminance(c: Int): Double {
            fun v(x: Int): Double {
                val n = x / 255.0
                return if (n <= .04045) n / 12.92 else Math.pow((n + .055) / 1.055, 2.4)
            }
            return .2126 * v(android.graphics.Color.red(c)) +
                .7152 * v(android.graphics.Color.green(c)) +
                .0722 * v(android.graphics.Color.blue(c))
        }
        val a = luminance(theme.accent)
        val b = luminance(theme.deck)
        return if ((maxOf(a, b) + .05) / (minOf(a, b) + .05) >= 3.0) theme.accent else theme.text
    }

    /** Only idle tools intercept horizontal drags; candidate/search scrolling is untouched. */
    private inner class ToolPages(context: Context) : LinearLayout(context) {
        private val slop = ViewConfiguration.get(context).scaledTouchSlop
        private val dots = Paint(Paint.ANTI_ALIAS_FLAG)
        private var startX = 0f
        private var startY = 0f
        private var dragging = false

        init {
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
            contentDescription = context.getString(R.string.toolbar_swipeable_keyboard_toolbar)
        }

        override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = event.x
                    startY = event.y
                    dragging = false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = abs(event.x - startX)
                    if (dx > slop && dx > abs(event.y - startY)) {
                        dragging = true
                        return true
                    }
                }
            }
            return false
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> { startX = event.x; startY = event.y; dragging = false }
                MotionEvent.ACTION_MOVE -> if (abs(event.x - startX) > slop && abs(event.x - startX) > abs(event.y - startY)) dragging = true
                MotionEvent.ACTION_UP -> {
                    if (dragging && abs(event.x - startX) >= maxOf(slop * 2f, dp(24).toFloat()))
                        changePage(if (event.x < startX) 1 else -1)
                    dragging = false
                }
                MotionEvent.ACTION_CANCEL -> dragging = false
            }
            return true
        }

        override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
            super.onInitializeAccessibilityNodeInfo(info)
            info.isScrollable = toolPages.size > 1
            if (page > 0) info.addAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)
            if (page < toolPages.lastIndex) info.addAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
        }

        override fun performAccessibilityAction(action: Int, arguments: android.os.Bundle?): Boolean =
            when (action) {
                AccessibilityNodeInfo.ACTION_SCROLL_FORWARD -> changePage(1)
                AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD -> changePage(-1)
                else -> super.performAccessibilityAction(action, arguments)
            }

        override fun dispatchDraw(canvas: Canvas) {
            super.dispatchDraw(canvas)
            if (toolPages.size < 2) return
            val palette = theme ?: return
            val step = dp(8).toFloat()
            for (index in toolPages.indices) {
                dots.color = if (index == page) palette.accent else palette.border
                canvas.drawCircle(width / 2f + (index - (toolPages.size - 1) / 2f) * step,
                    height - dp(3).toFloat(), dp(1).coerceAtLeast(1).toFloat(), dots)
            }
        }
    }

    private class Cell(context: Context) : TextView(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        var separatorColor = 0
        var markerColor = 0
        var separator = true

        init {
            gravity = Gravity.CENTER
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.END
            includeFontPadding = true
            isClickable = true
            isFocusable = true
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val d = resources.displayMetrics.density
            if (separator) {
                paint.color = separatorColor
                paint.strokeWidth = d.coerceAtLeast(1f)
                canvas.drawLine(
                    width - .5f * d,
                    height * .20f,
                    width - .5f * d,
                    height * .80f,
                    paint,
                )
            }
            if (markerColor != 0) {
                paint.color = markerColor
                canvas.drawRect(width * .17f, height - 2 * d, width * .83f, height.toFloat(), paint)
            }
        }
    }
}
