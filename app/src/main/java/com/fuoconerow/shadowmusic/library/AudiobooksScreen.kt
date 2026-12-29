package com.fuoconerow.shadowmusic.library

import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.text.InputType
import android.view.Gravity
import android.view.LayoutInflater
import android.text.TextWatcher
import android.text.Editable
import android.widget.EditText
import android.widget.ImageView
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.fuoconerow.shadowmusic.R
import com.fuoconerow.shadowmusic.net.AudiobookFolder
import com.fuoconerow.shadowmusic.net.DriveAudiobooks
import com.fuoconerow.shadowmusic.net.Images
import com.fuoconerow.shadowmusic.net.Net
import com.fuoconerow.shadowmusic.net.Podcast
import com.fuoconerow.shadowmusic.net.PodcastPage
import com.fuoconerow.shadowmusic.net.Song
import org.json.JSONArray
import org.json.JSONObject

internal class AudiobooksScreen(
    private val list: LinearLayout,
    private val pickFiles: (Intent) -> Unit,
    private val openPage: ((() -> Unit)?, () -> PodcastPage) -> Unit,
    private val refresh: () -> Unit,

) {
    private val context = list.context
    private val resolver = context.contentResolver
    private val prefs = context.getSharedPreferences("audiobooks", 0)
    private val books = readBooks().toMutableList()
    private var linkDraft = ""
    private var importing = false

    private data class Book(val id: String, val title: String, val chapters: List<Song>, val cover: String?)

    fun render() {
        heading("I miei audiolibri")
        val controls = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(16), 0, px(16), px(8))
        }
        val link = EditText(context).apply {
            hint = "URL della cartella Drive"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            isSingleLine = true
            setText(linkDraft)
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    linkDraft = s?.toString().orEmpty()
                }
                override fun afterTextChanged(s: Editable?) = Unit
            })
            setTextSize(15f)
            setPadding(px(14), 0, px(14), 0)
            setBackgroundResource(R.drawable.bg_search)
        }
        controls.addView(link, LinearLayout.LayoutParams(-1, px(48)))
        val row = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        val add = pill(if (importing) "Caricamento…" else "Aggiungi link") { addLink(link) }.apply {
            isEnabled = !importing
        }
        row.addView(add, LinearLayout.LayoutParams(0, px(44), 1f).apply { marginEnd = px(8) })
        row.addView(pill("Cartella o file") {
            linkDraft = link.text.toString()
            chooseLocal()
        }, LinearLayout.LayoutParams(0, px(44), 1f))
        controls.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(8) })
        list.addView(controls)

        books.forEach { book ->
            list.addView(LayoutInflater.from(context).inflate(R.layout.item_station, list, false).apply {
                findViewById<TextView>(R.id.title).apply {
                    maxLines = 2
                    text = book.title
                }
                findViewById<TextView>(R.id.subtitle).text =
                    context.getString(R.string.audiobooks_chapters, book.chapters.size)
                findViewById<View>(R.id.star).visibility = View.GONE
                findViewById<ImageView>(R.id.thumb).apply {
                    val fallback = (parent as android.widget.FrameLayout).getChildAt(0) as ImageView
                    fallback.setImageResource(R.drawable.ic_book)
                    fallback.setColorFilter(context.getColor(R.color.lime))
                    clipToOutline = true
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    Images.load(this, book.cover)
                }
                setOnClickListener {
                    openPage({
                        books.remove(book)
                        saveBooks()
                        refresh()
                    }) {
                        val podcast = Podcast(book.id, book.title, "", book.cover)
                        PodcastPage(podcast, null, book.chapters, null)
                    }
                }
            })
        }

    }

    private fun addLink(input: EditText) {
        val link = input.text.toString()
        val folderId = DriveAudiobooks.folderId(link)
        if (folderId == null) {
            input.error = "Inserisci il link di una cartella Google Drive"
            return
        }
        linkDraft = link
        importing = true
        context.getSystemService(android.view.inputmethod.InputMethodManager::class.java)
            ?.hideSoftInputFromWindow(input.windowToken, 0)
        refresh()
        Net.io.execute {
            val result = runCatching { DriveAudiobooks.load(folderId) }
            Net.main.post {
                importing = false
                result.onSuccess { folder ->
                    linkDraft = ""
                    addBook("drive:$folderId", folder.title, folder.chapters, folder.cover)
                }.onFailure {
                    message("Cartella Drive non accessibile o senza MP3/M4A. Controlla la condivisione del link.")
                    refresh()
                }
            }
        }
    }

    private fun chooseLocal() {
        AlertDialog.Builder(context)
            .setTitle("Scegli cartella o file")
            .setItems(arrayOf("Cartella", "File audio")) { _, choice ->
                val intent = if (choice == 0) Intent(Intent.ACTION_OPEN_DOCUMENT_TREE) else {
                    Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = "audio/*"
                        putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                    }
                }
                intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
                pickFiles(intent)
            }
            .show()
    }

    fun addFiles(data: Intent) {
        val tree = data.data?.takeIf { DocumentsContract.isTreeUri(it) }
        val files = buildList {
            data.data?.takeIf { tree == null }?.let(::add)
            data.clipData?.let { clip ->
                for (i in 0 until clip.itemCount) clip.getItemAt(i).uri?.let(::add)
            }
        }.distinct()
        Net.io.execute {
            val result = runCatching {
                if (tree != null) {
                    keepAccess(tree)
                    readFolder(tree)
                } else {
                    val chapters = files.map { uri ->
                        keepAccess(uri)
                        uri.toString() to displayName(uri)
                    }
                    val name = if (chapters.size == 1) chapters.first().second.substringBeforeLast('.') else "Audiolibro"
                    AudiobookFolder(name, chapters)
                }
            }
            Net.main.post {
                if (!list.isAttachedToWindow) return@post
                val book = result.getOrNull()
                if (book == null || book.chapters.isEmpty()) message("Nessun file audio accessibile")
                else if (tree != null) addBook("local:$tree", book.title, book.chapters, book.cover)
                else nameFiles(book.title, book.chapters)
            }
        }
    }

    private fun keepAccess(uri: Uri) =
        resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)

    private fun readFolder(tree: Uri): AudiobookFolder {
        val id = DocumentsContract.getTreeDocumentId(tree)
        val root = DocumentsContract.buildDocumentUriUsingTree(tree, id)
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, id)
        val fields = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
        )
        val files = buildList {
            resolver.query(children, fields, null, null, null)?.use { cursor ->
                while (cursor.moveToNext()) {
                    val name = cursor.getString(1) ?: continue
                    val mime = cursor.getString(2).orEmpty()
                    if (mime != DocumentsContract.Document.MIME_TYPE_DIR) {
                        val uri = DocumentsContract.buildDocumentUriUsingTree(tree, cursor.getString(0))
                        add(uri.toString() to name)
                    }
                }
            }
        }
        return AudiobookFolder.fromFiles(displayName(root), files)
    }

    private fun displayName(uri: Uri): String =
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        } ?: "Audiolibro"

    private fun nameFiles(name: String, chapters: List<Pair<String, String>>) {
        val input = EditText(context).apply {
            isSingleLine = true
            setText(name)
            selectAll()
        }
        AlertDialog.Builder(context)
            .setTitle("Titolo dell’audiolibro")
            .setView(input)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton("Aggiungi") { _, _ ->
                addBook("files:${chapters.map { it.first }.sorted().hashCode()}", input.text.toString().trim().ifBlank { name }, chapters)
            }
            .show()
    }

    private fun addBook(id: String, title: String, files: List<Pair<String, String>>, cover: String? = null) {
        val chapters = files.sortedBy { (_, name) -> number.replace(name.lowercase()) { it.value.padStart(12, '0') } }
            .map { (url, name) -> chapter("audiobook:$url", name.substringBeforeLast('.'), title, id, url, cover) }
        books.removeAll { it.id == id }
        books.add(Book(id, title, chapters, cover))
        saveBooks()
        refresh()
    }

    private fun chapter(
        id: String, name: String, book: String, bookId: String, url: String,
        thumb: String?,
    ) = Song(
        videoId = id, title = name, artists = book, artistName = "",
        artistId = null, album = null, albumId = bookId, duration = null, thumb = thumb,
        kind = Song.AUDIOBOOK, url = url,
    )

    private fun readBooks(): List<Book> {
        val json = JSONArray(prefs.getString("books", "[]"))
        return List(json.length()) { index ->
            val book = json.getJSONObject(index)
            val title = book.getString("title")
            val chapters = book.getJSONArray("chapters")
            val id = book.optString("id").ifBlank { "local:" + chapters.getJSONObject(0).getString("id") }
            Book(id, title, List(chapters.length()) { Song.fromJson(chapters.getJSONObject(it).put("ali", id)) },
                book.optString("cover").ifBlank { null })
        }
    }

    private fun saveBooks() {
        val json = JSONArray()
        books.forEach { book ->
            json.put(JSONObject().put("id", book.id).put("title", book.title)
                .putOpt("cover", book.cover).put("chapters", JSONArray(book.chapters.map { it.toJson() })))
        }
        prefs.edit().putString("books", json.toString()).apply()
    }

    private fun heading(label: String) {
        list.addView((LayoutInflater.from(context).inflate(R.layout.home_section_title, list, false) as TextView).apply {
            text = label
            if (list.childCount == 0) setPadding(paddingLeft, px(12), paddingRight, paddingBottom)
        })
    }

    private fun pill(label: String, click: () -> Unit) = TextView(context).apply {
        text = label
        textSize = 14f
        gravity = Gravity.CENTER
        setTextColor(context.getColor(R.color.lime))
        setBackgroundResource(R.drawable.bg_pill_lime)
        setOnClickListener { click() }
    }

    private fun message(text: String) = Toast.makeText(context, text, Toast.LENGTH_LONG).show()

    private fun px(value: Int) = (value * context.resources.displayMetrics.density).toInt()

    private companion object {
        val number = Regex("[0-9]+")
    }
}
