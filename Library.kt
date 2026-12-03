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
        // Si no hay etiquetas, intenta sacar "Artista - Título" del nombre del archivo.
        val (nameArtist, nameTitle) = splitName(fallbackTitle)
        return try {
            r.setDataSource(ctx, uri)
            fun tag(key: Int) = r.extractMetadata(key)?.takeIf { it.isNotBlank() }
            Song(
                uri = uri,
                title = tag(MediaMetadataRetriever.METADATA_KEY_TITLE) ?: nameTitle,
                artist = tag(MediaMetadataRetriever.METADATA_KEY_ARTIST) ?: nameArtist ?: "Artista desconocido",
                album = tag(MediaMetadataRetriever.METADATA_KEY_ALBUM) ?: "Álbum desconocido",
                durationMs = tag(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L,
                lrcUri = lrc
            )
        } catch (e: Exception) {
            Song(uri, nameTitle, nameArtist ?: "Artista desconocido", "Álbum desconocido", 0L, lrc)
        } finally {
            r.release()
        }
    }

    private fun splitName(name: String): Pair<String?, String> {
        val i = name.indexOf(" - ")
        return if (i > 0 && i < name.length - 3) {
            name.substring(0, i).trim() to name.substring(i + 3).trim()
        } else {
            null to name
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

    /** Quita "(Official Video)", "[HD]", números de pista al inicio, etc. para buscar mejor en internet. */
    private fun cleanTitle(raw: String): String =
        raw.replace(Regex("""\(.*?\)|\[.*?]"""), "")
            .replace(Regex("""^\d{1,3}\s*[-._)]\s*"""), "")
            .trim().ifBlank { raw }

    /**
     * Carátula en internet (iTunes Search, gratis y sin clave) para canciones sin imagen incrustada.
     * Se guarda en caché local. Elige el resultado cuya duración más se parezca a la de la canción.
     */
    fun fetchOnlineCover(ctx: Context, song: Song, artist: String?): Bitmap? {
        val dir = File(ctx.filesDir, "covers").apply { mkdirs() }
        val file = File(dir, "${song.uri.toString().hashCode()}.jpg")
        if (file.exists()) return BitmapFactory.decodeFile(file.path)
        return try {
            val title = cleanTitle(song.title)
            val knownArtist = artist ?: song.artist.takeUnless { it.startsWith("Artista") }
            val term = if (knownArtist != null) "$knownArtist $title" else title
            val body = httpGet(
                "https://itunes.apple.com/search?term=${enc(term)}&media=music&entity=song&limit=8"
            ) ?: return null
            val arr = JSONObject(body).optJSONArray("results") ?: return null

            var best: JSONObject? = null
            var bestDiff = Long.MAX_VALUE
            var bestArtistMatch = false
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                if (o.optString("artworkUrl100", "").isBlank()) continue
                val artistMatch = knownArtist != null &&
                    o.optString("artistName", "").contains(knownArtist, ignoreCase = true)
                val diff = if (song.durationMs == 0L) 0L
                else abs(o.optLong("trackTimeMillis", 0L) - song.durationMs)
                if (song.durationMs != 0L && diff > 6000) continue
                val better = (artistMatch && !bestArtistMatch) ||
                    (artistMatch == bestArtistMatch && diff < bestDiff)
                if (best == null || better) {
                    best = o
                    bestDiff = diff
                    bestArtistMatch = artistMatch
                }
            }
            val url = best?.optString("artworkUrl100", "")
                ?.replace("100x100bb", "600x600bb") ?: return null
            val bytes = httpGetBytes(url) ?: return null
            file.writeBytes(bytes)
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        } catch (e: Exception) {
            null
        }
    }

    /** 1) .lrc junto a la canción, 2) caché local, 3) búsqueda en LRCLIB (gratis) y se guarda en caché. */
    fun loadLyrics(ctx: Context, song: Song): LyricsResult {
        val local = loadLocalLrc(ctx, song.lrcUri)
        if (local.isNotEmpty()) return LyricsResult(local)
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

    private fun fetchOnline(ctx: Context, song: Song): LyricsResult {
        val dir = File(ctx.filesDir, "lyrics").apply { mkdirs() }
        val key = song.uri.toString().hashCode()
        val cache = File(dir, "$key.lrc")
        val artistFile = File(dir, "$key.artist")
        val hasArtist = !song.artist.startsWith("Artista")
        // Con caché solo se salta la búsqueda si ya sabemos el artista (o la canción ya lo trae).
        if (cache.exists() && (hasArtist || artistFile.exists())) {
            val a = if (artistFile.exists()) artistFile.readText().trim().ifBlank { null } else null
            return LyricsResult(Lrc.parse(cache.readText()), if (hasArtist) null else a)
        }
        return try {
            val title = cleanTitle(song.title)
            val durSec = song.durationMs / 1000
            var synced: String? = null
            var foundArtist: String? = null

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
                    val m = bestMatch(body, song.durationMs)
                    if (m != null) {
                        synced = m.synced
                        foundArtist = m.artist
                        break
                    }
                }
            }

            val found = synced
            if (found != null) {
                cache.writeText(found)
                val artistOut = if (hasArtist) null else foundArtist?.trim()?.ifBlank { null }
                if (artistOut != null) artistFile.writeText(artistOut)
                LyricsResult(Lrc.parse(found), artistOut)
            } else {
                LyricsResult(emptyList())
            }
        } catch (e: Exception) {
            LyricsResult(emptyList())
        }
    }

    private class Match(val synced: String, val artist: String?)

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    private fun httpGetBytes(url: String): ByteArray? {
        val conn = URL(url).openConnection() as HttpURLConnection
        return try {
            conn.connectTimeout = 8000
            conn.readTimeout = 8000
            conn.setRequestProperty("User-Agent", "BraasMusic/1.0")
            if (conn.responseCode != 200) null else conn.inputStream.use { it.readBytes() }
        } catch (e: Exception) {
            null
        } finally {
            conn.disconnect()
        }
    }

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
    private fun bestMatch(body: String, durationMs: Long): Match? {
        return try {
            val arr = JSONArray(body)
            var best: Match? = null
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
                    val artist = if (o.isNull("artistName")) null else o.optString("artistName", "")
                    best = Match(s, artist)
                }
            }
            if (best != null && (durationMs == 0L || bestDiff <= 6000)) best else null
        } catch (e: Exception) {
            null
        }
    }
}
