package com.fuoconerow.shadowmusic.net

import android.net.Uri
import android.text.Html

internal object DriveAudiobooks {


    fun folderId(link: String): String? {
        val uri = Uri.parse(link.trim())
        if (uri.scheme != "https" || uri.host != "drive.google.com") return null
        val path = uri.pathSegments
        val id = path.getOrNull(path.indexOf("folders") + 1).takeIf { "folders" in path }
            ?: uri.getQueryParameter("id").takeIf { path == listOf("open") }
        return id?.takeIf { it.matches(Regex("[A-Za-z0-9_-]+")) }
    }

    fun load(id: String): AudiobookFolder {
        val connection = Net.open("https://drive.google.com/embeddedfolderview?id=$id")
        val html = try {
            connection.inputStream.bufferedReader().use { it.readText() }
        } finally {
            connection.disconnect()
        }
        val files = entry.findAll(html).map { match ->
            val name = plainText(match.groupValues[2])

            val file = match.groupValues[1]
            "https://drive.usercontent.google.com/download?id=$file&export=download&confirm=t" to name
        }.distinctBy { it.first }.toList()

        val title = titleTag.find(html)?.groupValues?.get(1)?.let(::plainText).orEmpty().ifBlank { "Audiolibro" }
        return AudiobookFolder.fromFiles(title, files).also { check(it.chapters.isNotEmpty()) }
    }

    private fun plainText(html: String) = Html.fromHtml(html, Html.FROM_HTML_MODE_LEGACY).toString().trim()

    private val titleTag = Regex("""<title>(.*?)</title>""", RegexOption.DOT_MATCHES_ALL)
    private val entry = Regex(
        """<a\b[^>]+href="https://drive\.google\.com/file/d/([A-Za-z0-9_-]+)/[^"]*"[^>]*>(?:(?!</a>).)*?<div class="flip-entry-title">([^<]+)</div>""",
        RegexOption.DOT_MATCHES_ALL,
    )
}
