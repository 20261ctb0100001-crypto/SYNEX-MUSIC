package com.synex.music

import android.content.ComponentName
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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

class MainActivity : ComponentActivity() {
    private var controllerFuture: ListenableFuture<MediaController>? = null

    private val audioPicker = registerForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        val controller = controllerFuture?.let { future ->
            if (future.isDone && !future.isCancelled) runCatching { future.get() }.getOrNull() else null
        }
        uris.forEach { uri ->
            runCatching {
                contentResolver.takePersistableUriPermission(
                    uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            val title = uri.lastPathSegment?.substringAfterLast('/')?.substringBeforeLast('.') ?: "Música"
            controller?.addMediaItem(
                MediaItem.Builder().setUri(uri)
                    .setMediaMetadata(MediaMetadata.Builder().setTitle(title).build())
                    .build()
            )
        }
        val count = controller?.mediaItemCount ?: 0
        if (count > 0) {
            controller?.prepare()
            if (controller?.isPlaying == false) controller?.play()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val token = SessionToken(this, ComponentName(this, PlaybackService::class.java))
        controllerFuture = MediaController.Builder(this, token).buildAsync()
        setContent {
            SynexMusicScreen(
                controllerFuture = controllerFuture,
                onPickAudio = { audioPicker.launch(arrayOf("audio/*")) }
            )
        }
    }

    override fun onDestroy() {
        controllerFuture?.let { MediaController.releaseFuture(it) }
        controllerFuture = null
        super.onDestroy()
    }
}

@Composable
private fun SynexMusicScreen(
    controllerFuture: ListenableFuture<MediaController>?,
    onPickAudio: () -> Unit
) {
    var controller by remember { mutableStateOf<MediaController?>(null) }
    var isPlaying by remember { mutableStateOf(false) }
    var currentTitle by remember { mutableStateOf("Escolha suas músicas") }
    var currentIndex by remember { mutableIntStateOf(-1) }
    val library = remember { mutableStateListOf<MediaItem>() }

    LaunchedEffect(controllerFuture) {
        controllerFuture?.let { future ->
            future.addListener({
                runCatching { future.get() }.onSuccess { mediaController ->
                    controller = mediaController
                    library.clear()
                    for (i in 0 until mediaController.mediaItemCount) {
                        library.add(mediaController.getMediaItemAt(i))
                    }
                    isPlaying = mediaController.isPlaying
                    currentTitle = mediaController.currentMediaItem?.mediaMetadata?.title?.toString()
                        ?: "Escolha suas músicas"
                    currentIndex = mediaController.currentMediaItemIndex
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
            }, { it.run() })
        }
    }

    DisposableEffect(Unit) {
        onDispose { }
    }

    MaterialTheme {
        Surface(Modifier.fillMaxSize(), color = Color(0xFF090812)) {
            Column(Modifier.fillMaxSize().padding(20.dp)) {
                Text("SYNEX", color = Color(0xFFB58CFF), fontSize = 15.sp, fontWeight = FontWeight.Bold)
                Text("MUSIC", color = Color.White, fontSize = 34.sp, fontWeight = FontWeight.Black)
                Text("Sua música. Do seu jeito.", color = Color(0xFFB7B2C7), fontSize = 14.sp)
                Spacer(Modifier.height(22.dp))
                Button(onClick = onPickAudio, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Default.Add, contentDescription = null)
                    Text("  Importar músicas do celular")
                }
                Spacer(Modifier.height(22.dp))
                Text("TOCANDO AGORA", color = Color(0xFF9C82D7), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(8.dp))
                Column(
                    Modifier.fillMaxWidth().background(Color(0xFF191526), RoundedCornerShape(20.dp)).padding(18.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text("♫", color = Color(0xFFB58CFF), fontSize = 54.sp)
                    Text(currentTitle, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("SYNEX MUSIC PLAYER", color = Color(0xFFAAA2BA), fontSize = 10.sp)
                    Spacer(Modifier.height(12.dp))
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                        IconButton(onClick = { controller?.seekToPreviousMediaItem() }) {
                            Icon(Icons.Default.SkipPrevious, contentDescription = "Anterior", tint = Color.White)
                        }
                        IconButton(onClick = {
                            controller?.let { if (it.isPlaying) it.pause() else it.play() }
                        }) {
                            Icon(if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                contentDescription = "Reproduzir ou pausar", tint = Color(0xFFB58CFF))
                        }
                        IconButton(onClick = { controller?.seekToNextMediaItem() }) {
                            Icon(Icons.Default.SkipNext, contentDescription = "Próxima", tint = Color.White)
                        }
                    }
                }
                Spacer(Modifier.height(20.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Biblioteca", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.weight(1f))
                    Text("${library.size} faixas", color = Color(0xFFAAA2BA), fontSize = 12.sp)
                }
                Spacer(Modifier.height(8.dp))
                if (library.isEmpty()) {
                    Text("Suas músicas importadas aparecerão aqui.", color = Color(0xFFAAA2BA),
                        modifier = Modifier.padding(top = 12.dp))
                } else {
                    LazyColumn {
                        items(library) { item ->
                            val index = library.indexOf(item)
                            Row(
                                Modifier.fillMaxWidth().clickable {
                                    controller?.seekToDefaultPosition(index)
                                    controller?.play()
                                }.padding(vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("♫", color = Color(0xFFB58CFF), fontSize = 22.sp)
                                Column(Modifier.weight(1f).padding(start = 12.dp)) {
                                    Text(item.mediaMetadata.title?.toString() ?: "Faixa ${index + 1}",
                                        color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text("Áudio local", color = Color(0xFFAAA2BA), fontSize = 11.sp)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
