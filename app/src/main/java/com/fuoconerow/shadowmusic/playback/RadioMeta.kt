package com.fuoconerow.shadowmusic.playback

import com.fuoconerow.shadowmusic.net.Net
import java.io.InputStream

/**
 * Titolo del brano in onda su una radio, dai metadati "ICY" che molte stazioni mettono nel
 * flusso (StreamTitle='Artista - Titolo'). Il lettore di Android non li espone: ogni 20 s si
 * legge un pezzetto del flusso (~16 KB) solo per estrarre il titolo. Le stazioni senza
 * metadati (es. HLS) vengono lasciate stare al primo tentativo.
 */
object RadioMeta {
    @Volatile private var url: String? = null
    private var thread: Thread? = null

    /** Inizia a leggere il titolo per la radio [streamUrl]; [onTitle] sul thread principale. */
    fun start(streamUrl: String, onTitle: (String?) -> Unit) {
        stop()
        url = streamUrl
        thread = Thread {
            var last: String? = null
            while (url == streamUrl) {
                val title = runCatching { read(streamUrl) }.getOrElse { if (it is NoMeta) return@Thread else null }
                if (title != null && title != last && url == streamUrl) {
                    last = title
                    Net.main.post { if (url == streamUrl) onTitle(title) }
                }
                try {
                    Thread.sleep(20_000)
                } catch (_: InterruptedException) {
                    return@Thread
                }
            }
        }.apply {
            isDaemon = true
            start()
        }
    }

    fun stop() {
        url = null
        thread?.interrupt()
        thread = null
    }

    private class NoMeta : Exception()

    /** Un giro: salta i primi "metaint" byte di audio e legge il blocco di metadati. */
    private fun read(streamUrl: String): String? {
        val c = Net.open(streamUrl)
        try {
            c.setRequestProperty("Icy-MetaData", "1")
            val metaint = c.getHeaderField("icy-metaint")?.trim()?.toIntOrNull() ?: throw NoMeta()
            val input = c.inputStream
            skipFully(input, metaint)
            val len = input.read() * 16
            if (len <= 0) return null
            val buf = ByteArray(len)
            var off = 0
            while (off < len) {
                val n = input.read(buf, off, len - off)
                if (n < 0) break
                off += n
            }
            val meta = String(buf, 0, off, Charsets.UTF_8)
            return Regex("StreamTitle='(.*?)';").find(meta)?.groupValues?.get(1)?.trim()?.ifEmpty { null }
        } finally {
            c.disconnect()
        }
    }

    private fun skipFully(input: InputStream, count: Int) {
        var left = count.toLong()
        val buf = ByteArray(8192)
        while (left > 0) {
            val n = input.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
            if (n < 0) return
            left -= n
        }
    }
}
