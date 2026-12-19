package com.ilan.gallery

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlin.math.max
import kotlin.math.roundToInt

/** A memory in "הזכרונות שלנו" */
data class Memory(val id: String, val title: String, val location: String, val start: String, val end: String,
                  val tab: String, val photos: Int)

/** Talks to the Supabase project of "הזכרונות שלנו" with the user's own login (only their own data, by its rules) */
object MemoriesApi {
    private const val SB = "https://btbqngxgxsvbcocxxdhk.supabase.co"
    private const val KEY = "eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.eyJpc3MiOiJzdXBhYmFzZSIsInJlZiI6ImJ0YnFuZ3hneHN2YmNvY3h4ZGhrIiwicm9sZSI6ImFub24iLCJpYXQiOjE3OTAwNzAwOTUsImV4cCI6MjEwNTY0NjA5NX0.Lf2BYf77Xtkp6zWyuDx8TF9BM9ceEIAG6IFVw3Viso8"
    private const val BUCKET = "album-photos"
    const val REDIRECT = "com.ilan.gallery://memories"
    val defaultTabs = linkedMapOf("trips" to "🏝️ חופשות", "shows" to "🎤 הופעות", "restaurants" to "🍽️ מסעדות", "kids" to "🧸 עם הילדים")

    private var access: String? = null
    private var expiry = 0L
    var verifier: String? = null

    private fun call(path: String, method: String = "GET", token: String? = null, body: ByteArray? = null,
                     type: String = "application/json", headers: Map<String, String> = emptyMap()): Pair<Int, String> {
        val c = URL(SB + path).openConnection() as HttpURLConnection
        c.connectTimeout = 20_000; c.readTimeout = 60_000
        c.requestMethod = method
        c.setRequestProperty("apikey", KEY)
        c.setRequestProperty("Authorization", "Bearer ${token ?: KEY}")
        headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
        if (body != null) {
            c.doOutput = true; c.setRequestProperty("Content-Type", type)
            c.outputStream.use { it.write(body) }
        }
        val code = c.responseCode
        val text = (if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.readText() ?: ""
        return code to text
    }

    private fun saveSession(ctx: Context, j: JSONObject) {
        access = j.getString("access_token")
        expiry = System.currentTimeMillis() + j.optLong("expires_in", 3600) * 1000
        Prefs.memRefresh = j.optString("refresh_token")
        j.optJSONObject("user")?.let { u -> Prefs.memEmail = u.optString("email"); Prefs.memUid = u.optString("id") }
    }

    private fun authError(text: String): String = try {
        val j = JSONObject(text)
        val m = j.optString("error_description").ifBlank { j.optString("msg") }.ifBlank { j.optString("message") }
        when {
            m.contains("Invalid login", true) -> "מייל או סיסמה שגויים"
            m.contains("not confirmed", true) -> "המייל עדיין לא אושר"
            else -> m.ifBlank { "ההתחברות נכשלה" }
        }
    } catch (_: Exception) { "ההתחברות נכשלה" }

    /** Returns an error message, or null when signed in */
    fun signIn(ctx: Context, email: String, password: String): String? {
        val (code, text) = call("/auth/v1/token?grant_type=password", "POST",
            body = JSONObject().put("email", email).put("password", password).toString().toByteArray())
        if (code !in 200..299) return authError(text)
        saveSession(ctx, JSONObject(text)); return null
    }

    fun googleUrl(): String {
        val b = ByteArray(48); java.security.SecureRandom().nextBytes(b)
        val v = android.util.Base64.encodeToString(b, android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING)
        verifier = v
        val ch = android.util.Base64.encodeToString(java.security.MessageDigest.getInstance("SHA-256").digest(v.toByteArray()),
            android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING)
        return "$SB/auth/v1/authorize?provider=google&redirect_to=${URLEncoder.encode(REDIRECT, "UTF-8")}" +
            "&code_challenge=$ch&code_challenge_method=s256&prompt=select_account"
    }

    fun exchange(ctx: Context, code: String): String? {
        val (c, text) = call("/auth/v1/token?grant_type=pkce", "POST",
            body = JSONObject().put("auth_code", code).put("code_verifier", verifier ?: "").toString().toByteArray())
        if (c !in 200..299) return authError(text)
        saveSession(ctx, JSONObject(text)); return null
    }

    fun signOut() { access = null; Prefs.memRefresh = ""; Prefs.memEmail = ""; Prefs.memUid = "" }

    private fun token(ctx: Context): String {
        access?.let { if (System.currentTimeMillis() < expiry - 60_000) return it }
        val rt = Prefs.memRefresh
        if (rt.isBlank()) throw IOException("not signed in")
        val (code, text) = call("/auth/v1/token?grant_type=refresh_token", "POST", body = JSONObject().put("refresh_token", rt).toString().toByteArray())
        if (code !in 200..299) { signOut(); throw IOException("signed out") }
        saveSession(ctx, JSONObject(text))
        return access!!
    }

    /** Whose album: one shared with me, otherwise my own */
    private fun owner(t: String): String {
        val email = Prefs.memEmail
        val (code, text) = call("/rest/v1/album_members?select=owner_id,email", token = t)
        if (code in 200..299) {
            val arr = JSONArray(text)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                if (o.optString("email").equals(email, true)) return o.getString("owner_id")
            }
        }
        return Prefs.memUid
    }

    fun tabs(ctx: Context): Map<String, String> {
        val t = token(ctx)
        val (code, text) = call("/rest/v1/album_tabs?select=key,name,icon&owner_id=eq.${owner(t)}&order=sort", token = t)
        if (code !in 200..299) return defaultTabs
        val arr = JSONArray(text)
        if (arr.length() == 0) return defaultTabs
        val out = LinkedHashMap<String, String>()
        for (i in 0 until arr.length()) { val o = arr.getJSONObject(i); out[o.getString("key")] = "${o.optString("icon")} ${o.optString("name")}".trim() }
        return out
    }

    fun list(ctx: Context): List<Memory> {
        val t = token(ctx)
        val (code, text) = call("/rest/v1/album_trips?select=id,title,location,start_date,end_date,tab,photos&user_id=eq.${owner(t)}" +
            "&order=start_date.desc.nullslast", token = t)
        if (code !in 200..299) throw IOException("HTTP $code")
        val arr = JSONArray(text)
        return (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            Memory(o.getString("id"), o.optString("title"), o.optString("location"),
                if (o.isNull("start_date")) "" else o.optString("start_date"), if (o.isNull("end_date")) "" else o.optString("end_date"),
                o.optString("tab", "trips"), o.optJSONArray("photos")?.length() ?: 0)
        }
    }

    fun create(ctx: Context, title: String, tab: String, location: String, start: String?, end: String?): String {
        val t = token(ctx)
        val row = JSONObject().put("title", title).put("tab", tab).put("location", location).put("user_id", owner(t))
            .put("start_date", start ?: JSONObject.NULL).put("end_date", end ?: JSONObject.NULL)
        val (code, text) = call("/rest/v1/album_trips", "POST", t, row.toString().toByteArray(), headers = mapOf("Prefer" to "return=representation"))
        if (code !in 200..299) throw IOException("HTTP $code $text")
        return JSONArray(text).getJSONObject(0).getString("id")
    }

    /** Same size as the memories app uses: up to 1600px, JPEG */
    private fun jpeg(ctx: Context, m: MediaItem): ByteArray {
        val bmp = ImageDecoder.decodeBitmap(ImageDecoder.createSource(ctx.contentResolver, m.uri)) { dec, info, _ ->
            val w = info.size.width; val h = info.size.height
            val s = 1600f / max(w, h)
            if (s < 1f) dec.setTargetSize((w * s).roundToInt().coerceAtLeast(1), (h * s).roundToInt().coerceAtLeast(1))
            dec.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, 80, out); bmp.recycle()
        return out.toByteArray()
    }

    /** Uploads the photos and adds them to the memory. Returns how many were added. */
    fun addPhotos(ctx: Context, memoryId: String, items: List<MediaItem>, progress: (Int) -> Unit): Int {
        val t = token(ctx)
        val own = owner(t)
        val added = JSONArray()
        items.filter { !it.isVideo }.forEachIndexed { i, m ->
            progress(i + 1)
            try {
                val path = "$own/$memoryId/${java.util.UUID.randomUUID().toString().replace("-", "").take(16)}.jpg"
                val (code, _) = call("/storage/v1/object/$BUCKET/$path", "POST", token(ctx), jpeg(ctx, m), "image/jpeg")
                if (code in 200..299) added.put(JSONObject().put("path", path).put("caption", ""))
            } catch (_: Exception) {}
        }
        if (added.length() == 0) return 0
        val tk = token(ctx)
        val (c1, cur) = call("/rest/v1/album_trips?select=photos,cover&id=eq.$memoryId", token = tk)
        if (c1 !in 200..299) throw IOException("HTTP $c1")
        val row = JSONArray(cur).getJSONObject(0)
        val photos = row.optJSONArray("photos") ?: JSONArray()
        for (i in 0 until added.length()) photos.put(added.get(i))
        val cover = row.optString("cover").ifBlank { added.getJSONObject(0).getString("path") }
        val patch = JSONObject().put("photos", photos).put("cover", cover).put("updated_at", java.time.Instant.now().toString())
        val (c2, _) = call("/rest/v1/album_trips?id=eq.$memoryId", "PATCH", tk, patch.toString().toByteArray())
        if (c2 !in 200..299) throw IOException("HTTP $c2")
        return added.length()
    }
}

// ───────────────────────── dialog ─────────────────────────

/** Choose a memory (or create one) and add the selected photos to it */
@Composable
fun MemoriesDialog(act: MainActivity, items: List<MediaItem>, suggestTitle: String = "", suggestStart: Long = 0L, suggestEnd: Long = 0L,
                   suggestPlace: String = "", onDone: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var signedIn by remember { mutableStateOf(Prefs.memRefresh.isNotBlank()) }
    var email by remember { mutableStateOf(Prefs.memEmail) }
    var password by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var memories by remember { mutableStateOf<List<Memory>?>(null) }
    var tabs by remember { mutableStateOf(MemoriesApi.defaultTabs as Map<String, String>) }
    var creating by remember { mutableStateOf(false) }
    var reload by remember { mutableIntStateOf(0) }
    val photos = items.filter { !it.isVideo }

    LaunchedEffect(signedIn, reload, act.memVersion) {
        if (act.memVersion > 0 && Prefs.memRefresh.isNotBlank()) signedIn = true
        if (!signedIn) return@LaunchedEffect
        memories = null; error = null
        try {
            val (l, t) = withContext(Dispatchers.IO) { MemoriesApi.list(ctx) to MemoriesApi.tabs(ctx) }
            memories = l; tabs = t; error = null
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e   // the screen restarted the load — not an error
        } catch (e: Exception) {
            if (Prefs.memRefresh.isBlank()) signedIn = false else error = "לא ניתן לטעון את הזכרונות"
            memories = emptyList()
        }
    }

    fun send(id: String, title: String) {
        busy = true
        scope.launch {
            val n = try {
                withContext(Dispatchers.IO) { MemoriesApi.addPhotos(ctx, id, photos) { i -> act.cloudBusy = "מעלה ל'הזכרונות שלנו' $i מתוך ${photos.size}" } }
            } catch (e: Exception) { -1 }
            act.cloudBusy = null; busy = false
            toast(ctx, when {
                n < 0 -> "ההעלאה נכשלה"
                n == photos.size -> "נוספו ${fmtNum(n)} תמונות ל\"$title\""
                else -> "נוספו $n מתוך ${photos.size} תמונות"
            })
            onDone()
        }
    }

    if (creating) {
        var title by remember { mutableStateOf(suggestTitle) }
        var place by remember { mutableStateOf(suggestPlace) }
        var tab by remember { mutableStateOf(tabs.keys.firstOrNull() ?: "trips") }
        val day = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
        AlertDialog(
            onDismissRequest = { creating = false },
            title = { Text("זיכרון חדש") },
            text = {
                Column {
                    OutlinedTextField(title, { title = it }, label = { Text("שם") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(place, { place = it }, label = { Text("מקום") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    SetChoice("לשונית", tabs.values.toList(), tabs.keys.indexOf(tab).coerceAtLeast(0)) { tab = tabs.keys.toList()[it] }
                    if (suggestStart > 0) Text("תאריכים: ${day.format(java.util.Date(suggestStart))} – ${day.format(java.util.Date(suggestEnd))}", fontSize = 12.sp, color = Muted)
                }
            },
            confirmButton = {
                TextButton(enabled = title.isNotBlank() && !busy, onClick = {
                    busy = true
                    scope.launch {
                        val id = try {
                            withContext(Dispatchers.IO) {
                                MemoriesApi.create(ctx, title.trim(), tab, place.trim(),
                                    if (suggestStart > 0) day.format(java.util.Date(suggestStart)) else null,
                                    if (suggestEnd > 0) day.format(java.util.Date(suggestEnd)) else null)
                            }
                        } catch (e: Exception) { null }
                        busy = false
                        if (id == null) toast(ctx, "לא ניתן ליצור זיכרון") else { creating = false; send(id, title.trim()) }
                    }
                }) { Text("יצירה והוספה") }
            },
            dismissButton = { TextButton(onClick = { creating = false }) { Text("ביטול") } },
        )
        return
    }

    AlertDialog(
        onDismissRequest = onDone,
        title = { Text("💝 הוספה ל'הזכרונות שלנו'") },
        text = {
            Column {
                if (photos.size < items.size) Text("סרטונים לא נשלחים — רק תמונות.", fontSize = 12.sp, color = Muted)
                if (!signedIn) {
                    Text("התחבר עם אותו חשבון של 'הזכרונות שלנו'.", fontSize = 14.sp)
                    Spacer(Modifier.height(10.dp))
                    OutlinedButton(onClick = { act.memoriesGoogle() }, modifier = Modifier.fillMaxWidth()) { Text("התחברות עם Google") }
                    Spacer(Modifier.height(8.dp))
                    Text("או במייל וסיסמה:", fontSize = 12.sp, color = Muted)
                    OutlinedTextField(email, { email = it }, label = { Text("מייל") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email), modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(password, { password = it }, label = { Text("סיסמה") }, singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), modifier = Modifier.fillMaxWidth())
                    error?.let { Text(it, color = Danger, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp)) }
                    Spacer(Modifier.height(8.dp))
                    Button(enabled = !busy && email.isNotBlank() && password.isNotBlank(), onClick = {
                        busy = true; error = null
                        scope.launch {
                            val e = withContext(Dispatchers.IO) { try { MemoriesApi.signIn(ctx, email.trim(), password) } catch (x: Exception) { "אין חיבור לאינטרנט" } }
                            busy = false
                            if (e == null) { password = ""; signedIn = true } else error = e
                        }
                    }, modifier = Modifier.fillMaxWidth()) { Text("התחברות") }
                } else {
                    Text("${fmtNum(photos.size)} תמונות · ${Prefs.memEmail}", fontSize = 12.sp, color = Muted)
                    Text("＋  זיכרון חדש", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold,
                        modifier = Modifier.fillMaxWidth().clickable(enabled = !busy) { creating = true }.padding(vertical = 12.dp))
                    HorizontalDivider()
                    val l = memories
                    if (l == null) Text("טוען…", color = Muted, modifier = Modifier.padding(16.dp))
                    else LazyColumn(Modifier.heightIn(max = 340.dp)) {
                        (tabs + ("__other" to "📁 אחר")).forEach { (key, name) ->
                            val inTab = if (key == "__other") l.filter { it.tab !in tabs.keys } else l.filter { it.tab == key }
                            if (inTab.isNotEmpty()) {
                                item(key = "h$key") { Text(name, fontWeight = FontWeight.Bold, fontSize = 13.sp, color = Muted, modifier = Modifier.padding(top = 10.dp, bottom = 2.dp)) }
                                items(inTab, key = { it.id }) { m ->
                                    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(enabled = !busy) { send(m.id, m.title) }.padding(vertical = 8.dp)) {
                                        Text(m.title.ifBlank { "(בלי שם)" }, fontWeight = FontWeight.Medium)
                                        Text(listOf(m.location, m.start, "${m.photos} תמונות").filter { it.isNotBlank() }.joinToString(" · "), fontSize = 12.sp, color = Muted)
                                    }
                                }
                            }
                        }
                    }
                    error?.let { Text(it, color = Danger, fontSize = 13.sp) }
                    if (busy) Text("מעלה…", color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 6.dp))
                }
            }
        },
        confirmButton = { TextButton(onClick = onDone) { Text("סגירה") } },
        dismissButton = {
            if (signedIn) TextButton(onClick = { MemoriesApi.signOut(); signedIn = false; memories = null }) { Text("התנתקות") }
        },
    )
}
