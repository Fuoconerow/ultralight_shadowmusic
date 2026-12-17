package com.fuoconerow.shadowmusic.library

import com.fuoconerow.shadowmusic.net.Net
import com.fuoconerow.shadowmusic.net.Song
import com.fuoconerow.shadowmusic.net.YtMusic
import com.fuoconerow.shadowmusic.playback.Playback

/**
 * Tiene aggiornata la sezione "Potrebbero piacerti": brani simili al brano appena partito.
 * - Se la coda automatica di quel brano è già scaricata (o in arrivo) la riusa:
 *   nessuna richiesta in più.
 * - Altrimenti (es. brano partito da una playlist) una sola richiesta, circa 8 KB.
 */
object Discover {
    private const val MAX = 20

    private var started = false
    private var fetching: String? = null

    fun init() {
        if (started) return
        started = true
        Playback.addListener { update() }
    }

    private fun update() {
        val song = Playback.current ?: return
        val id = song.videoId
        if (Library.discoverSeed == id || fetching == id) return

        // coda automatica di questo brano già arrivata: la uso subito
        Playback.lastRadio?.takeIf { it.first == id }?.let {
            publish(song, it.second)
            return
        }
        // in arrivo (brano partito da ricerca o Fast Picks): aspetto, il prossimo avviso la porta
        if (Playback.radioSeed == id) return

        fetching = id
        Net.io.execute {
            val songs = runCatching { YtMusic.radio(id) }.getOrNull()
            Net.main.post {
                if (fetching == id) fetching = null
                if (songs != null && Playback.current?.videoId == id) publish(song, songs)
            }
        }
    }

    private fun publish(seed: Song, songs: List<Song>) {
        val list = songs.filter { it.videoId != seed.videoId }.take(MAX)
        if (list.isNotEmpty()) Library.setDiscover(seed.videoId, list)
    }
}
