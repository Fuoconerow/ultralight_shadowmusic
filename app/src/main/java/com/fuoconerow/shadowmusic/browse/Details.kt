package com.fuoconerow.shadowmusic.browse

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.fuoconerow.shadowmusic.R
import com.fuoconerow.shadowmusic.home.albumCell
import com.fuoconerow.shadowmusic.home.artistCell
import com.fuoconerow.shadowmusic.library.Dialogs
import com.fuoconerow.shadowmusic.library.Library
import com.fuoconerow.shadowmusic.net.AlbumPage
import com.fuoconerow.shadowmusic.net.Artist
import com.fuoconerow.shadowmusic.net.ArtistPage
import com.fuoconerow.shadowmusic.net.Card
import com.fuoconerow.shadowmusic.net.Images
import com.fuoconerow.shadowmusic.net.Mood
import com.fuoconerow.shadowmusic.net.Net
import com.fuoconerow.shadowmusic.net.Song
import com.fuoconerow.shadowmusic.net.YtMusic
import com.fuoconerow.shadowmusic.playback.Playback
import com.fuoconerow.shadowmusic.ui.Choice
import com.fuoconerow.shadowmusic.ui.Grid
import com.fuoconerow.shadowmusic.ui.Slide

/**
 * Pagine di dettaglio (artista, album) aperte una sopra l'altra sopra le schermate:
 * Indietro torna alla precedente. La barra in basso resta visibile.
 */
class Details(
    private val container: FrameLayout,
    /** Le schede sotto ai dettagli: escono a sinistra quando si apre il primo. */
    private val base: View,
    /** Dopo aver avviato la riproduzione (apre il player). */
    private val onPlay: () -> Unit,
) {
    private val context = container.context
    private val inflater = LayoutInflater.from(context)
    private val stack = ArrayList<View>()

    val isOpen: Boolean get() = stack.isNotEmpty()

    fun openArtist(browseId: String) {
        if (!browseId.startsWith("UC")) return
        val v = inflater.inflate(R.layout.artist_view, container, false)
        push(v)
        v.findViewById<View>(R.id.artist_back).setOnClickListener { onBack() }
        Net.io.execute {
            val page = runCatching { YtMusic.artist(browseId) }.getOrNull()
            Net.main.post {
                if (v.parent == null) return@post // pagina già chiusa
                v.findViewById<View>(R.id.artist_loading).visibility = View.GONE
                if (page == null) v.findViewById<View>(R.id.artist_error).visibility = View.VISIBLE
                else bindArtist(v, page, browseId)
            }
        }
    }

    fun openAlbum(browseId: String) = openTracks(isAlbum = true) { YtMusic.album(browseId) }

    /** Playlist di YouTube Music (es. da Mood e generi): come un album. */
    fun openPlaylist(browseId: String) = openTracks { YtMusic.playlist(browseId) }

    /** Tutti i brani più ascoltati di un artista, col titolo giusto e il suo nome sotto. */
    private fun openTopSongs(browseId: String, artist: String) = openTracks {
        val p = YtMusic.playlist(browseId)
        // niente copertina grande: sarebbe solo quella del primo brano
        AlbumPage(context.getString(R.string.top_songs), artist, null, "", null, p.tracks)
    }

    /** Pagina di un mood o genere: gruppi di playlist in righe scorrevoli. */
    fun openMood(mood: Mood) {
        val v = inflater.inflate(R.layout.grid_page, container, false)
        push(v)
        v.findViewById<View>(R.id.grid_back).setOnClickListener { onBack() }
        v.findViewById<TextView>(R.id.grid_back_text).setText(R.string.back)
        v.findViewById<TextView>(R.id.grid_title).text = mood.title
        val sub = v.findViewById<TextView>(R.id.grid_subtitle).apply { setText(R.string.loading) }
        val box = v.findViewById<LinearLayout>(R.id.grid_items)
        // le righe vanno da bordo a bordo
        box.setPadding(0, box.paddingTop, 0, box.paddingBottom)
        Net.io.execute {
            val sections = runCatching { YtMusic.moodCategory(mood.params) }.getOrNull()
            Net.main.post {
                if (v.parent == null) return@post
                if (sections == null) {
                    sub.setText(R.string.net_error)
                    return@post
                }
                sub.text = context.getString(R.string.playlists_count, sections.sumOf { it.cards.size })
                sections.forEach { section ->
                    box.addView(inflater.inflate(R.layout.section_white, box, false).also {
                        (it as TextView).text = section.title
                    })
                    box.addView(cardRow(section.cards))
                }
            }
        }
    }

    /** Pagina con copertina, titolo e brani (album o playlist), caricata da [load]. */
    private fun openTracks(isAlbum: Boolean = false, load: () -> AlbumPage) {
        val v = inflater.inflate(R.layout.playlist_view, container, false)
        push(v)
        v.findViewById<View>(R.id.pl_back).apply {
            visibility = View.VISIBLE
            setOnClickListener { onBack() }
        }
        v.findViewById<TextView>(R.id.pl_back_text).setText(R.string.back)
        v.findViewById<View>(R.id.pl_actions).visibility = View.GONE
        v.findViewById<TextView>(R.id.pl_empty).apply {
            setText(R.string.loading)
            visibility = View.VISIBLE
        }
        Net.io.execute {
            val page = runCatching { load() }.getOrNull()
            Net.main.post {
                if (v.parent == null) return@post
                if (page == null) v.findViewById<TextView>(R.id.pl_empty).setText(R.string.net_error)
                else {
                    bindAlbum(v, page)
                    if (isAlbum) albumFavorite(v, page)
                }
            }
        }
    }

    /** "Mostra altri" sugli artisti di una ricerca: tutti, in griglia da 3. */
    fun openArtistList(query: String, artists: List<Artist>) =
        openGrid(R.string.section_artists, query, artists.size) { i, row ->
            artistCell(inflater, row, artists[i]) { openArtist(it) }
        }

    /** "Mostra altri" sugli album di una ricerca: tutti, in griglia da 3. */
    fun openAlbumList(query: String, albums: List<Card>) =
        openGrid(R.string.section_albums, query, albums.size) { i, row ->
            albumCell(inflater, row, albums[i], { openAlbum(it) }, details = true)
        }

    private fun openGrid(title: Int, query: String, count: Int, cell: (Int, ViewGroup) -> View) {
        val v = gridPage(context.getString(title), "\u201C$query\u201D")
        Grid.fill(v.findViewById(R.id.grid_items), count, 3, cell)
    }

    /** "Mostra altri" di Album o Singoli ed EP nella pagina artista: tutta la discografia. */
    private fun openDiscography(title: String, artist: String, browseId: String, params: String?) {
        val v = gridPage(title, context.getString(R.string.loading))
        v.findViewById<TextView>(R.id.grid_back_text).setText(R.string.back)
        Net.io.execute {
            val cards = runCatching { YtMusic.discography(browseId, params) }.getOrNull()
            Net.main.post {
                if (v.parent == null) return@post
                val sub = v.findViewById<TextView>(R.id.grid_subtitle)
                if (cards.isNullOrEmpty()) {
                    sub.setText(R.string.net_error)
                    return@post
                }
                sub.text = artist
                Grid.fill(v.findViewById(R.id.grid_items), cards.size, 3) { i, row ->
                    albumCell(inflater, row, cards[i], { openAlbum(it) }, details = true)
                }
            }
        }
    }

    private fun gridPage(title: String, subtitle: String): View {
        val v = inflater.inflate(R.layout.grid_page, container, false)
        v.findViewById<View>(R.id.grid_back).setOnClickListener { onBack() }
        v.findViewById<TextView>(R.id.grid_title).text = title
        v.findViewById<TextView>(R.id.grid_subtitle).text = subtitle
        push(v)
        return v
    }

    /** Guida al recupero dei brani dalla vecchia app. Restituisce la pagina (per l'esito). */
    fun openImportGuide(onOpenOld: () -> Unit, onPick: () -> Unit): View {
        val v = inflater.inflate(R.layout.import_guide, container, false)
        v.findViewById<View>(R.id.guide_back).setOnClickListener { onBack() }
        v.findViewById<View>(R.id.guide_open_old).setOnClickListener { onOpenOld() }
        v.findViewById<View>(R.id.guide_pick).setOnClickListener { onPick() }
        push(v)
        return v
    }

    /** Pagina di un podcast: intestazione, "Segui", descrizione ed episodi (gli altri arrivano scorrendo). */
    fun openPodcast(browseId: String) = openSpokenAudio {
        com.fuoconerow.shadowmusic.net.PodcastRss.load(browseId)
    }

    fun openAudiobook(onRemove: (() -> Unit)?, load: () -> com.fuoconerow.shadowmusic.net.PodcastPage) =
        openSpokenAudio(audiobook = true, onRemove = onRemove, load = load)

    private fun openSpokenAudio(
        audiobook: Boolean = false,
        onRemove: (() -> Unit)? = null,
        load: () -> com.fuoconerow.shadowmusic.net.PodcastPage,
    ) {
        val v = inflater.inflate(R.layout.playlist_view, container, false)
        push(v)
        v.findViewById<View>(R.id.pl_back).apply {
            visibility = View.VISIBLE
            setOnClickListener { onBack() }
        }
        v.findViewById<TextView>(R.id.pl_back_text).setText(R.string.back)
        v.findViewById<View>(R.id.pl_actions).visibility = View.GONE
        v.findViewById<TextView>(R.id.pl_empty).apply {
            setText(R.string.loading)
            visibility = View.VISIBLE
        }
        Net.io.execute {
            val page = runCatching(load).getOrNull()
            Net.main.post {
                if (v.parent == null) return@post
                if (page == null || (audiobook && page.episodes.isEmpty())) v.findViewById<TextView>(R.id.pl_empty).setText(R.string.net_error)
                else PodcastView(v, page, onPlay, audiobook, onRemove?.let { remove ->
                    { remove(); onBack() }
                })
            }
        }
    }

    /** Profilo a tutto schermo: statistiche di ascolto. */
    fun openProfile() {
        val v = inflater.inflate(R.layout.profile_page, container, false)
        v.findViewById<View>(R.id.profile_back).setOnClickListener { onBack() }
        ProfilePage(v, onSongClick = { song ->
            Playback.play(song)
            onPlay()
        })
        push(v)
    }

    /** Indietro: chiude la pagina in cima. true se l'ha usato. */
    fun onBack(): Boolean {
        val top = stack.removeLastOrNull() ?: return false
        Slide.back(top, stack.lastOrNull() ?: base) { container.removeView(top) }
        return true
    }

    /** Chiude tutte le pagine (es. cambio scheda dalla barra in basso). */
    fun clear() {
        stack.forEach { it.animate().cancel(); container.removeView(it) }
        stack.clear()
        Slide.reset(base)
    }

    private fun push(v: View) {
        val below = stack.lastOrNull() ?: base
        stack.add(v)
        container.addView(v)
        Slide.forward(below, v)
    }

    // ---- Artista ----

    /** Cuore accanto a "Riproduzione casuale": l'album nei preferiti (brani uno per uno, o playlist copia). */
    private fun albumFavorite(v: View, page: AlbumPage) {
        val tracks = page.tracks
        if (tracks.isEmpty()) return
        val dp = context.resources.displayMetrics.density
        v.findViewById<LinearLayout>(R.id.pl_actions).addView(ImageButton(context).apply {
            setBackgroundResource(R.drawable.bg_circle_outline)
            setImageResource(R.drawable.ic_favorite_border)
            scaleType = ImageView.ScaleType.FIT_CENTER
            val pad = (10 * dp).toInt()
            setPadding(pad, pad, pad, pad)
            contentDescription = context.getString(R.string.album_fav)
            setOnClickListener {
                Choice.show(context, context.getString(R.string.album_fav), page.title, listOf(
                    context.getString(R.string.album_fav_songs, tracks.size) to {
                        // dall'ultimo al primo: ognuno va in cima, così l'album resta in ordine
                        val added = tracks.reversed().count { Library.add(Library.favorites, it) }
                        android.widget.Toast.makeText(context, context.getString(R.string.album_fav_done_songs, added), android.widget.Toast.LENGTH_SHORT).show()
                    },
                    context.getString(R.string.album_fav_playlist) to {
                        val p = Library.create(page.title)
                        Library.importInto(p, tracks)
                        android.widget.Toast.makeText(context, context.getString(R.string.album_fav_done_playlist, page.title), android.widget.Toast.LENGTH_SHORT).show()
                    },
                ))
            }
        }, LinearLayout.LayoutParams((44 * dp).toInt(), (44 * dp).toInt()).apply { marginStart = (10 * dp).toInt() })
    }

    private fun bindArtist(v: View, page: ArtistPage, browseId: String) {
        // cuore: l'artista tra i preferiti (in cima ai Preferiti, come icona tonda)
        v.findViewById<ImageButton>(R.id.artist_fav).apply {
            fun render() {
                val on = Library.isFavoriteArtist(browseId)
                setImageResource(if (on) R.drawable.ic_favorite else R.drawable.ic_favorite_border)
                imageTintList = android.content.res.ColorStateList.valueOf(
                    context.getColor(if (on) R.color.lime else R.color.text))
            }
            render()
            setOnClickListener {
                val thumb = page.banner?.replace(Regex("=w\\d+-h\\d+"), "=w300-h300-p")
                Library.toggleFavoriteArtist(Artist(browseId, page.name, null, thumb))
                render()
            }
        }
        v.findViewById<View>(R.id.artist_scroll).visibility = View.VISIBLE
        v.findViewById<TextView>(R.id.artist_name).text = page.name
        Images.load(v.findViewById(R.id.artist_banner), page.banner)

        val top = page.topSongs
        // casuale su tutti i brani più ascoltati (~100); se non arrivano, sui 5 della pagina
        v.findViewById<View>(R.id.artist_shuffle).setOnClickListener { button ->
            val all = page.topAllId
            if (all == null) {
                play(top, 0, true, page.name)
                return@setOnClickListener
            }
            button.isEnabled = false
            Net.io.execute {
                val tracks = runCatching { YtMusic.playlist(all).tracks }.getOrNull()
                Net.main.post {
                    button.isEnabled = true
                    play(tracks?.takeIf { it.isNotEmpty() } ?: top, 0, true, page.name)
                }
            }
        }
        v.findViewById<View>(R.id.artist_top_more).apply {
            visibility = if (page.topAllId != null) View.VISIBLE else View.GONE
            setOnClickListener { page.topAllId?.let { openTopSongs(it, page.name) } }
        }
        v.findViewById<View>(R.id.artist_top_title).visibility = if (top.isEmpty()) View.GONE else View.VISIBLE
        val topBox = v.findViewById<LinearLayout>(R.id.artist_top)
        top.forEachIndexed { i, s ->
            // tocco = da quel brano in poi, come una playlist (come negli album)
            topBox.addView(songRow(topBox, s, onClick = { play(top, i, false, page.name) }))
        }

        val sections = v.findViewById<LinearLayout>(R.id.artist_sections)
        page.sections.forEach { section ->
            // titolo e, se c'è la discografia completa, "Mostra altri" a destra
            val row = inflater.inflate(R.layout.section_title_more, sections, false)
            row.findViewById<TextView>(R.id.section_title).text = section.title
            row.findViewById<View>(R.id.section_more).apply {
                val id = section.moreId
                visibility = if (id != null) View.VISIBLE else View.GONE
                setOnClickListener { if (id != null) openDiscography(section.title, page.name, id, section.moreParams) }
            }
            sections.addView(row)
            sections.addView(cardRow(section.cards))
        }

        val bio = v.findViewById<TextView>(R.id.artist_bio)
        val more = v.findViewById<TextView>(R.id.artist_bio_more)
        val hasBio = !page.bio.isNullOrBlank()
        listOf(bio, more, v.findViewById(R.id.artist_bio_title)).forEach {
            it.visibility = if (hasBio) View.VISIBLE else View.GONE
        }
        bio.text = page.bio
        // "Altro" / "Meno": apre e chiude la bio completa
        more.setOnClickListener {
            val expanded = bio.maxLines == Int.MAX_VALUE
            bio.maxLines = if (expanded) 4 else Int.MAX_VALUE
            more.setText(if (expanded) R.string.more else R.string.less)
        }
    }

    /** Riga scorrevole di riquadri (album, artisti, playlist). */
    private fun cardRow(cards: List<Card>): View {
        val scroll = HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false }
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            val pad = (14 * resources.displayMetrics.density).toInt()
            setPadding(pad, 0, pad, 0)
        }
        cards.forEach { row.addView(cardView(row, it)) }
        scroll.addView(row)
        return scroll
    }

    private fun cardView(parent: ViewGroup, card: Card): View {
        val v = inflater.inflate(R.layout.item_card, parent, false)
        v.findViewById<TextView>(R.id.title).text = card.title
        v.findViewById<TextView>(R.id.subtitle).text = card.subtitle
        v.findViewById<ImageView>(R.id.thumb).let {
            // artisti tondi, album quadrati
            if (card.isArtist) it.setBackgroundResource(R.drawable.bg_circle)
            it.clipToOutline = true
            Images.load(it, card.thumb)
        }
        v.setOnClickListener {
            when {
                card.isArtist -> openArtist(card.browseId)
                card.browseId.startsWith("VL") -> openPlaylist(card.browseId)
                else -> openAlbum(card.browseId)
            }
        }
        return v
    }

    // ---- Album ----

    private fun bindAlbum(v: View, page: AlbumPage) {
        // titolo lungo: va su due righe (se sta su una, resta su una)
        v.findViewById<TextView>(R.id.pl_title).apply {
            maxLines = 2
            text = page.title
        }
        v.findViewById<TextView>(R.id.pl_count).text = listOf(page.artist, page.subtitle,
            context.getString(R.string.songs_count, page.tracks.size)).filter { it.isNotBlank() }.joinToString(" • ")
        v.findViewById<ImageView>(R.id.pl_cover).apply {
            visibility = if (page.cover != null) View.VISIBLE else View.GONE
            clipToOutline = true
            Images.load(this, page.cover)
        }
        val tracks = page.tracks
        v.findViewById<View>(R.id.pl_empty).visibility = if (tracks.isEmpty()) View.VISIBLE else View.GONE
        v.findViewById<TextView>(R.id.pl_empty).setText(R.string.playlist_empty)
        v.findViewById<View>(R.id.pl_actions).visibility = if (tracks.isEmpty()) View.GONE else View.VISIBLE
        v.findViewById<View>(R.id.pl_shuffle).setOnClickListener { play(tracks, 0, true, page.title) }

        val list = v.findViewById<android.widget.ListView>(R.id.pl_list)
        list.adapter = object : android.widget.BaseAdapter() {
            override fun getCount() = tracks.size
            override fun getItem(position: Int) = tracks[position]
            override fun getItemId(position: Int) = position.toLong()
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View =
                songRow(parent, tracks[position], convertView) { play(tracks, position, false, page.title) }
        }
    }

    // ---- Comuni ----

    private fun songRow(parent: ViewGroup, s: Song, reuse: View? = null, onClick: () -> Unit): View {
        val v = reuse ?: inflater.inflate(R.layout.item_song, parent, false).also {
            it.findViewById<View>(R.id.thumb).clipToOutline = true
        }
        v.findViewById<TextView>(R.id.title).text = s.title
        v.findViewById<TextView>(R.id.subtitle).text = s.subtitle
        Images.load(v.findViewById(R.id.thumb), s.thumb)
        v.setOnClickListener { onClick() }
        v.setOnLongClickListener {
            Dialogs.addToPlaylist(context, s)
            true
        }
        return v
    }

    private fun play(songs: List<Song>, start: Int, shuffled: Boolean, source: String) {
        if (songs.isEmpty()) return
        Playback.playList(songs, start, shuffled, source)
        onPlay()
    }
}
