package com.ilan.gallery

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import android.graphics.Rect
import android.util.LruCache
import android.util.Size
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.tensorflow.lite.Interpreter
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import kotlin.math.sqrt

data class FaceRow(val id: Long, val mediaId: Long, val l: Float, val t: Float, val r: Float, val b: Float, val person: Long)
data class Person(val id: Long, val name: String, val count: Int, val cover: FaceRow?, val hidden: Boolean) {
    val named get() = name.isNotBlank()
}

// ───────────────────────── storage ─────────────────────────

object FacesDb {
    fun create(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS faces(id INTEGER PRIMARY KEY AUTOINCREMENT, media_id INTEGER, l REAL, t REAL, r REAL, b REAL, emb BLOB, person INTEGER, manual INTEGER DEFAULT 0)")
        db.execSQL("CREATE INDEX IF NOT EXISTS faces_media ON faces(media_id)")
        db.execSQL("CREATE INDEX IF NOT EXISTS faces_person ON faces(person)")
        db.execSQL("CREATE TABLE IF NOT EXISTS persons(id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT DEFAULT '', centroid BLOB, n INTEGER DEFAULT 0, hidden INTEGER DEFAULT 0)")
        db.execSQL("CREATE TABLE IF NOT EXISTS faces_done(media_id INTEGER PRIMARY KEY)")
    }

    fun toBlob(v: FloatArray): ByteArray = ByteBuffer.allocate(v.size * 4).order(ByteOrder.LITTLE_ENDIAN).apply { v.forEach { putFloat(it) } }.array()
    fun fromBlob(b: ByteArray): FloatArray { val bb = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN); return FloatArray(b.size / 4) { bb.float } }

    fun done(db: SQLiteDatabase): Set<Long> {
        val out = HashSet<Long>()
        db.rawQuery("SELECT media_id FROM faces_done", null).use { c -> while (c.moveToNext()) out += c.getLong(0) }
        return out
    }

    fun clearAll(db: SQLiteDatabase) {
        db.delete("faces", null, null); db.delete("faces_done", null, null)
        db.delete("persons", "name = '' OR name IS NULL", null)
        db.execSQL("UPDATE persons SET n = 0")
    }
}

// ───────────────────────── recognition (on the phone) ─────────────────────────

/** MobileFaceNet: a face picture → 192 numbers; the same person gives similar numbers */
class FaceEmbedder(ctx: Context) : AutoCloseable {
    private val interp: Interpreter
    init {
        val fd = ctx.assets.openFd("mobile_face_net.tflite")
        val buf = FileInputStream(fd.fileDescriptor).channel.map(FileChannel.MapMode.READ_ONLY, fd.startOffset, fd.declaredLength)
        interp = Interpreter(buf, Interpreter.Options().setNumThreads(2))
    }

    fun embed(face: Bitmap): FloatArray {
        val img = Bitmap.createScaledBitmap(face, 112, 112, true)
        val input = ByteBuffer.allocateDirect(112 * 112 * 3 * 4).order(ByteOrder.nativeOrder())
        val px = IntArray(112 * 112)
        img.getPixels(px, 0, 112, 0, 0, 112, 112)
        for (p in px) {
            input.putFloat(((p shr 16 and 0xFF) - 127.5f) / 128f)
            input.putFloat(((p shr 8 and 0xFF) - 127.5f) / 128f)
            input.putFloat(((p and 0xFF) - 127.5f) / 128f)
        }
        if (img !== face) img.recycle()
        input.rewind()
        val out = Array(1) { FloatArray(192) }
        interp.run(input, out)
        return normalize(out[0])
    }

    override fun close() = interp.close()

    companion object {
        fun normalize(v: FloatArray): FloatArray {
            var s = 0f; for (x in v) s += x * x
            val n = sqrt(s).coerceAtLeast(1e-6f)
            return FloatArray(v.size) { v[it] / n }
        }
        fun cos(a: FloatArray, b: FloatArray): Float { var s = 0f; for (i in a.indices) s += a[i] * b[i]; return s }
    }
}

object FaceIndexer {
    private const val VERSION = 2       // 2 = faces aligned by the eyes + matching against several photos of each person
    private const val TOP1 = 0.70f      // the closest photo of the person must be at least this alike
    private const val TOPK = 0.62f      // …and the 3 closest, on average

    /** ArcFace template: where the eyes sit in a 112×112 face picture */
    private val EYE_L = floatArrayOf(38.29f, 51.70f)
    private val EYE_R = floatArrayOf(73.53f, 51.50f)

    /** Rotates and scales the face so the eyes sit at fixed points — the model is far more accurate this way */
    private fun aligned(src: Bitmap, le: android.graphics.PointF, re: android.graphics.PointF): Bitmap {
        val (a, b) = if (le.x <= re.x) le to re else re to le
        val m = android.graphics.Matrix()
        m.setPolyToPoly(floatArrayOf(a.x, a.y, b.x, b.y), 0, floatArrayOf(EYE_L[0], EYE_L[1], EYE_R[0], EYE_R[1]), 0, 2)
        val out = Bitmap.createBitmap(112, 112, Bitmap.Config.ARGB_8888)
        android.graphics.Canvas(out).drawBitmap(src, m, android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG))
        return out
    }

    /** Faces found with the old method are grouped again; names the user gave are moved to the new groups */
    private fun upgrade(ctx: Context, db: SQLiteDatabase) {
        val sp = ctx.getSharedPreferences("faces", Context.MODE_PRIVATE)
        if (sp.getInt("v", 1) >= VERSION) return
        db.execSQL("CREATE TABLE IF NOT EXISTS old_names(media_id INTEGER, cx REAL, cy REAL, name TEXT)")
        db.execSQL("INSERT INTO old_names SELECT f.media_id, (f.l+f.r)/2, (f.t+f.b)/2, p.name FROM faces f JOIN persons p ON p.id = f.person WHERE p.name <> '' AND p.name IS NOT NULL")
        db.delete("faces", null, null); db.delete("faces_done", null, null); db.delete("persons", null, null)
        sp.edit().putInt("v", VERSION).commit()
    }

    /** Gives a new group the name its faces had before the upgrade (most of them must agree) */
    private fun restoreNames(db: SQLiteDatabase) {
        val old = ArrayList<Triple<Long, Pair<Float, Float>, String>>()
        try {
            db.rawQuery("SELECT media_id, cx, cy, name FROM old_names", null).use { c -> while (c.moveToNext()) old += Triple(c.getLong(0), c.getFloat(1) to c.getFloat(2), c.getString(3)) }
        } catch (_: Exception) { return }
        if (old.isEmpty()) return
        val byMedia = old.groupBy { it.first }
        val votes = HashMap<Long, HashMap<String, Int>>()
        db.rawQuery("SELECT f.media_id, (f.l+f.r)/2, (f.t+f.b)/2, f.person FROM faces f JOIN persons p ON p.id = f.person WHERE p.name = '' OR p.name IS NULL", null).use { c ->
            while (c.moveToNext()) {
                val cands = byMedia[c.getLong(0)] ?: continue
                val cx = c.getFloat(1); val cy = c.getFloat(2)
                val hit = cands.firstOrNull { kotlin.math.abs(it.second.first - cx) < 0.06f && kotlin.math.abs(it.second.second - cy) < 0.06f } ?: continue
                votes.getOrPut(c.getLong(3)) { HashMap() }.merge(hit.third, 1, Int::plus)
            }
        }
        val taken = HashSet<String>()
        for ((pid, v) in votes.entries.sortedByDescending { e -> e.value.values.sum() }) {
            val (name, n) = v.maxByOrNull { it.value } ?: continue
            if (n >= 2 && n * 2 > v.values.sum() && name !in taken) {
                db.update("persons", ContentValues().apply { put("name", name) }, "id=?", arrayOf(pid.toString())); taken += name
                db.delete("old_names", "name=?", arrayOf(name))
            }
        }
    }

    /** Finds faces in photos with people, and groups them by person. Runs inside the background worker. */
    fun run(ctx: Context, stopped: () -> Boolean) {
        val db = Db.get(ctx).writableDatabase
        upgrade(ctx, db)
        val guard = ctx.getSharedPreferences("guard", Context.MODE_PRIVATE)
        guard.getLong("face", 0L).takeIf { it != 0L }?.let { bad ->
            db.insertWithOnConflict("faces_done", null, ContentValues().apply { put("media_id", bad) }, SQLiteDatabase.CONFLICT_IGNORE)
            guard.edit().remove("face").commit()
        }
        val done = FacesDb.done(db)
        val analysis = Db.get(ctx).allAnalysis()
        val todo = queryMedia(ctx).filter { !it.isVideo && !it.isScreenshot && it.id !in done && (analysis[it.id]?.let { a -> a.faces > 0 && a.bigFace >= 0.03f } == true) }
        if (todo.isEmpty()) return
        // several example faces of every person (not one blurred average)
        val members = HashMap<Long, ArrayList<FloatArray>>()
        db.rawQuery("SELECT person, emb FROM faces WHERE person > 0 ORDER BY manual DESC, id DESC", null).use { c ->
            while (c.moveToNext()) { val l = members.getOrPut(c.getLong(0)) { ArrayList() }; if (l.size < 40) l += FacesDb.fromBlob(c.getBlob(1)) }
        }
        val hidden = HashSet<Long>()
        db.rawQuery("SELECT id FROM persons WHERE hidden = 1", null).use { c -> while (c.moveToNext()) hidden += c.getLong(0) }
        val det = FaceDetection.getClient(FaceDetectorOptions.Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_ACCURATE)
            .setLandmarkMode(FaceDetectorOptions.LANDMARK_MODE_ALL)
            .setMinFaceSize(0.06f).build())
        val emb = FaceEmbedder(ctx)
        try {
            for (m in todo) {
                if (stopped()) break
                guard.edit().putLong("face", m.id).commit()
                try {
                    val bmp = ctx.contentResolver.loadThumbnail(m.uri, Size(1280, 1280), null)
                    val faces = Tasks.await(det.process(InputImage.fromBitmap(bmp, 0)), 25, java.util.concurrent.TimeUnit.SECONDS)
                    val w = bmp.width.toFloat(); val h = bmp.height.toFloat()
                    val usedHere = HashSet<Long>()     // one person can't appear twice in the same photo
                    for (f in faces) {
                        val box = f.boundingBox
                        if (box.width() < 64) continue                                   // too small to tell people apart
                        if (kotlin.math.abs(f.headEulerAngleY) > 32f) continue           // face turned too far to the side
                        val le = f.getLandmark(com.google.mlkit.vision.face.FaceLandmark.LEFT_EYE)?.position ?: continue
                        val re = f.getLandmark(com.google.mlkit.vision.face.FaceLandmark.RIGHT_EYE)?.position ?: continue
                        val face = aligned(bmp, le, re)
                        val v = emb.embed(face); face.recycle()
                        // closest person by their own example photos
                        var best = -1L; var bestScore = 0f
                        for ((pid, ex) in members) {
                            if (pid in usedHere) continue
                            val sims = ex.map { FaceEmbedder.cos(v, it) }.sortedDescending()
                            val top1 = sims[0]
                            if (top1 < TOP1) continue
                            val k = sims.take(3)
                            val avg = k.sum() / k.size
                            if (ex.size >= 3 && avg < TOPK) continue
                            val score = top1 + avg
                            if (score > bestScore) { bestScore = score; best = pid }
                        }
                        val person = if (best >= 0) best else {
                            db.insert("persons", null, ContentValues().apply { put("name", ""); put("n", 0) })
                        }
                        usedHere += person
                        val ex = members.getOrPut(person) { ArrayList() }
                        if (ex.size < 40) ex += v
                        val pad = (box.width() * 0.12f).toInt()
                        val r = Rect((box.left - pad).coerceAtLeast(0), (box.top - pad).coerceAtLeast(0),
                            (box.right + pad).coerceAtMost(bmp.width), (box.bottom + pad).coerceAtMost(bmp.height))
                        db.insert("faces", null, ContentValues().apply {
                            put("media_id", m.id); put("l", r.left / w); put("t", r.top / h); put("r", r.right / w); put("b", r.bottom / h)
                            put("emb", FacesDb.toBlob(v)); put("person", person)
                        })
                    }
                    bmp.recycle()
                } catch (_: Throwable) {}
                guard.edit().remove("face").apply()
                db.insertWithOnConflict("faces_done", null, ContentValues().apply { put("media_id", m.id) }, SQLiteDatabase.CONFLICT_IGNORE)
            }
        } finally { det.close(); emb.close() }
        restoreNames(db)
    }
}

// ───────────────────────── people in memory ─────────────────────────

object People {
    var persons by mutableStateOf<List<Person>>(emptyList()); private set
    var mediaOf by mutableStateOf<Map<Long, Set<Long>>>(emptyMap()); private set      // person → photos
    var personsIn by mutableStateOf<Map<Long, Set<Long>>>(emptyMap()); private set    // photo → named people
    var progress by mutableStateOf(0 to 0); private set

    suspend fun reload(ctx: Context) = withContext(Dispatchers.IO) {
        val db = Db.get(ctx).readableDatabase
        val faces = ArrayList<FaceRow>()
        db.rawQuery("SELECT id, media_id, l, t, r, b, person FROM faces WHERE person > 0", null).use { c ->
            while (c.moveToNext()) faces += FaceRow(c.getLong(0), c.getLong(1), c.getFloat(2), c.getFloat(3), c.getFloat(4), c.getFloat(5), c.getLong(6))
        }
        val byPerson = faces.groupBy { it.person }
        val list = ArrayList<Person>()
        db.rawQuery("SELECT id, name, hidden FROM persons", null).use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(0)
                val fs = byPerson[id] ?: continue
                val cover = fs.maxByOrNull { (it.r - it.l) * (it.b - it.t) }
                list += Person(id, c.getString(1) ?: "", fs.map { it.mediaId }.distinct().size, cover, c.getInt(2) == 1)
            }
        }
        val named = list.filter { it.named }.map { it.id }.toSet()
        val pm = byPerson.mapValues { (_, fs) -> fs.map { it.mediaId }.toSet() }
        val ip = HashMap<Long, MutableSet<Long>>()
        for (f in faces) if (f.person in named) ip.getOrPut(f.mediaId) { HashSet() } += f.person
        val done = FacesDb.done(db).size
        withContext(Dispatchers.Main) {
            persons = list.sortedWith(compareByDescending<Person> { it.named }.thenByDescending { it.count })
            mediaOf = pm; personsIn = ip; progress = done to progress.second
        }
    }

    fun visibleUnnamed() = persons.filter { !it.named && !it.hidden && it.count >= 3 }
    fun named() = persons.filter { it.named }
    fun byName(q: String): List<Person> = named().filter { it.name.contains(q, true) || q.contains(it.name, true) }

    fun rename(ctx: Context, id: Long, name: String) {
        Db.get(ctx).writableDatabase.update("persons", ContentValues().apply { put("name", name); put("hidden", 0) }, "id=?", arrayOf(id.toString()))
    }
    fun hide(ctx: Context, id: Long, hidden: Boolean) {
        Db.get(ctx).writableDatabase.update("persons", ContentValues().apply { put("hidden", if (hidden) 1 else 0) }, "id=?", arrayOf(id.toString()))
    }
    /** Moves every face of [from] to [into] */
    fun merge(ctx: Context, from: Long, into: Long) {
        val db = Db.get(ctx).writableDatabase
        db.execSQL("UPDATE faces SET person = ? WHERE person = ?", arrayOf<Any>(into, from))
        db.delete("persons", "id=?", arrayOf(from.toString()))
    }
    /** "Not this person" on some photos */
    fun detach(ctx: Context, person: Long, media: Collection<Long>) {
        val db = Db.get(ctx).writableDatabase
        for (m in media) db.execSQL("UPDATE faces SET person = -1, manual = 1 WHERE person = ? AND media_id = ?", arrayOf<Any>(person, m))
    }
}

// ───────────────────────── UI ─────────────────────────

private val faceCache = LruCache<Long, ImageBitmap>(200)

/** Round picture of one face, cut from its photo */
@Composable
fun FaceThumb(face: FaceRow?, size: Dp) {
    val ctx = LocalContext.current
    val img by produceState<ImageBitmap?>(face?.id?.let { faceCache.get(it) }, face?.id) {
        val f = face ?: return@produceState
        if (value != null) return@produceState
        value = withContext(Dispatchers.IO) {
            try {
                val m = Repo.byId[f.mediaId] ?: return@withContext null
                val bmp = ctx.contentResolver.loadThumbnail(m.uri, Size(1024, 1024), null)
                val l = (f.l * bmp.width).toInt().coerceIn(0, bmp.width - 1); val t = (f.t * bmp.height).toInt().coerceIn(0, bmp.height - 1)
                val r = (f.r * bmp.width).toInt().coerceIn(l + 1, bmp.width); val b = (f.b * bmp.height).toInt().coerceIn(t + 1, bmp.height)
                val crop = Bitmap.createScaledBitmap(Bitmap.createBitmap(bmp, l, t, r - l, b - t), 192, 192, true)
                bmp.recycle()
                crop.asImageBitmap().also { faceCache.put(f.id, it) }
            } catch (_: Exception) { null }
        }
    }
    Box(Modifier.size(size).clip(CircleShape).background(Placeholder), contentAlignment = Alignment.Center) {
        img?.let { Image(it, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) } ?: Text("🙂", fontSize = (size.value * 0.45f).sp)
    }
}

@Composable
private fun PersonBubble(p: Person, size: Dp, onClick: () -> Unit) {
    Column(Modifier.width(size + 16.dp).clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick).padding(4.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        FaceThumb(p.cover, size)
        Text(if (p.named) p.name else "+ שם", fontWeight = if (p.named) FontWeight.SemiBold else FontWeight.Normal,
            color = if (p.named) MaterialTheme.colorScheme.onBackground else MaterialTheme.colorScheme.primary,
            fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
        Text("${fmtNum(p.count)}", fontSize = 11.sp, color = Muted)
    }
}

/** Row of close people for the albums tab */
@Composable
fun PeopleRow(act: MainActivity) {
    val named = People.named()
    val unnamed = People.visibleUnnamed()
    if (named.isEmpty() && unnamed.isEmpty()) return
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("אנשים", fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            TextButton(onClick = { act.go(Screen.People) }) { Text(if (named.isEmpty()) "מי זה? ›" else "הכל ›") }
        }
        LazyRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            items((named + unnamed.take(if (named.isEmpty()) 8 else 3)), key = { it.id }) { p -> PersonBubble(p, 64.dp) { act.go(Screen.PersonView(p.id)) } }
        }
    }
}

@Composable
fun PeopleScreen(act: MainActivity) {
    val ctx = LocalContext.current
    val (done0, total0) = Repo.analysisProgress()
    LaunchedEffect(Unit) {
        People.reload(ctx)
        // keep refreshing while photos are still being sorted, so new faces show up
        if (done0 < total0) while (true) { kotlinx.coroutines.delay(5000); Repo.reloadAnalysis(ctx); People.reload(ctx); val (d, t) = Repo.analysisProgress(); if (d >= t) break }
    }
    val named = People.named()
    val unnamed = People.visibleUnnamed()
    val (done, total) = remember(Repo.media, Repo.analysis) { Repo.analysisProgress() }
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).statusBarsPadding().navigationBarsPadding()) {
        TopBar("אנשים", "${named.size} קרובים · הזיהוי נעשה בטלפון בלבד", onBack = { act.back() })
        LazyVerticalGrid(GridCells.Adaptive(96.dp), contentPadding = PaddingValues(12.dp), modifier = Modifier.fillMaxSize()) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Text(if (named.isEmpty()) "עוד לא סימנת אף אחד. לחץ על פנים למטה ותן שם — מאז האדם הזה ייחשב 'קרוב', ותמונות שלו יופיעו בקטגוריה 'קרובים' בגלריה."
                    else "אנשים קרובים", fontWeight = if (named.isEmpty()) FontWeight.Normal else FontWeight.Bold,
                    color = if (named.isEmpty()) Muted else MaterialTheme.colorScheme.onBackground, fontSize = if (named.isEmpty()) 13.sp else 17.sp,
                    modifier = Modifier.padding(bottom = 8.dp))
            }
            items(named, key = { "n${it.id}" }) { p -> PersonBubble(p, 76.dp) { act.go(Screen.PersonView(p.id)) } }
            item(span = { GridItemSpan(maxLineSpan) }) {
                Column(Modifier.padding(top = 18.dp, bottom = 8.dp)) {
                    Text("מי זה?", fontWeight = FontWeight.Bold, fontSize = 17.sp)
                    Text("פנים שמופיעות לפחות 3 פעמים. אפשר לתת שם, לאחד עם אדם אחר, או להסתיר (זרים).", fontSize = 12.sp, color = Muted)
                    if (done < total) Text("עדיין סורק תמונות ברקע — יופיעו עוד אנשים.", fontSize = 12.sp, color = Muted)
                }
            }
            if (unnamed.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
                Text("אין כרגע פנים לא מזוהות", color = Muted, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(24.dp))
            }
            items(unnamed, key = { "u${it.id}" }) { p -> PersonBubble(p, 76.dp) { act.go(Screen.PersonView(p.id)) } }
        }
    }
}

@Composable
fun PersonScreen(act: MainActivity, s: Screen.PersonView) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val p = People.persons.find { it.id == s.id }
    if (p == null) { LaunchedEffect(Unit) { People.reload(ctx); if (People.persons.none { it.id == s.id }) act.back() }; return }
    val items = remember(p, People.mediaOf, Repo.media) { (People.mediaOf[p.id] ?: emptySet()).mapNotNull { Repo.byId[it] }.sortedByDescending { it.date } }
    var selected by remember { mutableStateOf(setOf<Long>()) }
    var naming by remember { mutableStateOf(false) }
    var merging by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    BackHandler(selected.isNotEmpty()) { selected = emptySet() }
    fun refresh() = scope.launch { People.reload(ctx) }
    LaunchedEffect(Unit) { if (!p.named) naming = false }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).statusBarsPadding().navigationBarsPadding()) {
        if (selected.isEmpty()) {
            TopBar(if (p.named) p.name else "מי זה?", "${fmtNum(items.size)} תמונות", onBack = { act.back() }) {
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "עוד") }
                    DropdownMenu(menu, { menu = false }) {
                        DropdownMenuItem({ Text(if (p.named) "✏️ שינוי שם" else "✏️ מתן שם") }, { menu = false; naming = true })
                        DropdownMenuItem({ Text("🔗 איחוד עם אדם אחר") }, { menu = false; merging = true })
                        if (p.named) DropdownMenuItem({ Text("הסרת השם (לא קרוב)") }, { menu = false; People.rename(ctx, p.id, ""); refresh() })
                        else DropdownMenuItem({ Text("🙈 הסתרה — זה זר") }, { menu = false; People.hide(ctx, p.id, true); refresh(); act.back() })
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                FaceThumb(p.cover, 64.dp)
                Spacer(Modifier.width(12.dp))
                if (!p.named) TextButton(onClick = { naming = true }) { Text("＋ הוספת שם — מי זה?") }
                else Text("קרוב · מופיע בקטגוריה 'קרובים' ובחיפוש לפי שם", fontSize = 12.sp, color = Muted)
            }
        } else {
            val sel = items.filter { it.id in selected }
            SelectionBar(selected.size, sizeOf(ctx, sel), onClear = { selected = emptySet() }, onAll = { selected = items.map { it.id }.toSet() }) {
                PhotoActions(act, sel, { selected = emptySet() }) {
                    BarAction("🚫", "לא ${if (p.named) p.name else "הוא"}") { People.detach(ctx, p.id, selected); selected = emptySet(); refresh() }
                }
            }
        }
        MediaGrid(items, s.grid, selected, { selected = it }, { i -> act.go(Screen.Viewer(items.map { it.id }, i)) })
    }
    if (naming) {
        val suggestions = People.named().filter { it.id != p.id }
        NameDialog(if (p.named) "שינוי שם" else "מי זה?", p.name, onDismiss = { naming = false }) { n ->
            naming = false
            val same = suggestions.find { it.name.trim() == n.trim() }
            if (same != null) { People.merge(ctx, p.id, same.id); toast(ctx, "אוחד עם ${same.name}"); refresh(); act.back() }
            else { People.rename(ctx, p.id, n.trim()); refresh() }
        }
    }
    if (merging) {
        val others = People.persons.filter { it.id != p.id && !it.hidden && (it.named || it.count >= 2) }
        AlertDialog(
            onDismissRequest = { merging = false },
            title = { Text("איחוד עם…") },
            text = {
                LazyColumn(Modifier.height(380.dp)) {
                    items(others, key = { it.id }) { o ->
                        Row(Modifier.fillMaxWidth().clickable {
                            merging = false
                            People.merge(ctx, p.id, o.id); refresh(); act.back(); toast(ctx, "אוחד")
                        }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            FaceThumb(o.cover, 44.dp); Spacer(Modifier.width(12.dp))
                            Column { Text(if (o.named) o.name else "ללא שם"); Text("${o.count} תמונות", fontSize = 12.sp, color = Muted) }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { merging = false }) { Text("ביטול") } },
        )
    }
}
