package com.ilan.gallery

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

const val PHOTOS_SCOPE = "https://www.googleapis.com/auth/photoslibrary.appendonly"

/** Uploads albums to Google Photos (Library API, app-created albums only). */
object GPhotos {
    private const val BASE = "https://photoslibrary.googleapis.com/v1"

    class Http(val code: Int, msg: String) : Exception(msg)

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("gphotos", Context.MODE_PRIVATE)

    /** Google album created earlier for this local album/folder key */
    fun albumId(ctx: Context, key: String): String? = prefs(ctx).getString("a:$key", null)
    fun uploaded(ctx: Context, key: String): Set<Long> =
        prefs(ctx).getString("u:$key", "")!!.split(',').mapNotNull { it.toLongOrNull() }.toSet()
    private fun markUploaded(ctx: Context, key: String, ids: Collection<Long>) {
        prefs(ctx).edit().putString("u:$key", (uploaded(ctx, key) + ids).joinToString(",")).apply()
    }
    fun forget(ctx: Context, key: String) { prefs(ctx).edit().remove("a:$key").remove("u:$key").apply() }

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
    fun sync(ctx: Context, token: String, key: String, title: String, items: List<MediaItem>, progress: (Int, Int) -> Unit): Int {
        var gid = albumId(ctx, key)
        if (gid == null) {
            gid = createAlbum(token, title)
            prefs(ctx).edit().putString("a:$key", gid).apply()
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
                json(token, "POST", "/mediaItems:batchCreate", JSONObject().put("albumId", gid).put("newMediaItems", arr))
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
        return added
    }
}
