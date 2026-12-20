package com.ilan.gallery

import android.content.ContentValues
import android.provider.MediaStore
import android.widget.VideoView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem as M3Item
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private fun mmss(ms: Long): String { val s = ms / 1000; return "%d:%02d".format(s / 60, s % 60) }

/** Trim the start/end of a video and/or mute it — always saved as a new copy */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VideoEditScreen(act: MainActivity, s: Screen.VideoEdit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val m = Repo.byId[s.id]
    if (m == null) { LaunchedEffect(Unit) { act.back() }; return }
    val dur = m.duration.coerceAtLeast(1000L)
    var range by remember { mutableStateOf(0f..dur.toFloat()) }
    var mute by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf<Int?>(null) }
    var view by remember { mutableStateOf<VideoView?>(null) }
    var playing by remember { mutableStateOf(false) }

    // stop the preview at the end of the chosen part
    LaunchedEffect(playing, range) {
        while (playing) {
            val v = view ?: break
            if (v.currentPosition >= range.endInclusive) { v.pause(); playing = false; v.seekTo(range.start.toInt()) }
            delay(100)
        }
    }

    fun save() {
        progress = 0
        val out = File(ctx.cacheDir, "trim_${System.currentTimeMillis()}.mp4")
        val item = EditedMediaItem.Builder(
            M3Item.Builder().setUri(m.uri).setClippingConfiguration(
                M3Item.ClippingConfiguration.Builder().setStartPositionMs(range.start.toLong()).setEndPositionMs(range.endInclusive.toLong()).build()
            ).build()
        ).setRemoveAudio(mute).build()
        val tr = Transformer.Builder(ctx).addListener(object : Transformer.Listener {
            override fun onCompleted(composition: Composition, result: ExportResult) {
                scope.launch {
                    val ok = withContext(Dispatchers.IO) {
                        try {
                            val name = m.name.substringBeforeLast('.') + "_ערוך_" + System.currentTimeMillis() % 100000 + ".mp4"
                            val uri = ctx.contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, ContentValues().apply {
                                put(MediaStore.MediaColumns.DISPLAY_NAME, name); put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4")
                                put(MediaStore.MediaColumns.RELATIVE_PATH, m.path.ifBlank { "Movies/" }.let { if (it.startsWith("Android", true)) "Movies/Edited/" else it })
                                put(MediaStore.MediaColumns.DATE_TAKEN, m.date); put(MediaStore.MediaColumns.IS_PENDING, 1)
                            })!!
                            ctx.contentResolver.openOutputStream(uri)!!.use { o -> out.inputStream().use { it.copyTo(o) } }
                            ctx.contentResolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
                            true
                        } catch (_: Exception) { false } finally { out.delete() }
                    }
                    progress = null
                    toast(ctx, if (ok) "נשמר עותק ערוך ליד המקור" else "לא ניתן לשמור")
                    if (ok) { act.reload(); act.back() }
                }
            }
            override fun onError(composition: Composition, result: ExportResult, e: ExportException) {
                progress = null; out.delete(); toast(ctx, "העריכה נכשלה: ${e.errorCodeName}")
            }
        }).build()
        tr.start(item, out.absolutePath)
        scope.launch {
            val h = ProgressHolder()
            while (progress != null) {
                if (tr.getProgress(h) == Transformer.PROGRESS_STATE_AVAILABLE) progress = h.progress
                delay(300)
            }
        }
    }

    Column(Modifier.fillMaxSize().background(Color(0xFF111111)).statusBarsPadding().navigationBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { act.back() }) { Text("✕", color = Color.White, fontSize = 20.sp) }
            Text("עריכת סרטון", color = Color.White, fontSize = 18.sp, modifier = Modifier.weight(1f))
            Button(enabled = progress == null && (range.start > 0f || range.endInclusive < dur || mute), onClick = { save() }) {
                Text(progress?.let { "שומר… $it%" } ?: "שמירה כעותק")
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            AndroidView({ c -> VideoView(c).apply { setVideoURI(m.uri); setOnPreparedListener { p -> p.isLooping = false; seekTo(1) }; view = this } },
                Modifier.fillMaxWidth())
        }
        Column(Modifier.fillMaxWidth().background(Color(0xFF1C1C1E)).padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(mmss(range.start.toLong()), color = Color.White)
                Spacer(Modifier.weight(1f))
                Text("${mmss((range.endInclusive - range.start).toLong())} נבחרו", color = Color(0xFFAAAAAA), fontSize = 13.sp)
                Spacer(Modifier.weight(1f))
                Text(mmss(range.endInclusive.toLong()), color = Color.White)
            }
            RangeSlider(value = range, onValueChange = { r ->
                val moved = if (r.start != range.start) r.start else r.endInclusive
                range = r.start..maxOf(r.endInclusive, r.start + 500f)
                view?.seekTo(moved.toInt())
            }, valueRange = 0f..dur.toFloat())
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = {
                    val v = view ?: return@TextButton
                    if (playing) { v.pause(); playing = false } else { v.seekTo(range.start.toInt()); v.start(); playing = true }
                }) { Text(if (playing) "⏸ עצירה" else "▶ ניגון החלק שנבחר", color = Color.White) }
                Spacer(Modifier.weight(1f))
                Text("🔇 השתקה", color = Color.White); Spacer(Modifier.width(8.dp))
                Switch(mute, { mute = it })
            }
            Text("גוררים את שתי הנקודות כדי לבחור התחלה וסוף. המקור לא משתנה.", color = Color(0xFF999999), fontSize = 12.sp)
        }
    }
}
