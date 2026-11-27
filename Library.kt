package com.mimusica.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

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

    fun loadLyrics(ctx: Context, lrcUri: Uri?): List<LrcLine> {
        if (lrcUri == null) return emptyList()
        return try {
            val text = ctx.contentResolver.openInputStream(lrcUri)
                ?.use { it.readBytes().toString(Charsets.UTF_8) } ?: return emptyList()
            Lrc.parse(text)
        } catch (e: Exception) {
            emptyList()
        }
    }
}
