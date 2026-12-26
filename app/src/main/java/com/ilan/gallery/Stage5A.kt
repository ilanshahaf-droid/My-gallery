package com.ilan.gallery

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Bundle
import android.provider.BaseColumns
import android.provider.MediaStore
import android.util.Base64
import android.util.Size
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items as listItems
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.googlecode.tesseract.android.TessBaseAPI
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

// ═══════════════════ stage 5, package A ═══════════════════
// 1) export / import of app data, 2) in-app recycle bin,
// 3) copy text from a photo + QR/barcode.
// Nothing here touches vault encryption, cloud tokens or scopes.

// ─────────────────── 1. export / import ───────────────────

/**
 * One JSON file with everything the app itself knows: albums and their
 * order, settings (including the customised action bars), people names
 * and face assignments, favourites, analysis metadata and vault
 * *metadata* only. Photos themselves, vault files, keys, tokens and
 * passwords are never included. The file can be plain (with a warning)
 * or encrypted with a password (AES-256-GCM, PBKDF2-HMAC-SHA256).
 */
object DataTransfer {
    const val KIND = "gallery-plus-data"
    const val KIND_ENC = "gallery-plus-data-encrypted"
    private const val ITERATIONS = 310_000

    /** settings keys that never leave the phone: tokens and connection state */
    private fun secretKey(k: String) =
        k.contains("refresh") || k.endsWith("_enc") || k.startsWith("drive_") ||
            k.startsWith("od_") || k.startsWith("mem_") || k == "gp_status" || k == "sort_error"

    private val extraPrefs = listOf("backup", "gphotos", "places")

    private fun prefsJson(sp: SharedPreferences, filterSecrets: Boolean): JSONObject {
        val out = JSONObject()
        for ((k, v) in sp.all) {
            if (filterSecrets && secretKey(k)) continue
            out.put(k, when (v) {
                is Int -> JSONObject().put("t", "int").put("v", v)
                is Long -> JSONObject().put("t", "long").put("v", v)
                is Boolean -> JSONObject().put("t", "bool").put("v", v)
                is Float -> JSONObject().put("t", "float").put("v", v.toDouble())
                is String -> JSONObject().put("t", "string").put("v", v)
                is Set<*> -> JSONObject().put("t", "set").put("v", JSONArray(v.filterIsInstance<String>()))
                else -> continue
            })
        }
        return out
    }

    private fun applyPrefs(sp: SharedPreferences, json: JSONObject, replace: Boolean, filterSecrets: Boolean) {
        val e = sp.edit()
        if (replace) for (k in sp.all.keys) if (!filterSecrets || !secretKey(k)) e.remove(k)
        for (k in json.keys()) {
            if (filterSecrets && secretKey(k)) continue
            val o = json.optJSONObject(k) ?: continue
            when (o.optString("t")) {
                "int" -> e.putInt(k, o.optInt("v"))
                "long" -> e.putLong(k, o.optLong("v"))
                "bool" -> e.putBoolean(k, o.optBoolean("v"))
                "float" -> e.putFloat(k, o.optDouble("v").toFloat())
                "string" -> e.putString(k, o.optString("v"))
                "set" -> {
                    val arr = o.optJSONArray("v") ?: JSONArray()
                    val vals = (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotEmpty() } }.toSet()
                    val merged = if (replace) vals else vals + (sp.getStringSet(k, emptySet()) ?: emptySet())
                    e.putStringSet(k, merged)
                }
            }
        }
        e.commit()
    }

    private fun tableExists(db: SQLiteDatabase, name: String): Boolean =
        db.rawQuery("SELECT 1 FROM sqlite_master WHERE type='table' AND name=?", arrayOf(name)).use { it.moveToFirst() }

    /** Builds the plain export JSON. Runs on IO. */
    fun buildExport(ctx: Context): JSONObject {
        val db = Db.get(ctx).readableDatabase
        val root = JSONObject()
            .put("app", "gallery-plus").put("kind", KIND).put("version", 1)
            .put("exportedAt", System.currentTimeMillis())
            .put("appVersion", try { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName } catch (_: Exception) { "" })
            .put("settings", prefsJson(ctx.getSharedPreferences("settings", Context.MODE_PRIVATE), true))
        val prefs = JSONObject()
        for (name in extraPrefs) prefs.put(name, prefsJson(ctx.getSharedPreferences(name, Context.MODE_PRIVATE), false))
        root.put("prefs", prefs)

        val d = JSONObject()
        // albums, in display order (created DESC), with their items
        val items = HashMap<Long, JSONArray>()
        db.rawQuery("SELECT album_id, media_id, added FROM album_items ORDER BY added DESC", null).use { c ->
            while (c.moveToNext()) items.getOrPut(c.getLong(0)) { JSONArray() }
                .put(JSONObject().put("media", c.getLong(1)).put("added", c.getLong(2)))
        }
        val albums = JSONArray()
        db.rawQuery("SELECT id, name, created FROM albums ORDER BY created DESC", null).use { c ->
            while (c.moveToNext()) albums.put(JSONObject()
                .put("id", c.getLong(0)).put("name", c.getString(1) ?: "").put("created", c.getLong(2))
                .put("items", items[c.getLong(0)] ?: JSONArray()))
        }
        d.put("albums", albums)
        // analysis metadata (labels, OCR text, hash, GPS)
        val analysis = JSONArray()
        db.rawQuery("SELECT id, faces, big_face, text_lines, text_area, labels, txt, hash, lat, lng, v FROM analysis", null).use { c ->
            while (c.moveToNext()) analysis.put(JSONObject()
                .put("id", c.getLong(0)).put("faces", c.getInt(1)).put("bigFace", c.getDouble(2))
                .put("textLines", c.getInt(3)).put("textArea", c.getDouble(4))
                .put("labels", c.getString(5) ?: "").put("text", c.getString(6) ?: "")
                .put("hash", if (c.isNull(7)) 0L else c.getLong(7))
                .put("lat", if (c.isNull(8)) 0.0 else c.getDouble(8))
                .put("lng", if (c.isNull(9)) 0.0 else c.getDouble(9))
                .put("v", if (c.isNull(10)) 1 else c.getInt(10)))
        }
        d.put("analysis", analysis)
        // people + face assignments (embeddings included so grouping survives)
        val persons = JSONArray()
        db.rawQuery("SELECT id, name, centroid, n, hidden FROM persons", null).use { c ->
            while (c.moveToNext()) persons.put(JSONObject()
                .put("id", c.getLong(0)).put("name", c.getString(1) ?: "")
                .put("centroid", if (c.isNull(2)) "" else Base64.encodeToString(c.getBlob(2), Base64.NO_WRAP))
                .put("n", c.getInt(3)).put("hidden", c.getInt(4)))
        }
        d.put("persons", persons)
        val faces = JSONArray()
        db.rawQuery("SELECT media_id, l, t, r, b, emb, person, manual FROM faces", null).use { c ->
            while (c.moveToNext()) faces.put(JSONObject()
                .put("media", c.getLong(0)).put("l", c.getDouble(1)).put("t", c.getDouble(2))
                .put("r", c.getDouble(3)).put("b", c.getDouble(4))
                .put("emb", if (c.isNull(5)) "" else Base64.encodeToString(c.getBlob(5), Base64.NO_WRAP))
                .put("person", c.getLong(6)).put("manual", c.getInt(7)))
        }
        d.put("faces", faces)
        val done = JSONArray()
        db.rawQuery("SELECT media_id FROM faces_done", null).use { c -> while (c.moveToNext()) done.put(c.getLong(0)) }
        d.put("facesDone", done)
        if (tableExists(db, "old_names")) {
            val old = JSONArray()
            db.rawQuery("SELECT media_id, cx, cy, name FROM old_names", null).use { c ->
                while (c.moveToNext()) old.put(JSONObject().put("media", c.getLong(0))
                    .put("cx", c.getDouble(1)).put("cy", c.getDouble(2)).put("name", c.getString(3) ?: ""))
            }
            d.put("oldNames", old)
        }
        root.put("db", d)
        // vault metadata only — never the files themselves
        root.put("vaultMeta", Vault.exportMeta(ctx))
        return root
    }

    private fun key(password: CharArray, salt: ByteArray, iterations: Int): SecretKeySpec {
        val spec = PBEKeySpec(password, salt, iterations, 256)
        val raw = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        spec.clearPassword()
        return SecretKeySpec(raw, "AES")
    }

    fun encrypt(plain: String, password: String): String {
        val rnd = SecureRandom()
        val salt = ByteArray(16).also { rnd.nextBytes(it) }
        val iv = ByteArray(12).also { rnd.nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key(password.toCharArray(), salt, ITERATIONS), GCMParameterSpec(128, iv))
        val data = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        return JSONObject()
            .put("app", "gallery-plus").put("kind", KIND_ENC).put("version", 1)
            .put("exportedAt", System.currentTimeMillis())
            .put("kdf", "PBKDF2WithHmacSHA256").put("iterations", ITERATIONS)
            .put("salt", Base64.encodeToString(salt, Base64.NO_WRAP))
            .put("iv", Base64.encodeToString(iv, Base64.NO_WRAP))
            .put("data", Base64.encodeToString(data, Base64.NO_WRAP))
            .toString(2)
    }

    fun decrypt(envelope: JSONObject, password: String): JSONObject {
        val salt = Base64.decode(envelope.getString("salt"), Base64.DEFAULT)
        val iv = Base64.decode(envelope.getString("iv"), Base64.DEFAULT)
        val data = Base64.decode(envelope.getString("data"), Base64.DEFAULT)
        val iter = envelope.optInt("iterations", ITERATIONS).coerceIn(50_000, 2_000_000)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(password.toCharArray(), salt, iter), GCMParameterSpec(128, iv))
        return JSONObject(String(cipher.doFinal(data), Charsets.UTF_8))
    }

    data class Summary(val exportedAt: Long, val albums: Int, val albumItems: Int,
                       val persons: Int, val named: Int, val analysis: Int, val vaultMeta: Int)

    /** Full validation before anything is applied. Throws with a Hebrew reason. */
    fun validate(root: JSONObject): Summary {
        if (root.optString("kind") != KIND) throw IllegalArgumentException("זה לא קובץ נתונים של גלריה+")
        val ver = root.optInt("version", -1)
        if (ver < 1 || ver > 1) throw IllegalArgumentException("גרסת קובץ לא נתמכת ($ver)")
        val db = root.optJSONObject("db") ?: throw IllegalArgumentException("חסר חלק הנתונים בקובץ")
        fun arr(o: JSONObject, k: String, max: Int): JSONArray {
            val a = o.optJSONArray(k) ?: return JSONArray()
            if (a.length() > max) throw IllegalArgumentException("הקובץ גדול מדי בחלק $k")
            return a
        }
        val albums = arr(db, "albums", 10_000)
        var albumItems = 0
        for (i in 0 until albums.length()) {
            val a = albums.optJSONObject(i) ?: throw IllegalArgumentException("אלבום פגום בקובץ")
            if (a.optString("name").length > 300) throw IllegalArgumentException("שם אלבום ארוך מדי בקובץ")
            val its = a.optJSONArray("items") ?: JSONArray()
            if (its.length() > 200_000) throw IllegalArgumentException("אלבום גדול מדי בקובץ")
            albumItems += its.length()
        }
        val persons = arr(db, "persons", 20_000)
        var named = 0
        for (i in 0 until persons.length()) {
            val p = persons.optJSONObject(i) ?: throw IllegalArgumentException("אדם פגום בקובץ")
            if (p.optString("name").length > 200) throw IllegalArgumentException("שם אדם ארוך מדי בקובץ")
            if (p.optString("name").isNotBlank()) named++
            val cen = p.optString("centroid")
            if (cen.isNotEmpty()) try { Base64.decode(cen, Base64.DEFAULT) } catch (_: Exception) { throw IllegalArgumentException("נתוני פנים פגומים בקובץ") }
        }
        val faces = arr(db, "faces", 500_000)
        for (i in 0 until faces.length()) {
            val f = faces.optJSONObject(i) ?: throw IllegalArgumentException("רשומת פנים פגומה בקובץ")
            val emb = f.optString("emb")
            if (emb.isNotEmpty()) try { Base64.decode(emb, Base64.DEFAULT) } catch (_: Exception) { throw IllegalArgumentException("נתוני פנים פגומים בקובץ") }
        }
        arr(db, "analysis", 500_000); arr(db, "facesDone", 500_000); arr(db, "oldNames", 100_000)
        val vaultMeta = arr(root, "vaultMeta", 100_000)
        root.optJSONObject("settings") ?: throw IllegalArgumentException("חסרות הגדרות בקובץ")
        return Summary(root.optLong("exportedAt"), albums.length(), albumItems,
            persons.length(), named, db.optJSONArray("analysis")?.length() ?: 0, vaultMeta.length())
    }

    /** Keeps a private copy of the current state before an import touches anything. */
    private fun autoBackup(ctx: Context) {
        val dir = File(ctx.filesDir, "import-backups").apply { mkdirs() }
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        File(dir, "before-import-$stamp.json").writeText(buildExport(ctx).toString())
        dir.listFiles()?.sortedByDescending { it.lastModified() }?.drop(3)?.forEach { it.delete() }
    }

    /**
     * Applies a validated import. Replace: current albums/people/analysis/
     * settings are swapped for the file's (ids preserved, so favourites and
     * sync state keep pointing at the same albums). Merge: albums match by
     * name, people by name, existing analysis wins, settings from the file
     * overwrite. Tokens and cloud connections are never touched either way.
     * Any failure leaves the database unchanged (single transaction).
     */
    fun apply(ctx: Context, root: JSONObject, replace: Boolean) {
        validate(root)
        autoBackup(ctx)
        val db = Db.get(ctx).writableDatabase
        val d = root.getJSONObject("db")
        db.beginTransaction()
        try {
            if (replace) {
                db.delete("album_items", null, null); db.delete("albums", null, null)
                db.delete("analysis", null, null); db.delete("faces", null, null)
                db.delete("persons", null, null); db.delete("faces_done", null, null)
                if (tableExists(db, "old_names")) db.delete("old_names", null, null)
            }
            // persons first (faces point at them); merge matches by name
            val personMap = HashMap<Long, Long>()
            val existingByName = HashMap<String, Long>()
            if (!replace) db.rawQuery("SELECT id, name FROM persons WHERE name <> ''", null).use { c ->
                while (c.moveToNext()) existingByName[(c.getString(1) ?: "").trim().lowercase()] = c.getLong(0)
            }
            val persons = d.optJSONArray("persons") ?: JSONArray()
            for (i in 0 until persons.length()) {
                val p = persons.getJSONObject(i)
                val oldId = p.optLong("id")
                val name = p.optString("name")
                val match = if (!replace && name.isNotBlank()) existingByName[name.trim().lowercase()] else null
                if (match != null) { personMap[oldId] = match; continue }
                val v = ContentValues().apply {
                    if (replace && oldId > 0) put("id", oldId)
                    put("name", name)
                    val cen = p.optString("centroid")
                    if (cen.isNotEmpty()) put("centroid", Base64.decode(cen, Base64.DEFAULT))
                    put("n", p.optInt("n")); put("hidden", p.optInt("hidden"))
                }
                personMap[oldId] = db.insertWithOnConflict("persons", null, v, SQLiteDatabase.CONFLICT_REPLACE)
            }
            // albums; merge matches by name
            val existingAlbums = HashMap<String, Long>()
            if (!replace) db.rawQuery("SELECT id, name FROM albums", null).use { c ->
                while (c.moveToNext()) existingAlbums[(c.getString(1) ?: "").trim().lowercase()] = c.getLong(0)
            }
            val albums = d.optJSONArray("albums") ?: JSONArray()
            for (i in 0 until albums.length()) {
                val a = albums.getJSONObject(i)
                val name = a.optString("name")
                val albumId = existingAlbums[name.trim().lowercase()] ?: run {
                    val v = ContentValues().apply {
                        if (replace && a.optLong("id") > 0) put("id", a.optLong("id"))
                        put("name", name); put("created", a.optLong("created", System.currentTimeMillis()))
                    }
                    db.insertWithOnConflict("albums", null, v, SQLiteDatabase.CONFLICT_REPLACE)
                }
                val its = a.optJSONArray("items") ?: JSONArray()
                for (j in 0 until its.length()) {
                    val it = its.optJSONObject(j) ?: continue
                    db.insertWithOnConflict("album_items", null, ContentValues().apply {
                        put("album_id", albumId); put("media_id", it.optLong("media")); put("added", it.optLong("added"))
                    }, SQLiteDatabase.CONFLICT_IGNORE)
                }
            }
            // analysis: replace inserts all; merge keeps what is already here
            val analysis = d.optJSONArray("analysis") ?: JSONArray()
            for (i in 0 until analysis.length()) {
                val a = analysis.getJSONObject(i)
                db.insertWithOnConflict("analysis", null, ContentValues().apply {
                    put("id", a.optLong("id")); put("faces", a.optInt("faces")); put("big_face", a.optDouble("bigFace"))
                    put("text_lines", a.optInt("textLines")); put("text_area", a.optDouble("textArea"))
                    put("labels", a.optString("labels")); put("txt", a.optString("text")); put("hash", a.optLong("hash"))
                    put("lat", a.optDouble("lat")); put("lng", a.optDouble("lng")); put("v", a.optInt("v", 1))
                }, if (replace) SQLiteDatabase.CONFLICT_REPLACE else SQLiteDatabase.CONFLICT_IGNORE)
            }
            // faces; merge skips a face already recorded at the same spot
            val knownFaces = HashSet<String>()
            if (!replace) db.rawQuery("SELECT media_id, l, t FROM faces", null).use { c ->
                while (c.moveToNext()) knownFaces += "${c.getLong(0)}|${"%.3f".format(Locale.US, c.getDouble(1))}|${"%.3f".format(Locale.US, c.getDouble(2))}"
            }
            val faces = d.optJSONArray("faces") ?: JSONArray()
            for (i in 0 until faces.length()) {
                val f = faces.getJSONObject(i)
                val sig = "${f.optLong("media")}|${"%.3f".format(Locale.US, f.optDouble("l"))}|${"%.3f".format(Locale.US, f.optDouble("t"))}"
                if (!replace && sig in knownFaces) continue
                db.insert("faces", null, ContentValues().apply {
                    put("media_id", f.optLong("media")); put("l", f.optDouble("l")); put("t", f.optDouble("t"))
                    put("r", f.optDouble("r")); put("b", f.optDouble("b"))
                    val emb = f.optString("emb")
                    if (emb.isNotEmpty()) put("emb", Base64.decode(emb, Base64.DEFAULT))
                    put("person", personMap[f.optLong("person")] ?: 0L); put("manual", f.optInt("manual"))
                })
            }
            val done = d.optJSONArray("facesDone") ?: JSONArray()
            for (i in 0 until done.length()) db.insertWithOnConflict("faces_done", null,
                ContentValues().apply { put("media_id", done.optLong(i)) }, SQLiteDatabase.CONFLICT_IGNORE)
            val old = d.optJSONArray("oldNames") ?: JSONArray()
            if (old.length() > 0) {
                db.execSQL("CREATE TABLE IF NOT EXISTS old_names(media_id INTEGER, cx REAL, cy REAL, name TEXT)")
                for (i in 0 until old.length()) {
                    val o = old.getJSONObject(i)
                    db.insert("old_names", null, ContentValues().apply {
                        put("media_id", o.optLong("media")); put("cx", o.optDouble("cx"))
                        put("cy", o.optDouble("cy")); put("name", o.optString("name"))
                    })
                }
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        // settings + side prefs (outside the DB transaction, after it succeeded)
        applyPrefs(ctx.getSharedPreferences("settings", Context.MODE_PRIVATE),
            root.optJSONObject("settings") ?: JSONObject(), replace, true)
        val prefs = root.optJSONObject("prefs") ?: JSONObject()
        for (name in extraPrefs) prefs.optJSONObject(name)?.let {
            applyPrefs(ctx.getSharedPreferences(name, Context.MODE_PRIVATE), it, replace, false)
        }
        Vault.importMeta(ctx, root.optJSONArray("vaultMeta") ?: JSONArray())
    }
}

/** Settings section: export / import with password option and merge-or-replace. */
@Composable
fun DataTransferSection() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf<String?>(null) }
    var exportAsk by remember { mutableStateOf(false) }
    var pendingExport by remember { mutableStateOf<String?>(null) }   // file content waiting for a destination
    var pendingImport by remember { mutableStateOf<JSONObject?>(null) }
    var importSummary by remember { mutableStateOf<DataTransfer.Summary?>(null) }
    var encryptedImport by remember { mutableStateOf<JSONObject?>(null) }

    val createDoc = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val content = pendingExport; pendingExport = null
        if (uri == null || content == null) return@rememberLauncherForActivityResult
        scope.launch {
            busy = "שומר קובץ…"
            val ok = withContext(Dispatchers.IO) {
                try { ctx.contentResolver.openOutputStream(uri)!!.use { it.write(content.toByteArray(Charsets.UTF_8)) }; true }
                catch (_: Exception) { false }
            }
            busy = null
            toast(ctx, if (ok) "הנתונים יוצאו לקובץ" else "השמירה נכשלה")
        }
    }
    val openDoc = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            busy = "קורא קובץ…"
            try {
                val text = withContext(Dispatchers.IO) {
                    ctx.contentResolver.openInputStream(uri)!!.use { it.readBytes().toString(Charsets.UTF_8) }
                }
                val root = JSONObject(text)
                when (root.optString("kind")) {
                    DataTransfer.KIND_ENC -> encryptedImport = root
                    DataTransfer.KIND -> { importSummary = DataTransfer.validate(root); pendingImport = root }
                    else -> toast(ctx, "זה לא קובץ נתונים של גלריה+")
                }
            } catch (e: IllegalArgumentException) { toast(ctx, e.message ?: "הקובץ לא תקין") }
            catch (_: Exception) { toast(ctx, "לא ניתן לקרוא את הקובץ") }
            busy = null
        }
    }

    SetSection("ייצוא וייבוא נתונים",
        footer = "הקובץ כולל אלבומים וסדרם, הגדרות (כולל סדר הכפתורים), שמות אנשים ושיוכים, מועדפים ומטא־דאטה של המיון. לא נכללים: התמונות עצמן, קבצי התיקייה הנעולה, טוקנים וסיסמאות של חשבונות ענן. קובץ גלוי מכיל מידע רגיש (שמות, מיקומים, טקסט מתמונות) — מומלץ להצפין בסיסמה.") {
        SetLink("📤 ייצוא נתוני האפליקציה לקובץ", sub = "גיבוי אישי או מעבר לטלפון אחר", divider = true) { exportAsk = true }
        SetLink("📥 ייבוא נתונים מקובץ", sub = "מיזוג עם הקיים או החלפה מלאה, עם גיבוי אוטומטי לפני", divider = false) {
            openDoc.launch(arrayOf("*/*"))
        }
        if (busy != null) Row(Modifier.padding(horizontal = 20.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            Spacer(Modifier.width(8.dp)); Text(busy!!, fontSize = 13.sp)
        }
    }

    if (exportAsk) {
        var pw by remember { mutableStateOf("") }
        var pw2 by remember { mutableStateOf("") }
        var plain by remember { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { exportAsk = false },
            title = { Text("ייצוא נתונים") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text("מומלץ להצפין את הקובץ בסיסמה. בלי סיסמה, כל מי שיגיע לקובץ יוכל לקרוא שמות אנשים, מיקומים וטקסט מהתמונות.", fontSize = 14.sp)
                    Spacer(Modifier.height(10.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(plain, { plain = it }); Text("ייצוא גלוי, בלי סיסמה", fontSize = 14.sp)
                    }
                    if (!plain) {
                        OutlinedTextField(pw, { pw = it }, label = { Text("סיסמה (לפחות 8 תווים)") }, singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                            modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
                        OutlinedTextField(pw2, { pw2 = it }, label = { Text("סיסמה שוב") }, singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                            modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
                        if (pw.isNotEmpty() && pw != pw2) Text("הסיסמאות לא זהות", color = MaterialTheme.colorScheme.error, fontSize = 13.sp)
                    }
                }
            },
            confirmButton = {
                TextButton(enabled = plain || (pw.length >= 8 && pw == pw2), onClick = {
                    exportAsk = false
                    scope.launch {
                        busy = "מכין קובץ…"
                        pendingExport = withContext(Dispatchers.IO) {
                            val plainJson = DataTransfer.buildExport(ctx).toString(2)
                            if (plain) plainJson else DataTransfer.encrypt(plainJson, pw)
                        }
                        busy = null
                        val stamp = SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date())
                        createDoc.launch("gallery-plus-data-$stamp.json")
                    }
                }) { Text("ייצוא") }
            },
            dismissButton = { TextButton(onClick = { exportAsk = false }) { Text("ביטול") } },
        )
    }

    encryptedImport?.let { env ->
        var pw by remember { mutableStateOf("") }
        var wrong by remember { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { encryptedImport = null },
            title = { Text("הקובץ מוצפן") },
            text = {
                Column {
                    OutlinedTextField(pw, { pw = it; wrong = false }, label = { Text("סיסמת הקובץ") }, singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        modifier = Modifier.fillMaxWidth())
                    if (wrong) Text("סיסמה שגויה או קובץ פגום", color = MaterialTheme.colorScheme.error, fontSize = 13.sp)
                }
            },
            confirmButton = {
                TextButton(enabled = pw.isNotEmpty(), onClick = {
                    scope.launch {
                        busy = "מפענח…"
                        try {
                            val root = withContext(Dispatchers.IO) { DataTransfer.decrypt(env, pw) }
                            importSummary = DataTransfer.validate(root); pendingImport = root; encryptedImport = null
                        } catch (e: IllegalArgumentException) { toast(ctx, e.message ?: "הקובץ לא תקין"); encryptedImport = null }
                        catch (_: Exception) { wrong = true }
                        busy = null
                    }
                }) { Text("פתיחה") }
            },
            dismissButton = { TextButton(onClick = { encryptedImport = null }) { Text("ביטול") } },
        )
    }

    val root = pendingImport; val sum = importSummary
    if (root != null && sum != null) {
        AlertDialog(
            onDismissRequest = { pendingImport = null; importSummary = null },
            title = { Text("ייבוא נתונים") },
            text = {
                Text(
                    "בקובץ: ${fmtNum(sum.albums)} אלבומים (${fmtNum(sum.albumItems)} פריטים), " +
                    "${fmtNum(sum.named)} אנשים עם שם, מטא־דאטה של ${fmtNum(sum.analysis)} תמונות" +
                    (if (sum.exportedAt > 0) ", יוצא ב־${fmtDate(sum.exportedAt)}" else "") + ".\n\n" +
                    "מיזוג: אלבומים ואנשים באותו שם מתאחדים, והקיים לא נמחק.\n" +
                    "החלפה: האלבומים, האנשים וההגדרות הנוכחיים מוחלפים באלה שבקובץ.\n\n" +
                    "לפני הייבוא נשמר גיבוי אוטומטי של המצב הנוכחי בתוך האפליקציה. " +
                    "חשבונות הענן והתיקייה הנעולה לא נוגעים. בסיום האפליקציה תופעל מחדש כדי שההגדרות ייכנסו לתוקף.",
                    fontSize = 14.sp)
            },
            confirmButton = {
                Row {
                    TextButton(onClick = { doImport(ctx, scope, root, replace = false) { busy = it }; pendingImport = null; importSummary = null }) { Text("מיזוג") }
                    TextButton(onClick = { doImport(ctx, scope, root, replace = true) { busy = it }; pendingImport = null; importSummary = null }) { Text("החלפה") }
                }
            },
            dismissButton = { TextButton(onClick = { pendingImport = null; importSummary = null }) { Text("ביטול") } },
        )
    }
}

private fun doImport(ctx: Context, scope: kotlinx.coroutines.CoroutineScope, root: JSONObject,
                     replace: Boolean, setBusy: (String?) -> Unit) {
    scope.launch {
        setBusy("מייבא…")
        try {
            withContext(Dispatchers.IO) { DataTransfer.apply(ctx, root, replace) }
            toast(ctx, "הייבוא הושלם — האפליקציה מופעלת מחדש")
            // settings delegates cache their values, so a clean restart is
            // the reliable way for imported settings to take effect
            val act = ctx as? Activity
            val intent = ctx.packageManager.getLaunchIntentForPackage(ctx.packageName)
                ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            if (intent != null) ctx.startActivity(intent)
            act?.finishAffinity()
            Runtime.getRuntime().exit(0)
        } catch (e: Exception) {
            setBusy(null)
            toast(ctx, "הייבוא נכשל ולא שונה דבר: ${e.message ?: ""}")
        }
    }
}

// ─────────────────── 2. recycle bin ───────────────────

data class TrashItem(val id: Long, val uri: Uri, val name: String, val isVideo: Boolean,
                     val size: Long, val modified: Long, val expires: Long, val bucket: String)

/** Items in the system trash (MediaStore IS_TRASHED), newest first. */
fun queryTrash(ctx: Context): List<TrashItem> {
    val uri = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL)
    val proj = arrayOf(
        BaseColumns._ID, MediaStore.Files.FileColumns.MEDIA_TYPE, MediaStore.MediaColumns.DISPLAY_NAME,
        MediaStore.MediaColumns.MIME_TYPE, MediaStore.MediaColumns.SIZE, MediaStore.MediaColumns.DATE_MODIFIED,
        MediaStore.MediaColumns.DATE_EXPIRES, MediaStore.MediaColumns.BUCKET_DISPLAY_NAME,
    )
    val img = MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE
    val vid = MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO
    val args = Bundle().apply {
        putString(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION,
            "${MediaStore.Files.FileColumns.MEDIA_TYPE} IN (?,?)")
        putStringArray(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS,
            arrayOf(img.toString(), vid.toString()))
        putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_ONLY)
        putString(android.content.ContentResolver.QUERY_ARG_SQL_SORT_ORDER,
            "${MediaStore.MediaColumns.DATE_MODIFIED} DESC")
    }
    val out = ArrayList<TrashItem>()
    try {
        ctx.contentResolver.query(uri, proj, args, null)?.use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(0); val isVideo = c.getInt(1) == vid
                val base = if (isVideo) MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                           else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                out += TrashItem(id, ContentUris.withAppendedId(base, id), c.getString(2) ?: "",
                    isVideo, c.getLong(4), c.getLong(5) * 1000L,
                    if (c.isNull(6)) 0L else c.getLong(6) * 1000L, c.getString(7) ?: "")
            }
        }
    } catch (_: Exception) { /* no trash access — show empty rather than crash */ }
    return out
}

/** Recycle-bin sort options; index is persisted in Prefs.trashSort. */
private val trashSortOptions = listOf(
    "תאריך: חדש קודם", "תאריך: ישן קודם",
    "שם: א–ת", "שם: ת–א",
    "גודל: גדול קודם", "גודל: קטן קודם",
    "סוג: תמונות קודם", "סוג: סרטונים קודם",
)

private fun sortTrash(items: List<TrashItem>, mode: Int): List<TrashItem> = when (mode) {
    1 -> items.sortedBy { it.modified }
    2 -> items.sortedBy { it.name.lowercase() }
    3 -> items.sortedByDescending { it.name.lowercase() }
    4 -> items.sortedByDescending { it.size }
    5 -> items.sortedBy { it.size }
    6 -> items.sortedWith(compareBy<TrashItem> { it.isVideo }.thenByDescending { it.modified })
    7 -> items.sortedWith(compareByDescending<TrashItem> { it.isVideo }.thenByDescending { it.modified })
    else -> items.sortedByDescending { it.modified }
}

@Composable
fun TrashScreen(act: MainActivity) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var items by remember { mutableStateOf<List<TrashItem>?>(null) }
    var sortMode by remember { mutableStateOf(Prefs.trashSort.coerceIn(0, trashSortOptions.lastIndex)) }
    var viewMode by remember { mutableStateOf(Prefs.trashView.coerceIn(0, 1)) }   // 0 gallery, 1 list
    var selected by remember { mutableStateOf<Set<Long>>(emptySet()) }
    var confirmDelete by remember { mutableStateOf<List<TrashItem>?>(null) }
    var confirmEmpty by remember { mutableStateOf(0) }   // 0 none, 1 first ask, 2 final ask
    var menu by remember { mutableStateOf(false) }

    fun reload() { scope.launch { items = withContext(Dispatchers.IO) { queryTrash(ctx) } } }
    LaunchedEffect(Unit) { reload() }

    val sender = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { r ->
        selected = emptySet(); reload()
        if (r.resultCode == Activity.RESULT_OK) scope.launch { Repo.reload(ctx) }
    }
    fun systemRequest(uris: List<Uri>, restore: Boolean) {
        if (uris.isEmpty()) return
        try {
            val pi = if (restore) MediaStore.createTrashRequest(ctx.contentResolver, uris, false)
                     else MediaStore.createDeleteRequest(ctx.contentResolver, uris)
            sender.launch(IntentSenderRequest.Builder(pi.intentSender).build())
        } catch (_: Exception) { toast(ctx, "המערכת לא אישרה את הפעולה") }
    }

    val list = remember(items, sortMode) { sortTrash(items ?: emptyList(), sortMode) }
    val sel = list.filter { it.id in selected }
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).statusBarsPadding().navigationBarsPadding()) {
        if (selected.isEmpty()) {
            TopBar("🗑️ סל מיחזור",
                if (items == null) "טוען…" else "${fmtNum(list.size)} פריטים · נמחקים לבד אחרי כ־30 יום",
                onBack = { act.back() }) {
                if (list.isNotEmpty()) Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "עוד") }
                    DropdownMenu(menu, { menu = false }) {
                        DropdownMenuItem({ Text("בחירת הכל") }, { menu = false; selected = list.map { it.id }.toSet() })
                        DropdownMenuItem({ Text("ריקון הסל") }, { menu = false; confirmEmpty = 1 })
                    }
                }
            }
        } else {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { selected = emptySet() }) { Text("✕") }
                Text("${fmtNum(sel.size)} נבחרו", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                TextButton(onClick = { selected = list.map { it.id }.toSet() }) { Text("הכל") }
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { systemRequest(sel.map { it.uri }, restore = true) }, modifier = Modifier.weight(1f)) {
                    Text("♻️ שחזור")
                }
                OutlinedButton(onClick = { confirmDelete = sel }, modifier = Modifier.weight(1f)) {
                    Text("מחיקה לצמיתות", color = MaterialTheme.colorScheme.error)
                }
            }
        }
        if (list.isNotEmpty()) Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("תצוגה:", fontSize = 13.sp, color = Muted)
            FilterChip(selected = viewMode == 0,
                onClick = { viewMode = 0; Prefs.trashView = 0 },
                label = { Text("▦ גלריה", fontSize = 12.sp) })
            FilterChip(selected = viewMode == 1,
                onClick = { viewMode = 1; Prefs.trashView = 1 },
                label = { Text("☰ רשימה", fontSize = 12.sp) })
        }
        if (list.isNotEmpty()) Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("מיון:", fontSize = 13.sp, color = Muted)
            trashSortOptions.forEachIndexed { i, label ->
                FilterChip(
                    selected = sortMode == i,
                    onClick = { sortMode = i; Prefs.trashSort = i },
                    label = { Text(label, fontSize = 12.sp) },
                )
            }
        }
        when {
            items == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            list.isEmpty() -> Column(Modifier.fillMaxSize().padding(32.dp),
                verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                Text("🗑️", fontSize = 48.sp)
                Spacer(Modifier.height(12.dp))
                Text("הסל ריק", fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Text("תמונות וסרטונים שנמחקו יופיעו כאן למשך כ־30 יום, ואפשר יהיה לשחזר אותם.",
                    color = Muted, fontSize = 14.sp, modifier = Modifier.padding(top = 6.dp))
            }
            viewMode == 1 -> LazyColumn(
                contentPadding = PaddingValues(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                listItems(list, key = { it.id }) { item ->
                    val isSel = item.id in selected
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                        .background(if (isSel) MaterialTheme.colorScheme.primaryContainer else CardBg)
                        .clickable { selected = if (isSel) selected - item.id else selected + item.id }
                        .padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        val thumb by produceState<Bitmap?>(null, item.id) {
                            value = withContext(Dispatchers.IO) {
                                try { ctx.contentResolver.loadThumbnail(item.uri, Size(256, 256), null) }
                                catch (_: Exception) { null }
                            }
                        }
                        Box(Modifier.size(56.dp).clip(RoundedCornerShape(8.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
                            if (thumb != null) Image(thumb!!.asImageBitmap(), null,
                                contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                            else Text(if (item.size == 0L) "⚠️" else if (item.isVideo) "🎬" else "🖼️", fontSize = 24.sp)
                            if (isSel) Text("✅", fontSize = 16.sp, modifier = Modifier.align(Alignment.TopStart).padding(2.dp))
                        }
                        Column(Modifier.weight(1f).padding(start = 10.dp)) {
                            Text((if (item.size == 0L) "⚠️ לא קריא · " else "") + item.name,
                                fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(buildString {
                                append(if (item.isVideo) "סרטון" else "תמונה"); append(" · ")
                                append(fmtSize(ctx, item.size)); append(" · ")
                                append(fmtDate(item.modified))
                                if (item.expires > 0) {
                                    val days = ((item.expires - System.currentTimeMillis()) / 86_400_000L).coerceAtLeast(0)
                                    append(" · עוד $days ימים")
                                }
                            }, fontSize = 11.sp, color = Muted, maxLines = 1)
                        }
                        if (isSel) Text("✅", fontSize = 18.sp)
                    }
                }
            }
            else -> LazyVerticalGrid(
                columns = GridCells.Fixed(3),
                contentPadding = PaddingValues(8.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                items(list, key = { it.id }) { item ->
                    val isSel = item.id in selected
                    Column(Modifier.clip(RoundedCornerShape(12.dp))
                        .background(if (isSel) MaterialTheme.colorScheme.primaryContainer else CardBg)
                        .clickable { selected = if (isSel) selected - item.id else selected + item.id }
                        .padding(6.dp)) {
                        val thumb by produceState<Bitmap?>(null, item.id) {
                            value = withContext(Dispatchers.IO) {
                                try { ctx.contentResolver.loadThumbnail(item.uri, Size(256, 256), null) }
                                catch (_: Exception) { null }
                            }
                        }
                        Box(Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(8.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
                            if (thumb != null) Image(thumb!!.asImageBitmap(), null,
                                contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                            else Text(if (item.size == 0L) "⚠️" else if (item.isVideo) "🎬" else "🖼️", fontSize = 32.sp)
                            if (isSel) Text("✅", fontSize = 20.sp, modifier = Modifier.align(Alignment.TopStart).padding(4.dp))
                        }
                        Text(item.name, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 4.dp))
                        Text(buildString {
                            append(fmtSize(ctx, item.size)); append(" · ")
                            append(fmtDate(item.modified))
                            if (item.expires > 0) {
                                val days = ((item.expires - System.currentTimeMillis()) / 86_400_000L).coerceAtLeast(0)
                                append(" · עוד $days ימים")
                            }
                        }, fontSize = 10.sp, color = Muted, maxLines = 1)
                    }
                }
            }
        }
    }
    confirmDelete?.let { targets ->
        ConfirmDialog("למחוק לצמיתות?",
            "${fmtNum(targets.size)} פריטים יימחקו מהטלפון ולא ניתן יהיה לשחזר אותם.",
            "מחיקה לצמיתות", onDismiss = { confirmDelete = null }) {
            confirmDelete = null; systemRequest(targets.map { it.uri }, restore = false)
        }
    }
    if (confirmEmpty == 1) ConfirmDialog("לרוקן את סל המיחזור?",
        "כל ${fmtNum(list.size)} הפריטים בסל יימחקו לצמיתות.", "המשך",
        onDismiss = { confirmEmpty = 0 }) { confirmEmpty = 2 }
    if (confirmEmpty == 2) ConfirmDialog("בטוח לגמרי?",
        "אין דרך חזרה — הפריטים ייעלמו מהטלפון.", "ריקון הסל",
        onDismiss = { confirmEmpty = 0 }) {
        confirmEmpty = 0; systemRequest(list.map { it.uri }, restore = false)
    }
}

// ─────────────────── 3. text + QR from a photo ───────────────────

data class ExtractedText(val text: String, val fromCache: Boolean, val codes: List<String>, val note: String = "")

/**
 * Hebrew+English OCR with Tesseract, entirely on the phone. Language data
 * (tessdata_best heb+eng since v38, for accuracy over size) ships in assets
 * and is copied once to private storage, where Tesseract expects a
 * tessdata/ folder.
 *
 * v37 fix: v36 sized the assets with AssetManager.openFd, which throws for
 * compressed assets — and .traineddata was deflated in the APK — so the
 * copy never happened, the exception was swallowed, and Hebrew photos
 * silently fell back to ML Kit Latin (gibberish). Now the data is copied
 * through a plain stream (no openFd), the result is verified by size, the
 * asset is stored uncompressed, and any engine failure is reported to the
 * user instead of being hidden behind the Latin fallback.
 */
private class OcrFailure(message: String) : Exception(message)

/** Copy heb+eng traineddata from assets to filesDir/tessdata, verified. */
private fun ensureTessData(ctx: Context) {
    val dir = File(ctx.filesDir, "tessdata").apply { mkdirs() }
    for (lang in listOf("heb", "eng")) {
        val out = File(dir, "$lang.traineddata")
        val tmp = File(dir, "$lang.tmp")
        var copied = 0L
        ctx.assets.open("tessdata/$lang.traineddata").use { input ->
            tmp.outputStream().use { output ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buf); if (n < 0) break
                    output.write(buf, 0, n); copied += n
                }
                output.flush()
            }
        }
        if (copied == 0L || tmp.length() != copied) {
            tmp.delete(); throw OcrFailure("נתוני השפה $lang לא הועתקו כראוי")
        }
        if (out.exists() && out.length() == copied) tmp.delete()
        else {
            if (out.exists()) out.delete()
            if (!tmp.renameTo(out)) { tmp.copyTo(out, overwrite = true); tmp.delete() }
        }
        if (!out.exists() || out.length() != copied)
            throw OcrFailure("נתוני השפה $lang חסרים באחסון הפרטי")
    }
}

private fun ocrSize(src: Bitmap): Pair<Int, Int> {
    val maxSide = maxOf(src.width, src.height)
    val scale = if (maxSide < 2200) minOf(2200f / maxSide, 3f) else 1f
    return (src.width * scale).toInt().coerceAtLeast(1) to
        (src.height * scale).toInt().coerceAtLeast(1)
}

/** Variant A: ARGB_8888 copy, upscaled when small, greyscale + mild
 *  contrast — the shape Tesseract reads best on clean documents. */
private fun ocrBitmap(src: Bitmap): Bitmap {
    val (w, h) = ocrSize(src)
    val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val cm = ColorMatrix().apply {
        setSaturation(0f)
        // mild contrast stretch around mid-grey
        val c = 1.15f; val t = (1f - c) * 127.5f
        postConcat(ColorMatrix(floatArrayOf(
            c, 0f, 0f, 0f, t, 0f, c, 0f, 0f, t, 0f, 0f, c, 0f, t, 0f, 0f, 0f, 1f, 0f)))
    }
    Canvas(out).drawBitmap(src, null, android.graphics.Rect(0, 0, w, h),
        Paint(Paint.FILTER_BITMAP_FLAG).apply { colorFilter = ColorMatrixColorFilter(cm) })
    return out
}

/** Variant B: adaptive binarisation (local-mean threshold via integral
 *  image, inverted when the page is mostly dark). Rescues shadowed /
 *  low-contrast photos where the greyscale variant finds nothing —
 *  measured locally on degraded Hebrew test images (v38). */
private fun ocrBinaryBitmap(src: Bitmap): Bitmap {
    val grey = ocrBitmap(src)
    val w = grey.width; val h = grey.height
    val px = IntArray(w * h)
    grey.getPixels(px, 0, w, 0, 0, w, h)
    if (grey !== src) grey.recycle()
    val lum = IntArray(w * h) { i ->
        val p = px[i]
        ((p shr 16 and 0xFF) * 299 + (p shr 8 and 0xFF) * 587 + (p and 0xFF) * 114) / 1000
    }
    var win = maxOf(15, w / 24)
    if (win % 2 == 0) win++
    val pad = win / 2
    // integral image over edge-padded luminance
    val iw = w + 2 * pad + 1
    val integral = LongArray(iw * (h + 2 * pad + 1))
    for (y in 0 until h + 2 * pad) {
        val sy = (y - pad).coerceIn(0, h - 1)
        var rowSum = 0L
        for (x in 0 until w + 2 * pad) {
            val sx = (x - pad).coerceIn(0, w - 1)
            rowSum += lum[sy * w + sx]
            integral[(y + 1) * iw + x + 1] = integral[y * iw + x + 1] + rowSum
        }
    }
    var black = 0
    for (y in 0 until h) for (x in 0 until w) {
        val x0 = x; val y0 = y; val x1 = x + win; val y1 = y + win
        val sum = integral[y1 * iw + x1] - integral[y0 * iw + x1] -
            integral[y1 * iw + x0] + integral[y0 * iw + x0]
        val mean = sum / (win * win)
        val isBlack = lum[y * w + x] < mean - 12
        if (isBlack) black++
        px[y * w + x] = if (isBlack) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
    }
    if (black > w * h / 2) for (i in px.indices)
        px[i] = if (px[i] == 0xFF000000.toInt()) 0xFFFFFFFF.toInt() else 0xFF000000.toInt()
    val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    out.setPixels(px, 0, w, 0, 0, w, h)
    return out
}

private fun hebrewCount(text: String): Int = text.count { it in '\u0590'..'\u05FF' }

/** Quality of one pass: engine mean confidence, weighted by how much text
 *  was found and by Hebrew share, so a short confident fragment or reversed
 *  Latin never beats a fuller Hebrew reading. Same formula as the local
 *  CER measurements that chose these variants (v38). */
private fun ocrQuality(text: String, confidence: Int): Double {
    val alnum = text.count { it.isLetterOrDigit() }
    if (alnum == 0) return 0.0
    val share = hebrewCount(text).toDouble() / alnum
    val coverage = minOf(alnum, 200) / 200.0
    return confidence * (0.6 + 0.4 * coverage) + 15 * share
}

/** One Tesseract pass: (text, meanConfidence). Throws OcrFailure with a
 *  Hebrew reason on failure. */
private fun tesseractPass(ctx: Context, bmp: Bitmap, langs: String, psm: Int): Pair<String, Int> {
    val tess = TessBaseAPI()
    try {
        if (!tess.init(ctx.filesDir.absolutePath, langs, TessBaseAPI.OEM_LSTM_ONLY))
            throw OcrFailure("מנוע העברית לא אותחל ($langs)")
        tess.pageSegMode = psm
        tess.setVariable("preserve_interword_spaces", "1")
        tess.setImage(bmp)
        val text = tess.utF8Text?.trim().orEmpty()
        return text to tess.meanConfidence()
    } finally { try { tess.recycle() } catch (_: Exception) {} }
}

/**
 * Returns (text, failureNote). Runs up to four heb+eng passes — greyscale
 * and adaptively binarised variants, each with PSM_AUTO and
 * PSM_SINGLE_BLOCK — and keeps the best by ocrQuality, stopping early on a
 * confident full reading so clean documents stay fast. If the winner has
 * little or no Hebrew, a heb-only pass runs too, so a Hebrew photo never
 * comes back as reversed Latin.
 */
private fun tesseractText(ctx: Context, bmp: Bitmap): Pair<String, String> {
    return try {
        ensureTessData(ctx)
        val grey = ocrBitmap(bmp)
        val binary = ocrBinaryBitmap(bmp)
        try {
            val passes = listOf(
                grey to TessBaseAPI.PageSegMode.PSM_AUTO,
                binary to TessBaseAPI.PageSegMode.PSM_SINGLE_BLOCK,
                grey to TessBaseAPI.PageSegMode.PSM_SINGLE_BLOCK,
                binary to TessBaseAPI.PageSegMode.PSM_AUTO,
            )
            var best = ""; var bestQuality = -1.0
            for ((variant, psm) in passes) {
                val (text, conf) = tesseractPass(ctx, variant, "heb+eng", psm)
                val quality = ocrQuality(text, conf)
                if (quality > bestQuality) { best = text; bestQuality = quality }
                if (conf >= 92 && text.count { it.isLetterOrDigit() } >= 20) break
            }
            if (hebrewCount(best) < 5) {
                val (hebOnly, hebConf) = try {
                    tesseractPass(ctx, grey, "heb", TessBaseAPI.PageSegMode.PSM_AUTO)
                } catch (_: OcrFailure) { "" to 0 }
                if (ocrQuality(hebOnly, hebConf) > bestQuality) best = hebOnly
            }
            best to ""
        } finally {
            if (grey !== bmp) grey.recycle()
            if (binary !== bmp) binary.recycle()
        }
    } catch (e: OcrFailure) {
        "" to "מנוע הזיהוי העברי נכשל: ${e.message}. מוצג זיהוי אנגלי בלבד, אם נמצא."
    } catch (e: Exception) {
        "" to "מנוע הזיהוי העברי נכשל (${e.javaClass.simpleName}). מוצג זיהוי אנגלי בלבד, אם נמצא."
    }
}

/**
 * Fresh OCR + barcode/QR, on the phone. Tesseract (Hebrew+English) is the
 * main engine; ML Kit Latin runs only if Tesseract found nothing, and the
 * sorter's cached text is the last fallback. A Tesseract failure is shown
 * to the user (note), never hidden. Background sorting OCR is untouched.
 */
fun extractTextAndCodes(ctx: Context, m: MediaItem, crop: androidx.compose.ui.geometry.Rect? = null): ExtractedText {
    var text = ""; var codes = emptyList<String>(); var note = ""
    try {
        var bmp = ImageDecoder.decodeBitmap(ImageDecoder.createSource(ctx.contentResolver, m.uri)) { dec, info, _ ->
            val maxSide = maxOf(info.size.width, info.size.height)
            if (maxSide > 3072) dec.setTargetSampleSize((maxSide + 3071) / 3072)
            dec.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
        if (crop != null) {
            // OCR on the marked region only — usually far better on documents
            // and screenshots than the whole picture
            val l = (crop.left * bmp.width).toInt().coerceIn(0, bmp.width - 8)
            val t = (crop.top * bmp.height).toInt().coerceIn(0, bmp.height - 8)
            val w = (crop.width * bmp.width).toInt().coerceIn(8, bmp.width - l)
            val h = (crop.height * bmp.height).toInt().coerceIn(8, bmp.height - t)
            val cropped = Bitmap.createBitmap(bmp, l, t, w, h)
            if (cropped !== bmp) { bmp.recycle(); bmp = cropped }
        }
        val (tessText, tessNote) = tesseractText(ctx, bmp)
        text = tessText; note = tessNote
        val img = InputImage.fromBitmap(bmp, 0)
        if (text.isBlank()) try {
            val rec = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
            text = Tasks.await(rec.process(img)).text.trim()
            rec.close()
        } catch (_: Exception) {}
        try {
            val scanner = BarcodeScanning.getClient()
            codes = Tasks.await(scanner.process(img))
                .mapNotNull { it.rawValue?.trim()?.takeIf { v -> v.isNotEmpty() } }.distinct()
            scanner.close()
        } catch (_: Exception) {}
        bmp.recycle()
    } catch (_: Exception) {}
    if (text.isBlank() && crop == null) {
        val cached = Repo.analysis[m.id]?.text?.trim().orEmpty()
        if (cached.isNotBlank()) return ExtractedText(cached, fromCache = true, codes, note)
    }
    return ExtractedText(text, fromCache = false, codes, note)
}

private fun copyText(ctx: Context, s: String) {
    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText("גלריה+", s))
    toast(ctx, "הועתק")
}

private fun shareText(ctx: Context, s: String) {
    try {
        ctx.startActivity(Intent.createChooser(
            Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, s), "שיתוף טקסט"))
    } catch (_: Exception) { toast(ctx, "לא ניתן לשתף") }
}

/** "טקסט ו-QR": recognised text with copy/share, codes with copy and a
 *  confirmed open for http/https links only. */
@Composable
fun TextExtractDialog(m: MediaItem, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    var result by remember { mutableStateOf<ExtractedText?>(null) }
    var openAsk by remember { mutableStateOf<String?>(null) }
    var cropping by remember { mutableStateOf(false) }
    var cropped by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(m.id) { result = withContext(Dispatchers.IO) { extractTextAndCodes(ctx, m) } }
    fun rerun(crop: androidx.compose.ui.geometry.Rect?) {
        cropping = false; cropped = crop != null; result = null
        scope.launch { result = withContext(Dispatchers.IO) { extractTextAndCodes(ctx, m, crop) } }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("🔤 טקסט וקודים מהתמונה") },
        text = {
            val r = result
            when {
                r == null -> Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(10.dp)); Text("קורא את התמונה בטלפון…")
                }
                r.text.isBlank() && r.codes.isEmpty() -> Column {
                    Text(if (r.note.isNotBlank()) r.note
                         else "לא נמצא טקסט או קוד QR/ברקוד בתמונה הזו. הזיהוי עובד על עברית ואנגלית, כולו בטלפון.")
                    Spacer(Modifier.height(6.dp))
                    Text("אפשר לסמן אזור בתמונה ולקרוא רק אותו — בדרך כלל מדויק יותר במסמכים ובצילומי מסך.", fontSize = 13.sp, color = Muted)
                    TextButton(onClick = { cropping = true }) { Text("✂️ סימון אזור לקריאה") }
                }
                else -> Column(Modifier.verticalScroll(rememberScrollState())) {
                    if (r.note.isNotBlank()) {
                        Text("⚠️ " + r.note, fontSize = 13.sp, color = MaterialTheme.colorScheme.error)
                        Spacer(Modifier.height(8.dp))
                    }
                    if (r.codes.isNotEmpty()) {
                        Text("קוד QR / ברקוד", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        r.codes.forEach { code ->
                            Column(Modifier.fillMaxWidth().padding(vertical = 4.dp).clip(RoundedCornerShape(10.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant).padding(10.dp)) {
                                Text(code, fontSize = 14.sp)
                                Row {
                                    TextButton(onClick = { copyText(ctx, code) }) { Text("📋 העתקה") }
                                    TextButton(onClick = { shareText(ctx, code) }) { Text("📤 שיתוף") }
                                    if (code.startsWith("http://", true) || code.startsWith("https://", true))
                                        TextButton(onClick = { openAsk = code }) { Text("🌐 פתיחה") }
                                }
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                    }
                    if (r.text.isNotBlank()) {
                        Text("טקסט מהתמונה" + if (r.fromCache) " (מהמיון)" else "",
                            fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        Text(r.text, fontSize = 14.sp, modifier = Modifier.padding(vertical = 6.dp))
                        Row {
                            TextButton(onClick = { copyText(ctx, r.text) }) { Text("📋 העתקת הטקסט") }
                            TextButton(onClick = { shareText(ctx, r.text) }) { Text("📤 שיתוף") }
                        }
                        TextButton(onClick = { cropping = true }) {
                            Text(if (cropped) "✂️ סימון אזור אחר" else "✂️ סימון אזור לקריאה מדויקת יותר")
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("סגירה") } },
    )
    if (cropping) CropRegionDialog(m, onDismiss = { cropping = false }) { crop -> rerun(crop) }
    openAsk?.let { url ->
        ConfirmDialog("לפתוח את הקישור?", url, "פתיחה", onDismiss = { openAsk = null }) {
            openAsk = null
            try { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
            catch (_: Exception) { toast(ctx, "לא ניתן לפתוח את הקישור") }
        }
    }
}
