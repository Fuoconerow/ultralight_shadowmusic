package com.fuoconerow.shadowmusic.net

import org.json.JSONArray
import java.io.IOException
import java.net.URLEncoder

/**
 * Stazioni radio vere da radio-browser.info (elenco libero, niente account né chiavi).
 * Si chiedono solo poche stazioni alla volta (le più ascoltate, o quelle cercate):
 * la vecchia app ne scaricava 1000 insieme (1,1 MB) e per questo era lenta.
 * Non si inviano i "clic" di ascolto che il servizio offre.
 * Ogni stazione diventa una Song di tipo RADIO (id "radio:<uuid>", flusso in url).
 */
object RadioBrowser {
    /** Server del servizio: se uno non risponde si prova il successivo. */
    private val SERVERS = listOf("de1", "nl1", "at1", "de2")
    @Volatile private var working = SERVERS.first()

    /** Le stazioni più ascoltate di un paese. */
    fun top(countryCode: String = "IT", limit: Int = 60): List<Song> =
        get("stations/search?countrycode=$countryCode&order=clickcount&reverse=true&limit=$limit&hidebroken=true")

    /** Stazioni per nome (prima quelle italiane, poi le altre). */
    fun search(name: String, limit: Int = 40): List<Song> {
        val q = URLEncoder.encode(name.trim(), "UTF-8")
        val it = get("stations/search?name=$q&countrycode=IT&order=clickcount&reverse=true&limit=$limit&hidebroken=true")
        if (it.size >= 10) return it
        val all = get("stations/search?name=$q&order=clickcount&reverse=true&limit=$limit&hidebroken=true")
        val seen = it.mapTo(HashSet()) { s -> s.videoId }
        return it + all.filter { s -> seen.add(s.videoId) }
    }

    private fun get(path: String): List<Song> {
        val order = listOf(working) + SERVERS.filter { it != working }
        var last: Exception? = null
        for (server in order) {
            try {
                val c = Net.open("https://$server.api.radio-browser.info/json/$path")
                try {
                    if (c.responseCode != 200) throw IOException("HTTP ${c.responseCode}")
                    val text = c.inputStream.bufferedReader().use { it.readText() }
                    working = server
                    return parse(JSONArray(text))
                } finally {
                    c.disconnect()
                }
            } catch (e: Exception) {
                last = e
            }
        }
        throw last ?: IOException("Radio non disponibili")
    }

    private fun parse(arr: JSONArray): List<Song> {
        val seen = HashSet<String>()
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val url = o.optString("url_resolved").ifEmpty { o.optString("url") }
            val name = o.optString("name").trim()
            if (url.isEmpty() || name.isEmpty()) return@mapNotNull null
            // la stessa stazione compare spesso più volte con flussi diversi: una sola
            if (!seen.add(name.lowercase())) return@mapNotNull null
            val tags = o.optString("tags").split(',').map { it.trim() }.filter { it.isNotEmpty() }.take(3)
            val bitrate = o.optInt("bitrate").takeIf { it > 0 }?.let { "$it kbps" }
            Song(
                videoId = "radio:" + o.optString("stationuuid"),
                title = name,
                artists = tags.joinToString(", ").ifEmpty { o.optString("country") },
                artistName = "",
                artistId = null,
                album = null,
                albumId = null,
                duration = bitrate,
                thumb = o.optString("favicon").takeIf { it.startsWith("http") },
                kind = Song.RADIO,
                url = url,
            )
        }
    }
}
