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
import kotlinx.coroutines.tasks.await
import java.io.File

sealed class Screen {
    data object Home : Screen()
    data class Viewer(val ids: List<Long>, val start: Int) : Screen()
    data class AlbumView(val albumId: Long) : Screen() { val grid = LazyGridState() }
    data class Bucket(val key: String, val name: String) : Screen() { val grid = LazyGridState() }
    data object Drive : Screen()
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

    // ───────── Google Drive (direct connection) ─────────
    var cachedDriveToken: String? = null
    var driveQueue by mutableStateOf(listOf<File>())   // phone files waiting to be uploaded
    var driveBusy by mutableStateOf<String?>(null)
    var driveVersion by mutableIntStateOf(0)
    private var authWait: kotlinx.coroutines.CompletableDeferred<String?>? = null
    private val driveAuthLauncher = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { r ->
        val token = try {
            com.google.android.gms.auth.api.identity.Identity.getAuthorizationClient(this).getAuthorizationResultFromIntent(r.data).accessToken
        } catch (e: Exception) { null }
        authWait?.complete(token); authWait = null
    }

    /** Access token for Drive. First time: Google asks which account and for permission. */
    suspend fun driveToken(interactive: Boolean = true, forceRefresh: Boolean = false): String? {
        if (!forceRefresh) cachedDriveToken?.let { return it }
        val req = com.google.android.gms.auth.api.identity.AuthorizationRequest.builder()
            .setRequestedScopes(listOf(com.google.android.gms.common.api.Scope(DRIVE_SCOPE))).build()
        val res = try {
            com.google.android.gms.auth.api.identity.Identity.getAuthorizationClient(this@MainActivity).authorize(req).await()
        } catch (e: Exception) {
            toast(this, "לא ניתן להתחבר ל-Google: ${e.message?.take(80) ?: ""}"); return null
        }
        val token = if (res.hasResolution()) {
            if (!interactive) return null
            val wait = kotlinx.coroutines.CompletableDeferred<String?>()
            authWait = wait
            try {
                driveAuthLauncher.launch(IntentSenderRequest.Builder(res.pendingIntent!!.intentSender).build())
            } catch (e: Exception) { return null }
            wait.await()
        } else res.accessToken
        if (token != null) { cachedDriveToken = token; Prefs.driveConnected = true }
        return token
    }

    suspend fun refreshDriveAbout() {
        val a = drive { t -> DriveApi.about(t) } ?: return
        Prefs.driveEmail = a.email
        Prefs.driveFree = if (a.limit > 0) android.text.format.Formatter.formatShortFileSize(this, a.limit - a.usage) else ""
    }

    fun openDrive() { go(Screen.Drive) }

    /** Forgets the Drive connection in this app only (other apps stay signed in) */
    fun disconnectDrive() {
        cachedDriveToken = null; Prefs.driveConnected = false; Prefs.driveEmail = ""; Prefs.driveFree = ""
        toast(this, "Google Drive נותק מהגלריה")
    }

    fun driveDownload(files: List<DriveFile>) {
        val list = files.filter { !it.isFolder }
        if (list.isEmpty()) { toast(this, "אפשר להוריד קבצים, לא תיקיות"); return }
        lifecycleScope.launch {
            driveBusy = "מוריד ${list.size} קבצים…"
            val dir = android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS).apply { mkdirs() }
            val n = drive { t ->
                var ok = 0
                for (f in list) {
                    val target = FileRepo.uniqueTarget(dir, DriveApi.fileName(f))
                    try { DriveApi.download(t, f, target); FileRepo.scan(this@MainActivity, target.absolutePath); ok++ } catch (e: DriveApi.AuthError) { throw e } catch (_: Exception) { target.delete() }
                }
                ok
            } ?: 0
            driveBusy = null
            toast(this@MainActivity, if (n == list.size) "נשמר בתיקיית ההורדות" else "הורדו $n מתוך ${list.size}")
            filesVersion++
        }
    }

    fun driveShare(files: List<DriveFile>) {
        if (files.isEmpty()) return
        lifecycleScope.launch {
            driveBusy = "מכין לשיתוף…"
            val dir = File(cacheDir, "drive").apply { mkdirs() }
            val got = drive { t -> files.map { f -> File(dir, DriveApi.fileName(f)).also { DriveApi.download(t, f, it) } } }
            driveBusy = null
            if (got != null) FileRepo.share(this@MainActivity, got)
        }
    }

    fun driveUploadFiles(files: List<File>, folder: String) {
        val list = files.filter { it.isFile }
        if (list.size < files.size) toast(this, "תיקיות לא מועלות — רק קבצים")
        driveQueue = emptyList()
        if (list.isEmpty()) return
        lifecycleScope.launch {
            var done = 0
            val n = drive { t ->
                for (f in list) {
                    driveBusy = "מעלה ${done + 1} מתוך ${list.size}: ${f.name}"
                    f.inputStream().use { DriveApi.upload(t, folder, f.name, FileRepo.mime(f).let { m -> if (m == "*/*") "application/octet-stream" else m }, f.length(), it) }
                    done++
                }
                done
            }
            driveBusy = null
            toast(this@MainActivity, if (n == list.size) "הועלה ל-Google Drive" else "הועלו $done מתוך ${list.size}")
            driveVersion++
        }
    }

    private var pickFolder: String = "root"
    private val drivePicker = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty()) return@registerForActivityResult
        lifecycleScope.launch {
            var done = 0
            val n = drive { t ->
                for (u in uris) {
                    val (name, size0) = uriSize(this@MainActivity, u)
                    driveBusy = "מעלה ${done + 1} מתוך ${uris.size}: $name"
                    val mime = contentResolver.getType(u) ?: "application/octet-stream"
                    if (size0 != null) {
                        contentResolver.openInputStream(u)?.use { DriveApi.upload(t, pickFolder, name, mime, size0, it) }
                    } else {   // size unknown: copy first
                        val tmp = File(cacheDir, "up_$name")
                        contentResolver.openInputStream(u)?.use { i -> tmp.outputStream().use { i.copyTo(it) } }
                        tmp.inputStream().use { DriveApi.upload(t, pickFolder, name, mime, tmp.length(), it) }
                        tmp.delete()
                    }
                    done++
                }
                done
            }
            driveBusy = null
            toast(this@MainActivity, if (n == uris.size) "הועלה ל-Google Drive" else "הועלו $done מתוך ${uris.size}")
            driveVersion++
        }
    }
    fun drivePickAndUpload(folder: String) {
        pickFolder = folder
        try { drivePicker.launch(arrayOf("*/*")) } catch (e: Exception) { toast(this, "לא ניתן לפתוח את בוחר הקבצים") }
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
        Screen.Drive -> DriveScreen(act)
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
