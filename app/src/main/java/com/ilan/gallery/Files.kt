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

fun sortFiles(list: List<File>): List<File> {
    val base: Comparator<File> = when (Prefs.fSort) {
        1 -> compareBy<File> { it.lastModified() }
        2 -> compareBy<File> { if (it.isDirectory) 0L else it.length() }
        3 -> compareBy<File> { it.extension.lowercase() }.thenBy { it.name.lowercase() }
        else -> compareBy<File> { it.name.lowercase() }
    }
    val dir = if (Prefs.fDesc) base.reversed() else base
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

    fun quick(ctx: Context): List<Quick> = listOfNotNull(
        Quick("הורדות", "⬇️", Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)),
        Quick("מסמכים", "🗂️", Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS)),
        Quick("מסמכי וואטסאפ", "💬", File(root, "Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Documents")),
        Quick("הקלטות", "🎙️", File(root, "Recordings")),
        Quick("כל האחסון", "📱", root),
        sdCard(ctx)?.let { Quick("כרטיס SD", "💾", it) },
    ).filter { it.dir.isDirectory }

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

    fun search(ctx: Context, q: String): List<File> =
        query(ctx, "${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ?", arrayOf("%$q%"), 200)

    fun list(dir: File): List<File> =
        sortFiles((dir.listFiles() ?: emptyArray()).filter { Prefs.fHidden || !it.name.startsWith(".") })

    fun mime(f: File): String = MimeTypeMap.getSingleton().getMimeTypeFromExtension(f.extension.lowercase()) ?: "*/*"

    fun open(ctx: Context, f: File, chooser: Boolean = false) {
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

    private fun uniqueTarget(dir: File, name: String): File {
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

    var version by remember { mutableIntStateOf(0) }
    var results by remember { mutableStateOf<List<File>?>(null) }
    var recent by remember { mutableStateOf<List<File>>(emptyList()) }
    var renaming by remember { mutableStateOf<File?>(null) }
    var deleting by remember { mutableStateOf<List<File>>(emptyList()) }
    var selected by remember { mutableStateOf(setOf<String>()) }
    var sortMenu by remember { mutableStateOf(false) }
    val q = act.filesQuery.trim()
    val dir = act.filesPath.lastOrNull()
    val kind = act.filesKind
    val home = q.isEmpty() && dir == null && kind == null

    LaunchedEffect(q, dir, kind) { selected = emptySet() }
    BackHandler(selected.isNotEmpty() || q.isNotEmpty() || dir != null || kind != null) {
        when {
            selected.isNotEmpty() -> selected = emptySet()
            q.isNotEmpty() -> act.filesQuery = ""
            kind != null -> act.filesKind = null
            else -> act.filesPath = act.filesPath.dropLast(1)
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
    LaunchedEffect(version, act.resumeTick) {
        recent = withContext(Dispatchers.IO) { FileRepo.byKinds(ctx, docKinds, 25) }
    }
    val quick = remember(act.resumeTick) { FileRepo.quick(ctx) }
    val raw: List<File> = when {
        q.isNotEmpty() || kind != null -> results ?: emptyList()
        dir != null -> remember(dir, version, act.resumeTick, Prefs.fHidden) { FileRepo.list(dir) }
        else -> recent
    }
    val shown = remember(raw, act.filesType, Prefs.fSort, Prefs.fDesc, Prefs.fFoldersFirst, home) {
        val f = if (act.filesType == 0) raw else raw.filter { typeOf(it) == act.filesType }
        if (home) f else sortFiles(f)
    }
    val selFiles = shown.filter { it.absolutePath in selected }

    fun toggle(f: File) {
        if (f.isDirectory && !Prefs.fSelectDirs) { toast(ctx, "בחירת תיקיות כבויה בהגדרות"); return }
        selected = if (f.absolutePath in selected) selected - f.absolutePath else selected + f.absolutePath
    }
    val onClick: (File) -> Unit = { f ->
        when {
            selected.isNotEmpty() -> toggle(f)
            f.isDirectory -> { act.filesQuery = ""; act.filesKind = null; act.filesPath = act.filesPath + f }
            else -> {
                // photos & videos open in our own viewer, together with the rest of their folder
                val m = if (typeOf(f) == 3 || typeOf(f) == 4) Repo.media.firstOrNull { it.data == f.absolutePath } else null
                if (m != null) {
                    val siblings = Repo.media.filter { File(it.data).parent == f.parent }
                    act.go(Screen.Viewer(siblings.map { it.id }, siblings.indexOf(m).coerceAtLeast(0)))
                } else FileRepo.open(ctx, f)
            }
        }
    }
    val onLong: (File) -> Unit = { f ->
        if (selected.isEmpty() && Prefs.haptic) haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        toggle(f)
    }

    Column(Modifier.fillMaxSize()) {
        if (selected.isNotEmpty()) {
            val files = selFiles.filter { it.isFile }
            val dirs = selFiles.size - files.size
            SelectionBar(
                selected.size,
                fmtSize(ctx, files.sumOf { it.length() }) + if (dirs > 0) " + ${dirs} תיקיות" else "",
                onClear = { selected = emptySet() },
                onAll = { selected = shown.filter { Prefs.fSelectDirs || it.isFile }.map { it.absolutePath }.toSet() },
            ) {
                BarAction("📤", "שיתוף") { FileRepo.share(ctx, selFiles) }
                QuickShareAction { pkg -> FileRepo.share(ctx, selFiles, pkg) }
                BarAction("📋", "העתקה") { act.clip = selFiles; act.clipMove = false; selected = emptySet(); toast(ctx, "עבור לתיקיית היעד ולחץ \"הדבקה כאן\"") }
                BarAction("✂️", "העברה") { act.clip = selFiles; act.clipMove = true; selected = emptySet(); toast(ctx, "עבור לתיקיית היעד ולחץ \"הדבקה כאן\"") }
                BarAction("✏️", "שם", selFiles.size == 1) { renaming = selFiles.first() }
                BarAction("🗑️", "מחיקה") { deleting = selFiles }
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
            else -> TopBar("הקבצים שלי") { SettingsButton { settings = true } }
        }
        OutlinedTextField(
            value = act.filesQuery, onValueChange = { act.filesQuery = it },
            placeholder = { Text("חיפוש קובץ לפי שם") },
            leadingIcon = { Icon(Icons.Filled.Search, null) },
            trailingIcon = { if (act.filesQuery.isNotEmpty()) IconButton(onClick = { act.filesQuery = "" }) { Icon(Icons.Filled.Clear, "ניקוי") } },
            singleLine = true, shape = RoundedCornerShape(14.dp),
            colors = OutlinedTextFieldDefaults.colors(unfocusedContainerColor = CardBg, focusedContainerColor = CardBg),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
        )
        if (!home) {
            // quick filters + sort
            Row(verticalAlignment = Alignment.CenterVertically) {
                LazyRow(Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 10.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    itemsIndexed(TypeFilters) { i, t -> FilterChip(selected = act.filesType == i, onClick = { act.filesType = i }, label = { Text(t) }) }
                }
                Box {
                    TextButton(onClick = { sortMenu = true }) { Text("↕ " + listOf("שם", "תאריך", "גודל", "סוג")[Prefs.fSort]) }
                    DropdownMenu(sortMenu, { sortMenu = false }) {
                        listOf("שם", "תאריך", "גודל", "סוג").forEachIndexed { i, t ->
                            DropdownMenuItem({ Text((if (Prefs.fSort == i) "✓ " else "") + t) }, { Prefs.fSort = i; sortMenu = false })
                        }
                        HorizontalDivider()
                        DropdownMenuItem({ Text(if (Prefs.fDesc) "✓ סדר יורד" else "סדר יורד") }, { Prefs.fDesc = !Prefs.fDesc; sortMenu = false })
                    }
                }
            }
        }

        LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(bottom = 16.dp)) {
            if (home) {
                item { Section("גישה מהירה") }
                item {
                    Column(Modifier.padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        quick.chunked(2).forEach { row ->
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                row.forEach { qf -> Tile(qf.emoji, qf.title, Modifier.weight(1f)) { act.filesPath = listOf(qf.dir) } }
                                if (row.size == 1) Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }
                item { Section("לפי סוג") }
                item {
                    Column(Modifier.padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        FileKind.entries.chunked(4).forEach { row ->
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                row.forEach { k -> Tile(k.emoji, k.title, Modifier.weight(1f), small = true) { act.filesKind = k } }
                            }
                        }
                    }
                }
                item { Section("מסמכים אחרונים") }
                if (shown.isEmpty()) item { Hint("אין מסמכים אחרונים") }
            } else if ((q.isNotEmpty() || kind != null) && results == null) {
                item { Hint("מחפש…") }
            } else if (shown.isEmpty()) {
                item { Hint(if (act.filesType != 0) "אין כאן קבצים מהסוג הזה" else if (q.isNotEmpty()) "לא נמצאו קבצים בשם הזה" else if (dir != null) "התיקייה ריקה" else "אין קבצים מהסוג הזה") }
            }
            items(shown, key = { it.absolutePath }) { f ->
                FileRow(f, showFolder = dir == null, selecting = selected.isNotEmpty(), selected = f.absolutePath in selected,
                    onClick = onClick, onLong = onLong,
                    onRename = { renaming = it }, onDelete = { deleting = listOf(it) },
                    onCopy = { act.clip = listOf(it); act.clipMove = false; toast(ctx, "עבור לתיקיית היעד ולחץ \"הדבקה כאן\"") },
                    onMove = { act.clip = listOf(it); act.clipMove = true; toast(ctx, "עבור לתיקיית היעד ולחץ \"הדבקה כאן\"") })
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
                        version++
                    }
                }) { Text("הדבקה כאן") }
            }
        }
    }

    if (settings) FilesSettings { settings = false }
    renaming?.let { f ->
        NameDialog("שינוי שם", f.name, onDismiss = { renaming = null }) { n ->
            val target = File(f.parentFile, n)
            if (target.exists()) toast(ctx, "כבר קיים קובץ בשם הזה")
            else if (f.renameTo(target)) { FileRepo.scan(ctx, f.absolutePath, target.absolutePath); version++; selected = emptySet() }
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
                version++
            }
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

@Composable
private fun Tile(emoji: String, title: String, modifier: Modifier, small: Boolean = false, onClick: () -> Unit) {
    Column(
        modifier.clip(RoundedCornerShape(14.dp)).background(CardBg).clickable(onClick = onClick)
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
                    quickTarget(ctx)?.let { t -> DropdownMenuItem({ Text("שליחה ב${t.first}") }, { menu = false; FileRepo.share(ctx, listOf(f), t.second) }) }
                    DropdownMenuItem({ Text("העתקה") }, { menu = false; onCopy(f) })
                    DropdownMenuItem({ Text("העברה") }, { menu = false; onMove(f) })
                    DropdownMenuItem({ Text("שינוי שם") }, { menu = false; onRename(f) })
                    DropdownMenuItem({ Text("מחיקה", color = Danger) }, { menu = false; onDelete(f) })
                }
            }
        }
        HorizontalDivider(Modifier.padding(start = 64.dp), color = MaterialTheme.colorScheme.surfaceVariant)
    }
}
