package com.ilan.gallery

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.os.storage.StorageManager
import android.provider.MediaStore
import android.provider.Settings
import android.webkit.MimeTypeMap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

enum class FileKind(val title: String, val emoji: String, val exts: List<String>) {
    PDF("PDF", "📕", listOf("pdf")),
    WORD("Word", "📘", listOf("doc", "docx", "odt", "rtf")),
    EXCEL("Excel", "📗", listOf("xls", "xlsx", "csv", "ods")),
    SLIDES("מצגות", "📙", listOf("ppt", "pptx", "odp")),
    AUDIO("אודיו", "🎵", listOf("mp3", "m4a", "aac", "ogg", "opus", "wav", "amr")),
    ARCHIVE("ארכיונים", "🗜️", listOf("zip", "rar", "7z")),
    APK("התקנות", "📦", listOf("apk")),
    TEXT("טקסט", "📄", listOf("txt", "md", "json")),
    DOCS("מסמכים", "📄", listOf("pdf", "doc", "docx", "odt", "rtf", "xls", "xlsx", "csv", "ods", "ppt", "pptx", "odp", "txt")),
}

private val imageExts = setOf("jpg", "jpeg", "png", "webp", "heic", "heif", "gif", "bmp")
private val videoExts = setOf("mp4", "mkv", "mov", "3gp", "webm", "avi")
private val docKinds = listOf(FileKind.PDF, FileKind.WORD, FileKind.EXCEL, FileKind.SLIDES, FileKind.TEXT, FileKind.ARCHIVE, FileKind.APK)

/** Quick type filter on file lists */
val TypeFilters = listOf("הכל", "תיקיות", "מסמכים", "תמונות", "סרטונים", "אודיו", "אחר")

fun typeOf(f: File): Int {
    if (f.isDirectory) return 1
    val e = f.extension.lowercase()
    return when {
        docKinds.any { e in it.exts } && e !in FileKind.ARCHIVE.exts && e !in FileKind.APK.exts -> 2
        e in imageExts -> 3
        e in videoExts -> 4
        e in FileKind.AUDIO.exts -> 5
        else -> 6
    }
}

fun emojiFor(f: File): String {
    if (f.isDirectory) return "📁"
    val e = f.extension.lowercase()
    FileKind.entries.find { e in it.exts }?.let { return it.emoji }
    return when (e) { in imageExts -> "🖼️"; in videoExts -> "🎬"; else -> "📄" }
}

fun sortFiles(list: List<File>, sort: Int = Prefs.fSort, desc: Boolean = Prefs.fDesc): List<File> {
    val base: Comparator<File> = when (sort) {
        1 -> compareBy<File> { it.lastModified() }
        2 -> compareBy<File> { if (it.isDirectory) 0L else it.length() }
        3 -> compareBy<File> { it.extension.lowercase() }.thenBy { it.name.lowercase() }
        else -> compareBy<File> { it.name.lowercase() }
    }
    val dir = if (desc) base.reversed() else base
    return if (Prefs.fFoldersFirst) list.sortedWith(compareBy<File> { !it.isDirectory }.then(dir)) else list.sortedWith(dir)
}

object FileRepo {
    val root: File get() = Environment.getExternalStorageDirectory()

    data class Quick(val title: String, val emoji: String, val dir: File)

    /** Removable SD card — only while one is inserted */
    fun sdCard(ctx: Context): File? = try {
        ctx.getSystemService(StorageManager::class.java).storageVolumes
            .firstOrNull { it.isRemovable && it.state == Environment.MEDIA_MOUNTED }?.directory
    } catch (_: Exception) { null }

    private fun defaults(): List<Quick> = listOf(
        Quick("הורדות", "⬇️", Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)),
        Quick("מסמכים", "🗂️", Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS)),
        Quick("מסמכי וואטסאפ", "💬", File(root, "Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Documents")),
        Quick("הקלטות", "🎙️", File(root, "Recordings")),
    )

    /** Quick-access folders: the user's own list, or the defaults */
    fun quick(): List<Quick> {
        val saved = Prefs.fQuick
        if (saved.isBlank()) return defaults().filter { it.dir.isDirectory }
        if (saved == "-") return emptyList()
        val known = defaults().associateBy { it.dir.absolutePath }
        return saved.split('\n').filter { it.isNotBlank() }.map { p -> known[p] ?: File(p).let { Quick(it.name, "📁", it) } }.filter { it.dir.isDirectory }
    }
    fun addQuick(dir: File) {
        val cur = quick().map { it.dir.absolutePath }
        if (dir.absolutePath !in cur) Prefs.fQuick = (cur + dir.absolutePath).joinToString("\n")
    }
    fun removeQuick(dir: File) {
        val rest = quick().map { it.dir.absolutePath }.filter { it != dir.absolutePath }
        Prefs.fQuick = if (rest.isEmpty()) "-" else rest.joinToString("\n")
    }

    fun title(ctx: Context, dir: File): String = when {
        dir == root -> "כל האחסון"
        dir == sdCard(ctx) -> "כרטיס SD"
        else -> dir.name
    }

    private fun query(ctx: Context, sel: String, args: Array<String>, limit: Int): List<File> {
        val b = Bundle().apply {
            putString(ContentResolver.QUERY_ARG_SQL_SELECTION, sel)
            putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, args)
            putString(ContentResolver.QUERY_ARG_SQL_SORT_ORDER, "${MediaStore.MediaColumns.DATE_MODIFIED} DESC")
            putInt(ContentResolver.QUERY_ARG_LIMIT, limit)
        }
        val out = ArrayList<File>()
        try {
            ctx.contentResolver.query(MediaStore.Files.getContentUri("external"), arrayOf(MediaStore.MediaColumns.DATA), b, null)?.use { c ->
                while (c.moveToNext()) {
                    val p = c.getString(0) ?: continue
                    if (p.contains("/Android/data/") || (!Prefs.fHidden && p.contains("/."))) continue
                    val f = File(p)
                    if (f.isFile) out += f
                }
            }
        } catch (_: Exception) {}
        return out
    }

    fun byKinds(ctx: Context, kinds: List<FileKind>, limit: Int = 400): List<File> {
        val exts = kinds.flatMap { it.exts }
        val sel = exts.joinToString(" OR ", "(", ")") { "${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ?" }
        return query(ctx, sel, exts.map { "%.$it" }.toTypedArray(), limit)
    }

    /** Everything changed in the last [days] days (all file types) */
    fun recent(ctx: Context, days: Int = 30, limit: Int = 200): List<File> {
        val since = (System.currentTimeMillis() / 1000) - days * 86_400L
        return query(ctx, "${MediaStore.MediaColumns.DATE_MODIFIED} > ? AND ${MediaStore.MediaColumns.SIZE} > 0", arrayOf(since.toString()), limit)
    }

    data class Space(val used: Long, val total: Long)
    fun space(dir: File): Space? = try {
        val st = android.os.StatFs(dir.absolutePath)
        Space(st.totalBytes - st.availableBytes, st.totalBytes)
    } catch (_: Exception) { null }

    fun search(ctx: Context, q: String): List<File> =
        query(ctx, "${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ?", arrayOf("%$q%"), 200)

    fun list(dir: File): List<File> =
        sortFiles((dir.listFiles() ?: emptyArray()).filter { Prefs.fHidden || !it.name.startsWith(".") })

    fun mime(f: File): String = MimeTypeMap.getSingleton().getMimeTypeFromExtension(f.extension.lowercase()) ?: "*/*"

    var pendingApk: File? = null

    private fun signerDigests(info: android.content.pm.PackageInfo): Set<String> = try {
        val certs = info.signingInfo?.let {
            if (it.hasMultipleSigners()) it.apkContentsSigners else it.signingCertificateHistory
        } ?: emptyArray()
        certs.map { c ->
            java.security.MessageDigest.getInstance("SHA-256").digest(c.toByteArray())
                .joinToString("") { b -> "%02x".format(b) }
        }.toSet()
    } catch (_: Exception) { emptySet() }

    /**
     * Stage 3: before handing an APK to the system installer, show what it is —
     * app name, package, version, new install vs update, and whether the signer
     * matches the installed copy — and let the user confirm or cancel.
     */
    private fun confirmInstall(ctx: Context, f: File) {
        val pm = ctx.packageManager
        val flags = android.content.pm.PackageManager.GET_SIGNING_CERTIFICATES
        val archive = try { pm.getPackageArchiveInfo(f.absolutePath, flags) } catch (_: Exception) { null }
        val msg = StringBuilder()
        if (archive == null) {
            msg.append("לא ניתן לקרוא את פרטי קובץ ההתקנה (ייתכן שהוא פגום או בפורמט חבילה).\n\nקובץ: ${f.name}")
        } else {
            archive.applicationInfo?.let { it.sourceDir = f.absolutePath; it.publicSourceDir = f.absolutePath }
            val label = try { archive.applicationInfo?.loadLabel(pm)?.toString() } catch (_: Exception) { null }
            msg.append("אפליקציה: ${label?.ifBlank { null } ?: archive.packageName}\n")
            msg.append("חבילה: ${archive.packageName}\n")
            msg.append("גרסה: ${archive.versionName ?: "?"} (${archive.longVersionCode})\n\n")
            val installed = try { pm.getPackageInfo(archive.packageName, flags) } catch (_: Exception) { null }
            if (installed == null) {
                msg.append("התקנה חדשה — האפליקציה לא מותקנת בטלפון.")
            } else {
                val rel = when {
                    archive.longVersionCode > installed.longVersionCode -> "עדכון לגרסה המותקנת"
                    archive.longVersionCode < installed.longVersionCode -> "⚠️ גרסה ישנה מהמותקנת (שנמוך)"
                    else -> "אותה גרסה כמו המותקנת (התקנה מחדש)"
                }
                msg.append("$rel: ${installed.versionName ?: "?"} (${installed.longVersionCode})\n")
                val a = signerDigests(archive); val b = signerDigests(installed)
                msg.append(when {
                    a.isNotEmpty() && a == b -> "החותם תואם לגרסה המותקנת ✓"
                    a.isEmpty() || b.isEmpty() -> "⚠️ לא ניתן לאמת את החותם מול הגרסה המותקנת"
                    else -> "⚠️ החותם שונה מהגרסה המותקנת — ההתקנה כעדכון תיכשל, וזה סימן אזהרה"
                })
            }
        }
        android.app.AlertDialog.Builder(ctx)
            .setTitle("להתקין את הקובץ?")
            .setMessage(msg.toString())
            .setPositiveButton("התקנה") { _, _ ->
                try { installApk(ctx, f) } catch (_: Exception) { toast(ctx, "לא ניתן לפתוח את קובץ ההתקנה") }
            }
            .setNegativeButton("ביטול", null)
            .show()
    }

    /** Installation files: Android requires the app that opens them to be allowed to install apps (asked once) */
    private fun installApk(ctx: Context, f: File) {
        if (!ctx.packageManager.canRequestPackageInstalls()) {
            pendingApk = f
            toast(ctx, "פעם אחת: מאשרים לגלריה+ \"התקנת אפליקציות לא מוכרות\" וחוזרים")
            ctx.startActivity(Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, android.net.Uri.parse("package:${ctx.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        }
        pendingApk = null
        ctx.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(fileUri(ctx, f), "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** After returning from the permission screen: continue the installation that was waiting
     *  (the user already confirmed the details dialog before being sent to settings) */
    fun resumeApk(ctx: Context) {
        val f = pendingApk ?: return
        if (ctx.packageManager.canRequestPackageInstalls()) installApk(ctx, f) else pendingApk = null
    }

    fun open(ctx: Context, f: File, chooser: Boolean = false) {
        if (f.name.endsWith(".apk", true) || f.name.endsWith(".apks", true)) {
            try { confirmInstall(ctx, f) } catch (e: Exception) { toast(ctx, "לא ניתן לפתוח את קובץ ההתקנה") }
            return
        }
        try {
            val i = Intent(Intent.ACTION_VIEW).setDataAndType(fileUri(ctx, f), mime(f)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            ctx.startActivity(if (chooser) Intent.createChooser(i, "פתיחה באמצעות") else i)
        } catch (e: Exception) {
            toast(ctx, "אין אפליקציה שפותחת קובץ כזה")
        }
    }

    /** Shares files; folders (or several files, if set) go as one zip */
    fun share(ctx: Context, files: List<File>, pkg: String? = null) {
        if (files.isEmpty()) return
        val zip = files.any { it.isDirectory } || (Prefs.fZip && files.size > 1)
        if (!zip) {
            val mime = if (files.size == 1) mime(files[0]) else files.map { mime(it).substringBefore('/') }.distinct().singleOrNull()?.let { "$it/*" } ?: "*/*"
            try { sendUris(ctx, ArrayList(files.map { fileUri(ctx, it) }), mime, pkg) } catch (e: Exception) { toast(ctx, "לא ניתן לשתף") }
            return
        }
        toast(ctx, "מכין קובץ ZIP…")
        AppScope.launch {
            val out = withContext(Dispatchers.IO) {
                try {
                    val dir = File(ctx.cacheDir, "share").apply { mkdirs() }
                    val name = if (files.size == 1) files[0].nameWithoutExtension else "קבצים_" + SimpleDateFormat("yyyyMMdd_HHmm").format(Date())
                    val z = File(dir, "$name.zip")
                    ZipOutputStream(z.outputStream().buffered()).use { zos ->
                        for (src in files) {
                            val base = src.parentFile ?: src
                            src.walkTopDown().filter { it.isFile }.forEach { f ->
                                zos.putNextEntry(ZipEntry(f.relativeTo(base).path))
                                f.inputStream().use { it.copyTo(zos) }
                                zos.closeEntry()
                            }
                        }
                    }
                    z
                } catch (e: Exception) { null }
            }
            if (out == null) toast(ctx, "לא ניתן ליצור ZIP")
            else sendUris(ctx, arrayListOf(fileUri(ctx, out)), "application/zip", pkg)
        }
    }

    fun scan(ctx: Context, vararg paths: String) = MediaScannerConnection.scanFile(ctx, arrayOf(*paths), null, null)

    fun uniqueTarget(dir: File, name: String): File {
        var t = File(dir, name)
        if (!t.exists()) return t
        val base = name.substringBeforeLast('.', name)
        val ext = if (name.contains('.')) "." + name.substringAfterLast('.') else ""
        var n = 1
        while (t.exists()) { t = File(dir, "$base ($n)$ext"); n++ }
        return t
    }

    /** Copy or move into [dir]; returns how many succeeded */
    fun paste(ctx: Context, items: List<File>, dir: File, move: Boolean): Int {
        var ok = 0
        val scanned = ArrayList<String>()
        for (src in items) {
            if (!src.exists()) continue
            if (dir.absolutePath == src.absolutePath || dir.absolutePath.startsWith(src.absolutePath + "/")) continue
            if (move && src.parentFile?.absolutePath == dir.absolutePath) { ok++; continue }
            val target = uniqueTarget(dir, src.name)
            val done = try {
                if (move && src.renameTo(target)) true
                else {
                    src.copyRecursively(target, overwrite = false)
                    if (move) src.deleteRecursively()
                    true
                }
            } catch (e: Exception) { false }
            if (done) {
                ok++
                scanned += target.absolutePath
                if (move) scanned += src.absolutePath
            }
        }
        if (scanned.isNotEmpty()) scan(ctx, *scanned.toTypedArray())
        return ok
    }
}

@Composable
fun FilesScreen(act: MainActivity) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val allowed = remember(act.resumeTick) { Environment.isExternalStorageManager() }
    var settings by remember { mutableStateOf(false) }
    if (!allowed) {
        Column(Modifier.fillMaxSize()) {
            TopBar("הקבצים שלי") { SettingsButton { settings = true } }
            FilesPermission()
        }
        if (settings) FilesSettings { settings = false }
        return
    }

    val version = act.filesVersion
    var results by remember { mutableStateOf<List<File>?>(null) }
    var recent by remember { mutableStateOf<List<File>>(emptyList()) }
    var renaming by remember { mutableStateOf<File?>(null) }
    var deleting by remember { mutableStateOf<List<File>>(emptyList()) }
    var selected by remember { mutableStateOf(setOf<String>()) }
    var sortMenu by remember { mutableStateOf(false) }
    var homeMenu by remember { mutableStateOf(false) }
    var cloudPick by remember { mutableStateOf(false) }
    var folderPick by remember { mutableStateOf<Pair<Boolean, List<File>>?>(null) }   // (move?, files) → choose a folder
    val q = act.filesQuery.trim()
    val dir = act.filesPath.lastOrNull()
    val kind = act.filesKind
    val recentMode = act.filesRecent && q.isEmpty() && dir == null && kind == null
    val home = q.isEmpty() && dir == null && kind == null && !recentMode

    LaunchedEffect(q, dir, kind, recentMode) { selected = emptySet() }
    BackHandler(selected.isNotEmpty() || !home) {
        when {
            selected.isNotEmpty() -> selected = emptySet()
            q.isNotEmpty() -> act.filesQuery = ""
            kind != null -> act.filesKind = null
            dir != null -> act.filesPath = act.filesPath.dropLast(1)
            else -> act.filesRecent = false
        }
    }

    // search / by-type results
    LaunchedEffect(q, kind, version, Prefs.fHidden) {
        results = null
        if (q.isNotEmpty()) {
            delay(250)
            results = withContext(Dispatchers.IO) { FileRepo.search(ctx, q) }
        } else if (kind != null) {
            results = withContext(Dispatchers.IO) { FileRepo.byKinds(ctx, listOf(kind)) }
        }
    }
    LaunchedEffect(version, act.resumeTick, Prefs.fHidden) {
        recent = withContext(Dispatchers.IO) { FileRepo.recent(ctx) }
    }
    val quick = remember(Prefs.fQuick) { FileRepo.quick() }
    var homeEdit by remember { mutableStateOf(false) }
    var unpin by remember { mutableStateOf<FileRepo.Quick?>(null) }
    LaunchedEffect(Unit) { CloudKind.entries.filter { it.connected && it.email.isBlank() }.forEach { act.refreshAbout(it) } }
    val sd = remember(act.resumeTick) { FileRepo.sdCard(ctx) }
    val raw: List<File> = when {
        q.isNotEmpty() || kind != null -> results ?: emptyList()
        dir != null -> remember(dir, version, act.resumeTick, Prefs.fHidden) { FileRepo.list(dir) }
        recentMode -> recent
        else -> emptyList()
    }
    val shown = remember(raw, act.filesType, Prefs.fSort, Prefs.fDesc, Prefs.fRecentSort, Prefs.fRecentDesc, Prefs.fFoldersFirst, recentMode) {
        val f = if (act.filesType == 0) raw else raw.filter { typeOf(it) == act.filesType }
        if (recentMode) sortFiles(f, Prefs.fRecentSort, Prefs.fRecentDesc) else sortFiles(f)
    }
    val selFiles = shown.filter { it.absolutePath in selected }

    fun toggle(f: File) {
        if (f.isDirectory && !Prefs.fSelectDirs) { toast(ctx, "בחירת תיקיות כבויה בהגדרות"); return }
        selected = if (f.absolutePath in selected) selected - f.absolutePath else selected + f.absolutePath
    }
    val openFile: (File) -> Unit = { f ->
        // photos & videos open in our own viewer, together with the rest of their folder
        val m = if (Prefs.fInAppViewer && (typeOf(f) == 3 || typeOf(f) == 4)) Repo.media.firstOrNull { it.data == f.absolutePath } else null
        if (m != null) {
            val siblings = Repo.media.filter { File(it.data).parent == f.parent }
            act.go(Screen.Viewer(siblings.map { it.id }, siblings.indexOf(m).coerceAtLeast(0)))
        } else FileRepo.open(ctx, f)
    }
    val onClick: (File) -> Unit = { f ->
        when {
            selected.isNotEmpty() -> toggle(f)
            f.isDirectory -> { act.filesQuery = ""; act.filesKind = null; act.filesRecent = false; act.filesPath = act.filesPath + f }
            else -> openFile(f)
        }
    }
    val onLong: (File) -> Unit = { f ->
        if (selected.isEmpty() && Prefs.haptic) haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        toggle(f)
    }
    val clipHint = "עבור לתיקיית היעד ולחץ \"הדבקה כאן\""

    Column(Modifier.fillMaxSize()) {
        if (selected.isNotEmpty()) {
            val files = selFiles.filter { it.isFile }
            val dirs = selFiles.size - files.size
            SelectionBar(
                selected.size,
                fmtSize(ctx, files.sumOf { it.length() }) + if (dirs > 0) " + ${dirs} תיקיות" else "",
                onClear = { selected = emptySet() },
                onAll = { selected = shown.filter { Prefs.fSelectDirs || it.isFile }.map { it.absolutePath }.toSet() },
                pos = FileActions.pos,
            ) {
                val qt = quickTarget(ctx)
                ActionItems(FileActions, listOfNotNull(
                    ActItem("moveto", "📂", "העברה") { folderPick = true to selFiles },
                    ActItem("copyto", "📁", "העתקה") { folderPick = false to selFiles },
                    ActItem("share", "📤", "שיתוף") { FileRepo.share(ctx, selFiles) },
                    ActItem("delete", "🗑️", "מחיקה") { deleting = selFiles },
                    qt?.let { t -> ActItem("quick", "🟢", t.first, appIcon = t.second) { FileRepo.share(ctx, selFiles, t.second) } },
                    ActItem("cloud", "☁️", "לענן") { cloudPick = true },
                    ActItem("rename", "✏️", "שינוי שם", selFiles.size == 1) { renaming = selFiles.first() },
                    ActItem("copy", "📋", "העתקה ללוח") { act.clip = selFiles; act.clipMove = false; selected = emptySet(); toast(ctx, clipHint) },
                    ActItem("move", "✂️", "גזירה ללוח") { act.clip = selFiles; act.clipMove = true; selected = emptySet(); toast(ctx, clipHint) },
                    ActItem("lock", "🔒", "העברה לתיקייה הנעולה", files.isNotEmpty()) {
                        val n = Vault.addFiles(ctx, files); selected = emptySet(); act.filesVersion++
                        toast(ctx, if (n > 0) "$n קבצים עברו לתיקייה הנעולה" else "ההעברה נכשלה")
                    },
                ))
            }
        } else when {
            q.isNotEmpty() -> TopBar("הקבצים שלי", "תוצאות חיפוש") { SettingsButton { settings = true } }
            kind != null -> TopBar("${kind.emoji} ${kind.title}", results?.let { "${fmtNum(it.size)} קבצים" }, onBack = { act.filesKind = null }) {
                SettingsButton { settings = true }
            }
            dir != null -> TopBar(
                FileRepo.title(ctx, dir),
                dir.absolutePath.removePrefix(FileRepo.root.absolutePath).ifBlank { "/" },
                onBack = { act.filesPath = act.filesPath.dropLast(1) },
            ) { SettingsButton { settings = true } }
            recentMode -> TopBar("קבצים אחרונים", "30 הימים האחרונים", onBack = { act.filesRecent = false }) { SettingsButton { settings = true } }
            else -> TopBar("הקבצים שלי") {
                Box {
                    IconButton(onClick = { homeMenu = true }) { Icon(Icons.Filled.MoreVert, "עוד") }
                    DropdownMenu(homeMenu, { homeMenu = false }) {
                        DropdownMenuItem({ Text(if (Prefs.fShowRecent) "הסתרת רשימת הקבצים האחרונים" else "הצגת רשימת הקבצים האחרונים") },
                            { Prefs.fShowRecent = !Prefs.fShowRecent; homeMenu = false })
                        DropdownMenuItem({ Text("✏️ עריכת מסך הבית") }, { homeMenu = false; homeEdit = true })
                        DropdownMenuItem({ Text("הורדה מהענן לטלפון") }, { homeMenu = false; act.importFromCloud() })
                        DropdownMenuItem({ Text("הגדרות") }, { homeMenu = false; settings = true })
                    }
                }
            }
        }
        OutlinedTextField(
            value = act.filesQuery, onValueChange = { act.filesQuery = it },
            placeholder = { Text("חיפוש") },
            leadingIcon = { Icon(Icons.Filled.Search, null) },
            trailingIcon = {
                if (act.filesQuery.isNotEmpty()) IconButton(onClick = { act.filesQuery = "" }) { Icon(Icons.Filled.Clear, "ניקוי") }
                else IconButton(onClick = { act.startVoice() }) { Text("🎤", fontSize = 18.sp) }
            },
            singleLine = true, shape = RoundedCornerShape(28.dp),
            colors = OutlinedTextFieldDefaults.colors(
                unfocusedContainerColor = CardBg, focusedContainerColor = CardBg,
                unfocusedBorderColor = androidx.compose.ui.graphics.Color.Transparent,
            ),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
        )
        if (!home) {
            // quick filters + sort
            Row(verticalAlignment = Alignment.CenterVertically) {
                LazyRow(Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 10.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    itemsIndexed(TypeFilters) { i, t -> FilterChip(selected = act.filesType == i, onClick = { act.filesType = i }, label = { Text(t) }) }
                }
                Box {
                    // recent files keep their own sort (newest first by default)
                    val cur = if (recentMode) Prefs.fRecentSort else Prefs.fSort
                    val desc = if (recentMode) Prefs.fRecentDesc else Prefs.fDesc
                    TextButton(onClick = { sortMenu = true }) { Text("↕ " + listOf("שם", "תאריך", "גודל", "סוג")[cur]) }
                    DropdownMenu(sortMenu, { sortMenu = false }) {
                        listOf("שם", "תאריך", "גודל", "סוג").forEachIndexed { i, t ->
                            DropdownMenuItem({ Text((if (cur == i) "✓ " else "") + t) }, {
                                if (recentMode) Prefs.fRecentSort = i else Prefs.fSort = i; sortMenu = false
                            })
                        }
                        HorizontalDivider()
                        DropdownMenuItem({ Text(if (desc) "✓ סדר יורד" else "סדר יורד") }, {
                            if (recentMode) Prefs.fRecentDesc = !Prefs.fRecentDesc else Prefs.fDesc = !Prefs.fDesc; sortMenu = false
                        })
                    }
                }
            }
        }

        LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(bottom = 16.dp)) {
            if (home) {
                for (sec in homeOrder()) when (sec) {
                    "cats" -> if (Prefs.fShowCats) item(key = "cats") { CategoriesCard(act) }
                    "recent" -> if (Prefs.fShowRecent) item(key = "recent") {
                        RecentStrip(recent, onOpen = openFile, onAll = { act.filesType = 0; act.filesRecent = true })
                    }
                    "storage" -> if (Prefs.fShowStorage) {
                        item(key = "storage_h") { Section("אחסון") }
                        item(key = "storage") {
                            HomeCard {
                                StorageRow("📱", "אחסון פנימי", FileRepo.space(FileRepo.root)) { act.filesPath = listOf(FileRepo.root) }
                                if (sd != null) StorageRow("💾", "כרטיס SD", FileRepo.space(sd)) { act.filesPath = listOf(sd) }
                            }
                        }
                    }
                    "cloud" -> if (Prefs.fShowCloud) {
                        item(key = "cloud_h") { Section("ענן") }
                        item(key = "cloud") { HomeCard { CloudKind.entries.forEach { k -> CloudRow(act, k) } } }
                    }
                    "quick" -> if (Prefs.fShowQuick) {
                        item(key = "quick_h") { Section("גישה מהירה") }
                        item(key = "quick") {
                            Column(Modifier.padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (quick.isEmpty()) Hint("אין תיקיות. ⋮ ליד תיקייה ← \"הוספה לגישה מהירה\"")
                                quick.chunked(2).forEach { row ->
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        row.forEach { qf -> Tile(qf.emoji, qf.title, Modifier.weight(1f), onLong = { unpin = qf }) { act.filesPath = listOf(qf.dir) } }
                                        if (row.size == 1) Spacer(Modifier.weight(1f))
                                    }
                                }
                            }
                        }
                    }
                }
            } else if ((q.isNotEmpty() || kind != null) && results == null) {
                item { Hint("מחפש…") }
            } else if (shown.isEmpty()) {
                item { Hint(if (act.filesType != 0) "אין כאן קבצים מהסוג הזה" else if (q.isNotEmpty()) "לא נמצאו קבצים בשם הזה" else if (dir != null) "התיקייה ריקה" else "אין קבצים") }
            }
            if (!home) items(shown, key = { it.absolutePath }) { f ->
                FileRow(f, showFolder = dir == null, selecting = selected.isNotEmpty(), selected = f.absolutePath in selected,
                    onClick = onClick, onLong = onLong,
                    onRename = { renaming = it }, onDelete = { deleting = listOf(it) },
                    onCopy = { act.clip = listOf(it); act.clipMove = false; toast(ctx, clipHint) },
                    onMove = { act.clip = listOf(it); act.clipMove = true; toast(ctx, clipHint) })
            }
        }

        // paste bar for copy / move
        if (act.clip.isNotEmpty()) {
            Row(
                Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.secondaryContainer).padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    (if (act.clipMove) "✂️ העברה של " else "📋 העתקה של ") + "${fmtNum(act.clip.size)} פריטים" + if (dir == null) " · פתח תיקיית יעד" else "",
                    modifier = Modifier.weight(1f), fontSize = 13.sp,
                )
                TextButton(onClick = { act.clip = emptyList() }) { Text("ביטול") }
                Button(enabled = dir != null, onClick = {
                    val target = dir ?: return@Button
                    val items = act.clip; val move = act.clipMove
                    act.clip = emptyList()
                    scope.launch {
                        val n = withContext(Dispatchers.IO) { FileRepo.paste(ctx, items, target, move) }
                        toast(ctx, if (n == items.size) (if (move) "הועבר" else "הועתק") else "הושלמו ${n} מתוך ${items.size}")
                        act.filesVersion++
                    }
                }) { Text("הדבקה כאן") }
            }
        }
    }

    if (settings) FilesSettings { settings = false }
    if (homeEdit) HomeEditSheet { homeEdit = false }
    unpin?.let { qf ->
        ConfirmDialog("להסיר מגישה מהירה?", "\"${qf.title}\" תוסר מהמשבצות. התיקייה עצמה לא נמחקת.", "הסרה", onDismiss = { unpin = null }) {
            FileRepo.removeQuick(qf.dir); unpin = null
        }
    }
    folderPick?.let { (move, items) ->
        FolderPickerDialog(if (move) "העברה לתיקייה" else "העתקה לתיקייה", onDismiss = { folderPick = null }) { target ->
            folderPick = null
            scope.launch {
                val n = withContext(Dispatchers.IO) { FileRepo.paste(ctx, items, target, move) }
                toast(ctx, "${if (move) "הועברו" else "הועתקו"} $n פריטים ל\"${target.name.ifBlank { "אחסון" }}\"")
                selected = emptySet(); act.filesVersion++
            }
        }
    }
    if (cloudPick) CloudPickDialog(
        onDismiss = { cloudPick = false },
        onCloud = { k -> cloudPick = false; act.cloudQueue = selFiles; selected = emptySet(); act.openCloud(k) },
    ) { pkg -> cloudPick = false; FileRepo.share(ctx, selFiles, pkg); selected = emptySet() }
    renaming?.let { f ->
        NameDialog("שינוי שם", f.name, onDismiss = { renaming = null }) { n ->
            val target = File(f.parentFile, n)
            if (target.exists()) toast(ctx, "כבר קיים קובץ בשם הזה")
            else if (f.renameTo(target)) { FileRepo.scan(ctx, f.absolutePath, target.absolutePath); act.filesVersion++; selected = emptySet() }
            else toast(ctx, "לא ניתן לשנות את השם")
            renaming = null
        }
    }
    if (deleting.isNotEmpty()) {
        val list = deleting
        ConfirmDialog(
            "למחוק לצמיתות?",
            (if (list.size == 1) "\"${list[0].name}\" יימחק" else "${list.size} פריטים יימחקו") +
                " מהטלפון ואי אפשר יהיה לשחזר." + if (list.any { it.isDirectory }) "\nכל מה שבתוך התיקיות יימחק גם הוא." else "",
            "מחיקה", onDismiss = { deleting = emptyList() },
        ) {
            deleting = emptyList(); selected = emptySet()
            scope.launch {
                val ok = withContext(Dispatchers.IO) {
                    list.count { f -> (if (f.isDirectory) f.deleteRecursively() else f.delete()).also { if (it) FileRepo.scan(ctx, f.absolutePath) } }
                }
                toast(ctx, if (ok == list.size) "נמחק" else "נמחקו $ok מתוך ${list.size}")
                act.filesVersion++
            }
        }
    }
}

@Composable
fun CloudPickDialog(onDismiss: () -> Unit, onCloud: (CloudKind) -> Unit, onPhotos: (() -> Unit)? = null, onPick: (String) -> Unit) {
    val ctx = LocalContext.current
    val others = QuickTargets.drop(1).filter { t -> isInstalled(ctx, t.second) && CloudKind.entries.none { it.appPkg == t.second } }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("שמירה בענן") },
        text = {
            Column {
                CloudKind.entries.forEach { k ->
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { onCloud(k) }.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        CloudIcon(k, 30.dp); Spacer(Modifier.width(12.dp))
                        Column {
                            Text(k.title, fontSize = 16.sp)
                            Text(if (k.connected) "בתוך הגלריה — בוחרים תיקייה ומעלים" else "התחברות ואז העלאה", fontSize = 12.sp, color = Muted)
                        }
                    }
                }
                if (onPhotos != null) Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { onPhotos() }.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    GPhotosIcon(30.dp); Spacer(Modifier.width(12.dp))
                    Column {
                        Text("גוגל תמונות", fontSize = 16.sp)
                        Text("לספרייה, לאלבום קיים או לאלבום חדש", fontSize = 12.sp, color = Muted)
                    }
                }
                others.forEach { (name, pkg) ->
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { onPick(pkg) }.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text("📤", fontSize = 24.sp); Spacer(Modifier.width(12.dp)); Text("שליחה ב$name", fontSize = 16.sp)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("ביטול") } },
    )
}

@Composable
private fun HomeCard(content: @Composable () -> Unit) {
    Column(Modifier.padding(horizontal = 12.dp).fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(CardBg).padding(vertical = 6.dp)) { content() }
}

private data class Cat8(val title: String, val emoji: String, val color: androidx.compose.ui.graphics.Color, val go: (MainActivity) -> Unit)

/** key → title of every category circle (keys = titles, stable) */
val HomeCatNames: Map<String, String> get() = homeCats.associate { it.title to "${it.emoji} ${it.title}" }

private val homeCats = listOf(
    Cat8("תמונות", "🖼️", androidx.compose.ui.graphics.Color(0xFFFDE2E7)) { a -> a.cat = Cat.ALL; a.gFilter = GFilter(type = 1); a.tab = 0 },
    Cat8("סרטונים", "🎬", androidx.compose.ui.graphics.Color(0xFFEDE4FB)) { a -> a.cat = Cat.ALL; a.gFilter = GFilter(type = 2); a.tab = 0 },
    Cat8("אודיו", "🎵", androidx.compose.ui.graphics.Color(0xFFE4E8FC)) { a -> a.filesKind = FileKind.AUDIO },
    Cat8("מסמכים", "📄", androidx.compose.ui.graphics.Color(0xFFFFF0DC)) { a -> a.filesKind = FileKind.DOCS },
    Cat8("הורדות", "⬇️", androidx.compose.ui.graphics.Color(0xFFDDF5EE)) { a ->
        a.filesPath = listOf(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS))
    },
    Cat8("התקנות", "📦", androidx.compose.ui.graphics.Color(0xFFEFF7DC)) { a -> a.filesKind = FileKind.APK },
    Cat8("PDF", "📕", androidx.compose.ui.graphics.Color(0xFFFDE4E1)) { a -> a.filesKind = FileKind.PDF },
    Cat8("ארכיונים", "🗜️", androidx.compose.ui.graphics.Color(0xFFE9EBEF)) { a -> a.filesKind = FileKind.ARCHIVE },
)

/** Coloured circles like Samsung's "My Files" */
@Composable
private fun CategoriesCard(act: MainActivity) {
    Column(Modifier.padding(top = 8.dp)) {
        HomeCard {
            val off = Prefs.fCatsOff.split(',').toSet()
            homeCats.filter { it.title !in off }.chunked(4).forEach { row ->
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                    row.forEach { c ->
                        Column(
                            Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).clickable { c.go(act) }.padding(vertical = 6.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Box(Modifier.size(52.dp).clip(androidx.compose.foundation.shape.CircleShape).background(c.color), contentAlignment = Alignment.Center) {
                                Text(c.emoji, fontSize = 22.sp)
                            }
                            Spacer(Modifier.height(6.dp))
                            Text(c.title, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                        }
                    }
                }
            }
        }
    }
}

/** "N new files recently" with thumbnails */
@Composable
private fun RecentStrip(recent: List<File>, onOpen: (File) -> Unit, onAll: () -> Unit) {
    val weekAgo = System.currentTimeMillis() - 7 * 86_400_000L
    val newCount = recent.count { it.lastModified() > weekAgo }
    Column(Modifier.padding(top = 12.dp)) {
        HomeCard {
            Row(Modifier.fillMaxWidth().clickable(onClick = onAll).padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(if (newCount > 0) "${fmtNum(newCount)} קבצים חדשים נוספו לאחרונה" else "קבצים אחרונים",
                    fontWeight = FontWeight.Bold, fontSize = 16.sp, modifier = Modifier.weight(1f))
                Text("‹", fontSize = 22.sp, color = Muted)
            }
            if (recent.isEmpty()) Hint("אין קבצים מהזמן האחרון")
            else LazyRow(contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(bottom = 10.dp)) {
                items(recent.take(15), key = { it.absolutePath }) { f ->
                    Box(Modifier.size(width = 96.dp, height = 104.dp).clip(RoundedCornerShape(14.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant).clickable { onOpen(f) }) {
                        val t = typeOf(f)
                        if (t == 3 || t == 4) {
                            coil3.compose.AsyncImage(
                                model = coil3.request.ImageRequest.Builder(LocalContext.current).data(f).size(300).build(),
                                contentDescription = null, contentScale = androidx.compose.ui.layout.ContentScale.Crop, modifier = Modifier.fillMaxSize(),
                            )
                        } else Text(emojiFor(f), fontSize = 34.sp, modifier = Modifier.align(Alignment.Center).padding(bottom = 16.dp))
                        Text(f.name, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            color = androidx.compose.ui.graphics.Color.White,
                            modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                                .background(androidx.compose.ui.graphics.Color(0x77000000)).padding(horizontal = 6.dp, vertical = 3.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun StorageRow(emoji: String, title: String, space: FileRepo.Space?, onClick: () -> Unit) {
    val ctx = LocalContext.current
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 18.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(emoji, fontSize = 26.sp)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 17.sp, fontWeight = FontWeight.Medium)
            if (space != null && space.total > 0) {
                val pct = (space.used * 100 / space.total).toInt()
                Text("נוצל: $pct%", color = MaterialTheme.colorScheme.primary, fontSize = 14.sp)
            }
        }
        if (space != null && space.total > 0) Column(horizontalAlignment = Alignment.End) {
            Text("${fmtSize(ctx, space.used)} מתוך ${fmtSize(ctx, space.total)}", fontSize = 12.sp, color = Muted)
            Spacer(Modifier.height(4.dp))
            Box(Modifier.size(width = 110.dp, height = 8.dp).clip(RoundedCornerShape(4.dp)).background(MaterialTheme.colorScheme.surfaceVariant)) {
                Box(Modifier.fillMaxHeight().fillMaxWidth(space.used.toFloat() / space.total).clip(RoundedCornerShape(4.dp))
                    .background(MaterialTheme.colorScheme.primary))
            }
        }
    }
}

/** Cloud row: Google Drive and OneDrive open inside the gallery (direct connection) */
@Composable
private fun CloudRow(act: MainActivity, k: CloudKind) {
    val sub = if (k.connected) listOf(k.email, k.free.ifBlank { null }?.let { "פנוי $it" }).filter { !it.isNullOrBlank() }.joinToString(" · ").ifBlank { "מחובר" }
        else "התחברות לגישה מתוך הגלריה"
    Row(Modifier.fillMaxWidth().clickable { act.openCloud(k) }.padding(start = 18.dp, end = 8.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        CloudIcon(k, 34.dp)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(k.title, fontSize = 17.sp, fontWeight = FontWeight.Medium)
            Text(sub, color = MaterialTheme.colorScheme.primary, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun FilesPermission() {
    val ctx = LocalContext.current
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("📁", fontSize = 56.sp)
        Spacer(Modifier.height(12.dp))
        Text("גישה לקבצים", fontSize = 22.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        Text(
            "כדי לדפדף בכל התיקיות, לחפש ולפתוח מסמכים צריך לאשר \"גישה לניהול כל הקבצים\". במסך שייפתח, הפעל את המתג וחזור לכאן.",
            textAlign = TextAlign.Center, color = Muted,
        )
        Spacer(Modifier.height(20.dp))
        Button(onClick = {
            try {
                ctx.startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:${ctx.packageName}")))
            } catch (e: Exception) {
                ctx.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
            }
        }) { Text("פתיחת ההגדרה") }
    }
}

@Composable
private fun Section(t: String) {
    Text(t, fontWeight = FontWeight.Bold, fontSize = 16.sp, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 18.dp, bottom = 8.dp))
}

@Composable
private fun Hint(t: String) {
    Text(t, color = Muted, modifier = Modifier.fillMaxWidth().padding(24.dp), textAlign = TextAlign.Center)
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Tile(emoji: String, title: String, modifier: Modifier, small: Boolean = false, onLong: (() -> Unit)? = null, onClick: () -> Unit) {
    Column(
        modifier.clip(RoundedCornerShape(14.dp)).background(CardBg).combinedClickable(onClick = onClick, onLongClick = onLong)
            .padding(vertical = if (small) 10.dp else 14.dp, horizontal = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(emoji, fontSize = if (small) 22.sp else 26.sp)
        Spacer(Modifier.height(4.dp))
        Text(title, fontSize = if (small) 12.sp else 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FileRow(
    f: File, showFolder: Boolean, selecting: Boolean, selected: Boolean,
    onClick: (File) -> Unit, onLong: (File) -> Unit,
    onRename: (File) -> Unit, onDelete: (File) -> Unit, onCopy: (File) -> Unit, onMove: (File) -> Unit,
) {
    val ctx = LocalContext.current
    var menu by remember { mutableStateOf(false) }
    val sub = remember(f, f.lastModified()) {
        if (f.isDirectory) "${f.listFiles()?.count { Prefs.fHidden || !it.name.startsWith(".") } ?: 0} פריטים · ${fmtDay(f.lastModified())}"
        else buildString {
            append(fmtSize(ctx, f.length())); append(" · "); append(fmtDay(f.lastModified()))
            if (showFolder) { append(" · "); append(f.parentFile?.name ?: "") }
        }
    }
    Column(Modifier.background(if (selected) MaterialTheme.colorScheme.secondaryContainer else androidx.compose.ui.graphics.Color.Transparent)) {
        Row(
            Modifier.fillMaxWidth().combinedClickable(onClick = { onClick(f) }, onLongClick = { onLong(f) })
                .padding(start = 16.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.width(36.dp), contentAlignment = Alignment.Center) {
                if (selecting) SelectDot(selected, 24.dp) else Text(emojiFor(f), fontSize = 24.sp)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(f.name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                Text(sub, fontSize = 12.sp, color = Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (!selecting) Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "עוד", tint = Muted) }
                DropdownMenu(menu, { menu = false }) {
                    if (!f.isDirectory) {
                        DropdownMenuItem({ Text("פתיחה") }, { menu = false; FileRepo.open(ctx, f) })
                        DropdownMenuItem({ Text("פתיחה באמצעות…") }, { menu = false; FileRepo.open(ctx, f, chooser = true) })
                    }
                    DropdownMenuItem({ Text("שיתוף") }, { menu = false; FileRepo.share(ctx, listOf(f)) })
                    if (!f.isDirectory && typeOf(f) == 5 && SederYom.installed(ctx))
                        DropdownMenuItem({ Text("🎙️ תמלול בסדר יום") }, { menu = false; SederYom.transcribe(ctx, f) })
                    quickTarget(ctx)?.let { t -> DropdownMenuItem({ Text("שליחה ב${t.first}") }, { menu = false; FileRepo.share(ctx, listOf(f), t.second) }) }
                    DropdownMenuItem({ Text("העתקה") }, { menu = false; onCopy(f) })
                    DropdownMenuItem({ Text("העברה") }, { menu = false; onMove(f) })
                    if (f.isDirectory) DropdownMenuItem({ Text("📌 הוספה לגישה מהירה") }, { menu = false; FileRepo.addQuick(f); toast(ctx, "נוסף לגישה מהירה") })
                    DropdownMenuItem({ Text("שינוי שם") }, { menu = false; onRename(f) })
                    if (!f.isDirectory) DropdownMenuItem({ Text("🔒 לתיקייה הנעולה") }, {
                        menu = false
                        if (Vault.addFiles(ctx, listOf(f)) == 1) { toast(ctx, "\"${f.name}\" עבר לתיקייה הנעולה"); (ctx as? MainActivity)?.let { it.filesVersion++ } }
                        else toast(ctx, "ההעברה נכשלה")
                    })
                    DropdownMenuItem({ Text("מחיקה", color = Danger) }, { menu = false; onDelete(f) })
                }
            }
        }
        HorizontalDivider(Modifier.padding(start = 64.dp), color = MaterialTheme.colorScheme.surfaceVariant)
    }
}


/** Where to put the photos in Google Photos */
@Composable
fun GPhotosTargetDialog(items: List<MediaItem>, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val act = ctx as MainActivity
    var naming by remember { mutableStateOf(false) }
    val albums = remember(GPhotos.version) { GPhotos.albums(ctx) }
    if (naming) {
        NameDialog("אלבום חדש בגוגל תמונות", "", onDismiss = { naming = false }) { n ->
            naming = false; onDismiss(); act.uploadToGooglePhotos("x:${System.currentTimeMillis()}", n.trim(), items)
        }
        return
    }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("העלאה לגוגל תמונות · ${items.size}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                @Composable fun opt(icon: String, title: String, sub: String?, onClick: () -> Unit) =
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(icon, fontSize = 22.sp); Spacer(Modifier.width(12.dp))
                        Column { Text(title, fontSize = 16.sp); if (sub != null) Text(sub, fontSize = 12.sp, color = Muted) }
                    }
                opt("🖼️", "לספרייה, בלי אלבום", null) { onDismiss(); act.uploadToGooglePhotos(GPhotos.LIBRARY, "", items) }
                opt("➕", "אלבום חדש…", null) { naming = true }
                if (albums.isNotEmpty()) Text("אלבומים שהגלריה יצרה בגוגל תמונות", fontSize = 13.sp, color = Muted, modifier = Modifier.padding(start = 12.dp, top = 10.dp, bottom = 4.dp))
                albums.forEach { (key, title) -> opt("📚", title, null) { onDismiss(); act.uploadToGooglePhotos(key, title, items) } }
                Text("גוגל מאפשרת להוסיף תמונות רק לאלבומים שהגלריה עצמה יצרה, ולכן אלבומים אחרים שלך בגוגל תמונות לא מופיעים כאן.",
                    fontSize = 12.sp, color = Muted, modifier = Modifier.padding(12.dp))
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("ביטול") } },
    )
}
