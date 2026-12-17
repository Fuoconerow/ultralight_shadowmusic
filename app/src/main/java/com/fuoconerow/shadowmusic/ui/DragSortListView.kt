package com.fuoconerow.shadowmusic.ui

import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import android.widget.ListView

/**
 * ListView con riordino a trascinamento: si afferra una riga dalla maniglia a destra
 * (ultimi 56dp) e la si sposta su o giù. Vicino ai bordi la lista scorre da sola.
 * La riga trascinata si sposta "dal vivo": a ogni riga superata viene chiamato [onMove].
 */
class DragSortListView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : ListView(context, attrs) {

    /** Sposta l'elemento da [from] a [to] nei dati (poi l'adapter va aggiornato). */
    var onMove: ((from: Int, to: Int) -> Unit)? = null

    /** Posizione della riga in trascinamento, -1 se nessuna (per evidenziarla). */
    var draggingPosition = -1
        private set

    private val density = resources.displayMetrics.density
    private val handleWidth = 56 * density
    private val edge = 72 * density
    private var lastY = 0f

    /** Scorrimento automatico mentre il dito è vicino al bordo alto o basso. */
    private val autoScroll = object : Runnable {
        override fun run() {
            if (draggingPosition < 0) return
            val step = when {
                lastY < edge -> -((edge - lastY) / edge * 24 * density).toInt().coerceAtLeast(2)
                lastY > height - edge -> ((lastY - (height - edge)) / edge * 24 * density).toInt().coerceAtLeast(2)
                else -> 0
            }
            if (step != 0 && canScrollList(if (step > 0) 1 else -1)) {
                scrollListBy(step)
                moveTo(lastY)
            }
            postOnAnimation(this)
        }
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_DOWN && ev.x >= width - handleWidth) {
            val pos = pointToPosition(ev.x.toInt(), ev.y.toInt())
            if (pos != INVALID_POSITION) {
                draggingPosition = pos
                lastY = ev.y
                // da qui il gesto è nostro: niente scorrimento della lista né swipe dei contenitori
                parent?.requestDisallowInterceptTouchEvent(true)
                invalidateViews()
                postOnAnimation(autoScroll)
                return true
            }
        }
        return super.onInterceptTouchEvent(ev)
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        if (draggingPosition < 0) return super.onTouchEvent(ev)
        when (ev.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                lastY = ev.y
                moveTo(ev.y)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                draggingPosition = -1
                removeCallbacks(autoScroll)
                invalidateViews()
            }
        }
        return true
    }

    /** Se il dito è sopra un'altra riga, ci sposta l'elemento trascinato. */
    private fun moveTo(y: Float) {
        val clampedY = y.coerceIn(1f, height - 1f).toInt()
        val target = pointToPosition(width / 2, clampedY)
        if (target == INVALID_POSITION || target == draggingPosition) return
        onMove?.invoke(draggingPosition, target)
        draggingPosition = target
    }
}
