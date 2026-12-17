package com.fuoconerow.shadowmusic.library

import android.content.Context
import com.fuoconerow.shadowmusic.net.Artist
import com.fuoconerow.shadowmusic.net.Net
import com.fuoconerow.shadowmusic.net.Song
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID
import java.util.concurrent.Executors

/**
 * La libreria dell'utente, salvata in un unico file JSON nella memoria dell'app:
 * - Preferiti (cuore nel player), mostrati nella scheda Preferiti;
 * - playlist predefinite non eliminabili: Recently played, Fast Picks (stella), Downloaded;
 * - playlist create dall'utente.
 * Va usata dal thread principale; il salvataggio su disco avviene in background.
 */
object Library {

    class Playlist(val id: String, var name: String, val songs: MutableList<Song>, val builtIn: Boolean) {
        fun contains(videoId: String) = songs.any { it.videoId == videoId }
    }

    const val FAVORITES = "favorites"
    const val RECENT = "recent"
    const val FAST = "fast"
    const val DOWNLOADED = "downloaded"

    lateinit var favorites: Playlist
        private set
    lateinit var recent: Playlist
        private set
    lateinit var fast: Playlist
        private set
    lateinit var downloaded: Playlist
        private set
    val custom = ArrayList<Playlist>()
    /** Artisti preferiti (in cima ai Preferiti, come riga di icone tonde). */
    val favoriteArtists = ArrayList<Artist>()

    /** "Potrebbero piacerti" in Home: brani simili all'ultimo ascoltato ([discoverSeed]). */
    var discover: List<Song> = emptyList()
        private set
    var discoverSeed: String? = null
        private set

    /** Le playlist della scheda Playlist: prima le predefinite, poi quelle dell'utente. */
    val playlists: List<Playlist> get() = listOf(recent, fast, downloaded) + custom

    private lateinit var file: File
    private val writer = Executors.newSingleThreadExecutor()
    private val listeners = ArrayList<() -> Unit>()

    fun init(context: Context) {
        if (::file.isInitialized) return
        file = File(context.filesDir, "library.json")
        val root = runCatching { JSONObject(file.readText()) }.getOrNull() ?: JSONObject()
        fun list(key: String) = songs(root.optJSONArray(key))
        favorites = Playlist(FAVORITES, "Preferiti", list(FAVORITES), true)
        recent = Playlist(RECENT, "Recently played", list(RECENT), true)
        fast = Playlist(FAST, "Fast Picks", list(FAST), true)
        downloaded = Playlist(DOWNLOADED, "Downloaded", list(DOWNLOADED), true)
        val arr = root.optJSONArray("playlists") ?: JSONArray()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            custom.add(Playlist(o.optString("id"), o.optString("name"), songs(o.optJSONArray("songs")), false))
        }
        root.optJSONArray("favArtists")?.let { a ->
            for (i in 0 until a.length()) a.optJSONObject(i)?.let { o ->
                favoriteArtists.add(Artist(o.optString("id"), o.optString("n"), null, o.optString("th").ifEmpty { null }))
            }
        }
        discover = list("discover")
        discoverSeed = root.optString("discoverSeed").ifEmpty { null }
        migrateOldRecent(context)
    }

    fun addListener(l: () -> Unit) = listeners.add(l)

    fun get(id: String): Playlist? = when (id) {
        FAVORITES -> favorites
        else -> playlists.firstOrNull { it.id == id }
    }

    // ---- Operazioni ----

    fun isFavorite(song: Song?) = song != null && favorites.contains(song.videoId)
    fun isFavoriteArtist(id: String) = favoriteArtists.any { it.browseId == id }

    fun toggleFavoriteArtist(a: Artist) {
        if (!favoriteArtists.removeAll { it.browseId == a.browseId }) favoriteArtists.add(0, a)
        changed()
    }
    fun isFastPick(song: Song?) = song != null && fast.contains(song.videoId)

    fun toggleFavorite(song: Song) = toggle(favorites, song)
    fun toggleFastPick(song: Song) = toggle(fast, song)

    /** Brano appena ascoltato: in cima a Recently played (massimo 100). */
    fun played(song: Song) {
        recent.songs.removeAll { it.videoId == song.videoId }
        recent.songs.add(0, song)
        while (recent.songs.size > MAX_RECENT) recent.songs.removeAt(recent.songs.size - 1)
        changed()
    }

    /** Aggiunge in fondo (se non c'è già). Restituisce false se era già presente. */
    fun add(playlist: Playlist, song: Song): Boolean {
        if (playlist.contains(song.videoId)) return false
        if (playlist === favorites || playlist === fast) playlist.songs.add(0, song) else playlist.songs.add(song)
        changed()
        return true
    }

    /**
     * Sostituisce in tutte le liste i video indicati con la loro versione canzone, nella stessa
     * posizione (o li toglie se la versione è null, o se la canzone c'era già). Restituisce i sostituiti.
     */
    fun replaceAll(videos: Map<String, Song?>): Int {
        if (videos.isEmpty()) return 0
        var replaced = 0
        var touched = false
        (listOf(favorites, recent, fast, downloaded) + custom).forEach { p ->
            val list = p.songs
            var i = 0
            while (i < list.size) {
                val id = list[i].videoId
                if (id in videos) {
                    touched = true
                    val song = videos[id]
                    if (song != null && list.none { it.videoId == song.videoId }) {
                        list[i] = song
                        replaced++
                        i++
                    } else {
                        list.removeAt(i)
                    }
                } else {
                    i++
                }
            }
        }
        if (touched) changed()
        return replaced
    }

    /** Aggiunge in fondo i brani che mancano (importazione), salvando una volta sola. */
    fun importInto(playlist: Playlist, songs: List<Song>): Int {
        var added = 0
        songs.forEach { s ->
            if (!playlist.contains(s.videoId)) {
                playlist.songs.add(s)
                added++
            }
        }
        if (added > 0) changed()
        return added
    }

    fun remove(playlist: Playlist, song: Song) {
        playlist.songs.removeAll { it.videoId == song.videoId }
        changed()
    }

    fun create(name: String): Playlist {
        val p = Playlist(UUID.randomUUID().toString(), name.trim(), ArrayList(), false)
        custom.add(p)
        changed()
        return p
    }

    fun rename(playlist: Playlist, name: String) {
        if (playlist.builtIn) return
        playlist.name = name.trim()
        changed()
    }

    fun delete(playlist: Playlist) {
        if (playlist.builtIn) return // le predefinite non si eliminano
        custom.remove(playlist)
        changed()
    }

    fun setDiscover(seed: String, songs: List<Song>) {
        discoverSeed = seed
        discover = songs
        changed()
    }

    private fun toggle(playlist: Playlist, song: Song) {
        if (playlist.contains(song.videoId)) remove(playlist, song) else add(playlist, song)
    }

    // ---- Salvataggio ----

    private fun changed() {
        val json = JSONObject()
            .put(FAVORITES, toJson(favorites.songs))
            .put(RECENT, toJson(recent.songs))
            .put(FAST, toJson(fast.songs))
            .put(DOWNLOADED, toJson(downloaded.songs))
            .put("discover", toJson(discover))
            .putOpt("discoverSeed", discoverSeed)
            .put("favArtists", JSONArray().apply {
                favoriteArtists.forEach { put(JSONObject().put("id", it.browseId).put("n", it.name).putOpt("th", it.thumb)) }
            })
            .put("playlists", JSONArray().apply {
                custom.forEach { put(JSONObject().put("id", it.id).put("name", it.name).put("songs", toJson(it.songs))) }
            })
            .toString()
        writer.execute {
            // scrittura sicura: file temporaneo poi rinomina
            val tmp = File(file.parentFile, "library.tmp")
            tmp.writeText(json)
            tmp.renameTo(file)
        }
        Net.main.post { listeners.toList().forEach { it() } }
    }

    private fun toJson(songs: List<Song>) = JSONArray().apply { songs.forEach { put(it.toJson()) } }

    private fun songs(arr: JSONArray?): MutableList<Song> {
        val out = ArrayList<Song>()
        if (arr == null) return out
        for (i in 0 until arr.length()) {
            arr.optJSONObject(i)?.let { o -> runCatching { Song.fromJson(o) }.getOrNull()?.let(out::add) }
        }
        return out
    }

    /** La versione precedente salvava gli ascolti recenti nelle preferenze: li sposto qui. */
    private fun migrateOldRecent(context: Context) {
        val prefs = context.getSharedPreferences("library", Context.MODE_PRIVATE)
        val old = prefs.getString("recent", null) ?: return
        if (recent.songs.isEmpty()) recent.songs.addAll(songs(runCatching { JSONArray(old) }.getOrNull()))
        prefs.edit().remove("recent").apply()
        changed()
    }

    private const val MAX_RECENT = 100
}
