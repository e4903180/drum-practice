package drum.app

import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import drum.core.DifficultyGrader
import drum.core.TutorText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val store = SongStore(this)
        setContent {
            MaterialTheme {
                var current by remember { mutableStateOf<Song?>(null) }
                val song = current
                if (song == null) {
                    LibraryScreen(store, onOpen = { current = it })
                } else {
                    BackHandler { current = null }
                    PracticeScreen(song, store, onBack = { current = null })
                }
            }
        }
    }
}

private fun prefs(ctx: Context) = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)

private fun displayName(ctx: Context, uri: Uri): String =
    ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
        if (it.moveToFirst()) it.getString(0) else null
    } ?: "song.mp3"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(store: SongStore, onOpen: (Song) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var songs by remember { mutableStateOf(store.list()) }
    var status by remember { mutableStateOf<String?>(null) }
    var showSettings by remember { mutableStateOf(false) }
    var server by remember { mutableStateOf(prefs(ctx).getString("server", "http://192.168.1.10:8765")!!) }
    var token by remember { mutableStateOf(prefs(ctx).getString("token", "")!!) }
    var latency by remember { mutableStateOf(prefs(ctx).getInt("latency_ms", 0).toString()) }

    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val name = displayName(ctx, uri)
        val song = store.create(UUID.randomUUID().toString(), name.substringBeforeLast('.'))
        scope.launch {
            try {
                PipelineClient(server, token).process(
                    name, { ctx.contentResolver.openInputStream(uri)!! }, song,
                ) { status = "$name：$it" }
                status = null
            } catch (e: Exception) {
                store.delete(song)
                status = "失敗：${e.message}"
            }
            songs = store.list()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(title = { Text("打鼓練習") }, actions = {
                IconButton(onClick = { showSettings = true }) { Icon(Icons.Filled.Settings, "設定") }
            })
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { pick.launch(arrayOf("audio/*")) },
                icon = { Icon(Icons.Filled.Add, null) }, text = { Text("加入歌曲") },
            )
        },
    ) { pad ->
        Column(Modifier.padding(pad)) {
            status?.let { Text(it, Modifier.padding(16.dp), color = MaterialTheme.colorScheme.primary) }
            if (songs.isEmpty()) {
                Text("還沒有歌曲。按「加入歌曲」選一個音檔，會送到你電腦上的處理伺服器分離鼓軌並轉成鼓譜。",
                    Modifier.padding(16.dp))
            }
            LazyColumn {
                items(songs, key = { it.id }) { s ->
                    // Reading the chart takes a moment, so the level appears after the title.
                    val level by produceState<String?>(null, s.id) {
                        value = withContext(Dispatchers.Default) {
                            runCatching { DifficultyGrader.grade(s.loadChart())?.let { TutorText.level(it.level) } }.getOrNull()
                        }
                    }
                    ListItem(headlineContent = { Text(s.title) }, supportingContent = level?.let { l -> { Text(l) } }, modifier = Modifier.clickable { onOpen(s) })
                    HorizontalDivider()
                }
            }
        }
    }

    if (showSettings) {
        AlertDialog(
            onDismissRequest = { showSettings = false },
            title = { Text("處理伺服器") },
            text = {
                Column {
                    OutlinedTextField(server, { server = it }, label = { Text("網址") }, singleLine = true)
                    OutlinedTextField(token, { token = it }, label = { Text("Token（可留空）") }, singleLine = true)
                    OutlinedTextField(latency, { latency = it.filter(Char::isDigit).take(3) },
                        label = { Text("輸入延遲（毫秒，評分用）") }, singleLine = true)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    prefs(ctx).edit().putString("server", server.trim()).putString("token", token.trim())
                        .putInt("latency_ms", latency.toIntOrNull() ?: 0).apply()
                    showSettings = false
                }) { Text("儲存") }
            },
        )
    }
}
