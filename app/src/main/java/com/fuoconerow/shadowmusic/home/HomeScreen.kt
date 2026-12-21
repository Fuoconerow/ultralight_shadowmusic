package com.fuoconerow.shadowmusic.home

import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.AbsListView
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.PopupWindow
import android.widget.ProgressBar
import android.widget.TextView
import com.fuoconerow.shadowmusic.R
import com.fuoconerow.shadowmusic.Settings
import com.fuoconerow.shadowmusic.library.Dialogs
import com.fuoconerow.shadowmusic.library.Library
import com.fuoconerow.shadowmusic.library.OldAppImport
import com.fuoconerow.shadowmusic.library.Shows
import com.fuoconerow.shadowmusic.net.Artist
import com.fuoconerow.shadowmusic.net.Card
import com.fuoconerow.shadowmusic.net.Images
import com.fuoconerow.shadowmusic.net.Mood
import com.fuoconerow.shadowmusic.net.MoodGroup
import com.fuoconerow.shadowmusic.net.Net
import com.fuoconerow.shadowmusic.net.Page
import com.fuoconerow.shadowmusic.net.Song
import com.fuoconerow.shadowmusic.net.YtMusic
import com.fuoconerow.shadowmusic.playback.Playback
import com.fuoconerow.shadowmusic.ui.Grid
import org.json.JSONArray
import org.json.JSONObject

/**
 * Home con ricerca.
 * - Mentre si scrive: ricerche recenti + suggerimenti (vedi [Suggestions]).
 * - All'invio: brani, artisti e album con tre richieste parallele.
 * - Un'unica lista: "← Risultati", una riga di artisti e una di album
 *   (al massimo 4 ciascuna; "Mostra altri" apre una pagina con tutti), poi i brani;
 *   arrivati in fondo carica i 20 successivi.
 */
class HomeScreen(
    private val root: View,
    /** Tocco su un brano dei risultati. */
    private val onSongClick: (Song) -> Unit,
    /** Dopo aver avviato la riproduzione da un Fast Pick. */
    private val onPlay: () -> Unit,
    /** Microfono: avvia il riconoscimento vocale (null = non disponibile sul telefono). */
    onVoice: (() -> Unit)?,
    /** Tocco su un artista: apre la sua pagina. */
    private val onArtistClick: (String) -> Unit,
    /** Tocco su un album: apre la sua pagina. */
    private val onAlbumClick: (String) -> Unit,
    /** Tocco sulla notifica "vecchia app": apre la guida al recupero. */
    private val onImportGuide: () -> Unit,
    /** Notifica di nuovo episodio: apre la pagina del podcast. */
    private val onPodcastClick: (String) -> Unit,
    /** Pulsante utente: apre il Profilo a tutto schermo. */
    private val onProfile: () -> Unit,
    /** Tocco su un mood o genere: apre la sua pagina di playlist. */
    private val onMoodClick: (Mood) -> Unit,
    /** "Mostra altri" accanto ad Artisti: pagina con tutti gli artisti trovati (ricerca, elenco). */
    private val onMoreArtists: (String, List<Artist>) -> Unit,
    /** "Mostra altri" accanto ad Album: pagina con tutti gli album trovati (ricerca, elenco). */
    private val onMoreAlbums: (String, List<Card>) -> Unit,
) {

    private val inflater = LayoutInflater.from(root.context)
    private val search: EditText = root.findViewById(R.id.search)
    private val progress: View = root.findViewById(R.id.progress)
    private val message: TextView = root.findViewById(R.id.message)
    private val results: ListView = root.findViewById(R.id.results)
    private val suggestionsList: ListView = root.findViewById(R.id.suggestions)
    private val clear: View = root.findViewById(R.id.search_clear)
    private val homeIdle: View = root.findViewById(R.id.home_idle)
    /** Intestazione: "Home" con campanella e utente, oppure "← Risultati" durante una ricerca. */
    private val homeTitle: TextView = root.findViewById(R.id.home_title)
    private val homeBack: View = root.findViewById(R.id.home_back)
    private val bellDot: View = root.findViewById(R.id.home_bell_dot)
    private val headerButtons: List<View> = listOf(root.findViewById(R.id.home_bell), root.findViewById(R.id.home_user))
    private val fastRow: LinearLayout = root.findViewById(R.id.fast_row)
    private val fastEmpty: View = root.findViewById(R.id.fast_empty)
    private var fastSignature: String? = null
    private val discoverTitle: View = root.findViewById(R.id.discover_title)
    private val discoverScroll: View = root.findViewById(R.id.discover_scroll)
    private val discoverRow: LinearLayout = root.findViewById(R.id.discover_row)
    private var discoverSignature: String? = null
    private val moodsRows: LinearLayout = root.findViewById(R.id.moods_rows)
    /** Se l'elenco non arriva (es. senza rete) si riprova quando torna la connessione. */
    private val retryMoods: () -> Unit = { loadMoods() }
    /** Elenco salvato sul telefono: alla riapertura i riquadri compaiono subito. */
    private val homePrefs = root.context.getSharedPreferences("home", android.content.Context.MODE_PRIVATE)
    private var moodsSaved: String? = null

    private val header = inflater.inflate(R.layout.header_results, results, false)
    private val songsTitle: View = header.findViewById(R.id.songs_title)
    private val collections: View = header.findViewById(R.id.collections)
    private val artistsCol: View = header.findViewById(R.id.artists_col)
    private val artistsGrid: LinearLayout = header.findViewById(R.id.artists_grid)
    private val artistsMore: TextView = header.findViewById(R.id.artists_more)
    private val albumsCol: View = header.findViewById(R.id.albums_col)
    private val albumsGrid: LinearLayout = header.findViewById(R.id.albums_grid)
    private val albumsMore: TextView = header.findViewById(R.id.albums_more)
    private var shownArtists: List<Artist> = emptyList()
    private var shownAlbums: List<Card> = emptyList()
    /** Testo dell'ultima ricerca, per il sottotitolo delle pagine "Mostra altri". */
    private var shownQuery = ""

    private val suggestions = Suggestions(root.context, suggestionsList) { query ->
        search.setText(query)
        search.setSelection(query.length)
        submit(query)
    }

    private val songs = ArrayList<Song>()
    private val songIds = HashSet<String>()
    private var nextToken: String? = null
    private var loadingMore = false

    /** Cresce a ogni nuova ricerca: le risposte di ricerche vecchie vengono scartate. */
    private var generation = 0

    /** Rotellina in fondo alla lista mentre arriva la pagina successiva. */
    private val footer = ProgressBar(root.context).apply {
        indeterminateTintList = root.context.getColorStateList(R.color.lime)
        visibility = View.GONE
    }

    private val adapter = object : BaseAdapter() {
        override fun getCount() = songs.size
        override fun getItem(position: Int) = songs[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val v = convertView ?: inflater.inflate(R.layout.item_song, parent, false).also {
                it.findViewById<View>(R.id.thumb).clipToOutline = true
            }
            val s = songs[position]
            v.findViewById<TextView>(R.id.title).text = s.title
            v.findViewById<TextView>(R.id.subtitle).text = s.subtitle
            Images.load(v.findViewById(R.id.thumb), s.thumb)
            return v
        }
    }

    init {
        loadMoods()
        updateBell()
        checkEpisodes()
        search.setOnEditorActionListener { _, actionId, event ->
            val enter = event?.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN
            if (actionId == EditorInfo.IME_ACTION_SEARCH || enter) {
                submit(search.text.toString())
                true
            } else false
        }
        search.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) {
                clear.visibility = if (s.isNullOrEmpty()) View.GONE else View.VISIBLE
                if (s.isNullOrBlank()) reset() // campo svuotato: via i risultati
                if (search.hasFocus()) suggestions.update(s?.toString().orEmpty())
            }
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
        })
        // Il pannello suggerimenti è visibile solo mentre si sta scrivendo
        search.setOnFocusChangeListener { _, hasFocus ->
            if (hasFocus) {
                suggestions.update(search.text.toString())
                suggestionsList.visibility = View.VISIBLE
            } else {
                suggestions.cancel()
                suggestionsList.visibility = View.GONE
            }
        }

        homeBack.setOnClickListener { goHome() }
        root.findViewById<View>(R.id.home_bell).setOnClickListener { showNotifications(it) }
        root.findViewById<View>(R.id.home_user).setOnClickListener { onProfile() }
        // x nel campo: svuota e resta pronto a scrivere (tastiera aperta, ricerche recenti visibili)
        clear.setOnClickListener {
            search.setText("")
            search.requestFocus()
            root.context.getSystemService(InputMethodManager::class.java)
                ?.showSoftInput(search, InputMethodManager.SHOW_IMPLICIT)
        }
        root.findViewById<View>(R.id.search_mic).apply {
            if (onVoice == null) visibility = View.GONE
            setOnClickListener { onVoice?.invoke() }
        }

        renderHome()
        Library.addListener { renderHome() }
        Settings.addListener { renderFastPicks() }

        val dp = root.resources.displayMetrics.density
        val footerHolder = LinearLayout(root.context).apply {
            gravity = Gravity.CENTER
            addView(footer, LinearLayout.LayoutParams((32 * dp).toInt(), (32 * dp).toInt()).apply {
                topMargin = (12 * dp).toInt()
                bottomMargin = (12 * dp).toInt()
            })
        }
        // selezionabile = true, altrimenti setSelection(0) la salterebbe partendo dal primo brano
        results.addHeaderView(header, null, true)
        results.addFooterView(footerHolder, null, false)
        results.adapter = adapter
        results.setOnItemClickListener { _, _, position, _ ->
            // la posizione conta anche l'intestazione (artisti)
            songs.getOrNull(position - results.headerViewsCount)?.let(onSongClick)
        }
        results.setOnItemLongClickListener { _, _, position, _ ->
            songs.getOrNull(position - results.headerViewsCount)?.let { Dialogs.addToPlaylist(root.context, it) }
            true
        }
        results.setOnScrollListener(object : AbsListView.OnScrollListener {
            override fun onScrollStateChanged(view: AbsListView?, scrollState: Int) = Unit
            override fun onScroll(view: AbsListView?, first: Int, visible: Int, total: Int) {
                // a 5 righe dalla fine chiede la pagina successiva
                if (total > 0 && first + visible >= total - 5) loadMore()
            }
        })
    }

    // ---- Fast Picks e "Potrebbero piacerti" ----

    private fun renderHome() {
        renderFastPicks()
        renderDiscover()
    }

    private fun renderFastPicks() {
        // ricostruisce solo se i Fast Picks sono cambiati (la libreria cambia a ogni ascolto)
        val signature = Settings.fastOrder.name + Library.fast.songs.joinToString(",") { it.videoId }
        if (signature == fastSignature) return
        fastSignature = signature
        // la libreria li tiene dal più recente (ultima stella messa): l'ordine lo decidono le Impostazioni
        val picks = ArrayList(Settings.orderFast(Library.fast.songs))
        fastEmpty.visibility = if (picks.isEmpty()) View.VISIBLE else View.GONE
        fillGrid(fastRow, picks) { index ->
            // il brano scelto, poi brani a tema (la sua coda automatica) in ordine casuale.
            // Per ascoltare i Fast Picks come scaletta si apre la playlist Fast Picks.
            // prima il player a schermo intero, poi il cambio brano
            // (appena aperta l'app non c'è ancora un brano: allora prima il brano)
            val empty = Playback.current == null
            if (!empty) onPlay()
            Playback.playRadioShuffled(picks[index], Library.fast.name)
            if (empty) onPlay()
        }
    }

    private fun renderDiscover() {
        val songs = Library.discover
        val signature = Library.discoverSeed + songs.size
        if (signature == discoverSignature) return
        discoverSignature = signature
        val visibility = if (songs.isEmpty()) View.GONE else View.VISIBLE
        discoverTitle.visibility = visibility
        discoverScroll.visibility = visibility
        discoverScroll.scrollTo(0, 0)
        // tocco = quel brano con la sua coda automatica
        fillGrid(discoverRow, songs) { index -> onSongClick(songs[index]) }
    }

    /** Riquadri su (al massimo) 3 righe, larghi il 55% dello schermo, scorrevoli a destra. */
    private fun fillGrid(row: LinearLayout, songs: List<Song>, onTap: (Int) -> Unit) {
        row.removeAllViews()
        if (songs.isEmpty()) return
        val rows = minOf(3, songs.size)
        val tileWidth = (root.resources.displayMetrics.widthPixels * 0.55f).toInt()
        songs.chunked(rows).forEachIndexed { col, columnSongs ->
            val column = LinearLayout(root.context).apply { orientation = LinearLayout.VERTICAL }
            columnSongs.forEachIndexed { r, song ->
                val index = col * rows + r
                val tile = inflater.inflate(R.layout.item_fast_pick, column, false)
                tile.layoutParams.width = tileWidth
                tile.findViewById<TextView>(R.id.title).text = song.title
                tile.findViewById<TextView>(R.id.subtitle).text = song.artists
                tile.findViewById<ImageView>(R.id.thumb).let {
                    it.clipToOutline = true
                    Images.load(it, song.thumb)
                }
                tile.setOnClickListener { onTap(index) }
                tile.setOnLongClickListener {
                    Dialogs.addToPlaylist(root.context, song)
                    true
                }
                column.addView(tile)
            }
            row.addView(column)
        }
    }

    /** Cerca un testo arrivato da fuori (es. dal microfono). */
    fun searchFor(text: String) {
        search.setText(text)
        search.setSelection(text.length)
        submit(text)
    }

    /** Torna alla Home vuota: campo pulito, niente risultati, tastiera chiusa. */
    fun goHome() {
        search.setText("") // fa scattare reset()
        hideKeyboard()
    }

    /** Tasto Indietro: chiude i suggerimenti, poi i risultati. true se l'ha usato. */
    fun onBack(): Boolean {
        if (search.hasFocus()) {
            hideKeyboard()
            return true
        }
        if (search.text.isNotBlank()) {
            goHome()
            return true
        }
        return false
    }

    // ---- Notifiche ----

    /** C'è la vecchia app e i suoi brani non sono ancora stati recuperati. */
    private fun importPending() = !Settings.oldAppImported && OldAppImport.isInstalled(root.context)

    /** Pallino lime sulla campanella quando c'è una notifica. */
    fun updateBell() {
        bellDot.visibility = if (importPending() || Shows.newEpisodes.isNotEmpty()) View.VISIBLE else View.GONE
    }

    /** Controlla i nuovi episodi dei podcast seguiti (al massimo ogni 3 ore). */
    fun checkEpisodes() = Shows.checkNew { updateBell() }

    /** Riquadro sotto la campanella: la notifica della vecchia app, oppure "nessuna notifica". */
    private fun showNotifications(anchor: View) {
        val content = inflater.inflate(R.layout.popup_notifications, null)
        val pending = importPending()
        val episodes = Shows.newEpisodes.toList()
        content.findViewById<View>(R.id.notif_import).visibility = if (pending) View.VISIBLE else View.GONE
        content.findViewById<View>(R.id.notif_empty).visibility = if (pending || episodes.isNotEmpty()) View.GONE else View.VISIBLE
        val popup = showPopup(content, anchor)
        // nuovi episodi: copertina del podcast e "Nuovo episodio di X: titolo"; tocco = pagina del podcast
        val box = content.findViewById<LinearLayout>(R.id.notif_episodes)
        val d = root.resources.displayMetrics.density
        episodes.forEach { (p, e) ->
            box.addView(LinearLayout(root.context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding((16 * d).toInt(), (8 * d).toInt(), (12 * d).toInt(), (8 * d).toInt())
                addView(ImageView(root.context).apply {
                    setBackgroundResource(R.drawable.bg_thumb)
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    clipToOutline = true
                    Images.load(this, p.thumb)
                }, LinearLayout.LayoutParams((40 * d).toInt(), (40 * d).toInt()))
                addView(TextView(root.context).apply {
                    text = root.context.getString(R.string.notif_new_episode, p.title, e.title)
                    setTextColor(root.context.getColor(R.color.text))
                    textSize = 14f
                    maxLines = 3
                    ellipsize = android.text.TextUtils.TruncateAt.END
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = (12 * d).toInt() })
                setOnClickListener {
                    popup.dismiss()
                    onPodcastClick(p.browseId)
                }
            })
        }
        content.findViewById<View>(R.id.notif_import).setOnClickListener {
            popup.dismiss()
            onImportGuide()
        }
    }

    /** Riquadro sotto [anchor], allineato al bordo destro del pulsante utente; si chiude toccando fuori. */
    private fun showPopup(content: View, anchor: View): PopupWindow {
        val d = root.resources.displayMetrics.density
        // larghezza fissa: creato da codice, il riquadro perderebbe quella del layout
        return PopupWindow(content, (280 * d).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT, true).apply {
            // sfondo trasparente: serve perché il tocco fuori chiuda il riquadro
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            isOutsideTouchable = true
            elevation = 16 * d
            animationStyle = android.R.style.Animation_Dialog
            val loc = IntArray(2)
            anchor.getLocationInWindow(loc)
            showAtLocation(root, Gravity.TOP or Gravity.END, (16 * d).toInt(), loc[1] + anchor.height + (6 * d).toInt())
        }
    }

    // ---- Mood e generi ----

    private fun loadMoods() {
        // prima quello salvato (subito), poi quello aggiornato da YouTube (se è cambiato)
        if (moodsSaved == null) {
            moodsSaved = homePrefs.getString("moods", null)
            moodsSaved?.let { saved -> runCatching { decodeMoods(saved) }.getOrNull()?.let(::renderMoods) }
        }
        Net.io.execute {
            val groups = runCatching { YtMusic.moods() }.getOrNull()
            Net.main.post {
                if (groups.isNullOrEmpty()) {
                    Net.onOnline(retryMoods)
                    return@post
                }
                Net.offOnline(retryMoods)
                val encoded = encodeMoods(groups)
                if (encoded == moodsSaved) return@post
                moodsSaved = encoded
                homePrefs.edit().putString("moods", encoded).apply()
                renderMoods(groups)
            }
        }
    }

    private fun encodeMoods(groups: List<MoodGroup>): String = JSONArray().apply {
        groups.forEach { g ->
            put(JSONObject().put("t", g.title).put("m", JSONArray().apply {
                g.moods.forEach { put(JSONObject().put("t", it.title).put("p", it.params).put("c", it.color)) }
            }))
        }
    }.toString()

    private fun decodeMoods(s: String): List<MoodGroup> {
        val arr = JSONArray(s)
        return (0 until arr.length()).map { i ->
            val g = arr.getJSONObject(i)
            val m = g.getJSONArray("m")
            MoodGroup(g.getString("t"), (0 until m.length()).map { j ->
                val o = m.getJSONObject(j)
                Mood(o.getString("t"), o.getString("p"), o.getInt("c"))
            })
        }
    }

    /**
     * Per ciascun gruppo ("Mood e momenti", "Generi") un titolo e 2 righe di riquadri
     * rettangolari che scorrono insieme (si riempiono per colonne). YouTube non dà immagini,
     * solo un colore: ogni riquadro è una sfumatura di quel colore verso lo scuro.
     */
    private fun renderMoods(groups: List<MoodGroup>) {
        moodsRows.removeAllViews()
        val d = root.resources.displayMetrics.density
        val w = (150 * d).toInt()
        val h = (72 * d).toInt()
        val gap = (8 * d).toInt()
        groups.forEachIndexed { g, group ->
            moodsRows.addView((inflater.inflate(R.layout.home_section_title, moodsRows, false) as TextView).apply {
                text = group.title
                setCompoundDrawablesRelativeWithIntrinsicBounds(
                    if (g == 0) R.drawable.ic_explore else R.drawable.ic_music_note, 0, 0, 0)
            })
            val columns = LinearLayout(root.context).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding((16 * d).toInt(), 0, gap, 0)
            }
            group.moods.chunked(2).forEach { pair ->
                val column = LinearLayout(root.context).apply { orientation = LinearLayout.VERTICAL }
                pair.forEachIndexed { k, mood ->
                    column.addView(moodTile(mood, d), LinearLayout.LayoutParams(w, h).apply {
                        if (k == 1) topMargin = gap
                    })
                }
                columns.addView(column, LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { marginEnd = gap })
            }
            moodsRows.addView(HorizontalScrollView(root.context).apply {
                isHorizontalScrollBarEnabled = false
                addView(columns)
            })
        }
    }

    /** Riquadro di un mood o genere: sfumatura del suo colore, nome su al massimo 2 righe. */
    private fun moodTile(mood: Mood, d: Float) = TextView(root.context).apply {
        val color = mood.color or 0xFF000000.toInt()
        text = mood.title
        setTextColor(root.context.getColor(R.color.text))
        textSize = 15f
        setTypeface(typeface, Typeface.BOLD)
        gravity = Gravity.BOTTOM or Gravity.START
        maxLines = 2
        ellipsize = TextUtils.TruncateAt.END
        setLineSpacing(0f, 0.95f)
        setPadding((12 * d).toInt(), (6 * d).toInt(), (10 * d).toInt(), (9 * d).toInt())
        background = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(color, mix(color, 0xFF0B0D0A.toInt(), 0.55f), 0xFF0B0D0A.toInt()),
        ).apply { cornerRadius = 10 * d }
        foreground = root.context.getDrawable(R.drawable.ripple_tile)
        setOnClickListener { onMoodClick(mood) }
    }

    /** Colore a metà strada tra [a] e [b] ([t] = quanto di [b]). */
    private fun mix(a: Int, b: Int, t: Float): Int {
        fun ch(shift: Int) = (((a shr shift) and 0xFF) * (1 - t) + ((b shr shift) and 0xFF) * t).toInt() shl shift
        return (0xFF shl 24) or ch(16) or ch(8) or ch(0)
    }

    // ---- Ricerca ----

    /** Cerca [query] come se fosse stata scritta (es. il brano in onda su una radio). */
    fun search(query: String) {
        search.setText(query)
        search.setSelection(query.length)
        submit(query)
    }

    private fun submit(raw: String) {
        val query = raw.trim()
        if (query.isEmpty()) return
        shownQuery = query
        suggestions.remember(query)
        hideKeyboard()
        val gen = ++generation
        clearResults()
        show(progress)

        var pending = 3
        var failures = 0
        var artists: List<Artist> = emptyList()
        var albums: List<Card> = emptyList()
        fun done() {
            if (--pending > 0) return
            val relevantAlbums = albums.filter { albumMatches(it, query) }.take(MAX_ALBUMS)
            if (songs.isEmpty() && artists.isEmpty() && relevantAlbums.isEmpty()) {
                message.setText(if (failures == 3) R.string.net_error else R.string.no_results)
                show(message)
            } else {
                renderArtists(pickArtists(query, artists, gen))
                renderAlbums(relevantAlbums)
                songsTitle.visibility = if (songs.isNotEmpty()) View.VISIBLE else View.GONE
                show(results)
                results.setSelection(0)
            }
        }

        Net.io.execute {
            val r = runCatching { YtMusic.searchSongs(query) }
            Net.main.post {
                if (gen != generation) return@post
                // prima pagina: i brani più pertinenti in cima, a parità resta l'ordine di YouTube
                r.onSuccess { page ->
                    addSongs(Page(page.items.sortedBy { Match.songRank(it.title, it.artistName, query) }, page.next))
                }.onFailure { failures++ }
                done()
            }
        }
        Net.io.execute {
            val r = runCatching { YtMusic.searchArtists(query) }
            Net.main.post {
                if (gen != generation) return@post
                r.onSuccess { artists = it }.onFailure { failures++ }
                done()
            }
        }
        Net.io.execute {
            val r = runCatching { YtMusic.searchAlbums(query) }
            Net.main.post {
                if (gen != generation) return@post
                r.onSuccess { albums = it }.onFailure { failures++ }
                done()
            }
        }
    }

    /** Album pertinenti: il titolo corrisponde alla ricerca, o la ricerca nomina l'artista. */
    private fun albumMatches(album: Card, query: String): Boolean {
        val q = Match.norm(query)
        val title = Match.norm(album.title)
        if (q.length < 2 || title.isEmpty()) return false
        // "Album • Coldplay • 2014": tolgo tipo e anno, resta l'artista
        val artist = album.subtitle.split(" • ").drop(1).dropLast(1).joinToString(" ")
        return title.contains(q) || (title.length >= 3 && q.contains(title)) || Match.artist(artist, query)
    }

    /** Album: una riga di copertine quadrate col titolo sotto, al massimo 4. */
    private fun renderAlbums(albums: List<Card>) {
        shownAlbums = albums
        albumsGrid.removeAllViews()
        val visible = albums.take(ROW_MAX)
        Grid.fill(albumsGrid, visible.size, ROW_MAX) { i, row -> albumCell(inflater, row, visible[i], onAlbumClick) }
        bindMore(albumsMore, albums.size) { onMoreAlbums(shownQuery, shownAlbums) }
        albumsCol.visibility = if (albums.isEmpty()) View.GONE else View.VISIBLE
        updateCollections()
    }

    /**
     * Artisti da mostrare, in quest'ordine:
     * 1. quelli che si chiamano esattamente come la ricerca ("blue" -> Blue);
     * 2. gli altri pertinenti al nome cercato ("blue" -> Enlly Blue);
     *    YouTube aggiunge anche artisti "simili", che scarto;
     * 3. gli artisti dei brani intitolati come la ricerca, nell'ordine di YouTube
     *    ("blue" -> yung kai, Eiffel 65).
     * Se nessun artista si chiama esattamente così, va per primo l'artista del primo brano
     * con quel titolo ("danza kuduro" -> Lucenzo). Senza nessun artista pertinente né titolo
     * corrispondente, l'artista del primo brano.
     */
    private fun pickArtists(query: String, found: List<Artist>, gen: Int): List<Artist> {
        val q = Match.norm(query)
        val relevant = found.filter { Match.artist(it.name, query) }
        val (exact, partial) = relevant.partition { Match.norm(it.name) == q }

        fun same(a: Artist, s: Song) =
            (s.artistId != null && a.browseId == s.artistId) || Match.norm(a.name) == Match.norm(s.artistName)
        // l'artista di un brano: quello trovato (con la foto) o, se manca, un segnaposto
        fun artistOf(s: Song) = found.firstOrNull { same(it, s) } ?: Artist(s.artistId ?: s.artistName, s.artistName, null, null)

        val titled = songs.filter { it.artistName.isNotEmpty() && Match.title(it.title, query) }.map(::artistOf)
        val picked = when {
            exact.isNotEmpty() -> exact + partial + titled
            titled.isNotEmpty() -> titled.take(1) + partial + titled.drop(1)
            relevant.isNotEmpty() -> relevant
            else -> songs.firstOrNull { it.artistName.isNotEmpty() }?.let { listOf(artistOf(it)) } ?: emptyList()
        }.distinctBy { Match.norm(it.name) }

        // segnaposto senza foto tra i primi visibili: la recupero con una ricerca minima (~0,5 KB)
        val missing = picked.take(ROW_MAX).filter { it.thumb == null && it !in found }
        if (missing.isNotEmpty()) Net.io.execute {
            val fixed = missing.mapNotNull { m ->
                runCatching { YtMusic.searchArtists(m.name) }.getOrNull()
                    ?.firstOrNull { it.browseId == m.browseId || Match.norm(it.name) == Match.norm(m.name) }
                    ?.let { m to it }
            }.toMap()
            if (fixed.isNotEmpty()) Net.main.post {
                if (gen == generation) renderArtists(shownArtists.map { fixed[it] ?: it })
            }
        }
        return picked
    }

    private fun loadMore() {
        val token = nextToken ?: return
        if (loadingMore || results.visibility != View.VISIBLE) return
        loadingMore = true
        footer.visibility = View.VISIBLE
        val gen = generation
        Net.io.execute {
            val r = runCatching { YtMusic.moreSongs(token) }
            Net.main.post {
                if (gen != generation) return@post
                loadingMore = false
                footer.visibility = View.GONE
                // in caso di errore il token resta: riprova al prossimo scroll
                r.onSuccess { addSongs(it) }
            }
        }
    }

    private fun addSongs(page: Page<Song>) {
        // niente doppioni tra una pagina e l'altra
        page.items.forEach { if (songIds.add(it.videoId)) songs.add(it) }
        nextToken = page.next
        adapter.notifyDataSetChanged()
    }

    private fun reset() {
        generation++
        clearResults()
        show(homeIdle)
    }

    private fun clearResults() {
        songs.clear()
        songIds.clear()
        nextToken = null
        loadingMore = false
        footer.visibility = View.GONE
        adapter.notifyDataSetChanged()
    }

    // ---- Rendering ----

    /** Artisti: una riga a tutta larghezza, al massimo 4, ciascuno largo 1/4 di schermo. */
    private fun renderArtists(artists: List<Artist>) {
        shownArtists = artists
        artistsGrid.removeAllViews()
        val visible = artists.take(ROW_MAX)
        Grid.fill(artistsGrid, visible.size, ROW_MAX) { i, row -> artistCell(inflater, row, visible[i], onArtistClick) }
        bindMore(artistsMore, artists.size) { onMoreArtists(shownQuery, shownArtists) }
        artistsCol.visibility = if (artists.isEmpty()) View.GONE else View.VISIBLE
        updateCollections()
    }

    /** "Mostra altri": solo se gli elementi sono più di [ROW_MAX]. */
    private fun bindMore(button: View, total: Int, open: () -> Unit) {
        button.visibility = if (total > ROW_MAX) View.VISIBLE else View.GONE
        button.setOnClickListener { open() }
    }

    private fun updateCollections() {
        collections.visibility =
            if (shownArtists.isEmpty() && shownAlbums.isEmpty()) View.GONE else View.VISIBLE
    }

    // ---- Stati della schermata ----

    private fun hideAll() {
        listOf(homeIdle, progress, message, results).forEach { it.visibility = View.GONE }
    }

    private fun show(view: View) {
        hideAll()
        view.visibility = View.VISIBLE
        val searching = view !== homeIdle
        homeTitle.setText(if (searching) R.string.results_title else R.string.tab_home)
        homeBack.visibility = if (searching) View.VISIBLE else View.GONE
        headerButtons.forEach { it.visibility = if (searching) View.GONE else View.VISIBLE }
    }

    private fun hideKeyboard() {
        search.clearFocus()
        root.context.getSystemService(InputMethodManager::class.java)
            ?.hideSoftInputFromWindow(search.windowToken, 0)
    }

    private companion object {
        /** Album pertinenti tenuti: oltre i primi 4 si vedono con "Mostra altri". */
        const val MAX_ALBUMS = 30
        /** Artisti o album visibili nella loro riga prima di "Mostra altri". */
        const val ROW_MAX = 4
    }
}

/** Cella artista in griglia: foto tonda e nome. Usata anche dalla pagina "Mostra altri". */
fun artistCell(inflater: LayoutInflater, parent: ViewGroup, a: Artist, onClick: (String) -> Unit): View =
    inflater.inflate(R.layout.item_grid_artist, parent, false).apply {
        findViewById<TextView>(R.id.title).text = a.name
        findViewById<ImageView>(R.id.thumb).let {
            it.clipToOutline = true
            Images.load(it, a.thumb)
        }
        setOnClickListener { onClick(a.browseId) }
    }

/** Cella album in griglia: copertina e titolo; con [details] anche tipo e anno. */
fun albumCell(inflater: LayoutInflater, parent: ViewGroup, a: Card, onClick: (String) -> Unit, details: Boolean = false): View =
    inflater.inflate(R.layout.item_grid_album, parent, false).apply {
        findViewById<TextView>(R.id.title).text = a.title
        if (details) findViewById<TextView>(R.id.subtitle).apply {
            text = a.subtitle
            visibility = View.VISIBLE
        }
        findViewById<ImageView>(R.id.thumb).let {
            it.clipToOutline = true
            Images.load(it, a.thumb)
        }
        setOnClickListener { onClick(a.browseId) }
    }
