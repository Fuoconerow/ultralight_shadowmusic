package com.fuoconerow.shadowmusic.library

import android.content.Context
import android.net.Uri
import com.fuoconerow.shadowmusic.net.Song
import org.json.JSONArray
import org.json.JSONObject

/**
 * "Esporta tutto": Preferiti, Fast Picks e playlist in un unico file JSON nella cartella
 * Download/ShadowMusic (da Android 10 senza permessi; prima si sceglie dove salvarlo).
 * Ogni lista usa lo stesso formato dei file della vecchia app (playlistInfo + songs),
 * così il file si potrà rileggere con lo stesso importatore.
 */
object LibraryExport {
    class Result(val favorites: Int, val fast: Int, val playlists: Int)

    const val FOLDER = "ShadowMusic"

    /** Nome del file, es. "ShadowMusic-2026-12-12_1125.json" (data e ora: ogni export è un file nuovo). */
    fun suggestedName(): String =
        "ShadowMusic-" + java.text.SimpleDateFormat("yyyy-MM-dd_HHmm", java.util.Locale.ROOT).format(java.util.Date()) + ".json"

    /** Download/ShadowMusic: dove si salva e da dove parte la scelta della cartella per importare. */
    val folderUri: Uri = android.provider.DocumentsContract.buildDocumentUri(
        "com.android.externalstorage.documents", "primary:Download/$FOLDER")

    /** Da Android 10: salva direttamente in Download/ShadowMusic, senza permessi (in background). */
    @android.annotation.TargetApi(29)
    fun writeToDownloads(context: Context, content: String) {
        val values = android.content.ContentValues().apply {
            put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, suggestedName())
            put(android.provider.MediaStore.MediaColumns.MIME_TYPE, "application/json")
            put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH, "Download/$FOLDER")
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)!!
        resolver.openOutputStream(uri)!!.bufferedWriter().use { it.write(content) }
    }

    /** Prepara il contenuto (sul thread principale: legge la libreria). */
    fun build(): Pair<String, Result> {
        val lists = JSONArray()
        lists.put(list("LIBFAV", "Preferiti", Library.favorites.songs))
        lists.put(list("FASTPICKS", "Fast Picks", Library.fast.songs))
        Library.custom.forEach { lists.put(list(it.id, it.name, it.songs)) }
        val json = JSONObject()
            .put("app", "Shadow Music")
            .put("format", 1)
            .put("exportDate", java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", java.util.Locale.ROOT).format(java.util.Date()))
            .put("lists", lists)
        return json.toString() to Result(Library.favorites.songs.size, Library.fast.songs.size, Library.custom.size)
    }

    /** Scrive nel file scelto dall'utente (in background). */
    fun write(context: Context, uri: Uri, content: String) {
        context.contentResolver.openOutputStream(uri, "wt")!!.bufferedWriter().use { it.write(content) }
    }

    private fun list(id: String, title: String, songs: List<Song>) = JSONObject()
        .put("playlistInfo", JSONObject().put("playlistId", id).put("title", title))
        .put("songs", JSONArray().apply { songs.forEach { put(song(it)) } })

    /** Brano nel formato della vecchia app: id, titolo, artisti, album, durata, copertina. */
    private fun song(s: Song) = JSONObject()
        .put("videoId", s.videoId)
        .put("title", s.title)
        .put("artists", JSONArray().apply {
            // il primo artista ha l'id per la sua pagina; gli altri solo il nome
            s.artists.split(", ").filter { it.isNotBlank() }.forEachIndexed { i, name ->
                put(JSONObject().put("name", name).putOpt("id", if (i == 0) s.artistId else null))
            }
        })
        .putOpt("album", s.album?.let { JSONObject().put("name", it).putOpt("id", s.albumId) })
        .putOpt("length", s.duration)
        .put("thumbnails", JSONArray().apply { s.thumb?.let { put(JSONObject().put("url", it)) } })
}
