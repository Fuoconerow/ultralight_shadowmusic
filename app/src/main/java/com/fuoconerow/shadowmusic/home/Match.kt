package com.fuoconerow.shadowmusic.home

import java.text.Normalizer

/** Confronti "tolleranti" tra la ricerca e nomi/titoli. */
object Match {
    private val MARKS = Regex("\\p{M}+")
    private val NON_ALNUM = Regex("[^a-z0-9]+")

    /** "Beyoncé - Halo!" -> "beyonce halo" */
    fun norm(s: String): String =
        Normalizer.normalize(s, Normalizer.Form.NFD).replace(MARKS, "")
            .lowercase().replace(NON_ALNUM, " ").trim()

    /**
     * L'artista è pertinente alla ricerca? Esempi con "coldplay": Coldplay sì, Rihanna no.
     * Con "vasco": Vasco Rossi, Vasco Brondi, El Vasco sì.
     * Con "coldplay yellow": Coldplay sì (la ricerca inizia col nome).
     */
    fun artist(name: String, query: String): Boolean {
        val n = norm(name)
        val q = norm(query)
        if (n.isEmpty() || q.isEmpty()) return false
        return n == q ||
            n.startsWith("$q ") || n.startsWith(q) && q.length >= 3 ||
            q.startsWith("$n ") ||
            n.replace(" ", "") == q.replace(" ", "") ||
            // parola singola contenuta nel nome come parola intera ("vasco" in "el vasco")
            (' ' !in q && q.length >= 3 && q in n.split(' '))
    }

    /**
     * La ricerca è il titolo di questo brano? ("danza kuduro" -> "Danza Kuduro (Version MTO)",
     * "in the end" -> "In the End"; anche "linkin park in the end").
     */
    fun title(title: String, query: String): Boolean {
        val t = norm(title)
        val q = norm(query)
        if (t.isEmpty() || q.length < 2) return false
        return t == q || t.startsWith("$q ") || (t.length >= 3 && (q.startsWith("$t ") || q.endsWith(" $t")))
    }

    /** Parti tra parentesi o dopo " - ": "Blue (Da Ba Dee) - Remix" -> "(Da Ba Dee)", "- Remix". */
    private val EXTRA = Regex("\\([^)]*\\)|\\[[^\\]]*\\]|\\s[-\u2013\u2014]\\s.*$")

    /** Indizi di una versione alternativa, cercati solo nelle parti tra parentesi o dopo il trattino. */
    private val VARIANT = Regex(
        "\\b(remix|rmx|sped up|speed up|slowed|reverb|nightcore|cover|karaoke|instrumental|" +
            "strumentale|acapella|a cappella|live|acoustic|acustica|lofi|lo fi|8d|tiktok|" +
            "(female|male|girl|boy|piano|slow|fast) version|versione (femminile|maschile|piano))\\b"
    )

    /**
     * Quanto un brano è pertinente alla ricerca (0 = il più pertinente):
     * 0. il titolo, senza le parti tra parentesi, è proprio la ricerca
     *    ("blue" -> "Blue (Da Ba Dee)"; anche "coldplay yellow" -> Yellow di Coldplay);
     * 1. il titolo inizia con la ricerca ("blue" -> "Blue Monday");
     * 2. come sopra, ma è una versione alternativa (remix, female version, sped up, live...);
     * 3. tutto il resto.
     */
    fun songRank(title: String, artist: String, query: String): Int {
        val q = norm(query)
        if (q.length < 2) return 3
        val base = norm(title.replace(EXTRA, " "))
        val extra = norm(EXTRA.findAll(title).joinToString(" ") { it.value })
        val a = norm(artist)
        val exact = base == q || (a.isNotEmpty() && base.isNotEmpty() && (q == "$a $base" || q == "$base $a"))
        val starts = !exact && (base.startsWith("$q ") || norm(title).startsWith("$q "))
        if (!exact && !starts) return 3
        return when {
            VARIANT.containsMatchIn(extra) -> 2
            exact -> 0
            else -> 1
        }
    }
}
