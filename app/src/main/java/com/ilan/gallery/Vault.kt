package com.ilan.gallery

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.CancellationSignal
import android.provider.MediaStore
import android.view.WindowManager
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
import coil3.compose.AsyncImage
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.security.SecureRandom

// ───────────────────────── locked folder ─────────────────────────

/**
 * Photos and files moved here live only inside the app, encrypted at rest
 * (stage 2: AES-256-GCM, KeyStore key — see AppCrypto), and open with a
 * fingerprint. On disk a vault file has a random name (only the extension
 * shows); the original name/folder/date live in encrypted metadata.
 * Viewing decrypts to memory; sharing/opening decrypts to a private cache
 * temp that is cleaned up afterwards. Nothing plaintext is cached on disk
 * permanently, and Coil disk/memory caches are disabled for vault images.
 */
object Vault {
    var version by mutableIntStateOf(0)
    var unlocked by mutableStateOf(false)

    fun dir(c: Context) = File(c.filesDir, "vault").apply { mkdirs() }
    private fun meta(c: Context) = c.getSharedPreferences("vault", Context.MODE_PRIVATE)
    private val random = SecureRandom()

    fun files(c: Context): List<File> = (dir(c).listFiles()?.toList() ?: emptyList())
        .filter { it.isFile && !it.name.endsWith(".tmp-enc") }.sortedByDescending { it.lastModified() }

    /** Original name + folder + date, stored encrypted, to put the file back where it was */
    private fun remember(c: Context, f: File, name: String, relPath: String, date: Long) {
        val json = JSONObject().put("n", name).put("p", relPath).put("d", date).toString()
        meta(c).edit().putString(f.name, AppCrypto.encryptString(AppCrypto.VAULT, json)).apply()
    }

    private fun readMeta(c: Context, f: File): JSONObject? {
        val raw = meta(c).getString(f.name, null) ?: return null
        return try {
            // pre-stage-2 metadata was plain JSON; new metadata is encrypted
            JSONObject(if (raw.startsWith("{")) raw else AppCrypto.decryptString(AppCrypto.VAULT, raw) ?: return null)
        } catch (_: Exception) { null }
    }

    /** Stage 5: vault metadata for data export — names/folders/dates only,
     *  never file contents. Import applies it only to files that exist here. */
    fun exportMeta(c: Context): org.json.JSONArray {
        val out = org.json.JSONArray()
        for (f in files(c)) {
            val m = readMeta(c, f)
            out.put(org.json.JSONObject().put("file", f.name)
                .put("name", m?.optString("n") ?: displayName(c, f))
                .put("path", m?.optString("p") ?: "")
                .put("date", m?.optLong("d") ?: f.lastModified()))
        }
        return out
    }

    fun importMeta(c: Context, arr: org.json.JSONArray) {
        val existing = files(c).map { it.name }.toSet()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val file = o.optString("file")
            if (file !in existing) continue
            remember(c, File(dir(c), file), o.optString("name"), o.optString("path"), o.optLong("date"))
        }
        version++
    }

    fun displayName(c: Context, f: File): String =
        readMeta(c, f)?.optString("n")?.ifBlank { null } ?: f.name.substringAfter("__", f.name)

    private fun target(c: Context, name: String): File {
        val ext = name.substringAfterLast('.', "").lowercase().filter { it.isLetterOrDigit() }.take(10)
        while (true) {
            val suffix = ByteArray(4).also { random.nextBytes(it) }.joinToString("") { "%02x".format(it) }
            val f = File(dir(c), "${System.currentTimeMillis()}_$suffix" + if (ext.isEmpty()) "" else ".$ext")
            if (!f.exists()) return f
        }
    }

    private fun encryptInto(c: Context, input: java.io.InputStream, f: File) {
        val fos = FileOutputStream(f)
        fos.use { out ->
            input.use { AppCrypto.encryptStream(AppCrypto.key(AppCrypto.VAULT), AppCrypto.VAULT, it, out) }
            out.fd.sync()
        }
    }

    /** Copies media into the vault, encrypted. Returns the items copied (the originals still need deleting). */
    fun addMedia(c: Context, items: List<MediaItem>): List<MediaItem> = items.filter { m ->
        val f = target(c, m.name)
        try {
            encryptInto(c, c.contentResolver.openInputStream(m.uri)!!, f)
            f.setLastModified(m.date)
            remember(c, f, m.name, m.path, m.date); true
        } catch (_: Exception) { f.delete(); false }
    }

    fun addFiles(c: Context, files: List<File>): Int = files.count { src ->
        val f = target(c, src.name)
        try {
            encryptInto(c, src.inputStream(), f)
            f.setLastModified(src.lastModified())
            remember(c, f, src.name,
                src.parentFile?.absolutePath?.removePrefix(FileRepo.root.absolutePath + "/")?.plus("/") ?: "Download/",
                src.lastModified())
            if (src.delete()) { FileRepo.scan(c, src.absolutePath); true } else { f.delete(); meta(c).edit().remove(f.name).apply(); false }
        } catch (_: Exception) { f.delete(); meta(c).edit().remove(f.name).apply(); false }
    }

    /** Puts a file back into the phone's storage, decrypted (photos to their folder, other files to Download) */
    fun restore(c: Context, f: File): Boolean {
        var uri: android.net.Uri? = null
        return try {
            val m = readMeta(c, f)
            val name = displayName(c, f)
            val mime = FileRepo.mime(File(name)).let { if (it == "*/*") "application/octet-stream" else it }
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
            uri = (try { insert(rel) } catch (_: Exception) { null }) ?: insert(if (media) "Pictures/Restored/" else "Download/")!!
            c.contentResolver.openOutputStream(uri)!!.use { o ->
                f.inputStream().use { AppCrypto.decryptStream(AppCrypto.key(AppCrypto.VAULT), AppCrypto.VAULT, it, o) }
            }
            c.contentResolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            f.delete(); meta(c).edit().remove(f.name).apply(); true
        } catch (_: Exception) {
            // never leave a half-written pending file behind; the vault copy stays
            uri?.let { try { c.contentResolver.delete(it, null, null) } catch (_: Exception) {} }
            false
        }
    }

    fun delete(c: Context, f: File) { f.delete(); meta(c).edit().remove(f.name).apply() }

    /** Decrypted bytes for viewing an image — memory only, nothing touches disk. */
    fun decryptedBytes(c: Context, f: File): ByteArray? = try {
        val out = java.io.ByteArrayOutputStream()
        f.inputStream().use { AppCrypto.decryptStream(AppCrypto.key(AppCrypto.VAULT), AppCrypto.VAULT, it, out) }
        out.toByteArray()
    } catch (_: Exception) { null }

    /**
     * Decrypts to a private cache temp for sharing/opening in another app.
     * Temps live under cache/share/vault-* and are deleted by cleanupTemps
     * (viewer temps immediately on close; share temps after an hour, since
     * the receiving app may still be reading).
     */
    fun decryptToTemp(c: Context, f: File): File? = try {
        val dir = File(File(c.cacheDir, "share"), "vault-${System.currentTimeMillis()}-${f.name.hashCode()}").apply { mkdirs() }
        val out = File(dir, displayName(c, f).replace('/', '_').ifBlank { "file" })
        FileOutputStream(out).use { o ->
            f.inputStream().use { AppCrypto.decryptStream(AppCrypto.key(AppCrypto.VAULT), AppCrypto.VAULT, it, o) }
        }
        out
    } catch (_: Exception) { null }

    fun cleanupTemps(c: Context, maxAgeMs: Long) {
        val share = File(c.cacheDir, "share")
        share.listFiles()?.filter { it.name.startsWith("vault-") && System.currentTimeMillis() - it.lastModified() > maxAgeMs }
            ?.forEach { it.deleteRecursively() }
    }

    private fun hashOf(c: Context, f: File, decrypt: Boolean): String {
        val md = MessageDigest.getInstance("SHA-256")
        val sink = object : java.io.OutputStream() {
            override fun write(b: Int) = md.update(b.toByte())
            override fun write(b: ByteArray, off: Int, len: Int) = md.update(b, off, len)
        }
        f.inputStream().use { input ->
            if (decrypt) AppCrypto.decryptStream(AppCrypto.key(AppCrypto.VAULT), AppCrypto.VAULT, input, sink)
            else input.copyTo(sink)
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    /**
     * Encrypts one plaintext vault file in place, safely: encrypt to a temp
     * file in the same folder, fsync, verify by decrypting the temp and
     * comparing hashes with the original, then atomically replace. A crash
     * or failure at any point leaves the original plaintext file intact
     * (the temp is cleaned on the next migration run).
     */
    private fun encryptInPlace(c: Context, f: File): Boolean {
        val tmp = File(f.parentFile, f.name + ".tmp-enc")
        val modified = f.lastModified()
        return try {
            val before = hashOf(c, f, decrypt = false)
            encryptInto(c, f.inputStream(), tmp)
            check(hashOf(c, tmp, decrypt = true) == before) { "verify failed" }
            try {
                Files.move(tmp.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            } catch (_: Exception) {
                Files.move(tmp.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
            f.setLastModified(modified)
            true
        } catch (_: Exception) { tmp.delete(); false }
    }

    /**
     * Stage 2 migration, idempotent and safe to run on every app start:
     * encrypts pre-stage-2 plaintext files, renames legacy
     * "<time>__<original name>" files to random names, and rewrites plain
     * metadata encrypted. New metadata is written before the rename, so a
     * crash mid-step loses at most the display name, never the file.
     * Returns how many files changed.
     */
    @Synchronized
    fun migrate(c: Context): Int {
        var changed = 0
        dir(c).listFiles()?.filter { it.name.endsWith(".tmp-enc") }?.forEach { it.delete() }
        cleanupTemps(c, 60 * 60 * 1000L)
        for (f in files(c)) {
            try {
                val legacyName = f.name.contains("__")
                val plainMeta = meta(c).getString(f.name, null)?.startsWith("{") == true
                if (!legacyName && !plainMeta && AppCrypto.isEncrypted(f)) continue
                val m = readMeta(c, f)
                val name = m?.optString("n")?.ifBlank { null } ?: f.name.substringAfter("__", f.name)
                val rel = m?.optString("p")?.ifBlank { null } ?: "Pictures/"
                val date = m?.optLong("d")?.takeIf { it > 0 } ?: f.lastModified()
                if (!AppCrypto.isEncrypted(f) && !encryptInPlace(c, f)) continue
                if (legacyName) {
                    val nf = target(c, name)
                    remember(c, nf, name, rel, date)
                    val modified = f.lastModified()
                    Files.move(f.toPath(), nf.toPath())
                    nf.setLastModified(modified)
                    meta(c).edit().remove(f.name).apply()
                } else if (plainMeta) {
                    remember(c, f, name, rel, date)
                }
                changed++
            } catch (_: Exception) { /* leave this file for the next run */ }
        }
        return changed
    }

    /** Pick the authenticator combo this device actually supports: strong
     *  biometric + PIN first, then weak biometric + PIN (some Samsung
     *  devices enrol the fingerprint as weak). Returns the combo to use,
     *  or null plus the canAuthenticate result codes for diagnosis. */
    private fun authenticatorChoice(c: Context): Pair<Int?, String> {
        val bm = c.getSystemService(BiometricManager::class.java)
        val strong = BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.DEVICE_CREDENTIAL
        val strongResult = bm.canAuthenticate(strong)
        if (strongResult == BiometricManager.BIOMETRIC_SUCCESS) return strong to ""
        val weak = BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL
        val weakResult = bm.canAuthenticate(weak)
        if (weakResult == BiometricManager.BIOMETRIC_SUCCESS) return weak to ""
        return null to "strong=$strongResult, weak=$weakResult"
    }

    fun canLock(c: Context): Boolean = try {
        authenticatorChoice(c).first != null
    } catch (_: Exception) { false }

    /** Fingerprint / face, or the phone's PIN as a fallback. Never throws:
     *  any failure is reported via onResult(false) + a toast with the reason,
     *  so the caller can stay on the lock screen and offer a retry. */
    fun unlock(act: MainActivity, onResult: (Boolean) -> Unit) {
        try {
            val (authenticators, diag) = authenticatorChoice(act)
            if (authenticators == null) {
                toast(act, "לא ניתן לפתוח בטביעת אצבע או בקוד ($diag). ודא שמוגדרת בטלפון נעילת מסך עם טביעה או קוד")
                onResult(false); return
            }
            val p = BiometricPrompt.Builder(act).setTitle("התיקייה הנעולה").setSubtitle("גלריה+")
                .setAllowedAuthenticators(authenticators).build()
            p.authenticate(CancellationSignal(), act.mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(r: BiometricPrompt.AuthenticationResult) { unlocked = true; onResult(true) }
                override fun onAuthenticationError(code: Int, s: CharSequence) {
                    // user-cancelled is not an error worth a toast; everything else is shown
                    if (code != BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED && code != BiometricPrompt.BIOMETRIC_ERROR_CANCELED)
                        toast(act, "הפתיחה נכשלה ($code): $s")
                    onResult(false)
                }
            })
        } catch (e: Exception) {
            toast(act, "הפתיחה נכשלה: ${e.message ?: e.javaClass.simpleName}")
            onResult(false)
        }
    }
}

/** Vault image decrypted to memory only; Coil disk and memory caches stay off. */
@Composable
private fun VaultImage(f: File, modifier: Modifier, contentScale: ContentScale) {
    val ctx = LocalContext.current
    val bytes by produceState<ByteArray?>(null, f.name, f.lastModified()) {
        value = withContext(Dispatchers.IO) { Vault.decryptedBytes(ctx, f) }
    }
    val b = bytes
    if (b != null) AsyncImage(
        model = ImageRequest.Builder(ctx).data(b)
            .diskCachePolicy(CachePolicy.DISABLED).memoryCachePolicy(CachePolicy.DISABLED).build(),
        contentDescription = null, modifier = modifier, contentScale = contentScale)
    else Box(modifier.background(CardBg), contentAlignment = Alignment.Center) { Text("🔒", fontSize = 24.sp) }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun VaultScreen(act: MainActivity) {
    // No screenshots / recents thumbnail of the vault content — but only
    // once unlocked. Setting FLAG_SECURE before the biometric prompt broke
    // prompt presentation on the device (app exited to home, v29), and the
    // lock screen itself shows nothing but a 🔒.
    DisposableEffect(Vault.unlocked) {
        if (Vault.unlocked) act.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose { act.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
    }
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var asking by remember { mutableStateOf(false) }
    fun askUnlock() {
        if (asking || Vault.unlocked) return
        asking = true
        Vault.unlock(act) { asking = false }
    }
    LaunchedEffect(Unit) { askUnlock() }
    LaunchedEffect(Vault.unlocked) {
        if (Vault.unlocked) withContext(Dispatchers.IO) { if (Vault.migrate(ctx) > 0) Vault.version++ }
    }
    if (!Vault.unlocked) {
        Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).statusBarsPadding().navigationBarsPadding(),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Text("🔒", fontSize = 64.sp)
            Text("התיקייה הנעולה", fontSize = 20.sp, modifier = Modifier.padding(top = 12.dp))
            Text("הפריטים כאן מוצפנים ונפתחים בטביעת אצבע או בקוד הטלפון",
                color = Muted, modifier = Modifier.padding(horizontal = 32.dp, vertical = 8.dp))
            Button(onClick = { askUnlock() }, enabled = !asking, modifier = Modifier.padding(top = 16.dp)) { Text("נסה שוב") }
            TextButton(onClick = { act.back() }) { Text("חזרה לגלריה") }
        }
        return
    }
    val files = remember(Vault.version) { Vault.files(ctx) }
    var selected by remember { mutableStateOf(setOf<String>()) }
    var viewing by remember { mutableStateOf<Int?>(null) }
    var delAsk by remember { mutableStateOf(false) }
    BackHandler(selected.isNotEmpty()) { selected = emptySet() }
    val sel = files.filter { it.name in selected }
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).statusBarsPadding().navigationBarsPadding()) {
        if (selected.isEmpty()) TopBar("🔒 תיקייה נעולה", "${files.size} פריטים · מוצפן, רק באפליקציה הזו", onBack = { act.back() })
        else SelectionBar(sel.size, null, onClear = { selected = emptySet() }, onAll = { selected = files.map { it.name }.toSet() }) {
            BarAction("🔓", "הוצאה") {
                scope.launch {
                    val n = withContext(Dispatchers.IO) { sel.count { Vault.restore(ctx, it) } }
                    toast(ctx, "$n פריטים הוחזרו לטלפון"); selected = emptySet(); Vault.version++; act.reload(1000)
                }
            }
            BarAction("📤", "שיתוף") {
                scope.launch {
                    // share decrypted copies from private cache; cleaned after an hour
                    val temps = withContext(Dispatchers.IO) { sel.mapNotNull { Vault.decryptToTemp(ctx, it) } }
                    if (temps.isEmpty()) { toast(ctx, "השיתוף נכשל"); return@launch }
                    val uris = ArrayList(temps.map { androidx.core.content.FileProvider.getUriForFile(ctx, ctx.packageName + ".files", it) })
                    ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND_MULTIPLE).setType("*/*")
                        .putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "שיתוף"))
                }
            }
            BarAction("🗑️", "מחיקה") { delAsk = true }
        }
        if (files.isEmpty()) Text("אין כאן כלום עדיין.\nבגלריה או בקבצים: בוחרים ← 🔒 לנעולה. הפריטים יוצאים מהגלריה ונשמרים מוצפנים רק כאן.",
            color = Muted, modifier = Modifier.padding(24.dp))
        LazyVerticalGrid(GridCells.Fixed(3), Modifier.fillMaxSize(), contentPadding = PaddingValues(2.dp)) {
            items(files, key = { it.name }) { f ->
                val name = Vault.displayName(ctx, f)
                val mime = FileRepo.mime(File(name))
                val isImage = mime.startsWith("image/")
                val isVideo = mime.startsWith("video/")
                Box(Modifier.padding(2.dp).aspectRatio(1f).background(CardBg).combinedClickable(
                    onClick = { if (selected.isNotEmpty()) selected = if (f.name in selected) selected - f.name else selected + f.name else viewing = files.indexOf(f) },
                    onLongClick = { selected = selected + f.name })) {
                    when {
                        isImage -> VaultImage(f, Modifier.fillMaxSize(), ContentScale.Crop)
                        isVideo -> Column(Modifier.fillMaxSize().padding(6.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                            Text("🎬", fontSize = 30.sp); Text(name, fontSize = 11.sp, maxLines = 2)
                        }
                        else -> Column(Modifier.fillMaxSize().padding(6.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                            Text("📄", fontSize = 30.sp); Text(name, fontSize = 11.sp, maxLines = 2)
                        }
                    }
                    if (isVideo) Text("▶", color = Color.White, modifier = Modifier.align(Alignment.Center))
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
                    val name = Vault.displayName(ctx, f)
                    val mime = FileRepo.mime(File(name))
                    if (mime.startsWith("image/")) VaultImage(f, Modifier.fillMaxSize(), ContentScale.Fit)
                    else {
                        // video / other: decrypt to a private cache temp, deleted when the page closes
                        val temp by produceState<File?>(null, f.name, f.lastModified()) {
                            value = withContext(Dispatchers.IO) { Vault.decryptToTemp(ctx, f) }
                        }
                        DisposableEffect(f.name) { onDispose { temp?.parentFile?.deleteRecursively() } }
                        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                            val t = temp
                            if (mime.startsWith("video/") && t != null) AsyncImage(
                                model = ImageRequest.Builder(ctx).data(t)
                                    .diskCachePolicy(CachePolicy.DISABLED).memoryCachePolicy(CachePolicy.DISABLED).build(),
                                contentDescription = null, modifier = Modifier.fillMaxWidth().weight(1f, false), contentScale = ContentScale.Fit)
                            Text(name, color = Color.White, modifier = Modifier.padding(12.dp))
                            Button(onClick = {
                                val file = temp
                                if (file == null) { toast(ctx, "עדיין מפענח…"); return@Button }
                                val u = androidx.core.content.FileProvider.getUriForFile(ctx, ctx.packageName + ".files", file)
                                try { ctx.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(u, mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) }
                                catch (_: Exception) { toast(ctx, "אין אפליקציה שפותחת את הקובץ") }
                            }) { Text("פתיחה") }
                        }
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
