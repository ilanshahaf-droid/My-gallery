package com.ilan.gallery

import android.Manifest
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File

sealed class Screen {
    data object Home : Screen()
    data class Viewer(val ids: List<Long>, val start: Int) : Screen()
    data class AlbumView(val albumId: Long) : Screen() { val grid = LazyGridState() }
    data class Bucket(val key: String, val name: String) : Screen() { val grid = LazyGridState() }
}

class MainActivity : ComponentActivity() {
    var stack by mutableStateOf(listOf<Screen>(Screen.Home))
    var tab by mutableIntStateOf(0)
    var cat by mutableStateOf(Cat.ALL)
    var gFilter by mutableStateOf(GFilter())
    var resumeTick by mutableIntStateOf(0)
    var hasMedia by mutableStateOf(false)
    val galleryGrid = LazyGridState()

    // files tab position (kept while moving between tabs)
    var filesPath by mutableStateOf(listOf<File>())
    var filesKind by mutableStateOf<FileKind?>(null)
    var filesQuery by mutableStateOf("")
    var filesType by mutableIntStateOf(0)          // quick type filter on file lists
    var clip by mutableStateOf(listOf<File>())     // files waiting to be pasted
    var clipMove by mutableStateOf(false)
    var filesVersion by mutableIntStateOf(0)       // bump to refresh file lists
    var filesRecent by mutableStateOf(false)       // full "recent files" list

    /** Pick files in OneDrive / Google Drive (system picker) and save copies to Downloads */
    private val importLauncher = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty()) return@registerForActivityResult
        toast(this, "מוריד ${uris.size} קבצים…")
        lifecycleScope.launch {
            val n = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { CloudImport.save(this@MainActivity, uris) }
            toast(this@MainActivity, if (n == uris.size) "נשמר בתיקיית ההורדות" else "נשמרו $n מתוך ${uris.size}")
            filesVersion++
        }
    }
    fun importFromCloud(appName: String? = null) {
        if (appName != null) toast(this, "בחר את $appName בתפריט שייפתח")
        try { importLauncher.launch(arrayOf("*/*")) } catch (e: Exception) { toast(this, "לא ניתן לפתוח את בוחר הקבצים") }
    }

    private val voiceLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val t = r.data?.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        if (!t.isNullOrBlank()) { filesQuery = t; filesRecent = false }
    }
    fun startVoice() {
        val i = android.content.Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE, "he-IL")
            .putExtra(android.speech.RecognizerIntent.EXTRA_PROMPT, "איזה קובץ לחפש?")
        try { voiceLauncher.launch(i) } catch (e: Exception) { toast(this, "חיפוש קולי לא זמין") }
    }

    /** Jump from a photo to its folder in the files tab */
    fun openInFiles(dir: File?) {
        if (dir == null || !dir.isDirectory) { toast(this, "התיקייה לא נמצאה"); return }
        filesQuery = ""; filesKind = null; filesType = 0; filesRecent = false
        filesPath = listOf(dir)
        tab = 2
        stack = listOf(Screen.Home)
    }

    private var afterTrash: (() -> Unit)? = null
    private var reloadJob: Job? = null

    private val permLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        checkPerms(); if (hasMedia) onMediaReady()
    }

    private val trashLauncher = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { r ->
        if (r.resultCode == RESULT_OK) { afterTrash?.invoke(); reload() }
        afterTrash = null
    }

    private val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) { reload(delayMs = 1500) }
    }
    private var observing = false

    fun go(s: Screen) { stack = stack + s }
    fun back() { if (stack.size > 1) stack = stack.dropLast(1) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        checkPerms()
        if (!hasMedia) requestMedia()
        setContent {
            AppTheme {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { Root(this) }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        resumeTick++
        checkPerms()
        if (hasMedia) onMediaReady()
    }

    override fun onDestroy() {
        if (observing) contentResolver.unregisterContentObserver(observer)
        super.onDestroy()
    }

    private fun onMediaReady() {
        if (!observing) {
            contentResolver.registerContentObserver(MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL), true, observer)
            observing = true
        }
        reload()
        AnalyzeWorker.start(this)
    }

    fun reload(delayMs: Long = 0) {
        reloadJob?.cancel()
        reloadJob = lifecycleScope.launch {
            if (delayMs > 0) delay(delayMs)
            try { Repo.reload(this@MainActivity) } catch (_: SecurityException) {}
            if (delayMs > 0) AnalyzeWorker.start(this@MainActivity)
        }
    }

    private fun granted(p: String) = checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED

    private fun checkPerms() {
        hasMedia = if (Build.VERSION.SDK_INT >= 33)
            granted(Manifest.permission.READ_MEDIA_IMAGES) || granted(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
        else granted(Manifest.permission.READ_EXTERNAL_STORAGE)
    }

    val partialAccess: Boolean
        get() = Build.VERSION.SDK_INT >= 34 && !granted(Manifest.permission.READ_MEDIA_IMAGES) &&
            granted(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)

    fun requestMedia() {
        val perms = when {
            Build.VERSION.SDK_INT >= 34 -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
            Build.VERSION.SDK_INT >= 33 -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO)
            else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
        permLauncher.launch(perms)
    }

    /** Moves photos to the phone's recycle bin (Android asks for confirmation) */
    fun trash(items: List<MediaItem>, after: () -> Unit = {}) {
        if (items.isEmpty()) return
        try {
            val pi = MediaStore.createTrashRequest(contentResolver, items.map { it.uri }, true)
            afterTrash = after
            trashLauncher.launch(IntentSenderRequest.Builder(pi.intentSender).build())
        } catch (e: Exception) {
            toast(this, "לא ניתן להעביר לסל המיחזור")
        }
    }
}

@Composable
fun Root(act: MainActivity) {
    if (!act.hasMedia) { PermissionScreen { act.requestMedia() }; return }
    BackHandler(enabled = act.stack.size > 1) { act.back() }
    when (val top = act.stack.last()) {
        Screen.Home -> HomeTabs(act)
        is Screen.Viewer -> ViewerScreen(act, top)
        is Screen.AlbumView -> AlbumScreen(act, top)
        is Screen.Bucket -> BucketScreen(act, top)
    }
}

@Composable
fun PermissionScreen(onAsk: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("🖼️", fontSize = 64.sp)
        Spacer(Modifier.height(16.dp))
        Text("הגלריה שלי", fontSize = 26.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        Text(
            "כדי להציג ולסדר את התמונות והסרטונים צריך גישה אליהם.\nהמיון נעשה בטלפון בלבד, ושום תמונה לא נשלחת לשום מקום.",
            textAlign = TextAlign.Center, color = Muted,
        )
        Spacer(Modifier.height(24.dp))
        Button(onClick = onAsk) { Text("אישור גישה לתמונות") }
    }
}
