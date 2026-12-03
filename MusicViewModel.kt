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

    // ---- Modo online (Jamendo) ----
    /** true = pestaña Online, false = biblioteca local. */
    var online by mutableStateOf(false)
        private set
    var onlineSongs by mutableStateOf<List<Song>>(emptyList())
        private set
    var onlineLoading by mutableStateOf(false)
        private set
    var onlineError by mutableStateOf<String?>(null)
        private set
    var clientId by mutableStateOf(
        prefs.getString("jamendo_id", null)?.takeIf { it.isNotBlank() } ?: OnlineCatalog.DEFAULT_CLIENT_ID
    )
        private set
    /** Canciones (por uri) cuyo título y artista el usuario intercambió con el botón ⇄. */
    private val swaps: MutableSet<String> =
        HashSet(prefs.getStringSet("swaps", emptySet()) ?: emptySet())

    private fun fix(s: Song) =
        if (s.uri.toString() in swaps) s.copy(title = s.artist, artist = s.title) else s

    private var onlineQuery: String? = null
    private var searchJob: Job? = null

    /** Lista que se está reproduciendo ahora (local u online), para reconocer la canción actual. */
    private var queue: List<Song> = emptyList()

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
        val s = if (id == null) null
        else queue.firstOrNull { it.uri.toString() == id }
            ?: songs.firstOrNull { it.uri.toString() == id }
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
            if (song.isOnline) {
                // Canción de internet: la carátula viene por URL y no hay archivo local que leer.
                cover = song.coverUrl?.let { OnlineCatalog.fetchBitmap(it) }
                val res = withContext(Dispatchers.IO) { Library.loadLyrics(ctx, song) }
                lyrics = res.lines
                return@launch
            }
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
                .map { fix(it) }.sortedBy { it.title.lowercase() }
            loading = false
            syncCurrent()
        }
    }

    fun play(index: Int) = playList(songs, index)

    fun playOnline(index: Int) = playList(onlineSongs, index)

    fun showOnline(value: Boolean) {
        online = value
        if (value) ensureOnlineLoaded()
    }

    fun saveClientId(id: String) {
        clientId = id.trim()
        prefs.edit().putString("jamendo_id", clientId).apply()
        onlineQuery = null
        ensureOnlineLoaded()
    }

    /** Carga lo más popular la primera vez que se abre la pestaña Online. */
    fun ensureOnlineLoaded() {
        if (clientId.isBlank() || onlineQuery != null) return
        searchOnline("")
    }

    fun searchOnline(query: String) {
        if (clientId.isBlank()) return
        onlineQuery = query
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            onlineLoading = true
            onlineError = null
            OnlineCatalog.search(clientId, query)
                .onSuccess { onlineSongs = it }
                .onFailure { onlineError = it.message ?: "No se pudo buscar" }
            onlineLoading = false
        }
    }

    private fun playList(list: List<Song>, index: Int) {
        val c = controller ?: return
        if (index !in list.indices) return
        queue = list
        val items = list.map { s ->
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

    /** Intercambia título y artista de la canción actual (para archivos con las etiquetas al revés). */
    fun swapCurrent() {
        val cur = current ?: return
        val id = cur.uri.toString()
        if (!swaps.add(id)) swaps.remove(id)
        prefs.edit().putStringSet("swaps", HashSet(swaps)).apply()
        val swapped = cur.copy(title = cur.artist, artist = cur.title)
        songs = songs.map { if (it.uri == cur.uri) swapped else it }.sortedBy { it.title.lowercase() }
        queue = queue.map { if (it.uri == cur.uri) swapped else it }
        current = swapped
        loadExtras(swapped)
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
