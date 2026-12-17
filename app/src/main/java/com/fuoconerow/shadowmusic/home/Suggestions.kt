package com.fuoconerow.shadowmusic.home

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.ImageView
import android.widget.ListView
import android.widget.TextView
import com.fuoconerow.shadowmusic.R
import com.fuoconerow.shadowmusic.net.Net
import com.fuoconerow.shadowmusic.net.YtMusic

/**
 * Pannello sotto il campo di ricerca:
 * - campo vuoto: le ultime 20 ricerche (salvate sul telefono);
 * - mentre si scrive: ricerche passate che contengono il testo + suggerimenti di YouTube Music,
 *   chiesti solo dopo una breve pausa di digitazione e da 2 lettere in su.
 * Tocco = cerca. La x (o la pressione lunga) su una ricerca passata la elimina.
 */
class Suggestions(
    context: Context,
    private val list: ListView,
    /** Dove si salvano le ricerche recenti: ogni barra di ricerca ha la sua lista. */
    private val key: String = KEY,
    /** Suggerimenti di YouTube Music mentre si scrive (solo nella Home). */
    private val remote: Boolean = true,
    private val onPick: (String) -> Unit,
) {
    private class Item(val text: String, val fromHistory: Boolean)

    private val prefs = context.getSharedPreferences("search", Context.MODE_PRIVATE)
    private val history: MutableList<String> =
        prefs.getString(key, null)?.split('\n')?.filter { it.isNotBlank() }?.toMutableList() ?: ArrayList()

    private val items = ArrayList<Item>()
    private val inflater = LayoutInflater.from(context)
    private var generation = 0
    private var pending = ""
    private val fetch = Runnable { fetchRemote() }

    private val adapter = object : BaseAdapter() {
        override fun getCount() = items.size
        override fun getItem(position: Int) = items[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val v = convertView ?: inflater.inflate(R.layout.item_suggestion, parent, false)
            val item = items[position]
            v.findViewById<TextView>(R.id.title).text = item.text
            v.findViewById<ImageView>(R.id.icon)
                .setImageResource(if (item.fromHistory) R.drawable.ic_history else R.drawable.ic_search)
            // x a destra: solo sulle ricerche recenti, le toglie dalla cronologia
            v.findViewById<View>(R.id.remove).apply {
                visibility = if (item.fromHistory) View.VISIBLE else View.GONE
                setOnClickListener { forget(item) }
            }
            return v
        }
    }

    init {
        attach()
    }

    /** Collega il pannello all'elenco (serve quando due barre condividono lo stesso elenco). */
    fun attach() {
        list.adapter = adapter
        list.setOnItemClickListener { _, _, position, _ -> onPick(items[position].text) }
        list.setOnItemLongClickListener { _, _, position, _ ->
            val item = items[position]
            if (!item.fromHistory) return@setOnItemLongClickListener false
            forget(item)
            true
        }
    }

    private fun forget(item: Item) {
        history.remove(item.text)
        save()
        items.remove(item)
        adapter.notifyDataSetChanged()
    }

    /** Ricorda una ricerca fatta (in cima, senza doppioni, massimo 20). */
    fun remember(query: String) {
        history.removeAll { it.equals(query, ignoreCase = true) }
        history.add(0, query)
        while (history.size > MAX_HISTORY) history.removeAt(history.size - 1)
        save()
    }

    /** Aggiorna il pannello per il testo attuale del campo. */
    fun update(text: String) {
        val q = text.trim()
        Net.main.removeCallbacks(fetch)
        generation++
        items.clear()
        val local = if (q.isEmpty()) history else history.filter { it.contains(q, ignoreCase = true) }.take(4)
        local.forEach { items.add(Item(it, true)) }
        adapter.notifyDataSetChanged()
        list.setSelection(0)
        if (remote && q.length >= 2) {
            pending = q
            Net.main.postDelayed(fetch, DEBOUNCE_MS)
        }
    }

    /** Ferma eventuali richieste in attesa (es. quando si avvia la ricerca). */
    fun cancel() {
        Net.main.removeCallbacks(fetch)
        generation++
    }

    private fun fetchRemote() {
        val gen = generation
        val q = pending
        Net.io.execute {
            val remote = runCatching { YtMusic.suggestions(q) }.getOrDefault(emptyList())
            Net.main.post {
                if (gen != generation) return@post
                val shown = items.mapTo(HashSet()) { it.text.lowercase() }
                remote.filter { shown.add(it.lowercase()) }.forEach { items.add(Item(it, false)) }
                adapter.notifyDataSetChanged()
            }
        }
    }

    private fun save() = prefs.edit().putString(key, history.joinToString("\n")).apply()

    private companion object {
        const val KEY = "history"
        const val MAX_HISTORY = 20
        const val DEBOUNCE_MS = 300L
    }
}
