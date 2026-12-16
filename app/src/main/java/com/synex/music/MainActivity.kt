package com.synex.music

import android.content.ComponentName
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import android.widget.Toast
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.documentfile.provider.DocumentFile
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.lifecycle.lifecycleScope

private val bg = Color(0xFF171717)
private val purple = Color(0xFFE0E0E0)
private val muted = Color(0xFF969696)
private val panel = Color(0xFF242424)
private val elevated = Color(0xFF303030)

class MainActivity : ComponentActivity() {
    private var future: ListenableFuture<MediaController>? = null

    private val picker = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        addUrisToLibrary(uris)
    }

    private val folderPicker = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { treeUri ->
        if (treeUri != null) {
            runCatching {
                contentResolver.takePersistableUriPermission(treeUri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val files = DocumentFile.fromTreeUri(this, treeUri)?.let { collectAudioFiles(it) }.orEmpty()
            addUrisToLibrary(files)
        }
    }

    private fun collectAudioFiles(folder: DocumentFile): List<Uri> {
        val found = mutableListOf<Uri>()
        folder.listFiles().forEach { file ->
            if (file.isDirectory) {
                found.addAll(collectAudioFiles(file))
            } else if (file.isFile && (file.type?.startsWith("audio/") == true || file.type?.startsWith("video/") == true)) {
                found.add(file.uri)
            }
        }
        return found
    }

    /**
     * Copia o arquivo importado para uma pasta pública do aparelho.
     * Assim, a música deixa de depender da pasta privada do aplicativo de origem.
     */
    private fun copyIntoSynexMusic(sourceUri: Uri): Uri? {
        val mimeFromSource = contentResolver.getType(sourceUri)
        val sourceName = queryDisplayName(sourceUri)
        val extension = sourceName.substringAfterLast('.', "").lowercase()
        val guessedMime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension)
        val mime = listOfNotNull(mimeFromSource, guessedMime)
            .firstOrNull { it.startsWith("audio/") || it.startsWith("video/") }
            ?: return null

        val isVideo = mime.startsWith("video/")
        val collection = if (isVideo) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
                MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            else MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        } else {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
                MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            else MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        }

        val fallbackName = "synex_" + System.currentTimeMillis() + (if (isVideo) ".mp4" else ".mp3")
        val safeName = sourceName.ifBlank { fallbackName }.replace(Regex("""[\\/:*?"<>|]"""), "_")
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, safeName)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(
                    MediaStore.MediaColumns.RELATIVE_PATH,
                    if (isVideo) "Movies/PLAY-MUSIC" else "Music/PLAY-MUSIC"
                )
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
        }

        val destinationUri = contentResolver.insert(collection, values) ?: return null
        try {
            val input = contentResolver.openInputStream(sourceUri)
                ?: throw IllegalStateException("Não foi possível ler o arquivo de origem.")
            val output = contentResolver.openOutputStream(destinationUri, "w")
                ?: throw IllegalStateException("Não foi possível salvar a cópia.")
            input.use { source -> output.use { target -> source.copyTo(target) } }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val ready = ContentValues().apply {
                    put(MediaStore.MediaColumns.IS_PENDING, 0)
                }
                contentResolver.update(destinationUri, ready, null, null)
            }
            return destinationUri
        } catch (error: Exception) {
            runCatching { contentResolver.delete(destinationUri, null, null) }
            throw error
        }
    }

    private fun queryDisplayName(uri: Uri): String {
        var name = ""
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (index >= 0) name = cursor.getString(index).orEmpty()
            }
        }
        if (name.isBlank()) name = uri.lastPathSegment?.substringAfterLast('/')?.substringAfterLast(':').orEmpty()
        return name
    }

    private fun addUrisToLibrary(uris: List<Uri>) {
        if (uris.isEmpty()) return

        lifecycleScope.launch {
            val imported = withContext(Dispatchers.IO) {
                uris.distinct().mapNotNull { source ->
                    runCatching { copyIntoSynexMusic(source) }.getOrNull()
                }
            }

            if (imported.isEmpty()) {
                Toast.makeText(
                    this@MainActivity,
                    "Não foi possível copiar os arquivos. Confira se são músicas ou vídeos compatíveis.",
                    Toast.LENGTH_LONG
                ).show()
                return@launch
            }

            val prefs = getSharedPreferences("synex_music", MODE_PRIVATE)
            val old = prefs.getString("library_uris", "").orEmpty()
                .split("\n").filter { it.isNotBlank() }
            val saved = (old + imported.map { it.toString() }).distinct()
            prefs.edit().putString("library_uris", saved.joinToString("\n")).apply()

            Toast.makeText(
                this@MainActivity,
                "${imported.size} arquivo(s) copiado(s) para Music/PLAY-MUSIC.",
                Toast.LENGTH_LONG
            ).show()

            val f = future ?: return@launch
            f.addListener({
                runCatching { f.get() }.onSuccess { controller ->
                    imported.forEach { uri ->
                        val exists = (0 until controller.mediaItemCount).any {
                            controller.getMediaItemAt(it).localConfiguration?.uri == uri
                        }
                        if (!exists) controller.addMediaItem(toItem(this@MainActivity, uri))
                    }
                    if (controller.mediaItemCount > 0) controller.prepare()
                }
            }, { command -> android.os.Handler(android.os.Looper.getMainLooper()).post(command) })
        }
    }

    private fun receiveSharedFiles(incoming: Intent?) {
        if (incoming == null) return
        val received = mutableListOf<Uri>()
        when (incoming.action) {
            Intent.ACTION_SEND -> {
                val stream = if (android.os.Build.VERSION.SDK_INT >= 33) {
                    incoming.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    incoming.getParcelableExtra(Intent.EXTRA_STREAM) as? Uri
                }
                stream?.let { received.add(it) }
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                val streams = if (android.os.Build.VERSION.SDK_INT >= 33) {
                    incoming.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    incoming.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)
                }
                streams?.let { received.addAll(it) }
            }
        }
        incoming.clipData?.let { clip ->
            for (index in 0 until clip.itemCount) clip.getItemAt(index).uri?.let { received.add(it) }
        }
        addUrisToLibrary(received.distinct())
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        future = MediaController.Builder(this, SessionToken(this, ComponentName(this, PlaybackService::class.java))).buildAsync()
        receiveSharedFiles(intent)
        setContent {
            PlayMusicApp(
                future,
                { picker.launch(arrayOf("audio/*", "video/mp4", "video/*")) },
                { folderPicker.launch(null) }
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        receiveSharedFiles(intent)
    }

    override fun onDestroy() {
        future?.let { MediaController.releaseFuture(it) }
        future = null
        super.onDestroy()
    }
}
private fun toItem(context: Context, uri: Uri): MediaItem {
    var title: String? = null
    var artist: String? = null
    var album: String? = null
    var artwork: ByteArray? = null
    val retriever = MediaMetadataRetriever()
    try {
        retriever.setDataSource(context, uri)
        title = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
        artist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
        album = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)
        artwork = retriever.embeddedPicture
    } catch (_: Exception) {
        // Alguns formatos não possuem metadados incorporados.
    } finally {
        runCatching { retriever.release() }
    }
    val fileName = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
        if (cursor.moveToFirst()) {
            val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (index >= 0) cursor.getString(index)?.substringBeforeLast('.')?.replace('_', ' ') else null
        } else null
    } ?: uri.lastPathSegment?.substringAfterLast('/')?.substringBeforeLast('.')?.substringAfterLast(':')?.replace('_', ' ')
    val metadata = MediaMetadata.Builder()
        .setTitle(title?.takeIf { it.isNotBlank() } ?: fileName?.takeIf { it.isNotBlank() } ?: "Música")
        .setArtist(artist?.takeIf { it.isNotBlank() } ?: "Artista desconhecido")
        .apply {
            album?.takeIf { it.isNotBlank() }?.let { setAlbumTitle(it) }
            artwork?.let { setArtworkData(it, 3) }
        }
        .build()
    return MediaItem.Builder().setUri(uri).setMediaMetadata(metadata).build()
}
private enum class Page { HOME, SEARCH, LIBRARY, FAVORITES, PLAYLISTS, PLAYER }

@Composable
private fun PlayMusicApp(future: ListenableFuture<MediaController>?, import: () -> Unit, importFolder: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("synex_music", android.content.Context.MODE_PRIVATE) }
    var player by remember { mutableStateOf<MediaController?>(null) }
    val songs = remember { mutableStateListOf<MediaItem>() }
    var page by remember { mutableStateOf(Page.HOME) }
    var showImportOptions by remember { mutableStateOf(false) }
    var search by remember { mutableStateOf("") }
    var songTitle by remember { mutableStateOf("Escolha suas músicas") }
    var currentItem by remember { mutableStateOf<MediaItem?>(null) }
    var playing by remember { mutableStateOf(false) }
    var position by remember { mutableFloatStateOf(0f) }
    var duration by remember { mutableFloatStateOf(0f) }
    var shuffle by remember { mutableStateOf(false) }
    var repeat by remember { mutableStateOf(false) }
    var favorites by remember { mutableStateOf(prefs.getStringSet("favorite_uris", emptySet()).orEmpty()) }

    LaunchedEffect(future) {
        future?.let { f ->
            f.addListener({
                runCatching { f.get() }.onSuccess { c ->
                    player = c
                    if (c.mediaItemCount == 0) {
                        val restored = prefs.getString("library_uris", "").orEmpty().split("\n").filter { it.isNotBlank() }.mapNotNull { raw ->
                            runCatching { val uri = Uri.parse(raw); context.contentResolver.openFileDescriptor(uri, "r")?.close(); toItem(context, uri) }.getOrNull()
                        }
                        if (restored.isNotEmpty()) c.setMediaItems(restored)
                    }
                    if (c.mediaItemCount > 0) c.prepare()
                    songs.clear()
                    for (i in 0 until c.mediaItemCount) songs.add(c.getMediaItemAt(i))
                    songTitle = c.currentMediaItem?.mediaMetadata?.title?.toString() ?: "Escolha suas músicas"
                    currentItem = c.currentMediaItem
                    playing = c.isPlaying
                    c.addListener(object : Player.Listener {
                        override fun onIsPlayingChanged(isPlaying: Boolean) { playing = isPlaying }
                        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) { songTitle = mediaItem?.mediaMetadata?.title?.toString() ?: "Escolha suas músicas"; currentItem = mediaItem }
                        override fun onTimelineChanged(timeline: androidx.media3.common.Timeline, reason: Int) {
                            songs.clear()
                            for (i in 0 until c.mediaItemCount) songs.add(c.getMediaItemAt(i))
                        }
                    })
                }
            }, { command -> android.os.Handler(android.os.Looper.getMainLooper()).post(command) })
        }
    }
    LaunchedEffect(player) {
        while (true) {
            player?.let { c ->
                position = c.currentPosition.coerceAtLeast(0L).toFloat()
                duration = c.duration.takeIf { it > 0L }?.toFloat() ?: 0f
                playing = c.isPlaying
                songTitle = c.currentMediaItem?.mediaMetadata?.title?.toString() ?: "Escolha suas músicas"
                currentItem = c.currentMediaItem
            }
            delay(500)
        }
    }
    val filtered = songs.filter { it.mediaMetadata.title?.toString().orEmpty().contains(search, true) }
    MaterialTheme(colorScheme = darkColorScheme(primary = purple, secondary = Color(0xFFBDBDBD), background = bg, surface = panel)) {
        Surface(Modifier.fillMaxSize(), color = bg) {
            Column {
                Box(Modifier.weight(1f)) {
                    when (page) {
                        Page.HOME -> Home(songs, { showImportOptions = true }, { page = Page.PLAYER; player?.play() }, { page = Page.LIBRARY }, { page = Page.PLAYLISTS }, { page = Page.SEARCH }) { song -> playSong(song, songs, player) { page = Page.PLAYER } }
                        Page.SEARCH -> Column(Modifier.fillMaxSize().padding(18.dp)) {
                            Text("Buscar", fontSize = 29.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.height(12.dp))
                            OutlinedTextField(search, { search = it }, Modifier.fillMaxWidth(), singleLine = true, placeholder = { Text("Músicas, artistas e álbuns") }, leadingIcon = { Icon(Icons.Default.Search, null) })
                            Spacer(Modifier.height(12.dp))
                            SongList(filtered, favorites, { uri -> favorites = flipFavorite(uri, favorites); prefs.edit().putStringSet("favorite_uris", favorites).apply() }) { song -> playSong(song, songs, player) { page = Page.PLAYER } }
                        }
                        Page.LIBRARY -> Column(Modifier.fillMaxSize().padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 8.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("Biblioteca", fontSize = 26.sp, fontWeight = FontWeight.Bold)
                                Spacer(Modifier.weight(1f))
                                IconButton(onClick = { showImportOptions = true }) { Icon(Icons.Default.Add, "Importar", tint = purple) }
                            }
                            Text("${songs.size} músicas", color = muted)
                            Spacer(Modifier.height(4.dp))
                            SongList(songs, favorites, { uri -> favorites = flipFavorite(uri, favorites); prefs.edit().putStringSet("favorite_uris", favorites).apply() }) { song -> playSong(song, songs, player) { page = Page.PLAYER } }
                        }
                        Page.FAVORITES -> Column(Modifier.fillMaxSize().padding(18.dp)) {
                            Text("Curtidas", fontSize = 28.sp, fontWeight = FontWeight.Bold)
                            Text("${favorites.size} músicas favoritas", color = muted)
                            Spacer(Modifier.height(12.dp))
                            SongList(songs.filter { it.localConfiguration?.uri?.toString() in favorites }, favorites,
                                { uri -> favorites = flipFavorite(uri, favorites); prefs.edit().putStringSet("favorite_uris", favorites).apply() }) {
                                song -> playSong(song, songs, player) { page = Page.PLAYER }
                            }
                        }
                        Page.PLAYLISTS -> Column(Modifier.fillMaxSize().padding(18.dp)) {
                            Text("Playlists", fontSize = 28.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.height(16.dp))
                            Playlist("Minhas Favoritas", "${favorites.size} músicas") { page = Page.LIBRARY }
                            Playlist("Mix Play Music", "${songs.size} músicas") { page = Page.LIBRARY }
                            Playlist("Para Relaxar", "Sua seleção pessoal") { page = Page.LIBRARY }
                            Playlist("Treino", "Sua seleção pessoal") { page = Page.LIBRARY }
                        }
                        Page.PLAYER -> FullPlayer(currentItem, songTitle, playing, position, duration, shuffle, repeat,
                            { page = Page.HOME }, { player?.let { if (it.isPlaying) it.pause() else it.play() } },
                            { player?.seekToPreviousMediaItem() }, { player?.seekToNextMediaItem() },
                            { shuffle = !shuffle; player?.shuffleModeEnabled = shuffle },
                            { repeat = !repeat; player?.repeatMode = if (repeat) Player.REPEAT_MODE_ALL else Player.REPEAT_MODE_OFF },
                            { player?.seekTo(it.toLong()) })
                    }
                }
                if (page != Page.PLAYER && songs.isNotEmpty()) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 5.dp).clip(RoundedCornerShape(14.dp)).background(panel).clickable { page = Page.PLAYER }.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Artwork(currentItem, Modifier.size(42.dp))
                        Text(songTitle, Modifier.weight(1f).padding(horizontal = 8.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        IconButton(onClick = { player?.let { if (it.isPlaying) it.pause() else it.play() } }) { Icon(if (playing) Icons.Default.Pause else Icons.Default.PlayArrow, null) }
                    }
                } 
                NavigationBar(containerColor = Color(0xFF000000), contentColor = Color.White) {
                    NavigationBarItem(selected = page == Page.HOME, onClick = { page = Page.HOME }, icon = { Icon(Icons.Default.Home, null) }, label = { Text("Início") })
                    NavigationBarItem(selected = page == Page.SEARCH, onClick = { page = Page.SEARCH }, icon = { Icon(Icons.Default.Search, null) }, label = { Text("Buscar") })
                    NavigationBarItem(selected = page == Page.FAVORITES, onClick = { page = Page.FAVORITES }, icon = { Icon(Icons.Default.Favorite, null) }, label = { Text("Curtidas") })
                    NavigationBarItem(selected = page == Page.LIBRARY, onClick = { page = Page.LIBRARY }, icon = { Icon(Icons.Default.LibraryMusic, null) }, label = { Text("Biblioteca") })
                }
            }
            if (showImportOptions) {
                AlertDialog(
                    onDismissRequest = { showImportOptions = false },
                    title = { Text("Adicionar músicas") },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("Escolha como deseja importar suas músicas.")
                            Text("• Compartilhamento: em outro app, toque em Compartilhar e escolha Play Music.")
                            Text("• Bluetooth: receba e salve os arquivos no celular; depois selecione a pasta recebida.")
                        }
                    },
                    confirmButton = {
                        TextButton(onClick = {
                            showImportOptions = false
                            import()
                        }) { Text("Selecionar várias") }
                    },
                    dismissButton = {
                        Row {
                            TextButton(onClick = {
                                showImportOptions = false
                                importFolder()
                            }) { Text("Importar pasta") }
                            TextButton(onClick = { showImportOptions = false }) { Text("Fechar") }
                        }
                    },
                    containerColor = panel
                )
            }
        }
    }
}
private fun flipFavorite(uri: String, current: Set<String>): Set<String> {
    val updated = current.toMutableSet()
    if (!updated.add(uri)) updated.remove(uri)
    return updated
}
private fun playSong(song: MediaItem, songs: List<MediaItem>, player: MediaController?, done: () -> Unit) {
    val index = songs.indexOf(song)
    if (index >= 0) { player?.seekToDefaultPosition(index); player?.play(); done() }
}
@Composable
private fun Brand() {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Default.GraphicEq, null, tint = Color.White, modifier = Modifier.size(32.dp))
        Spacer(Modifier.width(6.dp))
        Text("Play Music", color = Color.White, fontSize = 23.sp, fontWeight = FontWeight.Bold)
    }
}
@Composable
private fun Home(
    songs: List<MediaItem>,
    import: () -> Unit,
    play: () -> Unit,
    library: () -> Unit,
    playlists: () -> Unit,
    search: () -> Unit,
    selectSong: (MediaItem) -> Unit
) {
    val count = songs.size
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 18.dp, bottom = 18.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("BEM-VINDO AO", color = muted, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
                    Text("Play Music", color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Black)
                }
                Surface(shape = CircleShape, color = Color(0xFF202020), modifier = Modifier.size(44.dp).clickable(onClick = library)) {
                    Box(contentAlignment = Alignment.Center) { Icon(Icons.Default.Person, "Sua biblioteca", tint = Color(0xFFE0E0E0)) }
                }
            }
        }
        item {
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Color(0xFF181818))
                .clickable(onClick = search).padding(horizontal = 15.dp, vertical = 15.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Search, null, tint = Color(0xFFE0E0E0))
                Spacer(Modifier.width(10.dp))
                Text("O que você quer ouvir?", color = muted, fontSize = 14.sp)
            }
        }
        item {
            Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp))
                .background(Brush.linearGradient(listOf(Color(0xFF111111), Color(0xFF050505), Color(0xFF000000)))).padding(20.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("SEU SOM, SUA VIBE", color = Color.White.copy(alpha = .78f), fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
                    Text("Toda sua música\nem um só lugar.", color = Color.White, fontSize = 25.sp, fontWeight = FontWeight.Black, lineHeight = 29.sp)
                    Text("Importe seus arquivos e ouça offline.", color = Color.White.copy(alpha = .82f), fontSize = 12.sp)
                    Button(onClick = import, colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color(0xFF000000)), shape = RoundedCornerShape(50)) {
                        Icon(Icons.Default.Add, null); Text("  Adicionar músicas", fontWeight = FontWeight.Bold)
                    }
                }
                Icon(Icons.Default.GraphicEq, null, tint = Color.White.copy(alpha = .16f), modifier = Modifier.align(Alignment.BottomEnd).size(92.dp))
            }
        }
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Acesso rápido", fontSize = 19.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                Text("$count faixas", color = muted, fontSize = 11.sp)
            }
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                HomeQuickCard("Minhas músicas", Icons.Default.MusicNote, Color(0xFF222222), Modifier.weight(1f), library)
                HomeQuickCard("Curtidas", Icons.Default.Favorite, Color(0xFF222222), Modifier.weight(1f), playlists)
            }
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                HomeQuickCard("Playlists", Icons.Default.QueueMusic, Color(0xFF222222), Modifier.weight(1f), playlists)
                HomeQuickCard("Tocar tudo", Icons.Default.PlayArrow, Color(0xFF222222), Modifier.weight(1f), play)
            }
        }
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Tocadas recentemente", fontSize = 19.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                TextButton(onClick = library) { Text("Ver tudo", color = Color(0xFFCCCCCC)) }
            }
            if (songs.isEmpty()) {
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(panel).padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.LibraryMusic, null, tint = purple, modifier = Modifier.size(34.dp))
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Sua biblioteca está vazia", fontWeight = FontWeight.SemiBold)
                        Text("Adicione músicas do seu celular para começar.", color = muted, fontSize = 11.sp)
                    }
                }
            } else {
                songs.take(5).forEachIndexed { index, song ->
                    Row(Modifier.fillMaxWidth().clickable { selectSong(song) }.padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                        Artwork(song, Modifier.size(48.dp))
                        Column(Modifier.weight(1f).padding(start = 12.dp)) {
                            Text(song.mediaMetadata.title?.toString() ?: ("Música " + (index + 1)), fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(song.mediaMetadata.artist?.toString() ?: "Artista desconhecido", color = muted, fontSize = 11.sp, maxLines = 1)
                        }
                        Icon(Icons.Default.PlayCircle, null, tint = Color(0xFFC5A6FF), modifier = Modifier.size(27.dp))
                    }
                }
            }
        }
        item {
            Text("Descubra sua biblioteca", fontSize = 19.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                HomePlaylistCard("Suas favoritas", "Músicas curtidas", Icons.Default.Favorite, listOf(Color(0xFF242424), Color(0xFF101010)), Modifier.weight(1f), playlists)
                HomePlaylistCard("Sua coleção", "$count músicas", Icons.Default.LibraryMusic, listOf(Color(0xFF242424), Color(0xFF101010)), Modifier.weight(1f), library)
            }
        }
    }
}
private fun matueCoverFor(title: String): Int = when (title) {
    "Minhas músicas" -> R.drawable.matue_cover_1
    "Curtidas" -> R.drawable.matue_cover_2
    "Playlists" -> R.drawable.matue_cover_3
    "Tocar tudo" -> R.drawable.matue_cover_4
    "Suas favoritas" -> R.drawable.matue_cover_5
    "Sua coleção" -> R.drawable.matue_cover_2
    else -> R.drawable.matue_cover_1
}

@Composable
private fun HomeQuickCard(title: String, icon: androidx.compose.ui.graphics.vector.ImageVector, tint: Color, modifier: Modifier, click: () -> Unit) {
    Row(modifier.clip(RoundedCornerShape(13.dp)).background(Color(0xFF202020)).clickable(onClick = click).padding(11.dp), verticalAlignment = Alignment.CenterVertically) {
        Image(
            painter = painterResource(id = matueCoverFor(title)),
            contentDescription = "Foto do Matuê",
            modifier = Modifier.size(42.dp).clip(RoundedCornerShape(10.dp)),
            contentScale = ContentScale.Crop
        )
        Spacer(Modifier.width(8.dp))
        Text(title, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}
@Composable
private fun HomePlaylistCard(title: String, subtitle: String, icon: androidx.compose.ui.graphics.vector.ImageVector, colors: List<Color>, modifier: Modifier, click: () -> Unit) {
    Column(modifier.clip(RoundedCornerShape(18.dp)).background(Color(0xFF171717)).clickable(onClick = click)) {
        Image(
            painter = painterResource(id = R.drawable.matue_cover),
            contentDescription = "Foto do Matuê",
            modifier = Modifier.fillMaxWidth().aspectRatio(1.12f),
            contentScale = ContentScale.Crop
        )
        Column(Modifier.padding(11.dp)) {
            Text(title, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp, maxLines = 1)
            Text(subtitle, color = muted, fontSize = 10.sp, maxLines = 1)
        }
    }
}
@Composable
private fun HomeTile(title: String, subtitle: String, icon: androidx.compose.ui.graphics.vector.ImageVector, modifier: Modifier, click: () -> Unit) {
    Column(modifier.clip(RoundedCornerShape(18.dp)).background(Color(0xFF171717)).clickable(onClick = click).padding(14.dp)) {
        Icon(icon, null, tint = purple, modifier = Modifier.size(24.dp))
        Spacer(Modifier.height(12.dp))
        Text(title, color = Color.White, fontWeight = FontWeight.Bold)
        Text(subtitle, color = muted, fontSize = 11.sp)
    }
}
@Composable
private fun HomeCover(artist: String, playlist: String, start: Color, end: Color, click: () -> Unit) {
    Column(Modifier.width(142.dp).clickable(onClick = click)) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(18.dp))
                .background(Brush.linearGradient(listOf(start, end))).padding(12.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(artist, color = Color.White, fontSize = if (artist == "MC LIVINHO") 17.sp else 21.sp,
                fontWeight = FontWeight.Black, maxLines = 2, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        }
        Spacer(Modifier.height(8.dp))
        Text(playlist.replace("\\n", " "), color = Color.White, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}
@Composable
private fun Playlist(name: String, subtitle: String, click: () -> Unit) {
    val (coverIcon, coverTint, coverBackground) = when (name) {
        "Minhas Favoritas" -> Triple(Icons.Default.Favorite, Color(0xFFFF91A8), Color(0xFF38252D))
        "Mix Play Music" -> Triple(Icons.Default.GraphicEq, Color(0xFFC5A6FF), Color(0xFF222222))
        "Para Relaxar" -> Triple(Icons.Default.MusicNote, Color(0xFF8CCFE8), Color(0xFF222222))
        else -> Triple(Icons.Default.QueueMusic, Color(0xFFFFC987), Color(0xFF222222))
    }
    Row(Modifier.fillMaxWidth().clickable(onClick = click).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(52.dp).clip(RoundedCornerShape(15.dp)).background(coverBackground), contentAlignment = Alignment.Center) {
            Icon(coverIcon, contentDescription = "Capa da playlist $name", tint = coverTint, modifier = Modifier.size(29.dp))
        }
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Text(name, fontWeight = FontWeight.SemiBold)
            Text(subtitle, color = muted, fontSize = 11.sp)
        }
        Icon(Icons.Default.ChevronRight, null, tint = muted)
    }
}

@Composable
private fun Artwork(item: MediaItem?, modifier: Modifier = Modifier) {
    val bytes = item?.mediaMetadata?.artworkData
    val bitmap = remember(bytes) {
        bytes?.let { data -> runCatching { BitmapFactory.decodeByteArray(data, 0, data.size)?.asImageBitmap() }.getOrNull() }
    }
    if (bitmap != null) {
        Image(bitmap = bitmap, contentDescription = item?.mediaMetadata?.title?.toString() ?: "Capa do álbum",
            modifier = modifier.clip(RoundedCornerShape(12.dp)), contentScale = ContentScale.Crop)
    } else {
        Box(modifier.clip(RoundedCornerShape(12.dp)).background(elevated), contentAlignment = Alignment.Center) {
            Icon(Icons.Default.MusicNote, contentDescription = null, tint = Color(0xFFBDBDBD), modifier = Modifier.size(30.dp))
        }
    }
}

@Composable
private fun SongList(songs: List<MediaItem>, favorites: Set<String>, favorite: (String) -> Unit, select: (MediaItem) -> Unit) {
    if (songs.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("Importe músicas do celular para começar.", color = muted) }
    } else LazyColumn(contentPadding = PaddingValues(bottom = 12.dp)) {
        itemsIndexed(songs) { index, song ->
            val uri = song.localConfiguration?.uri?.toString().orEmpty()
            Row(Modifier.fillMaxWidth().clickable { select(song) }.padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                Artwork(song, Modifier.size(48.dp))
                Column(Modifier.weight(1f).padding(start = 12.dp)) {
                    Text(song.mediaMetadata.title?.toString() ?: ("Música " + (index + 1)), fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(song.mediaMetadata.artist?.toString() ?: "Artista desconhecido", color = muted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                IconButton(onClick = { favorite(uri) }) {
                    Icon(if (favorites.contains(uri)) Icons.Default.Favorite else Icons.Default.FavoriteBorder, "Favoritar", tint = if (favorites.contains(uri)) Color(0xFFE5E5E5) else muted)
                }
            }
            HorizontalDivider(color = Color(0xFF353535))
        }
    }
}
@Composable
private fun FullPlayer(item: MediaItem?, title: String, playing: Boolean, position: Float, duration: Float, shuffle: Boolean, repeat: Boolean,
    back: () -> Unit, toggle: () -> Unit, previous: () -> Unit, next: () -> Unit, shuffleClick: () -> Unit, repeatClick: () -> Unit, seek: (Float) -> Unit) {
    Column(Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = back) { Icon(Icons.Default.KeyboardArrowDown, "Voltar") }
            Spacer(Modifier.weight(1f)); Text("Reproduzindo agora", color = muted); Spacer(Modifier.weight(1f))
            IconButton(onClick = {}) { Icon(Icons.Default.MoreVert, null) }
        }
        Spacer(Modifier.weight(1f))
        Artwork(item, Modifier.fillMaxWidth().aspectRatio(1f))
        Spacer(Modifier.height(26.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, fontSize = 22.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(item?.mediaMetadata?.artist?.toString() ?: "Artista desconhecido", color = muted)
            }
            Icon(Icons.Default.FavoriteBorder, null, tint = Color(0xFFE5E5E5), modifier = Modifier.size(26.dp))
        }
        Slider(value = if (duration > 0f) position.coerceIn(0f, duration) else 0f, onValueChange = seek, valueRange = 0f..(duration.takeIf { it > 0f } ?: 1f))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(clock(position.toLong()), color = muted, fontSize = 11.sp); Text(clock(duration.toLong()), color = muted, fontSize = 11.sp)
        }
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = shuffleClick) { Icon(Icons.Default.Shuffle, null, tint = if (shuffle) purple else muted) }
            IconButton(onClick = previous) { Icon(Icons.Default.SkipPrevious, null, modifier = Modifier.size(34.dp)) }
            IconButton(onClick = toggle, modifier = Modifier.size(68.dp).background(Color(0xFFE5E5E5), CircleShape)) { Icon(if (playing) Icons.Default.Pause else Icons.Default.PlayArrow, "Reproduzir", modifier = Modifier.size(38.dp)) }
            IconButton(onClick = next) { Icon(Icons.Default.SkipNext, null, modifier = Modifier.size(34.dp)) }
            IconButton(onClick = repeatClick) { Icon(Icons.Default.Repeat, null, tint = if (repeat) purple else muted) }
        }
        Spacer(Modifier.weight(1f))
        Text("♫  Reprodução offline", color = purple, fontSize = 12.sp)
        Spacer(Modifier.height(18.dp))
    }
}
private fun clock(ms: Long): String {
    val seconds = (ms / 1000L).coerceAtLeast(0L)
    return "%d:%02d".format(seconds / 60L, seconds % 60L)
}