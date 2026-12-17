package com.fuoconerow.shadowmusic.ui

import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.ViewConfiguration
import android.widget.LinearLayout
import kotlin.math.abs

/**
 * LinearLayout che riconosce gli swipe verticali ovunque parta il dito (anche sopra
 * pulsanti o immagini): il gesto viene "rubato" ai figli solo quando è chiaramente verticale.
 * I tocchi normali (click) continuano a funzionare come prima.
 */
class VerticalSwipeLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : LinearLayout(context, attrs) {

    var onSwipeUp: (() -> Unit)? = null
    var onSwipeDown: (() -> Unit)? = null
    /**
     * Facoltativo: se il gesto in quella direzione (+1 giù, -1 su) può essere preso.
     * Es. la coda chiude con uno swipe giù solo quando la lista è già in cima.
     */
    var canSwipe: ((Int) -> Boolean)? = null

    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private val distance = 60 * resources.displayMetrics.density
    private val flingVelocity = 800 * resources.displayMetrics.density
    private var downX = 0f
    private var downY = 0f
    private var dragging = false
    private var velocity: VelocityTracker? = null

    private fun track(ev: MotionEvent) {
        (velocity ?: VelocityTracker.obtain().also { velocity = it }).addMovement(ev)
    }

    private fun isVertical(ev: MotionEvent): Boolean {
        val dx = abs(ev.rawX - downX)
        val dy = abs(ev.rawY - downY)
        if (dy <= slop || dy <= dx * 1.5f) return false
        // prende solo le direzioni che gestisce, il resto resta ai figli (es. scorrere la lista)
        val dir = if (ev.rawY > downY) 1 else -1
        val handled = if (dir > 0) onSwipeDown != null else onSwipeUp != null
        return handled && canSwipe?.invoke(dir) != false
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        track(ev)
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.rawX
                downY = ev.rawY
                dragging = false
            }
            MotionEvent.ACTION_MOVE -> if (!dragging && isVertical(ev)) {
                dragging = true
                parent?.requestDisallowInterceptTouchEvent(true)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> finish(ev)
        }
        return dragging
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        track(ev)
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.rawX
                downY = ev.rawY
                dragging = false
            }
            MotionEvent.ACTION_MOVE -> if (!dragging && isVertical(ev)) {
                dragging = true
                parent?.requestDisallowInterceptTouchEvent(true)
                // annulla lo stato "premuto" (ripple/click) del contenitore
                super.onTouchEvent(MotionEvent.obtain(ev).apply { action = MotionEvent.ACTION_CANCEL })
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (dragging) {
                finish(ev)
                return true
            }
        }
        if (!dragging) super.onTouchEvent(ev)
        if (ev.actionMasked == MotionEvent.ACTION_UP || ev.actionMasked == MotionEvent.ACTION_CANCEL) finish(null)
        return true
    }

    private fun finish(ev: MotionEvent?) {
        if (dragging && ev != null && ev.actionMasked == MotionEvent.ACTION_UP) {
            velocity?.computeCurrentVelocity(1000)
            val vy = velocity?.yVelocity ?: 0f
            val dy = ev.rawY - downY
            when {
                dy < -distance || vy < -flingVelocity -> onSwipeUp?.invoke()
                dy > distance || vy > flingVelocity -> onSwipeDown?.invoke()
            }
        }
        dragging = false
        velocity?.recycle()
        velocity = null
    }
}
