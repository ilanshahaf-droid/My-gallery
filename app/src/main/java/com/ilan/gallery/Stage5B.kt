package com.ilan.gallery

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed as gridItemsIndexed
import androidx.compose.foundation.lazy.items as listItems
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationCompat
import androidx.media3.exoplayer.ExoPlayer
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.concurrent.TimeUnit
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

// ───────────────────────── "ביום הזה" / local memories ─────────────────────────

/** One group of memories: a title ("לפני שנה") and its items, newest first. */
data class MemoryGroup(val title: String, val dateLabel: String, val items: List<MediaItem>)

/**
 * Photos/videos taken on today's month+day in earlier years, grouped by
 * "לפני שנה / שנתיים / …". If there are no earlier years (a young gallery),
 * fall back to the same day a month ago and a week ago. Everything is
 * computed on the phone from MediaStore dates — nothing leaves the device.
 */
fun onThisDayGroups(media: List<MediaItem>, now: Long = System.currentTimeMillis()): List<MemoryGroup> {
    val cal = Calendar.getInstance()
    cal.timeInMillis = now
    val month = cal.get(Calendar.MONTH)
    val day = cal.get(Calendar.DAY_OF_MONTH)
    val year = cal.get(Calendar.YEAR)
    val fmt = SimpleDateFormat("d בMMMM yyyy", he)

    fun sameDay(ms: Long): Boolean {
        cal.timeInMillis = ms
        return cal.get(Calendar.MONTH) == month && cal.get(Calendar.DAY_OF_MONTH) == day
    }
    fun yearOf(ms: Long): Int { cal.timeInMillis = ms; return cal.get(Calendar.YEAR) }

    val byYear = media.filter { it.date > 0 && sameDay(it.date) && yearOf(it.date) < year }
        .groupBy { yearOf(it.date) }
    if (byYear.isNotEmpty()) {
        return byYear.keys.sortedDescending().map { y ->
            val items = byYear.getValue(y).sortedByDescending { it.date }
            val n = year - y
            val title = when (n) { 1 -> "לפני שנה"; 2 -> "לפני שנתיים"; else -> "לפני $n שנים" }
            MemoryGroup(title, fmt.format(Date(items.first().date)), items)
        }
    }
    // no earlier years yet — a month ago / a week ago, same calendar day
    val out = ArrayList<MemoryGroup>()
    for ((title, monthsAgo, daysAgo) in listOf(Triple("לפני חודש", 1, 0), Triple("לפני שבוע", 0, 7))) {
        val c = Calendar.getInstance(); c.timeInMillis = now
        if (monthsAgo > 0) c.add(Calendar.MONTH, -monthsAgo) else c.add(Calendar.DAY_OF_YEAR, -daysAgo)
        c.set(Calendar.HOUR_OF_DAY, 0); c.set(Calendar.MINUTE, 0); c.set(Calendar.SECOND, 0); c.set(Calendar.MILLISECOND, 0)
        val from = c.timeInMillis
        c.add(Calendar.DAY_OF_YEAR, 1)
        val items = media.filter { it.date in from until c.timeInMillis }.sortedByDescending { it.date }
        if (items.isNotEmpty()) out += MemoryGroup(title, fmt.format(Date(items.first().date)), items)
    }
    return out
}

@Composable
fun OnThisDayScreen(act: MainActivity) {
    val groups = remember(Repo.media) { onThisDayGroups(Repo.media) }
    Column(Modifier.fillMaxSize()) {
        TopBar("🕰️ ביום הזה", subtitle = "זכרונות מהטלפון שלך בלבד", onBack = { act.back() })
        if (groups.isEmpty()) {
            Column(
                Modifier.fillMaxSize().padding(32.dp),
                verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text("🕰️", fontSize = 52.sp)
                Spacer(Modifier.height(12.dp))
                Text("אין זכרונות מהיום הזה", fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(8.dp))
                Text(
                    "לא נמצאו תמונות מהתאריך הזה בשנים קודמות, וגם לא לפני חודש או שבוע. נסה שוב מחר.",
                    color = Muted, fontSize = 14.sp,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )
            }
            return
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
            listItems(groups, key = { it.title }) { g ->
                Column(Modifier.padding(top = 16.dp)) {
                    Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.Bottom) {
                        Text(g.title, fontSize = 19.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                        Text("${g.dateLabel} · ${fmtNum(g.items.size)} פריטים", color = Muted, fontSize = 13.sp)
                    }
                    Spacer(Modifier.height(8.dp))
                    // fixed-height grid inside the column; a group is one day, so it stays small
                    val rows = (g.items.size + 3) / 4
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(4),
                        modifier = Modifier.fillMaxWidth().height((rows * 92).dp),
                        contentPadding = PaddingValues(horizontal = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        userScrollEnabled = false,
                    ) {
                        gridItemsIndexed(g.items, key = { _, m -> m.id }) { i, m ->
                            Box(
                                Modifier.aspectRatio(1f).clip(RoundedCornerShape(if (Prefs.gRound) 10.dp else 2.dp))
                                    .clickable { act.go(Screen.Viewer(g.items.map { it.id }, i)) },
                            ) {
                                Thumb(m, Modifier.fillMaxSize())
                                if (m.isVideo) Text(
                                    "▶ ${fmtDuration(m.duration)}", color = Color.White, fontSize = 11.sp,
                                    modifier = Modifier.align(Alignment.BottomStart)
                                        .background(Color(0x88000000), RoundedCornerShape(6.dp)).padding(horizontal = 5.dp, vertical = 2.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Daily morning reminder that today's memories exist — count only, no
 *  photo content or names in the notification itself. Off by default. */
class OnThisDayWorker(ctx: Context, p: WorkerParameters) : CoroutineWorker(ctx, p) {
    override suspend fun doWork(): Result {
        val c = applicationContext
        if (!Prefs.onThisDayNotify) return Result.success()
        if (Build.VERSION.SDK_INT >= 33 &&
            c.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) return Result.success()
        val count = try {
            onThisDayGroups(queryMedia(c)).sumOf { it.items.size }
        } catch (_: Exception) { 0 }
        if (count == 0) return Result.success()
        val nm = c.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("onthisday", "זכרונות 'ביום הזה'", NotificationManager.IMPORTANCE_DEFAULT))
        val pi = PendingIntent.getActivity(
            c, 6, Intent(c, MainActivity::class.java).putExtra("open", "onthisday")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        nm.notify(
            56, NotificationCompat.Builder(c, "onthisday").setSmallIcon(android.R.drawable.ic_menu_gallery)
                .setContentTitle("🕰️ ביום הזה")
                .setContentText(if (count == 1) "יש לך זיכרון אחד מהיום הזה" else "יש לך $count זכרונות מהיום הזה")
                .setContentIntent(pi).setAutoCancel(true).build(),
        )
        return Result.success()
    }

    companion object {
        /** [replace] when the user just flipped the switch; plain launches keep
         *  the existing schedule so the 9:00 delay is not pushed forever. */
        fun schedule(c: Context, replace: Boolean = false) {
            val wm = WorkManager.getInstance(c)
            if (!Prefs.onThisDayNotify) { wm.cancelUniqueWork("on-this-day"); return }
            val next = Calendar.getInstance().apply {
                set(Calendar.HOUR_OF_DAY, 9); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
                if (timeInMillis <= System.currentTimeMillis()) add(Calendar.DAY_OF_YEAR, 1)
            }
            val delay = next.timeInMillis - System.currentTimeMillis()
            wm.enqueueUniquePeriodicWork(
                "on-this-day",
                if (replace) ExistingPeriodicWorkPolicy.UPDATE else ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<OnThisDayWorker>(1, TimeUnit.DAYS)
                    .setInitialDelay(delay, TimeUnit.MILLISECONDS)
                    .setConstraints(Constraints.Builder().setRequiresBatteryNotLow(true).build())
                    .build(),
            )
        }
    }
}

@Composable
fun OnThisDaySection(onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    var explain by remember { mutableStateOf(false) }
    val perm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (!ok) toast(ctx, "בלי הרשאת התראות התזכורת לא תופיע")
    }
    if (explain) PermExplainDialog(
        "הרשאת התראות",
        "כדי שתזכורת 'ביום הזה' תופיע בבוקר צריך הרשאת התראות. בהתראה עצמה מופיע רק מספר הזכרונות, בלי תמונות או שמות. בלי ההרשאה התזכורת פשוט לא תופיע.",
        onDismiss = { explain = false },
    ) { explain = false; perm.launch(android.Manifest.permission.POST_NOTIFICATIONS) }
    SetSection("ביום הזה", footer = "הזכרונות מחושבים בטלפון בלבד מהתאריכים של התמונות, ושום דבר לא נשלח החוצה.") {
        SetLink("פתיחת 'ביום הזה'", sub = "תמונות מהתאריך הזה בשנים קודמות", divider = true) {
            onDismiss(); (ctx as? MainActivity)?.go(Screen.OnThisDay)
        }
        SetSwitch(
            "תזכורת בוקר לזכרונות", "התראה ב־9:00 כשיש זכרונות מהיום הזה; רק מספר, בלי תוכן",
            Prefs.onThisDayNotify, divider = false,
        ) {
            Prefs.onThisDayNotify = it
            OnThisDayWorker.schedule(ctx, replace = true)
            if (it && Build.VERSION.SDK_INT >= 33 &&
                ctx.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
            ) explain = true
        }
    }
}

// ───────────────────────── blur / pixelate (editor) ─────────────────────────

/** A manual blur brush stroke (points in 0..1 image coordinates). */
data class BlurStroke(val width: Float, val pts: List<Offset>)

/**
 * Face boxes in 0..1 image coordinates, detected on the phone with the
 * ML Kit face detector already in the app. Boxes are padded a little so
 * hair/ears are covered too. Empty list when no face is found.
 */
fun detectFaceRects(bmp: Bitmap): List<Rect> = try {
    val det = FaceDetection.getClient(
        FaceDetectorOptions.Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_ACCURATE)
            .build(),
    )
    val faces = Tasks.await(det.process(InputImage.fromBitmap(bmp, 0)), 25, TimeUnit.SECONDS)
    faces.map { f ->
        val b = f.boundingBox
        val padX = b.width() * 0.18f; val padY = b.height() * 0.18f
        Rect(
            ((b.left - padX) / bmp.width).coerceIn(0f, 1f),
            ((b.top - padY) / bmp.height).coerceIn(0f, 1f),
            ((b.right + padX) / bmp.width).coerceIn(0f, 1f),
            ((b.bottom + padY) / bmp.height).coerceIn(0f, 1f),
        )
    }.filter { it.width > 0.01f && it.height > 0.01f }
} catch (_: Exception) { emptyList() }

/**
 * Pixelate [rects] and manual [strokes] of [src]. A fully pixelated copy of
 * the whole picture is masked over the original only inside the chosen
 * areas, so edges stay clean. [strength] 0..1 controls the block size;
 * even the weakest setting destroys facial detail. The original bitmap is
 * never modified.
 */
fun blurredBitmap(src: Bitmap, rects: List<Rect>, strokes: List<BlurStroke>, strength: Float): Bitmap {
    if (rects.isEmpty() && strokes.isEmpty()) return src
    val out = src.copy(Bitmap.Config.ARGB_8888, true)
    // block size: stronger = bigger blocks (fewer, larger pixels)
    val blocksAcross = (140f - strength.coerceIn(0f, 1f) * 110f).roundToInt().coerceIn(16, 160)
    val smallW = min(blocksAcross, src.width).coerceAtLeast(8)
    val smallH = (smallW.toFloat() * src.height / src.width).roundToInt().coerceAtLeast(8)
    val small = Bitmap.createScaledBitmap(src, smallW, smallH, true)
    val pixelated = Bitmap.createScaledBitmap(small, src.width, src.height, false)
    small.recycle()
    val c = Canvas(out)
    val clip = Path()
    for (r in rects) clip.addRect(
        RectF(r.left * src.width, r.top * src.height, r.right * src.width, r.bottom * src.height),
        Path.Direction.CW,
    )
    if (strokes.isNotEmpty()) {
        // stroke outlines as clip: build with a fat round stroke per segment
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
        for (st in strokes) {
            p.strokeWidth = st.width * src.width
            val path = Path()
            st.pts.forEachIndexed { i, o ->
                val x = o.x * src.width; val y = o.y * src.height
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            if (st.pts.size == 1) path.lineTo(st.pts[0].x * src.width + 1f, st.pts[0].y * src.height)
            // stamp pixelated circles along the stroke (covers the brush width)
            val radius = st.width * src.width / 2f
            val step = max(radius / 2f, 4f)
            var prev: Offset? = null
            for (o in st.pts) {
                val cur = Offset(o.x * src.width, o.y * src.height)
                val from = prev ?: cur
                val dist = (cur - from).getDistance()
                val n = max(1, (dist / step).roundToInt())
                for (i in 0..n) {
                    val x = from.x + (cur.x - from.x) * i / n
                    val y = from.y + (cur.y - from.y) * i / n
                    val circle = Path().apply { addCircle(x, y, radius, Path.Direction.CW) }
                    c.save(); c.clipPath(circle)
                    c.drawBitmap(pixelated, 0f, 0f, null)
                    c.restore()
                }
                prev = cur
            }
        }
    }
    if (rects.isNotEmpty()) {
        c.save(); c.clipPath(clip)
        c.drawBitmap(pixelated, 0f, 0f, null)
        c.restore()
    }
    pixelated.recycle()
    return out
}

// ───────────────────────── advanced video (local files) ─────────────────────────

/** Shared handle between the viewer menu and the playing video page, so the
 *  menu can set speed and know the current position for frame/GIF capture. */
class VideoCtl {
    var player: ExoPlayer? = null
    var speed by mutableFloatStateOf(1f)
    fun positionMs(): Long = try { player?.currentPosition ?: 0L } catch (_: Exception) { 0L }
    fun applySpeed() { try { player?.setPlaybackSpeed(speed) } catch (_: Exception) {} }
}

val videoSpeeds = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f)

@Composable
fun VideoSpeedDialog(ctl: VideoCtl, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("⏩ מהירות ניגון") },
        text = {
            Column {
                videoSpeeds.forEach { s ->
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                            .clickable { ctl.speed = s; ctl.applySpeed(); onDismiss() }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(ctl.speed == s, onClick = { ctl.speed = s; ctl.applySpeed(); onDismiss() })
                        Text(if (s == 1f) "רגילה (×1)" else "×$s")
                    }
                }
                Text("המהירות חלה על הניגון הנוכחי ונשמרת לסרטונים הבאים באותה צפייה.", color = Muted, fontSize = 13.sp)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("סגירה") } },
    )
}

/** Save a bitmap into the gallery (MediaStore, pending until written). */
private fun saveImageToGallery(ctx: Context, bmp: Bitmap, name: String, mime: String, folder: String, format: Bitmap.CompressFormat): Uri? {
    val v = ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, name)
        put(MediaStore.MediaColumns.MIME_TYPE, mime)
        put(MediaStore.MediaColumns.RELATIVE_PATH, folder)
        put(MediaStore.MediaColumns.DATE_TAKEN, System.currentTimeMillis())
        put(MediaStore.MediaColumns.IS_PENDING, 1)
    }
    val uri = ctx.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v) ?: return null
    ctx.contentResolver.openOutputStream(uri)?.use { bmp.compress(format, 95, it) }
    ctx.contentResolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
    return uri
}

/** Extract the frame at [posMs] of a local video as a gallery photo. */
fun extractFrame(ctx: Context, m: MediaItem, posMs: Long): Boolean {
    val r = MediaMetadataRetriever()
    return try {
        r.setDataSource(ctx, m.uri)
        val bmp = r.getFrameAtTime(posMs * 1000L, MediaMetadataRetriever.OPTION_CLOSEST) ?: return false
        val name = m.name.substringBeforeLast('.') + "_פריים_" + (posMs / 1000) + "ש.jpg"
        saveImageToGallery(ctx, bmp, name, "image/jpeg", "Pictures/Frames/", Bitmap.CompressFormat.JPEG) != null
    } catch (_: Exception) { false } finally { try { r.release() } catch (_: Exception) {} }
}

@Composable
fun GifDialog(act: MainActivity, m: MediaItem, ctl: VideoCtl, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var seconds by remember { mutableIntStateOf(4) }
    var busy by remember { mutableStateOf(false) }
    var progress by remember { mutableFloatStateOf(0f) }
    var saved by remember { mutableStateOf<Uri?>(null) }
    var failed by remember { mutableStateOf(false) }
    val startMs = ctl.positionMs()
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("🎞️ יצירת GIF מהסרטון") },
        text = {
            Column {
                when {
                    saved != null -> Text("ה־GIF נשמר לגלריה (תיקיית Pictures/GIF). אפשר לשתף אותו עכשיו או למצוא אותו בגלריה.")
                    failed -> Text("לא הצלחתי ליצור GIF מהסרטון הזה. נסה נקודה אחרת בסרטון או סרטון אחר.")
                    busy -> {
                        Text("יוצר GIF…")
                        Spacer(Modifier.height(10.dp))
                        LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                    }
                    else -> {
                        Text("קטע מהנקודה הנוכחית בסרטון (${fmtDuration(startMs)}), ברוחב 480 ו־8 תמונות בשנייה.")
                        Spacer(Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(3, 4, 5).forEach { s ->
                                Box(
                                    Modifier.clip(RoundedCornerShape(16.dp))
                                        .background(if (seconds == s) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant)
                                        .clickable { seconds = s }.padding(horizontal = 16.dp, vertical = 8.dp),
                                ) {
                                    Text(
                                        "$s שניות",
                                        color = if (seconds == s) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            when {
                saved != null -> TextButton(onClick = {
                    val u = saved!!
                    sendUris(ctx, arrayListOf(u), "image/gif", null); onDismiss()
                }) { Text("📤 שיתוף") }
                busy -> {}
                else -> TextButton(onClick = {
                    busy = true; failed = false
                    scope.launch {
                        val uri = withContext(Dispatchers.IO) {
                            makeGif(ctx, m, startMs, seconds) { p -> progress = p }
                        }
                        busy = false
                        if (uri != null) { saved = uri; act.reload() } else failed = true
                    }
                }) { Text("יצירה") }
            }
        },
        dismissButton = { if (!busy) TextButton(onClick = onDismiss) { Text(if (saved != null) "סגירה" else "ביטול") } },
    )
}

/**
 * Build an animated GIF from a short local-video segment: frames via
 * MediaMetadataRetriever, 480px wide, 8 fps, median-cut palette + LZW
 * (own encoder below — no extra dependency). Saved to Pictures/GIF.
 */
fun makeGif(ctx: Context, m: MediaItem, startMsIn: Long, seconds: Int, onProgress: (Float) -> Unit): Uri? {
    val r = MediaMetadataRetriever()
    try {
        r.setDataSource(ctx, m.uri)
        val durMs = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: m.duration
        if (durMs <= 0) return null
        val lenMs = min(seconds * 1000L, durMs)
        var startMs = startMsIn.coerceIn(0L, max(0L, durMs - lenMs))
        if (startMs + lenMs > durMs) startMs = max(0L, durMs - lenMs)
        val fps = 8
        val frames = max(2, (lenMs / 1000.0 * fps).roundToInt())
        val bitmaps = ArrayList<Bitmap>()
        for (i in 0 until frames) {
            val tMs = startMs + lenMs * i / frames
            val f = r.getFrameAtTime(tMs * 1000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC) ?: continue
            val w = 480
            val h = (w.toFloat() * f.height / f.width).roundToInt().coerceIn(2, 854)
            bitmaps += Bitmap.createScaledBitmap(f, w, h, true)
            onProgress(0.7f * (i + 1) / frames)
        }
        if (bitmaps.size < 2) return null
        val bytes = ByteArrayOutputStream()
        GifEncoder.encode(bitmaps, delayCs = 100 / fps, out = bytes) { p -> onProgress(0.7f + 0.3f * p) }
        val name = m.name.substringBeforeLast('.') + "_GIF_" + (startMs / 1000) + "ש.gif"
        val v = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, "image/gif")
            put(MediaStore.MediaColumns.RELATIVE_PATH, "Pictures/GIF/")
            put(MediaStore.MediaColumns.DATE_TAKEN, System.currentTimeMillis())
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = ctx.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v) ?: return null
        ctx.contentResolver.openOutputStream(uri)?.use { it.write(bytes.toByteArray()) }
        ctx.contentResolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        return uri
    } catch (_: Exception) {
        return null
    } finally {
        try { r.release() } catch (_: Exception) {}
    }
}

// ───────────────────────── minimal GIF89a encoder ─────────────────────────

/** Animated GIF encoder: per-frame median-cut 256-colour palette + LZW.
 *  Written for this app so no extra dependency is needed. */
object GifEncoder {
    fun encode(frames: List<Bitmap>, delayCs: Int, out: OutputStream, onProgress: (Float) -> Unit = {}) {
        val w = frames[0].width; val h = frames[0].height
        out.write("GIF89a".toByteArray(Charsets.US_ASCII))
        writeShort(out, w); writeShort(out, h)
        out.write(0x70) // no global colour table, 8-bit colour resolution
        out.write(0); out.write(0)
        // Netscape looping extension (loop forever)
        out.write(0x21); out.write(0xFF); out.write(11)
        out.write("NETSCAPE2.0".toByteArray(Charsets.US_ASCII))
        out.write(3); out.write(1); writeShort(out, 0); out.write(0)
        frames.forEachIndexed { fi, bmp ->
            val pixels = IntArray(w * h)
            bmp.getPixels(pixels, 0, w, 0, 0, w, h)
            val (palette, indices) = quantize(pixels)
            // graphic control extension (frame delay)
            out.write(0x21); out.write(0xF9); out.write(4); out.write(0)
            writeShort(out, delayCs); out.write(0); out.write(0)
            // image descriptor with local colour table (256 entries)
            out.write(0x2C); writeShort(out, 0); writeShort(out, 0); writeShort(out, w); writeShort(out, h)
            out.write(0x87) // local table, 256 colours
            for (i in 0 until 256) {
                val c = palette.getOrElse(i) { 0 }
                out.write((c shr 16) and 0xFF); out.write((c shr 8) and 0xFF); out.write(c and 0xFF)
            }
            lzw(out, indices, 8)
            onProgress((fi + 1).toFloat() / frames.size)
        }
        out.write(0x3B)
        out.flush()
    }

    private fun writeShort(out: OutputStream, v: Int) { out.write(v and 0xFF); out.write((v shr 8) and 0xFF) }

    /** Median-cut quantization to at most 256 colours. Returns palette + per-pixel indices. */
    private fun quantize(pixels: IntArray): Pair<IntArray, ByteArray> {
        // sample for speed on big frames
        val step = max(1, pixels.size / 60000)
        val sample = ArrayList<Int>(pixels.size / step + 1)
        var i = 0
        while (i < pixels.size) { sample += pixels[i] and 0xFFFFFF; i += step }
        class Box(val colors: MutableList<Int>) {
            fun range(): IntArray {
                var rMin = 255; var rMax = 0; var gMin = 255; var gMax = 0; var bMin = 255; var bMax = 0
                for (c in colors) {
                    val r = (c shr 16) and 0xFF; val g = (c shr 8) and 0xFF; val b = c and 0xFF
                    if (r < rMin) rMin = r; if (r > rMax) rMax = r
                    if (g < gMin) gMin = g; if (g > gMax) gMax = g
                    if (b < bMin) bMin = b; if (b > bMax) bMax = b
                }
                return intArrayOf(rMax - rMin, gMax - gMin, bMax - bMin)
            }
        }
        val boxes = ArrayList<Box>(); boxes += Box(sample)
        while (boxes.size < 256) {
            // split the box with the largest colour range
            var bestIdx = -1; var bestRange = 0; var bestChan = 0
            boxes.forEachIndexed { bi, box ->
                if (box.colors.size < 2) return@forEachIndexed
                val rg = box.range(); val ch = rg.indices.maxByOrNull { rg[it] } ?: 0
                if (rg[ch] > bestRange) { bestRange = rg[ch]; bestIdx = bi; bestChan = ch }
            }
            if (bestIdx < 0 || bestRange == 0) break
            val box = boxes.removeAt(bestIdx)
            val shift = when (bestChan) { 0 -> 16; 1 -> 8; else -> 0 }
            box.colors.sortBy { (it shr shift) and 0xFF }
            val mid = box.colors.size / 2
            boxes += Box(box.colors.subList(0, mid).toMutableList())
            boxes += Box(box.colors.subList(mid, box.colors.size).toMutableList())
        }
        val palette = IntArray(boxes.size) { bi ->
            val cs = boxes[bi].colors
            var r = 0L; var g = 0L; var b = 0L
            for (c in cs) { r += (c shr 16) and 0xFF; g += (c shr 8) and 0xFF; b += c and 0xFF }
            val n = max(1, cs.size)
            (((r / n).toInt()) shl 16) or (((g / n).toInt()) shl 8) or (b / n).toInt()
        }
        // nearest palette colour per pixel (cached by 15-bit colour)
        val cache = HashMap<Int, Int>()
        val indices = ByteArray(pixels.size)
        for (p in pixels.indices) {
            val c = pixels[p] and 0xFFFFFF
            val key = ((c shr 9) and 0x7C00) or ((c shr 6) and 0x3E0) or ((c shr 3) and 0x1F)
            indices[p] = (cache.getOrPut(key) {
                val r = (c shr 16) and 0xFF; val g = (c shr 8) and 0xFF; val b = c and 0xFF
                var best = 0; var bestD = Int.MAX_VALUE
                for (pi in palette.indices) {
                    val pc = palette[pi]
                    val dr = r - ((pc shr 16) and 0xFF); val dg = g - ((pc shr 8) and 0xFF); val db = b - (pc and 0xFF)
                    val d = dr * dr + dg * dg + db * db
                    if (d < bestD) { bestD = d; best = pi; if (d == 0) break }
                }
                best
            }).toByte()
        }
        return palette to indices
    }

    /** GIF LZW compression, written in 255-byte sub-blocks. */
    private fun lzw(out: OutputStream, indices: ByteArray, minCodeSize: Int) {
        out.write(minCodeSize)
        val clear = 1 shl minCodeSize
        val eoi = clear + 1
        var nextCode = eoi + 1
        var codeSize = minCodeSize + 1
        val table = HashMap<Int, Int>()
        val block = ByteArrayOutputStream()
        var bitBuffer = 0; var bitCount = 0
        fun emit(code: Int) {
            bitBuffer = bitBuffer or (code shl bitCount)
            bitCount += codeSize
            while (bitCount >= 8) {
                block.write(bitBuffer and 0xFF)
                bitBuffer = bitBuffer ushr 8; bitCount -= 8
                if (block.size() == 255) { out.write(255); out.write(block.toByteArray()); block.reset() }
            }
        }
        emit(clear)
        var prefix = indices[0].toInt() and 0xFF
        for (i in 1 until indices.size) {
            val k = indices[i].toInt() and 0xFF
            val key = (prefix shl 8) or k
            val existing = table[key]
            if (existing != null) { prefix = existing; continue }
            emit(prefix)
            if (nextCode < 4096) {
                table[key] = nextCode++
                if (nextCode > (1 shl codeSize) && codeSize < 12) codeSize++
            } else {
                emit(clear)
                table.clear(); nextCode = eoi + 1; codeSize = minCodeSize + 1
            }
            prefix = k
        }
        emit(prefix)
        emit(eoi)
        if (bitCount > 0) block.write(bitBuffer and 0xFF)
        if (block.size() > 0) { out.write(block.size()); out.write(block.toByteArray()) }
        out.write(0)
    }
}

// ───────────────────────── OCR crop region ─────────────────────────

/**
 * Mark a rectangle on the picture before text recognition. Dragging draws
 * the region; "כל התמונה" is the default and reads the whole picture.
 * [onPick] receives the region in 0..1 coordinates, or null for the whole
 * picture.
 */
@Composable
fun CropRegionDialog(m: MediaItem, onDismiss: () -> Unit, onPick: (Rect?) -> Unit) {
    var rect by remember { mutableStateOf(Rect(0f, 0f, 1f, 1f)) }
    androidx.compose.ui.window.Dialog(
        onDismissRequest = onDismiss,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Column(Modifier.fillMaxSize().background(Color.Black).padding(12.dp)) {
            Text("✂️ סימון אזור לקריאה", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Text(
                "גרור אצבע על האזור עם הטקסט. קריאת אזור מסומן מדויקת בדרך כלל יותר מקריאת כל התמונה.",
                color = Color(0xCCFFFFFF), fontSize = 13.sp, modifier = Modifier.padding(vertical = 6.dp),
            )
            androidx.compose.foundation.layout.BoxWithConstraints(
                Modifier.weight(1f).fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                val density = androidx.compose.ui.platform.LocalDensity.current
                val boxW = with(density) { maxWidth.toPx() }; val boxH = with(density) { maxHeight.toPx() }
                val aspect = if (m.width > 0 && m.height > 0) m.width.toFloat() / m.height else 1f
                val w = min(boxW, boxH * aspect); val h = w / aspect
                val wDp = with(density) { w.toDp() }; val hDp = with(density) { h.toDp() }
                Box(Modifier.size(wDp, hDp)) {
                    coil3.compose.AsyncImage(
                        model = m.uri, contentDescription = null,
                        contentScale = androidx.compose.ui.layout.ContentScale.FillBounds,
                        modifier = Modifier.fillMaxSize(),
                    )
                    androidx.compose.foundation.Canvas(
                        Modifier.fillMaxSize().pointerInput(w, h) {
                            var start = Offset.Zero
                            detectDragGestures(
                                onDragStart = { o -> start = o; rect = Rect(o.x / w, o.y / h, o.x / w, o.y / h) },
                                onDrag = { ch, _ ->
                                    val x0 = min(start.x, ch.position.x) / w; val x1 = max(start.x, ch.position.x) / w
                                    val y0 = min(start.y, ch.position.y) / h; val y1 = max(start.y, ch.position.y) / h
                                    rect = Rect(x0.coerceIn(0f, 1f), y0.coerceIn(0f, 1f), x1.coerceIn(0f, 1f), y1.coerceIn(0f, 1f))
                                    ch.consume()
                                },
                            )
                        },
                    ) {
                        val r = Rect(rect.left * size.width, rect.top * size.height, rect.right * size.width, rect.bottom * size.height)
                        val shade = Color(0x99000000)
                        drawRect(shade, Offset.Zero, androidx.compose.ui.geometry.Size(size.width, r.top))
                        drawRect(shade, Offset(0f, r.bottom), androidx.compose.ui.geometry.Size(size.width, size.height - r.bottom))
                        drawRect(shade, Offset(0f, r.top), androidx.compose.ui.geometry.Size(r.left, r.height))
                        drawRect(shade, Offset(r.right, r.top), androidx.compose.ui.geometry.Size(size.width - r.right, r.height))
                        drawRect(Color.White, r.topLeft, r.size, style = androidx.compose.ui.graphics.drawscope.Stroke(3f))
                        listOf(r.topLeft, r.topRight, r.bottomLeft, r.bottomRight).forEach { drawCircle(Color.White, 12f, it) }
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                TextButton(onClick = onDismiss) { Text("ביטול", color = Color.White) }
                TextButton(onClick = { onPick(null) }) { Text("כל התמונה", color = Color.White) }
                TextButton(
                    enabled = rect.width > 0.03f && rect.height > 0.03f,
                    onClick = { onPick(if (rect.width > 0.97f && rect.height > 0.97f) null else rect) },
                ) { Text("🔤 קריאת האזור", fontWeight = FontWeight.Bold) }
            }
        }
    }
}
