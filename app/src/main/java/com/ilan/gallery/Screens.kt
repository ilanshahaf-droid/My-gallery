package com.ilan.gallery

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// ───────────────────────── tabs ─────────────────────────

@Composable
fun HomeTabs(act: MainActivity) {
    Scaffold(
        containerColor = Bg,
        bottomBar = {
            NavigationBar(containerColor = Color.White) {
                listOf("🖼️" to "גלריה", "📚" to "אלבומים", "📁" to "קבצים").forEachIndexed { i, (e, t) ->
                    NavigationBarItem(
                        selected = act.tab == i, onClick = { act.tab = i },
                        icon = { Text(e, fontSize = 20.sp) }, label = { Text(t) },
                    )
                }
            }
        },
    ) { pad ->
        Box(Modifier.fillMaxSize().padding(pad)) {
            when (act.tab) {
                0 -> GalleryScreen(act)
                1 -> AlbumsTab(act)
                else -> FilesScreen(act)
            }
        }
    }
}

// ───────────────────────── gallery ─────────────────────────

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GalleryScreen(act: MainActivity) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val media = Repo.media
    val analysis = Repo.analysis
    val items = remember(media, analysis, act.cat) { Repo.filter(act.cat) }
    val counts = remember(media, analysis) { Cat.entries.associateWith { c -> if (c == Cat.ALL) media.size else media.count { Repo.matches(it, c) } } }
    val (done, total) = remember(media, analysis) { Repo.analysisProgress() }
    var selected by remember { mutableStateOf(setOf<Long>()) }
    var addAlbum by remember { mutableStateOf(false) }
    BackHandler(selected.isNotEmpty()) { selected = emptySet() }
    BackHandler(selected.isEmpty() && act.cat != Cat.ALL) { act.cat = Cat.ALL }

    // pick up new analysis results while sorting is still running
    LaunchedEffect(done < total) {
        while (done < total) { delay(4000); Repo.reloadAnalysis(ctx) }
    }

    Column(Modifier.fillMaxSize()) {
        if (selected.isEmpty()) {
            TopBar("הגלריה שלי", subtitle = "${fmtNum(media.size)} פריטים")
        } else {
            val sel = items.filter { it.id in selected }
            SelectionBar(selected.size, onClear = { selected = emptySet() }) {
                BarAction("📚", "לאלבום") { addAlbum = true }
                BarAction("📤", "שיתוף") { shareMedia(ctx, sel) }
                BarAction("🗑️", "מחיקה") { act.trash(sel) { selected = emptySet() } }
            }
        }
        if (act.partialAccess) {
            Text(
                "יש גישה רק לחלק מהתמונות. לחץ כאן כדי לאשר גישה לכולן.",
                color = Color(0xFF8A5A00), fontSize = 13.sp,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)
                    .clip(RoundedCornerShape(10.dp)).background(Color(0xFFFFF1D6)).clickable { act.requestMedia() }.padding(10.dp),
            )
        }
        if (total > 0 && done < total) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp)) {
                Text("ממיין תמונות בטלפון… ${fmtNum(done)} מתוך ${fmtNum(total)}", fontSize = 12.sp, color = Muted)
                Spacer(Modifier.height(4.dp))
                LinearProgressIndicator(progress = { done / total.toFloat() }, modifier = Modifier.fillMaxWidth().height(3.dp))
            }
        }
        LazyRow(contentPadding = PaddingValues(horizontal = 10.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(Cat.entries.filter { it == Cat.ALL || (counts[it] ?: 0) > 0 || it == Cat.PEOPLE || it == Cat.DOCS }) { c ->
                FilterChip(
                    selected = act.cat == c,
                    onClick = { act.cat = c; selected = emptySet(); scope.launch { act.galleryGrid.scrollToItem(0) } },
                    label = { Text("${c.title} · ${fmtNum(counts[c] ?: 0)}") },
                )
            }
        }
        val empty = when {
            act.cat == Cat.PEOPLE && done < total -> "עדיין ממיין… תמונות של אנשים יופיעו כאן בהדרגה"
            act.cat == Cat.DOCS && done < total -> "עדיין ממיין… מסמכים וטפסים יופיעו כאן בהדרגה"
            !Repo.loaded -> "טוען…"
            else -> "אין כאן תמונות"
        }
        MediaGrid(items, act.galleryGrid, selected, { selected = it }, { i -> act.go(Screen.Viewer(items.map { it.id }, i)) }, empty = empty)
    }
    if (addAlbum) AddToAlbumDialog(selected) { addAlbum = false; selected = emptySet() }
}

// ───────────────────────── albums ─────────────────────────

@Composable
fun AlbumsTab(act: MainActivity) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var creating by remember { mutableStateOf(false) }
    val buckets = remember(Repo.media) { Repo.buckets() }
    LazyVerticalGrid(
        GridCells.Fixed(2),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("האלבומים שלי", fontSize = 22.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                TextButton(onClick = { creating = true }) { Text("＋ אלבום חדש") }
            }
        }
        if (Repo.albums.isEmpty()) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Text(
                    "עוד אין אלבומים. בגלריה, לחיצה ארוכה על תמונה בוחרת אותה, ואז \"לאלבום\". התמונות נשארות במקומן, האלבום רק מסדר אותן.",
                    color = Muted, fontSize = 14.sp,
                    modifier = Modifier.clip(RoundedCornerShape(12.dp)).background(Color.White).padding(14.dp),
                )
            }
        }
        items(Repo.albums, key = { "a" + it.id }) { a ->
            val existing = a.itemIds.mapNotNull { Repo.byId[it] }
            AlbumCard(existing.firstOrNull(), a.name, existing.size) { act.go(Screen.AlbumView(a.id)) }
        }
        item(span = { GridItemSpan(maxLineSpan) }) {
            Text("תיקיות במכשיר", fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 12.dp))
        }
        items(buckets, key = { "b" + it.first }) { (name, list) ->
            AlbumCard(list.firstOrNull(), name, list.size) { act.go(Screen.Bucket(name)) }
        }
    }
    if (creating) NameDialog("אלבום חדש", ok = "יצירה", onDismiss = { creating = false }) { name ->
        Db.get(ctx).createAlbum(name); creating = false
        scope.launch { Repo.reloadAlbums(ctx) }
    }
}

@Composable
fun AlbumCard(cover: MediaItem?, name: String, count: Int, onClick: () -> Unit) {
    Column(Modifier.clip(RoundedCornerShape(14.dp)).clickable(onClick = onClick)) {
        Thumb(cover, Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(14.dp)))
        Text(name, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp, start = 4.dp))
        Text("${fmtNum(count)} פריטים", fontSize = 12.sp, color = Muted, modifier = Modifier.padding(start = 4.dp))
    }
}

@Composable
fun AlbumScreen(act: MainActivity, s: Screen.AlbumView) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val album = Repo.albums.find { it.id == s.albumId }
    if (album == null) { LaunchedEffect(Unit) { act.back() }; return }
    val items = remember(album, Repo.media) { album.itemIds.mapNotNull { Repo.byId[it] }.sortedByDescending { it.date } }
    var selected by remember { mutableStateOf(setOf<Long>()) }
    var menu by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var addAlbum by remember { mutableStateOf(false) }
    BackHandler(selected.isNotEmpty()) { selected = emptySet() }
    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
        if (selected.isEmpty()) {
            TopBar(album.name, "${fmtNum(items.size)} פריטים", onBack = { act.back() }) {
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "עוד") }
                    DropdownMenu(menu, { menu = false }) {
                        DropdownMenuItem({ Text("שינוי שם") }, { menu = false; renaming = true })
                        DropdownMenuItem({ Text("שיתוף כל האלבום") }, { menu = false; shareMedia(ctx, items) })
                        DropdownMenuItem({ Text("מחיקת האלבום") }, { menu = false; deleting = true })
                    }
                }
            }
        } else {
            val sel = items.filter { it.id in selected }
            SelectionBar(selected.size, onClear = { selected = emptySet() }) {
                BarAction("➖", "הסרה") {
                    Db.get(ctx).removeFromAlbum(album.id, selected); selected = emptySet()
                    scope.launch { Repo.reloadAlbums(ctx) }
                }
                BarAction("📚", "לאלבום") { addAlbum = true }
                BarAction("📤", "שיתוף") { shareMedia(ctx, sel) }
                BarAction("🗑️", "מחיקה") { act.trash(sel) { selected = emptySet() } }
            }
        }
        MediaGrid(items, s.grid, selected, { selected = it }, { i -> act.go(Screen.Viewer(items.map { it.id }, i)) },
            empty = "האלבום ריק. בחר תמונות בגלריה בלחיצה ארוכה והוסף אותן לכאן.")
    }
    if (addAlbum) AddToAlbumDialog(selected) { addAlbum = false; selected = emptySet() }
    if (renaming) NameDialog("שינוי שם האלבום", album.name, onDismiss = { renaming = false }) { n ->
        Db.get(ctx).renameAlbum(album.id, n); renaming = false
        scope.launch { Repo.reloadAlbums(ctx) }
    }
    if (deleting) ConfirmDialog(
        "למחוק את האלבום?", "רק האלבום יימחק. התמונות עצמן נשארות בגלריה.", "מחיקת האלבום",
        onDismiss = { deleting = false },
    ) {
        Db.get(ctx).deleteAlbum(album.id); deleting = false
        scope.launch { Repo.reloadAlbums(ctx) }
        act.back()
    }
}

@Composable
fun BucketScreen(act: MainActivity, s: Screen.Bucket) {
    val ctx = LocalContext.current
    val items = remember(Repo.media, s.name) { Repo.media.filter { it.bucket.ifBlank { "אחר" } == s.name } }
    var selected by remember { mutableStateOf(setOf<Long>()) }
    var addAlbum by remember { mutableStateOf(false) }
    BackHandler(selected.isNotEmpty()) { selected = emptySet() }
    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
        if (selected.isEmpty()) TopBar(s.name, "${fmtNum(items.size)} פריטים · תיקייה במכשיר", onBack = { act.back() })
        else {
            val sel = items.filter { it.id in selected }
            SelectionBar(selected.size, onClear = { selected = emptySet() }) {
                BarAction("📚", "לאלבום") { addAlbum = true }
                BarAction("📤", "שיתוף") { shareMedia(ctx, sel) }
                BarAction("🗑️", "מחיקה") { act.trash(sel) { selected = emptySet() } }
            }
        }
        MediaGrid(items, s.grid, selected, { selected = it }, { i -> act.go(Screen.Viewer(items.map { it.id }, i)) })
    }
    if (addAlbum) AddToAlbumDialog(selected) { addAlbum = false; selected = emptySet() }
}

// ───────────────────────── viewer ─────────────────────────

@Composable
fun ViewerScreen(act: MainActivity, s: Screen.Viewer) {
    val ctx = LocalContext.current
    val items = remember(s, Repo.media) { s.ids.mapNotNull { Repo.byId[it] } }
    if (items.isEmpty()) { LaunchedEffect(Unit) { act.back() }; return }
    val pager = rememberPagerState(initialPage = s.start.coerceIn(0, items.lastIndex)) { items.size }
    var zoomed by remember { mutableStateOf(false) }
    var chrome by remember { mutableStateOf(true) }
    var info by remember { mutableStateOf(false) }
    var addAlbum by remember { mutableStateOf(false) }
    LaunchedEffect(pager.currentPage) { zoomed = false }
    val cur = items[pager.currentPage.coerceIn(0, items.lastIndex)]

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        HorizontalPager(pager, userScrollEnabled = !zoomed, key = { items[it].id }, beyondViewportPageCount = 1) { p ->
            val m = items[p]
            if (m.isVideo) VideoPage(m) { chrome = !chrome }
            else ZoomImage(m, onZoom = { zoomed = it }, onTap = { chrome = !chrome })
        }
        if (chrome) {
            Row(
                Modifier.fillMaxWidth().background(Color(0x99000000)).statusBarsPadding().padding(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = { act.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "חזרה", tint = Color.White) }
                Column(Modifier.weight(1f)) {
                    Text(fmtDate(cur.date), color = Color.White, fontWeight = FontWeight.SemiBold)
                    Text(cur.bucket, color = Color(0xCCFFFFFF), fontSize = 12.sp)
                }
            }
            Row(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color(0x99000000)).navigationBarsPadding()
                    .padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                ViewerAction("📤", "שיתוף") { shareMedia(ctx, listOf(cur)) }
                ViewerAction("📚", "לאלבום") { addAlbum = true }
                ViewerAction("ℹ️", "פרטים") { info = true }
                ViewerAction("🗑️", "מחיקה") { act.trash(listOf(cur)) }
            }
        }
    }
    if (addAlbum) AddToAlbumDialog(listOf(cur.id)) { addAlbum = false }
    if (info) InfoDialog(cur) { info = false }
}

@Composable
private fun ViewerAction(emoji: String, label: String, onClick: () -> Unit) {
    Column(
        Modifier.clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(emoji, fontSize = 20.sp)
        Text(label, color = Color.White, fontSize = 12.sp)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ZoomImage(m: MediaItem, onZoom: (Boolean) -> Unit, onTap: () -> Unit) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    val state = rememberTransformableState { zoom, pan, _ ->
        scale = (scale * zoom).coerceIn(1f, 6f)
        offset = if (scale <= 1.01f) Offset.Zero else offset + pan * scale
        onZoom(scale > 1.01f)
    }
    Box(
        Modifier.fillMaxSize()
            .pointerInput(m.id) {
                detectTapGestures(
                    onTap = { onTap() },
                    onDoubleTap = {
                        if (scale > 1.01f) { scale = 1f; offset = Offset.Zero } else scale = 2.5f
                        onZoom(scale > 1.01f)
                    },
                )
            }
            .transformable(state, canPan = { scale > 1.01f }),
    ) {
        AsyncImage(
            model = m.uri, contentDescription = null, contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize().graphicsLayer {
                scaleX = scale; scaleY = scale; translationX = offset.x; translationY = offset.y
            },
        )
    }
}

@Composable
fun VideoPage(m: MediaItem, onTap: () -> Unit) {
    val ctx = LocalContext.current
    Box(Modifier.fillMaxSize().pointerInput(m.id) { detectTapGestures(onTap = { onTap() }) }, contentAlignment = Alignment.Center) {
        AsyncImage(model = m.uri, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
        Box(
            Modifier.size(76.dp).clip(CircleShape).background(Color(0xAA000000)).clickable {
                try {
                    ctx.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(m.uri, m.mime.ifBlank { "video/*" })
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                } catch (e: Exception) { toast(ctx, "אין נגן וידאו זמין") }
            },
            contentAlignment = Alignment.Center,
        ) { Icon(Icons.Filled.PlayArrow, "הפעלה", tint = Color.White, modifier = Modifier.size(44.dp)) }
    }
}

@Composable
fun InfoDialog(m: MediaItem, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val a = Repo.analysis[m.id]
    val rows = buildList {
        add("שם" to m.name)
        add("תאריך" to fmtDate(m.date))
        add("גודל" to fmtSize(ctx, m.size))
        if (m.width > 0) add("רזולוציה" to "${m.width}×${m.height}")
        if (m.isVideo) add("אורך" to fmtDuration(m.duration))
        add("תיקייה" to m.path.trimEnd('/'))
        if (a != null) add("זוהה בטלפון" to buildString {
            append(if (a.faces > 0) "${a.faces} פנים" else "בלי פנים")
            if (a.isDocument) append(" · נראה כמו מסמך")
        })
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("פרטים") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                rows.forEach { (k, v) ->
                    Column {
                        Text(k, fontSize = 12.sp, color = Muted)
                        Text(v)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("סגירה") } },
    )
}
