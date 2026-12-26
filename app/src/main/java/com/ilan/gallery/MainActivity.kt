package com.ilan.gallery

import android.Manifest
import android.app.RecoverableSecurityException
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.os.Environment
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
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.background
import androidx.compose.ui.draw.clip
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
    data class Cloud(val kind: CloudKind) : Screen()
    data class Search(val initial: String = "") : Screen() { val grid = LazyGridState() }
    data class Event(val key: Long) : Screen() { val grid = LazyGridState() }
    data object People : Screen()
    data class Editor(val id: Long) : Screen()
    data class PersonView(val id: Long) : Screen() { val grid = LazyGridState() }
    data object Cleanup : Screen() { val grid = LazyGridState(); val grid2 = LazyGridState() }
    data class Range(val start: Long, val end: Long, val title: String) : Screen() { val grid = LazyGridState() }
    data object Vault : Screen()
    data object Backup : Screen()
    data object Trash : Screen()
    data object OnThisDay : Screen()
    data class Slideshow(val ids: List<Long>, val title: String, val start: Int = 0) : Screen()
    data object Places : Screen()
    data class Place(val name: String, val ids: List<Long>) : Screen() { val grid = LazyGridState() }
    data class VideoEdit(val id: Long) : Screen()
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

    // ───────── cloud: Google Drive + OneDrive (direct connection) ─────────
    var cloudQueue by mutableStateOf(listOf<File>())   // phone files waiting to be uploaded
    var cloudBusy by mutableStateOf<String?>(null)
    var cloudVersion by mutableIntStateOf(0)
    private var googleToken: String? = null
    private var msAccess: String? = null
    private var msExpiry = 0L
    private var msWait: kotlinx.coroutines.CompletableDeferred<String?>? = null
    private var msTabOpen = false
    private var msGotRedirect = false

    fun cachedToken(k: CloudKind): String? = if (k == CloudKind.GDRIVE) googleToken else msAccess

    private var authWait: kotlinx.coroutines.CompletableDeferred<String?>? = null
    private val driveAuthLauncher = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { r ->
        val token = try {
            com.google.android.gms.auth.api.identity.Identity.getAuthorizationClient(this).getAuthorizationResultFromIntent(r.data).accessToken
        } catch (e: Exception) { null }
        authWait?.complete(token); authWait = null
    }

    /** Access token. First time the service asks which account and for permission. */
    suspend fun cloudToken(k: CloudKind, interactive: Boolean = true, forceRefresh: Boolean = false): String? =
        if (k == CloudKind.GDRIVE) googleTokenFor(interactive, forceRefresh) else msToken(interactive, forceRefresh)

    private var photosTok: String? = null

    /** Token for uploading to Google Photos (asks permission the first time) */
    suspend fun photosToken(forceRefresh: Boolean = false): String? {
        if (!forceRefresh) photosTok?.let { return it }
        photosTok = googleTokenFor(true, true, PHOTOS_SCOPE)
        return photosTok
    }

    /** Uploads an album or folder to Google Photos as an album with the same name */
    fun uploadToGooglePhotos(key: String, title: String, items: List<MediaItem>) = uploadToGooglePhotos(listOf(Triple(key, title, items)))

    /** Several albums one after the other, each as its own album in Google Photos */
    fun uploadToGooglePhotos(jobs: List<Triple<String, String, List<MediaItem>>>) {
        if (cloudBusy != null) { toast(this, "העלאה אחרת עדיין רצה"); return }
        lifecycleScope.launch {
            cloudBusy = "מתחבר לגוגל תמונות…"
            var tok = photosToken()
            if (tok == null) { cloudBusy = null; toast(this@MainActivity, "לא התקבל אישור מגוגל תמונות"); return@launch }
            var result = ""
            for ((jn, job) in jobs.withIndex()) {
            val (key, title, items) = job
            val prefix = if (jobs.size > 1) "(${jn + 1}/${jobs.size}) " else ""
            try {
                val run: suspend (String) -> Int = { t ->
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        GPhotos.sync(this@MainActivity, t, key, title, items) { i, n -> cloudBusy = "${prefix}מעלה לגוגל תמונות $i מתוך $n · $title" }
                    }
                }
                val n = try { run(tok!!) } catch (e: GPhotos.Http) {
                    if (e.code != 401) throw e
                    tok = photosToken(true) ?: throw e
                    run(tok!!)
                }
                result = when {
                    key == GPhotos.LIBRARY -> if (n == 0) "הפריטים כבר הועלו לגוגל תמונות" else "הועלו $n פריטים לגוגל תמונות"
                    n == 0 -> "הכל כבר נמצא באלבום \"$title\" בגוגל תמונות"
                    else -> "הועלו $n פריטים לאלבום \"$title\" בגוגל תמונות"
                }
            } catch (e: GPhotos.Http) {
                result = if (e.code == 403) "גוגל סירבה: צריך להפעיל את Photos Library API בפרויקט" else "ההעלאה נכשלה (${e.code})"
                break
            } catch (e: Exception) {
                result = "ההעלאה נעצרה: ${e.message?.take(60) ?: "אין חיבור"} · אפשר להמשיך מאותה נקודה"
                break
            }
            }
            if (jobs.size > 1 && !result.startsWith("ההעלאה") && !result.startsWith("גוגל")) result = "${jobs.size} אלבומים עודכנו בגוגל תמונות"
            cloudBusy = null
            toast(this@MainActivity, result)
        }
    }

    private suspend fun googleTokenFor(interactive: Boolean, forceRefresh: Boolean, scope: String = DRIVE_SCOPE): String? {
        if (!forceRefresh && scope == DRIVE_SCOPE) googleToken?.let { return it }
        val req = com.google.android.gms.auth.api.identity.AuthorizationRequest.builder()
            .setRequestedScopes(listOf(com.google.android.gms.common.api.Scope(scope))).build()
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
        if (token != null && scope == DRIVE_SCOPE) { googleToken = token; CloudKind.GDRIVE.connected = true }
        return token
    }

    private fun saveMs(j: org.json.JSONObject) {
        msAccess = j.getString("access_token")
        msExpiry = System.currentTimeMillis() + j.optLong("expires_in", 3600) * 1000
        j.optString("refresh_token").takeIf { it.isNotBlank() }?.let { Prefs.odRefresh = it }
        CloudKind.ONEDRIVE.connected = true
    }

    private suspend fun msToken(interactive: Boolean, forceRefresh: Boolean): String? {
        if (!forceRefresh && msAccess != null && System.currentTimeMillis() < msExpiry - 60_000) return msAccess
        val rt = Prefs.odRefresh
        if (rt.isNotBlank()) {
            val j = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { try { MsAuth.refresh(rt) } catch (e: Exception) { null } }
            if (j != null && j.has("access_token")) { saveMs(j); return msAccess }
        }
        if (!interactive) return null
        msWait?.let { return it.await() }   // a sign-in is already open — wait for it instead of opening another
        val wait = kotlinx.coroutines.CompletableDeferred<String?>()
        msWait = wait
        val url = android.net.Uri.parse(MsAuth.authUrl())
        try {
            androidx.browser.customtabs.CustomTabsIntent.Builder().setShowTitle(true).build().launchUrl(this, url)
        } catch (e: Exception) {
            try { startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, url)) } catch (_: Exception) { msWait = null; return null }
        }
        msGotRedirect = false
        msTabOpen = true
        return wait.await()
    }

    /** Microsoft sends the browser back to msauth://com.ilan.gallery/…?code=… */
    private fun handleMsRedirect(intent: android.content.Intent?) {
        val d = intent?.data ?: return
        if (d.scheme != "msauth") return
        msTabOpen = false
        msGotRedirect = true
        val code = d.getQueryParameter("code")
        val err = d.getQueryParameter("error_description") ?: d.getQueryParameter("error")
        intent.data = null   // handle once
        val st = d.getQueryParameter("state")
        val verifier = MsAuth.verifierFor(st)
        if (code == null || verifier == null) {
            toast(this, "OneDrive: " + (err?.take(140) ?: if (code == null) "לא התקבל קוד מ-Microsoft" else "ההתחברות פגה — נסה שוב"))
            msWait?.complete(null); msWait = null; return
        }
        lifecycleScope.launch {
            val j = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { try { MsAuth.exchange(code, verifier) } catch (e: Exception) { null } }
            if (j != null && j.has("access_token")) {
                saveMs(j); MsAuth.forget(st)
                if (msWait != null) msWait?.complete(msAccess)
                else { toast(this@MainActivity, "מחובר ל-OneDrive"); refreshAbout(CloudKind.ONEDRIVE); openCloud(CloudKind.ONEDRIVE) }
            }
            else {
                toast(this@MainActivity, "ההתחברות ל-OneDrive נכשלה" + (j?.optString("error_description")?.take(120)?.let { ": $it" } ?: ""))
                msWait?.complete(null)
            }
            msWait = null
        }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleMsRedirect(intent)
        handleMemoriesRedirect(intent)
        handleLink(intent)
    }

    /** Who sent us this intent, when Android tells us (null = unknown, e.g. launcher) */
    private fun referrerPkg(): String? = try { referrer?.host } catch (_: Exception) { null }

    /** Opened from סדר יום (photos of a day/event) or from the monthly clean-up notification.
     *  Stage 3: a known caller that is not סדר יום / ourselves is refused, and every
     *  extra is sanitized — sane date range, short title, shared-storage paths only.
     *  A refused or malformed request says so instead of failing quietly. */
    private fun handleLink(i: android.content.Intent?) {
        if (i == null) return
        val caller = referrerPkg()
        if (i.action == "com.ilan.gallery.SHOW_RANGE") {
            i.action = null
            if (caller == null || caller == "com.ilan.reminders" || caller == packageName) {
                val s = i.getLongExtra("start", 0L); val e = i.getLongExtra("end", 0L)
                val now = System.currentTimeMillis()
                val sane = s in 946_684_800_000L..(now + 5L * 365 * 86_400_000L) &&
                    e > s && e - s <= 5L * 365 * 86_400_000L
                if (sane) {
                    val title = i.getStringExtra("title").orEmpty()
                        .filter { !it.isISOControl() }.trim().take(80)
                    tab = 0; stack = listOf(Screen.Home, Screen.Range(s, e, title))
                } else toast(this, "טווח התאריכים מהיומן לא תקין")
            } else toast(this, "הבקשה לפתיחת תמונות נדחתה")
        }
        if (i.getStringExtra("open") == "cleanup") {
            i.removeExtra("open")
            // only our own monthly-reminder notification opens the clean-up screen
            if (caller == null || caller == packageName) { tab = 0; stack = listOf(Screen.Home, Screen.Cleanup) }
        }
        // our own notification / widget / app shortcuts (launcher: caller == null)
        when (i.getStringExtra("open")) {
            "onthisday", "trash", "search", "vault", "gallery", "places" -> {
                val open = i.getStringExtra("open"); i.removeExtra("open")
                if (caller == null || caller == packageName) {
                    tab = 0
                    stack = when (open) {
                        "onthisday" -> listOf(Screen.Home, Screen.OnThisDay)
                        "trash" -> listOf(Screen.Home, Screen.Trash)
                        "search" -> listOf(Screen.Home, Screen.Search())
                        "vault" -> listOf(Screen.Home, Screen.Vault)
                        "places" -> listOf(Screen.Home, Screen.Places)
                        else -> listOf(Screen.Home)
                    }
                }
            }
        }
        // as the default app for downloads / folders
        if (i.action == android.app.DownloadManager.ACTION_VIEW_DOWNLOADS) {
            i.action = null
            openInFiles(File(FileRepo.root, android.os.Environment.DIRECTORY_DOWNLOADS))
        } else if (i.action == android.content.Intent.ACTION_VIEW && i.type?.let { it.contains("directory") || it == "resource/folder" } == true) {
            val u = i.data; i.action = null
            val path = when {
                u == null -> null
                u.scheme == "file" -> u.path
                else -> try {   // content://…/document/primary%3ADownload%2Fx
                    val id = android.provider.DocumentsContract.getDocumentId(u)
                    if (id.startsWith("primary:")) FileRepo.root.absolutePath + "/" + id.removePrefix("primary:") else null
                } catch (_: Exception) { null }
            }
            // shared storage only — never the app's private data or Android/data|obb
            val dir = path?.let { SharedPaths.allowed(this, File(it)) }?.takeIf { it.isDirectory }
            openInFiles(dir ?: File(FileRepo.root, android.os.Environment.DIRECTORY_DOWNLOADS))
        }
    }

    // ───────── "הזכרונות שלנו" sign-in with Google ─────────
    var memVersion by mutableIntStateOf(0)
    fun memoriesGoogle() {
        val url = android.net.Uri.parse(MemoriesApi.googleUrl())
        try { androidx.browser.customtabs.CustomTabsIntent.Builder().build().launchUrl(this, url) }
        catch (e: Exception) { try { startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, url)) } catch (_: Exception) {} }
    }
    private fun handleMemoriesRedirect(intent: android.content.Intent?) {
        val d = intent?.data ?: return
        if (d.scheme != "com.ilan.gallery" || d.host != "memories") return
        val code = d.getQueryParameter("code")
        if (code == null) { toast(this, d.getQueryParameter("error_description") ?: "ההתחברות בוטלה"); return }
        lifecycleScope.launch {
            val err = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { try { MemoriesApi.exchange(this@MainActivity, code) } catch (e: Exception) { "אין חיבור" } }
            if (err == null) { toast(this@MainActivity, "מחובר ל'הזכרונות שלנו'"); memVersion++ } else toast(this@MainActivity, err)
        }
    }

    suspend fun refreshAbout(k: CloudKind) {
        val a = cloud(k) { t -> k.api.about(t) } ?: return
        k.email = a.email
        k.free = if (a.limit > 0) android.text.format.Formatter.formatShortFileSize(this, a.limit - a.usage) else ""
    }

    fun openCloud(k: CloudKind) { go(Screen.Cloud(k)) }

    /** Forgets the connection in this app only (other apps stay signed in) */
    fun disconnectCloud(k: CloudKind) {
        if (k == CloudKind.GDRIVE) googleToken = null else { msAccess = null; Prefs.odRefresh = "" }
        k.connected = false; k.email = ""; k.free = ""
        toast(this, "${k.title} נותק מהגלריה")
    }

    fun cloudDownload(k: CloudKind, files: List<DriveFile>) {
        val list = files.filter { !it.isFolder }
        if (list.isEmpty()) { toast(this, "אפשר להוריד קבצים, לא תיקיות"); return }
        lifecycleScope.launch {
            cloudBusy = "מוריד ${list.size} קבצים…"
            val dir = android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS).apply { mkdirs() }
            val n = cloud(k) { t ->
                var ok = 0
                for (f in list) {
                    val target = FileRepo.uniqueTarget(dir, k.api.fileName(f))
                    try { k.api.download(t, f, target); FileRepo.scan(this@MainActivity, target.absolutePath); ok++ }
                    catch (e: AuthError) { throw e } catch (_: Exception) { target.delete() }
                }
                ok
            } ?: 0
            cloudBusy = null
            toast(this@MainActivity, if (n == list.size) "נשמר בתיקיית ההורדות" else "הורדו $n מתוך ${list.size}")
            filesVersion++
        }
    }

    fun cloudShare(k: CloudKind, files: List<DriveFile>) {
        if (files.isEmpty()) return
        lifecycleScope.launch {
            cloudBusy = "מכין לשיתוף…"
            val dir = File(cacheDir, "drive").apply { mkdirs() }
            val got = cloud(k) { t -> files.map { f -> File(dir, k.api.fileName(f)).also { k.api.download(t, f, it) } } }
            cloudBusy = null
            if (got != null) FileRepo.share(this@MainActivity, got)
        }
    }

    /** Not-yet-backed-up photos → OneDrive's camera uploads folder */
    fun backupToOneDrive(items: List<MediaItem>) {
        if (cloudBusy != null) { toast(this, "העלאה אחרת עדיין רצה"); return }
        lifecycleScope.launch {
            var done = 0
            cloudBusy = "מתחבר ל-OneDrive…"
            cloud(CloudKind.ONEDRIVE) { t ->
                val folder = Backup.cameraRollId(t)
                for (m in items) {
                    cloudBusy = "מגבה ל-OneDrive ${done + 1} מתוך ${items.size}"
                    try {
                        contentResolver.openInputStream(m.uri)!!.use { CloudKind.ONEDRIVE.api.upload(t, folder, m.name, m.mime.ifBlank { "image/jpeg" }, m.size, it) }
                        Backup.markPaths(this@MainActivity, listOf(m.data)); done++
                    } catch (e: AuthError) { throw e } catch (_: Exception) {}
                }
            }
            cloudBusy = null; Backup.version++
            toast(this@MainActivity, "גובו $done מתוך ${items.size} ל-OneDrive")
        }
    }

    // ───────── locked folder ─────────
    private var afterDelete: (() -> Unit)? = null
    private val deleteLauncher = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { r ->
        if (r.resultCode == RESULT_OK) { afterDelete?.invoke(); reload() }
        afterDelete = null
    }

    /** Copies the photos into the locked folder, then removes them from the gallery */
    fun lockMedia(items: List<MediaItem>, after: () -> Unit = {}) {
        lifecycleScope.launch {
            cloudBusy = "מעביר לתיקייה הנעולה…"
            val copied = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { Vault.addMedia(this@MainActivity, items) }
            cloudBusy = null
            if (copied.isEmpty()) { toast(this@MainActivity, "ההעברה נכשלה"); return@launch }
            // with "all files" access the originals are removed directly; otherwise Android asks once
            val left = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                copied.filter { m -> try { contentResolver.delete(m.uri, null, null) <= 0 } catch (_: Exception) { true } }
            }
            Vault.version++
            if (left.isEmpty()) { toast(this@MainActivity, "${copied.size} פריטים עברו לתיקייה הנעולה"); after(); reload() }
            else try {
                afterDelete = { toast(this@MainActivity, "${copied.size} פריטים עברו לתיקייה הנעולה"); after() }
                deleteLauncher.launch(IntentSenderRequest.Builder(MediaStore.createDeleteRequest(contentResolver, left.map { it.uri }).intentSender).build())
            } catch (_: Exception) { toast(this@MainActivity, "הועתק לתיקייה הנעולה, אבל המקור לא נמחק") }
        }
    }

    fun cloudUploadFiles(k: CloudKind, files: List<File>, folder: String) {
        val list = files.filter { it.isFile }
        if (list.size < files.size) toast(this, "תיקיות לא מועלות — רק קבצים")
        cloudQueue = emptyList()
        if (list.isEmpty()) return
        lifecycleScope.launch {
            var done = 0
            val n = cloud(k) { t ->
                for (f in list) {
                    cloudBusy = "מעלה ${done + 1} מתוך ${list.size}: ${f.name}"
                    f.inputStream().use { k.api.upload(t, folder, f.name, FileRepo.mime(f).let { m -> if (m == "*/*") "application/octet-stream" else m }, f.length(), it) }
                    Backup.markPaths(this@MainActivity, listOf(f.absolutePath))
                    done++
                }
                done
            }
            cloudBusy = null
            toast(this@MainActivity, if (n == list.size) "הועלה ל-${k.title}" else "הועלו $done מתוך ${list.size}")
            cloudVersion++
        }
    }

    private var pickKind = CloudKind.GDRIVE
    private var pickFolder: String = "root"
    private val cloudPicker = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty()) return@registerForActivityResult
        val k = pickKind
        lifecycleScope.launch {
            var done = 0
            val n = cloud(k) { t ->
                for (u in uris) {
                    val (name, size0) = uriSize(this@MainActivity, u)
                    cloudBusy = "מעלה ${done + 1} מתוך ${uris.size}: $name"
                    val mime = contentResolver.getType(u) ?: "application/octet-stream"
                    if (size0 != null) {
                        contentResolver.openInputStream(u)?.use { k.api.upload(t, pickFolder, name, mime, size0, it) }
                    } else {   // size unknown: copy first
                        val tmp = File(cacheDir, "up_$name")
                        contentResolver.openInputStream(u)?.use { i -> tmp.outputStream().use { i.copyTo(it) } }
                        tmp.inputStream().use { k.api.upload(t, pickFolder, name, mime, tmp.length(), it) }
                        tmp.delete()
                    }
                    done++
                }
                done
            }
            cloudBusy = null
            toast(this@MainActivity, if (n == uris.size) "הועלה ל-${k.title}" else "הועלו $done מתוך ${uris.size}")
            cloudVersion++
        }
    }
    fun cloudPickAndUpload(k: CloudKind, folder: String) {
        pickKind = k; pickFolder = folder
        try { cloudPicker.launch(arrayOf("*/*")) } catch (e: Exception) { toast(this, "לא ניתן לפתוח את בוחר הקבצים") }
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
        else { toast(this, "המחיקה בוטלה או שהמערכת סירבה — הפריט נשאר"); reload() }
        afterTrash = null
    }

    // robust deletion of unreadable rows, stage by stage (see trash())
    private var brokenPending: List<MediaItem> = emptyList()
    private var brokenNormal: List<MediaItem> = emptyList()
    private var brokenAfter: (() -> Unit)? = null
    private var brokenStage = 0   // 1 = consent (RecoverableSecurity), 2 = createDeleteRequest
    private var brokenReason = ""
    private val brokenLauncher = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { r ->
        continueBrokenDelete(r.resultCode)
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
        Places.load(this)
        checkPerms()
        if (!hasMedia) requestMedia()
        handleLink(intent)
        handleMsRedirect(intent)   // the app may have been restarted while the browser was open
        setContent {
            AppTheme {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { Root(this) }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (msTabOpen) {   // came back from the browser without a sign-in result
            msTabOpen = false
            lifecycleScope.launch {
                kotlinx.coroutines.delay(2500)
                if (!msGotRedirect) { toast(this@MainActivity, "OneDrive: לא התקבלה תשובה מ-Microsoft"); msWait?.complete(null); msWait = null }
            }
        }
        resumeTick++
        checkPerms()
        if (hasMedia) onMediaReady()
        FileRepo.resumeApk(this)   // back from "install unknown apps" → continue installing
    }

    override fun onStop() {
        super.onStop()
        // the locked folder closes as soon as the app goes to the background
        if (Vault.unlocked && !isChangingConfigurations) {
            Vault.unlocked = false
            if (stack.any { it is Screen.Vault }) stack = stack.takeWhile { it !is Screen.Vault }.ifEmpty { listOf(Screen.Home) }
        }
    }

    override fun onDestroy() {
        if (observing) contentResolver.unregisterContentObserver(observer)
        super.onDestroy()
    }

    private var askedLocation = false
    private val locationPerm = registerForActivityResult(ActivityResultContracts.RequestPermission()) { AnalyzeWorker.start(this) }

    private fun onMediaReady() {
        if (!askedLocation && !granted(Manifest.permission.ACCESS_MEDIA_LOCATION)) {
            askedLocation = true
            try { locationPerm.launch(Manifest.permission.ACCESS_MEDIA_LOCATION) } catch (_: Exception) {}
        }
        if (!observing) {
            contentResolver.registerContentObserver(MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL), true, observer)
            observing = true
        }
        reload()
        lifecycleScope.launch {
            // sorting made no progress since the last time the app was opened → start it again
            delay(4000)
            val (done, total) = Repo.analysisProgress()
            val sp = getSharedPreferences("guard", MODE_PRIVATE)
            if (done < total && done == sp.getInt("last_done", -1)) AnalyzeWorker.restart(this@MainActivity) else AnalyzeWorker.start(this@MainActivity)
            sp.edit().putInt("last_done", done).apply()
            GPhotosWorker.schedule(this@MainActivity, 10)
            CleanupReminder.schedule(this@MainActivity)
            OnThisDayWorker.schedule(this@MainActivity)
        }
    }

    // Stage 3: calendar / notification permissions are asked in context
    // (trips row, settings switches), not together on first launch.

    fun reload(delayMs: Long = 0) {
        reloadJob?.cancel()
        reloadJob = lifecycleScope.launch {
            if (delayMs > 0) delay(delayMs)
            try { Repo.reload(this@MainActivity) } catch (_: SecurityException) {}
            try { People.reload(this@MainActivity) } catch (_: Exception) {}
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
            Build.VERSION.SDK_INT >= 34 -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED, Manifest.permission.ACCESS_MEDIA_LOCATION)
            Build.VERSION.SDK_INT >= 33 -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.ACCESS_MEDIA_LOCATION)
            else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.ACCESS_MEDIA_LOCATION)
        }
        permLauncher.launch(perms)
    }

    /** A row whose file cannot actually be read/decoded — pending, empty,
     *  missing, or corrupt with a plausible size (Coil fails on it too).
     *  Such rows get the robust deletion path, not the trash request. */
    private fun looksBroken(m: MediaItem): Boolean {
        if (m.unreadable) return true
        return try {
            val stream = contentResolver.openInputStream(m.uri) ?: return true
            stream.use { input ->
                if (m.isVideo) {
                    val r = MediaMetadataRetriever()
                    try {
                        r.setDataSource(this, m.uri)
                        r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION) == null &&
                            r.getFrameAtTime(0) == null
                    } catch (_: Exception) { true } finally { try { r.release() } catch (_: Exception) {} }
                } else {
                    val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeStream(input, null, opts)
                    opts.outWidth <= 0 || opts.outHeight <= 0
                }
            }
        } catch (_: Exception) { true }
    }

    private fun rowExists(m: MediaItem): Boolean = try {
        contentResolver.query(m.uri, arrayOf(android.provider.BaseColumns._ID), null, null, null)
            ?.use { it.moveToFirst() } ?: false
    } catch (_: Exception) { false }

    /** Direct row deletion, every route: item URI, then the Files
     *  collection by id, then the file itself when all-files access is on.
     *  Returns (removed, consentIntentSender, exactReason). */
    private fun tryDeleteRow(m: MediaItem): Triple<Boolean, android.content.IntentSender?, String> {
        var reason = ""
        try {
            if (contentResolver.delete(m.uri, null, null) > 0) return Triple(true, null, "")
            reason = "המערכת החזירה 0 שורות נמחקו"
        } catch (e: RecoverableSecurityException) {
            return Triple(false, e.userAction.actionIntent.intentSender,
                "נדרש אישור מערכת: ${e.message ?: ""}")
        } catch (e: Exception) {
            reason = "${e.javaClass.simpleName}: ${e.message ?: ""}"
        }
        // Files collection by id (orphan rows sometimes only die this way)
        try {
            val files = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL)
            if (contentResolver.delete(files, "${android.provider.BaseColumns._ID}=?",
                    arrayOf(m.id.toString())) > 0) return Triple(true, null, "")
        } catch (e: RecoverableSecurityException) {
            return Triple(false, e.userAction.actionIntent.intentSender,
                "נדרש אישור מערכת: ${e.message ?: ""}")
        } catch (e: Exception) {
            reason += " | Files: ${e.javaClass.simpleName}: ${e.message ?: ""}"
        }
        // the file itself, when all-files access is granted
        if (m.data.isNotBlank() && Environment.isExternalStorageManager()) {
            try {
                val f = File(m.data)
                if (!f.exists() || f.delete()) {
                    try { contentResolver.delete(m.uri, null, null) } catch (_: Exception) {}
                    if (!rowExists(m)) return Triple(true, null, "")
                    reason += " | הקובץ נמחק אבל הרשומה נשארה"
                } else reason += " | מחיקת הקובץ ${m.data} נכשלה"
            } catch (e: Exception) {
                reason += " | קובץ: ${e.javaClass.simpleName}: ${e.message ?: ""}"
            }
        }
        return Triple(!rowExists(m), null, reason)
    }

    private fun finishBrokenDelete() {
        val normal = brokenNormal; val after = brokenAfter
        brokenPending = emptyList(); brokenNormal = emptyList(); brokenAfter = null; brokenStage = 0
        if (normal.isEmpty()) { after?.invoke(); reload() }
        else trashNormal(normal, after ?: {})
    }

    /** After a consent/delete-request round: verify, escalate, or report
     *  the exact reason the row is still there. */
    private fun continueBrokenDelete(resultCode: Int) {
        lifecycleScope.launch {
            val left = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                brokenPending.filter { rowExists(it) }
            }
            if (left.isEmpty()) {
                toast(this@MainActivity, "הרשומה הלא־קריאה נמחקה")
                finishBrokenDelete(); return@launch
            }
            if (brokenStage == 1) {
                // consent round did not remove it: system delete request
                brokenPending = left; brokenStage = 2
                try {
                    val pi = MediaStore.createDeleteRequest(contentResolver, left.map { it.uri })
                    brokenLauncher.launch(IntentSenderRequest.Builder(pi.intentSender).build())
                    return@launch
                } catch (e: Exception) {
                    brokenReason = "בקשת מחיקה של המערכת נכשלה: ${e.javaClass.simpleName}: ${e.message ?: ""}"
                }
            }
            // last resort: file + row again, then report exactly
            val still = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                left.map { m -> m to tryDeleteRow(m) }.filter { !it.second.first }
            }
            if (still.isEmpty()) toast(this@MainActivity, "הרשומה הלא־קריאה נמחקה")
            else {
                val why = when {
                    resultCode != RESULT_OK -> "האישור במערכת בוטל או נדחה"
                    brokenReason.isNotBlank() -> brokenReason
                    else -> still.first().second.third.ifBlank { "המערכת אישרה אבל הרשומה נשארה" }
                }
                toast(this@MainActivity,
                    "לא ניתן למחוק את ${still.first().first.name}: $why")
            }
            finishBrokenDelete()
        }
    }

    private fun trashNormal(items: List<MediaItem>, after: () -> Unit) {
        try {
            val pi = MediaStore.createTrashRequest(contentResolver, items.map { it.uri }, true)
            afterTrash = after
            trashLauncher.launch(IntentSenderRequest.Builder(pi.intentSender).build())
        } catch (e: Exception) {
            try {
                val pi = MediaStore.createDeleteRequest(contentResolver, items.map { it.uri })
                afterTrash = after
                trashLauncher.launch(IntentSenderRequest.Builder(pi.intentSender).build())
            } catch (e2: Exception) {
                toast(this, "המערכת סירבה למחוק: ${e2.javaClass.simpleName}: ${e2.message ?: e.message ?: "סיבה לא ידועה"}")
                reload()
            }
        }
    }

    /**
     * Moves photos to the phone's recycle bin (Android asks for
     * confirmation). Unreadable rows — pending/empty/missing, and also
     * corrupt files with a normal size that Coil cannot decode — often
     * cannot be trashed, so they take a robust path, in order: direct
     * row deletion (item URI, Files collection, the file itself with
     * all-files access); system consent when Android demands it
     * (RecoverableSecurityException); a system delete request; and
     * verification after every round. Every failure is reported with the
     * system's exact reason, never silently and never generically.
     */
    fun trash(items: List<MediaItem>, after: () -> Unit = {}) {
        if (items.isEmpty()) return
        lifecycleScope.launch {
            val (broken, normal) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                items.partition { looksBroken(it) }
            }
            if (broken.isEmpty()) { trashNormal(normal, after); return@launch }
            val results = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                broken.map { m -> m to tryDeleteRow(m) }
            }
            val removed = results.count { it.second.first }
            if (removed > 0) toast(this@MainActivity,
                if (removed == 1) "הרשומה הלא־קריאה נמחקה" else "$removed רשומות לא־קריאות נמחקו")
            val left = results.filter { !it.second.first }
            if (left.isEmpty()) {
                if (normal.isEmpty()) { after(); reload() } else trashNormal(normal, after)
                return@launch
            }
            brokenPending = left.map { it.first }
            brokenNormal = normal
            brokenAfter = after
            brokenReason = left.first().second.third
            val consent = left.firstNotNullOfOrNull { it.second.second }
            try {
                if (consent != null) {
                    brokenStage = 1
                    brokenLauncher.launch(IntentSenderRequest.Builder(consent).build())
                } else {
                    brokenStage = 2
                    val pi = MediaStore.createDeleteRequest(contentResolver, brokenPending.map { it.uri })
                    brokenLauncher.launch(IntentSenderRequest.Builder(pi.intentSender).build())
                }
            } catch (e: Exception) {
                toast(this@MainActivity,
                    "לא ניתן למחוק את ${brokenPending.first().name}: ${e.javaClass.simpleName}: ${e.message ?: brokenReason}")
                finishBrokenDelete()
            }
        }
    }
}

@Composable
fun Root(act: MainActivity) {
    if (!act.hasMedia) { PermissionScreen { act.requestMedia() }; return }
    BackHandler(enabled = act.stack.size > 1) { act.back() }
    val busy = act.cloudBusy
    val top0 = act.stack.last()
    Box(Modifier.fillMaxSize()) {
    when (val top = top0) {
        Screen.Home -> HomeTabs(act)
        is Screen.Viewer -> ViewerScreen(act, top)
        is Screen.AlbumView -> AlbumScreen(act, top)
        is Screen.Bucket -> BucketScreen(act, top)
        is Screen.Cloud -> CloudScreen(act, top.kind)
        is Screen.Search -> SearchScreen(act, top)
        is Screen.Event -> EventScreen(act, top)
        Screen.Cleanup -> CleanupScreen(act, Screen.Cleanup)
        Screen.People -> PeopleScreen(act)
        is Screen.Editor -> EditorScreen(act, top)
        is Screen.Range -> RangeScreen(act, top)
        Screen.Vault -> VaultScreen(act)
        Screen.Backup -> BackupScreen(act)
        Screen.Trash -> TrashScreen(act)
        Screen.OnThisDay -> OnThisDayScreen(act)
        is Screen.Slideshow -> SlideshowScreen(act, top)
        Screen.Places -> PlacesScreen(act)
        is Screen.Place -> PlaceScreen(act, top)
        is Screen.VideoEdit -> VideoEditScreen(act, top)
        is Screen.PersonView -> PersonScreen(act, top)
    }
    BottomActionsHost(Modifier.align(Alignment.BottomCenter))
    // progress of long uploads, on every screen
    if (busy != null && top0 !is Screen.Cloud) Column(
        Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding().padding(start = 12.dp, end = 12.dp, bottom = 84.dp)
            .clip(androidx.compose.foundation.shape.RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.inverseSurface).padding(12.dp)
    ) {
        Text(busy, fontSize = 13.sp, color = MaterialTheme.colorScheme.inverseOnSurface, maxLines = 1)
        androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 6.dp))
    }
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
        Text("התמונות והקבצים שלי", fontSize = 26.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        Text(
            "כדי להציג ולסדר את התמונות והסרטונים צריך גישה אליהם.\nהמיון נעשה בטלפון, ותמונות לא נשלחות החוצה בלי שתבחר. שמות מקומות מגיעים משירות המערכת.",
            textAlign = TextAlign.Center, color = Muted,
        )
        Spacer(Modifier.height(24.dp))
        Button(onClick = onAsk) { Text("אישור גישה לתמונות") }
    }
}
