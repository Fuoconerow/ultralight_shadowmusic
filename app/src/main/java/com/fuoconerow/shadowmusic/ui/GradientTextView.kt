package com.fuoconerow.shadowmusic.ui

import android.content.Context
import android.graphics.LinearGradient
import android.graphics.Rect
import android.graphics.Shader
import android.util.AttributeSet
import android.widget.TextView
import com.fuoconerow.shadowmusic.R

/** Testo con sfumatura lime verticale: più chiaro in alto, più scuro in basso. */
class GradientTextView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : TextView(context, attrs) {

    private val top = context.getColor(R.color.lime_light)
    private val bottom = context.getColor(R.color.lime_dark)
    private val bounds = Rect()
    private var shaderFor = Int.MIN_VALUE

    override fun onLayout(changed: Boolean, left: Int, t: Int, right: Int, b: Int) {
        super.onLayout(changed, left, t, right, b)
        // La sfumatura va dalla cima delle maiuscole alla linea di base,
        // così copre esattamente le lettere e non lo spazio vuoto della riga.
        val baseline = baseline
        if (baseline == shaderFor) return
        shaderFor = baseline
        paint.getTextBounds("H", 0, 1, bounds)
        paint.shader = LinearGradient(
            0f, (baseline + bounds.top).toFloat(), 0f, baseline.toFloat(),
            top, bottom, Shader.TileMode.CLAMP,
        )
    }
}
