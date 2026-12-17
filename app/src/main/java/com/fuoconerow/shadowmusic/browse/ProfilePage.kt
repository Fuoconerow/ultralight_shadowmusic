package com.fuoconerow.shadowmusic.browse

import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.fuoconerow.shadowmusic.R
import com.fuoconerow.shadowmusic.library.Stats
import com.fuoconerow.shadowmusic.net.Images
import com.fuoconerow.shadowmusic.net.Song
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Riempie la pagina Profilo: tempo di ascolto, brano più ascoltato (settimana, mese, anno),
 * e qualche curiosità. Tutto calcolato sul telefono.
 */
class ProfilePage(
    private val root: View,
    private val onSongClick: (Song) -> Unit,
) {
    private val context = root.context
    private val inflater = LayoutInflater.from(context)
    private val list: LinearLayout = root.findViewById(R.id.profile_list)
    private val dp = context.resources.displayMetrics.density
    private val lime = context.getColor(R.color.lime)
    private val dim = context.getColor(R.color.text_dim)
    private val locale = Locale.ITALIAN

    init {
        val since = SimpleDateFormat("d MMMM yyyy", locale).format(Date(Stats.startDay * 86_400_000L))
        root.findViewById<TextView>(R.id.profile_since).text = context.getString(R.string.profile_since, since)

        // Tempo di ascolto: tre riquadri
        section(R.string.profile_time, R.drawable.ic_history)
        val perDay = Stats.totalMs / Stats.days
        list.addView(LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(px(16), 0, px(16), 0)
            addView(tile(duration(Stats.totalMs), R.string.profile_total), weighted())
            addView(tile(duration(perDay), R.string.profile_per_day), weighted(px(8)))
            addView(tile(duration(perDay * 7), R.string.profile_per_week), weighted(px(8)))
        })

        // Brano più ascoltato
        section(R.string.profile_top, R.drawable.ic_star)
        listOf(7 to R.string.profile_week, 30 to R.string.profile_month, 365 to R.string.profile_year).forEach { (days, label) ->
            topSong(label, Stats.topSong(days))
        }
        list.addView(note(context.getString(R.string.profile_rule)))

        // Curiosità
        section(R.string.profile_fun, R.drawable.ic_bolt)
        fact(R.string.profile_today, duration(Stats.todayMs))
        fact(R.string.profile_full, Stats.fullPlays.toString())
        fact(R.string.profile_different, Stats.differentSongs.toString())
        fact(R.string.profile_artist, Stats.topArtist(30)?.first ?: context.getString(R.string.profile_dash))
        fact(R.string.profile_moment, Stats.favoriteMoment?.let { listOf("Notte", "Mattina", "Pomeriggio", "Sera")[it] }
            ?: context.getString(R.string.profile_dash))
        fact(R.string.profile_weekday, Stats.favoriteWeekday?.let {
            listOf("Lunedì", "Martedì", "Mercoledì", "Giovedì", "Venerdì", "Sabato", "Domenica")[it]
        } ?: context.getString(R.string.profile_dash))
        fact(R.string.profile_best_day, Stats.bestDay?.let { (day, ms) ->
            SimpleDateFormat("d MMM", locale).format(Date(day * 86_400_000L)) + " · " + duration(ms)
        } ?: context.getString(R.string.profile_dash))
    }

    private fun section(title: Int, icon: Int) {
        list.addView((inflater.inflate(R.layout.home_section_title, list, false) as TextView).apply {
            setText(title)
            setCompoundDrawablesRelativeWithIntrinsicBounds(icon, 0, 0, 0)
        })
    }

    /** Riquadro: valore grande lime e, sotto, la descrizione. */
    private fun tile(value: String, label: Int) = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        setBackgroundResource(R.drawable.bg_card)
        setPadding(px(8), px(14), px(8), px(12))
        addView(TextView(context).apply {
            text = value
            setTextColor(lime)
            textSize = 19f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            gravity = Gravity.CENTER
            maxLines = 1
        })
        addView(TextView(context).apply {
            setText(label)
            setTextColor(dim)
            textSize = 12f
            gravity = Gravity.CENTER
        })
    }

    /** "Ultima settimana" e sotto il brano (copertina, titolo, artista • ascolti); tocco = lo riproduce. */
    private fun topSong(label: Int, top: Pair<Song, Int>?) {
        list.addView(TextView(context).apply {
            setText(label)
            setTextColor(lime)
            textSize = 13f
            setPadding(px(20), px(8), px(20), 0)
        })
        if (top == null) {
            list.addView(note(context.getString(R.string.profile_none)).apply { setPadding(px(20), px(2), px(20), px(6)) })
            return
        }
        val (song, n) = top
        list.addView(inflater.inflate(R.layout.item_song, list, false).apply {
            findViewById<View>(R.id.thumb).clipToOutline = true
            findViewById<TextView>(R.id.title).text = song.title
            findViewById<TextView>(R.id.subtitle).text =
                if (n == 1) context.getString(R.string.profile_play_one, song.artists)
                else context.getString(R.string.profile_plays, song.artists, n)
            Images.load(findViewById(R.id.thumb), song.thumb)
            setOnClickListener { onSongClick(song) }
        })
    }

    /** Riga "curiosità": nome a sinistra, valore lime a destra. */
    private fun fact(label: Int, value: String) {
        list.addView(LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(px(20), px(9), px(20), px(9))
            addView(TextView(context).apply {
                setText(label)
                setTextColor(context.getColor(R.color.text))
                textSize = 15f
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(TextView(context).apply {
                text = value
                setTextColor(lime)
                textSize = 15f
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                maxWidth = px(200)
            })
        })
    }

    private fun note(text: String) = TextView(context).apply {
        this.text = text
        setTextColor(dim)
        textSize = 13f
        setLineSpacing(0f, 1.15f)
        setPadding(px(20), px(8), px(20), px(4))
    }

    /** "12 h 34 min", "42 min", "meno di 1 min". */
    private fun duration(ms: Long): String {
        val min = ms / 60_000
        return when {
            min < 1 -> if (ms > 0) "< 1 min" else "0 min"
            min < 60 -> "$min min"
            else -> "${min / 60} h ${min % 60} min"
        }
    }

    private fun weighted(start: Int = 0) =
        LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = start }

    private fun px(v: Int) = (v * dp).toInt()
}
