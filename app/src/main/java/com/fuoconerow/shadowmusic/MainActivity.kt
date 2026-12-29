package com.fuoconerow.shadowmusic

import android.app.Activity
import android.app.Dialog
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.DocumentsContract
import android.speech.RecognizerIntent
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.Window
import android.view.WindowInsets
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.CheckBox
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.fuoconerow.shadowmusic.browse.Details
import com.fuoconerow.shadowmusic.home.HomeScreen
import com.fuoconerow.shadowmusic.library.Discover
import com.fuoconerow.shadowmusic.library.Library
import com.fuoconerow.shadowmusic.library.LibraryExport
import com.fuoconerow.shadowmusic.library.OldAppImport
import com.fuoconerow.shadowmusic.library.PlaylistView
import com.fuoconerow.shadowmusic.library.PlaylistsScreen
import com.fuoconerow.shadowmusic.library.ShowsScreen
import com.fuoconerow.shadowmusic.net.Images
import com.fuoconerow.shadowmusic.net.Net
import com.fuoconerow.shadowmusic.playback.Playback
import com.fuoconerow.shadowmusic.ui.HomeBackdrop
import com.fuoconerow.shadowmusic.ui.PlayerUi
import com.fuoconerow.shadowmusic.ui.SwipePager

class MainActivity : Activity() {

    /** Una voce della barra in basso: icona, etichetta e layout della pagina. */
    private class Tab(val icon: Int, val label: Int, val layout: Int)

    // Ordine: Preferiti, Playlist | Home (con ricerca) al centro | Radio&Podcast, Impostazioni
    private val tabs = listOf(
        Tab(R.drawable.ic_favorite, R.string.tab_favorites, R.layout.page_favorites),
        Tab(R.drawable.ic_playlist, R.string.tab_playlists, R.layout.page_playlists),
        Tab(R.drawable.ic_home, R.string.tab_home, R.layout.page_home),
        Tab(R.drawable.ic_radio, R.string.tab_radio, R.layout.page_radio),
        Tab(R.drawable.ic_settings, R.string.tab_settings, R.layout.page_settings),
    )
    private val homeIndex = 2
    private val playlistsIndex = 1

    private lateinit var pager: SwipePager
    private lateinit var home: HomeScreen
    private lateinit var settingsScreen: SettingsScreen
    private lateinit var shows: ShowsScreen
    private lateinit var player: PlayerUi
    private lateinit var playlists: PlaylistsScreen
    private lateinit var details: Details
    private lateinit var barItems: List<Pair<ImageView, TextView>>
    private var lime = 0
    private var dim = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        lime = getColor(R.color.lime)
        dim = getColor(R.color.text_dim)

        pager = findViewById(R.id.pager)
        tabs.forEach { layoutInflater.inflate(it.layout, pager, true) }
        // Un solo sfondo, fermo, dietro schede e dettagli: scorrono solo i contenuti.
        (pager.parent as View).background = HomeBackdrop(this)
        Settings.init(this)
        Library.init(this)
        Playback.init(this)
        Discover.init()
        Images.init(this)
        player = PlayerUi(findViewById(R.id.root))
        val openPlayer = { player.open() }
        details = Details(findViewById(R.id.details), base = pager, onPlay = openPlayer)
        player.onArtistClick = { details.openArtist(it) }
        player.onAlbumClick = { details.openAlbum(it) }
        player.onPodcastClick = { details.openPodcast(it) }
        player.onSearch = { q ->
            details.clear()
            pager.setPage(homeIndex)
            home.search(q)
        }
        home = HomeScreen(pager.page(homeIndex), onSongClick = { song ->
            Playback.play(song)
            player.open()
        }, onPlay = openPlayer, onVoice = voiceIntent().takeIf { canResolve(it) }?.let { { startVoice() } },
            onArtistClick = { details.openArtist(it) },
            onAlbumClick = { details.openAlbum(it) },
            onMoodClick = { details.openMood(it) },
            onImportGuide = { openImportGuide() },
            onPodcastClick = { details.openPodcast(it) },
            onProfile = { details.openProfile() },
            onMoreArtists = { q, list -> details.openArtistList(q, list) },
            onMoreAlbums = { q, list -> details.openAlbumList(q, list) })
        PlaylistView(pager.page(0).findViewById(R.id.favorites_view), onBack = null, onPlay = openPlayer,
            onArtistClick = { details.openArtist(it) })
            .bind(Library.favorites)
        playlists = PlaylistsScreen(pager.page(1), onPlay = openPlayer)
        shows = ShowsScreen(pager.page(3), onPlay = openPlayer, onPodcastClick = { details.openPodcast(it) },
            onPickAudiobook = { startActivityForResult(it, REQUEST_AUDIOBOOK) },
            onOpenAudiobook = details::openAudiobook)
        settingsScreen = SettingsScreen(pager.page(4), onExport = { exportAll() }, onImport = { pickImportFolder() })
        buildBottomBar(findViewById(R.id.bottom_bar))

        pager.onPageSelected = { index ->
            // Radio & Podcast: le liste iniziali si scaricano solo quando la scheda viene aperta
            if (index == 3) shows.onShown()
            hideKeyboard()
            highlight(index)
        }
        val start = savedInstanceState?.getInt(KEY_PAGE, homeIndex) ?: homeIndex
        pager.setPage(start, animate = false)
        highlight(start)

        drawEdgeToEdge(findViewById(R.id.root))
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(KEY_PAGE, pager.currentPage)
    }

    private fun buildBottomBar(bar: LinearLayout) {
        val dp = resources.displayMetrics.density
        val ripple = TypedValue().also {
            theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, it, true)
        }.resourceId

        barItems = tabs.mapIndexed { index, tab ->
            val icon = ImageView(this).apply {
                setImageResource(tab.icon)
                layoutParams = LinearLayout.LayoutParams((24 * dp).toInt(), (24 * dp).toInt())
            }
            val label = TextView(this).apply {
                setText(tab.label)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                maxLines = 1
                gravity = Gravity.CENTER
                setPadding(0, (3 * dp).toInt(), 0, 0)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                )
            }
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(0, (10 * dp).toInt(), 0, (10 * dp).toInt())
                setBackgroundResource(ripple)
                contentDescription = getString(tab.label)
                addView(icon)
                addView(label)
                setOnClickListener {
                    // Home toccata mentre si è già in Home: torna alla Home pulita
                    // la barra resta visibile sopra il player: toccarla lo riduce
                    player.close()
                    details.clear()
                    // Home riporta sempre alla Home pulita (anche dai risultati o dal player)
                    if (index == homeIndex) home.goHome()
                    // Playlist riporta sempre all'elenco, chiudendo la playlist aperta
                    if (index == playlistsIndex) playlists.goToList(animate = pager.currentPage == playlistsIndex)
                    pager.setPage(index)
                }
                bar.addView(this, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            }
            icon to label
        }
    }

    /** Solo icona ed etichetta diventano lime: nessun altro indicatore. */
    private fun highlight(selected: Int) {
        barItems.forEachIndexed { i, (icon, label) ->
            val color = if (i == selected) lime else dim
            icon.imageTintList = ColorStateList.valueOf(color)
            label.setTextColor(color)
        }
    }

    /** Disegna sotto status bar e barra di navigazione, lasciando lo spazio giusto. */
    @Suppress("DEPRECATION")
    private fun drawEdgeToEdge(root: View) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            // niente fascia grigia dietro la barra di navigazione di sistema
            window.isNavigationBarContrastEnforced = false
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.setDecorFitsSystemWindows(false)
        } else {
            root.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        }
        root.setOnApplyWindowInsetsListener { v, insets ->
            val top: Int
            val bottom: Int
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val bars = insets.getInsets(WindowInsets.Type.systemBars())
                top = bars.top; bottom = bars.bottom
            } else {
                top = insets.systemWindowInsetTop; bottom = insets.systemWindowInsetBottom
            }
            v.setPadding(0, top, 0, bottom)
            insets
        }
    }

    private fun hideKeyboard() {
        val imm = getSystemService(InputMethodManager::class.java)
        imm?.hideSoftInputFromWindow(pager.windowToken, 0)
    }

    /** Indietro: torna alla Home; in Home chiude suggerimenti/risultati; poi esce. */
    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        when {
            player.onBack() -> Unit
            details.onBack() -> Unit
            pager.currentPage == PLAYLISTS_INDEX && playlists.onBack() -> Unit
            pager.currentPage != homeIndex -> pager.setPage(homeIndex)
            home.onBack() -> Unit
            else -> @Suppress("DEPRECATION") super.onBackPressed()
        }
    }

    // ---- Ricerca vocale (riconoscimento di sistema, preferibilmente offline) ----

    private fun voiceIntent() = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        .putExtra(RecognizerIntent.EXTRA_PROMPT, getString(R.string.voice_prompt))
        .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        // offline se il telefono ha il pacchetto lingua: la voce non lascia il telefono
        .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)

    private fun canResolve(intent: Intent) = packageManager.queryIntentActivities(intent, 0).isNotEmpty()

    private fun startVoice() {
        runCatching { startActivityForResult(voiceIntent(), REQUEST_VOICE) }
    }

    @Deprecated("Deprecated in Java")
    override fun onResume() {
        super.onResume()
        // la vecchia app può essere stata installata o tolta nel frattempo
        if (::home.isInitialized) {
            home.updateBell()
            home.checkEpisodes()
        }
    }

    // ---- Recupero dalla vecchia app ----

    private var importGuide: View? = null

    private fun openImportGuide() {
        importGuide = details.openImportGuide(
            onOpenOld = { OldAppImport.launchIntent(this)?.let { runCatching { startActivity(it) } } },
            onPick = {
                val pick = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
                    .putExtra(DocumentsContract.EXTRA_INITIAL_URI, OldAppImport.initialFolder)
                runCatching { startActivityForResult(pick, REQUEST_IMPORT) }
            },
        )
    }

    /**
     * "Importa" nelle Impostazioni: si sceglie una cartella e l'app riconosce da sola cosa contiene
     * (Download/ShadowMusic = "Esporta tutto" di questa app, Download/DarkshadowMusic = vecchia app).
     */
    private fun pickImportFolder() {
        val start = if (OldAppImport.isInstalled(this)) OldAppImport.initialFolder else LibraryExport.folderUri
        val pick = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).putExtra(DocumentsContract.EXTRA_INITIAL_URI, start)
        runCatching { startActivityForResult(pick, REQUEST_IMPORT) }
    }

    /** Legge i file esportati dalla cartella scelta, chiede cosa importare e lo aggiunge alla libreria. */
    private fun importFrom(tree: Uri) {
        val status = importGuide?.findViewById<TextView>(R.id.guide_status)
        status?.apply {
            setText(R.string.import_reading)
            visibility = View.VISIBLE
        }
        Net.io.execute {
            val exported = runCatching { OldAppImport.read(this, tree) }.getOrDefault(emptyList())
            Net.main.post {
                status?.visibility = View.GONE
                // riconosce da sé la provenienza: file della vecchia app o "Esporta tutto" di questa
                afterRead(exported, status, fromOldApp = exported.any { it.fromOldApp })
            }
        }
    }

    /** Dopo la lettura: cosa importare (caselle), poi controllo e importazione. */
    private fun afterRead(exported: List<OldAppImport.Exported>, status: TextView?, fromOldApp: Boolean) {
        val summary = OldAppImport.summary(exported)
        if (summary.isEmpty()) {
            showMessage(R.drawable.ic_info, getString(R.string.import_none_title), getString(R.string.import_none))
            return
        }
        chooseImport(summary) { kinds -> runImport(OldAppImport.only(exported, kinds), status, fromOldApp) }
    }

    /** Solo canzoni: controlla i brani (avanzamento nella guida), poi importa e mostra l'esito. */
    private fun runImport(exported: List<OldAppImport.Exported>, status: TextView?, fromOldApp: Boolean) {
        status?.apply {
            setText(R.string.import_reading)
            visibility = View.VISIBLE
        }
        Net.io.execute {
            val checked = OldAppImport.check(exported) { done, total ->
                status?.text = getString(R.string.import_checking, done, total)
            }
            Net.main.post {
                status?.visibility = View.GONE
                val r = OldAppImport.apply(checked)
                if (fromOldApp) {
                    Settings.oldAppImported = true
                    home.updateBell()
                }
                val text = StringBuilder(getString(R.string.import_done, r.favorites, r.playlists))
                if (r.fast > 0) text.append('\n').append(getString(R.string.import_done_fast, r.fast))
                if (r.replaced > 0) text.append('\n').append(getString(R.string.import_replaced, r.replaced))
                if (r.excluded.isNotEmpty()) {
                    text.append("\n\n").append(getString(R.string.import_excluded, r.excluded.size))
                    r.excluded.take(5).forEach { text.append("\n• ").append(it) }
                    if (r.excluded.size > 5) text.append("\n…")
                }
                showMessage(R.drawable.ic_favorite, getString(R.string.import_done_title), text.toString())
            }
        }
    }

    /** "Cosa vuoi importare?": una casella per ciascuna voce presente nei file, tutte già spuntate. */
    private fun chooseImport(summary: Map<OldAppImport.Kind, Int>, onGo: (Set<OldAppImport.Kind>) -> Unit) {
        val v = layoutInflater.inflate(R.layout.popup_import_choice, null)
        val list = v.findViewById<LinearLayout>(R.id.choice_list)
        val lime = getColor(R.color.lime)
        val chosen = LinkedHashSet(summary.keys)
        val dialog = Dialog(this)
        val go = v.findViewById<View>(R.id.choice_go)
        summary.forEach { (kind, n) ->
            val label = getString(when (kind) {
                OldAppImport.Kind.FAVORITES -> R.string.import_choose_fav
                OldAppImport.Kind.FAST -> R.string.import_choose_fast
                OldAppImport.Kind.PLAYLISTS -> R.string.import_choose_lists
            })
            val count = if (kind == OldAppImport.Kind.PLAYLISTS) getString(R.string.import_lists_n, n)
            else getString(R.string.import_songs_n, n)
            list.addView(CheckBox(this).apply {
                text = android.text.SpannableStringBuilder(label).append("  ").also { sb ->
                    val start = sb.length
                    sb.append(count)
                    sb.setSpan(android.text.style.ForegroundColorSpan(getColor(R.color.text_dim)), start, sb.length, 0)
                }
                setTextColor(getColor(R.color.text))
                textSize = 16f
                isChecked = true
                buttonTintList = android.content.res.ColorStateList(
                    arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                    intArrayOf(lime, getColor(R.color.text_dim)),
                )
                minHeight = (44 * resources.displayMetrics.density).toInt()
                setOnCheckedChangeListener { _, on ->
                    if (on) chosen.add(kind) else chosen.remove(kind)
                    // senza nulla di spuntato non c'è niente da importare
                    go.isEnabled = chosen.isNotEmpty()
                    go.alpha = if (chosen.isNotEmpty()) 1f else 0.4f
                }
            })
        }
        v.findViewById<View>(R.id.choice_cancel).setOnClickListener { dialog.dismiss() }
        go.setOnClickListener {
            dialog.dismiss()
            onGo(chosen.toSet())
        }
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.setContentView(v)
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout((300 * resources.displayMetrics.density).toInt(), WindowManager.LayoutParams.WRAP_CONTENT)
        }
        dialog.show()
    }

    // ---- Esporta tutto ----

    /** Da Android 10 salva direttamente in Download/ShadowMusic; prima si sceglie dove salvarlo. */
    private fun exportAll() {
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            val (content, r) = LibraryExport.build()
            Net.io.execute {
                val ok = runCatching { LibraryExport.writeToDownloads(this, content) }.isSuccess
                Net.main.post { exportDone(ok, r) }
            }
            return
        }
        pickExportFile()
    }

    private fun exportDone(ok: Boolean, r: LibraryExport.Result) {
        if (ok) showMessage(R.drawable.ic_download, getString(R.string.export_done_title),
            getString(R.string.export_done, r.favorites, r.fast, r.playlists))
        else showMessage(R.drawable.ic_info, getString(R.string.export_done_title), getString(R.string.export_failed))
    }

    /** Android 8–9: finestra standard per scegliere dove salvare il file. */
    private fun pickExportFile() {
        val create = Intent(Intent.ACTION_CREATE_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("application/json")
            .putExtra(Intent.EXTRA_TITLE, LibraryExport.suggestedName())
        runCatching { startActivityForResult(create, REQUEST_EXPORT) }
    }

    private fun exportTo(uri: Uri) {
        val (content, r) = LibraryExport.build()
        Net.io.execute {
            val ok = runCatching { LibraryExport.write(this, uri, content) }.isSuccess
            Net.main.post { exportDone(ok, r) }
        }
    }

    /** Messaggio nello stile dell'app: icona lime, titolo, testo e OK. */
    private fun showMessage(icon: Int, title: String, text: String) {
        val v = layoutInflater.inflate(R.layout.popup_message, null)
        val dialog = Dialog(this)
        v.findViewById<ImageView>(R.id.msg_icon).setImageResource(icon)
        v.findViewById<TextView>(R.id.msg_title).text = title
        v.findViewById<TextView>(R.id.msg_text).text = text
        v.findViewById<View>(R.id.msg_ok).setOnClickListener { dialog.dismiss() }
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.setContentView(v)
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout((300 * resources.displayMetrics.density).toInt(), WindowManager.LayoutParams.WRAP_CONTENT)
        }
        dialog.show()
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode == REQUEST_AUDIOBOOK) {
            if (resultCode == RESULT_OK && data != null) shows.importAudiobook(data)
            return
        }
        if (requestCode == REQUEST_EXPORT) {
            data?.data?.takeIf { resultCode == RESULT_OK }?.let(::exportTo)
            return
        }
        if (requestCode == REQUEST_IMPORT) {
            data?.data?.takeIf { resultCode == RESULT_OK }?.let(::importFrom)
            return
        }
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_VOICE || resultCode != RESULT_OK) return
        val text = data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull() ?: return
        player.close()
        pager.setPage(homeIndex)
        home.searchFor(text)
    }

    private companion object {
        const val REQUEST_VOICE = 7
        const val REQUEST_IMPORT = 8
        const val REQUEST_EXPORT = 9
        const val REQUEST_AUDIOBOOK = 10
        const val KEY_PAGE = "page"
        const val PLAYLISTS_INDEX = 1
    }
}
