package com.ilan.gallery

import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.ColorMatrixColorFilter
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Paint
import android.provider.MediaStore
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** A line drawn on the photo (points in 0..1 image coordinates) */
private data class Stroke2(val color: Int, val width: Float, val pts: List<Offset>)

private val filters = listOf("ללא", "שחור-לבן", "ספיה", "חי", "חמים", "קריר", "דהוי", "דרמטי")

/** Colour adjustments as one Android colour matrix */
private fun colorMatrix(bright: Float, contrast: Float, sat: Float, warmth: Float, filter: Int): android.graphics.ColorMatrix {
    val m = android.graphics.ColorMatrix()
    // filter first
    when (filter) {
        1 -> m.setSaturation(0f)
        2 -> { m.setSaturation(0f); m.postConcat(android.graphics.ColorMatrix(floatArrayOf(1.07f, 0f, 0f, 0f, 20f, 0f, 0.95f, 0f, 0f, 10f, 0f, 0f, 0.82f, 0f, -10f, 0f, 0f, 0f, 1f, 0f))) }
        3 -> { m.setSaturation(1.45f); m.postConcat(scaleOffset(1.1f)) }
        4 -> m.postConcat(rgbScale(1.12f, 1.02f, 0.88f))
        5 -> m.postConcat(rgbScale(0.9f, 1.0f, 1.12f))
        6 -> { m.setSaturation(0.7f); m.postConcat(scaleOffset(0.85f, 25f)) }
        7 -> { m.setSaturation(1.15f); m.postConcat(scaleOffset(1.3f, -15f)) }
    }
    // user sliders (-100..100)
    val s = android.graphics.ColorMatrix(); s.setSaturation(1f + sat / 100f); m.postConcat(s)
    m.postConcat(scaleOffset(1f + contrast / 100f))
    m.postConcat(android.graphics.ColorMatrix(floatArrayOf(1f, 0f, 0f, 0f, bright * 1.2f, 0f, 1f, 0f, 0f, bright * 1.2f, 0f, 0f, 1f, 0f, bright * 1.2f, 0f, 0f, 0f, 1f, 0f)))
    m.postConcat(rgbScale(1f + warmth / 400f, 1f, 1f - warmth / 400f))
    return m
}
private fun scaleOffset(scale: Float, extra: Float = 0f): android.graphics.ColorMatrix {
    val t = 128f * (1 - scale) + extra
    return android.graphics.ColorMatrix(floatArrayOf(scale, 0f, 0f, 0f, t, 0f, scale, 0f, 0f, t, 0f, 0f, scale, 0f, t, 0f, 0f, 0f, 1f, 0f))
}
private fun rgbScale(r: Float, g: Float, b: Float) =
    android.graphics.ColorMatrix(floatArrayOf(r, 0f, 0f, 0f, 0f, 0f, g, 0f, 0f, 0f, 0f, 0f, b, 0f, 0f, 0f, 0f, 0f, 1f, 0f))

@Composable
fun EditorScreen(act: MainActivity, s: Screen.Editor) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val m = Repo.byId[s.id]
    if (m == null) { LaunchedEffect(Unit) { act.back() }; return }

    var base by remember { mutableStateOf<Bitmap?>(null) }        // current geometry (rotated / flipped / cropped)
    val history = remember { mutableStateListOf<Bitmap>() }
    var tool by remember { mutableIntStateOf(0) }                 // 0 crop+rotate, 1 adjust, 2 filters, 3 draw
    var bright by remember { mutableFloatStateOf(0f) }
    var contrast by remember { mutableFloatStateOf(0f) }
    var sat by remember { mutableFloatStateOf(0f) }
    var warmth by remember { mutableFloatStateOf(0f) }
    var filter by remember { mutableIntStateOf(0) }
    var crop by remember { mutableStateOf(Rect(0f, 0f, 1f, 1f)) } // 0..1
    val strokes = remember { mutableStateListOf<Stroke2>() }
    var penColor by remember { mutableStateOf(Color.Red) }
    var penSize by remember { mutableFloatStateOf(0.012f) }
    // blur tool (stage 5B): face rects + manual brush, 0..1 coordinates
    var faceRects by remember { mutableStateOf<List<Rect>>(emptyList()) }
    var faceSel by remember { mutableStateOf<Set<Int>>(emptySet()) }
    var facesChecked by remember { mutableStateOf(false) }
    var blurMode by remember { mutableIntStateOf(0) }            // 0 faces, 1 manual brush
    val blurStrokes = remember { mutableStateListOf<BlurStroke>() }
    var blurStrength by remember { mutableFloatStateOf(0.6f) }
    var brushSize by remember { mutableFloatStateOf(0.09f) }
    var blurTick by remember { mutableIntStateOf(0) }
    var blurPreview by remember { mutableStateOf<Bitmap?>(null) }
    val blurActive = faceSel.isNotEmpty() || blurStrokes.isNotEmpty()
    var saving by remember { mutableStateOf(false) }
    var saveMenu by remember { mutableStateOf(false) }
    var confirmExit by remember { mutableStateOf(false) }
    val changed = history.isNotEmpty() || bright != 0f || contrast != 0f || sat != 0f || warmth != 0f || filter != 0 || strokes.isNotEmpty() || blurActive || crop != Rect(0f, 0f, 1f, 1f)

    LaunchedEffect(m.id) {
        base = withContext(Dispatchers.IO) {
            try {
                ImageDecoder.decodeBitmap(ImageDecoder.createSource(ctx.contentResolver, m.uri)) { dec, info, _ ->
                    val sc = 3000f / max(info.size.width, info.size.height)
                    if (sc < 1f) dec.setTargetSize((info.size.width * sc).roundToInt(), (info.size.height * sc).roundToInt())
                    dec.allocator = ImageDecoder.ALLOCATOR_SOFTWARE; dec.isMutableRequired = false
                }
            } catch (e: Exception) { null }
        }
        if (base == null) { toast(ctx, "לא ניתן לפתוח את התמונה לעריכה"); act.back() }
    }
    BackHandler { if (changed) confirmExit = true else act.back() }

    fun clearBlur() {
        faceRects = emptyList(); faceSel = emptySet(); facesChecked = false
        blurStrokes.clear(); blurPreview = null
    }

    fun geometry(rot: Float, flip: Boolean) {
        val b = base ?: return
        history += b
        val mx = Matrix(); mx.postRotate(rot); if (flip) mx.postScale(-1f, 1f)
        base = Bitmap.createBitmap(b, 0, 0, b.width, b.height, mx, true)
        crop = Rect(0f, 0f, 1f, 1f); strokes.clear(); clearBlur()
    }
    fun applyCrop() {
        val b = base ?: return
        if (crop == Rect(0f, 0f, 1f, 1f)) return
        history += b
        val l = (crop.left * b.width).toInt(); val t = (crop.top * b.height).toInt()
        val w = ((crop.right - crop.left) * b.width).toInt().coerceAtLeast(8); val h = ((crop.bottom - crop.top) * b.height).toInt().coerceAtLeast(8)
        base = Bitmap.createBitmap(b, l, t, min(w, b.width - l), min(h, b.height - t))
        crop = Rect(0f, 0f, 1f, 1f); strokes.clear(); clearBlur()
    }
    fun cropToRatio(r: Float?) {
        val b = base ?: return
        if (r == null) { crop = Rect(0f, 0f, 1f, 1f); return }
        val imgR = b.width.toFloat() / b.height
        crop = if (imgR > r) { val w = r / imgR; Rect((1 - w) / 2, 0f, (1 + w) / 2, 1f) } else { val h = imgR / r; Rect(0f, (1 - h) / 2, 1f, (1 + h) / 2) }
    }

    /** Entering the blur tool: detect faces on the phone, select them all. */
    fun enterBlur() {
        val b = base ?: return
        if (facesChecked) return
        facesChecked = true
        scope.launch {
            val rects = withContext(Dispatchers.IO) { detectFaceRects(b) }
            faceRects = rects
            faceSel = rects.indices.toSet()
            if (rects.isEmpty()) toast(ctx, "לא זוהו פנים בתמונה — אפשר לטשטש ידנית במברשת")
        }
    }

    // live preview of the pixelation while the blur tool is open
    LaunchedEffect(tool, base, faceSel, blurStrokes.size, blurStrength, blurTick) {
        val b = base
        blurPreview = if (tool == 4 && b != null && blurActive) withContext(Dispatchers.IO) {
            try { blurredBitmap(b, faceRects.filterIndexed { i, _ -> i in faceSel }, blurStrokes.toList(), blurStrength) }
            catch (_: Exception) { null }
        } else null
    }

    /** Final picture: geometry + crop + colours + blur + drawing */
    fun render(): Bitmap {
        val b0 = base!!
        val l = (crop.left * b0.width).toInt(); val t = (crop.top * b0.height).toInt()
        val b = if (crop == Rect(0f, 0f, 1f, 1f)) b0
            else Bitmap.createBitmap(b0, l, t, ((crop.right - crop.left) * b0.width).toInt().coerceIn(8, b0.width - l), ((crop.bottom - crop.top) * b0.height).toInt().coerceIn(8, b0.height - t))
        val out = Bitmap.createBitmap(b.width, b.height, Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(out)
        c.drawBitmap(b, 0f, 0f, Paint(Paint.FILTER_BITMAP_FLAG).apply { colorFilter = ColorMatrixColorFilter(colorMatrix(bright, contrast, sat, warmth, filter)) })
        if (blurActive) {
            // blur coordinates are in the uncropped picture; crop is applied
            // before entering the blur tool, and cropping later clears blur
            val blurred = blurredBitmap(out, faceRects.filterIndexed { i, _ -> i in faceSel }, blurStrokes.toList(), blurStrength)
            if (blurred !== out) { c.drawBitmap(blurred, 0f, 0f, null); blurred.recycle() }
        }
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
        for (st in strokes) {
            p.color = st.color; p.strokeWidth = st.width * out.width
            val path = android.graphics.Path()
            st.pts.forEachIndexed { i, o -> val x = o.x * out.width; val y = o.y * out.height; if (i == 0) path.moveTo(x, y) else path.lineTo(x, y) }
            c.drawPath(path, p)
        }
        return out
    }

    // replacing the original needs Android's approval
    var pendingReplace by remember { mutableStateOf<Bitmap?>(null) }
    val writeLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { r ->
        val bmp = pendingReplace; pendingReplace = null
        if (r.resultCode == android.app.Activity.RESULT_OK && bmp != null) scope.launch {
            val ok = withContext(Dispatchers.IO) {
                try {
                    ctx.contentResolver.openOutputStream(m.uri, "wt")?.use { bmp.compress(Bitmap.CompressFormat.JPEG, 95, it) }; true
                } catch (e: Exception) { false }
            }
            saving = false
            toast(ctx, if (ok) "התמונה המקורית עודכנה" else "לא ניתן לשמור")
            if (ok) { act.reload(); act.back() }
        } else saving = false
    }

    fun saveCopy() {
        saving = true
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                try {
                    val bmp = render()
                    val name = m.name.substringBeforeLast('.') + "_ערוך_" + System.currentTimeMillis() % 100000 + ".jpg"
                    val v = ContentValues().apply {
                        put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                        put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
                        put(MediaStore.MediaColumns.RELATIVE_PATH, m.path.ifBlank { "Pictures/" }.let { if (it.startsWith("Android", true)) "Pictures/Edited/" else it })
                        put(MediaStore.MediaColumns.DATE_TAKEN, m.date)
                        put(MediaStore.MediaColumns.IS_PENDING, 1)
                    }
                    val uri = ctx.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v) ?: return@withContext false
                    ctx.contentResolver.openOutputStream(uri)?.use { bmp.compress(Bitmap.CompressFormat.JPEG, 95, it) }
                    ctx.contentResolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
                    true
                } catch (e: Exception) { false }
            }
            saving = false
            toast(ctx, if (ok) "נשמר עותק ערוך ליד המקור" else "לא ניתן לשמור")
            if (ok) { act.reload(); act.back() }
        }
    }

    fun replaceOriginal() {
        saving = true
        scope.launch {
            val bmp = withContext(Dispatchers.IO) { try { render() } catch (e: Exception) { null } }
            if (bmp == null) { saving = false; toast(ctx, "לא ניתן לשמור"); return@launch }
            pendingReplace = bmp
            try {
                val pi = MediaStore.createWriteRequest(ctx.contentResolver, listOf(m.uri))
                writeLauncher.launch(IntentSenderRequest.Builder(pi.intentSender).build())
            } catch (e: Exception) { saving = false; toast(ctx, "לא ניתן להחליף את המקור") }
        }
    }

    Column(Modifier.fillMaxSize().background(Color(0xFF111111)).statusBarsPadding().navigationBarsPadding()) {
        // top bar
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { if (changed) confirmExit = true else act.back() }) { Icon(Icons.Filled.Close, "סגירה", tint = Color.White) }
            TextButton(enabled = history.isNotEmpty(), onClick = { base = history.removeAt(history.lastIndex); crop = Rect(0f, 0f, 1f, 1f) }) { Text("↶ ביטול", color = if (history.isNotEmpty()) Color.White else Color.Gray) }
            TextButton(enabled = changed, onClick = {
                history.firstOrNull()?.let { base = it }; history.clear()
                bright = 0f; contrast = 0f; sat = 0f; warmth = 0f; filter = 0; strokes.clear(); clearBlur(); crop = Rect(0f, 0f, 1f, 1f)
            }) { Text("איפוס", color = if (changed) Color.White else Color.Gray) }
            Spacer(Modifier.weight(1f))
            Box {
                Button(enabled = changed && !saving && base != null, onClick = { saveMenu = true }) { Text(if (saving) "שומר…" else "שמירה") }
                DropdownMenu(saveMenu, { saveMenu = false }) {
                    DropdownMenuItem({ Text("שמירה כעותק חדש") }, { saveMenu = false; saveCopy() })
                    // with blur the original must stay untouched — copy only
                    if (!blurActive) DropdownMenuItem({ Text("החלפת התמונה המקורית") }, { saveMenu = false; replaceOriginal() })
                }
            }
        }

        // picture
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(12.dp), contentAlignment = Alignment.Center) {
            val b = base
            if (b == null) { Text("טוען…", color = Color.White); return@BoxWithConstraints }
            val density = LocalDensity.current
            val boxW = with(density) { maxWidth.toPx() }; val boxH = with(density) { maxHeight.toPx() }
            val sc = min(boxW / b.width, boxH / b.height)
            val w = b.width * sc; val h = b.height * sc
            val wDp = with(density) { w.toDp() }; val hDp = with(density) { h.toDp() }
            val cm = remember(bright, contrast, sat, warmth, filter) { androidx.compose.ui.graphics.ColorMatrix(colorMatrix(bright, contrast, sat, warmth, filter).array) }
            Box(Modifier.size(wDp, hDp)) {
                Image((if (tool == 4) blurPreview else null)?.asImageBitmap() ?: b.asImageBitmap(), null, contentScale = ContentScale.FillBounds, colorFilter = ColorFilter.colorMatrix(cm), modifier = Modifier.fillMaxSize())
                // drawing layer
                Canvas(Modifier.fillMaxSize().then(if (tool == 3) Modifier.pointerInput(penColor, penSize) {
                    detectDragGestures(
                        onDragStart = { o -> strokes += Stroke2(penColor.toArgb(), penSize, listOf(Offset(o.x / w, o.y / h))) },
                        onDrag = { ch, _ ->
                            val last = strokes.lastOrNull() ?: return@detectDragGestures
                            strokes[strokes.lastIndex] = last.copy(pts = last.pts + Offset(ch.position.x / w, ch.position.y / h))
                        },
                    )
                } else Modifier)) {
                    for (st in strokes) {
                        val path = Path()
                        st.pts.forEachIndexed { i, o -> if (i == 0) path.moveTo(o.x * size.width, o.y * size.height) else path.lineTo(o.x * size.width, o.y * size.height) }
                        drawPath(path, Color(st.color), style = Stroke(width = st.width * size.width, cap = StrokeCap.Round, join = StrokeJoin.Round))
                    }
                }
                // blur layer: face boxes to tap, or a manual brush
                if (tool == 4) Canvas(Modifier.fillMaxSize().then(
                    if (blurMode == 0) Modifier.pointerInput(faceRects) {
                        detectTapGestures { o ->
                            val idx = faceRects.indexOfFirst { r ->
                                o.x in (r.left * w)..(r.right * w) && o.y in (r.top * h)..(r.bottom * h)
                            }
                            if (idx >= 0) faceSel = if (idx in faceSel) faceSel - idx else faceSel + idx
                        }
                    } else Modifier.pointerInput(brushSize) {
                        detectDragGestures(
                            onDragStart = { o -> blurStrokes += BlurStroke(brushSize, listOf(Offset(o.x / w, o.y / h))) },
                            onDrag = { ch, _ ->
                                val last = blurStrokes.lastOrNull() ?: return@detectDragGestures
                                blurStrokes[blurStrokes.lastIndex] = last.copy(pts = last.pts + Offset(ch.position.x / w, ch.position.y / h))
                            },
                            onDragEnd = { blurTick++ },
                        )
                    }
                )) {
                    faceRects.forEachIndexed { i, r ->
                        val sel = i in faceSel
                        drawRect(
                            if (sel) Color(0xFF4CAF50) else Color(0xFFBBBBBB),
                            Offset(r.left * size.width, r.top * size.height),
                            Size(r.width * size.width, r.height * size.height),
                            style = Stroke(if (sel) 3f else 2f),
                        )
                    }
                    if (blurMode == 1) for (st in blurStrokes) {
                        val path = Path()
                        st.pts.forEachIndexed { i, o -> if (i == 0) path.moveTo(o.x * size.width, o.y * size.height) else path.lineTo(o.x * size.width, o.y * size.height) }
                        drawPath(path, Color(0x66FFFFFF), style = Stroke(width = st.width * size.width, cap = StrokeCap.Round, join = StrokeJoin.Round))
                    }
                }
                // crop frame
                if (tool == 0) Canvas(Modifier.fillMaxSize().pointerInput(Unit) {
                    var mode = -1   // 0..3 corners, 4 move
                    detectDragGestures(
                        onDragStart = { o ->
                            val r = Rect(crop.left * w, crop.top * h, crop.right * w, crop.bottom * h)
                            val corners = listOf(r.topLeft, r.topRight, r.bottomLeft, r.bottomRight)
                            val near = corners.withIndex().minByOrNull { (it.value - o).getDistance() }!!
                            mode = if ((near.value - o).getDistance() < 70f) near.index else if (r.contains(o)) 4 else -1
                        },
                        onDrag = { ch, d ->
                            val dx = d.x / w; val dy = d.y / h
                            var (l, t, r, bt) = listOf(crop.left, crop.top, crop.right, crop.bottom)
                            when (mode) {
                                0 -> { l += dx; t += dy }
                                1 -> { r += dx; t += dy }
                                2 -> { l += dx; bt += dy }
                                3 -> { r += dx; bt += dy }
                                4 -> { val mx = dx.coerceIn(-l, 1 - r); val my = dy.coerceIn(-t, 1 - bt); l += mx; r += mx; t += my; bt += my }
                            }
                            l = l.coerceIn(0f, r - 0.08f); t = t.coerceIn(0f, bt - 0.08f); r = r.coerceIn(l + 0.08f, 1f); bt = bt.coerceIn(t + 0.08f, 1f)
                            crop = Rect(l, t, r, bt); ch.consume()
                        },
                    )
                }) {
                    val r = Rect(crop.left * size.width, crop.top * size.height, crop.right * size.width, crop.bottom * size.height)
                    val shade = Color(0x99000000)
                    drawRect(shade, Offset.Zero, Size(size.width, r.top))
                    drawRect(shade, Offset(0f, r.bottom), Size(size.width, size.height - r.bottom))
                    drawRect(shade, Offset(0f, r.top), Size(r.left, r.height))
                    drawRect(shade, Offset(r.right, r.top), Size(size.width - r.right, r.height))
                    drawRect(Color.White, r.topLeft, r.size, style = Stroke(2f))
                    for (i in 1..2) {
                        drawLine(Color(0x88FFFFFF), Offset(r.left + r.width * i / 3, r.top), Offset(r.left + r.width * i / 3, r.bottom), 1f)
                        drawLine(Color(0x88FFFFFF), Offset(r.left, r.top + r.height * i / 3), Offset(r.right, r.top + r.height * i / 3), 1f)
                    }
                    listOf(r.topLeft, r.topRight, r.bottomLeft, r.bottomRight).forEach { drawCircle(Color.White, 14f, it) }
                }
            }
        }

        // tool panel
        Column(Modifier.fillMaxWidth().background(Color(0xFF1C1C1E)).padding(horizontal = 12.dp, vertical = 8.dp)) {
            when (tool) {
                0 -> {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        EdBtn("⟲ סיבוב") { geometry(-90f, false) }
                        EdBtn("⟳ סיבוב") { geometry(90f, false) }
                        EdBtn("⇋ היפוך") { geometry(0f, true) }
                        EdBtn("חופשי") { cropToRatio(null) }
                        EdBtn("1:1") { cropToRatio(1f) }
                        EdBtn("4:3") { cropToRatio(4f / 3f) }
                        EdBtn("16:9") { cropToRatio(16f / 9f) }
                        EdBtn("3:4") { cropToRatio(3f / 4f) }
                    }
                    Spacer(Modifier.height(6.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("גרור את הפינות כדי לחתוך", color = Color(0xFFAAAAAA), fontSize = 12.sp, modifier = Modifier.weight(1f))
                        TextButton(enabled = crop != Rect(0f, 0f, 1f, 1f), onClick = { applyCrop() }) { Text("✓ חיתוך") }
                    }
                }
                1 -> {
                    EdSlider("בהירות", bright) { bright = it }
                    EdSlider("ניגודיות", contrast) { contrast = it }
                    EdSlider("רוויה", sat) { sat = it }
                    EdSlider("חום", warmth) { warmth = it }
                }
                2 -> Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val b = base
                    filters.forEachIndexed { i, name ->
                        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.clickable { filter = i }) {
                            Box(Modifier.size(64.dp).clip(RoundedCornerShape(10.dp)).border(if (filter == i) 3.dp else 0.dp, Color.White, RoundedCornerShape(10.dp))) {
                                if (b != null) {
                                    val thumb = remember(b) { Bitmap.createScaledBitmap(b, 160, (160f * b.height / b.width).toInt().coerceAtLeast(1), true).asImageBitmap() }
                                    Image(thumb, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize(),
                                        colorFilter = ColorFilter.colorMatrix(androidx.compose.ui.graphics.ColorMatrix(colorMatrix(0f, 0f, 0f, 0f, i).array)))
                                }
                            }
                            Text(name, color = Color.White, fontSize = 11.sp, modifier = Modifier.padding(top = 3.dp))
                        }
                    }
                }
                4 -> {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        EdBtn(if (blurMode == 0) "🫥 פנים אוטומטי ✓" else "🫥 פנים אוטומטי") { blurMode = 0 }
                        EdBtn(if (blurMode == 1) "🖌️ מברשת ידנית ✓" else "🖌️ מברשת ידנית") { blurMode = 1 }
                        Spacer(Modifier.weight(1f))
                        if (blurMode == 0 && faceRects.isNotEmpty()) {
                            TextButton(onClick = { faceSel = faceRects.indices.toSet() }) { Text("בחר הכל") }
                            TextButton(onClick = { faceSel = emptySet() }) { Text("נקה") }
                        }
                        if (blurMode == 1) TextButton(enabled = blurStrokes.isNotEmpty(),
                            onClick = { blurStrokes.removeAt(blurStrokes.lastIndex); blurTick++ }) { Text("↶ משיכה אחרונה") }
                    }
                    Text(
                        when {
                            blurMode == 1 -> "גרור אצבע על האזור הרגיש (לוחית, מסמך, פנים) כדי לטשטש אותו"
                            !facesChecked -> "מזהה פנים בטלפון…"
                            faceRects.isEmpty() -> "לא זוהו פנים בתמונה — אפשר לטשטש ידנית במברשת"
                            else -> "זוהו ${faceRects.size} פנים · נבחרו ${faceSel.size} לטשטוש · לחיצה על פנים בוחרת או מבטלת"
                        },
                        color = Color(0xFFAAAAAA), fontSize = 12.sp,
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("עוצמה", color = Color.White, fontSize = 13.sp, modifier = Modifier.width(48.dp))
                        Slider(blurStrength, { blurStrength = it }, valueRange = 0f..1f, modifier = Modifier.weight(1f))
                    }
                    if (blurMode == 1) Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("מברשת", color = Color.White, fontSize = 13.sp, modifier = Modifier.width(48.dp))
                        Slider(brushSize, { brushSize = it }, valueRange = 0.03f..0.22f, modifier = Modifier.weight(1f))
                    }
                    Text("השמירה כעותק חדש בלבד — התמונה המקורית לא נדרסת", color = Color(0xFFAAAAAA), fontSize = 12.sp)
                }
                else -> {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        listOf(Color.Red, Color(0xFFFFC107), Color(0xFF4CAF50), Color(0xFF2196F3), Color.White, Color.Black).forEach { c ->
                            Box(Modifier.size(30.dp).clip(CircleShape).background(c).border(if (penColor == c) 3.dp else 1.dp, if (penColor == c) Color.White else Color.Gray, CircleShape).clickable { penColor = c })
                        }
                        Spacer(Modifier.weight(1f))
                        TextButton(enabled = strokes.isNotEmpty(), onClick = { strokes.removeAt(strokes.lastIndex) }) { Text("↶ קו אחרון") }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("עובי", color = Color.White, fontSize = 13.sp, modifier = Modifier.width(48.dp))
                        Slider(penSize, { penSize = it }, valueRange = 0.004f..0.04f, modifier = Modifier.weight(1f))
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                listOf("✂️ חיתוך" to 0, "🎚️ התאמות" to 1, "🎨 פילטרים" to 2, "✏️ ציור" to 3, "🫥 טשטוש" to 4).forEach { (t, i) ->
                    Text(t, color = if (tool == i) Color.White else Color(0xFF999999), fontSize = 13.sp, fontWeight = if (tool == i) FontWeight.Bold else FontWeight.Normal,
                        modifier = Modifier.clip(RoundedCornerShape(10.dp)).clickable { if (tool == 0 && i != 0) applyCrop(); tool = i; if (i == 4) enterBlur() }.padding(horizontal = 6.dp, vertical = 8.dp))
                }
            }
        }
    }
    if (confirmExit) ConfirmDialog("לצאת בלי לשמור?", "השינויים שעשית יימחקו.", "יציאה", onDismiss = { confirmExit = false }) { confirmExit = false; act.back() }
}

@Composable
private fun EdBtn(t: String, onClick: () -> Unit) {
    Text(t, color = Color.White, fontSize = 14.sp, modifier = Modifier.clip(RoundedCornerShape(16.dp)).background(Color(0xFF2C2C2E)).clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 8.dp))
}

@Composable
private fun EdSlider(label: String, v: Float, onChange: (Float) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = Color.White, fontSize = 13.sp, modifier = Modifier.width(64.dp))
        Slider(v, onChange, valueRange = -100f..100f, modifier = Modifier.weight(1f))
        Text("${v.roundToInt()}", color = Color(0xFFAAAAAA), fontSize = 12.sp, modifier = Modifier.width(36.dp).offset(x = 4.dp))
    }
}
