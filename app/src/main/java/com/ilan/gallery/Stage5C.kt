package com.ilan.gallery

import android.app.Activity
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.util.Size
import android.view.WindowManager
import android.widget.RemoteViews
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.exoplayer.ExoPlayer
import coil3.compose.SubcomposeAsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.Calendar
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.tan

// ───────────────────────── slideshow ─────────────────────────

/** Full-screen slideshow over a fixed list (album / trip / selection / day).
 *  Photos advance after the chosen interval with a crossfade; a video plays
 *  through and advances at its end. Tap pauses/resumes, swipe skips, the
 *  screen stays awake while it runs. */
@Composable
fun SlideshowScreen(act: MainActivity, s: Screen.Slideshow) {
    val ctx = LocalContext.current
    val items = remember(s, Repo.media) { s.ids.mapNotNull { Repo.byId[it] }.filter { !it.unreadable } }
    if (items.isEmpty()) { LaunchedEffect(Unit) { act.back() }; return }
    var index by remember { mutableIntStateOf(s.start.coerceIn(0, items.lastIndex)) }
    var paused by remember { mutableStateOf(false) }
    var secs by remember { mutableIntStateOf(Prefs.slideSecs.coerceIn(2, 30)) }
    var player by remember { mutableStateOf<ExoPlayer?>(null) }
    val cur = items[index.coerceIn(0, items.lastIndex)]

    DisposableEffect(Unit) {
        val window = (ctx as? Activity)?.window
        window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose { window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    }
    BackHandler { act.back() }
    LaunchedEffect(paused, player) { try { player?.playWhenReady = !paused } catch (_: Exception) {} }
    LaunchedEffect(index, paused, secs) {
        if (!paused && !cur.isVideo) {
            delay(secs * 1000L)
            index = (index + 1) % items.size
        }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AnimatedContent(
            targetState = index,
            transitionSpec = { fadeIn() togetherWith fadeOut() },
            label = "slideshow",
        ) { i ->
            val m = items[i.coerceIn(0, items.lastIndex)]
            if (m.isVideo) {
                ExoVideo(
                    m.uri, Modifier.fillMaxSize(),
                    controller = false,
                    onEnded = { if (!paused) index = (index + 1) % items.size },
                    onError = { if (!paused) index = (index + 1) % items.size },
                    onPlayer = { p -> player = p; try { p?.playWhenReady = !paused } catch (_: Exception) {} },
                )
            } else {
                SubcomposeAsyncImage(
                    model = m.uri, contentDescription = "תמונה ${i + 1} מתוך ${items.size}, ${fmtDate(m.date)}",
                    contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize(),
                    error = { UnreadablePage(m) },
                )
            }
        }
        // tap = pause/resume, horizontal swipe = skip (left = next, right = previous)
        Box(
            Modifier.fillMaxSize().pointerInput(items.size) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    var dx = 0f; var dy = 0f
                    val t0 = down.uptimeMillis
                    var up = false
                    while (!up) {
                        val ev = awaitPointerEvent()
                        val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                        val d = ch.positionChange(); dx += d.x; dy += d.y
                        if (!ch.pressed) up = true
                    }
                    when {
                        abs(dx) > 90f && abs(dx) > abs(dy) * 1.5f -> {
                            paused = false
                            index = if (dx < 0) (index + 1) % items.size
                            else (index - 1 + items.size) % items.size
                        }
                        abs(dx) < 24f && abs(dy) < 24f -> paused = !paused
                    }
                }
            }
        )
        Row(
            Modifier.fillMaxWidth().background(Color(0x99000000)).statusBarsPadding().padding(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = { act.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "יציאה מהמצגת", tint = Color.White) }
            Column(Modifier.weight(1f)) {
                Text(s.title.ifBlank { "מצגת" }, color = Color.White, fontWeight = FontWeight.SemiBold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("${index + 1} מתוך ${items.size} · ${fmtDate(cur.date)}", color = Color(0xCCFFFFFF), fontSize = 12.sp)
            }
            Text(if (paused) "⏸ מושהה" else "▶️", color = Color.White, fontSize = 15.sp,
                modifier = Modifier.padding(horizontal = 8.dp))
        }
        Row(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color(0x99000000))
                .navigationBarsPadding().padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            TextButton(onClick = { paused = !paused }) {
                Text(if (paused) "▶️ המשך" else "⏸ השהיה", color = Color.White)
            }
            Text("מרווח:", color = Color(0xCCFFFFFF), fontSize = 13.sp)
            listOf(3, 5, 10).forEach { v ->
                FilterChip(
                    selected = secs == v,
                    onClick = { secs = v; Prefs.slideSecs = v },
                    label = { Text("$v שנ׳") },
                )
            }
            Spacer(Modifier.weight(1f))
            TextButton(onClick = { index = (index - 1 + items.size) % items.size }) { Text("הקודם", color = Color.White) }
            TextButton(onClick = { index = (index + 1) % items.size }) { Text("הבא", color = Color.White) }
        }
    }
}

// ───────────────────────── places ─────────────────────────

data class PlaceGroup(val name: String, val items: List<MediaItem>, val lat: Double, val lng: Double)

/** Photos grouped by the place names already resolved on the phone.
 *  Nothing here leaves the device; the optional map tiles are the only
 *  network part and stay off until the user turns them on. */
fun placeGroups(): List<PlaceGroup> {
    val byPlace = LinkedHashMap<String, MutableList<Pair<MediaItem, Analysis>>>()
    for (m in Repo.media) {
        val a = Repo.analysis[m.id]?.takeIf { it.hasGps } ?: continue
        val name = Places.of(a.lat, a.lng) ?: "אזור ללא שם"
        byPlace.getOrPut(name) { mutableListOf() } += m to a
    }
    return byPlace.map { (name, pairs) ->
        PlaceGroup(
            name = name,
            items = pairs.map { it.first }.sortedByDescending { it.date },
            lat = pairs.map { it.second.lat }.average(),
            lng = pairs.map { it.second.lng }.average(),
        )
    }.sortedByDescending { it.items.size }
}

@Composable
fun PlacesScreen(act: MainActivity) {
    val groups = remember(Repo.media, Repo.analysis, Places.names) { placeGroups() }
    var tiles by remember { mutableStateOf(Prefs.placesTiles) }
    var explain by remember { mutableStateOf(false) }
    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
            .statusBarsPadding().navigationBarsPadding()
    ) {
        TopBar("מקומות", "${groups.size} מקומות · ${fmtNum(groups.sumOf { it.items.size })} פריטים עם מיקום",
            onBack = { act.back() })
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("הצגת מפה", fontWeight = FontWeight.Medium)
                Text(
                    if (tiles) "אריחי המפה נטענים מהרשת (OpenStreetMap)"
                    else "כבוי: הרשימה עובדת רק מהטלפון, בלי רשת",
                    fontSize = 12.sp, color = Muted,
                )
            }
            Switch(checked = tiles, onCheckedChange = { on ->
                if (on && !Prefs.placesTiles) explain = true
                else { tiles = on; Prefs.placesTiles = on }
            })
        }
        if (groups.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
                Text(
                    "אין עדיין תמונות עם מיקום.\nהמיקום נקרא מהתמונות בטלפון בזמן המיון, " +
                    "ושמות המקומות מגיעים משירות המערכת.",
                    color = Muted,
                )
            }
        } else {
            if (tiles) OsmMap(
                groups,
                Modifier.fillMaxWidth().height(300.dp),
                onPlace = { g -> act.go(Screen.Place(g.name, g.items.map { it.id })) },
                onDisable = { tiles = false; Prefs.placesTiles = false },
            )
            LazyColumn(Modifier.weight(1f)) {
                items(groups, key = { it.name }) { g ->
                    Row(
                        Modifier.fillMaxWidth()
                            .clickable { act.go(Screen.Place(g.name, g.items.map { it.id })) }
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Thumb(g.items.firstOrNull(), Modifier.size(56.dp).clip(RoundedCornerShape(10.dp)))
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(g.name, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                "${fmtNum(g.items.size)} פריטים · ${fmtDay(g.items.last().date)} – ${fmtDay(g.items.first().date)}",
                                fontSize = 12.sp, color = Muted,
                            )
                        }
                        Text("‹", fontSize = 22.sp, color = Muted)
                    }
                    HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                }
            }
        }
    }
    if (explain) AlertDialog(
        onDismissRequest = { explain = false },
        title = { Text("הצגת מפה מהרשת") },
        text = {
            Text(
                "כדי לצייר את המפה, האפליקציה תטען אריחי מפה משרתי OpenStreetMap " +
                "(ואם הם חוסמים, משרתי CARTO). " +
                "השרת יראה איזה אזור מפה נטען ומאיזו כתובת רשת, אבל התמונות והמיקומים " +
                "עצמם לא נשלחים לשום מקום. אפשר לכבות בכל רגע, והרשימה תמשיך לעבוד בלי רשת."
            )
        },
        confirmButton = {
            TextButton(onClick = { explain = false; tiles = true; Prefs.placesTiles = true }) { Text("הפעלת מפה") }
        },
        dismissButton = { TextButton(onClick = { explain = false }) { Text("לא עכשיו") } },
    )
}

@Composable
fun PlaceScreen(act: MainActivity, s: Screen.Place) {
    val items = remember(s, Repo.media) { s.ids.mapNotNull { Repo.byId[it] } }
    var selected by remember { mutableStateOf(setOf<Long>()) }
    var menu by remember { mutableStateOf(false) }
    BackHandler(selected.isNotEmpty()) { selected = emptySet() }
    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
            .statusBarsPadding().navigationBarsPadding()
    ) {
        if (selected.isEmpty()) {
            TopBar(s.name, "${fmtNum(items.size)} פריטים", onBack = { act.back() }) {
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "עוד") }
                    DropdownMenu(menu, { menu = false }) {
                        DropdownMenuItem({ Text("▶️ מצגת") }, {
                            menu = false; act.go(Screen.Slideshow(items.map { it.id }, s.name))
                        })
                    }
                }
            }
        } else {
            val sel = items.filter { it.id in selected }
            SelectionBar(selected.size, null, onClear = { selected = emptySet() },
                onAll = { selected = items.map { it.id }.toSet() }) {
                BarAction("▶️", "מצגת") { act.go(Screen.Slideshow(sel.map { it.id }, s.name)) }
                PhotoActions(act, sel, { selected = emptySet() })
            }
        }
        MediaGrid(items, s.grid, selected, { selected = it },
            { i -> act.go(Screen.Viewer(items.map { it.id }, i)) }, empty = "אין פריטים במקום הזה")
    }
}

/** Tile loading with an identifying User-Agent, as the OSM tile usage
 *  policy requires: the generic OkHttp agent Coil sends is blocked with
 *  403 tiles. Tiles are cached in memory and on disk (bounded), failures
 *  surface as an in-map message instead of "403" tile images, and a
 *  blocked OSM endpoint falls back to CARTO basemaps (same OSM data). */
private object OsmTiles {
    private const val UA = "GalleryPlus/1.27.1 (Android; com.ilan.gallery)"
    private val mem = android.util.LruCache<String, Bitmap>(96)

    suspend fun load(ctx: Context, zoom: Int, x: Int, y: Int): Bitmap? = withContext(Dispatchers.IO) {
        val key = "$zoom/$x/$y"
        mem.get(key)?.let { return@withContext it }
        val dir = File(ctx.cacheDir, "osm-tiles").apply { mkdirs() }
        val file = File(dir, "${zoom}_${x}_$y.png")
        if (file.isFile && file.length() > 0) {
            BitmapFactory.decodeFile(file.path)?.let { mem.put(key, it); return@withContext it }
            file.delete()
        }
        val urls = listOf(
            "https://tile.openstreetmap.org/$zoom/$x/$y.png",
            "https://basemaps.cartocdn.com/light_all/$zoom/$x/$y.png",
        )
        for (u in urls) {
            try {
                val conn = (URL(u).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 8000; readTimeout = 8000
                    setRequestProperty("User-Agent", UA)
                    setRequestProperty("Accept", "image/png,image/*")
                }
                if (conn.responseCode != 200) { conn.disconnect(); continue }
                val bytes = conn.inputStream.use { it.readBytes() }
                conn.disconnect()
                val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: continue
                try {
                    file.writeBytes(bytes)
                    // bounded disk cache: drop oldest past ~24MB
                    val files = dir.listFiles()?.sortedBy { it.lastModified() } ?: emptyList()
                    var total = files.sumOf { it.length() }
                    for (f in files) { if (total <= 24_000_000) break; total -= f.length(); f.delete() }
                } catch (_: Exception) {}
                mem.put(key, bmp)
                return@withContext bmp
            } catch (_: Exception) { /* try next source */ }
        }
        null
    }
}

@Composable
private fun OsmTile(zoom: Int, x: Int, y: Int, retry: Int, modifier: Modifier, onResult: (Boolean) -> Unit) {
    val ctx = LocalContext.current
    var bmp by remember(zoom, x, y, retry) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(zoom, x, y, retry) {
        val b = OsmTiles.load(ctx, zoom, x, y)
        bmp = b
        onResult(b != null)
    }
    bmp?.let { Image(it.asImageBitmap(), null, modifier, contentScale = ContentScale.FillBounds) }
}

/** Minimal OpenStreetMap tile view (no maps library, no API key): tiles are
 *  loaded only while the user keeps the map on, markers are the place
 *  groups already computed on the phone. The map is clipped to its fixed
 *  height so tiles can never cover the switch or the places list. */
@Composable
private fun OsmMap(
    groups: List<PlaceGroup>, modifier: Modifier,
    onPlace: (PlaceGroup) -> Unit, onDisable: () -> Unit,
) {
    var zoomDelta by remember { mutableIntStateOf(0) }
    var retry by remember { mutableIntStateOf(0) }
    var loaded by remember(retry) { mutableIntStateOf(0) }
    var failed by remember(retry) { mutableIntStateOf(0) }
    BoxWithConstraints(modifier.clipToBounds().background(Color(0xFFE8E4DA))) {
        val density = LocalDensity.current
        val wPx = with(density) { maxWidth.toPx() }
        val hPx = with(density) { maxHeight.toPx() }
        val tileDp = with(density) { 256.toDp() }
        val centerLat = groups.map { it.lat }.average()
        val centerLng = groups.map { it.lng }.average()
        val spanLng = (groups.maxOf { it.lng } - groups.minOf { it.lng }).coerceAtLeast(0.02)
        val spanLat = (groups.maxOf { it.lat } - groups.minOf { it.lat }).coerceAtLeast(0.02)
        val fitZoom = floor(ln(360.0 / spanLng) / ln(2.0)).toInt()
            .coerceAtMost(floor(ln(170.0 / spanLat) / ln(2.0)).toInt())
        val zoom = (fitZoom + zoomDelta).coerceIn(3, 16)
        fun worldX(lng: Double) = (lng + 180.0) / 360.0 * 256.0 * 2.0.pow(zoom)
        fun worldY(lat: Double): Double {
            val r = lat.coerceIn(-85.0, 85.0) * PI / 180.0
            return (1.0 - ln(tan(r) + 1.0 / kotlin.math.cos(r)) / PI) / 2.0 * 256.0 * 2.0.pow(zoom)
        }
        val cx = worldX(centerLng); val cy = worldY(centerLat)
        val left = cx - wPx / 2; val top = cy - hPx / 2
        val maxTile = (1 shl zoom) - 1
        val tx0 = floor(left / 256.0).toInt(); val tx1 = floor((left + wPx) / 256.0).toInt()
        val ty0 = floor(top / 256.0).toInt().coerceIn(0, maxTile)
        val ty1 = floor((top + hPx) / 256.0).toInt().coerceIn(0, maxTile)
        val tileCount = (tx1 - tx0 + 1) * (ty1 - ty0 + 1)
        for (tx in tx0..tx1) for (ty in ty0..ty1) {
            val wrapped = ((tx % (maxTile + 1)) + maxTile + 1) % (maxTile + 1)
            OsmTile(zoom, wrapped, ty, retry,
                Modifier.size(tileDp).offset {
                    IntOffset((tx * 256.0 - left).roundToInt(), (ty * 256.0 - top).roundToInt())
                }) { ok -> if (ok) loaded++ else failed++ }
        }
        groups.forEach { g ->
            val x = (worldX(g.lng) - left).roundToInt()
            val y = (worldY(g.lat) - top).roundToInt()
            if (x in -40..(wPx.toInt() + 40) && y in -40..(hPx.toInt() + 40)) {
                Box(
                    Modifier.offset { IntOffset(x - 18, y - 18) }.size(36.dp)
                        .clip(CircleShape).background(MaterialTheme.colorScheme.primary.copy(alpha = 0.88f))
                        .clickable { onPlace(g) }
                        .semantics { role = Role.Button; contentDescription = "${g.name}, ${g.items.size} פריטים" },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        if (g.items.size > 99) "99+" else g.items.size.toString(),
                        color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                    )
                }
            }
        }
        Column(Modifier.align(Alignment.TopEnd).padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("＋" to 1, "－" to -1).forEach { (label, d) ->
                Box(
                    Modifier.size(40.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.92f))
                        .clickable { zoomDelta = (zoomDelta + d).coerceIn(-6, 8) }
                        .semantics { role = Role.Button; contentDescription = if (d > 0) "הגדלת מפה" else "הקטנת מפה" },
                    contentAlignment = Alignment.Center,
                ) { Text(label, fontSize = 18.sp, fontWeight = FontWeight.Bold) }
            }
        }
        Text(
            "© OpenStreetMap contributors · © CARTO", fontSize = 10.sp, color = Color(0xAA333333),
            modifier = Modifier.align(Alignment.BottomStart).background(Color.White.copy(alpha = 0.7f))
                .padding(horizontal = 6.dp, vertical = 2.dp),
        )
        if (loaded == 0 && failed >= tileCount && tileCount > 0) {
            Column(
                Modifier.align(Alignment.Center).padding(16.dp)
                    .clip(RoundedCornerShape(12.dp)).background(Color.White.copy(alpha = 0.95f))
                    .padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text("לא ניתן לטעון את המפה כרגע", fontWeight = FontWeight.Medium)
                Text(
                    "שרת האריחים לא ענה. רשימת המקומות למטה עובדת כרגיל.",
                    fontSize = 12.sp, color = Muted,
                )
                Row {
                    TextButton(onClick = { retry++ }) { Text("נסה שוב") }
                    TextButton(onClick = onDisable) { Text("כיבוי מפה") }
                }
            }
        }
    }
}

// ───────────────────────── home-screen widget ─────────────────────────

/** Widget: today's memory (same date in earlier years) or the latest photo,
 *  with quick entry to the gallery, the recycle bin and "on this day".
 *  Only MediaStore photos are used — vault files never appear here. */
class GalleryWidget : AppWidgetProvider() {
    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) {
        ids.forEach { update(ctx, mgr, it) }
    }

    companion object {
        fun refreshAll(ctx: Context) {
            try {
                val mgr = AppWidgetManager.getInstance(ctx)
                val ids = mgr.getAppWidgetIds(android.content.ComponentName(ctx, GalleryWidget::class.java))
                ids.forEach { update(ctx, mgr, it) }
            } catch (_: Exception) { /* no widget placed */ }
        }

        private fun openIntent(ctx: Context, open: String, req: Int): PendingIntent {
            val i = Intent(ctx, MainActivity::class.java)
                .putExtra("open", open)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            return PendingIntent.getActivity(
                ctx, req, i,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }

        private fun update(ctx: Context, mgr: AppWidgetManager, id: Int) {
            val views = RemoteViews(ctx.packageName, R.layout.widget_gallery)
            val (bmp, title, open) = memoryBitmap(ctx)
            if (bmp != null) views.setImageViewBitmap(R.id.widget_image, bmp)
            views.setTextViewText(R.id.widget_title, title)
            views.setOnClickPendingIntent(R.id.widget_image, openIntent(ctx, open, 1))
            views.setOnClickPendingIntent(R.id.widget_title, openIntent(ctx, open, 1))
            views.setOnClickPendingIntent(R.id.widget_gallery, openIntent(ctx, "gallery", 2))
            views.setOnClickPendingIntent(R.id.widget_trash, openIntent(ctx, "trash", 3))
            views.setOnClickPendingIntent(R.id.widget_today, openIntent(ctx, "onthisday", 4))
            mgr.updateAppWidget(id, views)
        }

        /** (bitmap, caption, screen to open) — memory of today first, else latest photo. */
        private fun memoryBitmap(ctx: Context): Triple<Bitmap?, String, String> {
            val granted = ctx.checkSelfPermission(android.Manifest.permission.READ_MEDIA_IMAGES) ==
                PackageManager.PERMISSION_GRANTED || Environment.isExternalStorageManager()
            if (!granted) return Triple(null, "גלריה+ · צריך אישור גישה לתמונות", "gallery")
            return try {
                val uri = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                val proj = arrayOf(MediaStore.Images.Media._ID, MediaStore.Images.Media.DATE_TAKEN,
                    MediaStore.Images.Media.DATE_MODIFIED)
                var memory: Pair<Uri, Int>? = null   // uri to years ago
                var latest: Uri? = null
                val now = Calendar.getInstance()
                ctx.contentResolver.query(uri, proj, null, null,
                    "${MediaStore.Images.Media.DATE_TAKEN} DESC")?.use { c ->
                    var scanned = 0
                    while (c.moveToNext() && scanned < 4000) {
                        scanned++
                        val itemUri = Uri.withAppendedPath(uri, c.getLong(0).toString())
                        if (latest == null) latest = itemUri
                        val taken = if (c.isNull(1)) c.getLong(2) * 1000L else c.getLong(1)
                        if (taken <= 0) continue
                        val cal = Calendar.getInstance().apply { timeInMillis = taken }
                        val years = now.get(Calendar.YEAR) - cal.get(Calendar.YEAR)
                        if (years >= 1 && cal.get(Calendar.MONTH) == now.get(Calendar.MONTH) &&
                            cal.get(Calendar.DAY_OF_MONTH) == now.get(Calendar.DAY_OF_MONTH)
                        ) { memory = itemUri to years; break }
                    }
                }
                val target = memory?.first ?: latest
                    ?: return Triple(null, "גלריה+", "gallery")
                val bmp = try {
                    ctx.contentResolver.loadThumbnail(target, Size(720, 720), null)
                } catch (_: Exception) { null }
                when {
                    memory != null -> Triple(bmp,
                        "🕰️ ביום הזה · " + if (memory!!.second == 1) "לפני שנה" else "לפני ${memory!!.second} שנים",
                        "onthisday")
                    else -> Triple(bmp, "התמונה האחרונה", "gallery")
                }
            } catch (_: Exception) {
                Triple(null, "גלריה+", "gallery")
            }
        }
    }
}
