package com.fuoconerow.shadowmusic.net

import org.json.JSONObject

/**
 * Un brano audio (mai video). Con [kind] anche un episodio di podcast o una stazione radio:
 * la radio ha l'indirizzo del flusso in [url] e l'id "radio:<uuid>".
 */
class Song(
    val videoId: String,
    val title: String,
    val artists: String,
    /** Primo artista del brano (nome e id), per collegarlo alla sua pagina. */
    val artistName: String,
    val artistId: String?,
    val album: String?,
    val albumId: String?,
    val duration: String?,
    val thumb: String?,
    val kind: Int = SONG,
    val url: String? = null,
) {
    val isSong: Boolean get() = kind == SONG
    val isRadio: Boolean get() = kind == RADIO
    val isEpisode: Boolean get() = kind == EPISODE || isAudiobook
    val isAudiobook: Boolean get() = kind == AUDIOBOOK

    /** "Artista • Album • 3:45" */
    val subtitle: String get() = listOfNotNull(artists.ifEmpty { null }, album, duration).joinToString(" • ")

    /** Copertina grande per il player (le miniature Google accettano la dimensione nell'URL). */
    val bigThumb: String? get() = thumb?.replace(SIZE, "=w544-h544")

    fun toJson(): JSONObject = JSONObject()
        .put("id", videoId).put("t", title).put("a", artists).put("an", artistName)
        .putOpt("ai", artistId).putOpt("al", album).putOpt("ali", albumId)
        .putOpt("d", duration).putOpt("th", thumb)
        .apply { if (kind != SONG) put("k", kind) }.putOpt("u", url)

    companion object {
        const val SONG = 0
        const val EPISODE = 1
        const val RADIO = 2
        const val AUDIOBOOK = 3
        private val SIZE = Regex("=w\\d+-h\\d+")

        fun fromJson(o: JSONObject) = Song(
            videoId = o.getString("id"),
            title = o.optString("t"),
            artists = o.optString("a"),
            artistName = o.optString("an"),
            artistId = o.optString("ai").ifEmpty { null },
            album = o.optString("al").ifEmpty { null },
            albumId = o.optString("ali").ifEmpty { null },
            duration = o.optString("d").ifEmpty { null },
            thumb = o.optString("th").ifEmpty { null },
            kind = o.optInt("k", SONG),
            url = o.optString("u").ifEmpty { null },
        )
    }
}

/** Un podcast di YouTube (browseId "MPSP…"). */
class Podcast(val browseId: String, val title: String, val author: String, val thumb: String?) {
    fun toJson(): JSONObject = JSONObject().put("id", browseId).put("t", title).put("a", author).putOpt("th", thumb)

    companion object {
        fun fromJson(o: JSONObject) = Podcast(o.getString("id"), o.optString("t"), o.optString("a"), o.optString("th").ifEmpty { null })
    }
}

/** Pagina di un podcast: intestazione ed episodi (gli episodi sono Song con kind EPISODE). */
class PodcastPage(val podcast: Podcast, val description: String?, val episodes: List<Song>, val next: String?)

class Artist(
    val browseId: String,
    val name: String,
    val subtitle: String?,
    val thumb: String?,
)

/** Una pagina di risultati + il token per chiedere la successiva (null = finiti). */
class Page<T>(val items: List<T>, val next: String?)

/** Album/singolo o artista mostrato come riquadro in un carosello. */
class Card(val browseId: String, val title: String, val subtitle: String, val thumb: String?, val isArtist: Boolean)

/** Sezione a carosello della pagina artista ("Album", "Singoli ed EP", "Ai fan potrebbe anche piacere"). */
class CardSection(
    val title: String,
    val cards: List<Card>,
    /** Discografia completa ("Mostra altri" di Album, Singoli ed EP): browseId e params. */
    val moreId: String? = null,
    val moreParams: String? = null,
)

class ArtistPage(
    val name: String,
    val bio: String?,
    val banner: String?,
    val topSongs: List<Song>,
    val sections: List<CardSection>,
    /** Playlist con tutti i brani più ascoltati (YouTube ne mostra 5 nella pagina). */
    val topAllId: String? = null,
)

/** Un mood o genere di YouTube Music ("Relax", "Rock"…): [params] apre la sua pagina. */
class Mood(val title: String, val params: String, val color: Int)

/** "Mood e momenti" oppure "Generi". */
class MoodGroup(val title: String, val moods: List<Mood>)

class AlbumPage(
    val title: String,
    val artist: String,
    val artistId: String?,
    /** es. "Album • 2014" */
    val subtitle: String,
    val cover: String?,
    val tracks: List<Song>,
)
