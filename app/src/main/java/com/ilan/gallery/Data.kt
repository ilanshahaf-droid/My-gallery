package com.ilan.gallery

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.net.Uri
import android.provider.BaseColumns
import android.provider.MediaStore
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** One photo or video on the phone (straight from MediaStore — files are never moved) */
data class MediaItem(
    val id: Long,
    val isVideo: Boolean,
    val uri: Uri,
    val name: String,
    val mime: String,
    val date: Long,
    val path: String,
    val bucket: String,
    val size: Long,
    val width: Int,
    val height: Int,
    val duration: Long,
    val data: String,
    val pending: Boolean = false,
) {
    /** Row exists but the file is missing/empty or still being written —
     *  shown clearly as unreadable, never silently dropped or deleted. */
    val unreadable get() = pending || size <= 0L
    val isScreenshot get() = path.contains("Screenshot", true) || bucket.contains("Screenshot", true) ||
        path.contains("Screen record", true) || bucket.contains("צילומי מסך")
    val isWhatsApp get() = path.contains("WhatsApp", true)
    val isCamera get() = path.startsWith("DCIM/Camera", true)
    val isDownload get() = path.startsWith("Download", true)
}

/** What the on-device analysis found in a photo */
const val ANALYSIS_VERSION = 2

data class Analysis(
    val faces: Int, val bigFace: Float, val textLines: Int, val textArea: Float,
    val labels: String = "",      // on-device image labels (English, comma separated)
    val text: String = "",        // recognised (Latin) text, lower case
    val hash: Long = 0L,          // 64-bit difference hash, for finding duplicates
    val lat: Double = 0.0, val lng: Double = 0.0,
    val v: Int = 1,
) {
    val hasGps get() = lat != 0.0 || lng != 0.0
    /** Sensitivity from the settings: 0 low, 1 normal, 2 high */
    val isDocument get() = when (Prefs.docSense) {
        0 -> textLines >= 10 || textArea > 0.25f
        2 -> textLines >= 4 || textArea > 0.10f
        else -> textLines >= 6 || textArea > 0.15f
    }
    val hasPeople get() = faces > 0 && bigFace >= 0.06f
}

data class Folder(val key: String, val title: String, val items: List<MediaItem>)

data class Album(val id: Long, val name: String, val itemIds: List<Long>)

/** Extra gallery filters: type 0 all / 1 photos / 2 videos; period 0 all, 1 week, 2 month, 3 three months, 4 year, or a calendar year */
data class GFilter(val type: Int = 0, val period: Int = 0, val folder: String? = null) {
    val active get() = type != 0 || period != 0 || folder != null
    fun fromMs(): Long? {
        val day = 86_400_000L
        val now = System.currentTimeMillis()
        return when (period) { 1 -> now - 7 * day; 2 -> now - 30 * day; 3 -> now - 91 * day; 4 -> now - 365 * day; else -> null }
    }
    fun yearRange(): LongRange? {
        if (period < 1000) return null
        val c = java.util.Calendar.getInstance(); c.clear(); c.set(period, 0, 1)
        val a = c.timeInMillis; c.set(period + 1, 0, 1)
        return a until c.timeInMillis
    }
}

enum class Cat(val title: String) {
    ALL("הכל"), CLOSE("קרובים"), CAMERA("מצלמה"), PEOPLE("אנשים"), DOCS("מסמכים וטפסים"),
    SCREENSHOTS("צילומי מסך"), WHATSAPP("וואטסאפ"), VIDEOS("סרטונים"), DOWNLOADS("הורדות")
}

fun queryMedia(ctx: Context): List<MediaItem> {
    val uri = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL)
    val proj = arrayOf(
        BaseColumns._ID, MediaStore.Files.FileColumns.MEDIA_TYPE, MediaStore.MediaColumns.DISPLAY_NAME,
        MediaStore.MediaColumns.MIME_TYPE, MediaStore.MediaColumns.DATE_TAKEN, MediaStore.MediaColumns.DATE_MODIFIED,
        MediaStore.MediaColumns.RELATIVE_PATH, MediaStore.MediaColumns.BUCKET_DISPLAY_NAME, MediaStore.MediaColumns.SIZE,
        MediaStore.MediaColumns.WIDTH, MediaStore.MediaColumns.HEIGHT, MediaStore.MediaColumns.DURATION,
        MediaStore.MediaColumns.DATA, MediaStore.MediaColumns.IS_PENDING,
    )
    val img = MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE
    val vid = MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO
    val sel = "${MediaStore.Files.FileColumns.MEDIA_TYPE}=? OR ${MediaStore.Files.FileColumns.MEDIA_TYPE}=?"
    val out = ArrayList<MediaItem>()
    ctx.contentResolver.query(uri, proj, sel, arrayOf(img.toString(), vid.toString()), null)?.use { cur ->
        while (cur.moveToNext()) {
            val id = cur.getLong(0)
            val isVideo = cur.getInt(1) == vid
            val base = if (isVideo) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            val taken = if (cur.isNull(4)) 0L else cur.getLong(4)
            val modified = cur.getLong(5) * 1000L
            out += MediaItem(
                id = id, isVideo = isVideo, uri = ContentUris.withAppendedId(base, id),
                name = cur.getString(2) ?: "", mime = cur.getString(3) ?: "",
                date = if (taken > 0) taken else modified,
                path = cur.getString(6) ?: "", bucket = cur.getString(7) ?: "",
                size = cur.getLong(8), width = cur.getInt(9), height = cur.getInt(10),
                duration = if (cur.isNull(11)) 0L else cur.getLong(11), data = cur.getString(12) ?: "",
                pending = !cur.isNull(13) && cur.getInt(13) != 0,
            )
        }
    }
    out.sortByDescending { it.date }
    return out
}

/** Everything the screens show; refreshed from MediaStore + the local database */
object Repo {
    var media by mutableStateOf<List<MediaItem>>(emptyList()); private set
    var byId by mutableStateOf<Map<Long, MediaItem>>(emptyMap()); private set
    var analysis by mutableStateOf<Map<Long, Analysis>>(emptyMap()); private set
    var albums by mutableStateOf<List<Album>>(emptyList()); private set
    var loaded by mutableStateOf(false); private set

    suspend fun reload(ctx: Context) {
        val m = withContext(Dispatchers.IO) { queryMedia(ctx) }
        val a = withContext(Dispatchers.IO) { Db.get(ctx).allAnalysis() }
        val al = withContext(Dispatchers.IO) { Db.get(ctx).albums() }
        withContext(Dispatchers.Main) {
            media = m; byId = m.associateBy { it.id }; analysis = a; albums = al; loaded = true
        }
    }

    suspend fun reloadAnalysis(ctx: Context) {
        val a = withContext(Dispatchers.IO) { Db.get(ctx).allAnalysis() }
        withContext(Dispatchers.Main) { analysis = a }
    }

    suspend fun reloadAlbums(ctx: Context) {
        val al = withContext(Dispatchers.IO) { Db.get(ctx).albums() }
        withContext(Dispatchers.Main) { albums = al }
        GPhotosWorker.schedule(ctx)
    }

    fun matches(m: MediaItem, c: Cat): Boolean = when (c) {
        Cat.ALL -> true
        Cat.CLOSE -> People.personsIn.containsKey(m.id)
        Cat.CAMERA -> m.isCamera
        Cat.PEOPLE -> !m.isVideo && !m.isScreenshot && analysis[m.id]?.let { it.hasPeople && !it.isDocument } == true
        Cat.DOCS -> !m.isVideo && !m.isScreenshot && analysis[m.id]?.isDocument == true
        Cat.SCREENSHOTS -> m.isScreenshot
        Cat.WHATSAPP -> m.isWhatsApp
        Cat.VIDEOS -> m.isVideo
        Cat.DOWNLOADS -> m.isDownload
    }

    fun filter(c: Cat, f: GFilter = GFilter(), newest: Boolean = true): List<MediaItem> {
        var list = if (c == Cat.ALL) media else media.filter { matches(it, c) }
        if (f.active) {
            val from = f.fromMs()
            val yr = f.yearRange()
            list = list.filter { m ->
                (f.type == 0 || (f.type == 1 && !m.isVideo) || (f.type == 2 && m.isVideo)) &&
                    (from == null || m.date >= from) &&
                    (yr == null || m.date in yr) &&
                    (f.folder == null || bucketKey(m) == f.folder)
            }
        }
        return if (newest) list else list.asReversed()
    }

    fun years(): List<Int> = media.map { java.util.Calendar.getInstance().apply { timeInMillis = it.date }.get(java.util.Calendar.YEAR) }
        .distinct().sortedDescending()

    /** Photos still waiting for on-device analysis */
    fun analysisProgress(): Pair<Int, Int> {
        var total = 0; var done = 0
        for (m in media) if (!m.isVideo) { total++; if ((analysis[m.id]?.v ?: 0) >= ANALYSIS_VERSION) done++ }
        return done to total
    }

    /** Device folder of a photo; with "merge albums" on, folders with the same name count as one */
    fun bucketKey(m: MediaItem): String =
        if (Prefs.aMerge) m.bucket.ifBlank { "אחר" } else (java.io.File(m.data).parent ?: m.bucket.ifBlank { "אחר" })

    fun buckets(): List<Folder> {
        val primary = android.os.Environment.getExternalStorageDirectory().absolutePath
        return media.groupBy { bucketKey(it) }.map { (k, list) ->
            val first = list.first()
            val onSd = !first.data.startsWith(primary)
            Folder(k, first.bucket.ifBlank { "אחר" } + if (!Prefs.aMerge && onSd) " · SD" else "", list)
        }.sortedByDescending { it.items.size }
    }
}

/** Local database: analysis results + virtual albums (photos stay where they are) */
class Db private constructor(ctx: Context) : SQLiteOpenHelper(ctx, "gallery.db", null, 3) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE analysis(id INTEGER PRIMARY KEY, faces INTEGER, big_face REAL, text_lines INTEGER, text_area REAL, " +
            "labels TEXT, txt TEXT, hash INTEGER, lat REAL, lng REAL, v INTEGER)")
        db.execSQL("CREATE TABLE albums(id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL, created INTEGER)")
        db.execSQL("CREATE TABLE album_items(album_id INTEGER, media_id INTEGER, added INTEGER, PRIMARY KEY(album_id, media_id))")
        FacesDb.create(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            for (col in listOf("labels TEXT", "txt TEXT", "hash INTEGER", "lat REAL", "lng REAL", "v INTEGER"))
                db.execSQL("ALTER TABLE analysis ADD COLUMN $col")
        }
        if (oldVersion < 3) FacesDb.create(db)
    }

    fun allAnalysis(): Map<Long, Analysis> {
        val out = HashMap<Long, Analysis>()
        readableDatabase.rawQuery("SELECT id, faces, big_face, text_lines, text_area, labels, txt, hash, lat, lng, v FROM analysis", null).use { c ->
            while (c.moveToNext()) out[c.getLong(0)] = Analysis(
                c.getInt(1), c.getFloat(2), c.getInt(3), c.getFloat(4),
                c.getString(5) ?: "", c.getString(6) ?: "", if (c.isNull(7)) 0L else c.getLong(7),
                if (c.isNull(8)) 0.0 else c.getDouble(8), if (c.isNull(9)) 0.0 else c.getDouble(9),
                if (c.isNull(10)) 1 else c.getInt(10))
        }
        return out
    }

    fun analyzedIds(): Set<Long> {
        val out = HashSet<Long>()
        readableDatabase.rawQuery("SELECT id FROM analysis WHERE v >= $ANALYSIS_VERSION", null).use { c -> while (c.moveToNext()) out += c.getLong(0) }
        return out
    }

    fun clearAnalysis() { writableDatabase.delete("analysis", null, null) }

    fun putAnalysis(id: Long, a: Analysis) {
        val v = ContentValues().apply {
            put("id", id); put("faces", a.faces); put("big_face", a.bigFace); put("text_lines", a.textLines); put("text_area", a.textArea)
            put("labels", a.labels); put("txt", a.text); put("hash", a.hash); put("lat", a.lat); put("lng", a.lng); put("v", a.v)
        }
        writableDatabase.insertWithOnConflict("analysis", null, v, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun albums(): List<Album> {
        val items = HashMap<Long, MutableList<Long>>()
        readableDatabase.rawQuery("SELECT album_id, media_id FROM album_items ORDER BY added DESC", null).use { c ->
            while (c.moveToNext()) items.getOrPut(c.getLong(0)) { ArrayList() } += c.getLong(1)
        }
        val out = ArrayList<Album>()
        readableDatabase.rawQuery("SELECT id, name FROM albums ORDER BY created DESC", null).use { c ->
            while (c.moveToNext()) out += Album(c.getLong(0), c.getString(1), items[c.getLong(0)] ?: emptyList())
        }
        return out
    }

    fun createAlbum(name: String): Long =
        writableDatabase.insert("albums", null, ContentValues().apply { put("name", name); put("created", System.currentTimeMillis()) })

    fun renameAlbum(id: Long, name: String) {
        writableDatabase.update("albums", ContentValues().apply { put("name", name) }, "id=?", arrayOf(id.toString()))
    }

    fun deleteAlbum(id: Long) {
        writableDatabase.delete("album_items", "album_id=?", arrayOf(id.toString()))
        writableDatabase.delete("albums", "id=?", arrayOf(id.toString()))
    }

    fun addToAlbum(albumId: Long, ids: Collection<Long>) {
        val db = writableDatabase
        val now = System.currentTimeMillis()
        db.beginTransaction()
        try {
            for (m in ids) db.insertWithOnConflict("album_items", null,
                ContentValues().apply { put("album_id", albumId); put("media_id", m); put("added", now) },
                SQLiteDatabase.CONFLICT_IGNORE)
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    fun removeFromAlbum(albumId: Long, ids: Collection<Long>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            for (m in ids) db.delete("album_items", "album_id=? AND media_id=?", arrayOf(albumId.toString(), m.toString()))
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    companion object {
        @Volatile private var inst: Db? = null
        fun get(ctx: Context): Db = inst ?: synchronized(this) { inst ?: Db(ctx.applicationContext).also { inst = it } }
    }
}
