package com.fuoconerow.shadowmusic.net

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.Locale

/**
 * Ricerca su YouTube Music tramite la sua API web pubblica (youtubei/v1/search).
 *
 * Leggera: l'header X-Goog-FieldMask fa restituire al server solo i campi che usiamo
 *   (~2,7 KB compressi invece di ~10 KB per 20 brani).
 * Anonima: nessun cookie, visitor-id, chiave API o account; ogni richiesta è indipendente.
 * Solo brani: il filtro "canzoni" restituisce esclusivamente tracce audio, mai video.
 */
object YtMusic {
    private const val SEARCH_URL = "https://music.youtube.com/youtubei/v1/search?prettyPrint=false"
    private const val SUGGEST_URL = "https://music.youtube.com/youtubei/v1/music/get_search_suggestions?prettyPrint=false"
    private const val SUGGEST_MASK =
        "contents.searchSuggestionsSectionRenderer.contents.searchSuggestionRenderer.navigationEndpoint.searchEndpoint.query"
    private const val CLIENT_NAME = "WEB_REMIX"
    private const val CLIENT_VERSION = "1.20241127.01.00"

    // Filtri di ricerca di YouTube Music
    private const val FILTER_SONGS = "EgWKAQIIAWoMEA4QChADEAQQCRAF"
    private const val FILTER_ARTISTS = "EgWKAQIgAWoMEA4QChADEAQQCRAF"
    private const val FILTER_ALBUMS = "EgWKAQIYAWoMEA4QChADEAQQCRAF"
    private const val FILTER_PODCASTS = "EgWKAQJQAWoKEAkQBRAKEAMQBA%3D%3D"

    // Campi richiesti al server (tutto il resto non viene nemmeno trasmesso)
    private const val ITEM = "musicResponsiveListItemRenderer(" +
        "flexColumns.musicResponsiveListItemFlexColumnRenderer.text.runs(text,navigationEndpoint.browseEndpoint.browseId)," +
        "thumbnail.musicThumbnailRenderer.thumbnail.thumbnails.url," +
        "playlistItemData.videoId," +
        "navigationEndpoint.browseEndpoint.browseId)"
    private const val SHELF = "contents.$ITEM,continuations.nextContinuationData.continuation"
    private const val FIELD_MASK =
        "contents.tabbedSearchResultsRenderer.tabs.tabRenderer.content.sectionListRenderer.contents.musicShelfRenderer($SHELF)," +
            "continuationContents.musicShelfContinuation($SHELF)"

    // Flusso audio: client che restituiscono link AAC diretti (niente firme da decifrare)
    private const val PLAYER_URL = "https://www.youtube.com/youtubei/v1/player?prettyPrint=false"
    private const val PLAYER_MASK = "playabilityStatus(status,reason),streamingData.adaptiveFormats(itag,url,contentLength)"
    private const val ITAG_AAC_128 = 140
    private const val ITAG_AAC_48 = 139

    // Coda automatica ("radio" del brano)
    private const val NEXT_URL = "https://music.youtube.com/youtubei/v1/next?prettyPrint=false"
    private const val NEXT_MASK =
        "contents.singleColumnMusicWatchNextResultsRenderer.tabbedRenderer.watchNextTabbedResultsRenderer.tabs" +
            ".tabRenderer.content.musicQueueRenderer.content.playlistPanelRenderer.contents.playlistPanelVideoRenderer(" +
            "videoId,title.runs.text,longBylineText.runs(text,navigationEndpoint.browseEndpoint.browseId)," +
            "thumbnail.thumbnails.url,lengthText.runs.text," +
            "navigationEndpoint.watchEndpoint.watchEndpointMusicSupportedConfigs.watchEndpointMusicConfig.musicVideoType)"

    // Tipo di un brano (~0,25 KB): canzone (ATV) o video (OMV ufficiale, UGC caricato da utenti)
    private const val TYPE_MASK =
        "contents.singleColumnMusicWatchNextResultsRenderer.tabbedRenderer.watchNextTabbedResultsRenderer.tabs" +
            ".tabRenderer.content.musicQueueRenderer.content.playlistPanelRenderer.contents.playlistPanelVideoRenderer(" +
            "videoId,navigationEndpoint.watchEndpoint.watchEndpointMusicSupportedConfigs.watchEndpointMusicConfig.musicVideoType)"

    // Pagine artista e album (endpoint "browse"), ridotte con la maschera dei campi:
    // artista ~9 KB invece di ~29 KB, album <1 KB invece di ~12 KB
    private const val BROWSE_URL = "https://music.youtube.com/youtubei/v1/browse?prettyPrint=false"
    private const val LIST_ITEM = "musicResponsiveListItemRenderer(" +
        "flexColumns.musicResponsiveListItemFlexColumnRenderer.text.runs(text,navigationEndpoint.browseEndpoint.browseId)," +
        "thumbnail.musicThumbnailRenderer.thumbnail.thumbnails.url,playlistItemData.videoId," +
        "fixedColumns.musicResponsiveListItemFixedColumnRenderer.text.runs.text)"
    private const val TWO_ROW = "musicTwoRowItemRenderer(title.runs.text,subtitle.runs.text," +
        "thumbnailRenderer.musicThumbnailRenderer.thumbnail.thumbnails.url," +
        "navigationEndpoint.browseEndpoint(browseId,browseEndpointContextSupportedConfigs.browseEndpointContextMusicConfig.pageType))"
    private const val ARTIST_MASK =
        "header.musicImmersiveHeaderRenderer(title.runs.text,description.runs.text,thumbnail.musicThumbnailRenderer.thumbnail.thumbnails.url)," +
            "header.musicVisualHeaderRenderer(title.runs.text,thumbnail.musicThumbnailRenderer.thumbnail.thumbnails.url)," +
            "contents.singleColumnBrowseResultsRenderer.tabs.tabRenderer.content.sectionListRenderer.contents(" +
            "musicShelfRenderer(title.runs.text,bottomEndpoint.browseEndpoint.browseId,contents.$LIST_ITEM)," +
            "musicCarouselShelfRenderer(header.musicCarouselShelfBasicHeaderRenderer(title.runs.text," +
            "moreContentButton.buttonRenderer.navigationEndpoint.browseEndpoint(browseId,params," +
            "browseEndpointContextSupportedConfigs.browseEndpointContextMusicConfig.pageType)),contents.$TWO_ROW)," +
            "musicDescriptionShelfRenderer.description.runs.text)"
    private const val DISCOGRAPHY_MASK = "contents.singleColumnBrowseResultsRenderer.tabs.tabRenderer.content" +
        ".sectionListRenderer.contents.gridRenderer.items.$TWO_ROW"
    private const val ALBUM_MASK = "contents.twoColumnBrowseResultsRenderer(" +
        "tabs.tabRenderer.content.sectionListRenderer.contents.musicResponsiveHeaderRenderer(" +
        "title.runs.text,subtitle.runs.text,straplineTextOne.runs(text,navigationEndpoint.browseEndpoint.browseId)," +
        "thumbnail.musicThumbnailRenderer.thumbnail.thumbnails.url)," +
        "secondaryContents.sectionListRenderer.contents.musicShelfRenderer.contents.$LIST_ITEM)"
    // Mood e generi: elenco (~1 KB), pagina di una categoria (~33 KB), playlist (~11 KB)
    private const val MOODS_MASK = "contents.singleColumnBrowseResultsRenderer.tabs.tabRenderer.content.sectionListRenderer" +
        ".contents.gridRenderer(header.gridHeaderRenderer.title.runs.text,items.musicNavigationButtonRenderer(" +
        "buttonText.runs.text,solid.leftStripeColor,clickCommand.browseEndpoint.params))"
    private const val CATEGORY_MASK = "contents.singleColumnBrowseResultsRenderer.tabs.tabRenderer.content.sectionListRenderer" +
        ".contents(musicCarouselShelfRenderer(header.musicCarouselShelfBasicHeaderRenderer.title.runs.text,contents.$TWO_ROW)," +
        "gridRenderer(header.gridHeaderRenderer.title.runs.text,items.$TWO_ROW))"
    private const val PLAYLIST_MASK = "contents.twoColumnBrowseResultsRenderer(" +
        "tabs.tabRenderer.content.sectionListRenderer.contents.musicResponsiveHeaderRenderer(" +
        "title.runs.text,subtitle.runs.text,thumbnail.musicThumbnailRenderer.thumbnail.thumbnails.url)," +
        "secondaryContents.sectionListRenderer.contents.musicPlaylistShelfRenderer.contents.$LIST_ITEM)"
    // Podcast: pagina con intestazione ed episodi, e gli episodi successivi
    private const val EPISODE = "musicMultiRowListItemRenderer(title.runs.text,subtitle.runs.text,description.runs.text," +
        "thumbnail.musicThumbnailRenderer.thumbnail.thumbnails.url,onTap.watchEndpoint.videoId," +
        "playbackProgress.musicPlaybackProgressRenderer.durationText.runs.text)"
    private const val PODCAST_MASK = "contents.twoColumnBrowseResultsRenderer(" +
        "tabs.tabRenderer.content.sectionListRenderer.contents.musicResponsiveHeaderRenderer(" +
        "title.runs.text,straplineTextOne.runs.text,description.musicDescriptionShelfRenderer.description.runs.text," +
        "thumbnail.musicThumbnailRenderer.thumbnail.thumbnails.url)," +
        "secondaryContents.sectionListRenderer.contents.musicShelfRenderer(contents.$EPISODE," +
        "continuations.nextContinuationData.continuation))"
    private const val MORE_EPISODES_MASK =
        "continuationContents.musicShelfContinuation(contents.$EPISODE,continuations.nextContinuationData.continuation)"
    private val SIZE = Regex("=w\\d+-h\\d+")

    private val DURATION = Regex("""^\d{1,2}(:\d{2}){1,2}$""")

    fun searchSongs(query: String): Page<Song> =
        parseSongs(shelf(post(body().put("query", query).put("params", FILTER_SONGS))))

    /** Pagina successiva di brani, dal token di quella precedente. */
    fun moreSongs(token: String): Page<Song> =
        parseSongs(shelf(post(body().put("continuation", token))))

    fun searchArtists(query: String): List<Artist> {
        val shelf = shelf(post(body().put("query", query).put("params", FILTER_ARTISTS))) ?: return emptyList()
        return items(shelf).mapNotNull { r ->
            val id = r.optJSONObject("navigationEndpoint")?.optJSONObject("browseEndpoint")
                ?.optString("browseId").orEmpty()
            if (id.isEmpty()) return@mapNotNull null
            val cols = r.optJSONArray("flexColumns")
            val sub = runs(cols, 1)
            Artist(
                browseId = id,
                name = runs(cols, 0).joinToString("") { it.optString("text") },
                // es. "Artista • 49 Mln ascoltatori mensili" -> teniamo l'ultima parte
                subtitle = sub.lastOrNull()?.optString("text")?.takeIf { sub.size > 1 },
                thumb = thumb(r),
            )
        }
    }

    /** Suggerimenti di ricerca per il testo digitato (~150 byte a richiesta). */
    fun suggestions(input: String): List<String> {
        val root = post(SUGGEST_URL, SUGGEST_MASK, body().put("input", input))
        val out = ArrayList<String>()
        val sections = root.optJSONArray("contents") ?: return out
        for (i in 0 until sections.length()) {
            val items = sections.optJSONObject(i)?.optJSONObject("searchSuggestionsSectionRenderer")
                ?.optJSONArray("contents") ?: continue
            for (j in 0 until items.length()) {
                items.optJSONObject(j)?.optJSONObject("searchSuggestionRenderer")
                    ?.optJSONObject("navigationEndpoint")?.optJSONObject("searchEndpoint")
                    ?.optString("query")?.takeIf { it.isNotBlank() }?.let(out::add)
            }
        }
        return out
    }

    /** Link diretto al file audio (AAC in MP4) e la sua dimensione in byte. */
    class AudioStream(val url: String, val size: Long)

    /** Il brano non si può riprodurre (rimosso, accesso richiesto, blocco nel paese…). */
    class UnplayableException(message: String) : IOException(message)

    /**
     * Client di YouTube che danno link audio diretti senza account. Vengono provati in ordine,
     * partendo dall'ultimo che ha funzionato ([preferredClient]). Se YouTube ne blocca uno,
     * si passa da soli al successivo. Per aggiornarli basta modificare questa lista.
     */
    private class PlayerClient(val name: String, val ua: String, val fields: Map<String, Any>)

    private val PLAYER_CLIENTS = listOf(
        PlayerClient(
            "IOS_PRODUCER", "com.google.ios.youtubeproducer/0.147.945 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)",
            mapOf("clientVersion" to "0.147.945", "deviceMake" to "Apple", "deviceModel" to "iPhone16,2",
                "osName" to "iPhone", "osVersion" to "18.3.2.22D82"),
        ),
        PlayerClient(
            "IOS", "com.google.ios.youtube/20.10.4 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)",
            mapOf("clientVersion" to "20.10.4", "deviceMake" to "Apple", "deviceModel" to "iPhone16,2",
                "osName" to "iPhone", "osVersion" to "18.3.2.22D82"),
        ),
        PlayerClient(
            "ANDROID", "com.google.android.youtube/20.10.38 (Linux; U; Android 11) gzip",
            mapOf("clientVersion" to "20.10.38", "androidSdkVersion" to 30, "osName" to "Android", "osVersion" to "11"),
        ),
    )

    /** Ultimo client che ha funzionato (salvato dall'app tra un avvio e l'altro). */
    @Volatile var preferredClient: String = PLAYER_CLIENTS.first().name

    /** Chiamato quando il client funzionante cambia, per salvarlo. */
    var onClientChanged: ((String) -> Unit)? = null

    fun audio(videoId: String, lowQuality: Boolean = false): AudioStream {
        val ordered = PLAYER_CLIENTS.sortedBy { if (it.name == preferredClient) 0 else 1 }
        val problems = ArrayList<String>()
        var songSpecific = 0
        for (client in ordered) {
            val result = runCatching { audioFrom(client, videoId, lowQuality) }
            result.getOrNull()?.let { stream ->
                if (client.name != preferredClient) {
                    preferredClient = client.name
                    onClientChanged?.invoke(client.name)
                }
                return stream
            }
            val e = result.exceptionOrNull()
            if (e is UnplayableException) songSpecific++
            problems.add("${client.name}: ${e?.message}")
        }
        // tutti i client dicono che il brano non è disponibile: è il brano, non un blocco
        if (songSpecific == ordered.size) throw UnplayableException("Brano non disponibile")
        throw IOException("Impossibile ottenere l'audio (${problems.joinToString("; ")})")
    }

    private fun audioFrom(client: PlayerClient, videoId: String, lowQuality: Boolean): AudioStream {
        val ctx = JSONObject().put("clientName", client.name)
        client.fields.forEach { (k, v) -> ctx.put(k, v) }
        ctx.put("hl", "en").put("timeZone", "UTC").put("utcOffsetMinutes", 0)
        val body = JSONObject()
            .put("context", JSONObject().put("client", ctx))
            .put("videoId", videoId)
            .put("contentCheckOk", true)
            .put("racyCheckOk", true)
        val root = post(PLAYER_URL, PLAYER_MASK, body, client.ua)
        val ps = root.optJSONObject("playabilityStatus")
        when (val status = ps?.optString("status")) {
            "OK" -> Unit
            "UNPLAYABLE", "ERROR", "LOGIN_REQUIRED" ->
                throw UnplayableException(ps.optString("reason").ifEmpty { status })
            else -> throw IOException("$status ${ps?.optString("reason").orEmpty()}") // es. client bloccato
        }
        val formats = root.optJSONObject("streamingData")?.optJSONArray("adaptiveFormats")
            ?: throw IOException("Nessun formato audio")
        val byItag = (0 until formats.length()).mapNotNull { formats.optJSONObject(it) }
            .filter { it.optString("url").isNotEmpty() && it.optString("contentLength").isNotEmpty() }
            .associateBy { it.optInt("itag") }
        val order = if (lowQuality) listOf(ITAG_AAC_48, ITAG_AAC_128) else listOf(ITAG_AAC_128, ITAG_AAC_48)
        val f = order.firstNotNullOfOrNull { byItag[it] } ?: throw IOException("Nessun audio AAC")
        val stream = AudioStream(f.getString("url"), f.getString("contentLength").toLong())
        verify(stream)
        return stream
    }

    /**
     * Alcuni client danno link validi solo per l'inizio del file (poi YouTube risponde 403):
     * prima di accettare il link scarico 1 KB dalla fine. Così il brano non si interrompe a metà.
     */
    private fun verify(stream: AudioStream) {
        val c = Net.open(stream.url)
        try {
            val start = (stream.size - 1024).coerceAtLeast(0)
            c.setRequestProperty("Range", "bytes=$start-${stream.size - 1}")
            val code = c.responseCode
            if (code !in 200..299) throw IOException("link incompleto (HTTP $code)")
            c.inputStream.use { it.readBytes() }
        } finally {
            c.disconnect()
        }
    }

    /** Coda automatica: brani simili a [videoId] (il primo è il brano stesso). */
    /** true se è un video (ufficiale o caricato da utenti), false se è una canzone, null se non si sa. */
    fun isVideo(videoId: String): Boolean? {
        val root = post(NEXT_URL, TYPE_MASK, body().put("videoId", videoId).put("isAudioOnly", true))
        val items = root.optJSONObject("contents")?.optJSONObject("singleColumnMusicWatchNextResultsRenderer")
            ?.optJSONObject("tabbedRenderer")?.optJSONObject("watchNextTabbedResultsRenderer")?.optJSONArray("tabs")
            ?.optJSONObject(0)?.optJSONObject("tabRenderer")?.optJSONObject("content")?.optJSONObject("musicQueueRenderer")
            ?.optJSONObject("content")?.optJSONObject("playlistPanelRenderer")?.optJSONArray("contents") ?: return null
        for (i in 0 until items.length()) {
            val p = items.optJSONObject(i)?.optJSONObject("playlistPanelVideoRenderer") ?: continue
            if (p.optString("videoId") != videoId) continue
            val type = p.optJSONObject("navigationEndpoint")?.optJSONObject("watchEndpoint")
                ?.optJSONObject("watchEndpointMusicSupportedConfigs")?.optJSONObject("watchEndpointMusicConfig")
                ?.optString("musicVideoType") ?: return null
            return type != "MUSIC_VIDEO_TYPE_ATV"
        }
        return null
    }

    fun radio(videoId: String): List<Song> {
        val body = body()
            .put("videoId", videoId)
            .put("playlistId", "RDAMVM$videoId")
            .put("isAudioOnly", true)
            .put("params", "wAEB")
        val root = post(NEXT_URL, NEXT_MASK, body)
        val items = root.optJSONObject("contents")
            ?.optJSONObject("singleColumnMusicWatchNextResultsRenderer")?.optJSONObject("tabbedRenderer")
            ?.optJSONObject("watchNextTabbedResultsRenderer")?.optJSONArray("tabs")?.optJSONObject(0)
            ?.optJSONObject("tabRenderer")?.optJSONObject("content")?.optJSONObject("musicQueueRenderer")
            ?.optJSONObject("content")?.optJSONObject("playlistPanelRenderer")?.optJSONArray("contents")
            ?: return emptyList()
        return (0 until items.length()).mapNotNull { i ->
            val r = items.optJSONObject(i)?.optJSONObject("playlistPanelVideoRenderer") ?: return@mapNotNull null
            val id = r.optString("videoId").ifEmpty { return@mapNotNull null }
            // solo canzoni: i video (ufficiali o caricati da utenti) restano fuori dalla coda
            val type = r.optJSONObject("navigationEndpoint")?.optJSONObject("watchEndpoint")
                ?.optJSONObject("watchEndpointMusicSupportedConfigs")?.optJSONObject("watchEndpointMusicConfig")
                ?.optString("musicVideoType")
            if (type != null && type.isNotEmpty() && type != "MUSIC_VIDEO_TYPE_ATV") return@mapNotNull null
            val title = textOf(r.optJSONObject("title"))
            val info = cleanRuns(r.optJSONObject("longBylineText")?.optJSONArray("runs"))
            val duration = r.optJSONObject("lengthText")?.optJSONArray("runs")?.optJSONObject(0)?.optString("text")
            val thumbs = r.optJSONObject("thumbnail")?.optJSONArray("thumbnails")
            song(id, title, info, duration, thumbs?.optJSONObject(thumbs.length() - 1)?.optString("url"))
        }
    }

    /** Pagina artista: bio, foto, brani più ascoltati, album, singoli, artisti simili. */
    fun artist(browseId: String): ArtistPage {
        val root = post(BROWSE_URL, ARTIST_MASK, body().put("browseId", browseId))
        val header = root.optJSONObject("header")
        val h = header?.optJSONObject("musicImmersiveHeaderRenderer") ?: header?.optJSONObject("musicVisualHeaderRenderer")
        val sections = root.optJSONObject("contents")?.optJSONObject("singleColumnBrowseResultsRenderer")
            ?.optJSONArray("tabs")?.optJSONObject(0)?.optJSONObject("tabRenderer")?.optJSONObject("content")
            ?.optJSONObject("sectionListRenderer")?.optJSONArray("contents")
        var bio = textOf(h?.optJSONObject("description")).ifBlank { null }
        var top: List<Song> = emptyList()
        var topAll: String? = null
        val cards = ArrayList<CardSection>()
        for (i in 0 until (sections?.length() ?: 0)) {
            val sec = sections!!.optJSONObject(i) ?: continue
            sec.optJSONObject("musicShelfRenderer")?.let { shelf ->
                if (topAll == null) topAll = shelf.optJSONObject("bottomEndpoint")?.optJSONObject("browseEndpoint")
                    ?.optString("browseId")?.takeIf { it.startsWith("VL") }
                if (top.isEmpty()) top = items(shelf).mapNotNull { r ->
                    val id = r.optJSONObject("playlistItemData")?.optString("videoId").orEmpty()
                    if (id.isEmpty()) null else {
                        val cols = r.optJSONArray("flexColumns")
                        song(id, runs(cols, 0).joinToString("") { it.optString("text") }, runs(cols, 1), null, thumb(r))
                    }
                }
            }
            sec.optJSONObject("musicCarouselShelfRenderer")?.let { car ->
                val header = car.optJSONObject("header")?.optJSONObject("musicCarouselShelfBasicHeaderRenderer")
                val title = textOf(header?.optJSONObject("title"))
                // "Altro": solo se porta alla discografia (album, singoli), non a video o playlist
                val more = header?.optJSONObject("moreContentButton")?.optJSONObject("buttonRenderer")
                    ?.optJSONObject("navigationEndpoint")?.optJSONObject("browseEndpoint")
                    ?.takeIf {
                        it.optJSONObject("browseEndpointContextSupportedConfigs")?.optJSONObject("browseEndpointContextMusicConfig")
                            ?.optString("pageType") == "MUSIC_PAGE_TYPE_ARTIST_DISCOGRAPHY"
                    }
                val list = car.optJSONArray("contents")
                val parsed = (0 until (list?.length() ?: 0)).mapNotNull { j -> card(list!!.optJSONObject(j)?.optJSONObject("musicTwoRowItemRenderer")) }
                // solo album/singoli e artisti: niente video né playlist
                if (parsed.isNotEmpty()) cards.add(CardSection(title, parsed,
                    more?.optString("browseId")?.ifEmpty { null }, more?.optString("params")?.ifEmpty { null }))
            }
            if (bio == null) bio = textOf(sec.optJSONObject("musicDescriptionShelfRenderer")?.optJSONObject("description")).ifBlank { null }
        }
        val banner = h?.optJSONObject("thumbnail")?.optJSONObject("musicThumbnailRenderer")?.optJSONObject("thumbnail")
            ?.optJSONArray("thumbnails")?.optJSONObject(0)?.optString("url")?.replace(SIZE, "=w1080-h600")
        return ArtistPage(textOf(h?.optJSONObject("title")), bio, banner, top, cards, topAll)
    }

    /** Pagina album: intestazione e tutti i brani. */
    fun album(browseId: String): AlbumPage {
        val root = post(BROWSE_URL, ALBUM_MASK, body().put("browseId", browseId))
        val two = root.optJSONObject("contents")?.optJSONObject("twoColumnBrowseResultsRenderer")
            ?: throw IOException("Album non disponibile")
        val h = two.optJSONArray("tabs")?.optJSONObject(0)?.optJSONObject("tabRenderer")?.optJSONObject("content")
            ?.optJSONObject("sectionListRenderer")?.optJSONArray("contents")?.optJSONObject(0)
            ?.optJSONObject("musicResponsiveHeaderRenderer")
        val title = textOf(h?.optJSONObject("title"))
        val strap = cleanRuns(h?.optJSONObject("straplineTextOne")?.optJSONArray("runs"))
        val linked = strap.filter { browseId(it)?.startsWith("UC") == true }
        val artist = if (linked.isNotEmpty()) linked.joinToString(", ") { it.optString("text") }
        else strap.joinToString("") { it.optString("text") }
        val artistId = strap.firstNotNullOfOrNull { browseId(it)?.takeIf { id -> id.startsWith("UC") } }
        val subtitle = cleanRuns(h?.optJSONObject("subtitle")?.optJSONArray("runs")).joinToString(" • ") { it.optString("text") }
        val thumbs = h?.optJSONObject("thumbnail")?.optJSONObject("musicThumbnailRenderer")?.optJSONObject("thumbnail")?.optJSONArray("thumbnails")
        val anyThumb = thumbs?.optJSONObject(0)?.optString("url")
        val small = anyThumb?.replace(SIZE, "=w120-h120")
        val shelf = two.optJSONObject("secondaryContents")?.optJSONObject("sectionListRenderer")?.optJSONArray("contents")
            ?.optJSONObject(0)?.optJSONObject("musicShelfRenderer")
        val tracks = if (shelf == null) emptyList() else items(shelf).mapNotNull { r ->
            val id = r.optJSONObject("playlistItemData")?.optString("videoId").orEmpty()
            if (id.isEmpty()) return@mapNotNull null // brano non disponibile
            val cols = r.optJSONArray("flexColumns")
            val trackArtists = runs(cols, 1)
            val duration = r.optJSONArray("fixedColumns")?.optJSONObject(0)
                ?.optJSONObject("musicResponsiveListItemFixedColumnRenderer")?.optJSONObject("text")
                ?.optJSONArray("runs")?.optJSONObject(0)?.optString("text")
            val trackTitle = runs(cols, 0).joinToString("") { it.optString("text") }
            // negli album i brani spesso non riportano l'artista: si usa quello dell'album
            val base = song(id, trackTitle, if (trackArtists.isEmpty()) strap else trackArtists, duration, small)
            Song(base.videoId, base.title, base.artists, base.artistName, base.artistId ?: artistId, title, browseId, duration, small)
        }
        return AlbumPage(title, artist, artistId, subtitle, anyThumb?.replace(SIZE, "=w544-h544"), tracks)
    }

    // ---- Podcast ----

    /**
     * Podcast che corrispondono alla ricerca (titolo, autore, copertina). Prima quelli il cui
     * autore è la ricerca ("geopop" -> Dialoghi di Scienza di Geopop), poi quelli col nome
     * nel titolo, poi gli altri nell'ordine di YouTube.
     */
    fun searchPodcasts(query: String): List<Podcast> {
        val q = com.fuoconerow.shadowmusic.home.Match.norm(query).removeSuffix(" podcast").trim()
        fun rank(p: Podcast): Int {
            val a = com.fuoconerow.shadowmusic.home.Match.norm(p.author)
            val t = com.fuoconerow.shadowmusic.home.Match.norm(p.title)
            return when {
                q.isEmpty() -> 2
                a == q || a.startsWith("$q ") -> 0
                t.contains(q) || a.contains(q) -> 1
                else -> 2
            }
        }
        return searchPodcastsRaw(query).sortedBy(::rank)
    }

    private fun searchPodcastsRaw(query: String): List<Podcast> {
        val shelf = shelf(post(body().put("query", query).put("params", FILTER_PODCASTS))) ?: return emptyList()
        return items(shelf).mapNotNull { r ->
            val id = r.optJSONObject("navigationEndpoint")?.optJSONObject("browseEndpoint")?.optString("browseId").orEmpty()
            if (!id.startsWith("MPSP")) return@mapNotNull null
            val cols = r.optJSONArray("flexColumns")
            Podcast(id, runs(cols, 0).joinToString("") { it.optString("text") },
                runs(cols, 1).joinToString("") { it.optString("text") }, thumb(r)?.replace(SIZE, "=w300-h300"))
        }
    }

    /** Pagina di un podcast: intestazione e i primi episodi (poi [moreEpisodes]). */
    fun podcast(browseId: String): PodcastPage {
        val root = post(BROWSE_URL, PODCAST_MASK, body().put("browseId", browseId))
        val two = root.optJSONObject("contents")?.optJSONObject("twoColumnBrowseResultsRenderer")
            ?: throw IOException("Podcast non disponibile")
        val h = two.optJSONArray("tabs")?.optJSONObject(0)?.optJSONObject("tabRenderer")?.optJSONObject("content")
            ?.optJSONObject("sectionListRenderer")?.optJSONArray("contents")?.optJSONObject(0)
            ?.optJSONObject("musicResponsiveHeaderRenderer")
        val thumbs = h?.optJSONObject("thumbnail")?.optJSONObject("musicThumbnailRenderer")?.optJSONObject("thumbnail")?.optJSONArray("thumbnails")
        val podcast = Podcast(browseId, textOf(h?.optJSONObject("title")), textOf(h?.optJSONObject("straplineTextOne")),
            thumbs?.optJSONObject(0)?.optString("url")?.replace(SIZE, "=w544-h544"))
        val description = textOf(h?.optJSONObject("description")?.optJSONObject("musicDescriptionShelfRenderer")
            ?.optJSONObject("description")).ifBlank { null }
        val shelf = two.optJSONObject("secondaryContents")?.optJSONObject("sectionListRenderer")?.optJSONArray("contents")
            ?.optJSONObject(0)?.optJSONObject("musicShelfRenderer")
        val (episodes, next) = episodes(shelf, podcast)
        return PodcastPage(podcast, description, episodes, next)
    }

    /** Altri episodi di un podcast (pagina successiva). */
    fun moreEpisodes(podcast: Podcast, token: String): Pair<List<Song>, String?> {
        val url = "$BROWSE_URL&ctoken=$token&continuation=$token&type=next"
        val root = post(url, MORE_EPISODES_MASK, body())
        return episodes(root.optJSONObject("continuationContents")?.optJSONObject("musicShelfContinuation"), podcast)
    }

    private fun episodes(shelf: JSONObject?, podcast: Podcast): Pair<List<Song>, String?> {
        val arr = shelf?.optJSONArray("contents") ?: return emptyList<Song>() to null
        val list = (0 until arr.length()).mapNotNull { i ->
            val e = arr.optJSONObject(i)?.optJSONObject("musicMultiRowListItemRenderer") ?: return@mapNotNull null
            val id = e.optJSONObject("onTap")?.optJSONObject("watchEndpoint")?.optString("videoId").orEmpty()
            if (id.isEmpty()) return@mapNotNull null
            // "430K visualizzazioni • 2 dic 2024": si tiene la data
            val date = cleanRuns(e.optJSONObject("subtitle")?.optJSONArray("runs")).lastOrNull()?.optString("text")
            val duration = cleanRuns(e.optJSONObject("playbackProgress")?.optJSONObject("musicPlaybackProgressRenderer")
                ?.optJSONObject("durationText")?.optJSONArray("runs")).lastOrNull()?.optString("text")
            val thumbs = e.optJSONObject("thumbnail")?.optJSONObject("musicThumbnailRenderer")?.optJSONObject("thumbnail")?.optJSONArray("thumbnails")
            Song(
                videoId = id,
                title = textOf(e.optJSONObject("title")),
                artists = podcast.title,
                artistName = podcast.author,
                artistId = null,
                album = date,
                albumId = podcast.browseId,
                duration = duration,
                thumb = thumbs?.optJSONObject(0)?.optString("url"),
                kind = Song.EPISODE,
            )
        }
        val next = shelf.optJSONArray("continuations")?.optJSONObject(0)?.optJSONObject("nextContinuationData")
            ?.optString("continuation")?.ifEmpty { null }
        return list to next
    }

    /** Discografia completa di un artista (tutti gli album, o tutti i singoli ed EP). */
    fun discography(browseId: String, params: String?): List<Card> {
        val body = body().put("browseId", browseId)
        if (params != null) body.put("params", params)
        val root = post(BROWSE_URL, DISCOGRAPHY_MASK, body)
        val items = sectionList(root, "singleColumnBrowseResultsRenderer").firstOrNull()
            ?.optJSONObject("gridRenderer")?.optJSONArray("items") ?: return emptyList()
        return (0 until items.length()).mapNotNull { card(items.optJSONObject(it)?.optJSONObject("musicTwoRowItemRenderer")) }
    }

    /** Mood e generi di YouTube Music, divisi in "Mood e momenti" e "Generi". */
    fun moods(): List<MoodGroup> {
        val root = post(BROWSE_URL, MOODS_MASK, body().put("browseId", "FEmusic_moods_and_genres"))
        return sectionList(root, "singleColumnBrowseResultsRenderer").mapNotNull { sec ->
            val grid = sec.optJSONObject("gridRenderer") ?: return@mapNotNull null
            val items = grid.optJSONArray("items")
            val moods = (0 until (items?.length() ?: 0)).mapNotNull { i ->
                val b = items!!.optJSONObject(i)?.optJSONObject("musicNavigationButtonRenderer") ?: return@mapNotNull null
                val params = b.optJSONObject("clickCommand")?.optJSONObject("browseEndpoint")?.optString("params")
                if (params.isNullOrEmpty()) return@mapNotNull null
                // colore come numero senza segno a 32 bit (ARGB)
                val color = b.optJSONObject("solid")?.optLong("leftStripeColor")?.toInt() ?: 0
                Mood(textOf(b.optJSONObject("buttonText")), params, color)
            }
            val title = textOf(grid.optJSONObject("header")?.optJSONObject("gridHeaderRenderer")?.optJSONObject("title"))
            if (moods.isEmpty()) null else MoodGroup(title, moods)
        }
    }

    /** Pagina di un mood o genere: gruppi di playlist (e album), senza video. */
    fun moodCategory(params: String): List<CardSection> {
        val root = post(BROWSE_URL, CATEGORY_MASK,
            body().put("browseId", "FEmusic_moods_and_genres_category").put("params", params))
        return sectionList(root, "singleColumnBrowseResultsRenderer").mapNotNull { sec ->
            val car = sec.optJSONObject("musicCarouselShelfRenderer")
            val grid = sec.optJSONObject("gridRenderer")
            val title = textOf(
                car?.optJSONObject("header")?.optJSONObject("musicCarouselShelfBasicHeaderRenderer")?.optJSONObject("title")
                    ?: grid?.optJSONObject("header")?.optJSONObject("gridHeaderRenderer")?.optJSONObject("title"),
            )
            val list = car?.optJSONArray("contents") ?: grid?.optJSONArray("items") ?: return@mapNotNull null
            val cards = (0 until list.length()).mapNotNull { j ->
                card(list.optJSONObject(j)?.optJSONObject("musicTwoRowItemRenderer"), playlists = true)
            }
            if (cards.isEmpty()) null else CardSection(title, cards)
        }
    }

    /** Playlist di YouTube Music (browseId "VL…"): intestazione e i primi ~100 brani. */
    fun playlist(browseId: String): AlbumPage {
        val root = post(BROWSE_URL, PLAYLIST_MASK, body().put("browseId", browseId))
        val two = root.optJSONObject("contents")?.optJSONObject("twoColumnBrowseResultsRenderer")
            ?: throw IOException("Playlist non disponibile")
        val h = two.optJSONArray("tabs")?.optJSONObject(0)?.optJSONObject("tabRenderer")?.optJSONObject("content")
            ?.optJSONObject("sectionListRenderer")?.optJSONArray("contents")?.optJSONObject(0)
            ?.optJSONObject("musicResponsiveHeaderRenderer")
        val thumbs = h?.optJSONObject("thumbnail")?.optJSONObject("musicThumbnailRenderer")?.optJSONObject("thumbnail")?.optJSONArray("thumbnails")
        val cover = thumbs?.optJSONObject(0)?.optString("url")?.replace(SIZE, "=w544-h544")
        val shelf = two.optJSONObject("secondaryContents")?.optJSONObject("sectionListRenderer")?.optJSONArray("contents")
            ?.optJSONObject(0)?.optJSONObject("musicPlaylistShelfRenderer")
        val tracks = if (shelf == null) emptyList() else items(shelf).mapNotNull { r ->
            val id = r.optJSONObject("playlistItemData")?.optString("videoId").orEmpty()
            if (id.isEmpty()) return@mapNotNull null // brano non disponibile
            val cols = r.optJSONArray("flexColumns")
            val duration = r.optJSONArray("fixedColumns")?.optJSONObject(0)
                ?.optJSONObject("musicResponsiveListItemFixedColumnRenderer")?.optJSONObject("text")
                ?.optJSONArray("runs")?.optJSONObject(0)?.optString("text")
            // colonna 1: artisti, colonna 2: album. Miniatura: quella media (320x180, ~10 KB)
            // al posto della grande (480x360) che YouTube dà nelle playlist
            song(id, runs(cols, 0).joinToString("") { it.optString("text") }, runs(cols, 1) + runs(cols, 2), duration,
                "https://i.ytimg.com/vi/$id/mqdefault.jpg")
        }
        val subtitle = cleanRuns(h?.optJSONObject("subtitle")?.optJSONArray("runs")).joinToString(" • ") { it.optString("text") }
        return AlbumPage(textOf(h?.optJSONObject("title")), "", null, subtitle, cover, tracks)
    }

    private fun sectionList(root: JSONObject, renderer: String): List<JSONObject> {
        val arr = root.optJSONObject("contents")?.optJSONObject(renderer)?.optJSONArray("tabs")?.optJSONObject(0)
            ?.optJSONObject("tabRenderer")?.optJSONObject("content")?.optJSONObject("sectionListRenderer")
            ?.optJSONArray("contents") ?: return emptyList()
        return (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
    }

    private fun card(r: JSONObject?, playlists: Boolean = false): Card? {
        if (r == null) return null
        val nav = r.optJSONObject("navigationEndpoint")?.optJSONObject("browseEndpoint") ?: return null
        val id = nav.optString("browseId").ifEmpty { return null }
        val type = nav.optJSONObject("browseEndpointContextSupportedConfigs")
            ?.optJSONObject("browseEndpointContextMusicConfig")?.optString("pageType")
        val isArtist = type == "MUSIC_PAGE_TYPE_ARTIST"
        val ok = isArtist || type == "MUSIC_PAGE_TYPE_ALBUM" || (playlists && type == "MUSIC_PAGE_TYPE_PLAYLIST")
        if (!ok) return null
        val thumbs = r.optJSONObject("thumbnailRenderer")?.optJSONObject("musicThumbnailRenderer")
            ?.optJSONObject("thumbnail")?.optJSONArray("thumbnails")
        val thumb = thumbs?.optJSONObject(0)?.optString("url")?.replace(SIZE, "=w300-h300")
        val sub = cleanRuns(r.optJSONObject("subtitle")?.optJSONArray("runs")).joinToString(" • ") { it.optString("text") }
        return Card(id, textOf(r.optJSONObject("title")), sub, thumb, isArtist)
    }

    /** Album e singoli che corrispondono alla ricerca (~3 KB). */
    fun searchAlbums(query: String): List<Card> {
        val shelf = shelf(post(body().put("query", query).put("params", FILTER_ALBUMS))) ?: return emptyList()
        return items(shelf).mapNotNull { r ->
            val id = r.optJSONObject("navigationEndpoint")?.optJSONObject("browseEndpoint")
                ?.optString("browseId").orEmpty()
            if (!id.startsWith("MPRE")) return@mapNotNull null
            val cols = r.optJSONArray("flexColumns")
            Card(
                browseId = id,
                title = runs(cols, 0).joinToString("") { it.optString("text") },
                // "Album • Coldplay e BTS • 2014": testo così com'è (separatori compresi)
                subtitle = textOf(cols?.optJSONObject(1)?.optJSONObject("musicResponsiveListItemFlexColumnRenderer")?.optJSONObject("text")),
                thumb = thumb(r)?.replace(SIZE, "=w300-h300"),
                isArtist = false,
            )
        }
    }

    // ---- HTTP ----

    private fun body(): JSONObject {
        val loc = Locale.getDefault()
        val client = JSONObject()
            .put("clientName", CLIENT_NAME)
            .put("clientVersion", CLIENT_VERSION)
            .put("hl", loc.language.ifEmpty { "it" })
            .put("gl", loc.country.ifEmpty { "IT" })
        return JSONObject().put("context", JSONObject().put("client", client))
    }

    private fun post(json: JSONObject) = post(SEARCH_URL, FIELD_MASK, json)

    private fun post(url: String, mask: String, json: JSONObject, userAgent: String? = null): JSONObject {
        val c = Net.open(url)
        try {
            if (userAgent != null) c.setRequestProperty("User-Agent", userAgent)
            c.requestMethod = "POST"
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json")
            c.setRequestProperty("X-Goog-FieldMask", mask)
            c.outputStream.use { it.write(json.toString().toByteArray()) }
            if (c.responseCode != 200) throw IOException("HTTP ${c.responseCode}")
            return JSONObject(c.inputStream.bufferedReader().use { it.readText() })
        } finally {
            c.disconnect()
        }
    }

    // ---- Parsing ----

    /** Trova la lista risultati: in una prima ricerca o in una continuazione. */
    private fun shelf(root: JSONObject): JSONObject? {
        root.optJSONObject("continuationContents")?.optJSONObject("musicShelfContinuation")?.let { return it }
        val sections = root.optJSONObject("contents")
            ?.optJSONObject("tabbedSearchResultsRenderer")?.optJSONArray("tabs")
            ?.optJSONObject(0)?.optJSONObject("tabRenderer")?.optJSONObject("content")
            ?.optJSONObject("sectionListRenderer")?.optJSONArray("contents") ?: return null
        for (i in 0 until sections.length()) {
            sections.optJSONObject(i)?.optJSONObject("musicShelfRenderer")?.let { return it }
        }
        return null
    }

    private fun items(shelf: JSONObject): List<JSONObject> {
        val arr = shelf.optJSONArray("contents") ?: return emptyList()
        return (0 until arr.length()).mapNotNull {
            arr.optJSONObject(it)?.optJSONObject("musicResponsiveListItemRenderer")
        }
    }

    private fun parseSongs(shelf: JSONObject?): Page<Song> {
        if (shelf == null) return Page(emptyList(), null)
        val songs = items(shelf).mapNotNull { r ->
            val videoId = r.optJSONObject("playlistItemData")?.optString("videoId").orEmpty()
            if (videoId.isEmpty()) return@mapNotNull null
            val cols = r.optJSONArray("flexColumns")
            val info = runs(cols, 1)
            val duration = info.lastOrNull()?.optString("text")?.takeIf { DURATION.matches(it) }
            song(videoId, runs(cols, 0).joinToString("") { it.optString("text") }, info, duration, thumb(r))
        }
        val next = shelf.optJSONArray("continuations")?.optJSONObject(0)
            ?.optJSONObject("nextContinuationData")?.optString("continuation")?.ifEmpty { null }
        return Page(songs, next)
    }

    /** Costruisce un brano dalla riga "Artista • Album • …" (run con link a artista/album). */
    private fun song(videoId: String, title: String, info: List<JSONObject>, duration: String?, thumb: String?): Song {
        val artistRuns = info.filter { browseId(it)?.startsWith("UC") == true }
        val albumRun = info.firstOrNull { browseId(it)?.startsWith("MPRE") == true }
        // Alcuni artisti non hanno un link: in quel caso è il primo testo della riga
        val artists = if (artistRuns.isNotEmpty()) artistRuns.joinToString(", ") { it.optString("text") }
        else info.firstOrNull()?.optString("text")?.takeIf { it != duration }.orEmpty()
        return Song(
            videoId = videoId,
            title = title,
            artists = artists,
            artistName = artistRuns.firstOrNull()?.optString("text") ?: artists,
            artistId = artistRuns.firstOrNull()?.let { browseId(it) },
            album = albumRun?.optString("text"),
            albumId = albumRun?.let { browseId(it) },
            duration = duration,
            thumb = thumb,
        )
    }

    private fun textOf(o: JSONObject?): String {
        val arr = o?.optJSONArray("runs") ?: return ""
        return (0 until arr.length()).joinToString("") { arr.optJSONObject(it)?.optString("text").orEmpty() }
    }

    /** I "run" di testo di una colonna, senza i separatori " • ". */
    private fun runs(cols: JSONArray?, index: Int): List<JSONObject> {
        return cleanRuns(
            cols?.optJSONObject(index)?.optJSONObject("musicResponsiveListItemFlexColumnRenderer")
                ?.optJSONObject("text")?.optJSONArray("runs"),
        )
    }

    private fun cleanRuns(arr: JSONArray?): List<JSONObject> {
        if (arr == null) return emptyList()
        return (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
            .filter { it.optString("text").trim() !in setOf("•", "") }
    }

    private fun browseId(run: JSONObject): String? =
        run.optJSONObject("navigationEndpoint")?.optJSONObject("browseEndpoint")?.optString("browseId")

    /** Miniatura più grande disponibile (di solito 120x120). */
    private fun thumb(r: JSONObject): String? {
        val arr = r.optJSONObject("thumbnail")?.optJSONObject("musicThumbnailRenderer")
            ?.optJSONObject("thumbnail")?.optJSONArray("thumbnails") ?: return null
        return arr.optJSONObject(arr.length() - 1)?.optString("url")
    }
}
