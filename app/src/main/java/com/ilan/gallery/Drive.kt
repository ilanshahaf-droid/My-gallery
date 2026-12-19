package com.ilan.gallery

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.widget.MediaController
import android.widget.VideoView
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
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
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import coil.request.ImageRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

const val DRIVE_SCOPE = "https://www.googleapis.com/auth/drive"
const val FOLDER_MIME = "application/vnd.google-apps.folder"

data class DriveFile(
    val id: String, val name: String, val mime: String, val size: Long, val modified: Long,
    val thumb: String?, val webLink: String?, val starred: Boolean,
) {
    val isFolder get() = mime == FOLDER_MIME
    val isGoogleDoc get() = mime.startsWith("application/vnd.google-apps.") && !isFolder
    val isImage get() = mime.startsWith("image/")
    val isVideo get() = mime.startsWith("video/")
    val emoji: String get() = when {
        isFolder -> "📁"
        mime == "application/vnd.google-apps.document" -> "📘"
        mime == "application/vnd.google-apps.spreadsheet" -> "📗"
        mime == "application/vnd.google-apps.presentation" -> "📙"
        mime == "application/vnd.google-apps.form" -> "📝"
        mime == "application/pdf" -> "📕"
        isImage -> "🖼️"; isVideo -> "🎬"
        mime.startsWith("audio/") -> "🎵"
        mime.contains("zip") || mime.contains("rar") -> "🗜️"
        else -> emojiFor(File(name))
    }
}

/** Google Drive REST API (v3) — plain HTTPS, the token comes from Google sign-in on the phone */
object DriveApi {
    private const val BASE = "https://www.googleapis.com/drive/v3"
    private const val FIELDS = "nextPageToken,files(id,name,mimeType,size,modifiedTime,thumbnailLink,webViewLink,starred)"
    class AuthError : Exception()

    fun mediaUrl(id: String) = "$BASE/files/$id?alt=media"

    private fun conn(url: String, token: String, method: String = "GET"): HttpURLConnection {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 20_000; c.readTimeout = 60_000
        c.setRequestProperty("Authorization", "Bearer $token")
        if (method == "PATCH") { c.requestMethod = "POST"; c.setRequestProperty("X-HTTP-Method-Override", "PATCH") }
        else c.requestMethod = method
        return c
    }

    private fun check(c: HttpURLConnection) {
        val code = c.responseCode
        if (code == 401) throw AuthError()
        if (code !in 200..299) {
            val msg = try { c.errorStream?.bufferedReader()?.readText() } catch (_: Exception) { null }
            throw IOException("HTTP $code ${msg?.take(300) ?: ""}")
        }
    }

    private fun json(c: HttpURLConnection): JSONObject { check(c); return JSONObject(c.inputStream.bufferedReader().readText()) }

    private fun sendJson(c: HttpURLConnection, body: JSONObject) {
        c.doOutput = true
        c.setRequestProperty("Content-Type", "application/json; charset=UTF-8")
        c.outputStream.use { it.write(body.toString().toByteArray()) }
    }

    private fun parse(o: JSONObject) = DriveFile(
        id = o.getString("id"), name = o.optString("name"), mime = o.optString("mimeType"),
        size = o.optString("size", "0").toLongOrNull() ?: 0L,
        modified = try { java.time.Instant.parse(o.optString("modifiedTime")).toEpochMilli() } catch (_: Exception) { 0L },
        thumb = o.optString("thumbnailLink").ifBlank { null }, webLink = o.optString("webViewLink").ifBlank { null },
        starred = o.optBoolean("starred"),
    )

    fun list(token: String, q: String, orderBy: String?, maxPages: Int = 5): List<DriveFile> {
        val out = ArrayList<DriveFile>()
        var page: String? = null
        var n = 0
        do {
            val url = buildString {
                append("$BASE/files?pageSize=200&fields=").append(URLEncoder.encode(FIELDS, "UTF-8"))
                append("&q=").append(URLEncoder.encode(q, "UTF-8"))
                if (orderBy != null) append("&orderBy=").append(URLEncoder.encode(orderBy, "UTF-8"))
                if (page != null) append("&pageToken=").append(URLEncoder.encode(page, "UTF-8"))
            }
            val o = json(conn(url, token))
            val arr = o.optJSONArray("files")
            if (arr != null) for (i in 0 until arr.length()) out += parse(arr.getJSONObject(i))
            page = o.optString("nextPageToken").ifBlank { null }
            n++
        } while (page != null && n < maxPages)
        return out
    }

    data class About(val email: String, val name: String, val usage: Long, val limit: Long)
    fun about(token: String): About {
        val o = json(conn("$BASE/about?fields=" + URLEncoder.encode("user(displayName,emailAddress),storageQuota(limit,usage)", "UTF-8"), token))
        val u = o.optJSONObject("user"); val s = o.optJSONObject("storageQuota")
        return About(u?.optString("emailAddress") ?: "", u?.optString("displayName") ?: "",
            s?.optString("usage")?.toLongOrNull() ?: 0L, s?.optString("limit")?.toLongOrNull() ?: 0L)
    }

    /** Google Docs/Sheets/Slides are exported to Office/PDF files */
    fun exportType(f: DriveFile): Pair<String, String>? = when (f.mime) {
        "application/vnd.google-apps.document" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document" to "docx"
        "application/vnd.google-apps.spreadsheet" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" to "xlsx"
        "application/vnd.google-apps.presentation" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation" to "pptx"
        "application/vnd.google-apps.drawing" -> "application/pdf" to "pdf"
        else -> if (f.isGoogleDoc) "application/pdf" to "pdf" else null
    }

    fun download(token: String, f: DriveFile, target: File) {
        val ex = exportType(f)
        val url = if (ex != null) "$BASE/files/${f.id}/export?mimeType=" + URLEncoder.encode(ex.first, "UTF-8") else mediaUrl(f.id)
        val c = conn(url, token)
        check(c)
        c.inputStream.use { input -> target.outputStream().use { input.copyTo(it) } }
    }

    fun fileName(f: DriveFile): String {
        val ex = exportType(f) ?: return f.name
        return if (f.name.endsWith(".${ex.second}", true)) f.name else "${f.name}.${ex.second}"
    }

    /** Resumable upload (works for big videos too) */
    fun upload(token: String, parent: String, name: String, mime: String, size: Long, input: InputStream) {
        val start = conn("https://www.googleapis.com/upload/drive/v3/files?uploadType=resumable&fields=id", token, "POST")
        start.setRequestProperty("X-Upload-Content-Type", mime)
        start.setRequestProperty("X-Upload-Content-Length", size.toString())
        sendJson(start, JSONObject().put("name", name).put("parents", org.json.JSONArray().put(parent)))
        check(start)
        val location = start.getHeaderField("Location") ?: throw IOException("no upload url")
        val put = conn(location, token, "PUT")
        put.doOutput = true
        put.setRequestProperty("Content-Type", mime)
        put.setFixedLengthStreamingMode(size)
        put.outputStream.use { out -> input.copyTo(out, 256 * 1024) }
        check(put)
    }

    fun trash(token: String, id: String) {
        val c = conn("$BASE/files/$id?fields=id", token, "PATCH"); sendJson(c, JSONObject().put("trashed", true)); check(c)
    }

    fun rename(token: String, id: String, name: String) {
        val c = conn("$BASE/files/$id?fields=id", token, "PATCH"); sendJson(c, JSONObject().put("name", name)); check(c)
    }

    fun mkdir(token: String, parent: String, name: String) {
        val c = conn("$BASE/files?fields=id", token, "POST")
        sendJson(c, JSONObject().put("name", name).put("mimeType", FOLDER_MIME).put("parents", org.json.JSONArray().put(parent)))
        check(c)
    }
}

/** Runs a Drive call with a fresh token; asks to sign in again once if Google refuses the token */
suspend fun <T> MainActivity.drive(block: (String) -> T): T? {
    for (attempt in 0..1) {
        val t = driveToken(interactive = true, forceRefresh = attempt == 1) ?: return null
        try {
            return withContext(Dispatchers.IO) { block(t) }
        } catch (e: DriveApi.AuthError) {
            if (attempt == 1) { toast(this, "גוגל דחתה את ההתחברות. נסה להתחבר שוב"); return null }
        } catch (e: Exception) {
            toast(this, "שגיאה בחיבור ל-Google Drive"); return null
        }
    }
    return null
}

/** Size of a picked document (null if the provider doesn't say) */
fun uriSize(ctx: Context, u: Uri): Pair<String, Long?> {
    var name = "קובץ"; var size: Long? = null
    ctx.contentResolver.query(u, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
        if (c.moveToFirst()) {
            if (!c.isNull(0)) name = c.getString(0)
            if (!c.isNull(1)) size = c.getLong(1)
        }
    }
    return name to size
}

// ───────────────────────── screen ─────────────────────────

private val sections = listOf("הדרייב שלי", "משותף איתי", "אחרונים", "מסומנים בכוכב")

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun DriveScreen(act: MainActivity) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    var section by remember { mutableIntStateOf(0) }
    var path by remember { mutableStateOf(listOf<Pair<String, String>>()) }   // folder id, name
    var query by remember { mutableStateOf("") }
    var files by remember { mutableStateOf<List<DriveFile>?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    var selected by remember { mutableStateOf(setOf<String>()) }
    var menu by remember { mutableStateOf(false) }
    var newFolder by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<DriveFile?>(null) }
    var deleting by remember { mutableStateOf<List<DriveFile>>(emptyList()) }
    var viewing by remember { mutableStateOf<Pair<List<DriveFile>, Int>?>(null) }
    var playing by remember { mutableStateOf<DriveFile?>(null) }
    val folderId = path.lastOrNull()?.first ?: if (section == 0) "root" else null
    val q = query.trim()

    BackHandler(selected.isNotEmpty() || q.isNotEmpty() || path.isNotEmpty() || section != 0) {
        when {
            selected.isNotEmpty() -> selected = emptySet()
            q.isNotEmpty() -> query = ""
            path.isNotEmpty() -> path = path.dropLast(1)
            else -> section = 0
        }
    }

    LaunchedEffect(Unit) {
        if (act.driveToken(interactive = true) == null) { act.back(); return@LaunchedEffect }
        act.refreshDriveAbout()
    }
    LaunchedEffect(section, path, q, reload, act.driveVersion) {
        files = null; selected = emptySet()
        if (q.isNotEmpty()) delay(350)
        val esc = q.replace("\\", "\\\\").replace("'", "\\'")
        files = act.drive { t ->
            when {
                q.isNotEmpty() -> DriveApi.list(t, "name contains '$esc' and trashed=false", null, 2)
                path.isNotEmpty() || section == 0 -> DriveApi.list(t, "'${folderId}' in parents and trashed=false", "folder,name")
                section == 1 -> DriveApi.list(t, "sharedWithMe and trashed=false", null, 2).sortedByDescending { it.modified }
                section == 2 -> DriveApi.list(t, "trashed=false and mimeType != '$FOLDER_MIME'", "modifiedTime desc", 1)
                else -> DriveApi.list(t, "starred=true and trashed=false", "folder,name")
            }
        } ?: emptyList()
    }

    val list = files ?: emptyList()
    val sel = list.filter { it.id in selected }

    fun open(f: DriveFile) {
        when {
            f.isFolder -> { query = ""; path = path + (f.id to f.name) }
            f.isImage -> { val imgs = list.filter { it.isImage }; viewing = imgs to imgs.indexOf(f).coerceAtLeast(0) }
            f.isVideo -> playing = f
            f.isGoogleDoc && f.webLink != null -> try { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(f.webLink))) } catch (_: Exception) { toast(ctx, "לא ניתן לפתוח") }
            else -> scope.launch {
                act.driveBusy = "פותח את ${f.name}…"
                val dir = File(ctx.cacheDir, "drive").apply { mkdirs() }
                val target = File(dir, DriveApi.fileName(f))
                val ok = act.drive { t -> DriveApi.download(t, f, target); true } == true
                act.driveBusy = null
                if (ok) FileRepo.open(ctx, target)
            }
        }
    }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).statusBarsPadding().navigationBarsPadding()) {
        if (selected.isNotEmpty()) {
            SelectionBar(selected.size, fmtSize(ctx, sel.sumOf { it.size }), onClear = { selected = emptySet() },
                onAll = { selected = list.map { it.id }.toSet() }) {
                BarAction("⬇", "הורדה") { act.driveDownload(sel); selected = emptySet() }
                BarAction("📤", "שיתוף") { act.driveShare(sel.filter { !it.isFolder }); selected = emptySet() }
                BarAction("✏️", "שם", sel.size == 1) { renaming = sel.first() }
                BarAction("🗑️", "מחיקה") { deleting = sel }
            }
        } else {
            TopBar(
                if (path.isNotEmpty()) path.last().second else "Google Drive",
                if (path.isNotEmpty()) "Google Drive" else Prefs.driveEmail.ifBlank { null }?.let { e ->
                    if (Prefs.driveFree.isNotBlank()) "$e · פנוי ${Prefs.driveFree}" else e
                },
                onBack = { if (path.isNotEmpty()) path = path.dropLast(1) else act.back() },
            ) {
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "עוד") }
                    DropdownMenu(menu, { menu = false }) {
                        DropdownMenuItem({ Text("רענון") }, { menu = false; reload++ })
                        DropdownMenuItem({ Text("פתיחה באפליקציית Drive") }, { menu = false; launchApp(ctx, "com.google.android.apps.docs") })
                        DropdownMenuItem({ Text("ניתוק החשבון מהגלריה", color = Danger) }, { menu = false; act.disconnectDrive(); act.back() })
                    }
                }
            }
        }
        OutlinedTextField(
            value = query, onValueChange = { query = it },
            placeholder = { Text("חיפוש ב-Drive") },
            leadingIcon = { Icon(Icons.Filled.Search, null) },
            trailingIcon = { if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(Icons.Filled.Clear, "ניקוי") } },
            singleLine = true, shape = RoundedCornerShape(28.dp),
            colors = OutlinedTextFieldDefaults.colors(unfocusedContainerColor = CardBg, focusedContainerColor = CardBg, unfocusedBorderColor = Color.Transparent),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
        )
        if (q.isEmpty() && path.isEmpty()) {
            LazyRow(contentPadding = PaddingValues(horizontal = 10.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                itemsIndexed(sections) { i, t -> FilterChip(selected = section == i, onClick = { section = i }, label = { Text(t) }) }
            }
        } else if (path.isNotEmpty()) {
            Text(
                (listOf(sections[section]) + path.map { it.second }).joinToString("  ›  "),
                fontSize = 12.sp, color = Muted, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 18.dp, vertical = 4.dp),
            )
        }
        act.driveBusy?.let { b ->
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
                Text(b, fontSize = 12.sp, color = Muted)
                LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 4.dp))
            }
        }

        LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(bottom = 12.dp)) {
            if (files == null) item { Text("טוען…", color = Muted, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(32.dp)) }
            else if (list.isEmpty()) item {
                Text(if (q.isNotEmpty()) "לא נמצאו קבצים" else "אין כאן קבצים", color = Muted, textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(32.dp))
            }
            items(list, key = { it.id }) { f ->
                val on = f.id in selected
                Column(Modifier.background(if (on) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)) {
                    Row(
                        Modifier.fillMaxWidth().combinedClickable(
                            onClick = { if (selected.isNotEmpty()) selected = if (on) selected - f.id else selected + f.id else open(f) },
                            onLongClick = {
                                if (selected.isEmpty() && Prefs.haptic) haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                selected = if (on) selected - f.id else selected + f.id
                            },
                        ).padding(horizontal = 16.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.size(44.dp).clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
                            if (selected.isNotEmpty()) SelectDot(on, 24.dp)
                            else if (f.thumb != null && (f.isImage || f.isVideo)) AsyncImage(
                                model = ImageRequest.Builder(ctx).data(f.thumb).addHeader("Authorization", "Bearer ${act.cachedDriveToken ?: ""}").build(),
                                contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize(),
                            ) else Text(f.emoji, fontSize = 22.sp)
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text((if (f.starred) "⭐ " else "") + f.name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                            Text(
                                listOfNotNull(if (f.isFolder || f.size == 0L) null else fmtSize(ctx, f.size), if (f.modified > 0) fmtDay(f.modified) else null).joinToString(" · "),
                                fontSize = 12.sp, color = Muted,
                            )
                        }
                    }
                    HorizontalDivider(Modifier.padding(start = 72.dp), color = MaterialTheme.colorScheme.surfaceVariant)
                }
            }
        }

        // bottom actions: upload here, new folder, pending uploads from the phone
        val canWrite = folderId != null && q.isEmpty() && (path.isNotEmpty() || section == 0)
        Row(
            Modifier.fillMaxWidth().background(if (act.driveQueue.isNotEmpty()) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface)
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (act.driveQueue.isNotEmpty()) {
                Text("⬆ ${fmtNum(act.driveQueue.size)} פריטים מהטלפון" + if (!canWrite) " · פתח תיקייה" else "",
                    modifier = Modifier.weight(1f), fontSize = 13.sp)
                TextButton(onClick = { act.driveQueue = emptyList() }) { Text("ביטול") }
                Button(enabled = canWrite, onClick = { act.driveUploadFiles(act.driveQueue, folderId!!) }) { Text("העלאה לכאן") }
            } else {
                TextButton(enabled = canWrite, onClick = { act.drivePickAndUpload(folderId!!) }) { Text("⬆ העלאה מהטלפון") }
                Spacer(Modifier.weight(1f))
                TextButton(enabled = canWrite, onClick = { newFolder = true }) { Text("📁 תיקייה חדשה") }
            }
        }
    }

    if (newFolder) NameDialog("תיקייה חדשה ב-Drive", ok = "יצירה", onDismiss = { newFolder = false }) { n ->
        newFolder = false
        scope.launch { act.drive { t -> DriveApi.mkdir(t, folderId ?: "root", n) }; reload++ }
    }
    renaming?.let { f ->
        NameDialog("שינוי שם", f.name, onDismiss = { renaming = null }) { n ->
            renaming = null; selected = emptySet()
            scope.launch { act.drive { t -> DriveApi.rename(t, f.id, n) }; reload++ }
        }
    }
    if (deleting.isNotEmpty()) {
        val l = deleting
        ConfirmDialog("להעביר לאשפה של Drive?",
            (if (l.size == 1) "\"${l[0].name}\"" else "${l.size} פריטים") + " יועברו לאשפה של Google Drive. אפשר לשחזר משם במשך 30 יום.",
            "העברה לאשפה", onDismiss = { deleting = emptyList() }) {
            deleting = emptyList(); selected = emptySet()
            scope.launch { act.drive { t -> l.forEach { DriveApi.trash(t, it.id) } }; reload++ }
        }
    }
    viewing?.let { (imgs, start) -> DriveImageViewer(act, imgs, start) { viewing = null } }
    playing?.let { f -> DriveVideoPlayer(act, f) { playing = null } }
}

@Composable
private fun DriveImageViewer(act: MainActivity, imgs: List<DriveFile>, start: Int, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val pager = rememberPagerState(initialPage = start) { imgs.size }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            HorizontalPager(pager, key = { imgs[it].id }) { p ->
                AsyncImage(
                    model = ImageRequest.Builder(ctx).data(DriveApi.mediaUrl(imgs[p].id))
                        .addHeader("Authorization", "Bearer ${act.cachedDriveToken ?: ""}").build(),
                    contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize(),
                )
            }
            val cur = imgs[pager.currentPage.coerceIn(0, imgs.lastIndex)]
            Row(Modifier.fillMaxWidth().background(Color(0x99000000)).statusBarsPadding().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "חזרה", tint = Color.White) }
                Text(cur.name, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            }
            Row(Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color(0x99000000)).navigationBarsPadding().padding(8.dp),
                horizontalArrangement = Arrangement.SpaceEvenly) {
                TextButton(onClick = { act.driveDownload(listOf(cur)) }) { Text("⬇ הורדה לטלפון", color = Color.White) }
                TextButton(onClick = { act.driveShare(listOf(cur)) }) { Text("📤 שיתוף", color = Color.White) }
            }
        }
    }
}

@Composable
private fun DriveVideoPlayer(act: MainActivity, f: DriveFile, onClose: () -> Unit) {
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            AndroidView(
                factory = { c ->
                    VideoView(c).apply {
                        val mc = MediaController(c); mc.setAnchorView(this); setMediaController(mc)
                        setVideoURI(Uri.parse(DriveApi.mediaUrl(f.id)), mapOf("Authorization" to "Bearer ${act.cachedDriveToken ?: ""}"))
                        setOnPreparedListener { start(); mc.show(2500) }
                        setOnErrorListener { _, _, _ -> toast(c, "לא ניתן לנגן את הסרטון ישירות. נסה להוריד אותו"); true }
                    }
                },
                onRelease = { it.stopPlayback() },
                modifier = Modifier.fillMaxSize().navigationBarsPadding(),
            )
            Row(Modifier.fillMaxWidth().statusBarsPadding().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "חזרה", tint = Color.White) }
                Text(f.name, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                TextButton(onClick = { act.driveDownload(listOf(f)) }) { Text("⬇", color = Color.White, fontSize = 18.sp) }
            }
        }
    }
}
