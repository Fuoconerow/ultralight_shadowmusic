package com.fuoconerow.shadowmusic.ui

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.SeekBar
import android.widget.TextView
import com.fuoconerow.shadowmusic.R
import com.fuoconerow.shadowmusic.library.Dialogs
import com.fuoconerow.shadowmusic.library.Library
import com.fuoconerow.shadowmusic.library.Shows
import com.fuoconerow.shadowmusic.net.Images
import com.fuoconerow.shadowmusic.net.Net
import com.fuoconerow.shadowmusic.playback.Playback

/**
 * Le tre viste del player:
 * - mini player sopra la barra in basso (tocco = apre);
 * - player completo (swipe giù o freccia = riduce, swipe su = coda);
 * - coda di ascolto (swipe giù o freccia = torna al player).
 */
class PlayerUi(root: View) {

    /** Tocco sul nome dell'artista nel player: apre la sua pagina. */
    var onArtistClick: ((String) -> Unit)? = null
    /** Tocco sul pulsante album: apre la pagina dell'album. */
    var onAlbumClick: ((String) -> Unit)? = null
    /** Episodio in ascolto: il pulsante "album" apre la pagina del suo podcast. */
    var onPodcastClick: ((String) -> Unit)? = null
    /** Radio: tocco sul brano in onda (lime) = lo cerca nella Home. */
    var onSearch: ((String) -> Unit)? = null

    private val context = root.context
    private val lime = context.getColor(R.color.lime)
    private val textColor = context.getColor(R.color.text)
    private val surface = context.getColor(R.color.surface)
    private val ripple = android.util.TypedValue().also {
        context.theme.resolveAttribute(android.R.attr.selectableItemBackground, it, true)
    }.resourceId

    // mini
    private val mini: View = root.findViewById(R.id.mini)
    private val miniProgress: ProgressBar = root.findViewById(R.id.mini_progress)
    private val miniCover: ImageView = root.findViewById(R.id.mini_cover)
    private val miniTitle: TextView = root.findViewById(R.id.mini_title)
    private val miniArtist: TextView = root.findViewById(R.id.mini_artist)
    private val miniPlay: ImageButton = root.findViewById(R.id.mini_play)

    // completo
    private val full: View = root.findViewById(R.id.full)
    private val fullMain: View = root.findViewById(R.id.full_main)
    private val cover: ImageView = root.findViewById(R.id.full_cover)
    private val title: TextView = root.findViewById(R.id.full_title)
    private val artist: TextView = root.findViewById(R.id.full_artist)
    private val seek: SeekBar = root.findViewById(R.id.full_seek)
    private val pos: TextView = root.findViewById(R.id.full_pos)
    private val dur: TextView = root.findViewById(R.id.full_dur)
    private val play: PlayRingView = root.findViewById(R.id.full_play)
    private val sourceText: TextView = root.findViewById(R.id.full_source)
    private val repeatBtn: ImageButton = root.findViewById(R.id.full_repeat)
    private val albumBtn: ImageButton = root.findViewById(R.id.full_album)
    private val artistBtn: ImageButton = root.findViewById(R.id.full_artist_btn)
    private val errorText: TextView = root.findViewById(R.id.full_error)
    private val nextUp: TextView = root.findViewById(R.id.full_next_up)
    private val queueHandle: View = root.findViewById(R.id.full_queue_handle)
    private val heart: ImageButton = root.findViewById(R.id.full_heart)
    private val star: ImageButton = root.findViewById(R.id.full_star)
    private val addBtn: View = root.findViewById(R.id.full_add)
    private val shuffleBtn: ImageButton = root.findViewById(R.id.full_shuffle)
    private val prevBtn: ImageButton = root.findViewById(R.id.full_prev)
    private val nextBtn: ImageButton = root.findViewById(R.id.full_next)
    private val miniNextBtn: ImageButton = root.findViewById(R.id.mini_next)

    // coda
    private val queue: View = root.findViewById(R.id.queue)
    private val queueList: DragSortListView = root.findViewById(R.id.queue_list)

    private var shownSong: String? = null
    private var userSeeking = false
    private val inflater = LayoutInflater.from(context)

    private val queueAdapter = object : BaseAdapter() {
        override fun getCount() = Playback.queue.size
        override fun getItem(position: Int) = Playback.queue[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val v = convertView ?: inflater.inflate(R.layout.item_queue, parent, false).also {
                it.findViewById<View>(R.id.thumb).clipToOutline = true
            }
            val s = Playback.queue[position]
            // la riga che si sta trascinando si "solleva" (sfondo più chiaro)
            if (position == queueList.draggingPosition) v.setBackgroundColor(surface) else v.setBackgroundResource(ripple)
            v.findViewById<TextView>(R.id.title).apply {
                text = s.title
                setTextColor(if (position == Playback.index) lime else textColor)
            }
            v.findViewById<TextView>(R.id.subtitle).text = s.subtitle
            Images.load(v.findViewById(R.id.thumb), s.thumb)
            return v
        }
    }

    /** Aggiorna barra di avanzamento e tempi due volte al secondo mentre è visibile. */
    private val ticker = object : Runnable {
        override fun run() {
            updateProgress()
            val active = Playback.state == Playback.State.PLAYING || Playback.state == Playback.State.LOADING
            if (active && mini.visibility == View.VISIBLE) Net.main.postDelayed(this, 500)
        }
    }

    init {
        miniCover.clipToOutline = true
        cover.clipToOutline = true

        mini.setOnClickListener { open() }
        miniPlay.setOnClickListener { Playback.toggle() }
        miniNextBtn.setOnClickListener { Playback.next() }

        root.findViewById<View>(R.id.full_close).setOnClickListener { close() }
        play.setOnClickListener { Playback.toggle() }
        prevBtn.setOnClickListener { Playback.previous() }
        nextBtn.setOnClickListener { Playback.next() }
        root.findViewById<View>(R.id.full_queue_handle).setOnClickListener { openQueue() }
        root.findViewById<View>(R.id.queue_close).setOnClickListener { closeQueue() }

        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                if (fromUser) pos.text = time(progress)
            }
            override fun onStartTrackingTouch(bar: SeekBar) {
                userSeeking = true
            }
            override fun onStopTrackingTouch(bar: SeekBar) {
                userSeeking = false
                Playback.seekTo(bar.progress)
            }
        })

        // nome dell'artista o pulsante artista: riduce il player e apre la pagina
        val goArtist = View.OnClickListener {
            // radio con il brano in onda riconosciuto: tocco = cerca quel brano
            if (Playback.current?.isRadio == true) {
                Playback.nowPlaying?.let { q ->
                    close()
                    onSearch?.invoke(q)
                }
                return@OnClickListener
            }
            Playback.current?.artistId?.let { id ->
                close()
                onArtistClick?.invoke(id)
            }
        }
        artist.setOnClickListener(goArtist)
        artistBtn.setOnClickListener(goArtist)
        albumBtn.setOnClickListener {
            val song = Playback.current ?: return@setOnClickListener
            if (song.isAudiobook) return@setOnClickListener
            song.albumId?.let { id ->
                close()
                if (song.isEpisode) onPodcastClick?.invoke(id) else onAlbumClick?.invoke(id)
            }
        }
        repeatBtn.setOnClickListener { Playback.cycleRepeat() }

        // cuore: Preferiti per le canzoni; per gli episodi "ascoltato / da ascoltare"
        heart.setOnClickListener {
            val song = Playback.current ?: return@setOnClickListener
            if (song.isEpisode) {
                if (Shows.isFinished(song.videoId)) Shows.markUnplayed(song.videoId) else Shows.markFinished(listOf(song.videoId))
            } else {
                Library.toggleFavorite(song)
            }
        }
        // stellina: Fast Pick per le canzoni, radio preferita per le stazioni
        star.setOnClickListener {
            val song = Playback.current ?: return@setOnClickListener
            if (song.isRadio) Shows.toggleStation(song) else Library.toggleFastPick(song)
        }
        Shows.addListener { renderLibraryState() }
        shuffleBtn.setOnClickListener { Playback.toggleShuffle() }
        root.findViewById<View>(R.id.full_add).setOnClickListener {
            Playback.current?.let { Dialogs.addToPlaylist(context, it, withFavorites = false) }
        }

        // swipe verticali (riconosciuti ovunque parta il dito):
        // mini player su = apre; player giù = riduce, su = coda; intestazione coda giù = chiude
        (mini as VerticalSwipeLayout).onSwipeUp = ::open
        (fullMain as VerticalSwipeLayout).apply {
            onSwipeUp = ::openQueue
            onSwipeDown = ::close
        }
        root.findViewById<VerticalSwipeLayout>(R.id.queue_header).onSwipeDown = ::closeQueue
        // trascinando giù la coda quando è già in cima, si chiude
        (queue as VerticalSwipeLayout).apply {
            onSwipeDown = ::closeQueue
            canSwipe = { dir -> dir > 0 && !queueList.canScrollVertically(-1) }
        }
        Library.addListener { renderLibraryState() }

        queueList.adapter = queueAdapter
        queueList.setOnItemClickListener { _, _, position, _ -> Playback.playAt(position) }
        queueList.onMove = { from, to -> Playback.moveInQueue(from, to) }

        Playback.addListener { render() }
        render()
    }

    /** Indietro: chiude la coda, poi il player completo. true se l'ha usato. */
    fun onBack(): Boolean = when {
        queue.visibility == View.VISIBLE -> { closeQueue(); true }
        full.visibility == View.VISIBLE -> { close(); true }
        else -> false
    }

    fun open() {
        if (Playback.current == null || full.visibility == View.VISIBLE) return
        full.visibility = View.VISIBLE
        // la prima volta il player non è ancora stato misurato (altezza 0): si usa quella dello schermo
        val h = full.height.takeIf { it > 0 } ?: (full.parent as View).height
        full.translationY = h.toFloat().coerceAtLeast(1f)
        full.animate().translationY(0f).setDuration(ANIM).start()
        startTicker()
    }

    val isOpen: Boolean get() = full.visibility == View.VISIBLE

    fun close() {
        if (!isOpen) return
        queue.visibility = View.GONE
        full.animate().translationY(full.height.toFloat()).setDuration(ANIM)
            .withEndAction { full.visibility = View.GONE }.start()
    }

    private fun openQueue() {
        if (queue.visibility == View.VISIBLE) return
        if (Playback.current?.isRadio == true) return // la radio non ha coda
        queueAdapter.notifyDataSetChanged()
        queueList.setSelection((Playback.index).coerceAtLeast(0))
        queue.visibility = View.VISIBLE
        queue.translationY = full.height.toFloat()
        queue.animate().translationY(0f).setDuration(ANIM).start()
    }

    private fun closeQueue() {
        queue.animate().translationY(full.height.toFloat()).setDuration(ANIM)
            .withEndAction { queue.visibility = View.GONE }.start()
    }

    // ---- Stato ----

    private fun render() {
        val song = Playback.current
        mini.visibility = if (song == null) View.GONE else View.VISIBLE
        if (song == null) return

        if (shownSong != song.videoId) {
            shownSong = song.videoId
            miniTitle.text = song.title
            miniArtist.text = song.artists
            title.text = song.title
            // i titoli degli episodi sono spesso lunghi: fino a 3 righe, testo un po' più piccolo
            title.maxLines = if (song.isEpisode) 3 else 2
            title.textSize = if (song.isEpisode) 19f else 22f
            artist.text = song.artists
            Images.load(miniCover, song.thumb)
            // radio e podcast: l'immagine intera (logo o fotogramma, rettangolari) con il nero
            // sopra e sotto, invece di tagliarla a destra e a sinistra
            val whole = !song.isSong
            cover.scaleType = if (whole) ImageView.ScaleType.FIT_CENTER else ImageView.ScaleType.CENTER_CROP
            cover.setBackgroundResource(if (whole) R.drawable.bg_cover_black else R.drawable.bg_cover)
            miniCover.scaleType = if (whole) ImageView.ScaleType.FIT_CENTER else ImageView.ScaleType.CENTER_CROP
            // prima la miniatura (già in cache), poi la copertina grande
            Images.load(cover, song.thumb)
            Images.fetch(song.bigThumb) { bmp ->
                if (bmp != null && shownSong == song.videoId) cover.setImageBitmap(bmp)
            }
        }

        val state = Playback.state
        val icon = if (state == Playback.State.PLAYING) R.drawable.ic_pause else R.drawable.ic_play
        miniPlay.setImageResource(icon)
        play.setState(playing = state == Playback.State.PLAYING, loading = state == Playback.State.LOADING)

        // ripeti: spento / tutta la coda (lime) / brano una volta (icona "1", lime)
        repeatBtn.setImageResource(if (Playback.repeat == Playback.Repeat.ONE) R.drawable.ic_repeat_one else R.drawable.ic_repeat)
        tint(repeatBtn, Playback.repeat != Playback.Repeat.OFF)
        // album e artista: scuri e non premibili se il brano non li ha (la radio non li ha mai)
        setEnabledLook(albumBtn, song.albumId != null && !song.isRadio)
        setEnabledLook(artistBtn, song.artistId != null && song.isSong)
        // cuore, stella e "aggiungi a playlist" valgono solo per le canzoni; per radio e podcast
        // spariscono del tutto, così il titolo (spesso lungo) ha tutta la larghezza
        val forSongs = if (song.isSong) View.VISIBLE else View.GONE
        heart.visibility = if (song.isSong || song.isEpisode) View.VISIBLE else View.GONE
        star.visibility = if (song.isSong || song.isRadio) View.VISIBLE else View.GONE
        addBtn.visibility = forSongs
        // radio: il brano in onda al posto dei generi; niente coda sotto
        // radio: il brano in onda in lime (toccandolo si cerca), altrimenti la descrizione in grigio
        if (song.isRadio) {
            val onAir = Playback.nowPlaying
            val line = onAir ?: song.artists
            val color = context.getColor(if (onAir != null) R.color.lime else R.color.text_dim)
            artist.text = line
            artist.setTextColor(color)
            miniArtist.text = line
            miniArtist.setTextColor(color)
        } else {
            artist.setTextColor(context.getColor(R.color.text_dim))
            miniArtist.setTextColor(context.getColor(R.color.text_dim))
        }
        queueHandle.visibility = if (song.isRadio) View.INVISIBLE else View.VISIBLE

        sourceText.text = Playback.source.orEmpty()

        val err = Playback.error
        errorText.visibility = if (err != null) View.VISIBLE else View.GONE
        errorText.text = err

        val next = Playback.queue.getOrNull(Playback.index + 1)
        nextUp.text = if (next != null) context.getString(R.string.up_next) + ": " + next.title
        else context.getString(R.string.up_next)

        tint(shuffleBtn, Playback.shuffle)
        // radio: resta attivo solo play/pausa (casuale, ripeti, avanti e indietro non servono)
        listOf(shuffleBtn, repeatBtn, prevBtn, nextBtn, miniNextBtn).forEach { setEnabledLook(it, !song.isRadio) }
        renderLibraryState()
        queueAdapter.notifyDataSetChanged()
        updateProgress()
        startTicker()
    }

    private fun tint(button: ImageButton, active: Boolean) {
        button.imageTintList = android.content.res.ColorStateList.valueOf(if (active) lime else textColor)
    }

    private fun setEnabledLook(button: ImageButton, enabled: Boolean) {
        button.isEnabled = enabled
        button.imageAlpha = if (enabled) 255 else 70
    }

    /** Cuore e stella pieni (lime) se il brano è nei Preferiti / Fast Picks. */
    private fun renderLibraryState() {
        val song = Playback.current
        if (song?.isEpisode == true) {
            // episodio: cerchio col check, pieno lime se già ascoltato
            val done = Shows.isFinished(song.videoId)
            heart.setImageResource(if (done) R.drawable.ic_check_circle else R.drawable.ic_check_circle_outline)
            heart.imageTintList = android.content.res.ColorStateList.valueOf(if (done) lime else textColor)
            heart.contentDescription = context.getString(R.string.podcast_listened)
        } else {
            val fav = Library.isFavorite(song)
            heart.setImageResource(if (fav) R.drawable.ic_favorite else R.drawable.ic_favorite_border)
            heart.imageTintList = android.content.res.ColorStateList.valueOf(if (fav) lime else textColor)
        }
        val fast = if (song?.isRadio == true) Shows.isFavoriteStation(song) else Library.isFastPick(song)
        star.setImageResource(if (fast) R.drawable.ic_star else R.drawable.ic_star_border)
        star.imageTintList = android.content.res.ColorStateList.valueOf(if (fast) lime else textColor)
    }

    private fun updateProgress() {
        val d = Playback.duration
        val p = Playback.position
        // radio in diretta: niente durata né barra da spostare
        if (Playback.current?.isRadio == true) {
            miniProgress.progress = 0
            seek.isEnabled = false
            seek.max = 1
            seek.progress = 0
            seek.secondaryProgress = 0
            pos.text = context.getString(R.string.live)
            dur.text = Playback.current?.duration.orEmpty()
            return
        }
        seek.isEnabled = true
        miniProgress.progress = if (d > 0) (p * 1000L / d).toInt() else 0
        if (!userSeeking) {
            seek.max = d.coerceAtLeast(1)
            seek.progress = p
            pos.text = time(p)
        }
        seek.secondaryProgress = (Playback.buffered * seek.max).toInt()
        dur.text = if (d > 0) time(d) else Playback.current?.duration.orEmpty()
    }

    private fun startTicker() {
        Net.main.removeCallbacks(ticker)
        Net.main.post(ticker)
    }

    /** "3:45", oppure "1:09:49" oltre l'ora (episodi lunghi). */
    private fun time(ms: Int): String {
        val s = ms / 1000
        return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
    }

    private companion object {
        const val ANIM = 250L
    }
}
