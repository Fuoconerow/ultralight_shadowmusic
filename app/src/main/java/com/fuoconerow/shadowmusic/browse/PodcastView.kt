package com.fuoconerow.shadowmusic.browse

import android.content.res.ColorStateList
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.AbsListView
import android.widget.BaseAdapter
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ProgressBar
import android.widget.TextView
import com.fuoconerow.shadowmusic.R
import com.fuoconerow.shadowmusic.library.Shows
import com.fuoconerow.shadowmusic.net.Images
import com.fuoconerow.shadowmusic.net.Net
import com.fuoconerow.shadowmusic.net.PodcastPage
import com.fuoconerow.shadowmusic.net.Song
import com.fuoconerow.shadowmusic.net.YtMusic
import com.fuoconerow.shadowmusic.playback.Playback

/**
 * Riempie la pagina di un podcast (layout playlist_view): copertina, titolo, autore e numero
 * di episodi, "Segui", l'ordine degli episodi, la descrizione e gli episodi con quanto è già
 * stato ascoltato.
 *
 * Ordine (scelto podcast per podcast):
 * - "Dal primo episodio" (predefinito): si caricano tutti, in ordine cronologico (in alto il
 *   primo, in fondo l'ultimo uscito), e la pagina scorre da sola fino al prossimo da ascoltare
 *   (quello lasciato a metà, o quello dopo l'ultimo finito).
 * - "Ultimi usciti": come su YouTube; arrivati in fondo si caricano gli altri.
 */
class PodcastView(
    private val root: View,
    page: PodcastPage,
    private val onPlay: () -> Unit,
    private val audiobook: Boolean = false,
    private val onRemove: (() -> Unit)? = null,
) {
    private val context = root.context
    private val inflater = LayoutInflater.from(context)
    private val podcast = page.podcast
    /** Come li dà YouTube: dal più recente. */
    private val newestFirst = ArrayList(page.episodes)
    private var next = page.next
    private var loading = false
    /** Sempre dal primo episodio (in alto) all'ultimo uscito (in fondo): niente scelta. */
    private val fromFirst = true
    /** Quelli mostrati, nell'ordine scelto. */
    private var shown: List<Song> = newestFirst
    /** Il prossimo da ascoltare (solo "dal primo episodio"). */
    private var nextToListen: String? = null
    private val lime = context.getColor(R.color.lime)
    private val textColor = context.getColor(R.color.text)
    private val dim = context.getColor(R.color.text_dim)
    private val dp = context.resources.displayMetrics.density
    private val count: TextView = root.findViewById(R.id.pl_count)
    private val list: ListView = root.findViewById(R.id.pl_list)

    private val adapter = object : BaseAdapter() {
        override fun getCount() = shown.size
        override fun getItem(position: Int) = shown[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val v = convertView ?: inflater.inflate(R.layout.item_episode, parent, false).also {
                it.findViewById<View>(R.id.thumb).clipToOutline = true
            }
            val e = shown[position]
            // titolo lime solo per gli episodi già ascoltati
            v.findViewById<TextView>(R.id.title).apply {
                text = e.title
                setTextColor(if (Shows.isFinished(e.videoId)) lime else textColor)
            }
            v.findViewById<View>(R.id.done).visibility = View.GONE
            // "5 ott 2026 • Ep. 8 • 1 h 9 min" e, per il prossimo da ascoltare, " (Prossimo episodio)" in lime
            val info = listOfNotNull(withYear(e.album), episodeNumber(e.title)?.let { "Ep. $it" }, e.duration).joinToString(" • ")
            v.findViewById<TextView>(R.id.subtitle).text = if (e.videoId == nextToListen) {
                android.text.SpannableStringBuilder(info).apply {
                    val start = length
                    if (audiobook && isNotEmpty()) append(" · ")
                    append(context.getString(if (audiobook) R.string.audiobooks_next else R.string.podcast_next_label))
                    setSpan(android.text.style.ForegroundColorSpan(lime), start, length, 0)
                }
            } else info
            // pallino a destra: vuoto = da ascoltare, pieno lime = ascoltato; tocco = cambia
            val done = Shows.isFinished(e.videoId)
            v.findViewById<ImageView>(R.id.listen_toggle).apply {
                setImageResource(if (done) R.drawable.ic_check_circle else R.drawable.ic_circle_outline)
                imageTintList = ColorStateList.valueOf(if (done) lime else dim)
                isFocusable = false
                setOnClickListener {
                    if (Shows.isFinished(e.videoId)) Shows.markUnplayed(e.videoId) else Shows.markFinished(listOf(e.videoId))
                }
            }
            Images.load(v.findViewById(R.id.thumb), e.thumb)
            v.findViewById<ProgressBar>(R.id.listened).apply {
                // la barretta solo per quelli a metà: per quelli finiti basta il bollino
                val f = Shows.fraction(e.videoId, durationMs(e.duration))
                visibility = if (f != null && f > 0f && !Shows.isFinished(e.videoId)) View.VISIBLE else View.GONE
                progress = ((f ?: 0f) * 1000).toInt()
            }
            return v
        }
    }

    init {
        root.findViewById<TextView>(R.id.pl_title).apply {
            maxLines = 2
            text = podcast.title
        }
        root.findViewById<ImageView>(R.id.pl_cover).apply {
            visibility = if (!audiobook || podcast.thumb != null) View.VISIBLE else View.GONE
            clipToOutline = true
            Images.load(this, podcast.thumb)
        }
        root.findViewById<View>(R.id.pl_empty).visibility = if (newestFirst.isEmpty()) View.VISIBLE else View.GONE
        root.findViewById<TextView>(R.id.pl_empty).setText(R.string.playlist_empty)
        buttons()

        // descrizione in testa all'elenco: 3 righe, tocco = tutta
        page.description?.let { d ->
            list.addHeaderView(TextView(context).apply {
                text = d
                setTextColor(dim)
                textSize = 13f
                maxLines = 3
                ellipsize = android.text.TextUtils.TruncateAt.END
                setLineSpacing(0f, 1.12f)
                setPadding(px(20), px(5), px(20), px(10))
                setOnClickListener { maxLines = if (maxLines == 3) Int.MAX_VALUE else 3 }
            }, null, true)
        }
        list.adapter = adapter
        list.setOnItemClickListener { _, _, position, _ ->
            val i = position - list.headerViewsCount
            if (i in shown.indices) {
                // dall'episodio scelto, poi i successivi nell'ordine mostrato (ognuno riparte da dove era)
                Playback.playList(shown.toList(), i, source = podcast.title)
                onPlay()
            }
        }
        // tenendo premuto: segna come ascoltato (solo questo, o anche i precedenti) o da ascoltare
        list.setOnItemLongClickListener { _, _, position, _ ->
            shown.getOrNull(position - list.headerViewsCount)?.let(::markDialog)
            true
        }
        list.setOnScrollListener(object : AbsListView.OnScrollListener {
            override fun onScrollStateChanged(view: AbsListView?, scrollState: Int) {}
            override fun onScroll(view: AbsListView?, first: Int, visible: Int, total: Int) {
                if (!fromFirst && total > 0 && first + visible >= total - 3) loadMore()
            }
        })
        Playback.addListener {
            if (root.parent != null) {
                if (audiobook) refreshMarks() else adapter.notifyDataSetChanged()
            }
        }
        // segnato ascoltato (qui, dal player o da altrove): pallini e prossimo episodio subito aggiornati
        Shows.addListener { if (root.parent != null) refreshMarks() }
        // pagina aperta: l'eventuale notifica di nuovo episodio non serve più
        if (Shows.isFollowed(podcast.browseId)) Shows.markSeen(podcast.browseId, newestFirst.firstOrNull()?.videoId)
        applyOrder(scroll = true)
    }

    /**
     * Riquadro per segnare un episodio. Se prima di lui (per data di uscita) ce ne sono di non
     * ascoltati, chiede se segnare solo questo o anche tutti i precedenti.
     */
    private fun markDialog(e: Song) {
        val dialog = android.app.Dialog(context)
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_popup)
            setPadding(px(20), px(20), px(20), px(12))
        }
        fun option(text: String, action: () -> Unit) = box.addView(TextView(context).apply {
            this.text = text
            setTextColor(textColor)
            textSize = 15f
            gravity = Gravity.CENTER_VERTICAL
            minHeight = px(48)
            setPadding(px(4), 0, px(4), 0)
            setBackgroundResource(ripple())
            setOnClickListener {
                dialog.dismiss()
                action()
            }
        })
        val finished = Shows.isFinished(e.videoId)
        box.addView(TextView(context).apply {
            setText(if (finished) R.string.mark_unplayed_title else R.string.mark_title)
            setTextColor(textColor)
            textSize = 18f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        })
        box.addView(TextView(context).apply {
            text = e.title
            setTextColor(dim)
            textSize = 13f
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(0, px(4), 0, px(10))
        })
        if (finished) {
            option(context.getString(R.string.mark_unplayed)) { Shows.markUnplayed(e.videoId); refreshMarks() }
        } else {
            // i precedenti per data di uscita: quelli dopo di lui nell'ordine di YouTube (dal più recente)
            val i = newestFirst.indexOfFirst { it.videoId == e.videoId }
            val previous = newestFirst.drop(i + 1).filter { !Shows.isFinished(it.videoId) }
            if (previous.isEmpty()) {
                option(context.getString(R.string.mark_one)) { Shows.markFinished(listOf(e.videoId)); refreshMarks() }
            } else {
                option(context.getString(R.string.mark_only)) { Shows.markFinished(listOf(e.videoId)); refreshMarks() }
                option(context.getString(R.string.mark_with_previous, previous.size)) {
                    Shows.markFinished(previous.map { it.videoId } + e.videoId)
                    refreshMarks()
                }
            }
        }
        option(context.getString(R.string.cancel)) {}
        dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
        dialog.setContentView(box)
        dialog.window?.apply {
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
            setLayout(px(300), ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        dialog.show()
    }

    /** Dopo aver segnato: bollini e "prossimo" aggiornati, senza spostare l'elenco. */
    private fun refreshMarks() {
        if (fromFirst) nextToListen = nextToListen()
        if (audiobook && shown.any { Shows.isStarted(it.videoId) }) {
            root.findViewById<TextView>(R.id.pl_shuffle).setText(R.string.audiobooks_listen)
        }
        adapter.notifyDataSetChanged()
    }

    private fun ripple(): Int {
        val a = context.obtainStyledAttributes(intArrayOf(android.R.attr.selectableItemBackground))
        return a.getResourceId(0, 0).also { a.recycle() }
    }

    /** "Segui" e l'ordine degli episodi, al posto di "Riproduzione casuale". */
    private fun buttons() {
        val actions = root.findViewById<LinearLayout>(R.id.pl_actions)
        actions.visibility = View.VISIBLE
        val follow = root.findViewById<TextView>(R.id.pl_shuffle)
        if (audiobook) {
            follow.setText(if (newestFirst.any { Shows.isStarted(it.videoId) }) R.string.audiobooks_listen else R.string.audiobooks_start)
            follow.setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_play, 0, 0, 0)
            follow.setOnClickListener {
                val index = shown.indexOfFirst { it.videoId == nextToListen() }.coerceAtLeast(0)
                Playback.playList(shown, index, source = podcast.title)
                onPlay()
            }
            onRemove?.let { remove ->
                root.findViewById<TextView>(R.id.pl_remove_audiobook).apply {
                    visibility = View.VISIBLE
                    setOnClickListener {
                        android.app.AlertDialog.Builder(context)
                            .setMessage(R.string.audiobooks_remove_confirm)
                            .setNegativeButton(android.R.string.cancel, null)
                            .setPositiveButton(R.string.audiobooks_remove) { _, _ -> remove() }
                            .show()
                    }
                }
            }
            return
        }
        fun renderFollow() {
            val on = Shows.isFollowed(podcast.browseId)
            follow.setText(if (on) R.string.podcast_following else R.string.podcast_follow)
            follow.setCompoundDrawablesRelativeWithIntrinsicBounds(if (on) R.drawable.ic_favorite else R.drawable.ic_favorite_border, 0, 0, 0)
        }
        renderFollow()
        follow.setOnClickListener {
            Shows.toggleFollow(podcast)
            Shows.markSeen(podcast.browseId, newestFirst.firstOrNull()?.videoId)
            renderFollow()
        }
    }

    /** Mostra gli episodi nell'ordine scelto; "dal primo" li carica tutti e si apre sul prossimo. */
    private fun applyOrder(scroll: Boolean) {
        if (fromFirst && next != null) {
            loadAll { applyOrder(scroll) }
            return
        }
        shown = if (fromFirst && !audiobook) newestFirst.reversed() else newestFirst
        nextToListen = if (fromFirst) nextToListen() else null
        updateCount()
        adapter.notifyDataSetChanged()
        // in cima l'ultimo ascoltato, subito sotto il prossimo
        if (scroll) scrollTo((shown.indexOfFirst { it.videoId == nextToListen } - 1).coerceAtLeast(0))
    }

    /**
     * Porta l'episodio [i] in cima, appena l'elenco è misurato e disegnato (prima non avrebbe
     * effetto). Con uno spazio vuoto in fondo, anche uno degli ultimi episodi può salire in cima.
     */
    private fun scrollTo(i: Int) {
        val vto = list.viewTreeObserver
        vto.addOnGlobalLayoutListener(object : android.view.ViewTreeObserver.OnGlobalLayoutListener {
            override fun onGlobalLayout() {
                if (list.height == 0 || list.childCount == 0) return
                list.viewTreeObserver.removeOnGlobalLayoutListener(this)
                list.clipToPadding = false
                list.setPadding(0, 0, 0, if (fromFirst) (list.height - px(88)).coerceAtLeast(0) else 0)
                list.setSelectionFromTop(i + list.headerViewsCount, 0)
                // ancora una volta a pagina finita (l'animazione d'ingresso la ridisegna)
                list.postDelayed({ list.setSelectionFromTop(i + list.headerViewsCount, 0) }, 350)
            }
        })
        list.requestLayout()
    }

    /**
     * In ordine cronologico: quello lasciato a metà dopo l'ultimo ascoltato, o il successivo
     * all'ultimo finito; se non se n'è ascoltato nessuno, il primo.
     */
    private fun nextToListen(): String? {
        if (audiobook) {
            val last = Shows.lastAudiobookChapter(podcast.browseId)
            val index = shown.indexOfFirst { it.videoId == last }
            if (index >= 0) {
                if (!Shows.isFinished(shown[index].videoId)) return last
                shown.getOrNull(index + 1)?.let { return it.videoId }
            }
        }
        return (shown.firstOrNull { !Shows.isFinished(it.videoId) } ?: shown.lastOrNull())?.videoId
    }


    private fun updateCount() {
        val n = context.getString(if (audiobook) R.string.audiobooks_chapters else R.string.podcast_episodes, newestFirst.size) + if (next != null) "+" else ""
        count.text = listOf(podcast.author, n).filter { it.isNotBlank() }.joinToString(" • ")
    }

    /** "Ultimi usciti": arrivati in fondo, la pagina successiva. */
    private fun loadMore(done: (() -> Unit)? = null) {
        val token = next ?: return
        if (loading) return
        loading = true
        Net.io.execute {
            val r = runCatching { YtMusic.moreEpisodes(podcast, token) }.getOrNull()
            Net.main.post {
                loading = false
                if (r == null) {
                    done?.let { next = null; it() } // rete assente: si mostra quello che c'è
                    return@post
                }
                val seen = newestFirst.mapTo(HashSet()) { it.videoId }
                newestFirst.addAll(r.first.filter { seen.add(it.videoId) })
                next = r.second
                updateCount()
                if (done == null) adapter.notifyDataSetChanged() else done()
            }
        }
    }

    /** "Dal primo episodio": tutte le pagine, una dopo l'altra, poi [then]. */
    private fun loadAll(then: () -> Unit) {
        count.text = context.getString(R.string.podcast_loading_all, newestFirst.size)
        loadMore { if (next != null) loadAll(then) else then() }
    }

    /** "5 ott" -> "5 ott 2026": YouTube omette l'anno per gli episodi dell'anno in corso. */
    private fun withYear(date: String?): String? {
        if (date.isNullOrBlank()) return null
        if (Regex("""\b\d{4}\b""").containsMatchIn(date)) return date
        // solo date come "5 ott" (non "3 giorni fa")
        if (!Regex("""^\d{1,2}\s+\p{L}+\.?$""").matches(date.trim())) return date
        return "$date ${java.util.Calendar.getInstance().get(java.util.Calendar.YEAR)}"
    }

    /** Numero dell'episodio dal titolo, se c'è: "EP1", "Ep.174", "Episodio 12", "Puntata 5", "#12". */
    private fun episodeNumber(title: String): Int? {
        val m = EPISODE_NUMBER.find(title) ?: return null
        return (m.groups[1] ?: m.groups[2])?.value?.toIntOrNull()
    }

    private companion object {
        val EPISODE_NUMBER = Regex(
            """(?i)\b(?:ep(?:isodio|isode)?|puntata|n)\s*\.?\s*#?\s*(\d{1,4})\b|#(\d{1,4})\b""",
        )
    }

    /** "1 h 8 min", "17 min", "45 s" -> millisecondi (per la barretta dell'ascoltato). */
    private fun durationMs(text: String?): Long {
        if (text == null) return 0
        var ms = 0L
        Regex("""(\d+)\s*(h|min|s)""").findAll(text).forEach { m ->
            val n = m.groupValues[1].toLong()
            ms += when (m.groupValues[2]) { "h" -> n * 3_600_000; "min" -> n * 60_000; else -> n * 1_000 }
        }
        return ms
    }

    private fun px(v: Int) = (v * dp).toInt()
}
