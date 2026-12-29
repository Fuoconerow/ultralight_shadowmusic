package com.fuoconerow.shadowmusic.library

import android.content.Context
import com.fuoconerow.shadowmusic.net.Net
import com.fuoconerow.shadowmusic.net.Podcast
import com.fuoconerow.shadowmusic.net.Song
import com.fuoconerow.shadowmusic.net.YtMusic
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors

/**
 * Radio e podcast salvati sul telefono: stazioni preferite, podcast seguiti e il punto
 * in cui si è fermato ogni episodio (così riparte da lì).
 */
object Shows {
    private lateinit var file: File
    private lateinit var bookProgress: android.content.SharedPreferences
    private val writer = Executors.newSingleThreadExecutor()
    private val listeners = ArrayList<() -> Unit>()

    val stations = ArrayList<Song>()
    val podcasts = ArrayList<Podcast>()
    /** videoId dell'episodio -> millisecondi ascoltati (-1 = finito). */
    private val progress = HashMap<String, Long>()
    /** Podcast mostrati "ultimi usciti" in alto; tutti gli altri (predefinito) dal primo episodio. */
    private val newestFirst = HashSet<String>()
    /** Podcast popolari in Italia (salvati per non ripetere le ricerche) e quando sono stati presi. */
    var popular: List<Podcast> = emptyList()
        private set
    var popularAt = 0L
        private set
    /** Impronta dell'elenco dei nomi cercati: se cambia, la lista salvata si rifà. */
    var popularKey = 0
        private set
    /** Per ogni podcast seguito, l'ultimo episodio già visto (per accorgersi dei nuovi). */
    private val lastSeen = HashMap<String, String>()
    /** Episodi nuovi dei podcast seguiti, da mostrare nella campanella della Home. */
    val newEpisodes = ArrayList<Pair<Podcast, Song>>()
    private var lastCheck = 0L

    fun init(context: Context) {
        if (::file.isInitialized) return
        file = File(context.filesDir, "shows.json")
        bookProgress = context.getSharedPreferences("audiobook_chapters", Context.MODE_PRIVATE)
        runCatching {
            val o = JSONObject(file.readText())
            o.optJSONArray("stations")?.let { a -> for (i in 0 until a.length()) a.optJSONObject(i)?.let { stations.add(Song.fromJson(it)) } }
            o.optJSONArray("podcasts")?.let { a -> for (i in 0 until a.length()) a.optJSONObject(i)?.let { podcasts.add(Podcast.fromJson(it)) } }
            o.optJSONObject("progress")?.let { p -> p.keys().forEach { k -> progress[k] = p.optLong(k) } }
            o.optJSONArray("newestFirst")?.let { a -> for (i in 0 until a.length()) newestFirst.add(a.optString(i)) }
            o.optJSONArray("popular")?.let { a -> popular = (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let(Podcast::fromJson) } }
            popularAt = o.optLong("popularAt")
            popularKey = o.optInt("popularKey")
            lastCheck = o.optLong("lastCheck")
            o.optJSONObject("lastSeen")?.let { m -> m.keys().forEach { k -> lastSeen[k] = m.optString(k) } }
            o.optJSONArray("newEpisodes")?.let { a ->
                for (i in 0 until a.length()) a.optJSONObject(i)?.let { x ->
                    newEpisodes.add(Podcast.fromJson(x.getJSONObject("p")) to Song.fromJson(x.getJSONObject("e")))
                }
            }
        }
    }

    fun addListener(l: () -> Unit) = listeners.add(l)

    // ---- Radio preferite ----

    fun isFavoriteStation(s: Song) = stations.any { it.videoId == s.videoId }

    fun toggleStation(s: Song) {
        if (!stations.removeAll { it.videoId == s.videoId }) stations.add(0, s)
        changed()
    }

    // ---- Podcast seguiti ----

    fun isFollowed(id: String) = podcasts.any { it.browseId == id }

    fun toggleFollow(p: Podcast) {
        if (!podcasts.removeAll { it.browseId == p.browseId }) podcasts.add(0, p)
        changed()
    }

    // ---- Nuovi episodi dei podcast seguiti ----

    /** Pagina del podcast aperta (o podcast appena seguito): visto fino a [newestId], via la notifica. */
    fun markSeen(podcastId: String, newestId: String?) {
        if (newestId != null) lastSeen[podcastId] = newestId
        newEpisodes.removeAll { it.first.browseId == podcastId }
        changed()
    }

    /**
     * Controlla i podcast seguiti (al massimo ogni 3 ore, in background): se l'episodio più
     * recente non è quello già visto, va tra le notifiche. Poi [done] sul thread principale.
     */
    fun checkNew(done: () -> Unit) {
        val now = System.currentTimeMillis()
        if (podcasts.isEmpty() || now - lastCheck < 3 * 3600 * 1000L) return
        lastCheck = now
        val follow = podcasts.toList()
        Net.io.execute {
            val found = follow.mapNotNull { p ->
                runCatching { com.fuoconerow.shadowmusic.net.PodcastRss.load(p.browseId).episodes.firstOrNull() }.getOrNull()?.let { p to it }
            }
            Net.main.post {
                found.forEach { (p, newest) ->
                    val seen = lastSeen[p.browseId]
                    if (seen != null && seen != newest.videoId && newEpisodes.none { it.second.videoId == newest.videoId }) {
                        newEpisodes.add(0, p to newest)
                    }
                    lastSeen[p.browseId] = newest.videoId
                }
                changed()
                done()
            }
        }
    }

    // ---- Ordine degli episodi ----

    /** Predefinito: dal primo episodio (in alto il primo, in fondo l'ultimo uscito). */
    fun isFromFirst(id: String) = id !in newestFirst

    fun setFromFirst(id: String, on: Boolean) {
        if (on) newestFirst.remove(id) else newestFirst.add(id)
        save()
    }

    fun setPopular(list: List<Podcast>, key: Int) {
        popular = list
        popularKey = key
        popularAt = System.currentTimeMillis()
        save()
    }

    // ---- Dove si è fermato ogni episodio ----

    /** Posizione da cui ripartire (0 se mai ascoltato o già finito). */
    fun lastAudiobookChapter(bookId: String): String? = bookProgress.getString(bookId, null)

    fun noteAudiobookChapter(bookId: String, chapterId: String) {
        bookProgress.edit().putString(bookId, chapterId).apply()
    }

    fun resumeAt(videoId: String): Int = (progress[videoId] ?: 0).coerceAtLeast(0).toInt()

    /** true se l'episodio è stato almeno iniziato. */
    fun isStarted(videoId: String) = progress.containsKey(videoId)

    /** true se l'episodio è stato ascoltato fino in fondo. */
    fun isFinished(videoId: String) = progress[videoId] == -1L

    /** Frazione ascoltata (0..1), per la barretta sotto l'episodio; null se mai iniziato. */
    fun fraction(videoId: String, durationMs: Long): Float? {
        val p = progress[videoId] ?: return null
        if (p < 0) return 1f
        return if (durationMs > 0) (p.toFloat() / durationMs).coerceIn(0f, 1f) else null
    }

    /** Segna come ascoltati fino in fondo (anche più episodi insieme). */
    fun markFinished(ids: Collection<String>) {
        ids.forEach { progress[it] = -1 }
        changed()
    }

    /** Di nuovo "da ascoltare": dimentica anche il punto a cui si era arrivati. */
    fun markUnplayed(id: String) {
        progress.remove(id)
        changed()
    }

    private var lastSave = 0L

    /** Chiamato durante l'ascolto: salva al massimo ogni 10 s (e sempre a fine episodio). */
    fun savePosition(videoId: String, positionMs: Int, durationMs: Int, completed: Boolean = false, flush: Boolean = false) {
        // già segnato come ascoltato (anche a mano, mentre suona): resta così finché non lo si toglie
        if (progress[videoId] == -1L) return
        // negli ultimi 30 s l'episodio conta come finito: la prossima volta riparte da capo
        val done = completed || (durationMs > 0 && positionMs >= durationMs - 30_000)
        progress[videoId] = if (done) -1 else positionMs.toLong()
        val now = System.currentTimeMillis()
        if (done || flush || now - lastSave > 10_000) {
            lastSave = now
            save()
        }
    }

    private fun changed() {
        save()
        Net.main.post { listeners.toList().forEach { it() } }
    }

    private fun save() {
        if (!::file.isInitialized) return
        val json = JSONObject()
            .put("stations", JSONArray().apply { stations.forEach { put(it.toJson()) } })
            .put("podcasts", JSONArray().apply { podcasts.forEach { put(it.toJson()) } })
            .put("progress", JSONObject().apply { progress.forEach { (k, v) -> put(k, v) } })
            .put("newestFirst", JSONArray().apply { newestFirst.forEach { put(it) } })
            .put("popular", JSONArray().apply { popular.forEach { put(it.toJson()) } })
            .put("popularAt", popularAt)
            .put("popularKey", popularKey)
            .put("lastCheck", lastCheck)
            .put("lastSeen", JSONObject().apply { lastSeen.forEach { (k, v) -> put(k, v) } })
            .put("newEpisodes", JSONArray().apply {
                newEpisodes.forEach { (p, e) -> put(JSONObject().put("p", p.toJson()).put("e", e.toJson())) }
            })
            .toString()
        writer.execute {
            val tmp = File(file.parentFile, "shows.tmp")
            tmp.writeText(json)
            tmp.renameTo(file)
        }
    }
}
