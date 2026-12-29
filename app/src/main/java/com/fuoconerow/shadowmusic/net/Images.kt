package com.fuoconerow.shadowmusic.net

import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.SystemClock
import android.util.LruCache
import android.view.View
import android.view.ViewTreeObserver
import android.widget.ImageView
import java.io.File
import java.lang.ref.WeakReference
import java.security.MessageDigest
import java.util.WeakHashMap
import java.util.concurrent.Executors

/**
 * Caricatore di copertine minimale:
 * - scarica in background e decodifica in RGB_565 (metà memoria);
 * - cache in RAM e, sul telefono, nella cartella cache privata dell'app (max ~20 MB,
 *   le meno usate si cancellano): alla riapertura le copertine compaiono subito;
 * - scarica solo ciò che è sullo schermo o vicino, dal più vicino: in una pagina con
 *   centinaia di copertine non si aspetta che arrivino prima quelle fuori schermo;
 * - se un'immagine non arriva (es. app aperta senza rete), la riprova da sola
 *   appena il telefono torna online.
 */
object Images {
    private val cache = object : LruCache<String, Bitmap>((Runtime.getRuntime().maxMemory() / 16).toInt()) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    private val pool = Executors.newFixedThreadPool(3)
    private val options = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.RGB_565 }

    private const val DISK_MAX = 20L * 1024 * 1024
    private const val DISK_TRIM_TO = 15L * 1024 * 1024
    private var dir: File? = null
    private var resolver: android.content.ContentResolver? = null
    private var writes = 0

    /** In attesa di essere visibili: vista -> indirizzo (le viste non più usate spariscono da sole). */
    private val pending = WeakHashMap<ImageView, String>()

    /** Immagini non arrivate, da riprovare quando torna la rete. */
    private val failed = WeakHashMap<ImageView, String>()

    private var started = false
    private var watched: WeakReference<View>? = null
    private var lastCheck = 0L
    private var checkPosted = false
    private val loc = IntArray(2)

    fun init(activity: Activity) {
        resolver = activity.applicationContext.contentResolver
        Net.watchNetwork(activity)
        if (dir == null) dir = File(activity.cacheDir, "img").apply { mkdirs() }
        // a ogni fotogramma (al massimo ogni 80 ms) controlla quali copertine sono entrate in vista
        val decor = activity.window.decorView
        if (watched?.get() !== decor) {
            watched = WeakReference(decor)
            decor.viewTreeObserver.addOnPreDrawListener(ViewTreeObserver.OnPreDrawListener {
                if (pending.isNotEmpty()) scheduleCheck()
                true
            })
        }
        if (started) return
        started = true
        Net.onOnline { retryFailed() }
    }

    private fun retryFailed() {
        val list = failed.entries.map { it.key to it.value }
        failed.clear()
        // solo se la vista mostra ancora quell'immagine (non è stata riciclata per un'altra)
        list.forEach { (view, url) -> if (view.tag == url) load(view, url) }
    }

    /** Scarica (o prende dalla cache) un'immagine e la passa a [done] sul thread principale. */
    fun fetch(url: String?, done: (Bitmap?) -> Unit) {
        if (url.isNullOrEmpty()) return done(null)
        cache.get(url)?.let { return done(it) }
        pool.execute {
            val bmp = get(url)
            if (bmp != null) cache.put(url, bmp)
            Net.main.post { done(bmp) }
        }
    }

    fun load(view: ImageView, url: String?) {
        // il tag evita che una riga riciclata mostri l'immagine di un'altra
        view.tag = url
        failed.remove(view)
        if (url.isNullOrEmpty()) {
            pending.remove(view)
            view.setImageDrawable(null)
            return
        }
        cache.get(url)?.let {
            pending.remove(view)
            view.setImageBitmap(it)
            return
        }
        view.setImageDrawable(null)
        // si scarica quando la vista è (quasi) sullo schermo: lo decide check()
        pending[view] = url
        scheduleCheck()
    }

    private fun scheduleCheck() {
        if (checkPosted) return
        checkPosted = true
        val wait = (80 - (SystemClock.uptimeMillis() - lastCheck)).coerceAtLeast(0)
        Net.main.postDelayed({
            checkPosted = false
            lastCheck = SystemClock.uptimeMillis()
            check()
        }, wait)
    }

    /** Avvia le copertine visibili o vicine allo schermo, dalla più vicina al centro. */
    private fun check() {
        if (pending.isEmpty()) return
        val m = (watched?.get() ?: return).resources.displayMetrics
        val sw = m.widthPixels
        val sh = m.heightPixels
        val ready = ArrayList<Triple<ImageView, String, Int>>()
        for ((view, url) in pending.entries) {
            if (!view.isAttachedToWindow || !view.isShown || view.width == 0) continue
            view.getLocationOnScreen(loc)
            val x = loc[0]
            val y = loc[1]
            // margine: mezzo schermo in ogni direzione, così scorrendo sono già pronte
            if (x > sw * 3 / 2 || x + view.width < -sw / 2 || y > sh * 3 / 2 || y + view.height < -sh / 2) continue
            val dx = x + view.width / 2 - sw / 2
            val dy = y + view.height / 2 - sh / 2
            ready.add(Triple(view, url, dx * dx + dy * dy))
        }
        ready.sortBy { it.third }
        ready.forEach { (view, url) ->
            pending.remove(view)
            start(view, url)
        }
    }

    private fun start(view: ImageView, url: String) {
        pool.execute {
            // nel frattempo la vista può essere stata riciclata per un'altra immagine
            if (view.tag != url) return@execute
            val bmp = get(url)
            if (bmp != null) cache.put(url, bmp)
            Net.main.post {
                if (view.tag != url) return@post
                if (bmp != null) view.setImageBitmap(bmp) else failed[view] = url
            }
        }
    }

    // ---- Disco e rete ----

    /** Dal disco se c'è, altrimenti dalla rete (e la salva sul disco). */
    private fun get(url: String): Bitmap? {
        val file = dir?.let { File(it, key(url)) }
        if (file != null && file.exists()) {
            decode(file.readBytes())?.let {
                file.setLastModified(System.currentTimeMillis()) // usata di recente
                return it
            }
            file.delete() // file rovinato
        }
        val bytes = runCatching {
            if (url.startsWith("content://")) {
                resolver?.openInputStream(android.net.Uri.parse(url))?.use { it.readBytes() }
            } else {
                val c = Net.open(url)
                try {
                    c.inputStream.use { it.readBytes() }
                } finally {
                    c.disconnect()
                }
            }
        }.getOrNull() ?: return null
        val bmp = decode(bytes) ?: return null
        if (file != null) save(file, bytes)
        return bmp
    }

    /**
     * Decodifica riducendo le immagini enormi (es. copertine dei feed da 3000x3000) a circa
     * 600 px per lato: bastano per ogni copertina dell'app e non riempiono la memoria.
     */
    private fun decode(bytes: ByteArray): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 600) sample *= 2
        val opts = BitmapFactory.Options().apply {
            inPreferredConfig = Bitmap.Config.RGB_565
            inSampleSize = sample
        }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
    }

    private fun save(file: File, bytes: ByteArray) {
        runCatching {
            val tmp = File(file.path + ".tmp")
            tmp.writeBytes(bytes)
            tmp.renameTo(file)
        }
        // ogni tanto controlla lo spazio usato
        if (synchronized(this) { ++writes % 50 == 1 }) trim()
    }

    /** Oltre ~20 MB cancella le copertine usate meno di recente fino a ~15 MB. */
    private fun trim() {
        val files = dir?.listFiles() ?: return
        var total = files.sumOf { it.length() }
        if (total <= DISK_MAX) return
        for (f in files.sortedBy { it.lastModified() }) {
            if (total <= DISK_TRIM_TO) break
            total -= f.length()
            f.delete()
        }
    }

    private fun key(url: String): String =
        MessageDigest.getInstance("SHA-1").digest(url.toByteArray()).joinToString("") { "%02x".format(it) }
}
