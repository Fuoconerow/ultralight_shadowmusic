package com.fuoconerow.shadowmusic.net

import java.util.Locale

internal data class AudiobookFolder(
    val title: String,
    val chapters: List<Pair<String, String>>,
    val cover: String? = null,
) {
    companion object {
        fun fromFiles(title: String, files: List<Pair<String, String>>): AudiobookFolder {
            val chapters = files.filter { (_, name) -> extension(name) in audioExtensions }
            val cover = files.filter { (_, name) -> extension(name) in imageExtensions }
                .minWithOrNull(compareBy<Pair<String, String>>(
                    { (_, name) -> name.substringBeforeLast('.').lowercase(Locale.ROOT) !in coverNames },
                    { (_, name) -> name.lowercase(Locale.ROOT) },
                ))?.first
            return AudiobookFolder(title, chapters, cover)
        }

        private fun extension(name: String) = name.substringAfterLast('.', "").lowercase(Locale.ROOT)

        private val audioExtensions = setOf("mp3", "m4a")
        private val imageExtensions = setOf("jpg", "jpeg", "png")
        private val coverNames = setOf("cover", "copertina", "folder", "front")
    }
}
