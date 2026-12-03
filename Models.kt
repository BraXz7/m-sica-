package com.mimusica.app

import android.net.Uri

data class Song(
    val uri: Uri,
    val title: String,
    val artist: String,
    val album: String,
    val durationMs: Long,
    val lrcUri: Uri?,
    /** Solo canciones online: URL de la carátula (las locales la sacan del archivo). */
    val coverUrl: String? = null
) {
    /** true si la canción viene de internet (streaming) y no de un archivo del teléfono. */
    val isOnline: Boolean get() = uri.scheme == "http" || uri.scheme == "https"
}

data class LrcLine(val timeMs: Long, val text: String)

/** Letra encontrada y, si la canción no tenía artista, el artista que se dedujo de la búsqueda. */
data class LyricsResult(val lines: List<LrcLine>, val artist: String? = null)

/** Lector de letras sincronizadas en formato .lrc  ([mm:ss.xx] texto) */
object Lrc {
    private val tag = Regex("""\[(\d{1,2}):(\d{2})(?:[.:](\d{1,3}))?]""")

    fun parse(text: String): List<LrcLine> {
        val out = mutableListOf<LrcLine>()
        for (raw in text.lineSequence()) {
            val matches = tag.findAll(raw).toList()
            if (matches.isEmpty()) continue
            val content = raw.substring(matches.last().range.last + 1).trim()
            for (m in matches) {
                val min = m.groupValues[1].toLong()
                val sec = m.groupValues[2].toLong()
                val frac = m.groupValues[3]
                val ms = if (frac.isEmpty()) 0L else frac.padEnd(3, '0').take(3).toLong()
                out += LrcLine(min * 60_000 + sec * 1_000 + ms, content)
            }
        }
        return out.sortedBy { it.timeMs }
    }
}
