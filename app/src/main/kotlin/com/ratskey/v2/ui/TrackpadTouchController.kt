package com.ratskey.v2.ui

import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import com.ratskey.v2.ime.FeedbackEvent

/** Handles only the trackpad surface. It never dispatches normal key or word-recognition events. */
internal class TrackpadTouchController(
    private val view: View,
    private val events: GestureKeyboardView.Events,
) {
    private val density = view.resources.displayMetrics.density
    private val config = ViewConfiguration.get(view.context)
    private val contacts =
        TrackpadContacts(
            config.scaledTouchSlop.toFloat(),
            config.scaledDoubleTapSlop.toFloat(),
            ViewConfiguration.getDoubleTapTimeout().toLong(),
        )
    val active
        get() = contacts.active

    val selecting
        get() = contacts.selecting

    private val gridMotion = TrackpadGridMotion()

    fun gridPhase(reducedMotion: Boolean) = gridMotion.sample(SystemClock.uptimeMillis(), reducedMotion)

    private var edgeX = 0
    private var edgeY = 0
    private val expire = Runnable { if (contacts.inGrace) end() }
    private val edgeTick =
        object : Runnable {
            override fun run() {
                if (!active || contacts.controllingContact == null || (edgeX == 0 && edgeY == 0))
                    return
                if (events.onTrackpadEdge(edgeX, edgeY)) {
                    gridMotion.start(edgeX, edgeY, SystemClock.uptimeMillis())
                    view.invalidate()
                    events.onFeedback(FeedbackEvent.CURSOR)
                    view.postDelayed(this, 55L)
                } else {
                    // No accepted movement (editor boundary or disconnected host).
                    // Stop both repeats and animation; a new motion can re-arm it.
                    stopEdge()
                    view.invalidate()
                }
            }
        }

    fun start(id: Int, x: Float, y: Float, time: Long): Boolean {
        if (!events.onTrackpadStart()) return false
        gridMotion.reset()
        contacts.start(id, x, y, time)
        return true
    }

    fun handle(event: MotionEvent): Boolean {
        if (!active) return false
        val action = event.actionMasked
        if (action == MotionEvent.ACTION_CANCEL) {
            end()
            return true
        }
        val index = event.actionIndex
        val id = event.getPointerId(index)
        if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_POINTER_DOWN) {
            if (contacts.expired(event.eventTime)) {
                end()
                return false
            }
            view.removeCallbacks(expire)
            stopEdge()
            if (contacts.down(id, event.getX(index), event.getY(index), event.eventTime)) {
                events.onTrackpadSelect(true)
                events.onFeedback(FeedbackEvent.HOLD)
            }
        } else {
            for (i in 0 until event.pointerCount) {
                val pointer = event.getPointerId(i)
                for (h in 0 until event.historySize) move(
                    pointer,
                    event.getHistoricalX(i, h),
                    event.getHistoricalY(i, h),
                )
                move(pointer, event.getX(i), event.getY(i))
            }
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_POINTER_UP) {
                stopEdge()
                if (contacts.up(id, event.eventTime)) events.onTrackpadSelect(false)
                if (contacts.inGrace) view.postDelayed(expire, TrackpadContacts.GRACE_MS)
            }
        }
        view.invalidate()
        return true
    }

    private fun move(id: Int, x: Float, y: Float) {
        val delta = contacts.move(id, x, y) ?: return
        if (events.onTrackpadMove(delta.x, delta.y)) events.onFeedback(FeedbackEvent.CURSOR)
        val nextX = TrackpadEdgePolicy.horizontal(x, view.width, density)
        val nextY = TrackpadEdgePolicy.vertical(y, view.height, density)
        if (nextX != edgeX || nextY != edgeY) {
            stopEdge()
            edgeX = nextX
            edgeY = nextY
            if (edgeX != 0 || edgeY != 0) view.postDelayed(edgeTick, 220L)
        }
    }

    private fun stopEdge() {
        view.removeCallbacks(edgeTick)
        gridMotion.stop()
        edgeX = 0
        edgeY = 0
    }

    fun end() {
        if (!active) return
        view.removeCallbacks(expire)
        stopEdge()
        if (selecting) events.onTrackpadSelect(false)
        contacts.reset()
        events.onTrackpadEnd()
        view.invalidate()
    }
}
