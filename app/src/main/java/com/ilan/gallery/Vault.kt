package com.ilan.gallery

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.CancellationSignal
import android.provider.MediaStore
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

// ───────────────────────── locked folder ─────────────────────────

/** Photos and files moved here live only inside the app (no gallery, no other app sees them) and open with a fingerprint. */
object Vault {
    var version by mutableIntStateOf(0)
    var unlocked by mutableStateOf(false)

    fun dir(c: Context) = File(c.filesDir, "vault").apply { mkdirs() }
    private fun meta(c: Context) = c.getSharedPreferences("vault", Context.MODE_PRIVATE)

    fun files(c: Context): List<File> = (dir(c).listFiles()?.toList() ?: emptyList()).filter { it.isFile }.sortedByDescending { it.lastModified() }

    /** original folder + date, to put the file back where it was */
    private fun remember(c: Context, f: File, relPath: String, date: Long) {
        meta(c).edit().putString(f.name, JSONObject().put("p", relPath).put("d", date).toString()).apply()
    }

    fun displayName(f: File) = f.name.substringAfter("__")

    private fun target(c: Context, name: String): File {
        var f = File(dir(c), "${System.currentTimeMillis()}__$name")
        var i = 1
        while (f.exists()) f = File(dir(c), "${System.currentTimeMillis()}_${i++}__$name")
        return f
    }

    /** Copies media into the vault. Returns the items copied (the originals still need deleting). */
    fun addMedia(c: Context, items: List<MediaItem>): List<MediaItem> = items.filter { m ->
        try {
            val f = target(c, m.name)
            c.contentResolver.openInputStream(m.uri)!!.use { i -> f.outputStream().use { i.copyTo(it) } }
            f.setLastModified(m.date)
            remember(c, f, m.path, m.date); true
        } catch (_: Exception) { false }
    }

    fun addFiles(c: Context, files: List<File>): Int = files.count { src ->
        try {
            val f = target(c, src.name)
            src.inputStream().use { i -> f.outputStream().use { i.copyTo(it) } }
            f.setLastModified(src.lastModified())
            remember(c, f, src.parentFile?.absolutePath?.removePrefix(FileRepo.root.absolutePath + "/")?.plus("/") ?: "Download/", src.lastModified())
            if (src.delete()) { FileRepo.scan(c, src.absolutePath); true } else { f.delete(); false }
        } catch (_: Exception) { false }
    }

    /** Puts a file back into the phone's storage (photos to their folder, other files to Download) */
    fun restore(c: Context, f: File): Boolean = try {
        val m = meta(c).getString(f.name, null)?.let { JSONObject(it) }
        val name = displayName(f)
        val mime = FileRepo.mime(f).let { if (it == "*/*") "application/octet-stream" else it }
        val media = mime.startsWith("image/") || mime.startsWith("video/")
        val rel = m?.optString("p")?.ifBlank { null } ?: if (media) "Pictures/" else "Download/"
        val coll = when {
            mime.startsWith("image/") -> MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            mime.startsWith("video/") -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            else -> MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL)
        }
        fun insert(path: String) = c.contentResolver.insert(coll, ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name); put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, path); put(MediaStore.MediaColumns.IS_PENDING, 1)
            if (media && m != null) put(MediaStore.MediaColumns.DATE_TAKEN, m.optLong("d"))
        })
        val uri = (try { insert(rel) } catch (_: Exception) { null }) ?: insert(if (media) "Pictures/Restored/" else "Download/")!!
        c.contentResolver.openOutputStream(uri)!!.use { o -> f.inputStream().use { it.copyTo(o) } }
        c.contentResolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        f.delete(); meta(c).edit().remove(f.name).apply(); true
    } catch (_: Exception) { false }

    fun delete(c: Context, f: File) { f.delete(); meta(c).edit().remove(f.name).apply() }

    fun canLock(c: Context) = c.getSystemService(BiometricManager::class.java)
        .canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.DEVICE_CREDENTIAL) == BiometricManager.BIOMETRIC_SUCCESS

    /** Fingerprint / face, or the phone's PIN as a fallback */
    fun unlock(act: MainActivity, onResult: (Boolean) -> Unit) {
        if (!canLock(act)) { toast(act, "צריך להגדיר בטלפון נעילת מסך (טביעת אצבע או קוד)"); onResult(false); return }
        val p = BiometricPrompt.Builder(act).setTitle("התיקייה הנעולה").setSubtitle("גלריה+")
            .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.DEVICE_CREDENTIAL).build()
        p.authenticate(CancellationSignal(), act.mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(r: BiometricPrompt.AuthenticationResult) { unlocked = true; onResult(true) }
            override fun onAuthenticationError(code: Int, s: CharSequence) { onResult(false) }
        })
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun VaultScreen(act: MainActivity) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var asking by remember { mutableStateOf(false) }
    LaunchedEffect(Vault.unlocked) {
        if (!Vault.unlocked && !asking) { asking = true; Vault.unlock(act) { ok -> asking = false; if (!ok) act.back() } }
    }
    if (!Vault.unlocked) {
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background), contentAlignment = Alignment.Center) { Text("🔒", fontSize = 64.sp) }
        return
    }
    val files = remember(Vault.version) { Vault.files(ctx) }
    var selected by remember { mutableStateOf(setOf<String>()) }
    var viewing by remember { mutableStateOf<Int?>(null) }
    var delAsk by remember { mutableStateOf(false) }
    BackHandler(selected.isNotEmpty()) { selected = emptySet() }
    val sel = files.filter { it.name in selected }
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).statusBarsPadding().navigationBarsPadding()) {
        if (selected.isEmpty()) TopBar("🔒 תיקייה נעולה", "${files.size} פריטים · רק באפליקציה הזו", onBack = { act.back() })
        else SelectionBar(sel.size, null, onClear = { selected = emptySet() }, onAll = { selected = files.map { it.name }.toSet() }) {
            BarAction("🔓", "הוצאה") {
                scope.launch {
                    val n = withContext(Dispatchers.IO) { sel.count { Vault.restore(ctx, it) } }
                    toast(ctx, "$n פריטים הוחזרו לטלפון"); selected = emptySet(); Vault.version++; act.reload(1000)
                }
            }
            BarAction("📤", "שיתוף") {
                val uris = ArrayList(sel.map { androidx.core.content.FileProvider.getUriForFile(ctx, ctx.packageName + ".files", it) })
                ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND_MULTIPLE).setType("*/*")
                    .putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "שיתוף"))
            }
            BarAction("🗑️", "מחיקה") { delAsk = true }
        }
        if (files.isEmpty()) Text("אין כאן כלום עדיין.\nבגלריה או בקבצים: בוחרים ← 🔒 לנעולה. הפריטים יוצאים מהגלריה ונשמרים רק כאן.",
            color = Muted, modifier = Modifier.padding(24.dp))
        LazyVerticalGrid(GridCells.Fixed(3), Modifier.fillMaxSize(), contentPadding = PaddingValues(2.dp)) {
            items(files, key = { it.name }) { f ->
                val isMedia = FileRepo.mime(f).let { it.startsWith("image/") || it.startsWith("video/") }
                Box(Modifier.padding(2.dp).aspectRatio(1f).background(CardBg).combinedClickable(
                    onClick = { if (selected.isNotEmpty()) selected = if (f.name in selected) selected - f.name else selected + f.name else viewing = files.indexOf(f) },
                    onLongClick = { selected = selected + f.name })) {
                    if (isMedia) AsyncImage(f, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                    else Column(Modifier.fillMaxSize().padding(6.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                        Text("📄", fontSize = 30.sp); Text(Vault.displayName(f), fontSize = 11.sp, maxLines = 2)
                    }
                    if (FileRepo.mime(f).startsWith("video/")) Text("▶", color = Color.White, modifier = Modifier.align(Alignment.Center))
                    if (selected.isNotEmpty()) Box(Modifier.align(Alignment.TopEnd).padding(6.dp)) { SelectDot(f.name in selected, 22.dp) }
                }
            }
        }
    }
    if (delAsk) ConfirmDialog("למחוק לצמיתות?", "${sel.size} פריטים יימחקו ולא יהיה אפשר לשחזר אותם.", "מחיקה", onDismiss = { delAsk = false }) {
        sel.forEach { Vault.delete(ctx, it) }; delAsk = false; selected = emptySet(); Vault.version++
    }
    viewing?.let { start ->
        androidx.compose.ui.window.Dialog({ viewing = null }, androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
            val pager = rememberPagerState(initialPage = start.coerceIn(0, (files.size - 1).coerceAtLeast(0))) { files.size }
            Box(Modifier.fillMaxSize().background(Color.Black)) {
                HorizontalPager(pager, Modifier.fillMaxSize()) { i ->
                    val f = files[i]
                    val mime = FileRepo.mime(f)
                    if (mime.startsWith("image/")) AsyncImage(f, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                    else Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                        if (mime.startsWith("video/")) AsyncImage(f, null, Modifier.fillMaxWidth().weight(1f, false), contentScale = ContentScale.Fit)
                        Text(Vault.displayName(f), color = Color.White, modifier = Modifier.padding(12.dp))
                        Button(onClick = {
                            val u = androidx.core.content.FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)
                            try { ctx.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(u, mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) }
                            catch (_: Exception) { toast(ctx, "אין אפליקציה שפותחת את הקובץ") }
                        }) { Text("פתיחה") }
                    }
                }
                TextButton(onClick = { viewing = null }, modifier = Modifier.align(Alignment.TopStart).statusBarsPadding().padding(8.dp)) { Text("✕", color = Color.White, fontSize = 22.sp) }
            }
        }
    }
}

// ───────────────────────── favourites ─────────────────────────

object Favorites {
    private const val NAME = "❤️ מועדפים"

    fun album(): Album? = Repo.albums.firstOrNull { it.id == Prefs.favAlbum }

    fun isFav(id: Long) = album()?.itemIds?.contains(id) == true

    /** Adds (or, when all are already favourites, removes) — the album is created and pinned the first time */
    suspend fun toggle(c: Context, ids: Collection<Long>): Boolean {
        val db = Db.get(c)
        var a = album()
        val add = a == null || !ids.all { it in a!!.itemIds }
        withContext(Dispatchers.IO) {
            if (a == null) {
                val id = db.createAlbum(NAME); Prefs.favAlbum = id
                Prefs.pin(listOf("a:$id"))
            }
            if (add) db.addToAlbum(Prefs.favAlbum, ids) else db.removeFromAlbum(Prefs.favAlbum, ids)
        }
        Repo.reloadAlbums(c)
        return add
    }
}
