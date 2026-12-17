package com.fuoconerow.shadowmusic.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.SweepGradient
import android.graphics.drawable.Drawable
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View
import com.fuoconerow.shadowmusic.R

/**
 * Pulsante play/pausa ad anello: una "cometa" lime gira lentamente attorno all'icona
 * mentre la musica suona e si ferma dov'è in pausa. Durante il caricamento gira più veloce.
 * Disegnato a mano: nessuna immagine, nessuna libreria.
 */
class PlayRingView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    private val lime = context.getColor(R.color.lime)
    private val stroke = 4 * resources.displayMetrics.density
    private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = stroke
        color = Color.argb(60, Color.red(lime), Color.green(lime), Color.blue(lime))
    }
    private val comet = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = stroke
        strokeCap = Paint.Cap.ROUND
    }
    private val oval = RectF()
    private val playIcon: Drawable = context.getDrawable(R.drawable.ic_play)!!.mutate().apply { setTint(lime) }
    private val pauseIcon: Drawable = context.getDrawable(R.drawable.ic_pause)!!.mutate().apply { setTint(lime) }

    private var playing = false
    private var loading = false
    private var angle = -90f
    private var lastFrame = 0L

    init {
        isClickable = true
        isFocusable = true
        // effetto al tocco tondo, senza riquadro
        val ripple = android.util.TypedValue()
        context.theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, ripple, true)
        setBackgroundResource(ripple.resourceId)
    }

    fun setState(playing: Boolean, loading: Boolean) {
        if (this.playing == playing && this.loading == loading) return
        this.playing = playing
        this.loading = loading
        lastFrame = 0L
        contentDescription = context.getString(if (playing) R.string.pause else R.string.play)
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        val r = minOf(w, h) / 2f - stroke
        oval.set(w / 2f - r, h / 2f - r, w / 2f + r, h / 2f + r)
        // coda trasparente che sfuma fino al lime pieno della "testa"
        comet.shader = SweepGradient(w / 2f, h / 2f, intArrayOf(Color.TRANSPARENT, lime), floatArrayOf(0.35f, 1f))
        val icon = (minOf(w, h) * 0.42f).toInt()
        val l = (w - icon) / 2
        val t = (h - icon) / 2
        playIcon.setBounds(l, t, l + icon, t + icon)
        pauseIcon.setBounds(l, t, l + icon, t + icon)
    }

    override fun onDraw(canvas: Canvas) {
        val spinning = playing || loading
        if (spinning) {
            val now = SystemClock.uptimeMillis()
            if (lastFrame != 0L) {
                // un giro ogni 6 s in riproduzione, ogni 1,2 s durante il caricamento
                val degPerMs = if (loading) 360f / 1200f else 360f / 6000f
                angle = (angle + (now - lastFrame) * degPerMs) % 360f
            }
            lastFrame = now
        }
        canvas.drawOval(oval, track)
        canvas.save()
        canvas.rotate(angle, width / 2f, height / 2f)
        canvas.drawArc(oval, 0f, 359f, false, comet)
        canvas.restore()
        (if (playing) pauseIcon else playIcon).draw(canvas)
        // anima solo se visibile e in movimento: da fermo non consuma nulla
        if (spinning && isShown) postInvalidateOnAnimation()
    }
}
