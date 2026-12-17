package com.fuoconerow.shadowmusic.library

import android.app.AlertDialog
import android.content.Context
import android.text.InputType
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.Toast
import com.fuoconerow.shadowmusic.R
import com.fuoconerow.shadowmusic.net.Song

/** Finestre di dialogo della libreria (tutte di sistema, nessuna libreria esterna). */
object Dialogs {

    /**
     * "Aggiungi a playlist": playlist dell'utente oppure una nuova.
     * [withFavorites] aggiunge in cima Preferiti e Fast Picks: serve dove cuore e stella
     * non ci sono (pressione lunga su un brano); dal player no, hanno già i loro pulsanti.
     */
    fun addToPlaylist(context: Context, song: Song, withFavorites: Boolean = true) {
        val targets = (if (withFavorites) listOf(Library.favorites, Library.fast) else emptyList()) + Library.custom
        // nessuna playlist tra cui scegliere: si passa subito alla creazione
        if (targets.isEmpty()) return newPlaylist(context) { add(context, it, song) }
        val names = targets.map { it.name } + ("+ " + context.getString(R.string.new_playlist))
        AlertDialog.Builder(context)
            .setTitle(R.string.add_to_playlist)
            .setItems(names.toTypedArray()) { _, which ->
                if (which == targets.size) newPlaylist(context) { add(context, it, song) }
                else add(context, targets[which], song)
            }
            .show()
    }

    /** Opzioni di un brano dentro una playlist (pressione lunga). */
    fun songInPlaylist(context: Context, playlist: Library.Playlist, song: Song) {
        val options = arrayOf(context.getString(R.string.add_to_playlist), context.getString(R.string.remove_from_playlist))
        AlertDialog.Builder(context)
            .setTitle(song.title)
            .setItems(options) { _, which ->
                if (which == 0) addToPlaylist(context, song) else {
                    Library.remove(playlist, song)
                    toast(context, context.getString(R.string.removed_from, playlist.name))
                }
            }
            .show()
    }

    /** Opzioni di una playlist dell'utente: rinomina o elimina (le predefinite no). */
    fun playlistOptions(context: Context, playlist: Library.Playlist) {
        if (playlist.builtIn) return
        val options = arrayOf(context.getString(R.string.rename), context.getString(R.string.delete))
        AlertDialog.Builder(context)
            .setTitle(playlist.name)
            .setItems(options) { _, which ->
                if (which == 0) askName(context, R.string.rename, playlist.name) { Library.rename(playlist, it) }
                else AlertDialog.Builder(context)
                    .setMessage(context.getString(R.string.delete_playlist_q, playlist.name))
                    .setPositiveButton(R.string.delete) { _, _ -> Library.delete(playlist) }
                    .setNegativeButton(R.string.cancel, null)
                    .show()
            }
            .show()
    }

    fun newPlaylist(context: Context, onCreated: (Library.Playlist) -> Unit = {}) {
        askName(context, R.string.new_playlist, "") { onCreated(Library.create(it)) }
    }

    private fun askName(context: Context, title: Int, initial: String, done: (String) -> Unit) {
        val dp = context.resources.displayMetrics.density
        val input = EditText(context).apply {
            setText(initial)
            setSelection(initial.length)
            hint = context.getString(R.string.playlist_name)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            maxLines = 1
        }
        val box = FrameLayout(context).apply {
            setPadding((22 * dp).toInt(), (8 * dp).toInt(), (22 * dp).toInt(), 0)
            addView(input)
        }
        AlertDialog.Builder(context)
            .setTitle(title)
            .setView(box)
            .setPositiveButton(if (initial.isEmpty()) R.string.create else R.string.save) { _, _ ->
                val name = input.text.toString().trim()
                if (name.isNotEmpty()) done(name)
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
        input.requestFocus()
    }

    private fun add(context: Context, playlist: Library.Playlist, song: Song) {
        val added = Library.add(playlist, song)
        toast(context, context.getString(if (added) R.string.added_to else R.string.already_in, playlist.name))
    }

    private fun toast(context: Context, text: String) = Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
}
