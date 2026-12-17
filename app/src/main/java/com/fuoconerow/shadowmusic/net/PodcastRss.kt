package com.fuoconerow.shadowmusic.net

import android.util.Xml
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Locale

/**
 * Podcast "classici" dai feed RSS (lo standard di Spotify, Apple, Spreaker…): tutti gli
 * episodi, ognuno col suo mp3. I feed si trovano con la ricerca pubblica di Apple
 * (niente account né chiavi). Il podcast ha id "rss:<indirizzo del feed>"; gli episodi sono
 * Song EPISODE con l'mp3 in url e id "rss:<hash>" (stabile, per ricordare dove ci si è fermati).
 * Gli episodi di YouTube restano gestiti da [YtMusic].
 */
object PodcastRss {
    const val PREFIX = "rss:"

    fun isRss(id: String) = id.startsWith(PREFIX)

    /** Pagina di un podcast, da YouTube o dal feed RSS. */
    fun load(id: String): PodcastPage = if (isRss(id)) page(id) else YtMusic.podcast(id)

    /** Podcast dalla ricerca di Apple (italiani prima). */
    fun search(term: String, limit: Int = 15): List<Podcast> {
        val q = URLEncoder.encode(term.trim(), "UTF-8")
        val c = Net.open("https://itunes.apple.com/search?media=podcast&country=IT&limit=$limit&term=$q")
        val text = try {
            c.inputStream.bufferedReader().use { it.readText() }
        } finally {
            c.disconnect()
        }
        val arr = JSONObject(text).optJSONArray("results") ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val feed = o.optString("feedUrl").ifEmpty { return@mapNotNull null }
            Podcast(PREFIX + feed, o.optString("collectionName"), o.optString("artistName"),
                o.optString("artworkUrl600").ifEmpty { o.optString("artworkUrl100") }.ifEmpty { null })
        }
    }

    /** Il feed: intestazione e tutti gli episodi (dal più recente, come nei feed). */
    private fun page(id: String): PodcastPage {
        val c = Net.open(id.removePrefix(PREFIX))
        try {
            val parser = Xml.newPullParser()
            parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
            parser.setInput(c.inputStream, null)
            return parse(id, parser)
        } finally {
            c.disconnect()
        }
    }

    private class Item {
        var title = ""
        var url: String? = null
        var date: String? = null
        var duration: String? = null
        var image: String? = null
        var guid: String? = null
    }

    private fun parse(id: String, p: XmlPullParser): PodcastPage {
        var title = ""
        var author = ""
        var description: String? = null
        var image: String? = null
        val items = ArrayList<Item>()
        var item: Item? = null
        var tag = ""
        var event = p.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> {
                    tag = p.name
                    when (tag) {
                        "item" -> item = Item()
                        "enclosure" -> item?.url = p.getAttributeValue(null, "url")
                        "itunes:image" -> {
                            val href = p.getAttributeValue(null, "href")
                            if (item != null) item.image = href else if (image == null) image = href
                        }
                    }
                }
                XmlPullParser.TEXT, XmlPullParser.CDSECT -> {
                    val t = p.text?.trim().orEmpty()
                    if (t.isNotEmpty()) {
                        val it = item
                        if (it != null) when (tag) {
                            "title" -> if (it.title.isEmpty()) it.title = t
                            "pubDate" -> it.date = date(t)
                            "itunes:duration" -> it.duration = duration(t)
                            "guid" -> it.guid = t
                        } else when (tag) {
                            "title" -> if (title.isEmpty()) title = t
                            "itunes:author" -> if (author.isEmpty()) author = t
                            "description", "itunes:summary" -> if (description == null) description = t.replace(Regex("<[^>]+>"), "")
                            "url" -> if (image == null) image = t
                        }
                    }
                }
                XmlPullParser.END_TAG -> {
                    if (p.name == "item") {
                        item?.takeIf { it.url != null }?.let(items::add)
                        item = null
                    }
                    tag = ""
                }
            }
            event = p.next()
        }
        val podcast = Podcast(id, title, author, image)
        val episodes = items.map { e ->
            Song(
                videoId = PREFIX + (e.guid ?: e.url!!).hashCode().toUInt().toString(16),
                title = e.title,
                artists = title,
                artistName = author,
                artistId = null,
                album = e.date,
                albumId = id,
                duration = e.duration,
                thumb = e.image ?: image,
                kind = Song.EPISODE,
                url = e.url,
            )
        }
        return PodcastPage(podcast, description, episodes, null)
    }

    private val RFC822 = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss Z", Locale.US)
    private val OUT = SimpleDateFormat("d MMM yyyy", Locale.ITALIAN)

    /** "Tue, 02 Dec 2025 05:00:00 +0000" -> "2 dic 2025". */
    private fun date(t: String): String? =
        runCatching { OUT.format(RFC822.parse(t)!!).replace(".", "") }.getOrNull()

    /** "4123", "1:08:43" o "08:43" -> "1 h 8 min" / "8 min" (come quelle di YouTube). */
    private fun duration(t: String): String? {
        val parts = t.split(':').mapNotNull { it.trim().toIntOrNull() }
        val sec = when (parts.size) {
            1 -> parts[0]
            2 -> parts[0] * 60 + parts[1]
            3 -> parts[0] * 3600 + parts[1] * 60 + parts[2]
            else -> return null
        }
        val h = sec / 3600
        val m = (sec % 3600) / 60
        return if (h > 0) "$h h $m min" else if (m > 0) "$m min" else "$sec s"
    }
}
