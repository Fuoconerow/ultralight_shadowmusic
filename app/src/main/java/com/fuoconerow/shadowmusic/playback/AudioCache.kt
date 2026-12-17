package com.fuoconerow.shadowmusic.playback

import android.content.Context
import java.io.File

/**
 * Cache dei brani ascoltati (max 50 MB, i più vecchi vengono eliminati).
 * Un brano completo si riascolta senza nessuna richiesta di rete.
 * Sta nella cartella cache dell'app: Android può svuotarla se serve spazio.
 */
class AudioCache(context: Context) {
    private val dir = File(context.cacheDir, "audio").apply { mkdirs() }

    fun file(videoId: String) = File(dir, "$videoId.m4a")
    private fun marker(videoId: String) = File(dir, "$videoId.ok")

    /** Il file completo, se già scaricato tutto. */
    fun complete(videoId: String): File? {
        val f = file(videoId)
        return if (f.exists() && marker(videoId).exists()) f.also { it.setLastModified(System.currentTimeMillis()) } else null
    }

    fun markComplete(videoId: String) {
        marker(videoId).createNewFile()
    }

    /** Elimina i file meno recenti oltre il limite, tenendo quelli in uso. */
    fun trim(keep: Set<String>) {
        val files = dir.listFiles { f -> f.name.endsWith(".m4a") }?.sortedByDescending { it.lastModified() } ?: return
        var total = 0L
        for (f in files) {
            val id = f.name.removeSuffix(".m4a")
            total += f.length()
            if (total > MAX_BYTES && id !in keep) {
                f.delete()
                marker(id).delete()
            }
        }
        // file parziali abbandonati (senza marcatore e non in uso)
        files.filter { f ->
            val id = f.name.removeSuffix(".m4a")
            id !in keep && !marker(id).exists() && f.exists()
        }.forEach { it.delete() }
    }

    private companion object {
        const val MAX_BYTES = 50L * 1024 * 1024
    }
}
