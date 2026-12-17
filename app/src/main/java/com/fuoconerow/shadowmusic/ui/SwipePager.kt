package com.fuoconerow.shadowmusic.ui

import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.OverScroller
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Pager orizzontale minimale: le pagine (figli) sono affiancate, si scorre col dito
 * e al rilascio si aggancia alla pagina più vicina (o a quella successiva con un "fling").
 * Sostituisce ViewPager senza dipendere da AndroidX.
 */
class SwipePager @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : ViewGroup(context, attrs) {

    /** Chiamato quando la pagina selezionata cambia (tap sulla barra o swipe). */
    var onPageSelected: ((Int) -> Unit)? = null

    var currentPage = 0
        private set

    private val scroller = OverScroller(context, DecelerateInterpolator(1.6f))
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private val flingVelocity = 400 * resources.displayMetrics.density
    private var velocityTracker: VelocityTracker? = null
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var dragging = false

    private val maxScroll get() = (childCount - 1).coerceAtLeast(0) * width

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = MeasureSpec.getSize(heightMeasureSpec)
        val cw = MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY)
        val ch = MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY)
        for (i in 0 until childCount) getChildAt(i).measure(cw, ch)
        setMeasuredDimension(w, h)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val w = r - l
        val h = b - t
        for (i in 0 until childCount) getChildAt(i).layout(i * w, 0, (i + 1) * w, h)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        scroller.forceFinished(true)
        scrollTo(currentPage * w, 0)
    }

    /** Porta alla pagina [page]; con [animate] scorre, altrimenti salta. */
    fun setPage(page: Int, animate: Boolean = true) {
        val p = page.coerceIn(0, (childCount - 1).coerceAtLeast(0))
        if (width == 0 || !animate) {
            scroller.forceFinished(true)
            scrollTo(p * width, 0)
            select(p)
        } else {
            snapTo(p)
        }
    }

    private fun select(p: Int) {
        if (p != currentPage) {
            currentPage = p
            onPageSelected?.invoke(p)
        }
    }

    private fun snapTo(page: Int) {
        val p = page.coerceIn(0, (childCount - 1).coerceAtLeast(0))
        val dx = p * width - scrollX
        val duration = (200 + 150 * abs(dx).toFloat() / width.coerceAtLeast(1)).toInt().coerceAtMost(450)
        scroller.startScroll(scrollX, 0, dx, 0, duration)
        postInvalidateOnAnimation()
        select(p)
    }

    override fun computeScroll() {
        if (scroller.computeScrollOffset()) {
            scrollTo(scroller.currX, 0)
            postInvalidateOnAnimation()
        }
    }

    private fun track(ev: MotionEvent) {
        val vt = velocityTracker ?: VelocityTracker.obtain().also { velocityTracker = it }
        vt.addMovement(ev)
    }

    private fun releaseTracker() {
        velocityTracker?.recycle()
        velocityTracker = null
    }

    /**
     * Il trascinamento diventa nostro solo se è chiaramente orizzontale e se sotto il dito
     * non c'è una lista orizzontale (es. la fila degli artisti) che può ancora scorrere.
     */
    private fun startDragIfHorizontal(ev: MotionEvent): Boolean {
        val dx = abs(ev.x - downX)
        val dy = abs(ev.y - downY)
        if (dx > touchSlop && dx > dy * 1.5f) {
            val direction = if (ev.x < downX) 1 else -1
            val page = getChildAt(currentPage)
            if (page != null && childCanScroll(page, direction, downX + scrollX - page.left, downY - page.top)) {
                return false
            }
            dragging = true
            lastX = ev.x
            parent?.requestDisallowInterceptTouchEvent(true)
            // chiude la tastiera/focus del campo ricerca mentre si scorre
            findFocus()?.clearFocus()
        }
        return dragging
    }

    /** true se [v] o un suo figlio sotto il punto (x, y) può scorrere in orizzontale. */
    private fun childCanScroll(v: View, direction: Int, x: Float, y: Float): Boolean {
        if (v.visibility != View.VISIBLE) return false
        if (v.canScrollHorizontally(direction)) return true
        if (v is ViewGroup) {
            for (i in v.childCount - 1 downTo 0) {
                val c = v.getChildAt(i)
                val cx = x + v.scrollX - c.left
                val cy = y + v.scrollY - c.top
                if (cx >= 0 && cy >= 0 && cx < c.width && cy < c.height && childCanScroll(c, direction, cx, cy)) {
                    return true
                }
            }
        }
        return false
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        track(ev)
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.x; downY = ev.y; lastX = ev.x
                // se stava ancora animando, il tocco "afferra" la pagina
                dragging = !scroller.isFinished
                if (dragging) scroller.abortAnimation()
            }
            MotionEvent.ACTION_MOVE -> if (!dragging) startDragIfHorizontal(ev)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                dragging = false
                releaseTracker()
            }
        }
        return dragging
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        track(ev)
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.x; downY = ev.y; lastX = ev.x
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (!dragging && !startDragIfHorizontal(ev)) return true
                val dx = lastX - ev.x
                lastX = ev.x
                scrollTo((scrollX + dx).roundToInt().coerceIn(0, maxScroll), 0)
            }
            MotionEvent.ACTION_UP -> {
                if (dragging) {
                    val vt = velocityTracker
                    vt?.computeCurrentVelocity(1000)
                    val vx = vt?.xVelocity ?: 0f
                    val base = scrollX / width.coerceAtLeast(1)
                    val target = when {
                        vx < -flingVelocity -> base + 1
                        vx > flingVelocity -> base
                        else -> (scrollX.toFloat() / width.coerceAtLeast(1)).roundToInt()
                    }
                    snapTo(target)
                } else {
                    performClick()
                }
                dragging = false
                releaseTracker()
            }
            MotionEvent.ACTION_CANCEL -> {
                if (dragging) snapTo((scrollX.toFloat() / width.coerceAtLeast(1)).roundToInt())
                dragging = false
                releaseTracker()
            }
        }
        return true
    }

    override fun performClick(): Boolean = super.performClick()

    /** Ritorna la pagina all'indice [index] (comodo per trovare le view dentro). */
    fun page(index: Int): View = getChildAt(index)
}
