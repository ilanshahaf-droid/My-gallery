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
    val download: String? = null,   // pre-signed link (OneDrive)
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
object DriveApi : CloudApi {
    private const val BASE = "https://www.googleapis.com/drive/v3"
    private const val FIELDS = "nextPageToken,files(id,name,mimeType,size,modifiedTime,thumbnailLink,webViewLink,starred)"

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

    override val sections = listOf("הדרייב שלי", "משותף איתי", "אחרונים", "מסומנים בכוכב")
    override val rootId = "root"
    override fun canWrite(section: Int) = section == 0

    override fun list(t: String, section: Int, folderId: String?, query: String): List<DriveFile> {
        val esc = query.replace("\\", "\\\\").replace("'", "\\'")
        return when {
            query.isNotEmpty() -> list(t, "name contains '$esc' and trashed=false", null, 2)
            folderId != null -> list(t, "'$folderId' in parents and trashed=false", "folder,name")
            section == 1 -> list(t, "sharedWithMe and trashed=false", null, 2).sortedByDescending { it.modified }
            section == 2 -> list(t, "trashed=false and mimeType != '$FOLDER_MIME'", "modifiedTime desc", 1)
            else -> list(t, "starred=true and trashed=false", "folder,name")
        }
    }

    override fun media(f: DriveFile, t: String) = mediaUrl(f.id) to mapOf("Authorization" to "Bearer $t")
    override fun thumb(f: DriveFile, t: String) = f.thumb?.let { it to mapOf("Authorization" to "Bearer $t") }

    override fun about(token: String): About {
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

    override fun download(token: String, f: DriveFile, target: File) {
        val ex = exportType(f)
        val url = if (ex != null) "$BASE/files/${f.id}/export?mimeType=" + URLEncoder.encode(ex.first, "UTF-8") else mediaUrl(f.id)
        val c = conn(url, token)
        check(c)
        c.inputStream.use { input -> target.outputStream().use { input.copyTo(it) } }
    }

    override fun fileName(f: DriveFile): String {
        val ex = exportType(f) ?: return f.name
        return if (f.name.endsWith(".${ex.second}", true)) f.name else "${f.name}.${ex.second}"
    }

    /** Resumable upload (works for big videos too) */
    override fun upload(token: String, parent: String, name: String, mime: String, size: Long, input: InputStream) {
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

    override fun trash(token: String, id: String) {
        val c = conn("$BASE/files/$id?fields=id", token, "PATCH"); sendJson(c, JSONObject().put("trashed", true)); check(c)
    }

    override fun rename(token: String, id: String, name: String) {
        val c = conn("$BASE/files/$id?fields=id", token, "PATCH"); sendJson(c, JSONObject().put("name", name)); check(c)
    }

    override fun mkdir(token: String, parent: String, name: String) {
        val c = conn("$BASE/files?fields=id", token, "POST")
        sendJson(c, JSONObject().put("name", name).put("mimeType", FOLDER_MIME).put("parents", org.json.JSONArray().put(parent)))
        check(c)
    }
}

