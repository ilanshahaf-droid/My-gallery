package com.ilan.gallery

import coil3.network.httpHeaders
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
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
import androidx.core.graphics.drawable.toBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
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


/** One cloud service the gallery talks to directly */
interface CloudApi {
    val sections: List<String>
    val rootId: String
    fun canWrite(section: Int): Boolean
    fun list(t: String, section: Int, folderId: String?, query: String): List<DriveFile>
    fun about(token: String): About
    fun download(token: String, f: DriveFile, target: File)
    fun fileName(f: DriveFile): String
    fun upload(token: String, parent: String, name: String, mime: String, size: Long, input: InputStream)
    fun trash(token: String, id: String)
    fun rename(token: String, id: String, name: String)
    fun mkdir(token: String, parent: String, name: String)
    /** URL + headers for the full file / thumbnail */
    fun media(f: DriveFile, t: String): Pair<String, Map<String, String>>
    fun thumb(f: DriveFile, t: String): Pair<String, Map<String, String>>?
}

data class About(val email: String, val name: String, val usage: Long, val limit: Long)
class AuthError : Exception()

enum class CloudKind(val title: String, val emoji: String, val appPkg: String) {
    GDRIVE("Google Drive", "🔺", "com.google.android.apps.docs"),
    ONEDRIVE("OneDrive", "☁️", "com.microsoft.skydrive");

    val api: CloudApi get() = if (this == GDRIVE) DriveApi else GraphApi
    var connected: Boolean
        get() = if (this == GDRIVE) Prefs.driveConnected else Prefs.odConnected
        set(v) { if (this == GDRIVE) Prefs.driveConnected = v else Prefs.odConnected = v }
    var email: String
        get() = if (this == GDRIVE) Prefs.driveEmail else Prefs.odEmail
        set(v) { if (this == GDRIVE) Prefs.driveEmail = v else Prefs.odEmail = v }
    var free: String
        get() = if (this == GDRIVE) Prefs.driveFree else Prefs.odFree
        set(v) { if (this == GDRIVE) Prefs.driveFree = v else Prefs.odFree = v }
}

/** The service's own app icon, read from the app installed on the phone (falls back to an emoji) */
@Composable
fun CloudIcon(k: CloudKind, size: androidx.compose.ui.unit.Dp) {
    val ctx = LocalContext.current
    val bmp = remember(k) {
        try {
            ctx.packageManager.getApplicationIcon(k.appPkg).toBitmap(192, 192).asImageBitmap()
        } catch (_: Exception) { null }
    }
    if (bmp != null) androidx.compose.foundation.Image(bmp, k.title, Modifier.size(size))
    else Text(k.emoji, fontSize = (size.value * 0.8f).sp)
}

fun authImage(ctx: Context, req: Pair<String, Map<String, String>>?): ImageRequest? {
    req ?: return null
    val h = coil3.network.NetworkHeaders.Builder().apply { req.second.forEach { (k, v) -> set(k, v) } }.build()
    return ImageRequest.Builder(ctx).data(req.first).httpHeaders(h).build()
}

/** Microsoft sign-in for OneDrive (OAuth 2 + PKCE, personal accounts) */
object MsAuth {
    const val CLIENT_ID = "dcc08aa2-d471-4714-8e23-6bcb30f053b6"
    const val REDIRECT = "msauth://com.ilan.gallery/dKm37wR8aNYc75cR6A2HBFHa8As%3D"   // signature hash of the private release key
    private const val BASE = "https://login.microsoftonline.com/consumers/oauth2/v2.0"
    private const val SCOPES = "Files.ReadWrite offline_access User.Read"
    // kept on disk: Android may close the app while the browser is open, and the answer must still match
    // every sign-in attempt keeps its own state → verifier, so an answer to an earlier tab still works
    private fun pending(): MutableMap<String, String> {
        val j = try { JSONObject(Prefs.sp.getString("ms_pkce", "{}") ?: "{}") } catch (_: Exception) { JSONObject() }
        return j.keys().asSequence().associateWith { j.getString(it) }.toMutableMap()
    }
    private fun savePending(m: Map<String, String>) {
        val j = JSONObject(); m.entries.toList().takeLast(5).forEach { (k, v) -> j.put(k, v) }
        Prefs.sp.edit().putString("ms_pkce", j.toString()).commit()
    }
    fun verifierFor(state: String?): String? = state?.let { pending()[it] }
    fun forget(state: String?) { if (state != null) savePending(pending().apply { remove(state) }) }

    private fun rnd(n: Int): String {
        val b = ByteArray(n); java.security.SecureRandom().nextBytes(b)
        return android.util.Base64.encodeToString(b, android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING)
    }
    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    fun authUrl(): String {
        val v = rnd(48)
        val st = rnd(16)
        savePending(pending().apply { put(st, v) })
        val challenge = android.util.Base64.encodeToString(
            java.security.MessageDigest.getInstance("SHA-256").digest(v.toByteArray()),
            android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING)
        return "$BASE/authorize?client_id=$CLIENT_ID&response_type=code&response_mode=query" +
            "&redirect_uri=${enc(REDIRECT)}&scope=${enc(SCOPES)}&state=$st" +
            "&code_challenge=$challenge&code_challenge_method=S256&prompt=select_account"
    }

    private fun post(form: String): JSONObject {
        val c = URL("$BASE/token").openConnection() as HttpURLConnection
        c.requestMethod = "POST"; c.doOutput = true; c.connectTimeout = 20_000; c.readTimeout = 30_000
        c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
        c.outputStream.use { it.write(form.toByteArray()) }
        val stream = if (c.responseCode in 200..299) c.inputStream else c.errorStream
        return JSONObject(stream?.bufferedReader()?.readText() ?: "{}")
    }

    fun exchange(code: String, verifier: String): JSONObject = post(
        "client_id=$CLIENT_ID&grant_type=authorization_code&code=${enc(code)}&redirect_uri=${enc(REDIRECT)}" +
            "&code_verifier=${enc(verifier)}&scope=${enc(SCOPES)}")

    fun refresh(rt: String): JSONObject = post(
        "client_id=$CLIENT_ID&grant_type=refresh_token&refresh_token=${enc(rt)}&scope=${enc(SCOPES)}")
}

/** OneDrive through Microsoft Graph */
object GraphApi : CloudApi {
    private const val G = "https://graph.microsoft.com/v1.0"
    override val sections = listOf("הקבצים שלי", "אחרונים", "העלאות מצלמה")
    override val rootId = "root"
    override fun canWrite(section: Int) = section == 0

    private fun conn(url: String, token: String?, method: String = "GET"): HttpURLConnection {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 20_000; c.readTimeout = 60_000
        if (token != null) c.setRequestProperty("Authorization", "Bearer $token")
        c.requestMethod = method
        return c
    }
    private fun check(c: HttpURLConnection) {
        val code = c.responseCode
        if (code == 401) throw AuthError()
        if (code !in 200..299) throw IOException("HTTP $code ${try { c.errorStream?.bufferedReader()?.readText()?.take(300) } catch (_: Exception) { "" }}")
    }
    private fun json(c: HttpURLConnection): JSONObject { check(c); return JSONObject(c.inputStream.bufferedReader().readText()) }
    private fun send(c: HttpURLConnection, body: JSONObject) {
        c.doOutput = true; c.setRequestProperty("Content-Type", "application/json")
        c.outputStream.use { it.write(body.toString().toByteArray()) }
    }

    private fun guessMime(name: String) =
        android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase()) ?: "application/octet-stream"

    private fun parse(o0: JSONObject): DriveFile {
        val o = o0.optJSONObject("remoteItem") ?: o0
        val name = o0.optString("name").ifBlank { o.optString("name") }
        val folder = o.has("folder") || o0.has("folder")
        val mime = if (folder) FOLDER_MIME else (o.optJSONObject("file")?.optString("mimeType")?.ifBlank { null } ?: guessMime(name))
        val th = (o0.optJSONArray("thumbnails") ?: o.optJSONArray("thumbnails"))?.optJSONObject(0)
        return DriveFile(
            id = o.optString("id"), name = name, mime = mime, size = o.optLong("size", 0L),
            modified = try { java.time.Instant.parse(o.optString("lastModifiedDateTime")).toEpochMilli() } catch (_: Exception) { 0L },
            thumb = (th?.optJSONObject("medium") ?: th?.optJSONObject("small"))?.optString("url")?.ifBlank { null },
            webLink = o.optString("webUrl").ifBlank { null }, starred = false,
            download = o.optString("@microsoft.graph.downloadUrl").ifBlank { null },
        )
    }

    private fun pages(t: String, first: String, maxPages: Int = 5): List<DriveFile> {
        val out = ArrayList<DriveFile>()
        var url: String? = first
        var n = 0
        while (url != null && n < maxPages) {
            val o = json(conn(url, t))
            val arr = o.optJSONArray("value")
            if (arr != null) for (i in 0 until arr.length()) out += parse(arr.getJSONObject(i))
            url = o.optString("@odata.nextLink").ifBlank { null }
            n++
        }
        return out
    }

    override fun list(t: String, section: Int, folderId: String?, query: String): List<DriveFile> {
        val l = when {
            query.isNotEmpty() -> pages(t, "$G/me/drive/root/search(q='${URLEncoder.encode(query.replace("'", "''"), "UTF-8").replace("+", "%20")}')?\$top=200", 2)
            folderId != null -> pages(t, "$G/me/drive/items/$folderId/children?\$expand=thumbnails&\$top=200")
            section == 1 -> pages(t, "$G/me/drive/recent", 1)
            else -> pages(t, "$G/me/drive/special/cameraroll/children?\$expand=thumbnails&\$top=200&\$orderby=lastModifiedDateTime%20desc", 3)
        }
        return if (folderId != null && query.isEmpty()) l.sortedWith(compareBy<DriveFile>({ !it.isFolder }, { it.name.lowercase() })) else l
    }

    override fun about(token: String): About {
        fun JSONObject.str(k: String) = if (isNull(k)) "" else optString(k)
        val d = try { json(conn("$G/me/drive", token)) } catch (e: AuthError) { throw e } catch (_: Exception) { JSONObject() }
        val me = try { json(conn("$G/me", token)) } catch (e: AuthError) { throw e } catch (_: Exception) { JSONObject() }
        val q = d.optJSONObject("quota")
        val owner = d.optJSONObject("owner")?.optJSONObject("user")
        return About(
            me.str("mail").ifBlank { me.str("userPrincipalName") }.ifBlank { owner?.str("email") ?: "" },
            me.str("displayName").ifBlank { owner?.str("displayName") ?: "" },
            q?.optLong("used") ?: 0L, q?.optLong("total") ?: 0L)
    }

    override fun media(f: DriveFile, t: String): Pair<String, Map<String, String>> =
        if (f.download != null) f.download to emptyMap() else "$G/me/drive/items/${f.id}/content" to mapOf("Authorization" to "Bearer $t")
    override fun thumb(f: DriveFile, t: String) = f.thumb?.let { it to emptyMap<String, String>() }

    override fun download(token: String, f: DriveFile, target: File) {
        val (url, headers) = media(f, token)
        val c = conn(url, null)
        headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
        check(c)
        c.inputStream.use { input -> target.outputStream().use { input.copyTo(it) } }
    }

    override fun fileName(f: DriveFile) = f.name

    private fun pathOf(parent: String, name: String) =
        "$G/me/drive/items/$parent:/${URLEncoder.encode(name, "UTF-8").replace("+", "%20")}:"

    override fun upload(token: String, parent: String, name: String, mime: String, size: Long, input: InputStream) {
        if (size <= 4_000_000L) {
            val c = conn("${pathOf(parent, name)}/content?@microsoft.graph.conflictBehavior=rename", token, "PUT")
            c.doOutput = true; c.setRequestProperty("Content-Type", mime); c.setFixedLengthStreamingMode(size)
            c.outputStream.use { input.copyTo(it) }
            check(c); return
        }
        // big files: upload session in chunks (multiples of 320 KiB)
        val s = conn("${pathOf(parent, name)}/createUploadSession", token, "POST")
        send(s, JSONObject().put("item", JSONObject().put("@microsoft.graph.conflictBehavior", "rename")))
        val uploadUrl = json(s).getString("uploadUrl")
        val chunk = 320 * 1024 * 16
        val buf = ByteArray(chunk)
        var pos = 0L
        while (pos < size) {
            var len = 0
            while (len < chunk && pos + len < size) {
                val r = input.read(buf, len, minOf(chunk - len, (size - pos - len).toInt()))
                if (r < 0) break
                len += r
            }
            if (len == 0) break
            val c = conn(uploadUrl, null, "PUT")
            c.doOutput = true; c.setFixedLengthStreamingMode(len)
            c.setRequestProperty("Content-Range", "bytes $pos-${pos + len - 1}/$size")
            c.outputStream.use { it.write(buf, 0, len) }
            check(c)
            pos += len
        }
    }

    override fun trash(token: String, id: String) { check(conn("$G/me/drive/items/$id", token, "DELETE")) }

    override fun rename(token: String, id: String, name: String) {
        val c = conn("$G/me/drive/items/$id", token, "PATCH"); send(c, JSONObject().put("name", name)); check(c)
    }

    override fun mkdir(token: String, parent: String, name: String) {
        val c = conn("$G/me/drive/items/$parent/children", token, "POST")
        send(c, JSONObject().put("name", name).put("folder", JSONObject()).put("@microsoft.graph.conflictBehavior", "rename"))
        check(c)
    }
}

/** Runs a cloud call with a fresh token; signs in again once if the service refuses the token */
suspend fun <T> MainActivity.cloud(k: CloudKind, block: (String) -> T): T? {
    for (attempt in 0..1) {
        val t = cloudToken(k, interactive = true, forceRefresh = attempt == 1) ?: return null
        try {
            return withContext(Dispatchers.IO) { block(t) }
        } catch (e: AuthError) {
            if (attempt == 1) { toast(this, "${k.title} דחה את ההתחברות. נסה להתחבר שוב"); return null }
        } catch (e: Exception) {
            toast(this, "שגיאה בחיבור ל-${k.title}"); return null
        }
    }
    return null
}

/** Name and size of a picked document (size null if the provider doesn't say) */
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


@OptIn(ExperimentalFoundationApi::class)
@Composable
fun CloudScreen(act: MainActivity, k: CloudKind) {
    val api = k.api
    val sections = api.sections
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
    val folderId = path.lastOrNull()?.first ?: if (section == 0) api.rootId else null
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
        if (act.cloudToken(k, interactive = true) == null) { act.back(); return@LaunchedEffect }
        act.refreshAbout(k)
    }
    LaunchedEffect(section, path, q, reload, act.cloudVersion) {
        files = null; selected = emptySet()
        if (q.isNotEmpty()) delay(350)
        files = act.cloud(k) { t -> api.list(t, section, folderId, q) } ?: emptyList()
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
                act.cloudBusy = "פותח את ${f.name}…"
                val dir = File(ctx.cacheDir, "drive").apply { mkdirs() }
                val target = File(dir, api.fileName(f))
                val ok = act.cloud(k) { t -> api.download(t, f, target); true } == true
                act.cloudBusy = null
                if (ok) FileRepo.open(ctx, target)
            }
        }
    }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).statusBarsPadding().navigationBarsPadding()) {
        if (selected.isNotEmpty()) {
            SelectionBar(selected.size, fmtSize(ctx, sel.sumOf { it.size }), onClear = { selected = emptySet() },
                onAll = { selected = list.map { it.id }.toSet() }) {
                BarAction("⬇", "הורדה") { act.cloudDownload(k, sel); selected = emptySet() }
                BarAction("📤", "שיתוף") { act.cloudShare(k, sel.filter { !it.isFolder }); selected = emptySet() }
                BarAction("✏️", "שם", sel.size == 1) { renaming = sel.first() }
                BarAction("🗑️", "מחיקה") { deleting = sel }
            }
        } else {
            TopBar(
                if (path.isNotEmpty()) path.last().second else k.title,
                if (path.isNotEmpty()) k.title else k.email.ifBlank { null }?.let { e ->
                    if (k.free.isNotBlank()) "$e · פנוי ${k.free}" else e
                },
                onBack = { if (path.isNotEmpty()) path = path.dropLast(1) else act.back() },
            ) {
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "עוד") }
                    DropdownMenu(menu, { menu = false }) {
                        DropdownMenuItem({ Text("רענון") }, { menu = false; reload++ })
                        DropdownMenuItem({ Text("פתיחה באפליקציית ${k.title}") }, { menu = false; launchApp(ctx, k.appPkg) })
                        DropdownMenuItem({ Text("ניתוק החשבון מהגלריה", color = Danger) }, { menu = false; act.disconnectCloud(k); act.back() })
                    }
                }
            }
        }
        OutlinedTextField(
            value = query, onValueChange = { query = it },
            placeholder = { Text("חיפוש ב-${k.title}") },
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
        act.cloudBusy?.let { b ->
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
                                model = authImage(ctx, api.thumb(f, act.cachedToken(k) ?: "")),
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
        val canWrite = folderId != null && q.isEmpty() && (path.isNotEmpty() || api.canWrite(section))
        Row(
            Modifier.fillMaxWidth().background(if (act.cloudQueue.isNotEmpty()) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface)
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (act.cloudQueue.isNotEmpty()) {
                Text("⬆ ${fmtNum(act.cloudQueue.size)} פריטים מהטלפון" + if (!canWrite) " · פתח תיקייה" else "",
                    modifier = Modifier.weight(1f), fontSize = 13.sp)
                TextButton(onClick = { act.cloudQueue = emptyList() }) { Text("ביטול") }
                Button(enabled = canWrite, onClick = { act.cloudUploadFiles(k, act.cloudQueue, folderId!!) }) { Text("העלאה לכאן") }
            } else {
                TextButton(enabled = canWrite, onClick = { act.cloudPickAndUpload(k, folderId!!) }) { Text("⬆ העלאה מהטלפון") }
                Spacer(Modifier.weight(1f))
                TextButton(enabled = canWrite, onClick = { newFolder = true }) { Text("📁 תיקייה חדשה") }
            }
        }
    }

    if (newFolder) NameDialog("תיקייה חדשה ב-${k.title}", ok = "יצירה", onDismiss = { newFolder = false }) { n ->
        newFolder = false
        scope.launch { act.cloud(k) { t -> api.mkdir(t, folderId ?: api.rootId, n) }; reload++ }
    }
    renaming?.let { f ->
        NameDialog("שינוי שם", f.name, onDismiss = { renaming = null }) { n ->
            renaming = null; selected = emptySet()
            scope.launch { act.cloud(k) { t -> api.rename(t, f.id, n) }; reload++ }
        }
    }
    if (deleting.isNotEmpty()) {
        val l = deleting
        ConfirmDialog("להעביר לסל המיחזור של ${k.title}?",
            (if (l.size == 1) "\"${l[0].name}\"" else "${l.size} פריטים") + " יועברו לסל המיחזור של ${k.title}. אפשר לשחזר משם.",
            "העברה לאשפה", onDismiss = { deleting = emptyList() }) {
            deleting = emptyList(); selected = emptySet()
            scope.launch { act.cloud(k) { t -> l.forEach { api.trash(t, it.id) } }; reload++ }
        }
    }
    viewing?.let { (imgs, start) -> DriveImageViewer(act, k, imgs, start) { viewing = null } }
    playing?.let { f -> DriveVideoPlayer(act, k, f) { playing = null } }
}

@Composable
private fun DriveImageViewer(act: MainActivity, k: CloudKind, imgs: List<DriveFile>, start: Int, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val pager = rememberPagerState(initialPage = start) { imgs.size }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            HorizontalPager(pager, key = { imgs[it].id }) { p ->
                AsyncImage(
                    model = authImage(ctx, k.api.media(imgs[p], act.cachedToken(k) ?: "")),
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
                TextButton(onClick = { act.cloudDownload(k, listOf(cur)) }) { Text("⬇ הורדה לטלפון", color = Color.White) }
                TextButton(onClick = { act.cloudShare(k, listOf(cur)) }) { Text("📤 שיתוף", color = Color.White) }
            }
        }
    }
}

@Composable
private fun DriveVideoPlayer(act: MainActivity, k: CloudKind, f: DriveFile, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val ctl = remember { VideoCtl() }
    var menu by remember { mutableStateOf(false) }
    var speedDlg by remember { mutableStateOf(false) }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            val (url, headers) = k.api.media(f, act.cachedToken(k) ?: "")
            ExoVideo(Uri.parse(url), Modifier.fillMaxSize().navigationBarsPadding(), headers = headers,
                onError = { toast(ctx, "לא ניתן לנגן את הסרטון ישירות. נסה להוריד אותו") },
                onPlayer = { p -> ctl.player = p; ctl.applySpeed() })
            Row(Modifier.fillMaxWidth().statusBarsPadding().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "חזרה", tint = Color.White) }
                Text(f.name, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                TextButton(onClick = { act.cloudDownload(k, listOf(f)) }) { Text("⬇", color = Color.White, fontSize = 18.sp) }
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "עוד", tint = Color.White) }
                    DropdownMenu(menu, { menu = false }) {
                        DropdownMenuItem({ Text("⏩ מהירות ניגון") }, { menu = false; speedDlg = true })
                        // frame/GIF capture works on local files only — say so plainly
                        DropdownMenuItem({ Text("🖼️ חילוץ פריים כתמונה") }, { menu = false
                            toast(ctx, "חילוץ פריים זמין רק לסרטון ששמור בטלפון — הורד אותו קודם (⬇)") })
                        DropdownMenuItem({ Text("🎞️ יצירת GIF מהסרטון") }, { menu = false
                            toast(ctx, "יצירת GIF זמינה רק לסרטון ששמור בטלפון — הורד אותו קודם (⬇)") })
                    }
                }
            }
        }
    }
    if (speedDlg) VideoSpeedDialog(ctl) { speedDlg = false }
}
