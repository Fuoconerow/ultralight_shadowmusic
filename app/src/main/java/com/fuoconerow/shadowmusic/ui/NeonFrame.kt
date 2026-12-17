package com.fuoconerow.shadowmusic.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.widget.FrameLayout
import com.fuoconerow.shadowmusic.R

/**
 * Cornice "neon" lime attorno alla copertina: alone sfumato + bordo.
 * L'alone è disegnato FUORI dai bordi della vista (i contenitori hanno clipChildren=false),
 * così non occupa spazio nel layout e la copertina può restare grande.
 * Viene preparato una volta sola in un'immagine quando cambia la dimensione.
 */
class NeonFrame @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : FrameLayout(context, attrs) {

    private val density = resources.displayMetrics.density
    private val glowSize = 30 * density
    private val radius = 14 * density
    private val lime = context.getColor(R.color.lime)
    private val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.5f * density
        color = lime
    }
    private val inner = RectF()
    private var glow: Bitmap? = null

    init {
        setWillNotDraw(false)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        val half = border.strokeWidth / 2
        inner.set(half, half, w - half, h - half)
        glow?.recycle()
        glow = null
        if (w <= 0 || h <= 0) return
        val g = glowSize.toInt()
        val bmp = Bitmap.createBitmap(w + 2 * g, h + 2 * g, Bitmap.Config.ARGB_8888)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(230, Color.red(lime), Color.green(lime), Color.blue(lime))
            maskFilter = BlurMaskFilter(glowSize * 0.55f, BlurMaskFilter.Blur.NORMAL)
        }
        Canvas(bmp).drawRoundRect(RectF(g.toFloat(), g.toFloat(), (g + w).toFloat(), (g + h).toFloat()), radius, radius, paint)
        glow = bmp
    }

    override fun onDraw(canvas: Canvas) {
        glow?.let { canvas.drawBitmap(it, -glowSize, -glowSize, null) }
        super.onDraw(canvas)
    }

    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        canvas.drawRoundRect(inner, radius, radius, border)
    }
}
