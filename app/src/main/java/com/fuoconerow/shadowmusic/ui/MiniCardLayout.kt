package com.fuoconerow.shadowmusic.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.LinearLayout
import com.fuoconerow.shadowmusic.R

/**
 * "Card" del mini player: scura, angoli arrotondati, bordo lime sottile e fisso.
 * In alto, dentro la card, scorre la barretta di avanzamento del brano.
 */
class MiniCardLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : LinearLayout(context, attrs) {

    private val density = resources.displayMetrics.density
    private val radius = 16 * density
    private val lime = context.getColor(R.color.lime)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#0F1211") }
    private val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1 * density
        color = Color.argb(70, Color.red(lime), Color.green(lime), Color.blue(lime))
    }
    private val rect = RectF()

    init {
        setWillNotDraw(false)
        // i figli (es. la barra di avanzamento) restano dentro gli angoli arrotondati
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) =
                outline.setRoundRect(0, 0, view.width, view.height, radius)
        }
        clipToOutline = true
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        val inset = border.strokeWidth / 2
        rect.set(inset, inset, w - inset, h - inset)
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawRoundRect(rect, radius, radius, fill)
        super.onDraw(canvas)
    }

    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        canvas.drawRoundRect(rect, radius, radius, border)
    }
}
