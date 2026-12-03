package com.mimusica.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlin.math.abs

object Library {
    private val AUDIO_EXT = setOf("mp3", "m4a", "aac", "flac", "ogg", "opus", "wav", "wma")

    suspend fun scan(ctx: Context, tree: Uri, onProgress: (Int) -> Unit): List<Song> =
        withContext(Dispatchers.IO) {
            val root = DocumentFile.fromTreeUri(ctx, tree) ?: return@withContext emptyList()
            val audio = mutableListOf<Pair<String, DocumentFile>>()
            val lrc = HashMap<String, Uri>()

            fun walk(dir: DocumentFile, path: String) {
                for (f in dir.listFiles()) {
                    val name = f.name ?: continue
                    if (f.isDirectory) {
                        walk(f, "$path/$name")
                        continue
                    }
                    val ext = name.substringAfterLast('.', "").lowercase()
                    val base = name.substringBeforeLast('.').lowercase()
                    if (ext == "lrc") {
                        lrc["$path/$base"] = f.uri
                    } else if (ext in AUDIO_EXT || f.type?.startsWith("audio/") == true) {
                        audio += path to f
                    }
                }
            }
            walk(root, "")

            val songs = ArrayList<Song>(audio.size)
            for ((path, f) in audio) {
                val base = (f.name ?: "Sin título").substringBeforeLast('.')
                songs += readSong(ctx, f.uri, base, lrc["$path/${base.lowercase()}"])
                onProgress(songs.size)
            }
            songs.sortedBy { it.title.lowercase() }
        }

    private fun readSong(ctx: Context, uri: Uri, fallbackTitle: String, lrc: Uri?): Song {
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(ctx, uri)
            fun tag(key: Int) = r.extractMetadata(key)?.takeIf { it.isNotBlank() }
            Song(
                uri = uri,
                title = tag(MediaMetadataRetriever.METADATA_KEY_TITLE) ?: fallbackTitle,
                artist = tag(MediaMetadataRetriever.METADATA_KEY_ARTIST) ?: "Artista desconocido",
                album = tag(MediaMetadataRetriever.METADATA_KEY_ALBUM) ?: "Álbum desconocido",
                durationMs = tag(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L,
                lrcUri = lrc
            )
        } catch (e: Exception) {
            Song(uri, fallbackTitle, "Artista desconocido", "Álbum desconocido", 0L, lrc)
        } finally {
            r.release()
        }
    }

    fun loadCover(ctx: Context, uri: Uri, maxSize: Int = 800): Bitmap? {
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(ctx, uri)
            val bytes = r.embeddedPicture ?: return null
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
            opts.inSampleSize = maxOf(1, maxOf(opts.outWidth, opts.outHeight) / maxSize)
            opts.inJustDecodeBounds = false
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        } catch (e: Exception) {
            null
        } finally {
            r.release()
        }
    }

    /** 1) .lrc junto a la canción, 2) caché local, 3) búsqueda en LRCLIB (gratis) y se guarda en caché. */
    fun loadLyrics(ctx: Context, song: Song): List<LrcLine> {
        val local = loadLocalLrc(ctx, song.lrcUri)
        if (local.isNotEmpty()) return local
        return fetchOnline(ctx, song)
    }

    private fun loadLocalLrc(ctx: Context, lrcUri: Uri?): List<LrcLine> {
        if (lrcUri == null) return emptyList()
        return try {
            val text = ctx.contentResolver.openInputStream(lrcUri)
                ?.use { it.readBytes().toString(Charsets.UTF_8) } ?: return emptyList()
            Lrc.parse(text)
        } catch (e: Exception) {
            emptyList()
        }
    }

    private fun fetchOnline(ctx: Context, song: Song): List<LrcLine> {
        val dir = File(ctx.filesDir, "lyrics").apply { mkdirs() }
        val cache = File(dir, "${song.uri.toString().hashCode()}.lrc")
        if (cache.exists()) return Lrc.parse(cache.readText())
        return try {
            val title = song.title
                .replace(Regex("""\(.*?\)|\[.*?]"""), "")
                .replace(Regex("""^\d{1,3}\s*[-._)]\s*"""), "")
                .trim().ifBlank { song.title }
            val hasArtist = !song.artist.startsWith("Artista")
            val durSec = song.durationMs / 1000
            var synced: String? = null

            // 1) Consulta exacta: artista + título + duración.
            if (hasArtist && durSec > 0) {
                val body = httpGet(
                    "https://lrclib.net/api/get?artist_name=${enc(song.artist)}" +
                        "&track_name=${enc(title)}&duration=$durSec"
                )
                if (body != null) {
                    try {
                        val o = JSONObject(body)
                        val s = if (o.isNull("syncedLyrics")) "" else o.optString("syncedLyrics", "")
                        if (s.isNotBlank()) synced = s
                    } catch (_: Exception) {
                    }
                }
            }

            // 2) Búsqueda amplia (con artista y solo con título) eligiendo la de duración más parecida.
            if (synced == null) {
                val queries = if (hasArtist) listOf("${song.artist} $title", title) else listOf(title)
                for (q in queries) {
                    val body = httpGet("https://lrclib.net/api/search?q=${enc(q)}") ?: continue
                    synced = bestSynced(body, song.durationMs)
                    if (synced != null) break
                }
            }

            val found = synced
            if (found != null) {
                cache.writeText(found)
                Lrc.parse(found)
            } else {
                emptyList()
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    private fun httpGet(url: String): String? {
        val conn = URL(url).openConnection() as HttpURLConnection
        return try {
            conn.connectTimeout = 8000
            conn.readTimeout = 8000
            conn.setRequestProperty("User-Agent", "BraasMusic/1.0")
            if (conn.responseCode != 200) null
            else conn.inputStream.bufferedReader().use { it.readText() }
        } catch (e: Exception) {
            null
        } finally {
            conn.disconnect()
        }
    }

    /** De una lista de resultados de LRCLIB, devuelve la letra sincronizada cuya duración más se parece. */
    private fun bestSynced(body: String, durationMs: Long): String? {
        return try {
            val arr = JSONArray(body)
            var best: String? = null
            var bestDiff = Long.MAX_VALUE
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                if (o.isNull("syncedLyrics")) continue
                val s = o.optString("syncedLyrics", "")
                if (s.isBlank()) continue
                val diff = if (durationMs == 0L) 0L
                else abs(o.optDouble("duration", 0.0) * 1000 - durationMs).toLong()
                if (diff < bestDiff) {
                    bestDiff = diff
                    best = s
                }
            }
            if (best != null && (durationMs == 0L || bestDiff <= 6000)) best else null
        } catch (e: Exception) {
            null
        }
    }
}
