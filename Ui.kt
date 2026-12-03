package com.mimusica.app

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.FilterQuality
import android.graphics.BitmapFactory
import android.content.ActivityNotFoundException
import android.widget.Toast
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import android.graphics.Bitmap

private val Accent = Color(0xFFFA2D48)

@Composable
fun MiMusicaTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Accent,
            background = Color.Black,
            surface = Color(0xFF111111)
        ),
        content = content
    )
}

private fun fmt(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return "%d:%02d".format(s / 60, s % 60)
}

@Composable
fun App(vm: MusicViewModel = viewModel()) {
    var showPlayer by remember { mutableStateOf(false) }
    val ctx = LocalContext.current
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) vm.setFolder(uri)
    }
    // Algunos emuladores no traen el selector de carpetas del sistema: evitamos que la app se cierre.
    val pickFolder: () -> Unit = {
        try {
            picker.launch(null)
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(ctx, "Este dispositivo no tiene selector de carpetas", Toast.LENGTH_LONG).show()
        }
    }
    BackHandler(enabled = showPlayer) { showPlayer = false }

    Box(Modifier.fillMaxSize()) {
        LibraryScreen(vm, onPick = pickFolder, onOpenPlayer = { showPlayer = true })
        AnimatedVisibility(
            visible = showPlayer && vm.current != null,
            enter = slideInVertically { it },
            exit = slideOutVertically { it }
        ) {
            PlayerScreen(vm, onClose = { showPlayer = false })
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(vm: MusicViewModel, onPick: () -> Unit, onOpenPlayer: () -> Unit) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Biblioteca", fontWeight = FontWeight.Bold) },
                actions = {
                    if (!vm.online) {
                        if (vm.songs.isNotEmpty()) {
                            TextButton(onClick = { vm.refresh() }) { Text("Actualizar") }
                        }
                        TextButton(onClick = onPick) { Text("Carpeta") }
                    }
                }
            )
        },
        bottomBar = {
            if (vm.current != null) MiniPlayer(vm, onOpenPlayer)
        }
    ) { outerPad ->
        Column(Modifier.fillMaxSize().padding(outerPad)) {
        ModeTabs(vm)
        val pad = PaddingValues(0.dp)
        if (vm.online) {
            OnlineScreen(vm)
        } else when {
            vm.loading -> Column(
                Modifier.fillMaxSize().padding(pad),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                CircularProgressIndicator(color = Accent)
                Spacer(Modifier.size(16.dp))
                Text("Leyendo biblioteca… ${vm.scanned} canciones", color = Color.Gray)
            }

            vm.songs.isEmpty() -> Column(
                Modifier.fillMaxSize().padding(pad).padding(32.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    "Elige la carpeta donde tienes tu música",
                    textAlign = TextAlign.Center,
                    fontSize = 18.sp
                )
                Spacer(Modifier.size(16.dp))
                Button(onClick = onPick) { Text("Elegir carpeta de música") }
            }

            else -> LazyColumn(contentPadding = pad) {
                itemsIndexed(vm.songs, key = { _, s -> s.uri.toString() }) { i, s ->
                    SongRow(s, selected = s == vm.current) { vm.play(i) }
                }
            }
        }
        }
    }
}

@Composable
fun ModeTabs(vm: MusicViewModel) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
        listOf(false to "Local", true to "Online").forEach { (isOnline, label) ->
            val selected = vm.online == isOnline
            TextButton(onClick = { vm.showOnline(isOnline) }) {
                Text(
                    label,
                    color = if (selected) Accent else Color.Gray,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
                )
            }
        }
    }
}

@Composable
fun OnlineScreen(vm: MusicViewModel) {
    var query by remember { mutableStateOf("") }
    var idInput by remember { mutableStateOf("") }

    if (vm.clientId.isBlank()) {
        Column(
            Modifier.fillMaxSize().padding(32.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                "Para escuchar música online necesitas una clave gratuita de Jamendo.\n\n" +
                    "1. Entra a developer.jamendo.com y crea una cuenta\n" +
                    "2. Crea una aplicación\n" +
                    "3. Pega aquí su client_id",
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.size(16.dp))
            OutlinedTextField(
                value = idInput,
                onValueChange = { idInput = it },
                label = { Text("client_id") },
                singleLine = true
            )
            Spacer(Modifier.size(12.dp))
            Button(onClick = { vm.saveClientId(idInput) }, enabled = idInput.isNotBlank()) {
                Text("Guardar")
            }
        }
    } else {
        Column(Modifier.fillMaxSize()) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("Buscar canciones o artistas") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { vm.searchOnline(query) }),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)
            )
            Box(Modifier.weight(1f).fillMaxWidth()) {
                when {
                    vm.onlineLoading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = Accent)
                    }

                    vm.onlineError != null -> Column(
                        Modifier.fillMaxSize().padding(32.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text("No se pudo cargar: ${vm.onlineError}", textAlign = TextAlign.Center, color = Color.Gray)
                        Spacer(Modifier.size(12.dp))
                        Button(onClick = { vm.searchOnline(query) }) { Text("Reintentar") }
                        TextButton(onClick = { vm.saveClientId("") }) { Text("Cambiar client_id") }
                    }

                    vm.onlineSongs.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text("Sin resultados", color = Color.Gray)
                    }

                    else -> LazyColumn {
                        itemsIndexed(vm.onlineSongs, key = { _, s -> s.uri.toString() }) { i, s ->
                            SongRow(s, selected = s == vm.current) { vm.playOnline(i) }
                        }
                    }
                }
            }
            Text(
                "Música: Jamendo (licencias Creative Commons)",
                color = Color.Gray,
                fontSize = 11.sp,
                modifier = Modifier.fillMaxWidth().padding(8.dp),
                textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
fun SongRow(song: Song, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier.size(48.dp).clip(RoundedCornerShape(6.dp)).background(Color(0xFF262626)),
            contentAlignment = Alignment.Center
        ) {
            Text(if (selected) "▶" else "♪", color = if (selected) Accent else Color.Gray)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                song.title,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = if (selected) Accent else Color.White,
                fontWeight = FontWeight.Medium
            )
            Text(
                "${song.artist} · ${song.album}",
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = Color.Gray,
                fontSize = 13.sp
            )
        }
    }
}

@Composable
fun MiniPlayer(vm: MusicViewModel, onOpen: () -> Unit) {
    val s = vm.current ?: return
    Surface(color = Color(0xFF1C1C1E), modifier = Modifier.fillMaxWidth()) {
        Row(
            Modifier.clickable(onClick = onOpen).navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(s.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                Text(vm.artist ?: s.artist, maxLines = 1, overflow = TextOverflow.Ellipsis, color = Color.Gray, fontSize = 13.sp)
            }
            GlyphButton(if (vm.isPlaying) Glyph.Pause else Glyph.Play, 22.dp) { vm.togglePlay() }
            GlyphButton(Glyph.Next, 22.dp) { vm.next() }
        }
    }
}

enum class Glyph { Play, Pause, Next, Prev }

@Composable
fun GlyphButton(glyph: Glyph, iconSize: Dp, tint: Color = Color.White, onClick: () -> Unit) {
    Box(
        Modifier.size(iconSize + 24.dp).clip(CircleShape).clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Canvas(Modifier.size(iconSize)) {
            val w = size.width
            val h = size.height
            when (glyph) {
                Glyph.Play -> drawPath(Path().apply {
                    moveTo(w * 0.15f, 0f); lineTo(w, h / 2); lineTo(w * 0.15f, h); close()
                }, tint)

                Glyph.Pause -> {
                    drawRect(tint, Offset(w * 0.12f, 0f), Size(w * 0.27f, h))
                    drawRect(tint, Offset(w * 0.61f, 0f), Size(w * 0.27f, h))
                }

                Glyph.Next -> {
                    drawPath(Path().apply {
                        moveTo(0f, 0f); lineTo(w * 0.8f, h / 2); lineTo(0f, h); close()
                    }, tint)
                    drawRect(tint, Offset(w * 0.86f, 0f), Size(w * 0.14f, h))
                }

                Glyph.Prev -> {
                    drawPath(Path().apply {
                        moveTo(w, 0f); lineTo(w * 0.2f, h / 2); lineTo(w, h); close()
                    }, tint)
                    drawRect(tint, Offset(0f, 0f), Size(w * 0.14f, h))
                }
            }
        }
    }
}

/**
 * Tipografía de la letra: SF Pro Display Bold si el archivo está en res/font/sf_pro_display_bold.(ttf|otf).
 * Si no está, usa la fuente del sistema para que la app compile y funcione igual.
 */
@Composable
fun rememberLyricFont(): FontFamily {
    val ctx = LocalContext.current
    return remember {
        val id = ctx.resources.getIdentifier("sf_pro_display_bold", "font", ctx.packageName)
        if (id != 0) FontFamily(Font(id, FontWeight.Bold)) else FontFamily.Default
    }
}

/**
 * Fondo estilo Apple Music: la portada (o, si la canción no tiene, la imagen del ícono de la app),
 * muy borrosa, con colores que se mueven despacio.
 */
@Composable
fun AnimatedBackdrop(cover: Bitmap?) {
    val ctx = LocalContext.current
    val icon = remember {
        try {
            val o = BitmapFactory.Options().apply { inScaled = false }
            BitmapFactory.decodeResource(ctx.resources, R.drawable.ic_launcher, o)
        } catch (e: Exception) {
            null
        }
    }
    val source = cover ?: icon
    val bg = remember(source) {
        source?.let { Bitmap.createScaledBitmap(it, 24, 24, true).asImageBitmap() }
    }
    val t = rememberInfiniteTransition(label = "bg")
    val rot1 by t.animateFloat(0f, 360f, infiniteRepeatable(tween(70_000, easing = LinearEasing)), label = "r1")
    val rot2 by t.animateFloat(360f, 0f, infiniteRepeatable(tween(90_000, easing = LinearEasing)), label = "r2")

    Box(Modifier.fillMaxSize().clipToBounds()) {
        if (bg != null) {
            Image(
                bg, null,
                Modifier.fillMaxSize().graphicsLayer { scaleX = 2.2f; scaleY = 2.2f; rotationZ = rot1 },
                contentScale = ContentScale.Crop,
                filterQuality = FilterQuality.High
            )
            Image(
                bg, null,
                Modifier.fillMaxSize().graphicsLayer {
                    scaleX = 1.8f; scaleY = 1.8f; rotationZ = rot2; alpha = 0.6f
                },
                contentScale = ContentScale.Crop,
                filterQuality = FilterQuality.High
            )
        } else {
            Box(
                Modifier.fillMaxSize()
                    .background(Brush.verticalGradient(listOf(Color(0xFF3A0A14), Color.Black)))
            )
        }
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.35f)))
    }
}

@Composable
fun PlayerScreen(vm: MusicViewModel, onClose: () -> Unit) {
    val song = vm.current ?: return
    var showLyrics by remember { mutableStateOf(false) }
    var dragging by remember { mutableStateOf(false) }
    var dragValue by remember { mutableFloatStateOf(0f) }
    val dur = vm.durationMs.coerceAtLeast(1L)
    val white = Color.White
    val font = rememberLyricFont()

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AnimatedBackdrop(vm.cover)
        Column(
            Modifier.fillMaxSize().systemBarsPadding().padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            TextButton(onClick = onClose) { Text("⌄", color = white, fontSize = 28.sp) }

            if (showLyrics && vm.lyrics.isNotEmpty()) {
                LyricsView(vm, Modifier.weight(1f).fillMaxWidth())
            } else {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    val scale by animateFloatAsState(if (vm.isPlaying) 1f else 0.85f, label = "art")
                    Box(
                        Modifier.fillMaxWidth(0.92f).aspectRatio(1f)
                            .graphicsLayer { scaleX = scale; scaleY = scale }
                            .shadow(24.dp, RoundedCornerShape(14.dp))
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color(0xFF2A2A2A)),
                        contentAlignment = Alignment.Center
                    ) {
                        val c = vm.cover
                        if (c != null) {
                            Image(c.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                        } else {
                            Text("♪", color = Color.Gray, fontSize = 64.sp)
                        }
                    }
                }
            }

            Row(Modifier.fillMaxWidth().padding(top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(song.title, color = white, fontSize = 22.sp, fontWeight = FontWeight.Bold,
                        fontFamily = font, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(vm.artist ?: song.artist, color = white.copy(alpha = 0.7f), fontSize = 18.sp,
                        fontFamily = font, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (!song.isOnline) {
                    // Para archivos con título y artista al revés.
                    TextButton(onClick = { vm.swapCurrent() }) { Text("⇄", color = white, fontSize = 24.sp) }
                }
            }

            Slider(
                value = (if (dragging) dragValue else vm.positionMs.toFloat()).coerceIn(0f, dur.toFloat()),
                onValueChange = { dragging = true; dragValue = it },
                onValueChangeFinished = { vm.seekTo(dragValue.toLong()); dragging = false },
                valueRange = 0f..dur.toFloat(),
                colors = SliderDefaults.colors(
                    thumbColor = white,
                    activeTrackColor = white,
                    inactiveTrackColor = white.copy(alpha = 0.3f)
                )
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(fmt(if (dragging) dragValue.toLong() else vm.positionMs), color = white.copy(alpha = 0.7f), fontSize = 12.sp)
                Text(fmt(vm.durationMs), color = white.copy(alpha = 0.7f), fontSize = 12.sp)
            }

            Row(
                Modifier.fillMaxWidth().padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                GlyphButton(Glyph.Prev, 30.dp) { vm.previous() }
                GlyphButton(if (vm.isPlaying) Glyph.Pause else Glyph.Play, 44.dp) { vm.togglePlay() }
                GlyphButton(Glyph.Next, 30.dp) { vm.next() }
            }

            if (vm.lyrics.isNotEmpty()) {
                TextButton(onClick = { showLyrics = !showLyrics }) {
                    Text(if (showLyrics) "Carátula" else "Letra", color = white)
                }
            } else {
                Text("Sin letra disponible",
                    color = white.copy(alpha = 0.5f), fontSize = 12.sp,
                    modifier = Modifier.padding(vertical = 12.dp))
            }
        }
    }
}

@Composable
fun LyricsView(vm: MusicViewModel, modifier: Modifier) {
    val lines = vm.lyrics
    val current = lines.indexOfLast { it.timeMs <= vm.positionMs + 250 }
    val state = rememberLazyListState()
    val font = rememberLyricFont()

    LaunchedEffect(current) {
        if (current >= 0) state.animateScrollToItem(current, scrollOffset = -200)
    }

    LazyColumn(state = state, modifier = modifier, contentPadding = PaddingValues(vertical = 120.dp)) {
        itemsIndexed(lines) { i, l ->
            val alpha by animateFloatAsState(if (i == current) 1f else 0.4f, label = "lyric")
            Text(
                l.text.ifBlank { "♪" },
                color = Color.White.copy(alpha = alpha),
                fontSize = 28.sp,
                lineHeight = 34.sp,
                fontFamily = font,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.fillMaxWidth()
                    .clickable { vm.seekTo(l.timeMs) }
                    .padding(vertical = 10.dp)
            )
        }
    }
}
