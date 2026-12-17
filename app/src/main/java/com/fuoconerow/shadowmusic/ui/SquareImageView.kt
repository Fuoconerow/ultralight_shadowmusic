package com.fuoconerow.shadowmusic.ui

import android.content.Context
import android.util.AttributeSet
import android.widget.ImageView

/** Immagine quadrata: l'altezza segue la larghezza (copertina del player). */
class SquareImageView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : ImageView(context, attrs) {
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec, widthMeasureSpec)
    }
}
