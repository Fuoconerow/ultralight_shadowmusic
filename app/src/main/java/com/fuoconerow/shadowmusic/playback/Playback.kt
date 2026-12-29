package com.fuoconerow.shadowmusic.playback

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Build
import android.os.PowerManager
import com.fuoconerow.shadowmusic.library.Library
import com.fuoconerow.shadowmusic.library.Shows
import com.fuoconerow.shadowmusic.library.Stats
import com.fuoconerow.shadowmusic.net.Net
import com.fuoconerow.shadowmusic.net.Song
import com.fuoconerow.shadowmusic.net.YtMusic
import java.io.IOException

/**
 * Motore di riproduzione unico dell'app (UI, notifica e controlli Bluetooth lo usano tutti).
 * - Lettore: MediaPlayer di sistema, nessuna libreria.
 * - Buffer: [ChunkedSource] scarica il brano a pezzi in cache; i brani completi
 *   si riascoltano senza rete.
 * - Coda: il brano scelto + la sua "radio" (brani simili) generata da YouTube Music,
 *   oppure una playlist. Modalità casuale opzionale.
 * - Pre-buffer: a 20 secondi dalla fine scarica già il brano successivo.
 * Tutti i metodi vanno chiamati dal thread principale.
 */
object Playback {
    enum class State { IDLE, LOADING, PLAYING, PAUSED }

    /** Ripetizione: nessuna, tutta la coda, oppure il brano attuale una volta in più. */
    enum class Repeat { OFF, ALL, ONE }

    var state = State.IDLE
        private set
    /** Messaggio d'errore dell'ultimo caricamento (null = tutto ok). */
    var error: String? = null
        private set
    val queue = ArrayList<Song>()
    var index = -1
        private set
    val current: Song? get() = queue.getOrNull(index)
    var repeat = Repeat.OFF
        private set

    /** Radio: titolo del brano in onda (dai metadati del flusso), se la stazione lo manda. */
    var nowPlaying: String? = null
        private set

    /** Da dove arriva la coda ("Fast Picks", nome playlist, album…): mostrato in cima al player. */
    var source: String? = null
        private set

    /** Riproduzione casuale attiva. */
    var shuffle = false
        private set
    /** Ordine originale della coda, per tornare indietro quando si disattiva la modalità casuale. */
    private var unshuffled: List<Song>? = null

    private lateinit var app: Context
    private lateinit var cache: AudioCache
    private lateinit var audio: AudioManager

    private var player: MediaPlayer? = null
    private var stream: ChunkedSource? = null
    private var prepared = false
    private var generation = 0
    /** Brano di partenza della coda automatica in corso (o appena scaricata). */
    var radioSeed: String? = null
        private set
    /** Ultima coda automatica scaricata (brano di partenza -> brani simili), riusata da Discover. */
    var lastRadio: Pair<String, List<Song>>? = null
        private set
    private val listeners = ArrayList<() -> Unit>()

    fun init(context: Context) {
        if (::app.isInitialized) return
        app = context.applicationContext
        Stats.init(app)
        Shows.init(app)
        cache = AudioCache(app)
        audio = app.getSystemService(AudioManager::class.java)
        // ricorda quale client di YouTube ha funzionato l'ultima volta
        val prefs = app.getSharedPreferences("player", Context.MODE_PRIVATE)
        prefs.getString("client", null)?.let { YtMusic.preferredClient = it }
        YtMusic.onClientChanged = { prefs.edit().putString("client", it).apply() }
    }

    fun addListener(l: () -> Unit) = listeners.add(l)
    fun removeListener(l: () -> Unit) = listeners.remove(l)
    private fun changed() {
        Stats.tick() // tempo di ascolto e ascolti completi (solo sul telefono)
        listeners.toList().forEach { it() }
    }

    // ---- Comandi ----

    /** Riproduce [song] e genera la coda automatica a partire da lui. */
    fun play(song: Song, source: String? = null) {
        setQueue(listOf(song), 0, source ?: "Brani simili a ${song.title}")
        load()
        fetchRadio(song)
    }

    /** Riproduce una lista (playlist, Fast Picks…) partendo da [start]. */
    fun playList(songs: List<Song>, start: Int, shuffled: Boolean = false, source: String? = null) {
        if (songs.isEmpty()) return
        setQueue(songs, start.coerceIn(songs.indices), source)
        if (shuffled) {
            // casuale anche il primo brano
            index = (queue.indices).random()
            shuffle = false
            toggleShuffle()
        }
        load()
    }

    /**
     * Riproduce [song] seguito dalla sua coda automatica (brani a tema) in ordine casuale.
     * Usato dai Fast Picks della Home.
     */
    fun playRadioShuffled(song: Song, source: String) {
        setQueue(listOf(song), 0, source)
        // modalità casuale già attiva: i brani della radio arriveranno mescolati
        shuffle = true
        unshuffled = listOf(song)
        // Prima si mostra il nuovo brano (il player si apre subito, fluido), poi il lavoro
        // pesante del caricamento parte a animazione finita: il brano vecchio si ferma subito.
        val gen = ++generation
        // solo pausa, immediata: liberare il lettore può costare decimi di secondo e
        // bloccherebbe l'apertura del player. Lo libera load() poco dopo.
        runCatching { player?.pause() }
        prepared = false
        state = State.LOADING
        error = null
        changed()
        Net.main.postDelayed({
            if (gen != generation) return@postDelayed
            load()
            fetchRadio(song)
        }, START_DELAY_MS)
    }

    /**
     * Sposta un brano nella coda (riordino a trascinamento). L'ordine scelto a mano
     * diventa quello definitivo: se era attiva la modalità casuale, si spegne.
     */
    fun moveInQueue(from: Int, to: Int) {
        if (from !in queue.indices || to !in queue.indices || from == to) return
        val nextBefore = queue.getOrNull(index + 1)?.videoId
        queue.add(to, queue.removeAt(from))
        index = when {
            from == index -> to
            from < index && to >= index -> index - 1
            from > index && to <= index -> index + 1
            else -> index
        }
        shuffle = false
        unshuffled = null
        // è cambiato il brano successivo: il pre-buffer va rifatto
        if (queue.getOrNull(index + 1)?.videoId != nextBefore) cancelPrefetch()
        changed()
    }

    /** Attiva/disattiva la riproduzione casuale (mescola solo i brani dopo quello attuale). */
    fun toggleShuffle() {
        val now = current
        if (!shuffle) {
            unshuffled = ArrayList(queue)
            if (now != null) {
                val rest = queue.filterIndexed { i, _ -> i != index }.shuffled()
                queue.clear()
                queue.add(now)
                queue.addAll(rest)
                index = 0
            } else queue.shuffle()
        } else {
            unshuffled?.let { original ->
                // ripristina l'ordine, più eventuali brani aggiunti nel frattempo
                val extra = queue.filter { s -> original.none { it.videoId == s.videoId } }
                queue.clear()
                queue.addAll(original)
                queue.addAll(extra)
                index = queue.indexOfFirst { it.videoId == now?.videoId }.coerceAtLeast(0)
            }
            unshuffled = null
        }
        shuffle = !shuffle
        cancelPrefetch() // il brano successivo è cambiato
        changed()
    }

    private fun setQueue(songs: List<Song>, start: Int, source: String?) {
        saveAudiobookPosition()
        this.source = source
        radioSeed = null
        shuffle = false
        unshuffled = null
        cancelPrefetch()
        queue.clear()
        queue.addAll(songs)
        index = start
    }

    fun playAt(i: Int) {
        if (i !in queue.indices) return
        saveAudiobookPosition()
        index = i
        load()
    }

    fun next() {
        when {
            index < queue.size - 1 -> playAt(index + 1)
            repeat == Repeat.ALL && queue.isNotEmpty() -> playAt(0) // ripeti tutta la coda
        }
    }

    /** Tocco sul pulsante ripeti: nessuna -> tutta la coda -> brano una volta -> nessuna. */
    fun cycleRepeat() {
        repeat = when (repeat) {
            Repeat.OFF -> Repeat.ALL
            Repeat.ALL -> Repeat.ONE
            Repeat.ONE -> Repeat.OFF
        }
        changed()
    }

    /** Indietro: oltre i 3 secondi ricomincia il brano, altrimenti va al precedente. */
    fun previous() {
        if (position > 3000 || index == 0) seekTo(0) else playAt(index - 1)
    }

    fun toggle() = if (state == State.PLAYING) pause() else resume()

    fun pause() {
        saveEpisodePosition(force = true) // in pausa si salva subito dove si è arrivati
        resumeOnFocusGain = false
        resumeAfterSeek = false
        if (state == State.LOADING) {
            // Pausa mentre carica (es. rete debole in auto): il caricamento si annulla e il
            // comando funziona sempre. Prima restava "bloccato" su LOADING e play/pausa da
            // volante e notifica venivano ignorati finché non si cambiava brano.
            generation++
            Net.main.removeCallbacks(loadWatchdog)
            release()
            state = State.PAUSED
            changed()
            return
        }
        if (state == State.PLAYING) {
            player?.pause()
            state = State.PAUSED
            stopListeningNoisy()
            changed()
        }
    }

    fun resume() {
        when {
            current == null || state == State.LOADING -> return
            // es. dopo un errore, dopo stop() o messo in pausa mentre caricava: si ricarica
            !prepared -> load(resumeAt = pendingSeek)
            prepared && state != State.PLAYING -> {
                if (!requestFocus()) return
                player?.start()
                state = State.PLAYING
                listenNoisy()
                changed()
            }
        }
    }

    /**
     * Salto preciso. Se sta suonando: pausa, salto, e ripartenza solo a salto completato.
     * Saltare "al volo" su molti telefoni (audio passato in blocchi al processore dedicato)
     * fa perdere il primo pezzo dopo il salto: es. l'attacco del basso a inizio brano
     * sparisce una volta sì e una no.
     */
    fun seekTo(ms: Int) {
        val mp = player
        if (prepared && mp != null) {
            if (state == State.PLAYING) {
                mp.pause()
                resumeAfterSeek = true
            }
            mp.seekTo(ms.toLong(), MediaPlayer.SEEK_CLOSEST)
        }
        changed()
    }

    private var resumeAfterSeek = false

    /** Ferma tutto e libera le risorse (la coda resta). */
    fun stop() {
        saveAudiobookPosition()
        RadioMeta.stop()
        generation++
        cancelPrefetch()
        release()
        state = State.IDLE
        abandonFocus()
        changed()
    }

    val position: Int get() = if (prepared) player?.currentPosition ?: 0 else 0
    val duration: Int get() = if (prepared) player?.duration?.coerceAtLeast(0) ?: 0 else 0
    /** Quanto del brano è già scaricato (0..1). */
    val buffered: Float get() = stream?.buffered ?: if (prepared) 1f else 0f

    // ---- Caricamento ----

    /** [resumeAt]: posizione da cui ripartire (usata dal nuovo tentativo automatico). */
    private fun load(resumeAt: Int = 0) {
        val song = current ?: return
        if (song.videoId != retriedSong) retriedSong = null
        autoAdvancing = false
        pendingSeek = resumeAt
        val gen = ++generation
        release()
        state = State.LOADING
        error = null
        armWatchdog(gen)
        changed()
        PlayerService.start(app)
        if (song.isSong) Library.played(song) // radio ed episodi non vanno in Recently played

        // radio: il flusso in diretta si legge così com'è (niente cache, niente pre-buffer)
        nowPlaying = null
        if (song.isRadio) {
            song.url?.let { u -> RadioMeta.start(u) { t -> nowPlaying = t; changed() } }
            cancelPrefetch()
            val url = song.url
            if (url == null) fail(gen, IOException("Radio non disponibile")) else prepare(gen) { it.setDataSource(url) }
            return
        }
        RadioMeta.stop()
        // episodio: riparte da dove ci si era fermati
        if (song.isEpisode && resumeAt == 0) pendingSeek = Shows.resumeAt(song.videoId)
        // episodio da feed RSS: l'mp3 si legge così com'è (si può spostare e riprendere)
        val mp3 = song.url
        if (song.isEpisode && mp3 != null) {
            cancelPrefetch()
            val uri = android.net.Uri.parse(mp3)
            if (uri.scheme == "content") {
                Net.io.execute {
                    val opened = runCatching {
                        app.contentResolver.openAssetFileDescriptor(uri, "r")
                            ?: throw IOException("File audio non disponibile")
                    }
                    Net.main.post {
                        opened.onSuccess { descriptor ->
                            descriptor.use {
                                if (gen == generation) prepare(gen) { player -> player.setDataSource(it) }
                            }
                        }.onFailure { fail(gen, it) }
                    }
                }
            } else {
                prepare(gen) { it.setDataSource(mp3) }
            }
            return
        }

        val id = song.videoId
        // il pre-buffer aveva già iniziato a scaricare proprio questo brano: lo riuso
        val pre = if (prefetchId == id) prefetchSource else null
        if (pre == null) cancelPrefetch() else {
            prefetchId = null
            prefetchSource = null
        }
        cache.trim(setOf(id))
        val cached = cache.complete(id)
        if (cached != null) {
            pre?.dispose()
            prepare(gen) { it.setDataSource(cached.path) }
            return
        }
        if (pre != null) {
            stream = pre
            prepare(gen) { it.setDataSource(pre) }
            return
        }
        Net.io.execute {
            // episodi (parlato, anche di ore): qualità leggera, ~21 MB l'ora invece di ~57
            val result = runCatching { YtMusic.audio(id, lowQuality = song.isEpisode) }
            Net.main.post {
                if (gen != generation) return@post
                result.onSuccess { audio ->
                    val src = ChunkedSource(audio.url, audio.size, cache.file(id)) { cache.markComplete(id) }
                    stream = src
                    prepare(gen) { it.setDataSource(src) }
                }.onFailure { fail(gen, it) }
            }
        }
    }

    private fun prepare(gen: Int, setSource: (MediaPlayer) -> Unit) {
        val mp = MediaPlayer()
        player = mp
        mp.setAudioAttributes(ATTRIBUTES)
        mp.setWakeMode(app, PowerManager.PARTIAL_WAKE_LOCK)
        mp.setOnPreparedListener {
            if (gen != generation) return@setOnPreparedListener
            prepared = true
            current?.takeIf { it.isAudiobook }?.let { chapter ->
                chapter.albumId?.let { Shows.noteAudiobookChapter(it, chapter.videoId) }
            }
            Net.main.removeCallbacks(loadWatchdog)
            if (pendingSeek > 0) it.seekTo(pendingSeek.toLong(), MediaPlayer.SEEK_CLOSEST)
            pendingSeek = 0
            tick()
            if (requestFocus()) {
                it.start()
                state = State.PLAYING
                listenNoisy()
            } else {
                state = State.PAUSED
            }
            changed()
        }
        mp.setOnSeekCompleteListener {
            if (gen != generation) return@setOnSeekCompleteListener
            if (resumeAfterSeek && state == State.PLAYING) it.start()
            resumeAfterSeek = false
        }
        mp.setOnCompletionListener {
            if (gen != generation) return@setOnCompletionListener
            current?.takeIf { it.isEpisode }?.let { Shows.savePosition(it.videoId, duration, duration, completed = it.isAudiobook) }
            if (repeat == Repeat.ONE) {
                // il brano riparte una volta sola, poi la ripetizione si spegne da sola
                repeat = Repeat.OFF
                it.seekTo(0)
                it.start()
                changed()
                return@setOnCompletionListener
            }
            if (index < queue.size - 1 || repeat == Repeat.ALL) next() else if (radioSeed != null) {
                // coda di brani simili finita (es. YouTube ne aveva dati pochi o la richiesta
                // era fallita): se ne chiedono altri e si prosegue, come una radio infinita
                android.util.Log.w("ShadowMusic", "fine coda radio (${queue.size} brani): ne chiedo altri")
                state = State.LOADING
                changed()
                extendRadio(thenNext = true)
            } else {
                android.util.Log.w("ShadowMusic", "fine coda (${queue.size} brani): pausa")
                state = State.PAUSED
                it.seekTo(0)
                changed()
            }
        }
        mp.setOnErrorListener { _, what, extra ->
            if (gen == generation) fail(gen, IOException("Errore lettore ($what/$extra)"))
            true
        }
        try {
            setSource(mp)
            mp.prepareAsync()
        } catch (e: Exception) {
            fail(gen, e)
        }
    }

    private fun fail(gen: Int, e: Throwable) {
        if (gen != generation) return
        android.util.Log.w("ShadowMusic", "riproduzione fallita: ${current?.videoId}", e)
        val song = current
        val at = position
        release()
        state = State.PAUSED
        when {
            // brano non disponibile: inutile riprovare, si passa al successivo
            e is YtMusic.UnplayableException -> {
                error = "Brano non disponibile" + if (index < queue.size - 1) ": passo al successivo" else ""
                autoAdvancing = index < queue.size - 1
                Net.main.postDelayed({
                    autoAdvancing = false
                    if (gen == generation && index < queue.size - 1) next() else changed()
                }, 1500)
            }
            // rete instabile o download interrotto: un nuovo tentativo automatico, dal punto in cui era
            song != null && retriedSong != song.videoId -> {
                retriedSong = song.videoId
                error = null
                state = State.LOADING
                Net.main.postDelayed({ if (gen == generation) load(resumeAt = at) }, 1000)
            }
            else -> error = e.message ?: "Errore"
        }
        changed()
    }

    /**
     * Caricamento bloccato (rete che sparisce a metà, server che non risponde): oltre
     * [LOAD_TIMEOUT_MS] si considera fallito, così scatta il nuovo tentativo automatico
     * invece di restare fermi per sempre con i comandi che non rispondono.
     */
    private var watchdogGen = 0
    private val loadWatchdog = Runnable {
        if (watchdogGen == generation && state == State.LOADING && !prepared) {
            fail(watchdogGen, IOException("Caricamento troppo lento"))
        }
    }

    private fun armWatchdog(gen: Int) {
        watchdogGen = gen
        Net.main.removeCallbacks(loadWatchdog)
        Net.main.postDelayed(loadWatchdog, LOAD_TIMEOUT_MS)
    }

    /**
     * Un passaggio automatico è in arrivo (salto del brano non disponibile): il servizio
     * deve restare in primo piano, perché da background Android non gli permette di
     * tornarci e il telefono congelerebbe l'app a metà.
     */
    var autoAdvancing = false
        private set

    /** Brano per cui è già stato fatto il nuovo tentativo automatico (uno solo per brano). */
    private var retriedSong: String? = null
    private var pendingSeek = 0

    private fun release() {
        prepared = false
        resumeAfterSeek = false
        stopListeningNoisy()
        player?.let { runCatching { it.reset(); it.release() } }
        player = null
        stream?.dispose()
        stream = null
    }

    // ---- Pre-buffer del brano successivo ----

    private var prefetchId: String? = null
    private var prefetchSource: ChunkedSource? = null
    private val ticker = Runnable { tick() }

    /** Episodio in ascolto: ricorda il punto (salvato al massimo ogni 10 s). */
    private fun saveAudiobookPosition() {
        if (current?.isAudiobook == true) saveEpisodePosition(force = true)
    }

    private fun saveEpisodePosition(force: Boolean = false) {
        val song = current ?: return
        if (!song.isEpisode || !prepared || state != State.PLAYING) return
        Shows.savePosition(
            song.videoId, position, if (song.isAudiobook) 0 else duration,
            flush = force && song.isAudiobook,
        )
    }

    /** Controllo una volta al secondo: a 20 s dalla fine inizia a scaricare il prossimo. */
    private fun tick() {
        Net.main.removeCallbacks(ticker)
        if (!prepared) return
        Stats.tick()
        saveEpisodePosition()
        val d = duration
        if (d > 0 && d - position <= PREFETCH_MS) {
            // ultimi brani della coda automatica: se ne chiedono altri prima che finisca
            if (radioSeed != null && index >= queue.size - 2) extendRadio(thenNext = false)
            prefetchNext()
        }
        Net.main.postDelayed(ticker, 1000)
    }

    private fun prefetchNext() {
        if (repeat == Repeat.ONE) return // il prossimo è di nuovo questo brano
        val next = queue.getOrNull(index + 1)
            ?: (if (repeat == Repeat.ALL) queue.firstOrNull() else null) ?: return
        if (next.isRadio || next.url != null) return // radio e mp3 dei feed: niente pre-buffer
        val id = next.videoId
        if (prefetchId == id || cache.complete(id) != null) return
        cancelPrefetch()
        prefetchId = id
        Net.io.execute {
            val stream = runCatching { YtMusic.audio(id, lowQuality = next.isEpisode) }.getOrNull()
            Net.main.post {
                if (prefetchId != id || stream == null) return@post
                // la ChunkedSource scarica subito tutto il file in cache
                prefetchSource = ChunkedSource(stream.url, stream.size, cache.file(id)) { cache.markComplete(id) }
            }
        }
    }

    private fun cancelPrefetch() {
        prefetchSource?.dispose()
        prefetchSource = null
        prefetchId = null
    }

    /** Aggiunge alla coda i brani simili al brano di partenza. */
    private fun fetchRadio(seed: Song) {
        radioSeed = seed.videoId
        Net.io.execute {
            val songs = runCatching { YtMusic.radio(seed.videoId) }.getOrDefault(emptyList())
            Net.main.post {
                if (songs.isNotEmpty()) lastRadio = seed.videoId to songs
                if (radioSeed != seed.videoId) return@post
                val have = queue.mapTo(HashSet()) { it.videoId }
                val added = songs.filter { have.add(it.videoId) }
                // in modalità casuale anche i nuovi brani arrivano mescolati
                queue.addAll(if (shuffle) added.shuffled() else added)
                unshuffled = unshuffled?.plus(added)
                changed()
            }
        }
    }

    private var extending = false

    /**
     * Allunga la coda automatica con i brani simili a quello attuale.
     * [thenNext]: la riproduzione era ferma a fine coda e riparte col primo brano aggiunto.
     */
    private fun extendRadio(thenNext: Boolean) {
        val from = current ?: return
        if (extending) return
        extending = true
        val token = radioSeed
        val gen = generation
        Net.io.execute {
            val songs = runCatching { YtMusic.radio(from.videoId) }.getOrDefault(emptyList())
            Net.main.post {
                extending = false
                if (radioSeed != token) return@post
                val have = queue.mapTo(HashSet()) { it.videoId }
                val added = songs.filter { have.add(it.videoId) }
                queue.addAll(if (shuffle) added.shuffled() else added)
                unshuffled = unshuffled?.plus(added)
                if (thenNext && gen == generation) {
                    if (added.isNotEmpty()) { next(); return@post }
                    // niente da aggiungere (rete assente): si ferma come prima
                    state = State.PAUSED
                    player?.seekTo(0)
                }
                changed()
            }
        }
    }

    // ---- Focus audio (chiamate, altre app) e cuffie scollegate ----

    private var resumeOnFocusGain = false
    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS -> pause()
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> if (state == State.PLAYING) {
                pause()
                resumeOnFocusGain = true
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> player?.setVolume(0.2f, 0.2f)
            AudioManager.AUDIOFOCUS_GAIN -> {
                player?.setVolume(1f, 1f)
                if (resumeOnFocusGain) resume()
                resumeOnFocusGain = false
            }
        }
    }
    private val focusRequest by lazy {
        AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(ATTRIBUTES)
            .setOnAudioFocusChangeListener(focusListener, Net.main)
            .build()
    }

    private fun requestFocus() =
        audio.requestAudioFocus(focusRequest) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED

    private fun abandonFocus() {
        audio.abandonAudioFocusRequest(focusRequest)
    }

    private var noisyRegistered = false
    private val noisy = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = pause()
    }

    private fun listenNoisy() {
        if (noisyRegistered) return
        val filter = IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
        if (Build.VERSION.SDK_INT >= 33) app.registerReceiver(noisy, filter, Context.RECEIVER_NOT_EXPORTED)
        else app.registerReceiver(noisy, filter)
        noisyRegistered = true
    }

    private fun stopListeningNoisy() {
        if (!noisyRegistered) return
        runCatching { app.unregisterReceiver(noisy) }
        noisyRegistered = false
    }

    private const val PREFETCH_MS = 20_000
    private const val LOAD_TIMEOUT_MS = 20_000L
    /** Attesa prima di caricare un Fast Pick: il tempo dell'animazione di apertura del player. */
    private const val START_DELAY_MS = 280L

    private val ATTRIBUTES: AudioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
        .build()
}
