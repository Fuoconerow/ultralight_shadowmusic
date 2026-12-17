package com.fuoconerow.shadowmusic.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.drawable.Drawable
import com.fuoconerow.shadowmusic.R

/**
 * Sfondo della Home: bagliore lime in alto a destra con un fascio di luce in diagonale,
 * un alone tenue sulla destra e, in basso, un'onda lime luminosa e la sua foschia.
 *
 * Le parti sfumate sono preparate una volta sola (a ogni cambio di dimensione) in
 * un'immagine a 1/4 della risoluzione, poi ingrandita con filtro: costa poca memoria
 * e la sfocatura viene gratis. La linea dell'onda è disegnata nitida a piena risoluzione.
 */
class HomeBackdrop(context: Context) : Drawable() {

    private val bg = context.getColor(R.color.bg)
    private val lime = context.getColor(R.color.lime)
    private val dp = context.resources.displayMetrics.density

    private var soft: Bitmap? = null
    private val softPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
    private val wave = Path()
    private val glowLine = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val coreLine = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }

    private fun lime(alpha: Int) = Color.argb(alpha, Color.red(lime), Color.green(lime), Color.blue(lime))

    /** Onda: x in frazioni di larghezza, y in dp sopra il fondo della pagina. */
    private fun buildWave(p: Path, w: Float, bottom: Float, s: Float, liftDp: Float = 0f) {
        fun y(fromBottomDp: Float) = bottom - (fromBottomDp + liftDp) * dp * s
        p.reset()
        p.moveTo(-0.02f * w, y(36f))
        p.cubicTo(0.12f * w, y(41f), 0.22f * w, y(50f), 0.36f * w, y(50f))
        p.cubicTo(0.48f * w, y(50f), 0.55f * w, y(38f), 0.66f * w, y(38f))
        p.cubicTo(0.80f * w, y(38f), 0.90f * w, y(62f), 1.02f * w, y(80f))
    }

    override fun onBoundsChange(bounds: Rect) {
        val w = bounds.width()
        val h = bounds.height()
        soft = null
        if (w <= 0 || h <= 0) return
        // Le schermate della stessa dimensione condividono la stessa immagine.
        val cached = shared
        soft = if (cached != null && cached.first == w && cached.second == h) cached.third
        else renderSoft(w, h).also { shared = Triple(w, h, it) }

        buildWave(wave, w.toFloat(), h.toFloat(), 1f)
        val wf = w.toFloat()
        glowLine.strokeWidth = 7 * dp
        glowLine.shader = LinearGradient(0f, 0f, wf, 0f,
            intArrayOf(lime(0x04), lime(0x16), lime(0x0E), lime(0x1A)),
            floatArrayOf(0f, 0.3f, 0.6f, 1f), Shader.TileMode.CLAMP)
        coreLine.strokeWidth = 1.5f * dp
        coreLine.shader = LinearGradient(0f, 0f, wf, 0f,
            intArrayOf(lime(0x08), lime(0x34), lime(0x20), lime(0x3C)),
            floatArrayOf(0f, 0.3f, 0.6f, 1f), Shader.TileMode.CLAMP)
    }

    /** Bagliori, fascio e foschia, a 1/4 della risoluzione. */
    private fun renderSoft(fullW: Int, fullH: Int): Bitmap {
        val s = 0.25f
        val w = (fullW * s).toInt().coerceAtLeast(1)
        val h = (fullH * s).toInt().coerceAtLeast(1)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val wf = w.toFloat()
        val hf = h.toFloat()
        val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)

        // 1. Bagliore principale in alto a destra.
        p.shader = RadialGradient(0.82f * wf, -0.04f * hf, 1.05f * wf,
            intArrayOf(lime(0x5A), lime(0x24), lime(0x08), 0),
            floatArrayOf(0f, 0.45f, 0.75f, 1f), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, wf, hf, p)

        // 2. Alone tenue sulla destra, all'altezza dei Fast Picks.
        p.shader = RadialGradient(1.0f * wf, 0.30f * hf, 0.55f * wf,
            intArrayOf(lime(0x22), lime(0x0A), 0),
            floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, wf, hf, p)

        // 3. Fascio di luce in diagonale dall'angolo in alto a destra.
        p.shader = LinearGradient(0.95f * wf, 0f, 0.25f * wf, 0.42f * hf,
            lime(0x30), 0, Shader.TileMode.CLAMP)
        p.maskFilter = BlurMaskFilter(14 * dp * s, BlurMaskFilter.Blur.NORMAL)
        val beam = Path().apply {
            moveTo(0.78f * wf, 0f)
            lineTo(0.98f * wf, 0f)
            lineTo(0.42f * wf, 0.44f * hf)
            lineTo(0.30f * wf, 0.40f * hf)
            close()
        }
        c.drawPath(beam, p)

        // 4. Foschia sopra la linea: sale piano dal buio fino all'onda.
        val wavePath = Path()
        buildWave(wavePath, wf, hf, s)
        val waveTop = hf - 80 * dp * s
        val above = Path(wavePath).apply {
            lineTo(1.02f * wf, waveTop - 150 * dp * s)
            lineTo(-0.02f * wf, waveTop - 150 * dp * s)
            close()
        }
        p.maskFilter = BlurMaskFilter(12 * dp * s, BlurMaskFilter.Blur.NORMAL)
        p.shader = LinearGradient(0f, waveTop - 150 * dp * s, 0f, hf - 40 * dp * s,
            intArrayOf(0, lime(0x10), lime(0x26)),
            floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
        c.drawPath(above, p)

        // 5. Sotto la linea si illumina e sfuma verso il fondo.
        val below = Path(wavePath).apply {
            lineTo(1.02f * wf, hf)
            lineTo(-0.02f * wf, hf)
            close()
        }
        p.shader = LinearGradient(0f, waveTop, 0f, hf,
            intArrayOf(lime(0x18), lime(0x08), lime(0x03)),
            floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
        c.drawPath(below, p)

        // 6. Alone largo attorno alla curva, più forte a destra dove l'onda sale.
        p.style = Paint.Style.STROKE
        p.maskFilter = BlurMaskFilter(18 * dp * s, BlurMaskFilter.Blur.NORMAL)
        p.shader = LinearGradient(0f, 0f, wf, 0f,
            intArrayOf(lime(0x0C), lime(0x22), lime(0x16), lime(0x28)),
            floatArrayOf(0f, 0.3f, 0.6f, 1f), Shader.TileMode.CLAMP)
        p.strokeWidth = 30 * dp * s
        c.drawPath(wavePath, p)

        return bmp
    }

    override fun draw(canvas: Canvas) {
        val b = bounds
        canvas.drawColor(bg)
        soft?.let { canvas.drawBitmap(it, null, b, softPaint) }
        canvas.save()
        canvas.translate(b.left.toFloat(), b.top.toFloat())
        canvas.drawPath(wave, glowLine)
        canvas.drawPath(wave, coreLine)
        canvas.restore()
    }

    private companion object {
        /** Ultima immagine sfumata preparata: larghezza, altezza, immagine. */
        var shared: Triple<Int, Int, Bitmap>? = null
    }

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(colorFilter: ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.OPAQUE
}
