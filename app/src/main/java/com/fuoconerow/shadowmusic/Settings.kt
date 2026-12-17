package com.fuoconerow.shadowmusic

import android.content.Context
import android.content.SharedPreferences
import com.fuoconerow.shadowmusic.net.Song
import kotlin.random.Random

/** Impostazioni dell'app, salvate sul telefono. */
object Settings {
    /** Ordine dei Fast Picks nella Home. */
    enum class FastOrder { NEWEST, RANDOM, NEWEST_3_THEN_RANDOM }

    private lateinit var prefs: SharedPreferences
    private val listeners = ArrayList<() -> Unit>()

    /** Cambia a ogni avvio: l'ordine casuale resta lo stesso finché l'app non si riapre. */
    private val sessionSeed = Random.nextLong()

    fun init(context: Context) {
        if (::prefs.isInitialized) return
        prefs = context.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)
    }

    fun addListener(l: () -> Unit) = listeners.add(l)

    /** Chiudendo l'app dalle recenti la musica continua (true) o si ferma tutto (false). */
    var keepPlayingOnClose: Boolean
        get() = prefs.getBoolean("keep_playing", true)
        set(value) = save { putBoolean("keep_playing", value) }

    /** Brani della vecchia app già recuperati: la notifica non serve più. */
    var oldAppImported: Boolean
        get() = prefs.getBoolean("old_app_imported", false)
        set(value) = save { putBoolean("old_app_imported", value) }

    var fastOrder: FastOrder
        get() = FastOrder.entries.getOrElse(prefs.getInt("fast_order", 0)) { FastOrder.NEWEST }
        set(value) = save { putInt("fast_order", value.ordinal) }

    private fun save(edit: SharedPreferences.Editor.() -> Unit) {
        prefs.edit().apply(edit).apply()
        listeners.toList().forEach { it() }
    }

    /**
     * Mette in fila i Fast Picks (che arrivano dal più recente) secondo [fastOrder].
     * Il "casuale" dipende dal brano e dall'avvio: aggiungendo una stella gli altri
     * non si rimescolano.
     */
    fun orderFast(songs: List<Song>): List<Song> {
        fun shuffled(list: List<Song>) = list.sortedBy { java.util.Random(sessionSeed xor it.videoId.hashCode().toLong()).nextLong() }
        return when (fastOrder) {
            FastOrder.NEWEST -> songs
            FastOrder.RANDOM -> shuffled(songs)
            FastOrder.NEWEST_3_THEN_RANDOM -> songs.take(3) + shuffled(songs.drop(3))
        }
    }
}
