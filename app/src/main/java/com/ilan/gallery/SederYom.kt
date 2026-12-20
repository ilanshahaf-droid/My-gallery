package com.ilan.gallery

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ClipData
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.CalendarContract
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
import androidx.core.app.NotificationCompat
import androidx.work.*
import java.io.File
import java.util.concurrent.TimeUnit

/** Links with the "סדר יום" app (com.ilan.reminders) */
object SederYom {
    const val PKG = "com.ilan.reminders"
    private val MAIN = ComponentName(PKG, "$PKG.MainActivity")
    private val TRANSCRIBE = ComponentName(PKG, "$PKG.TranscribeActivity")

    fun installed(c: Context) = isInstalled(c, PKG)

    private fun start(c: Context, i: Intent, uris: List<Uri>) {
        if (uris.isNotEmpty()) {
            val clip = ClipData.newRawUri("", uris[0]); uris.drop(1).forEach { clip.addItem(ClipData.Item(it)) }
            i.clipData = clip; i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try { c.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        catch (e: Exception) { toast(c, "לא הצלחתי לפתוח את סדר יום") }
    }

    /** Screenshot → new diary event (סדר יום reads the Hebrew text and finds the date/time) */
    fun eventFrom(c: Context, m: MediaItem) = start(c, Intent(Intent.ACTION_MAIN).setComponent(MAIN).putExtra("evImage", m.uri), listOf(m.uri))

    /** Photos → new reminder, with the photos attached as one PDF */
    fun reminderWith(c: Context, items: List<MediaItem>, title: String = "") {
        val uris = ArrayList(items.filter { !it.isVideo }.map { it.uri })
        if (uris.isEmpty()) { toast(c, "אפשר לצרף רק תמונות"); return }
        start(c, Intent(Intent.ACTION_MAIN).setComponent(MAIN).putParcelableArrayListExtra("taskImages", uris).putExtra("taskTitle", title), uris)
    }

    /** Photos of a document → the scan editor (crop, filters) → PDF in the documents tab */
    fun scan(c: Context, items: List<MediaItem>) {
        val uris = ArrayList(items.filter { !it.isVideo }.map { it.uri })
        if (uris.isEmpty()) return
        val i = if (uris.size == 1) Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0])
            else Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
        start(c, i.setType("image/*").setComponent(MAIN), uris)
    }

    /** A recording → transcription */
    fun transcribe(c: Context, f: File) {
        val u = androidx.core.content.FileProvider.getUriForFile(c, c.packageName + ".files", f)
        start(c, Intent(Intent.ACTION_SEND).setType("audio/*").putExtra(Intent.EXTRA_STREAM, u).setComponent(TRANSCRIBE), listOf(u))
    }
}

/** What to do with photos in סדר יום */
@Composable
fun SederYomDialog(items: List<MediaItem>, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("לסדר יום") },
        text = {
            Column {
                @Composable fun opt(icon: String, title: String, sub: String, go: () -> Unit) =
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { onDismiss(); go() }.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(icon, fontSize = 24.sp); Spacer(Modifier.width(12.dp))
                        Column { Text(title, fontSize = 16.sp); Text(sub, fontSize = 12.sp, color = Muted) }
                    }
                opt("📅", "אירוע ביומן", "קורא את התאריך והשעה מהתמונה (למשל צילום מסך של תיאום)") { SederYom.eventFrom(ctx, items.first()) }
                opt("⏰", "תזכורת עם התמונה", if (items.size > 1) "${items.size} התמונות יצורפו כקובץ PDF אחד" else "התמונה מצורפת לתזכורת") { SederYom.reminderWith(ctx, items) }
                opt("📄", "סריקה ל-PDF", "חיתוך, פילטרים ושמירה בלשונית המסמכים") { SederYom.scan(ctx, items) }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("ביטול") } },
    )
}

// ───────────────────────── trips named after the diary ─────────────────────────

object CalNames {
    var names by mutableStateOf<Map<Long, String>>(emptyMap())
    private var loadedFor = emptySet<Long>()

    fun canRead(c: Context) = c.checkSelfPermission(android.Manifest.permission.READ_CALENDAR) == android.content.pm.PackageManager.PERMISSION_GRANTED

    /** For every trip/event of photos: the diary event most of its photos were taken in (holidays skipped) */
    fun load(c: Context, events: List<PhotoEvent>) {
        if (!Prefs.calNames || !canRead(c)) { if (names.isNotEmpty()) names = emptyMap(); return }
        val keys = events.map { it.key }.toSet()
        if (keys == loadedFor) return
        val out = HashMap<Long, String>()
        for (e in events) try {
            val uri = CalendarContract.Instances.CONTENT_URI.buildUpon()
                .appendPath((e.start - 86_400_000L).toString()).appendPath((e.end + 86_400_000L).toString()).build()
            val cands = ArrayList<Triple<String, Long, Long>>()
            c.contentResolver.query(uri, arrayOf(CalendarContract.Instances.TITLE, CalendarContract.Instances.BEGIN, CalendarContract.Instances.END,
                CalendarContract.Instances.ALL_DAY, CalendarContract.Instances.CALENDAR_DISPLAY_NAME), null, null, null)?.use { q ->
                while (q.moveToNext()) {
                    val title = q.getString(0)?.trim().orEmpty(); val cal = q.getString(4).orEmpty()
                    if (title.isBlank() || cal.contains("חג") || cal.contains("oliday", true)) continue
                    var b = q.getLong(1); var en = q.getLong(2)
                    if (q.getInt(3) == 1) {   // all-day events are stored in UTC: move to local days
                        val off = java.util.TimeZone.getDefault().getOffset(b).toLong(); b -= off; en -= off
                    } else { b -= 3_600_000L; en += 3_600_000L }
                    cands += Triple(title, b, en)
                }
            }
            val best = cands.map { cd -> cd to e.items.count { it.date in cd.second..cd.third } }.maxByOrNull { it.second }
            if (best != null && best.second >= e.items.size * 0.5) out[e.key] = best.first.first
        } catch (_: Exception) {}
        loadedFor = keys; names = out
    }
}

// ───────────────────────── monthly clean-up reminder ─────────────────────────

class CleanupReminder(ctx: Context, p: WorkerParameters) : CoroutineWorker(ctx, p) {
    override suspend fun doWork(): Result {
        val c = applicationContext
        if (!Prefs.cleanupMonthly) return Result.success()
        val media = try { queryMedia(c) } catch (_: Exception) { return Result.success() }
        val dups = Cleanup.duplicates(media, Db.get(c).allAnalysis()).sumOf { it.size - 1 }
        val shots = Cleanup.oldScreenshots(media, 30)
        val vids = Cleanup.bigVideos(media)
        val bytes = shots.sumOf { it.size } + vids.sumOf { it.size }
        if (dups + shots.size + vids.size == 0) return Result.success()
        val parts = listOfNotNull(
            if (dups > 0) "$dups כפולות" else null,
            if (shots.isNotEmpty()) "${shots.size} צילומי מסך ישנים" else null,
            if (vids.isNotEmpty()) "${vids.size} סרטונים גדולים" else null)
        val nm = c.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("cleanup", "תזכורת ניקוי חודשית", NotificationManager.IMPORTANCE_DEFAULT))
        val pi = PendingIntent.getActivity(c, 5, Intent(c, MainActivity::class.java).putExtra("open", "cleanup")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        nm.notify(55, NotificationCompat.Builder(c, "cleanup").setSmallIcon(android.R.drawable.ic_menu_gallery)
            .setContentTitle("זמן לנקות את הגלריה").setContentText(parts.joinToString(" · ") + " · " + fmtSize(c, bytes) + " לפנות")
            .setContentIntent(pi).setAutoCancel(true).build())
        return Result.success()
    }

    companion object {
        fun schedule(c: Context) {
            val wm = WorkManager.getInstance(c)
            if (!Prefs.cleanupMonthly) { wm.cancelUniqueWork("cleanup-monthly"); return }
            wm.enqueueUniquePeriodicWork("cleanup-monthly", ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<CleanupReminder>(30, TimeUnit.DAYS).setInitialDelay(3, TimeUnit.DAYS)
                    .setConstraints(Constraints.Builder().setRequiresBatteryNotLow(true).build()).build())
        }
    }
}
