package com.ilan.gallery

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Which photos are not in any cloud yet.
 * Known as backed up: uploaded from this app (Google Photos / Drive / OneDrive), or a file with the same name and size
 * in OneDrive's camera uploads. Google Photos' own backup can't be checked: Google doesn't let other apps read it.
 */
object Backup {
    var version by mutableIntStateOf(0)
    private fun p(c: Context) = c.getSharedPreferences("backup", Context.MODE_PRIVATE)

    fun markPaths(c: Context, paths: Collection<String>) {
        val s = p(c).getStringSet("paths", emptySet())!!.toHashSet(); s += paths
        p(c).edit().putStringSet("paths", s).apply()
    }
    private fun paths(c: Context) = p(c).getStringSet("paths", emptySet())!!
    private fun gphotosIds(c: Context): Set<Long> {
        val all = c.getSharedPreferences("gphotos", Context.MODE_PRIVATE).all
        return all.filterKeys { it.startsWith("u:") }.values.flatMap { (it as? String).orEmpty().split(',') }.mapNotNull { it.toLongOrNull() }.toSet()
    }
    /** name|size of everything in OneDrive's camera uploads, from the last check */
    private fun oneDrive(c: Context) = p(c).getStringSet("od", emptySet())!!
    fun lastCheck(c: Context) = p(c).getLong("od_time", 0L)

    fun isBackedUp(c: Context, m: MediaItem, gp: Set<Long> = gphotosIds(c), paths: Set<String> = paths(c), od: Set<String> = oneDrive(c)) =
        m.id in gp || m.data in paths || "${m.name.lowercase()}|${m.size}" in od || (m.name.lowercase() + "|*") in od

    fun notBackedUp(c: Context, media: List<MediaItem>): List<MediaItem> {
        val gp = gphotosIds(c); val pa = paths(c); val od = oneDrive(c)
        return media.filter { !isBackedUp(c, it, gp, pa, od) }
    }

    /** Reads the names in OneDrive's camera uploads (all sub-folders) */
    fun checkOneDrive(c: Context, token: String, progress: (Int) -> Unit) {
        val out = HashSet<String>()
        fun get(url: String): JSONObject {
            val h = URL(url).openConnection() as HttpURLConnection
            h.setRequestProperty("Authorization", "Bearer $token"); h.connectTimeout = 20000; h.readTimeout = 60000
            if (h.responseCode == 401) throw AuthError()
            if (h.responseCode !in 200..299) throw java.io.IOException("HTTP ${h.responseCode}")
            return JSONObject(h.inputStream.bufferedReader().readText())
        }
        val queue = ArrayDeque(listOf("https://graph.microsoft.com/v1.0/me/drive/special/cameraroll/children?\$top=999&\$select=name,size,folder,id"))
        var folders = 0
        while (queue.isNotEmpty() && folders < 400) {
            var url: String? = queue.removeFirst(); folders++
            while (url != null) {
                val o = get(url)
                val arr = o.optJSONArray("value")
                if (arr != null) for (i in 0 until arr.length()) {
                    val f = arr.getJSONObject(i)
                    if (f.has("folder")) queue.add("https://graph.microsoft.com/v1.0/me/drive/items/${f.getString("id")}/children?\$top=999&\$select=name,size,folder,id")
                    else out += "${f.optString("name").lowercase()}|${f.optLong("size")}"
                }
                progress(out.size)
                url = o.optString("@odata.nextLink").ifBlank { null }
            }
        }
        // OneDrive may store a slightly different size (e.g. HEIC/metadata changes) — also keep the bare names
        p(c).edit().putStringSet("od", out + out.map { it.substringBefore('|') + "|*" }).putLong("od_time", System.currentTimeMillis()).apply()
    }

    fun cameraRollId(token: String): String {
        val h = URL("https://graph.microsoft.com/v1.0/me/drive/special/cameraroll?\$select=id").openConnection() as HttpURLConnection
        h.setRequestProperty("Authorization", "Bearer $token")
        if (h.responseCode == 401) throw AuthError()
        return JSONObject(h.inputStream.bufferedReader().readText()).getString("id")
    }
}

@Composable
fun BackupScreen(act: MainActivity) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var allPhotos by remember { mutableStateOf(false) }
    var checking by remember { mutableStateOf<String?>(null) }
    val scopeItems = remember(Repo.media, allPhotos) {
        Repo.media.filter { if (allPhotos) !it.isScreenshot else it.bucket.equals("Camera", true) || it.path.contains("DCIM/Camera", true) }
    }
    val missing = remember(scopeItems, Backup.version, GPhotos.version) { Backup.notBackedUp(ctx, scopeItems) }
    var selected by remember(missing) { mutableStateOf(setOf<Long>()) }
    var target by remember { mutableStateOf<List<MediaItem>?>(null) }
    val grid = remember { androidx.compose.foundation.lazy.grid.LazyGridState() }
    BackHandler(selected.isNotEmpty()) { selected = emptySet() }

    fun checkOd() {
        scope.launch {
            checking = "בודק ב-OneDrive…"
            val ok = act.cloud(CloudKind.ONEDRIVE) { t ->
                Backup.checkOneDrive(ctx, t) { n -> checking = "בודק ב-OneDrive… $n קבצים" }; true
            }
            checking = null
            if (ok == true) { Backup.version++; toast(ctx, "הבדיקה מול OneDrive הסתיימה") }
        }
    }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).statusBarsPadding().navigationBarsPadding()) {
        val sel = missing.filter { it.id in selected }
        if (selected.isEmpty()) TopBar("מה לא מגובה", "${fmtNum(missing.size)} מתוך ${fmtNum(scopeItems.size)} ${if (allPhotos) "תמונות וסרטונים" else "צילומי מצלמה"}", onBack = { act.back() })
        else SelectionBar(sel.size, null, onClear = { selected = emptySet() }, onAll = { selected = missing.map { it.id }.toSet() }) {
            BarAction("☁️", "גיבוי עכשיו") { target = sel }
        }
        Column(Modifier.padding(horizontal = 12.dp, vertical = 6.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(CardBg).padding(12.dp)) {
            val last = Backup.lastCheck(ctx)
            Text(if (CloudKind.ONEDRIVE.connected) (if (last > 0) "נבדק מול OneDrive · ${fmtDate(last)}" else "עוד לא נבדק מול OneDrive") else "OneDrive לא מחובר",
                fontSize = 14.sp)
            Text("נחשב מגובה: מה שהועלה מהגלריה לגוגל תמונות, Drive או OneDrive, וקבצים שנמצאים בהעלאות המצלמה של OneDrive. את הגיבוי של גוגל תמונות עצמה גוגל לא מאפשרת לבדוק.",
                fontSize = 12.sp, color = Muted, modifier = Modifier.padding(top = 4.dp))
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp)) {
                if (checking != null) { CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp); Spacer(Modifier.width(8.dp)); Text(checking!!, fontSize = 13.sp) }
                else {
                    TextButton(onClick = { checkOd() }) { Text("🔄 בדיקה מול OneDrive") }
                    TextButton(onClick = { allPhotos = !allPhotos }) { Text(if (allPhotos) "רק מצלמה" else "כל התמונות") }
                }
                Spacer(Modifier.weight(1f))
                if (missing.isNotEmpty() && selected.isEmpty()) Button(onClick = { target = missing }) { Text("גיבוי הכל") }
            }
        }
        MediaGrid(missing, grid, selected, { selected = it }, { i -> act.go(Screen.Viewer(missing.map { it.id }, i)) },
            empty = if (!Repo.loaded) "טוען…" else "הכל מגובה 🎉")
    }
    target?.let { items ->
        AlertDialog(
            onDismissRequest = { target = null },
            title = { Text("גיבוי ${fmtNum(items.size)} פריטים") },
            text = {
                Column {
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { target = null; selected = emptySet(); act.backupToOneDrive(items) }.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        CloudIcon(CloudKind.ONEDRIVE, 28.dp); Spacer(Modifier.width(12.dp))
                        Column { Text("OneDrive · העלאות מצלמה"); Text("אותה תיקייה שבה OneDrive שומר גיבוי מצלמה", fontSize = 12.sp, color = Muted) }
                    }
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { target = null; selected = emptySet(); act.uploadToGooglePhotos(GPhotos.LIBRARY, "", items) }.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        GPhotosIcon(28.dp); Spacer(Modifier.width(12.dp))
                        Column { Text("גוגל תמונות"); Text("לספרייה, בלי אלבום", fontSize = 12.sp, color = Muted) }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { target = null }) { Text("ביטול") } },
        )
    }
}
