package com.synex.music

import android.content.ComponentName
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {
    private var controllerFuture: ListenableFuture<MediaController>? = null

    private val audioPicker = registerForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        val prefs = getSharedPreferences("synex_music", MODE_PRIVATE)
        val stored = prefs.getString("library_uris", "").orEmpty()
            .split("\n").filter { it.isNotBlank() }.toMutableList()
        val newUris = uris.map { it.toString() }
        val merged = (stored + newUris).distinct()
        prefs.edit().putString("library_uris", merged.joinToString("\n")).apply()

        val controller = controllerFuture?.let { future ->
            if (future.isDone && !future.isCancelled) runCatching { future.get() }.getOrNull() else null
        }
        uris.forEach { uri ->
            runCatching {
                contentResolver.takePersistableUriPermission(
                    uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            val alreadyQueued = controller?.let { c ->
                (0 until c.mediaItemCount).any { c.getMediaItemAt(it).localConfiguration?.uri == uri }
            } ?: false
            if (!alreadyQueued) controller?.addMediaItem(mediaItemFor(uri))
        }
        val count = controller?.mediaItemCount ?: 0
        if (count > 0) {
            controller?.prepare()
            controller?.play()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val token = SessionToken(this, ComponentName(this, PlaybackService::class.java))
        controllerFuture = MediaController.Builder(this, token).buildAsync()
        setContent {
            SynexMusicScreen(
                controllerFuture = controllerFuture,
                onPickAudio = { audioPicker.launch(arrayOf("audio/*", "video/mp4", "video/*")) }
            )
        }
    }

    override fun onDestroy() {
        controllerFuture?.let { MediaController.releaseFuture(it) }
        controllerFuture = null
        super.onDestroy()
    }
}

private fun mediaItemFor(uri: Uri): MediaItem {
    val rawName = uri.lastPathSegment?.substringAfterLast('/')?.substringBeforeLast('.') ?: "Música"
    val title = rawName.substringAfterLast(':').replace('_', ' ').ifBlank { "Música" }
    return MediaItem.Builder()
        .setUri(uri)
        .setMediaMetadata(MediaMetadata.Builder().setTitle(title).build())
        .build()
}

@Composable
private fun SynexMusicScreen(
    controllerFuture: ListenableFuture<MediaController>?,
    onPickAudio: () -> Unit
) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("synex_music", android.content.Context.MODE_PRIVATE) }
    var controller by remember { mutableStateOf<MediaController?>(null) }
    var isPlaying by remember { mutableStateOf(false) }
    var currentTitle by remember { mutableStateOf("Escolha suas músicas") }
    var currentIndex by remember { mutableIntStateOf(-1) }
    var positionMs by remember { mutableStateOf(0f) }
    var durationMs by remember { mutableStateOf(0f) }
    var searchText by remember { mutableStateOf("") }
    var favoritesOnly by remember { mutableStateOf(false) }
    var shuffleEnabled by remember { mutableStateOf(false) }
    var repeatEnabled by remember { mutableStateOf(false) }
    var favoriteUris by remember { mutableStateOf(prefs.getStringSet("favorite_uris", emptySet()).orEmpty()) }
    val library = remember { mutableStateListOf<MediaItem>() }

    LaunchedEffect(controllerFuture) {
        controllerFuture?.let { future ->
            future.addListener({
                runCatching { future.get() }.onSuccess { mediaController ->
                    controller = mediaController
                    if (mediaController.mediaItemCount == 0) {
                        val storedUris = prefs.getString("library_uris", "").orEmpty()
                            .split("\n").filter { it.isNotBlank() }
                        val restored = storedUris.mapNotNull { raw ->
                            runCatching { Uri.parse(raw) }.getOrNull()?.let { uri ->
                                runCatching {
                                    context.contentResolver.openFileDescriptor(uri, "r")?.close()
                                    mediaItemFor(uri)
                                }.getOrNull()
                            }
                        }
                        if (restored.isNotEmpty()) {
                            mediaController.setMediaItems(restored)
                            mediaController.prepare()
                        }
                    }
                    library.clear()
                    for (i in 0 until mediaController.mediaItemCount) {
                        library.add(mediaController.getMediaItemAt(i))
                    }
                    isPlaying = mediaController.isPlaying
                    currentTitle = mediaController.currentMediaItem?.mediaMetadata?.title?.toString()
                        ?: "Escolha suas músicas"
                    currentIndex = mediaController.currentMediaItemIndex
                    shuffleEnabled = mediaController.shuffleModeEnabled
                    repeatEnabled = mediaController.repeatMode == Player.REPEAT_MODE_ALL
                    mediaController.addListener(object : Player.Listener {
                        override fun onIsPlayingChanged(playing: Boolean) { isPlaying = playing }
                        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                            currentTitle = mediaItem?.mediaMetadata?.title?.toString() ?: "SYNEX MUSIC"
                            currentIndex = mediaController.currentMediaItemIndex
                        }
                        override fun onTimelineChanged(timeline: androidx.media3.common.Timeline, reason: Int) {
                            library.clear()
                            for (i in 0 until mediaController.mediaItemCount) {
                                library.add(mediaController.getMediaItemAt(i))
                            }
                        }
                    })
                }
            }, { command -> android.os.Handler(android.os.Looper.getMainLooper()).post(command) })
        }
    }

    LaunchedEffect(controller) {
        while (true) {
            controller?.let {
                positionMs = it.currentPosition.coerceAtLeast(0L).toFloat()
                durationMs = it.duration.takeIf { d -> d > 0L }?.toFloat() ?: 0f
                isPlaying = it.isPlaying
                currentIndex = it.currentMediaItemIndex
                currentTitle = it.currentMediaItem?.mediaMetadata?.title?.toString() ?: "Escolha suas músicas"
            }
            delay(500)
        }
    }

    val visibleSongs = library.filter { item ->
        val title = item.mediaMetadata.title?.toString().orEmpty()
        val uri = item.localConfiguration?.uri?.toString().orEmpty()
        (title.contains(searchText, ignoreCase = true) || uri.contains(searchText, ignoreCase = true)) &&
            (!favoritesOnly || favoriteUris.contains(uri))
    }

    MaterialTheme {
        Surface(Modifier.fillMaxSize(), color = Color(0xFF090909)) {
            Column(Modifier.fillMaxSize().padding(horizontal = 18.dp, vertical = 16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("SYNEX", color = Color.White, fontSize = 25.sp, fontWeight = FontWeight.Black)
                    Text(" MUSIC", color = Color(0xFF1ED760), fontSize = 25.sp, fontWeight = FontWeight.Black)
                }
                Text("Sua música, do seu jeito.", color = Color(0xFFB3B3B3), fontSize = 13.sp)
                Spacer(Modifier.height(14.dp))
                Button(onClick = onPickAudio, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Default.Add, contentDescription = null)
                    Text("  Adicionar músicas e vídeos")
                }
                Spacer(Modifier.height(14.dp))
                Column(
                    Modifier.fillMaxWidth().background(Color(0xFF181818), RoundedCornerShape(20.dp)).padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text("TOCANDO AGORA", color = Color(0xFF1ED760), fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(6.dp))
                    Text("♫", color = Color(0xFF1ED760), fontSize = 42.sp)
                    Text(currentTitle, color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("TOCANDO DO SEU DISPOSITIVO", color = Color(0xFFB3B3B3), fontSize = 9.sp)
                    if (durationMs > 0f) {
                        Slider(
                            value = positionMs.coerceIn(0f, durationMs),
                            onValueChange = { positionMs = it },
                            onValueChangeFinished = { controller?.seekTo(positionMs.toLong()) },
                            valueRange = 0f..durationMs,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(formatTime(positionMs.toLong()), color = Color(0xFFB3B3B3), fontSize = 10.sp)
                            Text(formatTime(durationMs.toLong()), color = Color(0xFFB3B3B3), fontSize = 10.sp)
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                        IconButton(onClick = { controller?.shuffleModeEnabled = !shuffleEnabled; shuffleEnabled = !shuffleEnabled }) {
                            Icon(Icons.Default.Shuffle, contentDescription = "Aleatório",
                                tint = if (shuffleEnabled) Color(0xFF1ED760) else Color.White)
                        }
                        IconButton(onClick = { controller?.seekToPreviousMediaItem() }) {
                            Icon(Icons.Default.SkipPrevious, contentDescription = "Anterior", tint = Color.White)
                        }
                        IconButton(onClick = { controller?.let { if (it.isPlaying) it.pause() else it.play() } }) {
                            Icon(if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                contentDescription = "Reproduzir ou pausar", tint = Color(0xFF1ED760))
                        }
                        IconButton(onClick = { controller?.seekToNextMediaItem() }) {
                            Icon(Icons.Default.SkipNext, contentDescription = "Próxima", tint = Color.White)
                        }
                        IconButton(onClick = {
                            val next = if (repeatEnabled) Player.REPEAT_MODE_OFF else Player.REPEAT_MODE_ALL
                            controller?.repeatMode = next
                            repeatEnabled = !repeatEnabled
                        }) {
                            Icon(Icons.Default.Repeat, contentDescription = "Repetir",
                                tint = if (repeatEnabled) Color(0xFF1ED760) else Color.White)
                        }
                    }
                }
                Spacer(Modifier.height(14.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Sua biblioteca", color = Color.White, fontSize = 21.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.weight(1f))
                    Text("${library.size} faixas", color = Color(0xFFB3B3B3), fontSize = 11.sp)
                }
                OutlinedTextField(
                    value = searchText,
                    onValueChange = { searchText = it },
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    singleLine = true,
                    placeholder = { Text("Buscar música") },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) }
                )
                FilterChip(
                    selected = favoritesOnly,
                    onClick = { favoritesOnly = !favoritesOnly },
                    label = { Text(if (favoritesOnly) "Mostrando favoritas" else "Ver favoritas") },
                    leadingIcon = { Icon(Icons.Default.Favorite, contentDescription = null) }
                )
                if (visibleSongs.isEmpty()) {
                    Text(
                        if (library.isEmpty()) "Adicione arquivos de áudio ou vídeos MP4 com faixa de áudio para começar." else "Nenhuma música encontrada.",
                        color = Color(0xFFB3B3B3), modifier = Modifier.padding(top = 12.dp)
                    )
                } else {
                    LazyColumn(Modifier.weight(1f)) {
                        itemsIndexed(visibleSongs) { _, item ->
                            val index = library.indexOf(item)
                            val uri = item.localConfiguration?.uri?.toString().orEmpty()
                            val isFavorite = favoriteUris.contains(uri)
                            Row(
                                Modifier.fillMaxWidth().clickable {
                                    if (index >= 0) {
                                        controller?.seekToDefaultPosition(index)
                                        controller?.play()
                                    }
                                }.padding(vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("♫", color = Color(0xFF1ED760), fontSize = 21.sp)
                                Column(Modifier.weight(1f).padding(start = 10.dp)) {
                                    Text(item.mediaMetadata.title?.toString() ?: "Faixa ${index + 1}",
                                        color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(if (index == currentIndex) "Tocando agora" else "Arquivo no dispositivo",
                                        color = Color(0xFFB3B3B3), fontSize = 10.sp)
                                }
                                IconButton(onClick = {
                                    val updated = favoriteUris.toMutableSet()
                                    if (isFavorite) updated.remove(uri) else updated.add(uri)
                                    favoriteUris = updated
                                    prefs.edit().putStringSet("favorite_uris", updated).apply()
                                }) {
                                    Icon(if (isFavorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                                        contentDescription = "Favoritar", tint = Color(0xFF1ED760))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun formatTime(milliseconds: Long): String {
    val totalSeconds = (milliseconds / 1000L).coerceAtLeast(0L)
    val minutes = totalSeconds / 60L
    val seconds = totalSeconds % 60L
    return "%d:%02d".format(minutes, seconds)
}
