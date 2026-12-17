package com.fuoconerow.shadowmusic.library

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import com.fuoconerow.shadowmusic.home.Match
import com.fuoconerow.shadowmusic.net.Net
import com.fuoconerow.shadowmusic.net.Song
import com.fuoconerow.shadowmusic.net.YtMusic
import org.json.JSONObject

/**
 * Recupero dei brani dalla vecchia app (Darkshadow Music, che sul telefono si chiama
 * anch'essa "Shadow Music"). I suoi dati sono privati: si leggono solo i file JSON che
 * la vecchia app esporta da sé (icona del dischetto in Preferiti e nelle playlist), che
 * finiscono in Download/DarkshadowMusic. Dalla versione 1.0.3 la vecchia app esporta tutto
 * in un colpo (Impostazioni → New Shadow Music), Fast Picks compresi.
 * L'utente sceglie quella cartella (nessun permesso) e poi cosa importare.
 *
 * Della vecchia app si tengono solo id, titolo, artisti, album, durata e copertina:
 * il resto (es. vecchi link audio, che contengono anche l'indirizzo IP) si scarta.
 *
 * Solo canzoni, mai video: i brani senza album vengono controllati su YouTube; i video
 * sono sostituiti dalla loro versione canzone, se c'è con certezza, altrimenti esclusi.
 * Rifare l'importazione non crea doppioni e sistema anche i video importati prima.
 */
object OldAppImport {
    const val PACKAGE = "com.fuoconerow.darkshadowmusic"
    private const val FAVORITES_ID = "LIBFAV"
    private const val FAST_ID = "FASTPICKS"
    private const val RECENT_ID = "LIBRP"
    private val SIZE = Regex("=w\\d+-h\\d+")

    fun isInstalled(context: Context): Boolean =
        runCatching { context.packageManager.getPackageInfo(PACKAGE, 0) }.isSuccess

    fun launchIntent(context: Context): Intent? = context.packageManager.getLaunchIntentForPackage(PACKAGE)

    /** Download/DarkshadowMusic: la scelta della cartella parte già da lì. */
    val initialFolder: Uri =
        DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:Download/DarkshadowMusic")

    /** Cosa si può importare: l'utente sceglie con le caselle. */
    enum class Kind { FAVORITES, FAST, PLAYLISTS }

    private fun kindOf(e: Exported): Kind? = when (e.id) {
        FAVORITES_ID -> Kind.FAVORITES
        FAST_ID -> Kind.FAST
        RECENT_ID -> null // la cronologia non si porta
        else -> Kind.PLAYLISTS
    }

    /** Cosa c'è nei file: brani (senza doppioni) per Preferiti e Fast Picks, numero di playlist. */
    fun summary(exported: List<Exported>): Map<Kind, Int> {
        val out = LinkedHashMap<Kind, Int>()
        val fav = exported.filter { kindOf(it) == Kind.FAVORITES }.flatMap { it.songs }.distinctBy { it.videoId }.size
        val fast = exported.filter { kindOf(it) == Kind.FAST }.flatMap { it.songs }.distinctBy { it.videoId }.size
        val lists = exported.filter { kindOf(it) == Kind.PLAYLISTS && it.songs.isNotEmpty() }
            .distinctBy { it.title.lowercase() }.size
        if (fav > 0) out[Kind.FAVORITES] = fav
        if (fast > 0) out[Kind.FAST] = fast
        if (lists > 0) out[Kind.PLAYLISTS] = lists
        return out
    }

    /** Solo i file delle voci scelte. */
    fun only(exported: List<Exported>, kinds: Set<Kind>) = exported.filter { kindOf(it) in kinds }

    /**
     * Un file esportato: Preferiti, Fast Picks o una playlist.
     * [fromOldApp]: viene dalla vecchia app (un file per lista) e non dall'"Esporta tutto" di questa.
     */
    class Exported(val id: String, val title: String, val songs: List<Song>, val fromOldApp: Boolean = true)

    class Result(
        val favorites: Int,
        val fast: Int,
        val playlists: Int,
        val files: Int,
        /** Video sostituiti dalla versione canzone. */
        val replaced: Int,
        /** Video senza una versione canzone certa: non importati (titoli). */
        val excluded: List<String>,
    )

    /** Esito del controllo: videoId di un video -> la sua versione canzone (null = da escludere). */
    class Checked(val exported: List<Exported>, val videos: Map<String, Song?>)

    /**
     * Controlla su YouTube i brani senza album (le canzoni con album lo sono di sicuro):
     * ~0,25 KB a brano, 4 alla volta. Per i video cerca la versione canzone.
     * [progress] riceve (fatti, totale) sul thread principale.
     */
    fun check(exported: List<Exported>, progress: (Int, Int) -> Unit): Checked {
        val toCheck = exported.flatMap { it.songs }.filter { it.albumId == null }.distinctBy { it.videoId }
        val videos = java.util.concurrent.ConcurrentHashMap<String, Optional>()
        val done = java.util.concurrent.atomic.AtomicInteger()
        val pool = java.util.concurrent.Executors.newFixedThreadPool(4)
        toCheck.forEach { s ->
            pool.execute {
                if (runCatching { YtMusic.isVideo(s.videoId) }.getOrNull() == true) {
                    videos[s.videoId] = Optional(runCatching { songVersion(s) }.getOrNull())
                }
                val n = done.incrementAndGet()
                Net.main.post { progress(n, toCheck.size) }
            }
        }
        pool.shutdown()
        pool.awaitTermination(5, java.util.concurrent.TimeUnit.MINUTES)
        return Checked(exported, videos.mapValues { it.value.song })
    }

    private class Optional(val song: Song?)

    private val NOISE = Regex("""\s*[(\[][^)\]]*(official|video|lyric|testo|audio|visualizer|\bhd\b|4k|\bmv\b)[^)\]]*[)\]]""", RegexOption.IGNORE_CASE)
    private val PAREN = Regex("""[(\[]([^)\]]*)[)\]]""")
    private val ARTIST_TITLE = Regex("""^(.+?)\s+[-\u2013]\s+(.+)$""")
    private val GENERIC = setOf(
        "remix", "mix", "version", "versione", "edit", "radio", "extended", "original", "ita", "italian",
        "italiana", "english", "ver", "feat", "ft", "from", "soundtrack", "ost", "con", "with", "the", "and", "di", "e",
    )

    /**
     * Versione canzone di un video: titolo ripulito ("(Official Video)", "// Testo", "Artista - "),
     * ricerca tra le sole canzoni, e si accetta solo se titolo e artista corrispondono.
     * Se il video indica una versione ("(Sucker Punch Remix)"), la canzone deve contenerne
     * almeno una parola distintiva, così non si scambia un remix con l'originale.
     */
    private fun songVersion(video: Song): Song? {
        var t = NOISE.replace(video.title.replace(Regex("""\s*//.*$"""), ""), "").trim()
        val artists = ArrayList<String>()
        ARTIST_TITLE.find(t)?.let {
            artists += it.groupValues[1].trim()
            t = it.groupValues[2].trim()
        }
        // "Video" e "Song" a volte finiscono tra gli artisti nella vecchia app: non lo sono
        artists += video.artists.split(", ").filter { it.isNotBlank() && it.lowercase() !in setOf("video", "song") }
        val base = Match.norm(PAREN.replace(t, " "))
        if (base.isEmpty()) return null
        val quals = PAREN.findAll(t).flatMap { Match.norm(it.groupValues[1]).split(' ') }
            .filter { it.length > 1 && it !in GENERIC }.toSet()
        val results = YtMusic.searchSongs("$t ${artists.firstOrNull().orEmpty()}".trim()).items.take(5)
        return results.firstOrNull { r ->
            val rb = Match.norm(PAREN.replace(r.title, " "))
            val titleOk = rb == base || rb.startsWith("$base ") || base.startsWith("$rb ")
            val ra = Match.norm(r.artists)
            val artistOk = ra.isNotEmpty() && artists.any { a ->
                val n = Match.norm(a)
                n.isNotEmpty() && (ra.contains(n) || n.contains(ra))
            }
            val words = Match.norm(r.title + " " + r.artists).split(' ').toSet()
            titleOk && artistOk && (quals.isEmpty() || quals.any { it in words })
        }
    }

    /** Legge tutti i .json della cartella scelta (in background). */
    fun read(context: Context, tree: Uri): List<Exported> {
        val resolver = context.contentResolver
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val files = ArrayList<Pair<String, String>>()
        resolver.query(
            children,
            arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME),
            null, null, null,
        )?.use { c ->
            while (c.moveToNext()) files.add(c.getString(0) to c.getString(1))
        }
        return files.filter { it.second.endsWith(".json", ignoreCase = true) }.flatMap { (docId, _) ->
            runCatching {
                val uri = DocumentsContract.buildDocumentUriUsingTree(tree, docId)
                val text = resolver.openInputStream(uri)!!.bufferedReader().use { it.readText() }
                parseFile(JSONObject(text))
            }.getOrDefault(emptyList())
        }
    }

    /** Un file della vecchia app (una lista) o l'"Esporta tutto" di questa app (più liste): si riconosce da sé. */
    private fun parseFile(root: JSONObject): List<Exported> {
        val lists = root.optJSONArray("lists") ?: return listOfNotNull(parse(root, fromOldApp = true))
        return (0 until lists.length()).mapNotNull { lists.optJSONObject(it)?.let { o -> parse(o, fromOldApp = false) } }
    }

    private fun parse(root: JSONObject, fromOldApp: Boolean): Exported? {
        val info = root.optJSONObject("playlistInfo") ?: return null
        val arr = root.optJSONArray("songs") ?: return null
        val songs = (0 until arr.length()).mapNotNull { song(arr.optJSONObject(it)) }
        return Exported(info.optString("playlistId"), info.optString("title"), songs, fromOldApp)
    }

    private fun song(o: JSONObject?): Song? {
        if (o == null || o.optBoolean("isLocal")) return null // brani locali: qui non esistono
        val id = o.optString("videoId").ifEmpty { return null }
        val artists = o.optJSONArray("artists")
        val names = (0 until (artists?.length() ?: 0)).mapNotNull { artists!!.optJSONObject(it)?.optString("name")?.ifEmpty { null } }
        val firstId = artists?.optJSONObject(0)?.optString("id")?.takeIf { it.startsWith("UC") }
        val album = o.optJSONObject("album")
        val duration = o.optString("length").ifEmpty { null }
            ?: o.optInt("duration", -1).takeIf { it > 0 }?.let { "${it / 60}:${(it % 60).toString().padStart(2, '0')}" }
        val thumb = o.optJSONArray("thumbnails")?.optJSONObject(0)?.optString("url")
            ?.takeIf { it.startsWith("http") }?.replace(SIZE, "=w120-h120")
        return Song(
            videoId = id,
            title = o.optString("title"),
            artists = names.joinToString(", "),
            artistName = names.firstOrNull().orEmpty(),
            artistId = firstId,
            album = album?.optString("name")?.ifEmpty { null },
            albumId = album?.optString("id")?.takeIf { it.startsWith("MPRE") },
            duration = duration,
            thumb = thumb,
        )
    }

    /** Aggiunge alla libreria (sul thread principale), senza doppioni e senza video. */
    fun apply(checked: Checked): Result {
        val videos = checked.videos
        // per contare solo le sostituzioni vere: versioni canzone che non c'erano già
        val known = (listOf(Library.favorites, Library.fast) + Library.custom).flatMap { p -> p.songs.map { it.videoId } }.toSet()
        val newVersions = videos.values.filterNotNull().count { it.videoId !in known }
        // video entrati con un'importazione precedente: sostituiti o tolti
        val replaced = Library.replaceAll(videos)
        // e quelli di questa importazione: la versione canzone al loro posto, o niente
        val exported = checked.exported.map { e ->
            Exported(e.id, e.title, e.songs.mapNotNull { s -> if (s.videoId in videos) videos[s.videoId] else s }, e.fromOldApp)
        }
        var fav = 0
        var fast = 0
        var lists = 0
        exported.forEach { e ->
            when (e.id) {
                FAVORITES_ID -> fav += Library.importInto(Library.favorites, e.songs)
                FAST_ID -> fast += Library.importInto(Library.fast, e.songs)
                RECENT_ID -> Unit // la cronologia non si porta
                else -> {
                    val name = e.title.ifBlank { "Playlist" }
                    val target = Library.custom.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: Library.create(name)
                    Library.importInto(target, e.songs)
                    lists++
                }
            }
        }
        val excluded = checked.exported.flatMap { it.songs }.filter { videos.containsKey(it.videoId) && videos[it.videoId] == null }
            .distinctBy { it.videoId }.map { it.title }
        return Result(fav, fast, lists, exported.size, maxOf(replaced, newVersions), excluded)
    }
}
