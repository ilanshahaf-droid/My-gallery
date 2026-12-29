package com.ilan.gallery

import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenu
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.drawable.toBitmap
import androidx.compose.foundation.Image
import androidx.compose.ui.draw.shadow
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.text.format.Formatter
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import coil3.compose.AsyncImage
import coil3.compose.SubcomposeAsyncImage
import coil3.request.ImageRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt

val he: Locale = Locale("he")
val AppScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

val Muted: Color @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.onSurfaceVariant
val CardBg: Color @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.surface
val Placeholder: Color @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.surfaceVariant
val Danger = Color(0xFFD93A3A)

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    val dark = when (Prefs.theme) { 1 -> false; 2 -> true; else -> isSystemInDarkTheme() }
    val accent = Accents.getOrElse(Prefs.accent) { Accents[0] }
    val scheme = if (dark) darkColorScheme(
        primary = accent, onPrimary = Color.White,
        background = Color(0xFF111318), surface = Color(0xFF1C1E25), surfaceVariant = Color(0xFF2A2D36),
        onBackground = Color(0xFFE6E7EC), onSurface = Color(0xFFE6E7EC), onSurfaceVariant = Color(0xFFA2A7B6),
        secondaryContainer = accent.copy(alpha = 0.30f), onSecondaryContainer = Color.White,
        surfaceContainer = Color(0xFF1C1E25),
    ) else lightColorScheme(
        primary = accent, onPrimary = Color.White,
        background = Color(0xFFF6F7FB), surface = Color.White, surfaceVariant = Color(0xFFE4E6EE),
        onSurfaceVariant = Color(0xFF6B7080),
        secondaryContainer = accent.copy(alpha = 0.16f), onSecondaryContainer = Color(0xFF1B1F2E),
        surfaceContainer = Color.White,
    )
    val ctx = LocalContext.current
    LaunchedEffect(dark) {
        val t = android.graphics.Color.TRANSPARENT
        (ctx as? ComponentActivity)?.enableEdgeToEdge(
            statusBarStyle = if (dark) SystemBarStyle.dark(t) else SystemBarStyle.light(t, t),
            navigationBarStyle = if (dark) SystemBarStyle.dark(t) else SystemBarStyle.light(t, t),
        )
        (ctx as? Activity)?.window?.decorView?.setBackgroundColor(scheme.background.toArgb())
    }
    MaterialTheme(colorScheme = scheme) {
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) { content() }
    }
}

fun toast(ctx: Context, s: String) = Toast.makeText(ctx, s, Toast.LENGTH_SHORT).show()

fun fmtSize(ctx: Context, b: Long): String = Formatter.formatShortFileSize(ctx, b)
fun fmtDate(ms: Long): String = SimpleDateFormat("d בMMMM yyyy, HH:mm", he).format(Date(ms))
fun fmtDay(ms: Long): String = SimpleDateFormat("d/M/yy", he).format(Date(ms))
fun monthLabel(ms: Long): String = SimpleDateFormat("LLLL yyyy", he).format(Date(ms))
fun fmtNum(n: Int): String = String.format(he, "%,d", n)
fun fmtDuration(ms: Long): String {
    val s = ms / 1000
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, (s / 60) % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}

fun dayLabel(ms: Long): String {
    val c = Calendar.getInstance()
    val nowY = c.get(Calendar.YEAR); val nowD = c.get(Calendar.DAY_OF_YEAR)
    c.timeInMillis = ms
    val y = c.get(Calendar.YEAR); val d = c.get(Calendar.DAY_OF_YEAR)
    if (y == nowY && d == nowD) return "היום"
    val yc = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, -1) }
    if (y == yc.get(Calendar.YEAR) && d == yc.get(Calendar.DAY_OF_YEAR)) return "אתמול"
    return SimpleDateFormat(if (y == nowY) "EEEE, d בMMMM" else "EEEE, d בMMMM yyyy", he).format(Date(ms))
}

// ───────────────────────── sharing & connections ─────────────────────────

fun fileUri(ctx: Context, f: File): Uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", f)

private fun shareDir(ctx: Context): File = File(ctx.cacheDir, "share").apply {
    mkdirs()
    listFiles()?.forEach { if (System.currentTimeMillis() - it.lastModified() > 3_600_000) it.deleteRecursively() }
}

/** Smaller JPEG copy for sharing (max 1920px, no location data) */
internal fun reducedCopy(ctx: Context, m: MediaItem): File {
    val bmp = ImageDecoder.decodeBitmap(ImageDecoder.createSource(ctx.contentResolver, m.uri)) { dec, info, _ ->
        val w = info.size.width; val h = info.size.height
        val s = 1920f / max(w, h)
        if (s < 1f) dec.setTargetSize((w * s).roundToInt().coerceAtLeast(1), (h * s).roundToInt().coerceAtLeast(1))
        dec.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
    }
    val out = File(shareDir(ctx), m.name.substringBeforeLast('.').ifBlank { "photo" } + "_" + m.id + ".jpg")
    out.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 85, it) }
    bmp.recycle()
    return out
}

fun quickTarget(ctx: Context): Pair<String, String>? =
    QuickTargets.getOrNull(Prefs.quickTarget)?.takeIf { it.second.isNotEmpty() && isInstalled(ctx, it.second) }

fun sendUris(ctx: Context, uris: ArrayList<Uri>, mime: String, pkg: String?) {
    if (uris.isEmpty()) return
    val i = if (uris.size == 1) Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0])
    else Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
    i.type = mime
    i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    try {
        if (pkg != null) ctx.startActivity(i.setPackage(pkg).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        else ctx.startActivity(Intent.createChooser(i, "שיתוף"))
    } catch (e: Exception) { toast(ctx, "לא ניתן לשתף") }
}

fun shareMedia(ctx: Context, items: List<MediaItem>, pkg: String? = null) {
    if (items.isEmpty()) return
    val mime = when { items.all { !it.isVideo } -> "image/*"; items.all { it.isVideo } -> "video/*"; else -> "*/*" }
    if (!Prefs.shareReduced || items.all { it.isVideo }) {
        sendUris(ctx, ArrayList(items.map { it.uri }), mime, pkg); return
    }
    if (items.size > 3) toast(ctx, "מכין ${items.size} תמונות לשיתוף…")
    AppScope.launch {
        val uris = withContext(Dispatchers.IO) {
            ArrayList(items.map { m ->
                if (m.isVideo || m.mime == "image/gif") m.uri
                else try { fileUri(ctx, reducedCopy(ctx, m)) } catch (e: Exception) { m.uri }
            })
        }
        sendUris(ctx, uris, mime, pkg)
    }
}

/** Opens one photo/video in another app: view, edit, or "set as" (wallpaper / contact photo) */
fun openMediaWith(ctx: Context, m: MediaItem, action: String, chooser: Boolean = false) {
    val i = Intent(action).setDataAndType(m.uri, m.mime.ifBlank { if (m.isVideo) "video/*" else "image/*" })
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
    if (action == Intent.ACTION_ATTACH_DATA) i.putExtra("mimeType", m.mime)
    // preferred photo editor from the settings
    if (!chooser && action == Intent.ACTION_EDIT && Prefs.gEditorPkg.isNotEmpty() && isInstalled(ctx, Prefs.gEditorPkg)) {
        try { ctx.startActivity(i.setPackage(Prefs.gEditorPkg)); return } catch (_: Exception) { i.setPackage(null) }
    }
    val title = when (action) { Intent.ACTION_EDIT -> "עריכה באמצעות"; Intent.ACTION_ATTACH_DATA -> "הגדרה בתור"; else -> "פתיחה באמצעות" }
    try { ctx.startActivity(Intent.createChooser(i, title)) } catch (e: Exception) { toast(ctx, "אין אפליקציה מתאימה") }
}

// ───────────────────────── common pieces ─────────────────────────

@Composable
fun TopBar(title: String, subtitle: String? = null, onBack: (() -> Unit)? = null, actions: @Composable () -> Unit = {}) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(start = 8.dp, end = 4.dp, top = 6.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null) IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "חזרה") }
        else Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = if (onBack == null) 26.sp else 21.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle != null) Text(subtitle, fontSize = 13.sp, color = Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        actions()
    }
}

@Composable
fun NameDialog(title: String, initial: String = "", ok: String = "שמירה", onDismiss: () -> Unit, onOk: (String) -> Unit) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { OutlinedTextField(text, { text = it }, singleLine = true, modifier = Modifier.fillMaxWidth()) },
        confirmButton = { TextButton(onClick = { if (text.isNotBlank()) onOk(text.trim()) }, enabled = text.isNotBlank()) { Text(ok) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("ביטול") } },
    )
}


/** Stage 3: explain a permission in Hebrew before the system request appears */
@Composable
fun PermExplainDialog(title: String, body: String, onDismiss: () -> Unit, onContinue: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(body) },
        confirmButton = { TextButton(onClick = onContinue) { Text("המשך") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("לא עכשיו") } },
    )
}

@Composable
fun ConfirmDialog(title: String, body: String, ok: String, onDismiss: () -> Unit, onOk: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(body) },
        confirmButton = { TextButton(onClick = onOk) { Text(ok, color = Danger) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("ביטול") } },
    )
}

/** Choose an album (or create one) and add the given photos to it */
@Composable
fun AddToAlbumDialog(ids: Collection<Long>, onDone: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var creating by remember { mutableStateOf(false) }
    fun addTo(albumId: Long, name: String) {
        Db.get(ctx).addToAlbum(albumId, ids)
        scope.launch { Repo.reloadAlbums(ctx) }
        toast(ctx, "${fmtNum(ids.size)} פריטים נוספו ל\"$name\"")
        onDone()
    }
    if (creating) {
        NameDialog("אלבום חדש", ok = "יצירה", onDismiss = { creating = false }) { name ->
            addTo(Db.get(ctx).createAlbum(name), name)
        }
        return
    }
    AlertDialog(
        onDismissRequest = onDone,
        title = { Text("הוספה לאלבום") },
        text = {
            LazyColumn(Modifier.heightIn(max = 360.dp)) {
                item {
                    Text("＋  אלבום חדש", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold,
                        modifier = Modifier.fillMaxWidth().clickable { creating = true }.padding(vertical = 14.dp))
                    HorizontalDivider()
                }
                items(Repo.albums, key = { it.id }) { a ->
                    Row(Modifier.fillMaxWidth().clickable { addTo(a.id, a.name) }.padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Thumb(a.itemIds.firstNotNullOfOrNull { Repo.byId[it] }, Modifier.size(44.dp).clip(RoundedCornerShape(8.dp)))
                        Spacer(Modifier.width(12.dp))
                        Column {
                            Text(a.name, fontWeight = FontWeight.Medium)
                            Text("${a.itemIds.size} פריטים", fontSize = 12.sp, color = Muted)
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDone) { Text("ביטול") } },
    )
}

/** Clear marker for a MediaStore row whose file is missing/corrupt,
 *  instead of an anonymous grey square. */
@Composable
fun UnreadableMark(m: MediaItem, modifier: Modifier = Modifier) {
    Column(
        modifier.background(Placeholder).padding(6.dp),
        verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("⚠️", fontSize = 22.sp)
        Text("לא קריא", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Muted)
        if (m.name.isNotBlank()) Text(m.name, fontSize = 10.sp, color = Muted,
            maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}

@Composable
fun Thumb(m: MediaItem?, modifier: Modifier) {
    Box(modifier.background(Placeholder)) {
        if (m != null) {
            if (m.unreadable) UnreadableMark(m, Modifier.fillMaxSize())
            else SubcomposeAsyncImage(
                model = ImageRequest.Builder(LocalContext.current).data(m.uri).size(360).build(),
                contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize(),
                error = { UnreadableMark(m, Modifier.fillMaxSize()) },
            )
        }
    }
}

// ───────────────────────── photo grid ─────────────────────────

private sealed class GridEntry {
    data class Header(val key: String, val label: String, val big: Boolean, val ids: List<Long>) : GridEntry()
    data class Cell(val item: MediaItem, val index: Int) : GridEntry()
}

private fun buildEntries(items: List<MediaItem>, group: Int): List<GridEntry> {
    val out = ArrayList<GridEntry>(items.size + 64)
    if (group == 2) { items.forEachIndexed { i, m -> out += GridEntry.Cell(m, i) }; return out }
    val cal = Calendar.getInstance()
    // header keys must be unique even when the list is not sorted by date (e.g. by size)
    val used = HashMap<String, Int>()
    fun uniq(k: String): String { val n = used.getOrDefault(k, 0); used[k] = n + 1; return if (n == 0) k else "$k#$n" }
    fun monthKey(ms: Long): Int { cal.timeInMillis = ms; return cal.get(Calendar.YEAR) * 100 + cal.get(Calendar.MONTH) }
    fun dayKey(ms: Long): Int { cal.timeInMillis = ms; return cal.get(Calendar.YEAR) * 1000 + cal.get(Calendar.DAY_OF_YEAR) }
    var i = 0
    while (i < items.size) {
        val mk = monthKey(items[i].date)
        var j = i
        while (j < items.size && monthKey(items[j].date) == mk) j++
        out += GridEntry.Header(uniq("m$mk"), monthLabel(items[i].date), true, items.subList(i, j).map { it.id })
        if (group == 0) {
            var d = i
            while (d < j) {
                val dk = dayKey(items[d].date)
                var e = d
                while (e < j && dayKey(items[e].date) == dk) e++
                out += GridEntry.Header(uniq("d$dk"), dayLabel(items[d].date), false, items.subList(d, e).map { it.id })
                for (k in d until e) out += GridEntry.Cell(items[k], k)
                d = e
            }
        } else for (k in i until j) out += GridEntry.Cell(items[k], k)
        i = j
    }
    return out
}

/** Column count that grows on wide screens (tablet / foldable / landscape)
 *  while keeping the user's chosen count on a portrait phone. */
@Composable
fun wideColumnCount(userCols: Int, cellDp: Int = 120): Int {
    val widthDp = LocalConfiguration.current.screenWidthDp
    if (widthDp < 600) return userCols
    return (widthDp / cellDp).coerceIn(userCols, 12)
}

/** Photo grid grouped by month / day, with long-press multi-select */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MediaGrid(
    items: List<MediaItem>,
    state: LazyGridState,
    selected: Set<Long>,
    onSelect: (Set<Long>) -> Unit,
    onOpen: (Int) -> Unit,
    modifier: Modifier = Modifier,
    empty: String = "אין כאן עדיין תמונות",
    grouped: Boolean = true,
) {
    val group = if (grouped) Prefs.gGroup else 2
    val entries = remember(items, group) { buildEntries(items, group) }
    val haptic = LocalHapticFeedback.current
    if (items.isEmpty()) {
        Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text(empty, color = Muted) }
        return
    }
    val selecting = selected.isNotEmpty()
    val shape = RoundedCornerShape(if (Prefs.gRound) 6.dp else 0.dp)
    LazyVerticalGrid(
        columns = GridCells.Fixed(wideColumnCount(Prefs.gCols)),
        state = state,
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 2.dp, end = 2.dp, bottom = 12.dp),
    ) {
        items(
            entries,
            key = { e -> if (e is GridEntry.Header) e.key else "c" + (e as GridEntry.Cell).item.id },
            span = { e -> if (e is GridEntry.Header) GridItemSpan(maxLineSpan) else GridItemSpan(1) },
            contentType = { e -> if (e is GridEntry.Header) 0 else 1 },
        ) { e ->
            when (e) {
                is GridEntry.Header -> {
                    val all = selecting && e.ids.all { it in selected }
                    val canSelect = selecting && Prefs.gHeaderSelect
                    Row(
                        Modifier.fillMaxWidth()
                            .then(if (canSelect) Modifier.clickable { onSelect(if (all) selected - e.ids.toSet() else selected + e.ids) } else Modifier)
                            .padding(start = 14.dp, end = 14.dp, top = if (e.big) 22.dp else 14.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            e.label, modifier = Modifier.weight(1f),
                            fontWeight = FontWeight.Bold,
                            fontSize = if (e.big) 21.sp else 16.sp,
                            color = if (e.big) MaterialTheme.colorScheme.onBackground else MaterialTheme.colorScheme.onBackground.copy(alpha = 0.8f),
                        )
                        if (canSelect) SelectDot(all, 20.dp)
                    }
                }
                is GridEntry.Cell -> {
                    val m = e.item
                    val sel = m.id in selected
                    Box(
                        Modifier.padding(1.dp).aspectRatio(1f).clip(shape)
                            .semantics {
                                contentDescription = (if (m.isVideo) "סרטון" else "תמונה") +
                                    ", ${fmtDate(m.date)}" + if (sel) ", נבחר" else ""
                            }
                            .combinedClickable(
                                onClick = {
                                    if (selecting) onSelect(if (sel) selected - m.id else selected + m.id)
                                    else onOpen(e.index)
                                },
                                onLongClick = {
                                    if (!selecting && Prefs.haptic) haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    onSelect(if (sel) selected - m.id else selected + m.id)
                                },
                            )
                    ) {
                        Thumb(m, Modifier.fillMaxSize().then(if (sel) Modifier.padding(8.dp).clip(RoundedCornerShape(6.dp)) else Modifier))
                        if (m.isVideo && Prefs.gShowDur) {
                            Row(Modifier.align(Alignment.BottomStart).padding(4.dp)
                                .background(Color(0x88000000), RoundedCornerShape(6.dp)).padding(horizontal = 4.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Filled.PlayArrow, null, tint = Color.White, modifier = Modifier.size(14.dp))
                                Text(fmtDuration(m.duration), color = Color.White, fontSize = 11.sp)
                            }
                        } else if (m.isVideo) {
                            Icon(Icons.Filled.PlayArrow, null, tint = Color.White, modifier = Modifier.align(Alignment.BottomStart).padding(4.dp).size(18.dp))
                        }
                        if (selecting) Box(Modifier.align(Alignment.TopEnd).padding(5.dp)) { SelectDot(sel, 22.dp) }
                    }
                }
            }
        }
    }
}

@Composable
fun SelectDot(on: Boolean, size: androidx.compose.ui.unit.Dp) {
    Box(
        Modifier.size(size).clip(CircleShape)
            .background(if (on) MaterialTheme.colorScheme.primary else Color(0x55000000))
            .border(1.5.dp, Color.White, CircleShape),
        contentAlignment = Alignment.Center,
    ) { if (on) Icon(Icons.Filled.Check, null, tint = Color.White, modifier = Modifier.size(size * 0.68f)) }
}

/** Shown instead of the title while items are selected: count (+size) on top, actions below */
@Composable
fun SelectionBar(count: Int, sizeText: String?, onClear: () -> Unit, onAll: (() -> Unit)?, pos: Int = Prefs.actPos, actions: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onClear) { Text("ביטול") }
            Column(Modifier.weight(1f)) {
                Text("נבחרו ${fmtNum(count)}", fontSize = 18.sp, fontWeight = FontWeight.Bold)
                if (sizeText != null) Text(sizeText, fontSize = 12.sp, color = Muted)
            }
            if (onAll != null) TextButton(onClick = onAll) { Text("בחירת הכל") }
        }
        if (pos == 0) ActionsRow(actions)
    }
    // "bottom" position: the actions are drawn by the host at the bottom of the screen
    if (pos == 1) {
        val mine = remember { Any() }
        SideEffect { BottomActions.owner = mine; BottomActions.content = actions }
        DisposableEffect(Unit) { onDispose { if (BottomActions.owner === mine) { BottomActions.content = null; BottomActions.owner = null } } }
    }
}

/** one line of labels; when there are many buttons the row scrolls sideways instead of squeezing them */
@Composable
fun ActionsRow(actions: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 4.dp, start = 4.dp, end = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterHorizontally)) { actions() }
}

object BottomActions {
    var content by mutableStateOf<(@Composable () -> Unit)?>(null)
    var owner: Any? = null
}

/** Bottom bar for the selection actions, when the user put them at the bottom */
@Composable
fun BottomActionsHost(modifier: Modifier) {
    val c = BottomActions.content ?: return
    // floating rounded bar, like Samsung's "My Files"
    Box(modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 14.dp, vertical = 10.dp)) {
        Box(Modifier.fillMaxWidth().shadow(10.dp, RoundedCornerShape(30.dp)).clip(RoundedCornerShape(30.dp))
            .background(MaterialTheme.colorScheme.surface).padding(vertical = 6.dp)) { ActionsRow(c) }
    }
}

@Composable
fun BarAction(emoji: String, label: String, enabled: Boolean = true, style: Int = 0, appIcon: String? = null, dark: Boolean = false, onClick: () -> Unit) {
    val size = when (Prefs.actSize) { 0 -> 20.dp; 2 -> 30.dp; else -> 24.dp }
    val textOnly = style == 2
    Column(
        Modifier.clip(RoundedCornerShape(12.dp)).clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 6.dp).widthIn(min = if (textOnly) 0.dp else 52.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        val ic = if (style == 0) iconFor(emoji) else null
        val ctx = LocalContext.current
        val appBmp = if (style == 0 && appIcon != null) remember(appIcon) {
            try { ctx.packageManager.getApplicationIcon(appIcon).toBitmap(96, 96).asImageBitmap() } catch (_: Exception) { null }
        } else null
        when {
            textOnly -> {}
            appBmp != null -> Image(appBmp, null, Modifier.size(size))
            ic != null -> Icon(ic, null, Modifier.size(size), tint = when {
                !enabled -> Muted
                emoji == "❤️" -> Color(0xFFE53935)
                dark -> Color.White
                else -> MaterialTheme.colorScheme.onBackground
            })
            else -> Text(emoji, fontSize = (size.value * 0.82f).sp, color = if (enabled) Color.Unspecified else Muted)
        }
        if (textOnly) { Text(label, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false,
            color = when { !enabled -> Muted; dark -> Color.White; else -> MaterialTheme.colorScheme.primary }, modifier = Modifier.padding(vertical = 8.dp)); return@Column }
        if (!Prefs.actLabels) return@Column
        Spacer(Modifier.height(3.dp))
        Text(label, fontSize = 11.sp, maxLines = 1, softWrap = false,
            color = when { !enabled -> Muted; dark -> Color.White; else -> MaterialTheme.colorScheme.onBackground })
    }
}

/** Quick-share button (e.g. WhatsApp) when one is set in the settings and installed */
@Composable
fun QuickShareAction(style: Int = 0, onShare: (String) -> Unit) {
    val ctx = LocalContext.current
    val t = quickTarget(ctx) ?: return
    val emoji = when (t.second) { "com.whatsapp" -> "🟢"; "com.google.android.gm" -> "✉️"; "com.microsoft.skydrive" -> "☁️"; else -> "📤" }
    BarAction(emoji, t.first, style = style, appIcon = t.second) { onShare(t.second) }
}


/** The app's emoji action names → clean outlined icons (emoji kept where there's no icon) */
fun iconFor(emoji: String): androidx.compose.ui.graphics.vector.ImageVector? = when (emoji) {
    "📤" -> AppIcons.Share
    "🗑️", "🗑" -> AppIcons.Delete
    "✏️" -> AppIcons.Edit
    "ℹ️" -> AppIcons.Info
    "📚" -> AppIcons.PhotoAlbum
    "☁️" -> AppIcons.Cloud
    "🔒" -> AppIcons.Lock
    "🔓" -> AppIcons.LockOpen
    "❤️" -> AppIcons.FavoriteFilled
    "🤍" -> AppIcons.FavoriteBorder
    "📅" -> AppIcons.Event
    "📄" -> AppIcons.Description
    "🗂️" -> AppIcons.EventNote
    "💝" -> AppIcons.VolunteerActivism
    "📌" -> AppIcons.PushPin
    "📋" -> AppIcons.ContentCopy
    "⋮" -> AppIcons.MoreVert
    "📂" -> AppIcons.DriveFileMove
    "📁" -> AppIcons.FolderCopy
    "✂️" -> AppIcons.ContentCut
    else -> null
}

/** Compact rounded chip (Samsung-style): tinted when selected, soft grey otherwise */
@Composable
fun SoftChip(label: String, selected: Boolean, count: Int? = null, leading: androidx.compose.ui.graphics.vector.ImageVector? = null, onClick: () -> Unit) {
    val bg = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)
    val fg = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
    Row(Modifier.height(36.dp).clip(RoundedCornerShape(18.dp)).background(bg).clickable(onClick = onClick).padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically) {
        if (leading != null) { Icon(leading, null, Modifier.size(18.dp), tint = fg); Spacer(Modifier.width(6.dp)) }
        Text(label, fontSize = 14.sp, color = fg, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal)
        if (count != null) { Spacer(Modifier.width(6.dp)); Text(fmtNum(count), fontSize = 12.sp, color = fg.copy(alpha = 0.7f)) }
    }
}


/** One action in a selection bar */
class ActItem(val key: String, val emoji: String, val label: String, val enabled: Boolean = true, val appIcon: String? = null, val onClick: () -> Unit)

/**
 * The actions in the user's order; the first [ActionSet.mainCount] are buttons in the bar,
 * the rest open from "עוד" (like Samsung's My Files). 0 = all buttons in the bar.
 */
@Composable
fun ActionItems(set: ActionSet, items: List<ActItem>, dark: Boolean = false) {
    val byKey = items.associateBy { it.key }
    val ordered = set.order().filter { it !in set.hidden() }.mapNotNull { byKey[it] }
    val n = set.mainCount()
    val main = if (n <= 0 || ordered.size <= n + 1) ordered else ordered.take(n)
    val more = ordered.drop(main.size)
    main.forEach { a -> BarAction(a.emoji, a.label, a.enabled, style = set.style(a.key), appIcon = a.appIcon, dark = dark, onClick = a.onClick) }
    if (more.isNotEmpty()) Box {
        var open by remember { mutableStateOf(false) }
        BarAction("⋮", "עוד", dark = dark) { open = true }
        DropdownMenu(open, { open = false }, shape = RoundedCornerShape(20.dp)) {
            more.forEach { a ->
                DropdownMenuItem(
                    text = { Text(a.label, fontSize = 16.sp) },
                    leadingIcon = { iconFor(a.emoji)?.let { Icon(it, null, Modifier.size(22.dp)) } ?: Text(a.emoji, fontSize = 18.sp) },
                    enabled = a.enabled,
                    onClick = { open = false; a.onClick() },
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 6.dp),
                )
            }
        }
    }
}

/** Choose a destination folder (for "move to folder" / "copy to folder") */
@Composable
fun FolderPickerDialog(title: String, onDismiss: () -> Unit, onPick: (java.io.File) -> Unit) {
    val ctx = LocalContext.current
    var path by remember { mutableStateOf(listOf(FileRepo.root)) }
    var newName by remember { mutableStateOf<String?>(null) }
    val dirs = remember(path, newName) { (path.last().listFiles()?.filter { it.isDirectory && !it.name.startsWith(".") } ?: emptyList()).sortedBy { it.name.lowercase() } }
    androidx.compose.ui.window.Dialog(onDismiss) {
        Column(Modifier.fillMaxWidth().heightIn(max = 560.dp).clip(RoundedCornerShape(24.dp)).background(MaterialTheme.colorScheme.surface).padding(vertical = 14.dp)) {
            Text(title, fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 20.dp))
            // where am I
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 8.dp)) {
                path.forEachIndexed { i, d ->
                    Text((if (i == 0) "אחסון פנימי" else d.name) + if (i < path.lastIndex) "  ›  " else "", fontSize = 13.sp,
                        color = if (i == path.lastIndex) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.primary,
                        modifier = Modifier.clickable { path = path.take(i + 1) })
                }
            }
            if (path.size == 1) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FileRepo.quick().forEach { q -> SoftChip("${q.emoji} ${q.title}", false) { path = listOf(FileRepo.root) + generateSequence(q.dir) { it.parentFile }.takeWhile { it != FileRepo.root && it.absolutePath.length > FileRepo.root.absolutePath.length }.toList().reversed() } }
            }
            androidx.compose.foundation.lazy.LazyColumn(Modifier.weight(1f, fill = false)) {
                if (dirs.isEmpty()) item { Text("אין כאן תיקיות", color = Muted, modifier = Modifier.padding(20.dp)) }
                items(dirs.size) { i ->
                    val d = dirs[i]
                    Row(Modifier.fillMaxWidth().clickable { path = path + d }.padding(horizontal = 20.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(AppIcons.FolderFilled, null, Modifier.size(24.dp), tint = Color(0xFFF5B400)); Spacer(Modifier.width(14.dp))
                        Text(d.name, fontSize = 16.sp, maxLines = 1)
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { newName = "" }) { Text("＋ תיקייה חדשה") }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onDismiss) { Text("ביטול") }
                Button(onClick = { onPick(path.last()) }) { Text("לכאן") }
            }
        }
    }
    newName?.let {
        NameDialog("תיקייה חדשה", "", onDismiss = { newName = null }) { n ->
            val d = java.io.File(path.last(), n.trim())
            if (n.isNotBlank() && (d.exists() || d.mkdirs())) path = path + d else toast(ctx, "לא ניתן ליצור תיקייה כאן")
            newName = null
        }
    }
}
