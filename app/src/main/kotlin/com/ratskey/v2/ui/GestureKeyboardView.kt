package com.ratskey.v2.ui

import com.ratskey.v2.R

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import com.ratskey.engine.GestureTrace
import com.ratskey.engine.MultiTouchSession
import com.ratskey.v2.data.KeyboardTheme
import com.ratskey.v2.data.FontRepository
import com.ratskey.v2.data.ThemeStore
import com.ratskey.v2.data.TrailSettings
import com.ratskey.v2.data.TrailStyle
import com.ratskey.v2.ime.gestureEndCapital
import com.ratskey.v2.ime.FeedbackEvent
import com.ratskey.v2.ime.ShiftMode
import com.ratskey.v2.layout.KeyboardLayout
import com.ratskey.v2.layout.LayoutRepository
import com.ratskey.v2.layout.PositionedKey
import kotlin.math.hypot
import kotlin.math.roundToInt

data class KeyTap(
    val key: PositionedKey,
    val capital: Boolean,
    val trace: GestureTrace?,
    val automaticCapital: Boolean = false,
)

data class TouchBatch(val taps: List<KeyTap>, val traces: List<GestureTrace>, val gesture: Boolean)

/** Custom canvas view; no dependency on the deprecated Android Keyboard or KeyboardView. */
class GestureKeyboardView(
    context: Context,
    private val layouts: LayoutRepository,
    private val events: Events,
    private val previewHeightDp: Int? = null,
) : View(context) {
    interface Events {
        fun capital(): Boolean

        fun automaticCapital(): Boolean = false

        fun shiftMode(): ShiftMode

        fun canRecognize(): Boolean

        fun onBatch(batch: TouchBatch)

        fun onModifier(code: Int)

        fun onLongPress(key: PositionedKey, capital: Boolean): Boolean

        fun onFeedback(event: FeedbackEvent) {}

        fun secondaryHint(key: PositionedKey, capital: Boolean): String? = null

        fun editingGesturesEnabled(): Boolean = false

        fun punctuationGestureEnabled(): Boolean = editingGesturesEnabled()

        fun resizeGestureEnabled(): Boolean = editingGesturesEnabled()

        fun trackpadGestureEnabled(): Boolean = true

        fun punctuationLabel(value: Char): Char = value

        fun onPunctuation(value: Char) {}

        fun onDeleteWord(bothSides: Boolean) {}

        fun onResizeKeyboard(dy: Float): Boolean = false

        fun sensitiveField(): Boolean = false

        fun onTrackpadStart(): Boolean = false

        fun showTrackpadGrid(): Boolean = true

        fun onTrackpadFirstGridFrame(begin: Boolean, enabled: Boolean) {}

        fun onTrackpadMove(dx: Float, dy: Float): Boolean = false

        fun onTrackpadSelect(active: Boolean) {}

        fun onTrackpadEdge(horizontal: Int, vertical: Int): Boolean = false

        fun onTrackpadEnd() {}

        fun onSymbolDragStart(): Boolean = false

        fun onSymbolDragPage(): Boolean = false

        fun onSymbolDragCommit(code: Int): Boolean = false

        fun onSymbolDragEnd(code: Int?, keepOpen: Boolean) {}
    }

    private data class Pointer(
        var key: PositionedKey,
        val x: Float,
        val y: Float,
        val capital: Boolean,
        val automaticCapital: Boolean,
        val tracked: Boolean,
        val modifier: Boolean,
        val trail: Path,
        val trailSettings: TrailSettings,
        val reducedMotion: Boolean,
        var trailPointCount: Int = 1,
        var highlighted: PositionedKey = key,
        var consumed: Boolean = false,
        var lastX: Float = x,
        var lastY: Float = y,
        var hold: Runnable? = null,
        var shortcutEligible: Boolean = true,
        var punctuationPreview: Boolean = false,
        var punctuation: Char = '.',
    )

    private var symbolDrag: SymbolDrag? = null
    private var symbolTarget: PositionedKey? = null
    // On owner release there may still be a secondary/extra finger touching the view.
    // Never feed the tail of that modal gesture into alphabet recognition.
    private var swallowSymbolContacts = false
    val isSymbolDragActive: Boolean
        get() = symbolDrag != null

    private val virtualKeysDelegate = lazy {
        KeyboardAccessibilityProvider(
            this,
            keys = { display?.keys.orEmpty() },
            label = { key -> KeyboardAccessibilityProvider.accessibleLabel(context,
                key, label(key, events.capital()), events.shiftMode()) },
            canActivate = { !hasActiveInteraction },
            click = { key ->
                if (hasActiveInteraction) false else {
                    events.onFeedback(FeedbackEvent.KEY)
                    if (key.spec.code in setOf(-1, -2, -6)) events.onModifier(key.spec.code)
                    else events.onBatch(TouchBatch(listOf(KeyTap(key, events.capital(), null, events.automaticCapital())), emptyList(), false))
                    true
                }
            },
            sensitive = { events.sensitiveField() },
            canLongClick = { key ->
                key.spec.code in setOf(-5, -120, 10) || events.secondaryHint(key, events.capital()) != null
            },
            longClick = { key ->
                if (hasActiveInteraction) false
                else if (key.spec.code == -5 && events.editingGesturesEnabled()) {
                    events.onDeleteWord(false)
                    true
                } else events.onLongPress(key, events.capital())
            },
        )
    }
    private val virtualKeys by virtualKeysDelegate
    private var lastAccessibleShift: ShiftMode? = null

    override fun getAccessibilityNodeProvider(): android.view.accessibility.AccessibilityNodeProvider = virtualKeys

    override fun dispatchHoverEvent(event: MotionEvent): Boolean =
        virtualKeys.dispatchHoverEvent(event) || super.dispatchHoverEvent(event)

    fun clearVirtualKeyFocus() {
        if (virtualKeysDelegate.isInitialized()) virtualKeys.clearVirtualFocus()
    }

    private val session = MultiTouchSession()
    private val active = LinkedHashMap<Int, Pointer>()
    private val taps = mutableListOf<KeyTap>()
    private val trackpad = TrackpadTouchController(this, events)
    val isTrackpadActive: Boolean
        get() = trackpad.active
    /** Presentation may switch only after the last touch and trackpad grace have settled. */
    val hasActiveInteraction: Boolean
        get() = active.isNotEmpty() || trackpad.active || symbolDrag != null

    private data class FinishedTrail(
        val path: Path, val settings: TrailSettings, val finishedAt: Long, val reducedMotion: Boolean,
    )

    private val finishedTrails = mutableListOf<FinishedTrail>()
    private var trailIndex = 0
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val trackpadGridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f // Physical pixels, independent of display density.
    }
    private val trackpadGridClip = Path()
    private val trackpadGridPath = Path()
    private val trackpadOverlay = RectF()
    private val labelMeasure = Paint(Paint.ANTI_ALIAS_FLAG)
    private val fonts = FontRepository(context)
    private val labelBounds = Rect()
    private val shiftIndicator = ShiftIndicator()
    private val globeIndicator = GlobeIndicator()
    var typography =
        KeyboardTypography.read(
            context.getSharedPreferences("keyboard_preferences", Context.MODE_PRIVATE)
        )
        set(value) {
            if (field == value) return
            field = value
            rebuildVisuals()
            invalidate()
        }

    private fun sp(value: Float) =
        android.util.TypedValue.applyDimension(
            android.util.TypedValue.COMPLEX_UNIT_SP,
            value,
            resources.displayMetrics,
        )

    fun refreshShiftIndicator() {
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            val next =
                when (events.shiftMode()) {
                    ShiftMode.OFF -> context.getString(R.string.access_lowercase)
                    ShiftMode.ONCE -> context.getString(R.string.access_shift_on)
                    ShiftMode.LOCKED -> context.getString(R.string.access_caps_lock_on)
                }
            if (stateDescription != next) stateDescription = next
        }
        val current = events.shiftMode()
        if (lastAccessibleShift != current) {
            lastAccessibleShift = current
            if (virtualKeysDelegate.isInitialized()) virtualKeys.labelsChanged()
        }
        invalidate()
    }

    private val density = resources.displayMetrics.density
    private val trailRenderer = GestureTrailRenderer(density)
    private val previewTrails = arrayOf(Path(), Path())
    private var trailPreviewEnabled = false

    /** Synthetic decoration only; intended for the settings preview board. */
    fun setTrailPreviewEnabled(enabled: Boolean) {
        if (trailPreviewEnabled == enabled) return
        trailPreviewEnabled = enabled
        updateTrailPreview(width, height)
        invalidate()
    }

    private fun updateTrailPreview(w: Int, h: Int) {
        previewTrails.forEach { it.reset() }
        if (!trailPreviewEnabled || w <= 0 || h <= 0) return
        val first = previewTrails[0]
        first.moveTo(w * .12f, h * .29f)
        first.cubicTo(w * .25f, h * .65f, w * .42f, h * .08f, w * .58f, h * .48f)
        val second = previewTrails[1]
        second.moveTo(w * .53f, h * .71f)
        second.cubicTo(w * .65f, h * .35f, w * .78f, h * .85f, w * .9f, h * .29f)
    }

    private fun reducedTrailMotion(): Boolean = trailAppearance.reducedMotion ||
        (android.os.Build.VERSION.SDK_INT >= 26 && !android.animation.ValueAnimator.areAnimatorsEnabled())
    var heightStep = KeyboardHeightPolicy.normalize(
        context.getSharedPreferences("keyboard_preferences", Context.MODE_PRIVATE)
            .getInt(heightPreferenceKey(), KeyboardHeightPolicy.SMALLEST))
        set(value) {
            val next = KeyboardHeightPolicy.normalize(value)
            if (field == next) return
            field = next
            requestLayout()
        }
    private var deferredHeightLayout = false

    fun heightPreferenceKey(): String = KeyboardHeightPolicy.preferenceKey(
        resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE,
    )

    private fun screenBudget(): Int = KeyboardHeightPolicy.screenBudgetPx(
        resources.displayMetrics.heightPixels,
        resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE,
        (NativeUiTokens.keyboardToolbarBudgetDp * density).roundToInt(),
    )

    private fun retryHeightLayout() {
        deferredHeightLayout = false
        if (!isAttachedToWindow) return
        if (hasActiveInteraction) {
            deferredHeightLayout = true
            postDelayed(::retryHeightLayout, 16)
        } else requestLayout()
    }
    var theme: KeyboardTheme = ThemeStore(context).active()
        set(value) {
            if (field == value) return
            field = value
            trailAppearance = value.appearance.normalized()
            trailRenderer.prepare(trailAppearance.firstTrail)
            trailRenderer.prepare(trailAppearance.secondTrail)
            rebuildVisuals()
            invalidate()
        }
    private var trailAppearance = theme.appearance.normalized()

    private var hintContext = ""
    private var displayName = "kbd_qwerty"
    private var alphaName = "kbd_qwerty_alpha"
    private var rowHeight = (55 * density).roundToInt()
    private var display: KeyboardLayout? = null
    private var alpha: KeyboardLayout? = null
    private var builtWidth = -1
    private var builtHeight = -1
    private var builtDisplay = ""
    private var builtAlpha = ""

    private data class TextVisual(val value: String, val size: Float, val baseline: Float, val typeface: Typeface)
    private data class KeyText(val label: TextVisual, val hint: TextVisual?)

    private data class VisualKey(
        val key: PositionedKey,
        val rect: RectF,
        val shader: Shader?,
        val normalText: KeyText,
        val capitalText: KeyText,
    )

    private var visualKeys: List<VisualKey> = emptyList()
    private var deckShader: Shader? = null

    init {
        contentDescription = context.getString(R.string.access_ratskey_gesture_keyboard)
        layoutDirection = View.LAYOUT_DIRECTION_LTR
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        trailRenderer.prepare(trailAppearance.firstTrail)
        trailRenderer.prepare(trailAppearance.secondTrail)
    }

    val recognitionGeometry
        get() = alpha?.geometry

    fun showLayout(displayName: String, alphaName: String, hintContext: String = "", preserveSymbolDrag: Boolean = false) {
        val hintsChanged = this.hintContext != hintContext
        this.hintContext = hintContext
        if (this.displayName == displayName && this.alphaName == alphaName && display != null) {
            if (hintsChanged) rebuildVisuals()
            invalidate()
            return
        }
        val preserve = preserveSymbolDrag && symbolDrag != null && alphaName == this.alphaName &&
            (this.displayName == "kbd_alt" && displayName == "kbd_alt2" ||
                this.displayName == "kbd_alt2" && displayName == "kbd_alt")
        if (!preserve) resetTouches()
        this.displayName = displayName
        this.alphaName = alphaName
        rebuild(width, preserve)
        requestLayout()
        invalidate()
    }

    private fun rebuild(width: Int, preserveSymbolDrag: Boolean = false) {
        if (width <= 0) return
        val metrics = resources.displayMetrics
        val dpi = (metrics.xdpi + metrics.ydpi) / 2f
        val portrait =
            resources.configuration.orientation !=
                android.content.res.Configuration.ORIENTATION_LANDSCAPE
        val automaticRowHeight = KeyboardHeightPolicy.automaticRowHeightPx(
            density, dpi, metrics.heightPixels, portrait,
        )
        val nextRowHeight =
            previewHeightDp?.let {
                (it * density / layouts.rowCount(displayName)).roundToInt().coerceAtLeast(1)
            } ?: KeyboardHeightPolicy.rowHeightPx(heightStep,
                layouts.rowCount(displayName), automaticRowHeight, screenBudget())
        // A preference change must not invalidate live gesture geometry between DOWN and UP.
        // Defer only the new height, not an actual rotation or a requested layout switch.
        if (display != null && builtWidth == width && builtDisplay == displayName &&
            builtAlpha == alphaName && hasActiveInteraction && nextRowHeight != rowHeight) {
            if (!deferredHeightLayout) {
                deferredHeightLayout = true
                postDelayed(::retryHeightLayout, 16)
            }
            return
        }
        rowHeight = nextRowHeight
        if (
            builtWidth == width &&
                builtHeight == rowHeight &&
                builtDisplay == displayName &&
                builtAlpha == alphaName
        )
            return
        if (display != null && (builtWidth != width || builtHeight != rowHeight) &&
            !(preserveSymbolDrag && builtWidth == width)) {
            val wasSymbolDrag = symbolDrag != null
            resetTouches()
            // Aborting a modal drag may synchronously restore the alphabet layout.
            if (wasSymbolDrag) return
        }
        display = layouts.build(displayName, width, rowHeight)
        alpha = layouts.build(alphaName, width, rowHeight)
        builtWidth = width
        builtHeight = rowHeight
        builtDisplay = displayName
        builtAlpha = alphaName
        rebuildVisuals()
        if (virtualKeysDelegate.isInitialized()) virtualKeys.layoutChanged()
    }

    private fun rebuildVisuals() {
        val preferredGap = density * theme.appearance.keys.normalized().gapDp
        val board =
            RectF(
                0f,
                0f,
                builtWidth.coerceAtLeast(0).toFloat(),
                (rowHeight * (display?.rows ?: 0)).toFloat(),
            )
        deckShader = theme.deckFill.shader(board)
        val keyShader = if (theme.keyFill.continuous) theme.keyFill.shader(board) else null
        val functionShader =
            if (theme.functionFill.continuous) theme.functionFill.shader(board) else null
        visualKeys =
            display?.keys.orEmpty().map { key ->
                val g = key.geometry
                // Appearance changes shrink only the painted rectangle, never the hit box.
                val gap = minOf(preferredGap, (minOf(g.width, g.height) - 1f).coerceAtLeast(0f) / 2f)
                val rect = RectF(g.x + gap, g.y + gap, g.x + g.width - gap, g.y + g.height - gap)
                val fill =
                    if (key.spec.code < 0 || key.spec.code == 10) theme.functionFill
                    else theme.keyFill
                val shader =
                    if (fill.continuous) {
                        if (key.spec.code < 0 || key.spec.code == 10) functionShader else keyShader
                    } else fill.shader(rect)
                VisualKey(
                    key,
                    rect,
                    shader,
                    fitKeyText(key, rect, false),
                    fitKeyText(key, rect, true),
                )
            }
    }

    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        val w = MeasureSpec.getSize(widthSpec)
        rebuild(w)
        setMeasuredDimension(w, rowHeight * layouts.rowCount(displayName))
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        updateTrailPreview(w, h)
        rebuild(w)
    }

    private fun label(key: PositionedKey, capital: Boolean): String {
        val code = key.spec.code
        return when (code) {
            -1 -> ""
            -2 -> key.spec.label.ifEmpty { "123" }
            -5 -> "⌫"
            -120 -> "\uD83C\uDF10\uFE0E"
            32 -> "space"
            10 -> "↵"
            else ->
                key.spec.label
                    .ifEmpty { if (code >= 0) String(Character.toChars(code)) else "" }
                    .let {
                        if (capital && code >= 0 && Character.isLetter(code))
                            it.uppercase()
                        else it
                    }
        }
    }

    /** Measure the actual ink, not the font line box. Cache both cases off the touch path. */
    private fun fitKeyText(key: PositionedKey, rect: RectF, capital: Boolean): KeyText {
        val padding = 1.5f * density
        val availableWidth = (rect.width() - 2 * padding).coerceAtLeast(1f)
        val hintValue = events.secondaryHint(key, capital)
        var mainTop = rect.top + padding
        val hint = hintValue?.takeIf { it.isNotEmpty() }?.let { value ->
            val face = fonts.resolveForText(theme.appearance.keyFont, value)
            labelMeasure.typeface = face
            val requested = minOf(sp(typography.hintSp.toFloat()), rect.height() * .29f)
            labelMeasure.textSize = requested
            labelMeasure.getTextBounds(value, 0, value.length, labelBounds)
            labelMeasure.textSize =
                KeyLabelSizing.fit(
                    requested,
                    maxOf(labelMeasure.measureText(value), labelBounds.width().toFloat()),
                    labelBounds.height().toFloat(),
                    (availableWidth - 2 * density).coerceAtLeast(1f),
                    rect.height() * .28f,
                )
            labelMeasure.getTextBounds(value, 0, value.length, labelBounds)
            val baseline = rect.top + 2 * density - labelBounds.top
            mainTop = (baseline + labelBounds.bottom + padding).coerceAtLeast(mainTop)
            TextVisual(value, labelMeasure.textSize, baseline, face)
        }
        val text = label(key, capital)
        val face = fonts.resolveForText(theme.appearance.keyFont, text)
        labelMeasure.typeface = face
        // Space and mode labels were 15sp against 21sp letters; keep that hierarchy at 2x.
        val requested = sp(typography.keySp * if (key.spec.code == 32 || key.spec.code == -2) 15f / 21f else 1f)
        labelMeasure.textSize = requested
        labelMeasure.getTextBounds(text, 0, text.length, labelBounds)
        val mainBottom = rect.bottom - padding
        labelMeasure.textSize =
            KeyLabelSizing.fit(
                requested,
                maxOf(labelMeasure.measureText(text), labelBounds.width().toFloat()),
                labelBounds.height().toFloat(),
                availableWidth,
                (mainBottom - mainTop).coerceAtLeast(1f),
            )
        labelMeasure.getTextBounds(text, 0, text.length, labelBounds)
        val preferred = rect.centerY() - (labelMeasure.ascent() + labelMeasure.descent()) / 2
        val minBaseline = mainTop - labelBounds.top
        val maxBaseline = mainBottom - labelBounds.bottom
        val baseline =
            if (minBaseline <= maxBaseline) preferred.coerceIn(minBaseline, maxBaseline)
            else (minBaseline + maxBaseline) / 2
        return KeyText(TextVisual(text, labelMeasure.textSize, baseline, face), hint)
    }

    private var diagnosticGridFrameSeen = false

    private fun drawTrackpadGrid(canvas: Canvas, radius: Float) {
        val phase = trackpad.gridPhase(reducedTrailMotion())
        val spacing = (24 * density).coerceAtLeast(1f)
        val halfWidth = trackpadOverlay.width() / 2f
        val halfHeight = trackpadOverlay.height() / 2f
        if (halfWidth <= 0f || halfHeight <= 0f) return
        val cx = trackpadOverlay.centerX()
        val cy = trackpadOverlay.centerY()
        trackpadGridClip.reset()
        trackpadGridClip.addRoundRect(trackpadOverlay, radius, radius, Path.Direction.CW)
        canvas.save()
        canvas.clipPath(trackpadGridClip)
        trackpadGridPaint.color = theme.text
        trackpadGridPaint.alpha = (Color.alpha(theme.text) * .19f).toInt()
        trackpadGridPath.rewind()
        // Move the logical lattice before projection. Lines continue to enter
        // at one edge and leave the other without moving the lens itself.
        val sourceWidth = halfWidth * TrackpadGridProjection.SOURCE_EXTENT
        val sourceHeight = halfHeight * TrackpadGridProjection.SOURCE_EXTENT
        var x = TrackpadGridProjection.firstLine(sourceWidth, spacing, phase.x)
        while (x <= sourceWidth) {
            appendTrackpadGridLine(x, halfWidth, halfHeight, cx, cy, vertical = true)
            x += spacing
        }
        var y = TrackpadGridProjection.firstLine(sourceHeight, spacing, phase.y)
        while (y <= sourceHeight) {
            appendTrackpadGridLine(y, halfHeight, halfWidth, cx, cy, vertical = false)
            y += spacing
        }
        canvas.drawPath(trackpadGridPath, trackpadGridPaint)
        canvas.restore()
        if (phase.animating) postInvalidateOnAnimation()
    }

    /** Smooth piecewise cubics using the projected positions and their tangents. */
    private fun appendTrackpadGridLine(
        fixed: Float, halfFixed: Float, halfVariable: Float, cx: Float, cy: Float, vertical: Boolean,
    ) {
        val normalized = fixed / halfFixed
        val extent = TrackpadGridProjection.SOURCE_EXTENT
        val step = 2f * extent / TrackpadGridProjection.CURVE_SEGMENTS
        var t = -extent
        var scale = TrackpadGridProjection.scale(normalized, t)
        var slope = TrackpadGridProjection.scaleSlope(t, scale)
        var a = fixed * scale
        var b = halfVariable * t * scale
        if (vertical) trackpadGridPath.moveTo(cx + a, cy + b)
        else trackpadGridPath.moveTo(cx + b, cy + a)
        // Cubic Hermite interpolation gives continuous tangents without a
        // dense per-frame mesh or allocations while the grid animates.
        val tangentStep = step / 3f
        repeat(TrackpadGridProjection.CURVE_SEGMENTS) {
            val a1 = a + fixed * slope * tangentStep
            val b1 = b + halfVariable * (scale + t * slope) * tangentStep
            t += step
            scale = TrackpadGridProjection.scale(normalized, t)
            slope = TrackpadGridProjection.scaleSlope(t, scale)
            a = fixed * scale
            b = halfVariable * t * scale
            val a2 = a - fixed * slope * tangentStep
            val b2 = b - halfVariable * (scale + t * slope) * tangentStep
            if (vertical) trackpadGridPath.cubicTo(cx + a1, cy + b1, cx + a2, cy + b2, cx + a, cy + b)
            else trackpadGridPath.cubicTo(cx + b1, cy + a1, cx + b2, cy + a2, cx + b, cy + a)
        }
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(theme.deck)
        deckShader?.let {
            paint.shader = it
            paint.color = Color.WHITE
            paint.style = Paint.Style.FILL
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
            paint.shader = null
        }
        if (isTrackpadActive) {
            paint.style = Paint.Style.FILL
            paint.color = theme.function
            val inset = 4 * density
            val radius = NativeUiTokens.trackpadOverlayCornerDp * density
            trackpadOverlay.set(inset, inset, width - inset, height - inset)
            canvas.drawRoundRect(trackpadOverlay, radius, radius, paint)
            val showGrid = events.showTrackpadGrid()
            val firstFrame = !diagnosticGridFrameSeen
            if (firstFrame) {
                diagnosticGridFrameSeen = true
                events.onTrackpadFirstGridFrame(true, showGrid)
            }
            if (showGrid) drawTrackpadGrid(canvas, radius)
            paint.color = theme.text
            paint.textAlign = Paint.Align.CENTER
            paint.typeface = Typeface.DEFAULT
            paint.textSize = 16 * density
            canvas.drawText(
                if (trackpad.selecting) context.getString(R.string.access_selecting_text) else context.getString(R.string.access_cursor_control),
                width / 2f,
                height / 2f - (paint.ascent() + paint.descent()) / 2,
                paint,
            )
            if (firstFrame) events.onTrackpadFirstGridFrame(false, showGrid)
            return
        }
        val focusedKey = if (virtualKeysDelegate.isInitialized()) virtualKeys.focusedKey else null
        val keyStyle = theme.appearance.keys
        val glow = theme.appearance.textGlow
        val glowColor = glow.shadowColor()
        val glowRadius = glow.radiusDp * density
        val labelGlow = glow.active(glow.keys)
        val hintGlow = glow.active(glow.hints)
        val borderWidth = density * keyStyle.borderDp
        for (visual in visualKeys) {
            val key = visual.key
            val pressed =
                symbolTarget == key || active.values.any { it.highlighted == key && !it.consumed }
            paint.color =
                when {
                    pressed -> theme.pressed
                    key.spec.code < 0 || key.spec.code == 10 -> theme.function
                    else -> theme.key
                }
            paint.style = Paint.Style.FILL
            val rect = visual.rect
            val corner = minOf(keyStyle.radiusDp * density, rect.width() / 2f, rect.height() / 2f)
                .coerceAtLeast(0f)
            canvas.drawRoundRect(rect, corner, corner, paint)
            if (!pressed && visual.shader != null) {
                paint.shader = visual.shader
                paint.color = Color.WHITE
                canvas.drawRoundRect(rect, corner, corner, paint)
                paint.shader = null
            }
            val shiftKey = key.spec.code == -1
            val shiftMode = if (shiftKey) events.shiftMode() else ShiftMode.OFF
            if (shiftKey && shiftMode == ShiftMode.LOCKED) {
                paint.color = ShiftIndicator.LOCKED_OVERLAY
                canvas.drawRoundRect(rect, corner, corner, paint)
            }
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = borderWidth
            paint.color = theme.border
            if (borderWidth > 0f) canvas.drawRoundRect(rect, corner, corner, paint)
            if (key === focusedKey) {
                paint.strokeWidth = density * 2
                paint.color = theme.accent
                canvas.drawRoundRect(rect, corner, corner, paint)
            }
            paint.style = Paint.Style.FILL
            paint.color = theme.text
            paint.textAlign = Paint.Align.CENTER
            if (shiftKey) {
                shiftIndicator.draw(canvas, rect, shiftMode, theme.text, density)
                continue
            }
            if (key.spec.code == -120) {
                globeIndicator.draw(canvas, rect, theme.text, sp(typography.keySp / 2f), density)
                continue
            }
            val text = if (events.capital()) visual.capitalText else visual.normalText
            paint.typeface = text.label.typeface
            paint.textSize = text.label.size
            if (labelGlow) paint.setShadowLayer(glowRadius, 0f, 0f, glowColor)
            canvas.drawText(text.label.value, rect.centerX(), text.label.baseline, paint)
            if (labelGlow) paint.clearShadowLayer()
            text.hint?.let { hint ->
                paint.typeface = hint.typeface
                paint.textSize = hint.size
                paint.textAlign = Paint.Align.RIGHT
                paint.alpha = 200
                if (hintGlow) paint.setShadowLayer(glowRadius, 0f, 0f, glowColor)
                canvas.drawText(hint.value, rect.right - 3 * density, hint.baseline, paint)
                if (hintGlow) paint.clearShadowLayer()
                paint.alpha = 255
            }
        }
        if (events.canRecognize() && !events.sensitiveField()) {
            val now = android.os.SystemClock.uptimeMillis()
            var needsFrame = false
            var staticExpiry = Long.MAX_VALUE
            // Index loop avoids allocating an iterator on every fading frame.
            var i = 0
            while (i < finishedTrails.size) {
                val trail = finishedTrails[i]
                val elapsed = now - trail.finishedAt
                val fade = TrailRenderPolicy.fade(elapsed, trail.settings.fadeMs, trail.reducedMotion)
                if (fade <= 0f) {
                    finishedTrails.removeAt(i)
                    continue
                }
                trailRenderer.draw(canvas, trail.path, trail.settings, fade)
                if (trail.settings.fadeMs > 0 && trail.settings.opacity > 0) {
                    if (trail.reducedMotion) staticExpiry = minOf(staticExpiry, trail.settings.fadeMs - elapsed)
                    else needsFrame = true
                }
                i++
            }
            for (pointer in active.values) {
                if (pointer.tracked && !pointer.consumed)
                    trailRenderer.draw(canvas, pointer.trail, pointer.trailSettings)
            }
            if (isAttachedToWindow) {
                if (needsFrame) postInvalidateOnAnimation()
                else if (staticExpiry != Long.MAX_VALUE) postInvalidateDelayed(staticExpiry.coerceAtLeast(1L))
            }
        } else if (finishedTrails.isNotEmpty()) finishedTrails.clear()
        if (trailPreviewEnabled && !events.sensitiveField()) {
            trailRenderer.draw(canvas, previewTrails[0], trailAppearance.firstTrail)
            trailRenderer.draw(canvas, previewTrails[1], trailAppearance.secondTrail)
        }
        active.values.firstOrNull { it.punctuationPreview }?.let { drawPunctuation(canvas, it) }
    }

    private fun drawPunctuation(canvas: Canvas, pointer: Pointer) {
        paint.typeface = Typeface.DEFAULT
        val radius = minOf(62 * density, width / 4f, height / 3f)
        val cell = radius * .32f
        val cx = pointer.x.coerceIn(radius + cell, width - radius - cell)
        val cy = pointer.y.coerceIn(radius + cell, height - cell)
        val labels = listOf(',', '\'', '?', '"', '!', '.')
        labels.forEachIndexed { i, value ->
            val angle = Math.PI + i * Math.PI / 4
            val x = if (i == 5) cx else cx + radius * kotlin.math.cos(angle).toFloat()
            val y = if (i == 5) cy else cy + radius * kotlin.math.sin(angle).toFloat()
            paint.style = Paint.Style.FILL
            paint.color = if (value == pointer.punctuation) theme.pressed else theme.function
            canvas.drawCircle(x, y, cell, paint)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = density
            paint.color = theme.border
            canvas.drawCircle(x, y, cell, paint)
            paint.style = Paint.Style.FILL
            paint.color = theme.text
            paint.textAlign = Paint.Align.CENTER
            paint.textSize = cell * 1.5f
            val glow = theme.appearance.textGlow
            val enabled = glow.active(glow.keys)
            if (enabled) paint.setShadowLayer(glow.radiusDp * density, 0f, 0f, glow.shadowColor())
            canvas.drawText(
                events.punctuationLabel(value).toString(),
                x,
                y - (paint.ascent() + paint.descent()) / 2,
                paint,
            )
            if (enabled) paint.clearShadowLayer()
        }
    }

    private fun begin(event: MotionEvent, index: Int) {
        if (isTrackpadActive) return
        val keyboard = display ?: return
        val id = event.getPointerId(index)
        val x = event.getX(index)
        val y = event.getY(index)
        val key = keyboard.hit(x, y)
        val modifier = key.spec.modifier
        val capital = events.capital()
        val tracked =
            !modifier &&
                events.canRecognize() &&
                key.spec.code >= 0 &&
                Character.isLetter(key.spec.code)
        val trailSettings = trailAppearance.trail(trailIndex++)
        val pointer =
            Pointer(key, x, y, capital, events.automaticCapital(), tracked, modifier, Path().apply { moveTo(x, y) },
                trailSettings, reducedTrailMotion())
        active[id] = pointer
        events.onFeedback(FeedbackEvent.KEY)
        if (tracked) alpha?.geometry?.let { session.begin(id, event.eventTime, x, y, it, capital) }
        if (modifier && key.spec.code == -1) {
            pointer.consumed = true
            events.onModifier(key.spec.code)
        }
        val hold = Runnable {
            if (active[id] !== pointer || active.size != 1) return@Runnable
            if (key.spec.code == 46 && events.punctuationGestureEnabled()) {
                // The field may override the hold (e.g. URL domain picker), while a
                // quick directional period gesture remains independent of word deletion.
                if (events.onLongPress(key, capital)) {
                    pointer.consumed = true
                    session.discard(id)
                } else pointer.punctuationPreview = true
                events.onFeedback(FeedbackEvent.HOLD)
            } else if (key.spec.code == -5 && events.editingGesturesEnabled()) {
                pointer.consumed = true
                events.onDeleteWord(false)
                events.onFeedback(FeedbackEvent.HOLD)
            } else if (key.spec.code == 32 && events.trackpadGestureEnabled()) {
                pointer.consumed = true
                session.discard(id)
                if (
                    trackpad.start(
                        id,
                        pointer.lastX,
                        pointer.lastY,
                        android.os.SystemClock.uptimeMillis(),
                    )
                ) {
                    diagnosticGridFrameSeen = false
                    active.clear()
                    taps.clear()
                    finishedTrails.clear()
                    session.reset()
                    events.onFeedback(FeedbackEvent.HOLD)
                }
            } else if (events.onLongPress(key, capital)) {
                events.onFeedback(FeedbackEvent.HOLD)
                pointer.consumed = true
                session.discard(id)
            }
            invalidate()
        }
        pointer.hold = hold
        postDelayed(hold, ViewConfiguration.getLongPressTimeout().toLong())
        if (active.size > 1)
            active.values.forEach {
                it.hold?.let { r -> removeCallbacks(r) }
                it.shortcutEligible = false
                it.punctuationPreview = false
            }
    }

    private fun samples(event: MotionEvent) {
        for (index in 0 until event.pointerCount) {
            val id = event.getPointerId(index)
            val pointer = active[id] ?: continue
            for (h in 0 until event.historySize) {
                sample(
                    id,
                    pointer,
                    event.getHistoricalX(index, h),
                    event.getHistoricalY(index, h),
                    event.getHistoricalEventTime(h),
                    false,
                )
            }
            sample(
                id,
                pointer,
                event.getX(index),
                event.getY(index),
                event.eventTime,
                event.historySize == 0,
            )
            if (pointer.tracked && !pointer.consumed)
                display?.let { pointer.highlighted = it.hit(event.getX(index), event.getY(index)) }
        }
    }

    private fun sample(
        id: Int,
        pointer: Pointer,
        x: Float,
        y: Float,
        time: Long,
        unbatched: Boolean,
    ) {
        if (hypot(x - pointer.x, y - pointer.y) > ViewConfiguration.get(context).scaledTouchSlop) {
            pointer.hold?.let { removeCallbacks(it) }
        }
        val previousX = pointer.lastX
        val previousY = pointer.lastY
        pointer.lastX = x
        pointer.lastY = y
        if (pointer.punctuationPreview) {
            pointer.punctuation =
                EditingGestures.punctuation(
                    x - pointer.x,
                    y - pointer.y,
                    pointer.key.geometry.width / 2f,
                )
        }
        if (pointer.tracked && !pointer.consumed) {
            val recognition = alpha?.geometry
            val shown = display
            val split =
                if (unbatched && recognition != null && shown != null)
                    session.splitDiscontinuity(
                        id,
                        x,
                        y,
                        time,
                        recognition,
                        events.capital(),
                        shown.keys.first().geometry.height * 2f,
                        capitalEnd = gestureEndCapital(events.capital(), events.automaticCapital()),
                    )
                else null
            if (split != null && shown != null) {
                val last = shown.geometry.hit(split.path.last())
                val key = shown.keys.first { it.geometry === last }
                taps.add(KeyTap(key, pointer.capital, split, pointer.automaticCapital))
                pointer.key = shown.hit(x, y)
                appendTrail(pointer, x, y, previousX, previousY, discontinuity = true)
            } else {
                session.sample(id, x, y, time)
                appendTrail(pointer, x, y, previousX, previousY, discontinuity = false)
            }
        }
    }

    /** Visual-only path pruning does not discard, decimate or reorder recognition samples. */
    private fun appendTrail(pointer: Pointer, x: Float, y: Float,
        previousX: Float, previousY: Float, discontinuity: Boolean) {
        if (pointer.trailSettings.style == TrailStyle.OFF) return
        if (TrailRenderPolicy.trimmed(pointer.trailPointCount)) {
            pointer.trail.reset()
            if (!discontinuity) pointer.trail.moveTo(previousX, previousY)
        }
        if (discontinuity) pointer.trail.moveTo(x, y) else pointer.trail.lineTo(x, y)
        pointer.trailPointCount = TrailRenderPolicy.appendCount(pointer.trailPointCount, discontinuity)
    }

    private fun end(event: MotionEvent, index: Int) {
        val id = event.getPointerId(index)
        val pointer = active.remove(id) ?: return
        pointer.hold?.let { removeCallbacks(it) }
        val x = event.getX(index)
        val y = event.getY(index)
        if (!pointer.consumed && pointer.shortcutEligible) {
            val dx = x - pointer.x
            val dy = y - pointer.y
            val unit = pointer.key.geometry.width / 2f
            when (pointer.key.spec.code) {
                -5 ->
                    if (events.editingGesturesEnabled() && EditingGestures.deletesWord(dx, dy, unit)) {
                        pointer.consumed = true
                        events.onDeleteWord(true)
                    } else if (events.resizeGestureEnabled() && KeyboardHeightPolicy.isResizeDrag(dx, dy, unit) && events.onResizeKeyboard(dy)) {
                        pointer.consumed = true
                    }
                46 -> if (events.punctuationGestureEnabled()) {
                    val value = EditingGestures.punctuation(dx, dy, unit)
                    if (pointer.punctuationPreview || value != '.') {
                        pointer.consumed = true
                        events.onPunctuation(value)
                    }
                }
            }
        }
        val trace =
            if (pointer.tracked && !pointer.consumed)
                session.end(id, x, y, event.eventTime, gestureEndCapital(events.capital(), events.automaticCapital()))
            else null
        if (!pointer.consumed && trace != null && trace.keys.size > 1 &&
            pointer.trailSettings.style != TrailStyle.OFF && !events.sensitiveField()) {
            if (finishedTrails.size >= TrailRenderPolicy.MAX_COMPLETED) finishedTrails.removeAt(0)
            finishedTrails.add(FinishedTrail(pointer.trail, pointer.trailSettings,
                android.os.SystemClock.uptimeMillis(), pointer.reducedMotion))
        }
        if (!pointer.consumed) {
            val tap = KeyTap(pointer.key, pointer.capital, trace, pointer.automaticCapital)
            // Deliver ordinary taps on their own release, not the last pointer's release.
            // A later swipe can still combine the already-composed trace with its other traces.
            if (
                active.isNotEmpty() &&
                    !pointer.modifier &&
                    (trace == null || session.canEmitTap(trace))
            ) {
                events.onBatch(TouchBatch(listOf(tap), emptyList(), false))
            } else taps.add(tap)
        }
        if (active.isEmpty()) {
            val traces = session.finishBatch()
            val batch = TouchBatch(taps.toList(), traces, MultiTouchSession.isGesture(traces))
            taps.clear()
            if (batch.taps.isNotEmpty() || batch.gesture) events.onBatch(batch)
        }
    }

    // MotionEvent.rawX/rawY refer to index zero on older Android. The shared translation
    // keeps coordinates stable when pointer indices reorder or the keyboard changes height.
    private fun rawX(event: MotionEvent, index: Int) = event.rawX - event.x + event.getX(index)
    private fun rawY(event: MotionEvent, index: Int) = event.rawY - event.y + event.getY(index)

    private fun symbolKey(event: MotionEvent, index: Int): PositionedKey? {
        val x = event.getX(index)
        val y = event.getY(index)
        val layout = display ?: return null
        return if (x >= 0 && x < builtWidth && y >= 0 && y < rowHeight * layout.rows)
            layout.hit(x, y) else null
    }

    private fun finishSymbolDrag(result: SymbolDrag.Result, swallow: Boolean) {
        symbolDrag = null
        symbolTarget = null
        swallowSymbolContacts = swallow
        when (result) {
            SymbolDrag.Result.KeepOpen -> events.onSymbolDragEnd(null, true)
            SymbolDrag.Result.Cancel -> events.onSymbolDragEnd(null, false)
            is SymbolDrag.Result.Commit -> events.onSymbolDragEnd(result.code, false)
        }
    }

    private fun handleSymbolDrag(event: MotionEvent): Boolean {
        val drag = symbolDrag ?: return false
        val ownerIndex = event.findPointerIndex(drag.pointerId)
        val action = event.actionMasked
        if (action == MotionEvent.ACTION_CANCEL || ownerIndex < 0 || action == MotionEvent.ACTION_DOWN) {
            finishSymbolDrag(SymbolDrag.Result.Cancel, true)
            invalidate()
            return true
        }
        val ownerKey = symbolKey(event, ownerIndex)
        when (action) {
            MotionEvent.ACTION_POINTER_DOWN -> {
                val index = event.actionIndex
                val id = event.getPointerId(index)
                val key = symbolKey(event, index)
                drag.secondaryDown(id, rawX(event, index), rawY(event, index), key?.spec?.code)
                symbolTarget = key?.takeIf { drag.secondaryHighlight(id, it.spec.code) }
            }
            MotionEvent.ACTION_MOVE -> {
                if (drag.ownerMove(rawX(event, ownerIndex), rawY(event, ownerIndex), ownerKey?.spec?.code)) {
                    symbolTarget = null
                    if (!events.onSymbolDragPage() && symbolDrag === drag)
                        finishSymbolDrag(SymbolDrag.Result.Cancel, true)
                } else {
                    symbolTarget = ownerKey?.takeIf { drag.ownerHighlight(it.spec.code) }
                    val secondary = drag.secondaryPointerId
                    if (secondary != null) {
                        val index = event.findPointerIndex(secondary)
                        if (index < 0) finishSymbolDrag(SymbolDrag.Result.Cancel, true)
                        else {
                            val key = symbolKey(event, index)
                            drag.secondaryMove(secondary, rawX(event, index), rawY(event, index), key?.spec?.code)
                            symbolTarget = key?.takeIf { drag.secondaryHighlight(secondary, it.spec.code) }
                        }
                    }
                }
            }
            MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_UP -> {
                val index = event.actionIndex
                val id = event.getPointerId(index)
                if (id == drag.pointerId) {
                    drag.ownerMove(rawX(event, ownerIndex), rawY(event, ownerIndex), ownerKey?.spec?.code,
                        allowPageSwitch = false)
                    val result = drag.result(ownerKey?.spec?.code,
                        event.eventTime - event.downTime >= ViewConfiguration.getLongPressTimeout())
                    finishSymbolDrag(result, event.pointerCount > 1)
                } else {
                    val key = symbolKey(event, index)
                    val result = drag.secondaryUp(id, rawX(event, index), rawY(event, index), key?.spec?.code)
                    symbolTarget = null
                    val keep = when (result) {
                        SymbolDrag.SecondaryResult.None -> true
                        SymbolDrag.SecondaryResult.TogglePage -> {
                            drag.secondaryChangedPage(rawX(event, ownerIndex), rawY(event, ownerIndex))
                            events.onSymbolDragPage()
                        }
                        is SymbolDrag.SecondaryResult.Commit -> events.onSymbolDragCommit(result.code)
                    }
                    if (!keep && symbolDrag === drag) finishSymbolDrag(SymbolDrag.Result.Cancel, true)
                }
            }
        }
        invalidate()
        return true
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            if (symbolDrag != null) resetTouches()
            swallowSymbolContacts = false
        } else if (swallowSymbolContacts) {
            // The next fresh DOWN, not a residual pointer-up, begins a new gesture.
            return true
        }
        if (handleSymbolDrag(event)) return true
        if (trackpad.handle(event)) return true
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                resetTouches()
                val x = event.x
                val y = event.y
                if (display?.hit(x, y)?.spec?.code == -2 && events.onSymbolDragStart()) {
                    symbolDrag =
                        SymbolDrag(
                            event.getPointerId(0),
                            event.rawX,
                            event.rawY,
                            ViewConfiguration.get(context).scaledTouchSlop,
                        )
                    events.onFeedback(FeedbackEvent.KEY)
                } else begin(event, event.actionIndex)
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                samples(event)
                begin(event, event.actionIndex)
            }
            MotionEvent.ACTION_MOVE -> samples(event)
            MotionEvent.ACTION_POINTER_UP,
            MotionEvent.ACTION_UP -> {
                samples(event)
                end(event, event.actionIndex)
            }
            MotionEvent.ACTION_CANCEL -> resetTouches()
        }
        invalidate()
        return true
    }

    fun resetTouches() {
        val abandonedSymbolDrag = symbolDrag != null
        symbolDrag = null
        symbolTarget = null
        if (abandonedSymbolDrag) swallowSymbolContacts = true
        trackpad.end()
        active.values.forEach { it.hold?.let { r -> removeCallbacks(r) } }
        active.clear()
        taps.clear()
        finishedTrails.clear()
        trailIndex = 0
        session.reset()
        if (abandonedSymbolDrag) events.onSymbolDragEnd(null, false)
    }

    override fun onDetachedFromWindow() {
        clearVirtualKeyFocus()
        resetTouches()
        super.onDetachedFromWindow()
    }
}
