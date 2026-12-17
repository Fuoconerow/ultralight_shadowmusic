package com.fuoconerow.shadowmusic.ui

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.ViewGroup
import android.view.Window
import android.widget.LinearLayout
import android.widget.TextView
import com.fuoconerow.shadowmusic.R

/** Riquadro di scelta nello stile dell'app: titolo, sottotitolo e una voce per opzione. */
object Choice {
    fun show(context: Context, title: String, subtitle: String?, options: List<Pair<String, () -> Unit>>) {
        val dp = context.resources.displayMetrics.density
        fun px(v: Int) = (v * dp).toInt()
        val dialog = Dialog(context)
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_popup)
            setPadding(px(20), px(20), px(20), px(12))
        }
        box.addView(TextView(context).apply {
            text = title
            setTextColor(context.getColor(R.color.text))
            textSize = 18f
            setTypeface(typeface, Typeface.BOLD)
        })
        subtitle?.let {
            box.addView(TextView(context).apply {
                text = it
                setTextColor(context.getColor(R.color.text_dim))
                textSize = 13f
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, px(4), 0, px(6))
            })
        }
        val ripple = context.obtainStyledAttributes(intArrayOf(android.R.attr.selectableItemBackground)).let {
            it.getResourceId(0, 0).also { _ -> it.recycle() }
        }
        (options + (context.getString(R.string.cancel) to {})).forEach { (label, action) ->
            box.addView(TextView(context).apply {
                text = label
                setTextColor(context.getColor(R.color.text))
                textSize = 15f
                gravity = Gravity.CENTER_VERTICAL
                minHeight = px(48)
                setPadding(px(4), 0, px(4), 0)
                setBackgroundResource(ripple)
                setOnClickListener {
                    dialog.dismiss()
                    action()
                }
            })
        }
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.setContentView(box)
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(px(300), ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        dialog.show()
    }
}
