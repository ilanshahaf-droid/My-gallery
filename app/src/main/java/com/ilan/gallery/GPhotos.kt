package com.ilan.gallery

import android.content.Context
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.drawable.toBitmap
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

const val PHOTOS_SCOPE = "https://www.googleapis.com/auth/photoslibrary.appendonly"

/** Uploads albums to Google Photos (Library API, app-created albums only). */
object GPhotos {
    private const val BASE = "https://photoslibrary.googleapis.com/v1"
    const val APP = "com.google.android.apps.photos"

    /** bumps after every sync, so the "synced" marks refresh */
    var version by androidx.compose.runtime.mutableIntStateOf(0)

    fun isSynced(ctx: Context, key: String) = albumId(ctx, key) != null
    fun syncedCount(ctx: Context) = prefs(ctx).all.keys.count { it.startsWith("a:") }

    class Http(val code: Int, msg: String) : Exception(msg)

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("gphotos", Context.MODE_PRIVATE)

    /** Google album created earlier for this local album/folder key */
    fun albumId(ctx: Context, key: String): String? = prefs(ctx).getString("a:$key", null)
    fun uploaded(ctx: Context, key: String): Set<Long> =
        prefs(ctx).getString("u:$key", "")!!.split(',').mapNotNull { it.toLongOrNull() }.toSet()
    private fun markUploaded(ctx: Context, key: String, ids: Collection<Long>) {
        prefs(ctx).edit().putString("u:$key", (uploaded(ctx, key) + ids).joinToString(",")).apply()
    }
    fun forget(ctx: Context, key: String) { prefs(ctx).edit().remove("a:$key").remove("u:$key").remove("t:$key").apply() }

    const val LIBRARY = "lib"   // upload without an album

    /** Albums this app created in Google Photos (the only ones Google lets it add to): key → title */
    fun albums(ctx: Context): List<Pair<String, String>> {
        val p = prefs(ctx).all
        return p.keys.filter { it.startsWith("a:") }.map { it.removePrefix("a:") }
            .map { k -> k to ((p["t:$k"] as? String) ?: Repo.albums.firstOrNull { "a:${it.id}" == k }?.name
                ?: Repo.buckets().firstOrNull { "b:${it.key}" == k }?.title ?: "אלבום") }
            .sortedBy { it.second }
    }

    private fun json(token: String, method: String, path: String, body: JSONObject?): JSONObject {
        val c = URL(BASE + path).openConnection() as HttpURLConnection
        c.requestMethod = method
        c.setRequestProperty("Authorization", "Bearer $token")
        c.connectTimeout = 20000; c.readTimeout = 60000
        if (body != null) {
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            c.outputStream.use { it.write(body.toString().toByteArray()) }
        }
        val code = c.responseCode
        val text = (if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
        if (code !in 200..299) throw Http(code, text.take(300))
        return if (text.isBlank()) JSONObject() else JSONObject(text)
    }

    private fun createAlbum(token: String, title: String): String =
        json(token, "POST", "/albums", JSONObject().put("album", JSONObject().put("title", title.take(500)))).getString("id")

    private fun uploadBytes(ctx: Context, token: String, m: MediaItem): String {
        val c = URL("$BASE/uploads").openConnection() as HttpURLConnection
        c.requestMethod = "POST"; c.doOutput = true
        c.setRequestProperty("Authorization", "Bearer $token")
        c.setRequestProperty("Content-Type", "application/octet-stream")
        c.setRequestProperty("X-Goog-Upload-Content-Type", m.mime.ifBlank { if (m.isVideo) "video/mp4" else "image/jpeg" })
        c.setRequestProperty("X-Goog-Upload-Protocol", "raw")
        c.connectTimeout = 20000; c.readTimeout = 120000
        if (m.size > 0) c.setFixedLengthStreamingMode(m.size) else c.setChunkedStreamingMode(256 * 1024)
        ctx.contentResolver.openInputStream(m.uri)!!.use { inp -> c.outputStream.use { inp.copyTo(it, 256 * 1024) } }
        val code = c.responseCode
        val text = (if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
        if (code !in 200..299) throw Http(code, text.take(300))
        return text.trim()
    }

    /**
     * Creates (or reuses) a Google Photos album and uploads the items not uploaded before.
     * Returns how many were added.
     */
    @Synchronized
    fun sync(ctx: Context, token: String, key: String, title: String, items: List<MediaItem>, progress: (Int, Int) -> Unit): Int {
        var gid = if (key == LIBRARY) null else albumId(ctx, key)
        if (gid == null && key != LIBRARY) {
            gid = createAlbum(token, title)
            prefs(ctx).edit().putString("a:$key", gid).putString("t:$key", title).apply()
        }
        val done = uploaded(ctx, key)
        val todo = items.filter { it.id !in done }
        var added = 0
        for (batch in todo.chunked(20)) {
            val tokens = ArrayList<Pair<MediaItem, String>>()
            for (m in batch) {
                progress(added + tokens.size + 1, todo.size)
                try { tokens += m to uploadBytes(ctx, token, m) } catch (e: Http) { if (e.code == 401 || e.code == 403) throw e }
            }
            if (tokens.isEmpty()) continue
            val arr = JSONArray()
            tokens.forEach { (m, t) -> arr.put(JSONObject().put("simpleMediaItem", JSONObject().put("uploadToken", t).put("fileName", m.name))) }
            val res = try {
                json(token, "POST", "/mediaItems:batchCreate", JSONObject().apply { if (gid != null) put("albumId", gid) }.put("newMediaItems", arr))
            } catch (e: Http) {
                // album was deleted in Google Photos → make a new one next time
                if (e.code == 400 || e.code == 404) forget(ctx, key)
                throw e
            }
            val results = res.optJSONArray("newMediaItemResults") ?: JSONArray()
            val ok = ArrayList<Long>()
            for (i in 0 until results.length()) {
                val r = results.getJSONObject(i)
                val status = r.optJSONObject("status")
                val good = r.has("mediaItem") || status == null || status.optInt("code", 0) == 0
                if (good) tokens.firstOrNull { it.second == r.optString("uploadToken") }?.let { ok += it.first.id }
            }
            markUploaded(ctx, key, ok)
            added += ok.size
        }
        android.os.Handler(android.os.Looper.getMainLooper()).post { version++ }
        return added
    }
}

@androidx.compose.runtime.Composable
fun GPhotosIcon(size: androidx.compose.ui.unit.Dp) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val bmp = androidx.compose.runtime.remember {
        try {
            ctx.packageManager.getApplicationIcon(GPhotos.APP).toBitmap(128, 128).asImageBitmap()
        } catch (_: Exception) { null }
    }
    if (bmp != null) androidx.compose.foundation.Image(bmp, "גוגל תמונות", Modifier.size(size))
    else androidx.compose.material3.Text("☁️", fontSize = androidx.compose.ui.unit.TextUnit(size.value * 0.8f, androidx.compose.ui.unit.TextUnitType.Sp))
}

/** Background sync of albums to Google Photos (only when the user already gave permission once) */
class GPhotosWorker(ctx: Context, params: androidx.work.WorkerParameters) : androidx.work.CoroutineWorker(ctx, params) {
    override suspend fun doWork(): androidx.work.ListenableWorker.Result {
        val ctx = applicationContext
        val force = inputData.getBoolean("force", false)
        if (!force && !Prefs.gpAuto && !Prefs.gpUpdate) return androidx.work.ListenableWorker.Result.success()
        val token = try {
            val req = com.google.android.gms.auth.api.identity.AuthorizationRequest.builder()
                .setRequestedScopes(listOf(com.google.android.gms.common.api.Scope(PHOTOS_SCOPE))).build()
            val res = com.google.android.gms.tasks.Tasks.await(com.google.android.gms.auth.api.identity.Identity.getAuthorizationClient(ctx).authorize(req))
            if (res.hasResolution()) null else res.accessToken
        } catch (_: Exception) { null }
        if (token == null) {
            Prefs.gpStatus = "צריך לאשר פעם אחת: באלבום ⋮ ← העלאה לגוגל תמונות"
            return androidx.work.ListenableWorker.Result.success()
        }
        val albums = Db.get(ctx).albums()
        val targets = albums.filter { a ->
            val synced = GPhotos.isSynced(ctx, "a:${a.id}")
            (synced && (Prefs.gpUpdate || force)) || (!synced && Prefs.gpAuto && a.id > Prefs.gpSince)
        }
        if (targets.isEmpty()) { Prefs.gpStatus = "הכל מסונכרן"; return androidx.work.ListenableWorker.Result.success() }
        val byId = try { queryMedia(ctx).associateBy { it.id } } catch (_: Exception) { return androidx.work.ListenableWorker.Result.retry() }
        var added = 0
        try {
            for (a in targets) {
                if (isStopped) return androidx.work.ListenableWorker.Result.retry()
                val items = a.itemIds.mapNotNull { byId[it] }
                if (items.isEmpty()) continue
                added += GPhotos.sync(ctx, token, "a:${a.id}", a.name, items) { i, n -> Prefs.gpStatus = "מעלה \"${a.name}\" $i מתוך $n" }
            }
        } catch (e: GPhotos.Http) {
            Prefs.gpStatus = "הסנכרון נכשל (${e.code})"
            return if (e.code >= 500) androidx.work.ListenableWorker.Result.retry() else androidx.work.ListenableWorker.Result.success()
        } catch (e: Exception) {
            Prefs.gpStatus = "הסנכרון ייקח שוב כשיהיה חיבור"
            return androidx.work.ListenableWorker.Result.retry()
        }
        Prefs.gpStatus = "סונכרן לאחרונה: " + java.text.SimpleDateFormat("d/M HH:mm", java.util.Locale("he")).format(java.util.Date()) +
            if (added > 0) " · $added פריטים חדשים" else ""
        return androidx.work.ListenableWorker.Result.success()
    }

    companion object {
        fun schedule(ctx: Context, delaySec: Long = 30, force: Boolean = false) {
            if (!force && !Prefs.gpAuto && !Prefs.gpUpdate) return
            val c = androidx.work.Constraints.Builder()
                .setRequiredNetworkType(if (Prefs.gpWifi) androidx.work.NetworkType.UNMETERED else androidx.work.NetworkType.CONNECTED).build()
            val req = androidx.work.OneTimeWorkRequestBuilder<GPhotosWorker>()
                .setConstraints(c).setInitialDelay(delaySec, java.util.concurrent.TimeUnit.SECONDS)
                .setInputData(androidx.work.workDataOf("force" to force)).build()
            androidx.work.WorkManager.getInstance(ctx).enqueueUniqueWork("gphotos", androidx.work.ExistingWorkPolicy.REPLACE, req)
        }
    }
}
