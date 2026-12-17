package com.fuoconerow.shadowmusic.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Shader
import android.util.AttributeSet
import android.widget.ImageView

/**
 * Immagine che nella metà bassa sfuma fino a diventare trasparente: sotto si vede lo
 * sfondo dell'app, senza stacchi. Disegnata in un livello hardware, quindi la maschera
 * si ricalcola solo quando cambia l'immagine, non a ogni scorrimento.
 */
class FadeImageView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : ImageView(context, attrs) {

    private val mask = Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) }

    init {
        setLayerType(LAYER_TYPE_HARDWARE, null)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        mask.shader = LinearGradient(0f, h * 0.45f, 0f, h.toFloat(),
            intArrayOf(Color.BLACK, Color.argb(0x80, 0, 0, 0), Color.TRANSPARENT),
            floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), mask)
    }
}
