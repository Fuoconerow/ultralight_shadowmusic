package com.fuoconerow.shadowmusic.ui

import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.Space

/** Griglia minima fatta di righe orizzontali: celle tutte uguali, [cols] per riga. */
object Grid {
    /** Aggiunge a [grid] le righe; l'ultima è completata con spazi vuoti. */
    fun fill(grid: LinearLayout, count: Int, cols: Int, cell: (Int, ViewGroup) -> View) {
        var row: LinearLayout? = null
        for (i in 0 until count) {
            if (i % cols == 0) {
                row = LinearLayout(grid.context).apply { orientation = LinearLayout.HORIZONTAL }
                grid.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            }
            val r = row!!
            r.addView(cell(i, r), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        val rest = count % cols
        if (rest != 0) repeat(cols - rest) { row?.addView(Space(grid.context), LinearLayout.LayoutParams(0, 0, 1f)) }
    }
}
