package com.mimusica.app

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Catálogo online: Jamendo (música con licencia Creative Commons, streaming completo).
 * Requiere un client_id gratuito de https://developer.jamendo.com
 * Cada canción devuelve la URL directa del audio, que ExoPlayer reproduce igual que un archivo local.
 */
object OnlineCatalog {
    private const val BASE = "https://api.jamendo.com/v3.0/tracks/"

    /** client_id de Jamendo (solo lectura). Se usa por defecto; en la app se puede cambiar. */
    const val DEFAULT_CLIENT_ID = "87e72c8e"

    /** Busca por texto; con la búsqueda vacía devuelve lo más popular de la semana. */
    suspend fun search(clientId: String, query: String): Result<List<Song>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val q = query.trim()
                val url = "$BASE?client_id=${enc(clientId.trim())}&format=json&limit=40" +
                    "&audioformat=mp32&imagesize=600" +
                    if (q.isEmpty()) "&order=popularity_week" else "&search=${enc(q)}"
                val root = JSONObject(get(url))
                val headers = root.optJSONObject("headers")
                if (headers?.optString("status") == "failed") {
                    throw IOException(headers.optString("error_message", "Jamendo rechazó la petición"))
                }
                val arr = root.optJSONArray("results") ?: return@runCatching emptyList()
                val out = ArrayList<Song>(arr.length())
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val audio = o.optString("audio", "")
                    if (audio.isBlank()) continue
                    out += Song(
                        uri = Uri.parse(audio),
                        title = o.optString("name", "Sin título"),
                        artist = o.optString("artist_name", "Artista desconocido"),
                        album = o.optString("album_name", "").ifBlank { "Sencillo" },
                        durationMs = o.optLong("duration", 0L) * 1000L,
                        lrcUri = null,
                        coverUrl = o.optString("image", "").ifBlank { null }
                    )
                }
                out
            }
        }

    suspend fun fetchBitmap(url: String): Bitmap? = withContext(Dispatchers.IO) {
        try {
            val bytes = getBytes(url)
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        } catch (e: Exception) {
            null
        }
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    private fun get(url: String): String = String(getBytes(url), Charsets.UTF_8)

    private fun getBytes(url: String): ByteArray {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 10_000
            conn.readTimeout = 10_000
            conn.setRequestProperty("User-Agent", "BraasMusic/1.0")
            val code = conn.responseCode
            if (code != 200) throw IOException("Error HTTP $code")
            return conn.inputStream.use { it.readBytes() }
        } finally {
            conn.disconnect()
        }
    }
}
