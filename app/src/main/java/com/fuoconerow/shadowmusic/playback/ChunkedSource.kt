package com.fuoconerow.shadowmusic.playback

import android.media.MediaDataSource
import com.fuoconerow.shadowmusic.net.Net
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile

/**
 * Sorgente audio per MediaPlayer che scarica il file a pezzi da 512 KB.
 *
 * YouTube rallenta molto chi scarica un file intero con una sola richiesta, mentre
 * richieste a pezzi vanno a piena velocità (un brano intero arriva in circa un secondo).
 * I pezzi finiscono in un file di cache: un thread li scarica tutti in ordine (il buffer)
 * e, se l'utente salta avanti, il pezzo richiesto viene scaricato subito.
 */
class ChunkedSource(
    private val url: String,
    private val size: Long,
    file: File,
    /** Chiamato (da un thread di rete) quando il file è completo. */
    private val onComplete: () -> Unit,
) : MediaDataSource() {

    private val chunks = ((size + CHUNK - 1) / CHUNK).toInt()
    private val have = BooleanArray(chunks)
    private val inFlight = HashSet<Int>()
    private val lock = Object()
    private val raf = RandomAccessFile(file, "rw").apply { setLength(size) }
    @Volatile private var closed = false
    @Volatile var downloaded = 0
        private set

    /** Frazione già scaricata (0..1), per la barra del buffer. */
    val buffered: Float get() = if (chunks == 0) 1f else downloaded.toFloat() / chunks

    init {
        Thread({
            try {
                for (i in 0 until chunks) {
                    if (closed) return@Thread
                    ensure(i)
                }
                if (!closed) onComplete()
            } catch (_: Exception) {
                // il pezzo mancante verrà richiesto di nuovo da readAt quando serve
            }
        }, "audio-buffer").apply { isDaemon = true }.start()
    }

    override fun getSize() = size

    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        if (closed) throw IOException("chiusa")
        if (position >= this.size) return -1
        val len = minOf(size.toLong(), this.size - position).toInt()
        val first = (position / CHUNK).toInt()
        val last = ((position + len - 1) / CHUNK).toInt()
        for (c in first..last) ensure(c)
        synchronized(raf) {
            raf.seek(position)
            raf.readFully(buffer, offset, len)
        }
        return len
    }

    /**
     * Android chiama close() anche da componenti interni (es. il MediaMetadataRetriever
     * quando viene eliminato) mentre il lettore sta ancora leggendo: lo ignoriamo e
     * chiudiamo davvero solo con [dispose], quando siamo noi a cambiare brano.
     */
    override fun close() = Unit

    fun dispose() {
        closed = true
        synchronized(lock) { lock.notifyAll() }
        synchronized(raf) { runCatching { raf.close() } }
    }

    /** Garantisce che il pezzo [i] sia su disco, scaricandolo se serve (bloccante). */
    private fun ensure(i: Int) {
        synchronized(lock) {
            while (true) {
                if (have[i]) return
                if (closed) throw IOException("chiusa")
                if (inFlight.add(i)) break
                lock.wait() // qualcun altro lo sta già scaricando
            }
        }
        try {
            val data = download(i)
            synchronized(raf) {
                raf.seek(i.toLong() * CHUNK)
                raf.write(data)
            }
            synchronized(lock) {
                have[i] = true
                downloaded++
            }
        } finally {
            synchronized(lock) {
                inFlight.remove(i)
                lock.notifyAll()
            }
        }
    }

    private fun download(i: Int): ByteArray {
        val start = i.toLong() * CHUNK
        val end = minOf(start + CHUNK, size) - 1
        var error: IOException? = null
        repeat(3) {
            if (closed) throw IOException("chiusa")
            val c = Net.open(url)
            try {
                c.setRequestProperty("Range", "bytes=$start-$end")
                if (c.responseCode !in 200..299) throw IOException("HTTP ${c.responseCode}")
                val out = ByteArray((end - start + 1).toInt())
                c.inputStream.use { input ->
                    var read = 0
                    while (read < out.size) {
                        val n = input.read(out, read, out.size - read)
                        if (n < 0) throw IOException("dati incompleti")
                        read += n
                    }
                }
                return out
            } catch (e: IOException) {
                error = e
            } finally {
                c.disconnect()
            }
        }
        throw error ?: IOException("download fallito")
    }

    private companion object {
        const val CHUNK = 512L * 1024
    }
}
