package com.ilan.gallery

import android.content.ClipData
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** "Choose a file" for other apps (attach in WhatsApp, Gmail…): recent files, folders and search */
class PickerActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        Prefs.init(this)
        val type = intent.type ?: "*/*"
        val multi = intent.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE, false)
        setContent {
            AppTheme {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    Picker(type, multi, onCancel = { setResult(RESULT_CANCELED); finish() }) { files -> deliver(files) }
                }
            }
        }
    }

    private fun deliver(files: List<File>) {
        val uris = files.map { androidx.core.content.FileProvider.getUriForFile(this, "$packageName.files", it) }
        val res = Intent().setData(uris.first()).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        if (uris.size > 1 || intent.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE, false)) {
            val clip = ClipData.newRawUri("", uris[0]); uris.drop(1).forEach { clip.addItem(ClipData.Item(it)) }
            res.clipData = clip
        }
        setResult(RESULT_OK, res); finish()
    }
}

private fun matches(type: String, f: File): Boolean {
    if (f.isDirectory) return true
    if (type == "*/*" || type.isBlank()) return true
    val m = FileRepo.mime(f)
    return if (type.endsWith("/*")) m.startsWith(type.removeSuffix("*")) else m == type
}

@Composable
private fun Picker(type: String, multi: Boolean, onCancel: () -> Unit, onDone: (List<File>) -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var tab by remember { mutableIntStateOf(0) }        // 0 recent, 1 folders
    var path by remember { mutableStateOf(listOf(FileRepo.root)) }
    var q by remember { mutableStateOf("") }
    var picked by remember { mutableStateOf(listOf<File>()) }
    var files by remember { mutableStateOf<List<File>?>(null) }
    val noAccess = !android.os.Environment.isExternalStorageManager()
    LaunchedEffect(tab, path, q) {
        files = null
        files = withContext(Dispatchers.IO) {
            try {
                when {
                    q.isNotBlank() -> FileRepo.search(ctx, q)
                    tab == 0 -> FileRepo.recent(ctx, 60, 300)
                    else -> sortFiles(FileRepo.list(path.last()))
                }.filter { matches(type, it) }
            } catch (_: Exception) { emptyList() }
        }
    }
    BackHandler { if (tab == 1 && path.size > 1 && q.isBlank()) path = path.dropLast(1) else onCancel() }
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).statusBarsPadding().navigationBarsPadding()) {
        TopBar("בחירת קובץ", if (type == "*/*") "גלריה+" else "סוג: $type", onBack = onCancel) {
            if (multi && picked.isNotEmpty()) Button(onClick = { onDone(picked) }, modifier = Modifier.padding(end = 8.dp)) { Text("צירוף ${picked.size}") }
        }
        OutlinedTextField(q, { q = it }, Modifier.fillMaxWidth().padding(horizontal = 12.dp), placeholder = { Text("חיפוש בכל הקבצים") },
            leadingIcon = { Icon(AppIcons.Search, null) }, singleLine = true, shape = RoundedCornerShape(24.dp))
        if (q.isBlank()) Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SoftChip("אחרונים", tab == 0) { tab = 0 }
            SoftChip("הורדות", tab == 1 && path.last().name == "Download") { tab = 1; path = listOf(FileRepo.root, File(FileRepo.root, "Download")) }
            SoftChip("כל האחסון", tab == 1 && path.size == 1) { tab = 1; path = listOf(FileRepo.root) }
        }
        if (tab == 1 && q.isBlank() && path.size > 1) LazyRow(contentPadding = PaddingValues(horizontal = 12.dp)) {
            items(path.indices.toList()) { i ->
                Text((if (i == 0) "אחסון" else path[i].name) + if (i < path.lastIndex) "  ›  " else "", color = MaterialTheme.colorScheme.primary,
                    fontSize = 13.sp, modifier = Modifier.clickable { path = path.take(i + 1) })
            }
        }
        if (noAccess) Text("כדי לראות את כל הקבצים צריך לאשר לגלריה+ \"גישה לכל הקבצים\" (הגדרות הקבצים ← פרטיות).", color = Muted, fontSize = 13.sp, modifier = Modifier.padding(12.dp))
        val list = files
        if (list == null) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        else if (list.isEmpty()) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("אין קבצים מתאימים", color = Muted) }
        else LazyColumn(Modifier.fillMaxSize()) {
            items(list, key = { it.absolutePath }) { f ->
                val on = f in picked
                Row(Modifier.fillMaxWidth().clickable {
                    when {
                        f.isDirectory -> { tab = 1; q = ""; path = (if (path.last() == f.parentFile) path else listOf(FileRepo.root)) + f }
                        multi -> picked = if (on) picked - f else picked + f
                        else -> onDone(listOf(f))
                    }
                }.background(if (on) MaterialTheme.colorScheme.primary.copy(alpha = 0.10f) else androidx.compose.ui.graphics.Color.Transparent)
                    .padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    val m = FileRepo.mime(f)
                    Box(Modifier.size(44.dp).clip(RoundedCornerShape(8.dp)).background(CardBg), contentAlignment = Alignment.Center) {
                        if (m.startsWith("image/") || m.startsWith("video/")) AsyncImage(f, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                        else Text(emojiFor(f), fontSize = 22.sp)
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(f.name, fontSize = 15.sp, maxLines = 1)
                        Text(if (f.isDirectory) "תיקייה" else "${f.parentFile?.name ?: ""} · ${fmtSize(ctx, f.length())}", fontSize = 12.sp, color = Muted, maxLines = 1)
                    }
                    if (multi && !f.isDirectory) SelectDot(on, 22.dp)
                }
            }
        }
    }
}
