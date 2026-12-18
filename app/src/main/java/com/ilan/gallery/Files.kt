package com.ilan.gallery

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.provider.Settings
import android.webkit.MimeTypeMap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File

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

fun emojiFor(f: File): String {
    if (f.isDirectory) return "📁"
    val e = f.extension.lowercase()
    FileKind.entries.find { e in it.exts }?.let { return it.emoji }
    return when (e) { in imageExts -> "🖼️"; in videoExts -> "🎬"; else -> "📄" }
}

object FileRepo {
    val root: File get() = Environment.getExternalStorageDirectory()

    data class Quick(val title: String, val emoji: String, val dir: File)

    fun quick(): List<Quick> = listOf(
        Quick("הורדות", "⬇️", Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)),
        Quick("מסמכים", "🗂️", Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS)),
        Quick("מסמכי וואטסאפ", "💬", File(root, "Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Documents")),
        Quick("הקלטות", "🎙️", File(root, "Recordings")),
        Quick("כל האחסון", "📱", root),
    ).filter { it.dir.isDirectory }

    private fun query(ctx: Context, sel: String, args: Array<String>, limit: Int): List<File> {
        val b = Bundle().apply {
            putString(ContentResolver.QUERY_ARG_SQL_SELECTION, sel)
            putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, args)
            putString(ContentResolver.QUERY_ARG_SQL_SORT_ORDER, "${MediaStore.MediaColumns.DATE_MODIFIED} DESC")
            putInt(ContentResolver.QUERY_ARG_LIMIT, limit)
        }
        val out = ArrayList<File>()
        try {
            ctx.contentResolver.query(MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL), arrayOf(MediaStore.MediaColumns.DATA), b, null)?.use { c ->
                while (c.moveToNext()) {
                    val p = c.getString(0) ?: continue
                    if (p.contains("/Android/data/") || p.contains("/.")) continue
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
        (dir.listFiles() ?: emptyArray()).filter { !it.name.startsWith(".") }
            .sortedWith(compareBy<File>({ !it.isDirectory }, { it.name.lowercase() }))

    fun open(ctx: Context, f: File) {
        try {
            val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", f)
            val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(f.extension.lowercase()) ?: "*/*"
            ctx.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
        } catch (e: Exception) {
            toast(ctx, "אין אפליקציה שפותחת קובץ כזה")
        }
    }

    fun share(ctx: Context, f: File) {
        try {
            val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", f)
            val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(f.extension.lowercase()) ?: "*/*"
            val i = Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            ctx.startActivity(Intent.createChooser(i, "שיתוף"))
        } catch (e: Exception) {
            toast(ctx, "לא ניתן לשתף את הקובץ")
        }
    }

    fun scan(ctx: Context, vararg paths: String) = MediaScannerConnection.scanFile(ctx, arrayOf(*paths), null, null)
}

@Composable
fun FilesScreen(act: MainActivity) {
    val ctx = LocalContext.current
    val allowed = remember(act.resumeTick) { Environment.isExternalStorageManager() }
    if (!allowed) { FilesPermission(); return }

    var version by remember { mutableIntStateOf(0) }
    var results by remember { mutableStateOf<List<File>?>(null) }
    var recent by remember { mutableStateOf<List<File>>(emptyList()) }
    var renaming by remember { mutableStateOf<File?>(null) }
    var deleting by remember { mutableStateOf<File?>(null) }
    val q = act.filesQuery.trim()
    val dir = act.filesPath.lastOrNull()
    val kind = act.filesKind

    BackHandler(q.isNotEmpty() || dir != null || kind != null) {
        when {
            q.isNotEmpty() -> act.filesQuery = ""
            kind != null -> act.filesKind = null
            else -> act.filesPath = act.filesPath.dropLast(1)
        }
    }

    // search / by-type results
    LaunchedEffect(q, kind, version) {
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
    val dirItems = remember(dir, version, act.resumeTick) { dir?.let { FileRepo.list(it) } ?: emptyList() }

    Column(Modifier.fillMaxSize()) {
        when {
            q.isNotEmpty() -> TopBar("הקבצים שלי", "תוצאות חיפוש")
            kind != null -> TopBar("${kind.emoji} ${kind.title}", results?.let { "${fmtNum(it.size)} קבצים" }, onBack = { act.filesKind = null })
            dir != null -> TopBar(
                if (dir == FileRepo.root) "כל האחסון" else dir.name,
                dir.absolutePath.removePrefix(FileRepo.root.absolutePath).ifBlank { "/" },
                onBack = { act.filesPath = act.filesPath.dropLast(1) },
            )
            else -> TopBar("הקבצים שלי")
        }
        OutlinedTextField(
            value = act.filesQuery, onValueChange = { act.filesQuery = it },
            placeholder = { Text("חיפוש קובץ לפי שם") },
            leadingIcon = { Icon(Icons.Filled.Search, null) },
            trailingIcon = { if (act.filesQuery.isNotEmpty()) IconButton(onClick = { act.filesQuery = "" }) { Icon(Icons.Filled.Clear, "ניקוי") } },
            singleLine = true, shape = RoundedCornerShape(14.dp),
            colors = OutlinedTextFieldDefaults.colors(unfocusedContainerColor = Color.White, focusedContainerColor = Color.White),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
        )

        val onFile: (File) -> Unit = { f ->
            if (f.isDirectory) { act.filesQuery = ""; act.filesKind = null; act.filesPath = act.filesPath + f } else FileRepo.open(ctx, f)
        }
        val onRename: (File) -> Unit = { renaming = it }
        val onDelete: (File) -> Unit = { deleting = it }

        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 16.dp)) {
            when {
                q.isNotEmpty() || kind != null -> {
                    val r = results
                    if (r == null) item { Hint("מחפש…") }
                    else if (r.isEmpty()) item { Hint(if (q.isNotEmpty()) "לא נמצאו קבצים בשם הזה" else "אין קבצים מהסוג הזה") }
                    else items(r, key = { it.absolutePath }) { f -> FileRow(f, true, onFile, onRename, onDelete) }
                }
                dir != null -> {
                    if (dirItems.isEmpty()) item { Hint("התיקייה ריקה") }
                    items(dirItems, key = { it.absolutePath }) { f -> FileRow(f, false, onFile, onRename, onDelete) }
                }
                else -> {
                    item { Section("גישה מהירה") }
                    item {
                        Column(Modifier.padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            FileRepo.quick().chunked(2).forEach { row ->
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    row.forEach { qf ->
                                        Tile(qf.emoji, qf.title, Modifier.weight(1f)) { act.filesPath = listOf(qf.dir) }
                                    }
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
                    if (recent.isEmpty()) item { Hint("אין מסמכים אחרונים") }
                    items(recent, key = { "r" + it.absolutePath }) { f -> FileRow(f, true, onFile, onRename, onDelete) }
                }
            }
        }
    }

    renaming?.let { f ->
        NameDialog("שינוי שם", f.name, onDismiss = { renaming = null }) { n ->
            val target = File(f.parentFile, n)
            if (target.exists()) toast(ctx, "כבר קיים קובץ בשם הזה")
            else if (f.renameTo(target)) { FileRepo.scan(ctx, f.absolutePath, target.absolutePath); version++ }
            else toast(ctx, "לא ניתן לשנות את השם")
            renaming = null
        }
    }
    deleting?.let { f ->
        ConfirmDialog(
            "למחוק לצמיתות?",
            "\"${f.name}\" יימחק מהטלפון ואי אפשר יהיה לשחזר אותו." + if (f.isDirectory) "\nכל מה שבתוך התיקייה יימחק גם הוא." else "",
            "מחיקה", onDismiss = { deleting = null },
        ) {
            val ok = if (f.isDirectory) f.deleteRecursively() else f.delete()
            if (ok) { FileRepo.scan(ctx, f.absolutePath); version++; toast(ctx, "נמחק") } else toast(ctx, "לא ניתן למחוק")
            deleting = null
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
        modifier.clip(RoundedCornerShape(14.dp)).background(Color.White).clickable(onClick = onClick)
            .padding(vertical = if (small) 10.dp else 14.dp, horizontal = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(emoji, fontSize = if (small) 22.sp else 26.sp)
        Spacer(Modifier.height(4.dp))
        Text(title, fontSize = if (small) 12.sp else 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun FileRow(f: File, showFolder: Boolean, onClick: (File) -> Unit, onRename: (File) -> Unit, onDelete: (File) -> Unit) {
    val ctx = LocalContext.current
    var menu by remember { mutableStateOf(false) }
    val sub = remember(f) {
        if (f.isDirectory) "${f.listFiles()?.count { !it.name.startsWith(".") } ?: 0} פריטים"
        else buildString {
            append(fmtSize(ctx, f.length())); append(" · "); append(fmtDay(f.lastModified()))
            if (showFolder) { append(" · "); append(f.parentFile?.name ?: "") }
        }
    }
    Column {
        Row(
            Modifier.fillMaxWidth().clickable { onClick(f) }.padding(start = 16.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.width(36.dp), contentAlignment = Alignment.Center) { Text(emojiFor(f), fontSize = 24.sp) }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(f.name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                Text(sub, fontSize = 12.sp, color = Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "עוד", tint = Muted) }
                DropdownMenu(menu, { menu = false }) {
                    if (!f.isDirectory) {
                        DropdownMenuItem({ Text("פתיחה") }, { menu = false; FileRepo.open(ctx, f) })
                        DropdownMenuItem({ Text("שיתוף") }, { menu = false; FileRepo.share(ctx, f) })
                    }
                    DropdownMenuItem({ Text("שינוי שם") }, { menu = false; onRename(f) })
                    DropdownMenuItem({ Text("מחיקה") }, { menu = false; onDelete(f) })
                }
            }
        }
        HorizontalDivider(Modifier.padding(start = 64.dp), color = Color(0xFFE9EAF0))
    }
}
