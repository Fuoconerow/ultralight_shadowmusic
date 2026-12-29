package com.fuoconerow.shadowmusic.library

import android.content.Intent
import android.content.res.ColorStateList
import android.text.Editable
import android.text.TextWatcher
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.fuoconerow.shadowmusic.R
import com.fuoconerow.shadowmusic.net.Images
import com.fuoconerow.shadowmusic.net.Net
import com.fuoconerow.shadowmusic.net.Podcast
import com.fuoconerow.shadowmusic.net.PodcastPage
import com.fuoconerow.shadowmusic.net.RadioBrowser
import com.fuoconerow.shadowmusic.net.Song
import com.fuoconerow.shadowmusic.net.YtMusic
import com.fuoconerow.shadowmusic.playback.Playback
import com.fuoconerow.shadowmusic.ui.Grid

/**
 * Scheda di radio, podcast e audiolibri con elenco per ciascuna fonte.
 * - Radio: le tue preferite, poi le più ascoltate in Italia (radio-browser.info, ~60 alla volta).
 * - Podcast: quelli che segui, poi i popolari; un podcast apre la sua pagina di episodi.
 * Le liste iniziali si scaricano solo la prima volta che la scheda viene aperta.
 */
class ShowsScreen(
    private val root: View,
    /** Dopo aver avviato una radio. */
    private val onPlay: () -> Unit,
    /** Tocco su un podcast: apre la sua pagina. */
    private val onPodcastClick: (String) -> Unit,
    onPickAudiobook: (Intent) -> Unit,
    onOpenAudiobook: ((() -> Unit)?, () -> PodcastPage) -> Unit,
) {
    private val context = root.context
    private val inflater = LayoutInflater.from(context)
    private val list: LinearLayout = root.findViewById(R.id.show_list)
    private val scroll: ScrollView = root.findViewById(R.id.show_scroll)
    private val progress: View = root.findViewById(R.id.show_progress)
    private val search: EditText = root.findViewById(R.id.show_search)
    private val clear: View = root.findViewById(R.id.show_clear)
    private val tabRadio: View = root.findViewById(R.id.tab_radio)
    private val tabPodcast: View = root.findViewById(R.id.tab_podcast)
    private val tabAudiobooks: View = root.findViewById(R.id.tab_audiobooks)
    private val searchBar: View = root.findViewById(R.id.show_search_bar)
    private val audiobooks = AudiobooksScreen(list, onPickAudiobook, onOpenAudiobook, ::render)
    private val lime = context.getColor(R.color.lime)
    private val textColor = context.getColor(R.color.text)
    private val dim = context.getColor(R.color.text_dim)

    private enum class Mode { RADIO, PODCAST, AUDIOBOOKS }

    private var mode = Mode.RADIO
    private val podcastMode get() = mode == Mode.PODCAST
    private var topStations: List<Song>? = null
    private var popular: List<Podcast>? = Shows.popular.takeIf {
        it.isNotEmpty() && System.currentTimeMillis() - Shows.popularAt < WEEK && Shows.popularKey == POPULAR.hashCode()
    }
    /** Risultati della ricerca in corso (null = nessuna ricerca). */
    private var radioResults: List<Song>? = null
    private var podcastResults: List<Podcast>? = null
    private var generation = 0
    private val retry: () -> Unit = { loadIfNeeded() }
    /** Ricerche recenti, separate per radio e podcast (con la x per eliminarle). */
    private val suggestionsList: android.widget.ListView = root.findViewById(R.id.show_suggestions)
    private val pick: (String) -> Unit = { q ->
        search.setText(q)
        search.setSelection(q.length)
        submit(q)
    }
    private val radioHistory = com.fuoconerow.shadowmusic.home.Suggestions(context, suggestionsList, key = "radio_history", remote = false, onPick = pick)
    private val podcastHistory = com.fuoconerow.shadowmusic.home.Suggestions(context, suggestionsList, key = "podcast_history", remote = false, onPick = pick)
    private val history get() = if (podcastMode) podcastHistory else radioHistory

    init {
        tabRadio.setOnClickListener { setMode(Mode.RADIO) }
        tabPodcast.setOnClickListener { setMode(Mode.PODCAST) }
        tabAudiobooks.setOnClickListener { setMode(Mode.AUDIOBOOKS) }
        search.setOnEditorActionListener { _, actionId, event ->
            val enter = event?.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN
            if (actionId == EditorInfo.IME_ACTION_SEARCH || enter) {
                submit(search.text.toString())
                true
            } else false
        }
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                clear.visibility = if (s.isNullOrEmpty()) View.GONE else View.VISIBLE
                if (search.hasFocus()) history.update(s?.toString().orEmpty())
                // campo svuotato: si torna all'elenco iniziale
                if (s.isNullOrEmpty() && (radioResults != null || podcastResults != null)) {
                    radioResults = null
                    podcastResults = null
                    generation++
                    render()
                }
            }
        })
        clear.setOnClickListener { search.setText("") }
        // il pannello delle ricerche recenti è visibile solo mentre si scrive
        search.setOnFocusChangeListener { _, hasFocus ->
            if (hasFocus) {
                history.attach()
                history.update(search.text.toString())
                suggestionsList.visibility = View.VISIBLE
            } else {
                suggestionsList.visibility = View.GONE
            }
        }
        Shows.addListener { render() }
        setMode(Mode.RADIO)
    }

    /** La scheda è diventata visibile: alla prima volta scarica le liste iniziali. */
    fun onShown() = loadIfNeeded()

    fun importAudiobook(data: Intent) {
        setMode(Mode.AUDIOBOOKS)
        audiobooks.addFiles(data)
    }

    private fun setMode(selected: Mode) {
        mode = selected
        generation++
        showLoading(false)
        searchBar.visibility = if (mode == Mode.AUDIOBOOKS) View.GONE else View.VISIBLE
        if (mode == Mode.AUDIOBOOKS && search.hasFocus()) {
            context.getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(search.windowToken, 0)
            search.clearFocus()
        }
        listOf(
            tabRadio to R.id.show_tab_radio_label,
            tabPodcast to R.id.show_tab_podcast_label,
            tabAudiobooks to R.id.show_tab_audiobooks_label,
        ).forEachIndexed { index, (tab, labelId) ->
            val on = index == mode.ordinal
            tab.isSelected = on
            tab.setBackgroundResource(if (on) R.drawable.bg_tab_on else R.drawable.bg_tab_off)
            tab.findViewById<TextView>(labelId).apply {
                setTextColor(if (on) textColor else dim)
                compoundDrawableTintList = ColorStateList.valueOf(if (on) lime else dim)
            }
        }
        search.setHint(if (podcastMode) R.string.podcast_hint else R.string.radio_hint)
        search.setText("")
        radioResults = null
        podcastResults = null
        render()
        loadIfNeeded()
        scroll.scrollTo(0, 0)
    }

    private fun loadIfNeeded() {
        if (mode == Mode.RADIO && topStations == null) {
            showLoading(true)
            Net.io.execute {
                val r = runCatching { RadioBrowser.top() }.getOrNull()
                Net.main.post {
                    showLoading(false)
                    if (r == null) Net.onOnline(retry) else {
                        Net.offOnline(retry)
                        topStations = r
                    }
                    render()
                }
            }
        }
        if (podcastMode && popular == null) {
            showLoading(true)
            Net.io.execute {
                val r = loadPopular()
                Net.main.post {
                    showLoading(false)
                    if (r.isEmpty()) Net.onOnline(retry) else {
                        Net.offOnline(retry)
                        popular = r
                        Shows.setPopular(r, POPULAR.hashCode())
                    }
                    render()
                }
            }
        }
    }

    /**
     * Podcast italiani noti (la ricerca generica "podcast" dà soprattutto podcast stranieri o per
     * imparare l'italiano): il primo risultato per ciascun nome, 4 ricerche alla volta.
     * La lista si salva sul telefono e si rinnova dopo una settimana.
     */
    private fun loadPopular(): List<Podcast> {
        val pool = java.util.concurrent.Executors.newFixedThreadPool(4)
        val futures = POPULAR.map { q -> pool.submit<Podcast?> { runCatching { YtMusic.searchPodcasts(q).firstOrNull() }.getOrNull() } }
        val out = futures.mapNotNull { runCatching { it.get() }.getOrNull() }.distinctBy { it.browseId }
        pool.shutdown()
        return out
    }

    private fun submit(raw: String) {
        val q = raw.trim()
        if (q.isEmpty()) return
        history.remember(q)
        context.getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(search.windowToken, 0)
        search.clearFocus()
        val gen = ++generation
        val podcast = podcastMode
        showLoading(true)
        Net.io.execute {
            val stations = if (!podcast) runCatching { RadioBrowser.search(q) }.getOrDefault(emptyList()) else null
            val podcasts = if (podcast) {
                // prima i podcast dei feed RSS (tutti gli episodi), poi quelli di YouTube
                val rss = runCatching { com.fuoconerow.shadowmusic.net.PodcastRss.search(q) }.getOrDefault(emptyList())
                val yt = runCatching { YtMusic.searchPodcasts(q) }.getOrDefault(emptyList())
                val seen = rss.mapTo(HashSet()) { com.fuoconerow.shadowmusic.home.Match.norm(it.title) }
                rss + yt.filter { seen.add(com.fuoconerow.shadowmusic.home.Match.norm(it.title)) }
            } else null
            Net.main.post {
                if (gen != generation) return@post
                showLoading(false)
                radioResults = stations
                podcastResults = podcasts
                render()
                scroll.scrollTo(0, 0)
            }
        }
    }

    private fun showLoading(on: Boolean) {
        progress.visibility = if (on && mode != Mode.AUDIOBOOKS) View.VISIBLE else View.GONE
    }

    // ---- Disegno dell'elenco ----

    private fun render() {
        list.removeAllViews()
        when (mode) {
            Mode.RADIO -> renderRadio()
            Mode.PODCAST -> renderPodcasts()
            Mode.AUDIOBOOKS -> audiobooks.render()
        }
    }

    private fun renderRadio() {
        val results = radioResults
        if (results != null) {
            title(R.string.radio_results, R.drawable.ic_search)
            if (results.isEmpty()) note(R.string.shows_none) else stations(results)
            return
        }
        if (Shows.stations.isNotEmpty()) {
            title(R.string.radio_mine, R.drawable.ic_star)
            stations(Shows.stations)
        }
        topStations?.let {
            title(R.string.radio_top, R.drawable.ic_radio)
            stations(it)
        }
    }

    /** Elenco di stazioni: tocco = suona (avanti/indietro passano alle altre dell'elenco). */
    private fun stations(items: List<Song>) {
        val queue = items.toList()
        queue.forEachIndexed { i, s ->
            list.addView(inflater.inflate(R.layout.item_station, list, false).apply {
                findViewById<TextView>(R.id.title).apply {
                    text = s.title
                    setTextColor(if (Playback.current?.videoId == s.videoId) lime else textColor)
                }
                findViewById<TextView>(R.id.subtitle).text = listOfNotNull(s.artists.ifEmpty { null }, s.duration).joinToString(" • ")
                findViewById<ImageView>(R.id.thumb).let {
                    it.clipToOutline = true
                    Images.load(it, s.thumb)
                }
                findViewById<ImageButton>(R.id.star).apply {
                    val fav = Shows.isFavoriteStation(s)
                    setImageResource(if (fav) R.drawable.ic_star else R.drawable.ic_star_border)
                    imageTintList = ColorStateList.valueOf(if (fav) lime else dim)
                    setOnClickListener { Shows.toggleStation(s) }
                }
                setOnClickListener {
                    // una radio sola: nessuna coda (e nel player la parte della coda è nascosta)
                    Playback.playList(listOf(s), 0, source = context.getString(R.string.radio_source))
                    onPlay()
                }
            })
        }
    }

    private fun renderPodcasts() {
        val results = podcastResults
        if (results != null) {
            title(R.string.radio_results, R.drawable.ic_search)
            if (results.isEmpty()) note(R.string.shows_none) else podcastGrid(results)
            return
        }
        if (Shows.podcasts.isNotEmpty()) {
            title(R.string.podcast_mine, R.drawable.ic_favorite)
            podcastGrid(Shows.podcasts)
        }
        popular?.let {
            title(R.string.podcast_popular, R.drawable.ic_mic)
            podcastGrid(it)
        }
    }

    /** Podcast in griglia da 3: copertina quadrata, titolo e autore. */
    private fun podcastGrid(items: List<Podcast>) {
        val grid = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (12 * context.resources.displayMetrics.density).toInt()
            setPadding(pad, 0, pad, 0)
        }
        Grid.fill(grid, items.size, 3) { i, row ->
            val p = items[i]
            inflater.inflate(R.layout.item_grid_album, row, false).apply {
                findViewById<TextView>(R.id.title).text = p.title
                findViewById<TextView>(R.id.subtitle).apply {
                    text = p.author
                    visibility = View.VISIBLE
                }
                findViewById<ImageView>(R.id.thumb).let {
                    it.clipToOutline = true
                    Images.load(it, p.thumb)
                }
                setOnClickListener { onPodcastClick(p.browseId) }
            }
        }
        list.addView(grid)
    }

    private fun title(text: Int, icon: Int) {
        list.addView((inflater.inflate(R.layout.home_section_title, list, false) as TextView).apply {
            setText(text)
            setCompoundDrawablesRelativeWithIntrinsicBounds(icon, 0, 0, 0)
            if (list.childCount == 0) setPadding(paddingLeft, (12 * context.resources.displayMetrics.density).toInt(), paddingRight, paddingBottom)
        })
    }

    private fun note(text: Int) {
        list.addView(TextView(context).apply {
            setText(text)
            setTextColor(dim)
            textSize = 15f
            val pad = (20 * context.resources.displayMetrics.density).toInt()
            setPadding(pad, pad / 2, pad, pad)
        })
    }

    private companion object {
        const val WEEK = 7L * 24 * 3600 * 1000
        val POPULAR = listOf(
            "Muschio Selvaggio", "Tintoria podcast", "Passa dal BSMT", "Gurulandia", "Pulp Podcast",
            "Cachemire Podcast", "Indagini Stefano Nazzi", "Daily Cogito", "Tutte Storte podcast",
            "Elisa True Crime", "Dee Giallo", "Non hanno un amico", "One More Time podcast", "Marco Montemagno",
            "geopop podcast",
        )
    }
}
