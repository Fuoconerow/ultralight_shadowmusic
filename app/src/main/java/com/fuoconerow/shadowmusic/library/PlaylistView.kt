package com.fuoconerow.shadowmusic.library

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import com.fuoconerow.shadowmusic.R
import com.fuoconerow.shadowmusic.net.Images
import com.fuoconerow.shadowmusic.net.Song
import com.fuoconerow.shadowmusic.playback.Playback

/**
 * Controller di layout/playlist_view: titolo, numero brani, Riproduzione casuale, lista.
 * Tocco su un brano = riproduce la playlist da lì; pressione lunga = opzioni.
 */
class PlaylistView(
    private val root: View,
    /** Se non null mostra "← Playlist" in alto. */
    onBack: (() -> Unit)?,
    private val onPlay: () -> Unit,
    /** Solo nei Preferiti: in cima la riga degli artisti preferiti; tocco = pagina dell'artista. */
    private val onArtistClick: ((String) -> Unit)? = null,
) {
    /** Testata dei Preferiti: "Artisti" (icone tonde, scorrevoli) e poi "Brani". */
    private val artistsHeader = LinearLayout(root.context).apply { orientation = LinearLayout.VERTICAL }
    var playlist: Library.Playlist? = null
        private set

    private val context = root.context
    private val inflater = LayoutInflater.from(context)
    private val lime = context.getColor(R.color.lime)
    private val textColor = context.getColor(R.color.text)
    private val title: TextView = root.findViewById(R.id.pl_title)
    private val count: TextView = root.findViewById(R.id.pl_count)
    private val actions: View = root.findViewById(R.id.pl_actions)
    private val list: ListView = root.findViewById(R.id.pl_list)
    private val empty: TextView = root.findViewById(R.id.pl_empty)
    private var songs: List<Song> = emptyList()

    private val adapter = object : BaseAdapter() {
        override fun getCount() = songs.size
        override fun getItem(position: Int) = songs[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val v = convertView ?: inflater.inflate(R.layout.item_song, parent, false).also {
                it.findViewById<View>(R.id.thumb).clipToOutline = true
            }
            val s = songs[position]
            v.findViewById<TextView>(R.id.title).apply {
                text = s.title
                // il brano in riproduzione è evidenziato in lime
                setTextColor(if (Playback.current?.videoId == s.videoId) lime else textColor)
            }
            v.findViewById<TextView>(R.id.subtitle).text = s.subtitle
            Images.load(v.findViewById(R.id.thumb), s.thumb)
            return v
        }
    }

    init {
        root.findViewById<View>(R.id.pl_back).apply {
            visibility = if (onBack != null) View.VISIBLE else View.GONE
            setOnClickListener { onBack?.invoke() }
        }
        if (onArtistClick != null) list.addHeaderView(artistsHeader, null, false)
        list.adapter = adapter
        list.setOnItemClickListener { _, _, position, _ ->
            val i = position - list.headerViewsCount
            if (i in songs.indices) play(i, false)
        }
        list.setOnItemLongClickListener { _, _, position, _ ->
            val i = position - list.headerViewsCount
            if (i in songs.indices) playlist?.let { Dialogs.songInPlaylist(context, it, songs[i]) }
            true
        }
        root.findViewById<View>(R.id.pl_shuffle).setOnClickListener { play(0, true) }
        Library.addListener { refresh() }
        Playback.addListener { adapter.notifyDataSetChanged() }
    }

    fun bind(p: Library.Playlist) {
        playlist = p
        title.text = p.name
        refresh()
        list.setSelection(0)
    }

    /** Riga degli artisti preferiti in cima (solo se ce ne sono). */
    private fun renderArtists() {
        val click = onArtistClick ?: return
        artistsHeader.removeAllViews()
        val artists = Library.favoriteArtists
        if (artists.isEmpty()) return
        val inflater = LayoutInflater.from(context)
        val dp = context.resources.displayMetrics.density
        fun title(text: Int, icon: Int) = (inflater.inflate(R.layout.home_section_title, artistsHeader, false) as TextView).apply {
            setText(text)
            setCompoundDrawablesRelativeWithIntrinsicBounds(icon, 0, 0, 0)
            setPadding(paddingLeft, (8 * dp).toInt(), paddingRight, paddingBottom)
        }
        artistsHeader.addView(title(R.string.fav_artists, R.drawable.ic_person))
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding((12 * dp).toInt(), 0, (12 * dp).toInt(), 0)
        }
        artists.forEach { a ->
            row.addView(com.fuoconerow.shadowmusic.home.artistCell(inflater, row, a) { click(it) },
                LinearLayout.LayoutParams((88 * dp).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        artistsHeader.addView(android.widget.HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            addView(row)
        })
        artistsHeader.addView(title(R.string.fav_songs, R.drawable.ic_music_note))
    }

    fun refresh() {
        renderArtists()
        val p = playlist ?: return
        title.text = p.name
        songs = ArrayList(p.songs)
        count.text = context.getString(R.string.songs_count, songs.size)
        val isEmpty = songs.isEmpty()
        actions.visibility = if (isEmpty) View.GONE else View.VISIBLE
        empty.visibility = if (isEmpty) View.VISIBLE else View.GONE
        empty.setText(
            when (p.id) {
                Library.FAVORITES -> R.string.favorites_empty
                Library.FAST -> R.string.fast_picks_empty
                Library.DOWNLOADED -> R.string.downloaded_empty
                else -> R.string.playlist_empty
            },
        )
        adapter.notifyDataSetChanged()
    }

    private fun play(position: Int, shuffled: Boolean) {
        if (songs.isEmpty()) return
        Playback.playList(songs, position, shuffled, playlist?.name)
        onPlay()
    }
}
