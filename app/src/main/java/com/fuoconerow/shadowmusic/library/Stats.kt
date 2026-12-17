package com.fuoconerow.shadowmusic.library

import android.content.Context
import android.os.SystemClock
import com.fuoconerow.shadowmusic.net.Song
import com.fuoconerow.shadowmusic.playback.Playback
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Calendar
import java.util.concurrent.Executors

/**
 * Statistiche di ascolto, solo sul telefono (file privato, mai inviate a nessuno).
 * - Tempo: quello in cui la musica suona davvero (orologio, non posizione: saltare avanti
 *   non conta), salvato a blocchi di ~30 s.
 * - Ascolto: un brano conta quando ne è stato sentito almeno il 90%; ripetuto, conta di nuovo.
 */
object Stats {
    private const val KEEP_PLAYS_DAYS = 400
    private const val FULL_SHARE = 0.9

    private lateinit var file: File
    private val writer = Executors.newSingleThreadExecutor()

    /** Primo giorno con statistiche (giorni dal 1970, ora locale). */
    var startDay = 0L
        private set
    var totalMs = 0L
        private set
    /** Ascolti completi di sempre (gli eventi più vecchi di ~1 anno vengono sfoltiti). */
    var fullPlays = 0
        private set
    /** Tempo per giorno (giorno -> ms), per fascia oraria e per giorno della settimana. */
    private val dayMs = HashMap<Long, Long>()
    private val hourMs = LongArray(24)
    private val weekdayMs = LongArray(7)
    /** Ascolti completi: (videoId, secondi dal 1970). */
    private val plays = ArrayList<Pair<String, Long>>()
    /** I brani ascoltati, per mostrarli (titolo, artista, copertina). */
    private val songs = HashMap<String, Song>()

    fun init(context: Context) {
        if (::file.isInitialized) return
        file = File(context.filesDir, "stats.json")
        runCatching { load(JSONObject(file.readText())) }
        if (startDay == 0L) startDay = today()
    }

    // ---- Registrazione (sul thread principale) ----

    private var trackedId: String? = null
    private var trackedSong: Song? = null
    private var listened = 0L
    private var counted = false
    private var lastTick = 0L
    private var lastPos = 0
    private var pendingMs = 0L

    /**
     * Chiamato dal motore a ogni cambiamento e una volta al secondo: accumula il tempo in cui
     * la musica suona e conta l'ascolto quando si supera il 90% del brano.
     */
    fun tick() {
        if (!::file.isInitialized) return
        val now = SystemClock.elapsedRealtime()
        if (lastTick != 0L) {
            val dt = (now - lastTick).coerceIn(0, 5_000) // pause lunghe del telefono: non contano
            listened += dt
            pendingMs += dt
        }
        val playing = Playback.state == Playback.State.PLAYING
        lastTick = if (playing) now else 0L

        val cur = Playback.current
        val pos = Playback.position
        // nuovo brano, oppure lo stesso ripartito da capo dopo averlo ascoltato (ripeti)
        if (cur?.videoId != trackedId || (counted && pos + 3_000 < lastPos)) {
            trackedId = cur?.videoId
            trackedSong = cur
            listened = 0
            counted = false
        }
        lastPos = pos

        val d = Playback.duration
        val song = trackedSong
        // il tempo conta per tutto (anche radio e podcast); la classifica solo per le canzoni
        if (!counted && song != null && song.isSong && d > 20_000 && listened >= d * FULL_SHARE) {
            counted = true
            addPlay(song)
        }
        if (pendingMs >= 30_000 || (!playing && pendingMs > 0)) {
            addTime(pendingMs)
            pendingMs = 0
        }
    }

    private fun addTime(ms: Long) {
        val c = Calendar.getInstance()
        totalMs += ms
        val day = today()
        dayMs[day] = (dayMs[day] ?: 0) + ms
        hourMs[c.get(Calendar.HOUR_OF_DAY)] += ms
        weekdayMs[(c.get(Calendar.DAY_OF_WEEK) + 5) % 7] += ms // 0 = lunedì
        save()
    }

    private fun addPlay(song: Song) {
        fullPlays++
        songs[song.videoId] = song
        plays.add(song.videoId to System.currentTimeMillis() / 1000)
        // eventi di più di ~1 anno fa: non servono più per le classifiche
        val limit = System.currentTimeMillis() / 1000 - KEEP_PLAYS_DAYS * 86_400L
        plays.removeAll { it.second < limit }
        save()
    }

    // ---- Letture per la pagina Profilo ----

    /** Brano più ascoltato negli ultimi [days] giorni, con il numero di ascolti (a pari merito, il più recente). */
    fun topSong(days: Int): Pair<Song, Int>? {
        val since = System.currentTimeMillis() / 1000 - days * 86_400L
        val recent = plays.filter { it.second >= since }
        if (recent.isEmpty()) return null
        val counts = recent.groupingBy { it.first }.eachCount()
        val lastAt = recent.associate { it.first to it.second }
        val best = counts.keys.maxWith(compareBy<String>({ counts[it] ?: 0 }, { lastAt[it] ?: 0 }))
        return songs[best]?.let { it to (counts[best] ?: 0) }
    }

    /** Artista con più ascolti negli ultimi [days] giorni. */
    fun topArtist(days: Int): Pair<String, Int>? {
        val since = System.currentTimeMillis() / 1000 - days * 86_400L
        val names = plays.filter { it.second >= since }.mapNotNull { songs[it.first]?.artistName?.ifEmpty { null } }
        if (names.isEmpty()) return null
        return names.groupingBy { it }.eachCount().maxBy { it.value }.toPair()
    }

    /** Giorni da quando ci sono statistiche (almeno 1). */
    val days: Long get() = (today() - startDay + 1).coerceAtLeast(1)
    val todayMs: Long get() = dayMs[today()] ?: 0
    val differentSongs: Int get() = songs.size
    /** Fascia oraria con più ascolto: 0 notte, 1 mattina, 2 pomeriggio, 3 sera (null se non c'è ancora). */
    val favoriteMoment: Int?
        get() {
            val parts = longArrayOf(hourMs.slice(0..5).sum(), hourMs.slice(6..11).sum(), hourMs.slice(12..17).sum(), hourMs.slice(18..23).sum())
            return parts.indices.maxBy { parts[it] }.takeIf { parts[it] > 0 }
        }
    /** Giorno della settimana con più ascolto (0 = lunedì), null se non c'è ancora. */
    val favoriteWeekday: Int? get() = weekdayMs.indices.maxBy { weekdayMs[it] }.takeIf { weekdayMs[it] > 0 }
    /** Giorno con più ascolto di sempre (giorno dal 1970 e ms). */
    val bestDay: Pair<Long, Long>? get() = dayMs.maxByOrNull { it.value }?.toPair()

    private fun today(): Long {
        val c = Calendar.getInstance()
        return (c.timeInMillis + c.get(Calendar.ZONE_OFFSET) + c.get(Calendar.DST_OFFSET)) / 86_400_000L
    }

    // ---- Salvataggio ----

    private fun save() {
        val json = JSONObject()
            .put("start", startDay).put("total", totalMs).put("full", fullPlays)
            .put("days", JSONObject().apply { dayMs.forEach { (d, ms) -> put(d.toString(), ms) } })
            .put("hours", JSONArray().apply { hourMs.forEach { put(it) } })
            .put("weekdays", JSONArray().apply { weekdayMs.forEach { put(it) } })
            .put("plays", JSONArray().apply { plays.forEach { put(JSONArray().put(it.first).put(it.second)) } })
            .put("songs", JSONArray().apply { songs.values.forEach { put(it.toJson()) } })
            .toString()
        writer.execute {
            val tmp = File(file.parentFile, "stats.tmp")
            tmp.writeText(json)
            tmp.renameTo(file)
        }
    }

    private fun load(o: JSONObject) {
        startDay = o.optLong("start")
        totalMs = o.optLong("total")
        fullPlays = o.optInt("full")
        o.optJSONObject("days")?.let { d -> d.keys().forEach { k -> dayMs[k.toLong()] = d.optLong(k) } }
        o.optJSONArray("hours")?.let { a -> for (i in 0 until minOf(24, a.length())) hourMs[i] = a.optLong(i) }
        o.optJSONArray("weekdays")?.let { a -> for (i in 0 until minOf(7, a.length())) weekdayMs[i] = a.optLong(i) }
        o.optJSONArray("plays")?.let { a ->
            for (i in 0 until a.length()) a.optJSONArray(i)?.let { plays.add(it.optString(0) to it.optLong(1)) }
        }
        o.optJSONArray("songs")?.let { a ->
            for (i in 0 until a.length()) a.optJSONObject(i)?.let { Song.fromJson(it) }?.let { songs[it.videoId] = it }
        }
    }

}
