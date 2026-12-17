package com.fuoconerow.shadowmusic.ui

import android.view.View
import android.view.animation.DecelerateInterpolator

/**
 * Passaggio fra schermate sopra lo sfondo fisso: la nuova entra da destra e
 * spinge fuori a sinistra quella di prima; tornando indietro succede il contrario.
 */
object Slide {
    private const val DURATION = 260L
    private val ease = DecelerateInterpolator(1.6f)

    /** [incoming] entra da destra, [outgoing] esce a sinistra. */
    fun forward(outgoing: View, incoming: View) {
        val w = (incoming.width.takeIf { it > 0 } ?: outgoing.width).toFloat()
        incoming.translationX = w
        incoming.animate().translationX(0f).setDuration(DURATION).setInterpolator(ease).withEndAction(null).start()
        outgoing.animate().translationX(-w).setDuration(DURATION).setInterpolator(ease)
            .withEndAction { outgoing.visibility = View.INVISIBLE }.start()
    }

    /** [leaving] esce a destra, [returning] rientra da sinistra; poi [then]. */
    fun back(leaving: View, returning: View, then: () -> Unit) {
        val w = leaving.width.toFloat()
        returning.visibility = View.VISIBLE
        returning.translationX = -w
        returning.animate().translationX(0f).setDuration(DURATION).setInterpolator(ease).withEndAction(null).start()
        leaving.animate().translationX(w).setDuration(DURATION).setInterpolator(ease)
            .withEndAction(then).start()
    }

    /** Rimette subito [v] al suo posto, senza animazione. */
    fun reset(v: View) {
        v.animate().cancel()
        v.translationX = 0f
        v.visibility = View.VISIBLE
    }
}
