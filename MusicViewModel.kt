package com.mimusica.app

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MusicViewModel(app: Application) : AndroidViewModel(app) {
    private val ctx: Context = app.applicationContext
    private val prefs = ctx.getSharedPreferences("mimusica", Context.MODE_PRIVATE)

    var songs by mutableStateOf<List<Song>>(emptyList())
        private set
    var loading by mutableStateOf(false)
        private set
    var scanned by mutableIntStateOf(0)
        private set
    var current by mutableStateOf<Song?>(null)
        private set
    var isPlaying by mutableStateOf(false)
        private set
    var positionMs by mutableLongStateOf(0L)
        private set
    var durationMs by mutableLongStateOf(0L)
        private set
    var cover by mutableStateOf<Bitmap?>(null)
        private set
    var lyrics by mutableStateOf<List<LrcLine>>(emptyList())
        private set
    /** Artista deducido de la búsqueda de letra cuando la canción no trae etiqueta de artista. */
    var artist by mutableStateOf<String?>(null)
        private set

    private var controller: MediaController? = null
    private var extrasJob: Job? = null

    init {
        viewModelScope.launch { connect() }
        viewModelScope.launch {
            while (true) {
                tick()
                delay(250)
            }
        }
        prefs.getString("tree", null)?.let { rescan(Uri.parse(it)) }
    }

    private suspend fun connect() {
        val token = SessionToken(ctx, ComponentName(ctx, PlaybackService::class.java))
        val c = MediaController.Builder(ctx, token).buildAsync().await()
        controller = c
        c.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                this@MusicViewModel.isPlaying = isPlaying
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                syncCurrent()
            }
        })
        isPlaying = c.isPlaying
        syncCurrent()
    }

    private fun tick() {
        val c = controller ?: return
        positionMs = c.currentPosition
        durationMs = if (c.duration == C.TIME_UNSET) 0L else c.duration
    }

    private fun syncCurrent() {
        val id = controller?.currentMediaItem?.mediaId
        val s = if (id == null) null else songs.firstOrNull { it.uri.toString() == id }
        if (s != current) {
            current = s
            loadExtras(s)
        }
    }

    private fun loadExtras(song: Song?) {
        extrasJob?.cancel()
        if (song == null) {
            cover = null
            lyrics = emptyList()
            artist = null
            return
        }
        extrasJob = viewModelScope.launch {
            // La carátula se muestra apenas está lista; la letra puede tardar (búsqueda en internet).
            cover = null
            lyrics = emptyList()
            artist = null
            cover = withContext(Dispatchers.IO) { Library.loadCover(ctx, song.uri) }
            val res = withContext(Dispatchers.IO) { Library.loadLyrics(ctx, song) }
            lyrics = res.lines
            artist = res.artist
            // Sin carátula incrustada: búscala en internet (usa el artista deducido si hace falta).
            if (cover == null) {
                cover = withContext(Dispatchers.IO) { Library.fetchOnlineCover(ctx, song, res.artist) }
            }
        }
    }

    fun setFolder(uri: Uri) {
        try {
            ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (_: SecurityException) {
        }
        prefs.edit().putString("tree", uri.toString()).apply()
        rescan(uri)
    }

    fun refresh() {
        prefs.getString("tree", null)?.let { rescan(Uri.parse(it)) }
    }

    private fun rescan(tree: Uri) {
        viewModelScope.launch {
            loading = true
            scanned = 0
            songs = Library.scan(ctx, tree) { scanned = it }
            loading = false
            syncCurrent()
        }
    }

    fun play(index: Int) {
        val c = controller ?: return
        val items = songs.map { s ->
            MediaItem.Builder()
                .setMediaId(s.uri.toString())
                .setUri(s.uri)
                .setMediaMetadata(
                    MediaMetadata.Builder()
                        .setTitle(s.title)
                        .setArtist(s.artist)
                        .setAlbumTitle(s.album)
                        .build()
                )
                .build()
        }
        c.setMediaItems(items, index, 0L)
        c.prepare()
        c.play()
        syncCurrent()
    }

    fun togglePlay() {
        controller?.let { if (it.isPlaying) it.pause() else it.play() }
    }

    fun next() {
        controller?.seekToNextMediaItem()
    }

    fun previous() {
        controller?.let { if (it.currentPosition > 3000) it.seekTo(0) else it.seekToPreviousMediaItem() }
    }

    fun seekTo(ms: Long) {
        controller?.seekTo(ms)
        positionMs = ms
    }

    override fun onCleared() {
        controller?.release()
        super.onCleared()
    }
}
