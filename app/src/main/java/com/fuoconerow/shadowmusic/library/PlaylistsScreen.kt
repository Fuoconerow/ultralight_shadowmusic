package com.fuoconerow.shadowmusic.library

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.ImageView
import android.widget.ListView
import android.widget.TextView
import com.fuoconerow.shadowmusic.R
import com.fuoconerow.shadowmusic.net.Images
import com.fuoconerow.shadowmusic.ui.Slide

/**
 * Scheda Playlist: in alto le predefinite (Recently played, Fast Picks, Downloaded,
 * non eliminabili), poi quelle create dall'utente. "+" crea una nuova playlist,
 * pressione lunga su una playlist dell'utente = rinomina/elimina.
 */
class PlaylistsScreen(root: View, onPlay: () -> Unit) {

    private val context = root.context
    private val inflater = LayoutInflater.from(context)
    private val list: ListView = root.findViewById(R.id.playlists_list)
    private val detailRoot: View = root.findViewById(R.id.playlist_detail)
    private val detail = PlaylistView(detailRoot, onBack = { closeDetail() }, onPlay = onPlay)
    private var items: List<Library.Playlist> = Library.playlists

    /** Intestazione ed elenco: escono a sinistra quando si apre una playlist. */
    private val main: View = root.findViewById(R.id.playlists_main)

    private val adapter = object : BaseAdapter() {
        override fun getCount() = items.size
        override fun getItem(position: Int) = items[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val v = convertView ?: inflater.inflate(R.layout.item_playlist, parent, false).also {
                it.findViewById<View>(R.id.thumb).clipToOutline = true
            }
            val p = items[position]
            v.findViewById<TextView>(R.id.title).text = p.name
            v.findViewById<TextView>(R.id.subtitle).text = context.getString(R.string.songs_count, p.songs.size)
            val thumb = v.findViewById<ImageView>(R.id.thumb)
            val icon = v.findViewById<ImageView>(R.id.icon)
            // predefinite: icona lime; playlist utente: copertina del primo brano
            val builtInIcon = when (p.id) {
                Library.RECENT -> R.drawable.ic_history
                Library.FAST -> R.drawable.ic_star
                Library.DOWNLOADED -> R.drawable.ic_download
                else -> 0
            }
            val cover = if (builtInIcon == 0) p.songs.firstOrNull()?.thumb else null
            Images.load(thumb, cover)
            when {
                builtInIcon != 0 -> icon.setImageResource(builtInIcon)
                cover == null -> icon.setImageResource(R.drawable.ic_playlist)
                else -> icon.setImageDrawable(null)
            }
            return v
        }
    }

    init {
        list.adapter = adapter
        list.setOnItemClickListener { _, _, position, _ -> openDetail(items[position]) }
        list.setOnItemLongClickListener { _, _, position, _ ->
            val p = items[position]
            if (p.builtIn) false else {
                Dialogs.playlistOptions(context, p)
                true
            }
        }
        root.findViewById<View>(R.id.playlists_new).setOnClickListener { Dialogs.newPlaylist(context) }
        Library.addListener {
            items = Library.playlists
            adapter.notifyDataSetChanged()
            // la playlist aperta è stata eliminata
            val open = detail.playlist
            if (open != null && detailRoot.visibility == View.VISIBLE && Library.get(open.id) == null) closeDetail()
        }
    }

    /** Indietro: chiude il dettaglio della playlist. true se l'ha usato. */
    fun onBack(): Boolean {
        if (detailRoot.visibility != View.VISIBLE) return false
        closeDetail()
        return true
    }

    /**
     * Torna all'elenco delle playlist (tocco su "Playlist" nella barra in basso):
     * con l'animazione di "Indietro" se la scheda è già in vista, altrimenti subito.
     */
    fun goToList(animate: Boolean) {
        if (detailRoot.visibility != View.VISIBLE) return
        if (animate) {
            closeDetail()
        } else {
            detailRoot.animate().cancel()
            detailRoot.visibility = View.GONE
            Slide.reset(main)
        }
    }

    private fun openDetail(p: Library.Playlist) {
        detail.bind(p)
        detailRoot.visibility = View.VISIBLE
        Slide.forward(main, detailRoot)
    }

    private fun closeDetail() {
        Slide.back(detailRoot, main) { detailRoot.visibility = View.GONE }
    }
}
