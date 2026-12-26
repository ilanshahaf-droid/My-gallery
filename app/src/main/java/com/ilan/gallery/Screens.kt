package com.ilan.gallery

import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.ui.draw.shadow
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import coil3.compose.AsyncImage
import coil3.compose.SubcomposeAsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import java.io.File

// ───────────────────────── tabs ─────────────────────────

@Composable
fun HomeTabs(act: MainActivity) {
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = { FloatingTabs(act) },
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

/** One UI-style floating pill with the three tabs */
@Composable
private fun FloatingTabs(act: MainActivity) {
    val tabs = listOf(
        Triple("גלריה", AppIcons.Photo, AppIcons.PhotoFilled),
        Triple("אלבומים", AppIcons.PhotoLibrary, AppIcons.PhotoLibraryFilled),
        Triple("קבצים", AppIcons.Folder, AppIcons.FolderFilled),
    )
    Box(Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 8.dp, top = 2.dp), contentAlignment = Alignment.Center) {
        Row(
            Modifier.widthIn(max = 300.dp).fillMaxWidth(0.78f).shadow(8.dp, RoundedCornerShape(28.dp)).clip(RoundedCornerShape(28.dp))
                .background(MaterialTheme.colorScheme.surface).padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            tabs.forEachIndexed { i, (label, icon, filled) ->
                val on = act.tab == i
                Column(
                    Modifier.weight(1f).clip(RoundedCornerShape(24.dp))
                        .background(if (on) MaterialTheme.colorScheme.primary.copy(alpha = 0.14f) else Color.Transparent)
                        .semantics { role = Role.Tab; contentDescription = label + if (on) ", נבחר" else "" }
                        .clickable { act.tab = i }.padding(vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Icon(if (on) filled else icon, label, Modifier.size(21.dp),
                        tint = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.75f))
                    Text(label, fontSize = 11.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Normal,
                        color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.75f))
                }
            }
        }
    }
}

@Composable
fun SettingsButton(onClick: () -> Unit) {
    IconButton(onClick = onClick) { Icon(Icons.Filled.Settings, "הגדרות", tint = Muted) }
}

fun sizeOf(ctx: android.content.Context, items: List<MediaItem>): String? =
    if (!Prefs.gShowSize) null else fmtSize(ctx, items.sumOf { it.size })

// ───────────────────────── gallery ─────────────────────────

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GalleryScreen(act: MainActivity) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val media = Repo.media
    val analysis = Repo.analysis
    val items = remember(media, analysis, act.cat, act.gFilter, Prefs.gNewest, People.personsIn) { Repo.filter(act.cat, act.gFilter, Prefs.gNewest) }
    val counts = remember(media, analysis, People.personsIn) { Cat.entries.associateWith { c -> if (c == Cat.ALL) media.size else media.count { Repo.matches(it, c) } } }
    val (done, total) = remember(media, analysis) { Repo.analysisProgress() }
    var selected by remember { mutableStateOf(setOf<Long>()) }
    var addAlbum by remember { mutableStateOf(false) }
    var settings by remember { mutableStateOf(false) }
    var filtering by remember { mutableStateOf(false) }
    var cloudPick by remember { mutableStateOf(false) }
    var photosPick by remember { mutableStateOf<List<MediaItem>?>(null) }
    var gMenu by remember { mutableStateOf(false) }
    BackHandler(selected.isNotEmpty()) { selected = emptySet() }
    BackHandler(selected.isEmpty() && (act.cat != Cat.ALL || act.gFilter.active)) { act.cat = Cat.ALL; act.gFilter = GFilter() }

    // pick up new analysis results while sorting is still running
    LaunchedEffect(done < total) {
        while (done < total) { delay(4000); Repo.reloadAnalysis(ctx); People.reload(ctx) }
    }

    Column(Modifier.fillMaxSize()) {
        if (selected.isEmpty()) {
            TopBar("התמונות שלי", subtitle = if (items.size == media.size) "${fmtNum(media.size)} פריטים" else "${fmtNum(items.size)} מתוך ${fmtNum(media.size)}") {
                IconButton(onClick = { act.go(Screen.Search()) }) { Icon(AppIcons.Search, "חיפוש") }
                IconButton(onClick = { filtering = true }) {
                    BadgedBox(badge = { if (act.gFilter.active) Badge() }) {
                        Icon(AppIcons.Tune, "סינון", tint = if (act.gFilter.active) MaterialTheme.colorScheme.primary else LocalContentColor.current)
                    }
                }
                Box {
                    IconButton(onClick = { gMenu = true }) { Icon(AppIcons.MoreVert, "עוד") }
                    DropdownMenu(gMenu, { gMenu = false }) {
                        DropdownMenuItem({ Text("🧹 ניקוי הגלריה") }, { gMenu = false; act.go(Screen.Cleanup) })
                        DropdownMenuItem({ Text("☁️ מה לא מגובה") }, { gMenu = false; act.go(Screen.Backup) })
                        DropdownMenuItem({ Text("🔒 תיקייה נעולה") }, { gMenu = false; act.go(Screen.Vault) })
                        DropdownMenuItem({ Text("🕰️ ביום הזה") }, { gMenu = false; act.go(Screen.OnThisDay) })
                        DropdownMenuItem({ Text("▶️ מצגת") }, { gMenu = false; act.go(Screen.Slideshow(items.map { it.id }, "התמונות שלי")) })
                        DropdownMenuItem({ Text("🗺️ מקומות") }, { gMenu = false; act.go(Screen.Places) })
                        DropdownMenuItem({ Text("🗑️ סל מיחזור") }, { gMenu = false; act.go(Screen.Trash) })
                        DropdownMenuItem({ Text("⚙️ הגדרות") }, { gMenu = false; settings = true })
                    }
                }
            }
        } else {
            val sel = items.filter { it.id in selected }
            SelectionBar(selected.size, sizeOf(ctx, sel), onClear = { selected = emptySet() },
                onAll = { selected = items.map { it.id }.toSet() }) {
                BarAction("▶️", "מצגת") { act.go(Screen.Slideshow(sel.map { it.id }, "מצגת")) }
                PhotoActions(act, sel, { selected = emptySet() })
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
        LazyRow(contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 2.dp, bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(Cat.entries.filter { it == Cat.ALL || (counts[it] ?: 0) > 0 || it == Cat.PEOPLE || it == Cat.DOCS }) { c ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (c == Cat.PEOPLE) SoftChip("מי זה?", false) { act.go(Screen.People) }   // shortcut to naming people
                    SoftChip(c.title, act.cat == c, counts[c] ?: 0) {
                        act.cat = c; selected = emptySet(); scope.launch { act.galleryGrid.scrollToItem(0) }
                    }
                }
            }
        }
        val empty = when {
            act.gFilter.active -> "אין תמונות שמתאימות לסינון"
            act.cat == Cat.PEOPLE && done < total -> "עדיין ממיין… תמונות של אנשים יופיעו כאן בהדרגה"
            act.cat == Cat.DOCS && done < total -> "עדיין ממיין… מסמכים וטפסים יופיעו כאן בהדרגה"
            !Repo.loaded -> "טוען…"
            else -> "אין כאן תמונות"
        }
        MediaGrid(items, act.galleryGrid, selected, { selected = it }, { i -> act.go(Screen.Viewer(items.map { it.id }, i)) }, empty = empty)
    }
    if (addAlbum) AddToAlbumDialog(selected) { addAlbum = false; selected = emptySet() }
    if (cloudPick) CloudPickDialog(
        onDismiss = { cloudPick = false },
        onCloud = { k -> cloudPick = false; act.cloudQueue = items.filter { it.id in selected }.map { File(it.data) }; selected = emptySet(); act.openCloud(k) },
        onPhotos = { cloudPick = false; photosPick = items.filter { it.id in selected } },
    ) { pkg -> cloudPick = false; shareMedia(ctx, items.filter { it.id in selected }, pkg); selected = emptySet() }
    photosPick?.let { GPhotosTargetDialog(it) { photosPick = null; selected = emptySet() } }
    if (settings) GallerySettings { settings = false }
    if (filtering) FilterDialog(act.gFilter, onDismiss = { filtering = false }) {
        act.gFilter = it; selected = emptySet(); scope.launch { act.galleryGrid.scrollToItem(0) }
    }
}

@Composable
fun FilterDialog(current: GFilter, onDismiss: () -> Unit, onChange: (GFilter) -> Unit) {
    val years = remember(Repo.media) { Repo.years() }
    val folderList = remember(Repo.media, Prefs.aMerge) { Repo.buckets().take(30) }
    val folders = folderList.map { it.key }
    val periods = listOf("הכל", "שבוע", "חודש", "3 חודשים", "שנה") + years.map { it.toString() }
    val periodIdx = if (current.period >= 1000) 5 + years.indexOf(current.period).coerceAtLeast(0) else current.period
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("סינון הגלריה") },
        text = {
            Column {
                SetChoice("סוג", listOf("הכל", "תמונות", "סרטונים"), current.type) { onChange(current.copy(type = it)) }
                SetChoice("תקופה", periods, periodIdx) { i -> onChange(current.copy(period = if (i < 5) i else years[i - 5])) }
                SetChoice("תיקייה", listOf("הכל") + folderList.map { it.title }, current.folder?.let { folders.indexOf(it) + 1 } ?: 0) { i ->
                    onChange(current.copy(folder = if (i == 0) null else folders[i - 1]))
                }
                SetChoice("סדר", listOf("החדשות קודם", "הישנות קודם"), if (Prefs.gNewest) 0 else 1) { Prefs.gNewest = it == 0 }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("הצגה") } },
        dismissButton = { TextButton(onClick = { onChange(GFilter()) }, enabled = current.active) { Text("איפוס") } },
    )
}

// ───────────────────────── albums ─────────────────────────

private fun albumKey(a: Album) = "a:${a.id}"
private fun folderKey(key: String) = "b:$key"

private fun itemsOfKey(key: String): List<MediaItem> = when {
    key.startsWith("a:") -> Repo.albums.find { it.id == key.drop(2).toLong() }?.itemIds?.mapNotNull { Repo.byId[it] } ?: emptyList()
    else -> key.drop(2).let { k -> Repo.media.filter { Repo.bucketKey(it) == k } }
}

@Composable
fun AlbumsTab(act: MainActivity) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    var creating by remember { mutableStateOf(false) }
    var settings by remember { mutableStateOf(false) }
    var sel by remember { mutableStateOf(setOf<String>()) }
    var addAlbum by remember { mutableStateOf<List<Long>?>(null) }
    var albumsCloud by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<Album?>(null) }
    var deleting by remember { mutableStateOf(false) }
    val ess = if (Prefs.aEssentialOn) Prefs.essentials else null
    val hidden = Prefs.hiddenFolders
    val buckets = remember(Repo.media, Prefs.aMinFolder, Prefs.aSort, Prefs.aMerge, ess, hidden) {
        Repo.buckets().filter { it.items.size >= Prefs.aMinFolder && (ess == null || folderKey(it.key) in ess) && folderKey(it.key) !in hidden }
            .let { b -> if (Prefs.aSort == 1) b.sortedBy { it.title.lowercase() } else b }
    }
    val albums = remember(Repo.albums, Repo.media, Prefs.aSort, ess) {
        when (Prefs.aSort) {
            1 -> Repo.albums.sortedBy { it.name.lowercase() }
            2 -> Repo.albums.sortedByDescending { a -> a.itemIds.count { Repo.byId.containsKey(it) } }
            else -> Repo.albums
        }.filter { ess == null || albumKey(it) in ess }
    }
    val events = remember(Repo.media, Repo.analysis, Repo.albums) { Events.unsaved(Events.build(Repo.media, Repo.analysis), Repo.albums) }
    LaunchedEffect(events.size) { Places.resolve(ctx, events.map { it.lat to it.lng }) }
    BackHandler(sel.isNotEmpty()) { sel = emptySet() }
    fun toggle(k: String) { sel = if (k in sel) sel - k else sel + k }
    fun long(k: String) { if (sel.isEmpty() && Prefs.haptic) haptic.performHapticFeedback(HapticFeedbackType.LongPress); toggle(k) }
    val selectedItems = remember(sel, Repo.albums, Repo.media) { sel.flatMap { itemsOfKey(it) }.distinctBy { it.id } }
    val selAlbums = albums.filter { albumKey(it) in sel }

    Column(Modifier.fillMaxSize()) {
        if (sel.isEmpty()) {
            TopBar("אלבומים") {
                IconButton(onClick = { act.go(Screen.Vault) }) { Text("🔒", fontSize = 20.sp) }
                TextButton(onClick = { creating = true }) { Text("＋ חדש") }
                SettingsButton { settings = true }
            }
        } else {
            SelectionBar(sel.size, "${fmtNum(selectedItems.size)} פריטים" + (sizeOf(ctx, selectedItems)?.let { " · $it" } ?: ""),
                onClear = { sel = emptySet() },
                onAll = { sel = (albums.map { albumKey(it) } + if (Prefs.aShowFolders) buckets.map { folderKey(it.key) } else emptyList()).toSet() }) {
                BarAction("📤", "שיתוף", selectedItems.isNotEmpty()) { shareMedia(ctx, selectedItems) }
                QuickShareAction { pkg -> shareMedia(ctx, selectedItems, pkg) }
                BarAction("☁️", "לענן", selectedItems.isNotEmpty()) { albumsCloud = true }
                BarAction("📚", "איחוד לאלבום", selectedItems.isNotEmpty()) { addAlbum = selectedItems.map { it.id } }
                val allPinned = sel.isNotEmpty() && sel.all { it in Prefs.pins }
                BarAction("📌", if (allPinned) "ביטול הצמדה" else "הצמדה", sel.isNotEmpty()) {
                    if (allPinned) Prefs.unpin(sel) else Prefs.pin(sel)
                    toast(ctx, if (allPinned) "ההצמדה בוטלה" else "הוצמד לראש הרשימה · סידור בהגדרות"); sel = emptySet()
                }
                BarAction("✏️", "שינוי שם", selAlbums.size == 1 && sel.size == 1) { renaming = selAlbums.first() }
                BarAction("🙈", "הסתרה", sel.any { it.startsWith("b:") }) {
                    val f = sel.filter { it.startsWith("b:") }
                    Prefs.hideFolders(f); sel = emptySet()
                    toast(ctx, "${f.size} תיקיות הוסתרו · אפשר להחזיר בהגדרות")
                }
                BarAction("🗑️", "מחיקה", selAlbums.isNotEmpty()) { deleting = true }
            }
        }
        val covers = Prefs.aCovers
        val wideCols = wideColumnCount(Prefs.aCols, cellDp = 190)
        LazyVerticalGrid(
            GridCells.Fixed(if (covers) wideCols else 1),
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (ess != null) item(span = { GridItemSpan(maxLineSpan) }) {
                Text("מוצגים רק האלבומים החיוניים · אפשר לשנות בהגדרות", fontSize = 12.sp, color = Muted)
            }
            val pins = Prefs.pins
            val pinSection = Prefs.aPinMode == 0
            fun <T> pinFirst(list: List<T>, key: (T) -> String): List<T> =
                if (pins.isEmpty()) list
                else if (pinSection) list.filter { key(it) !in pins }
                else list.filter { key(it) in pins }.sortedBy { pins.indexOf(key(it)) } + list.filter { key(it) !in pins }
            fun header(t: String) = item(span = { GridItemSpan(maxLineSpan) }) { Text(t, fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 4.dp)) }
            for (section in albumsOrder()) when (section) {
                "pinned" -> if (pinSection && pins.isNotEmpty()) {
                    val pinned = pins.mapNotNull { k ->
                        albums.firstOrNull { albumKey(it) == k }?.let { Triple(k, it.itemIds.mapNotNull { id -> Repo.byId[id] }, it.name) }
                            ?: buckets.firstOrNull { folderKey(it.key) == k }?.let { Triple(k, it.items, it.title) }
                    }
                    if (pinned.isNotEmpty()) {
                        header("📌 מוצמדים")
                        items(pinned, key = { "pin-" + it.first }) { (k, its, name) ->
                            AlbumCard(its.firstOrNull(), name, its.size, k in sel, sel.isNotEmpty(), covers, if (k.startsWith("a:")) "📚" else "📁", pinned = true, synced = GPhotos.version >= 0 && GPhotos.isSynced(ctx, k),
                                onClick = {
                                    if (sel.isNotEmpty()) toggle(k)
                                    else if (k.startsWith("a:")) act.go(Screen.AlbumView(k.drop(2).toLong()))
                                    else act.go(Screen.Bucket(k.drop(2), name))
                                }, onLong = { long(k) })
                        }
                    }
                }
                "people" -> if (sel.isEmpty() && Prefs.aShowPeople) item(span = { GridItemSpan(maxLineSpan) }) { PeopleRow(act) }
                "events" -> if (sel.isEmpty() && Prefs.aShowEvents && events.isNotEmpty()) item(span = { GridItemSpan(maxLineSpan) }) { EventsRow(act, events) }
                "albums" -> if (Prefs.aShowAlbums) {
                    header("האלבומים שלי")
                    if (albums.isEmpty()) {
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            Text(
                                "עוד אין אלבומים. בגלריה, לחיצה ארוכה על תמונה בוחרת אותה, ואז \"לאלבום\". התמונות נשארות במקומן, האלבום רק מסדר אותן.",
                                color = Muted, fontSize = 14.sp,
                                modifier = Modifier.clip(RoundedCornerShape(12.dp)).background(CardBg).padding(14.dp),
                            )
                        }
                    }
                    items(pinFirst(albums) { albumKey(it) }, key = { albumKey(it) }) { a ->
                        val existing = a.itemIds.mapNotNull { Repo.byId[it] }
                        val k = albumKey(a)
                        AlbumCard(existing.firstOrNull(), a.name, existing.size, k in sel, sel.isNotEmpty(), covers, "📚", pinned = k in pins, synced = GPhotos.version >= 0 && GPhotos.isSynced(ctx, k),
                            onClick = { if (sel.isNotEmpty()) toggle(k) else act.go(Screen.AlbumView(a.id)) }, onLong = { long(k) })
                    }
                }
                "folders" -> if (Prefs.aShowFolders) {
                    header("תיקיות במכשיר")
                    items(pinFirst(buckets) { folderKey(it.key) }, key = { folderKey(it.key) }) { f ->
                        val k = folderKey(f.key)
                        AlbumCard(f.items.firstOrNull(), f.title, f.items.size, k in sel, sel.isNotEmpty(), covers, "📁", pinned = k in pins, synced = GPhotos.version >= 0 && GPhotos.isSynced(ctx, k),
                            onClick = { if (sel.isNotEmpty()) toggle(k) else act.go(Screen.Bucket(f.key, f.title)) }, onLong = { long(k) })
                    }
                }
            }
        }
    }
    if (albumsCloud) CloudPickDialog(
        onDismiss = { albumsCloud = false },
        onCloud = { k -> albumsCloud = false; act.cloudQueue = selectedItems.map { File(it.data) }; sel = emptySet(); act.openCloud(k) },
        onPhotos = {
            albumsCloud = false
            // every chosen album / folder becomes its own album in Google Photos
            val jobs = sel.mapNotNull { k ->
                albums.firstOrNull { albumKey(it) == k }?.let { a -> Triple(k, a.name, a.itemIds.mapNotNull { Repo.byId[it] }) }
                    ?: buckets.firstOrNull { folderKey(it.key) == k }?.let { f -> Triple(k, f.title, f.items) }
            }.filter { it.third.isNotEmpty() }
            sel = emptySet(); act.uploadToGooglePhotos(jobs)
        },
    ) { pkg -> albumsCloud = false; shareMedia(ctx, selectedItems, pkg); sel = emptySet() }
    if (creating) NameDialog("אלבום חדש", ok = "יצירה", onDismiss = { creating = false }) { name ->
        Db.get(ctx).createAlbum(name); creating = false
        scope.launch { Repo.reloadAlbums(ctx) }
    }
    if (settings) AlbumsSettings { settings = false }
    addAlbum?.let { ids -> AddToAlbumDialog(ids) { addAlbum = null; sel = emptySet() } }
    renaming?.let { a ->
        NameDialog("שינוי שם האלבום", a.name, onDismiss = { renaming = null }) { n ->
            Db.get(ctx).renameAlbum(a.id, n); renaming = null; sel = emptySet()
            scope.launch { Repo.reloadAlbums(ctx) }
        }
    }
    if (deleting) {
        val folders = sel.count { it.startsWith("b:") }
        ConfirmDialog(
            "למחוק ${if (selAlbums.size == 1) "את האלבום" else "${selAlbums.size} אלבומים"}?",
            "רק האלבומים יימחקו. התמונות עצמן נשארות בגלריה." + if (folders > 0) "\nתיקיות המכשיר שנבחרו לא יימחקו." else "",
            "מחיקה", onDismiss = { deleting = false },
        ) {
            selAlbums.forEach { Db.get(ctx).deleteAlbum(it.id) }
            deleting = false; sel = emptySet()
            scope.launch { Repo.reloadAlbums(ctx) }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun AlbumCard(cover: MediaItem?, name: String, count: Int, selected: Boolean, selecting: Boolean, covers: Boolean, emoji: String, pinned: Boolean = false, synced: Boolean = false, onClick: () -> Unit, onLong: () -> Unit) {
    if (!covers) {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                .background(if (selected) MaterialTheme.colorScheme.secondaryContainer else CardBg)
                .combinedClickable(onClick = onClick, onLongClick = onLong).padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (selecting) SelectDot(selected, 24.dp) else Text(emoji, fontSize = 22.sp)
            Spacer(Modifier.size(12.dp))
            Text(name, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            if (synced) Box(Modifier.padding(end = 6.dp)) { GPhotosIcon(16.dp) }
            if (pinned) Text("📌", fontSize = 13.sp, modifier = Modifier.padding(end = 6.dp))
            Text(fmtNum(count), color = Muted, fontSize = 13.sp)
        }
        return
    }
    Column(Modifier.clip(RoundedCornerShape(14.dp)).combinedClickable(onClick = onClick, onLongClick = onLong)) {
        Box {
            Thumb(cover, Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(14.dp))
                .then(if (selected) Modifier.padding(6.dp).clip(RoundedCornerShape(12.dp)) else Modifier))
            if (selecting) Box(Modifier.align(Alignment.TopEnd).padding(8.dp)) { SelectDot(selected, 24.dp) }
            if (synced) Box(Modifier.align(Alignment.BottomStart).padding(6.dp).clip(CircleShape).background(Color.White).padding(3.dp)) { GPhotosIcon(18.dp) }
            if (pinned) Text("📌", fontSize = 14.sp, modifier = Modifier.align(Alignment.TopStart).padding(6.dp)
                .clip(CircleShape).background(Color(0xAA000000)).padding(horizontal = 5.dp, vertical = 3.dp))
        }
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
    val items = remember(album, Repo.media, Prefs.gNewest) {
        album.itemIds.mapNotNull { Repo.byId[it] }.sortedByDescending { it.date }.let { if (Prefs.gNewest) it else it.asReversed() }
    }
    var selected by remember { mutableStateOf(setOf<Long>()) }
    var menu by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var addAlbum by remember { mutableStateOf(false) }
    var settings by remember { mutableStateOf(false) }
    BackHandler(selected.isNotEmpty()) { selected = emptySet() }
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).statusBarsPadding().navigationBarsPadding()) {
        if (selected.isEmpty()) {
            TopBar(album.name, "${fmtNum(items.size)} פריטים", onBack = { act.back() }) {
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "עוד") }
                    DropdownMenu(menu, { menu = false }) {
                        DropdownMenuItem({ Text("שינוי שם") }, { menu = false; renaming = true })
                        DropdownMenuItem({ Text("▶️ מצגת") }, { menu = false; act.go(Screen.Slideshow(items.map { it.id }, album.name)) })
                        DropdownMenuItem({ Text("שיתוף כל האלבום") }, { menu = false; shareMedia(ctx, items) })
                        quickTarget(ctx)?.let { t ->
                            DropdownMenuItem({ Text("שליחת כל האלבום ב${t.first}") }, { menu = false; shareMedia(ctx, items, t.second) })
                        }
                        DropdownMenuItem({ Text(if (GPhotos.version >= 0 && GPhotos.isSynced(ctx, "a:${album.id}")) "☁️ עדכון בגוגל תמונות (מסונכרן)" else "☁️ העלאה לגוגל תמונות") }, { menu = false; act.uploadToGooglePhotos("a:${album.id}", album.name, items) })
                        DropdownMenuItem({ Text("הגדרות תצוגה") }, { menu = false; settings = true })
                        DropdownMenuItem({ Text("מחיקת האלבום", color = Danger) }, { menu = false; deleting = true })
                    }
                }
            }
        } else {
            val sel = items.filter { it.id in selected }
            SelectionBar(selected.size, sizeOf(ctx, sel), onClear = { selected = emptySet() }, onAll = { selected = items.map { it.id }.toSet() }) {
                BarAction("➖", "הסרה") {
                    Db.get(ctx).removeFromAlbum(album.id, selected); selected = emptySet()
                    scope.launch { Repo.reloadAlbums(ctx) }
                }
                PhotoActions(act, sel, { selected = emptySet() })
            }
        }
        MediaGrid(items, s.grid, selected, { selected = it }, { i -> act.go(Screen.Viewer(items.map { it.id }, i)) },
            empty = "האלבום ריק. בחר תמונות בגלריה בלחיצה ארוכה והוסף אותן לכאן.")
    }
    if (addAlbum) AddToAlbumDialog(selected) { addAlbum = false; selected = emptySet() }
    if (settings) GallerySettings { settings = false }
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
    val items = remember(Repo.media, s.key, Prefs.aMerge, Prefs.gNewest) {
        Repo.media.filter { Repo.bucketKey(it) == s.key }.let { if (Prefs.gNewest) it else it.asReversed() }
    }
    var selected by remember { mutableStateOf(setOf<Long>()) }
    var addAlbum by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var settings by remember { mutableStateOf(false) }
    var toAlbum by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    BackHandler(selected.isNotEmpty()) { selected = emptySet() }
    if (toAlbum) NameDialog("הפיכה לאלבום", s.name, ok = "יצירה", onDismiss = { toAlbum = false }) { n ->
        toAlbum = false
        val db = Db.get(ctx); db.addToAlbum(db.createAlbum(n), items.map { it.id })
        Prefs.hideFolders(listOf("b:${s.key}"))
        scope.launch { Repo.reloadAlbums(ctx) }
        toast(ctx, "נוצר האלבום \"$n\" והתיקייה הוסתרה מהלשונית")
        act.back()
    }
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).statusBarsPadding().navigationBarsPadding()) {
        if (selected.isEmpty()) TopBar(s.name, "${fmtNum(items.size)} פריטים · תיקייה במכשיר", onBack = { act.back() }) {
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "עוד") }
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem({ Text("▶️ מצגת") }, { menu = false; act.go(Screen.Slideshow(items.map { it.id }, s.name)) })
                    DropdownMenuItem({ Text("📚 הפיכה לאלבום") }, { menu = false; toAlbum = true })
                    DropdownMenuItem({ Text("🙈 הסתרה מלשונית האלבומים") }, { menu = false; Prefs.hideFolders(listOf("b:${s.key}")); toast(ctx, "התיקייה הוסתרה · אפשר להחזיר בהגדרות"); act.back() })
                    DropdownMenuItem({ Text("פתיחה בקבצים") }, { menu = false; act.openInFiles(items.firstOrNull()?.let { File(it.data).parentFile }) })
                    DropdownMenuItem({ Text("שיתוף כל התיקייה") }, { menu = false; shareMedia(ctx, items) })
                    DropdownMenuItem({ Text(if (GPhotos.version >= 0 && GPhotos.isSynced(ctx, "b:${s.key}")) "☁️ עדכון בגוגל תמונות (מסונכרן)" else "☁️ העלאה לגוגל תמונות") }, { menu = false; act.uploadToGooglePhotos("b:${s.key}", s.name, items) })
                    DropdownMenuItem({ Text("הגדרות תצוגה") }, { menu = false; settings = true })
                }
            }
        }
        else {
            val sel = items.filter { it.id in selected }
            SelectionBar(selected.size, sizeOf(ctx, sel), onClear = { selected = emptySet() }, onAll = { selected = items.map { it.id }.toSet() }) {
                PhotoActions(act, sel, { selected = emptySet() })
            }
        }
        MediaGrid(items, s.grid, selected, { selected = it }, { i -> act.go(Screen.Viewer(items.map { it.id }, i)) })
    }
    if (addAlbum) AddToAlbumDialog(selected) { addAlbum = false; selected = emptySet() }
    if (settings) GallerySettings { settings = false }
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
    var menu by remember { mutableStateOf(false) }
    var photosOne by remember { mutableStateOf<MediaItem?>(null) }
    var sederOne by remember { mutableStateOf<MediaItem?>(null) }
    val vScope = rememberCoroutineScope()
    var memDlg by remember { mutableStateOf(false) }
    var textDlg by remember { mutableStateOf(false) }
    var speedDlg by remember { mutableStateOf(false) }
    var gifDlg by remember { mutableStateOf(false) }
    val videoCtl = remember { VideoCtl() }
    LaunchedEffect(pager.currentPage) { zoomed = false }
    val cur = items[pager.currentPage.coerceIn(0, items.lastIndex)]

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        HorizontalPager(pager, userScrollEnabled = !zoomed, key = { items[it].id }, beyondViewportPageCount = 1) { p ->
            val m = items[p]
            if (m.isVideo) VideoPage(m, isCurrent = p == pager.currentPage, ctl = videoCtl, chrome = chrome) { chrome = !chrome }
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
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "עוד", tint = Color.White) }
                    DropdownMenu(menu, { menu = false }) {
                        DropdownMenuItem({ Text("✏️ עריכה") }, { menu = false
                            if (cur.isVideo) act.go(Screen.VideoEdit(cur.id))
                            else if (Prefs.gEditorPkg.isEmpty() || !isInstalled(ctx, Prefs.gEditorPkg)) act.go(Screen.Editor(cur.id))
                            else openMediaWith(ctx, cur, Intent.ACTION_EDIT)
                        })
                        val favNow = Favorites.isFav(cur.id)
                        DropdownMenuItem({ Text(if (favNow) "🤍 הסרה ממועדפים" else "❤️ מועדף") }, { menu = false
                            vScope.launch { val added = Favorites.toggle(ctx, listOf(cur.id)); toast(ctx, if (added) "נוסף למועדפים" else "הוסר מהמועדפים") }
                        })
                        DropdownMenuItem({ Text("ℹ️ פרטים") }, { menu = false; info = true })
                        DropdownMenuItem({ Text("▶️ מצגת מכאן") }, { menu = false; act.go(Screen.Slideshow(items.map { it.id }, "מצגת", pager.currentPage)) })
                        if (!cur.isVideo) DropdownMenuItem({ Text("🔤 טקסט ו-QR מהתמונה") }, { menu = false; textDlg = true })
                        if (cur.isVideo) {
                            DropdownMenuItem({ Text("⏩ מהירות ניגון") }, { menu = false; speedDlg = true })
                            DropdownMenuItem({ Text("🖼️ חילוץ פריים כתמונה") }, { menu = false
                                val pos = videoCtl.positionMs()
                                vScope.launch {
                                    val ok = withContext(Dispatchers.IO) { extractFrame(ctx, cur, pos) }
                                    toast(ctx, if (ok) "הפריים נשמר לגלריה (Pictures/Frames)" else "לא הצלחתי לחלץ פריים מהסרטון")
                                    if (ok) act.reload()
                                }
                            })
                            DropdownMenuItem({ Text("🎞️ יצירת GIF מהסרטון") }, { menu = false; gifDlg = true })
                        }
                        if (!cur.isVideo && SederYom.installed(ctx)) {
                            if (cur.isScreenshot) DropdownMenuItem({ Text("📅 ליומן") }, { menu = false; SederYom.eventFrom(ctx, cur) })
                            else if (Repo.analysis[cur.id]?.isDocument == true) DropdownMenuItem({ Text("📄 ל-PDF") }, { menu = false; SederYom.scan(ctx, listOf(cur)) })
                        }
                        if (!cur.isVideo) DropdownMenuItem({ Text("עריכה באפליקציה אחרת") }, { menu = false; openMediaWith(ctx, cur, Intent.ACTION_EDIT, chooser = true) })
                        if (!cur.isVideo) DropdownMenuItem({ Text("הגדרה בתור… (רקע / איש קשר)") }, { menu = false; openMediaWith(ctx, cur, Intent.ACTION_ATTACH_DATA) })
                        DropdownMenuItem({ Text("פתיחה באמצעות…") }, { menu = false; openMediaWith(ctx, cur, Intent.ACTION_VIEW) })
                        DropdownMenuItem({ Text("הצגה בתיקייה (קבצים)") }, { menu = false; act.openInFiles(File(cur.data).parentFile) })
                        if (!cur.isVideo) DropdownMenuItem({ Text("💝 הוספה ל'הזכרונות שלנו'") }, { menu = false; memDlg = true })
                        CloudKind.entries.forEach { k ->
                            DropdownMenuItem({ Text("העלאה ל-${k.title}") }, { menu = false; act.cloudQueue = listOf(File(cur.data)); act.openCloud(k) })
                        }
                        DropdownMenuItem({ Text("העלאה לגוגל תמונות…") }, { menu = false; photosOne = cur })
                        if (!cur.isVideo && SederYom.installed(ctx)) DropdownMenuItem({ Text("🗂️ לסדר יום…") }, { menu = false; sederOne = cur })
                        DropdownMenuItem({ Text("🔒 העברה לתיקייה הנעולה") }, { menu = false; act.lockMedia(listOf(cur)) })
                    }
                }
                photosOne?.let { GPhotosTargetDialog(listOf(it)) { photosOne = null } }
                sederOne?.let { SederYomDialog(listOf(it)) { sederOne = null } }
            }
            // same actions, order and customization as selecting the photo in the gallery
            Row(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color(0x99000000)).navigationBarsPadding()
                    .horizontalScroll(rememberScrollState()).padding(vertical = 8.dp, horizontal = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterHorizontally),
            ) {
                PhotoActions(act, listOf(cur), onClear = {}, onRemoved = { act.back() }, dark = true)
            }
        }
    }
    if (info) InfoDialog(cur) { info = false }
    if (textDlg) TextExtractDialog(cur) { textDlg = false }
    if (speedDlg) VideoSpeedDialog(videoCtl) { speedDlg = false }
    if (gifDlg) GifDialog(act, cur, videoCtl) { gifDlg = false }
    if (memDlg) MemoriesDialog(act, listOf(cur)) { memDlg = false }
}

/** Viewer page for a row whose file is missing/corrupt: details and a
 *  clear explanation instead of an empty black screen. Deletion stays
 *  available from the viewer's action bar below. */
@Composable
fun UnreadablePage(m: MediaItem) {
    val ctx = LocalContext.current
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("⚠️", fontSize = 52.sp)
        Spacer(Modifier.height(12.dp))
        Text("הפריט לא קריא", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        Text(
            "הרשומה קיימת בטלפון אבל הקובץ עצמו חסר, ריק או פגום, ולכן אי אפשר להציג אותו. " +
            "אפשר למחוק אותו בכפתור המחיקה למטה.",
            color = Color(0xCCFFFFFF), fontSize = 14.sp,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
        Spacer(Modifier.height(16.dp))
        Column(Modifier.fillMaxWidth()) {
            listOf(
                "שם" to m.name.ifBlank { "—" },
                "תיקייה" to (m.path.trimEnd('/').ifBlank { m.bucket.ifBlank { "—" } }),
                "גודל" to fmtSize(ctx, m.size),
                "תאריך" to fmtDate(m.date),
                "סוג" to m.mime.ifBlank { if (m.isVideo) "וידאו" else "תמונה" },
            ).forEach { (k, v) ->
                Row(Modifier.padding(vertical = 3.dp)) {
                    Text(k, color = Color(0x99FFFFFF), fontSize = 13.sp, modifier = Modifier.width(64.dp))
                    Text(v, color = Color.White, fontSize = 13.sp)
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ZoomImage(m: MediaItem, onZoom: (Boolean) -> Unit, onTap: () -> Unit) {
    if (m.unreadable) { UnreadablePage(m); return }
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
        SubcomposeAsyncImage(
            model = m.uri, contentDescription = null, contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize().graphicsLayer {
                scaleX = scale; scaleY = scale; translationX = offset.x; translationY = offset.y
            },
            error = { UnreadablePage(m) },
        )
    }
}

@Composable
fun VideoPage(m: MediaItem, isCurrent: Boolean, ctl: VideoCtl? = null, chrome: Boolean = true, onTap: () -> Unit) {
    if (m.unreadable) { UnreadablePage(m); return }
    val ctx = LocalContext.current
    var playing by remember { mutableStateOf(false) }
    LaunchedEffect(isCurrent) { if (!isCurrent) playing = false }
    if (playing) {
        // keep the player controls (progress bar, settings) above the
        // viewer's bottom action bar while the chrome is visible
        ExoVideo(m.uri, Modifier.fillMaxSize().navigationBarsPadding()
            .padding(bottom = if (chrome) 84.dp else 0.dp),
            onEnded = { playing = false }, onError = { playing = false },
            onPlayer = { p -> ctl?.player = p; ctl?.applySpeed() })
        return
    }
    Box(Modifier.fillMaxSize().pointerInput(m.id) { detectTapGestures(onTap = { onTap() }) }, contentAlignment = Alignment.Center) {
        SubcomposeAsyncImage(model = m.uri, contentDescription = null, contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize(), error = { UnreadablePage(m) })
        Box(
            Modifier.size(76.dp).clip(CircleShape).background(Color(0xAA000000)).clickable {
                if (!Prefs.gExternalPlayer) { playing = true; return@clickable }
                try {
                    ctx.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(m.uri, m.mime.ifBlank { "video/*" })
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                } catch (e: Exception) { playing = true }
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
