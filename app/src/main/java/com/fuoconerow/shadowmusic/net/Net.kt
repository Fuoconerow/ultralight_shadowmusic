package com.fuoconerow.shadowmusic.net

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.os.Handler
import android.os.Looper
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Connessioni HTTP anonime:
 * - nessun cookie, nessun visitor-id, nessun account;
 * - nessuna cache HTTP su disco;
 * - User-Agent generico al posto di quello di default
 *   ("Dalvik/... (Android 14; <modello telefono>)") che identificherebbe il dispositivo:
 *   quello di Chrome su Windows, uguale per milioni di persone. Con un User-Agent da
 *   browser YouTube comprime le risposte (gzip): ~7 volte meno dati;
 * - nessuna chiamata alle statistiche di ascolto (watchtime/playback/log_event) che
 *   le app ufficiali inviano: YouTube non sa quanto ascolti né quando salti.
 * HttpURLConnection chiede e decomprime gzip da solo.
 */
object Net {
    private const val USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

    /** Chiamati (sul thread principale) quando il telefono torna online. */
    private val onlineListeners = ArrayList<() -> Unit>()
    private var watching = false

    fun onOnline(l: () -> Unit) = onlineListeners.add(l)
    fun offOnline(l: () -> Unit) = onlineListeners.remove(l)

    /** Ascolta il ritorno della rete (per riprovare ciò che era fallito offline). */
    fun watchNetwork(context: Context) {
        if (watching) return
        watching = true
        val cm = context.applicationContext.getSystemService(ConnectivityManager::class.java) ?: return
        runCatching {
            cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    main.post { onlineListeners.toList().forEach { it() } }
                }
            })
        }
    }

    init {
        // un gestore di cookie che non accetta e non manda niente. Non basta "nessun gestore":
        // il lettore di Android per i flussi in rete (radio) ne crea uno suo, per tutta l'app,
        // se non ne trova; da lì anche le richieste a YouTube salverebbero i cookie.
        java.net.CookieHandler.setDefault(object : java.net.CookieHandler() {
            override fun get(uri: java.net.URI?, headers: Map<String, List<String>>?): Map<String, List<String>> = emptyMap()
            override fun put(uri: java.net.URI?, headers: Map<String, List<String>>?) {}
        })
    }

    /** Thread per le chiamate API (2: canzoni e artisti in parallelo). */
    val io: ExecutorService = Executors.newFixedThreadPool(2)

    val main = Handler(Looper.getMainLooper())

    fun open(url: String): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 8_000
            readTimeout = 10_000
            useCaches = false
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", USER_AGENT)
        }
}
