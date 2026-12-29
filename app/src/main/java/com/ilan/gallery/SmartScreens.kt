package com.ilan.gallery

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Everything a selection bar of photos usually offers */
@Composable
fun PhotoActions(act: MainActivity, sel: List<MediaItem>, onClear: () -> Unit, onRemoved: () -> Unit = onClear, dark: Boolean = false, extra: @Composable () -> Unit = {}) {
    val ctx = LocalContext.current
    var album by remember { mutableStateOf(false) }
    var memories by remember { mutableStateOf(false) }
    var cloudPick by remember { mutableStateOf(false) }
    var sederYom by remember { mutableStateOf(false) }
    var lockAsk by remember { mutableStateOf(false) }
    var textAsk by remember { mutableStateOf(false) }
    val favScope = rememberCoroutineScope()
    var photosPick by remember { mutableStateOf<List<MediaItem>?>(null) }
    extra()
    val hasSeder = remember { SederYom.installed(ctx) }
    val allFav = sel.isNotEmpty() && sel.all { Favorites.isFav(it.id) }
    // order, visibility, look and the "עוד" menu come from the settings ("פעולות אחרי בחירה")
    val qt = quickTarget(ctx)
    ActionItems(SelActions, dark = dark, items = listOfNotNull(
        ActItem("cloud", "☁️", "לענן") { cloudPick = true },
        ActItem("album", "📚", "לאלבום") { album = true },
        ActItem("share", "📤", "שיתוף") { shareMedia(ctx, sel) },
        qt?.let { t -> ActItem("quick", "🟢", t.first, appIcon = t.second) { shareMedia(ctx, sel, t.second) } },
        ActItem("memories", "💝", "לזכרונות") { memories = true },
        if (hasSeder) ActItem("seder", "🗂️", "לסדר יום") { sederYom = true } else null,
        ActItem("fav", if (allFav) "🤍" else "❤️", if (allFav) "הסרה ממועדפים" else "מועדף") {
            favScope.launch { val added = Favorites.toggle(ctx, sel.map { it.id }); toast(ctx, if (added) "נוסף למועדפים" else "הוסר מהמועדפים"); onClear() }
        },
        ActItem("lock", "🔒", "לנעולה") { lockAsk = true },
        if (sel.size == 1 && !sel[0].isVideo) ActItem("text", "🔤", "טקסט ו-QR") { textAsk = true } else null,
        ActItem("delete", "🗑️", "מחיקה") { act.trash(sel) { onRemoved() } },
    ))
    if (textAsk && sel.size == 1) TextExtractDialog(sel[0]) { textAsk = false }
    if (album) AddToAlbumDialog(sel.map { it.id }) { album = false; onClear() }
    if (memories) MemoriesDialog(act, sel) { memories = false; onClear() }
    if (cloudPick) CloudPickDialog(
        onDismiss = { cloudPick = false },
        onCloud = { k -> cloudPick = false; act.cloudQueue = sel.map { java.io.File(it.data) }; onClear(); act.openCloud(k) },
        onPhotos = { cloudPick = false; photosPick = sel },
    ) { pkg -> cloudPick = false; shareMedia(ctx, sel, pkg); onClear() }
    photosPick?.let { GPhotosTargetDialog(it) { photosPick = null; onClear() } }
    if (sederYom) SederYomDialog(sel) { sederYom = false; onClear() }
    if (lockAsk) ConfirmDialog("להעביר לתיקייה הנעולה?", "${sel.size} פריטים ייצאו מהגלריה ויישמרו מוצפנים רק בתוך גלריה+, וייפתחו רק בטביעת אצבע או בקוד הטלפון. אפשר להחזיר אותם בכל רגע.", "העברה",
        onDismiss = { lockAsk = false }) { lockAsk = false; act.lockMedia(sel) { onRemoved() } }
}

/** Photos of each trip/event (keyed by photo id) → the place name, for searching by place */
fun placeIndex(events: List<PhotoEvent>): Map<Long, String> {
    val out = HashMap<Long, String>()
    for (e in events) Places.of(e.lat, e.lng)?.let { p -> e.items.forEach { out[it.id] = p } }
    return out
}

// ───────────────────────── search ─────────────────────────

private val examples = listOf("ים", "ילדים בים", "שקיעה", "אוכל", "קבלה", "כלב", "יום הולדת", "שלג", "צילומי מסך", "דצמבר 2025")

@Composable
fun SearchScreen(act: MainActivity, s: Screen.Search) {
    val ctx = LocalContext.current
    var q by remember { mutableStateOf(s.initial) }
    var res by remember { mutableStateOf<SearchResult?>(null) }
    var selected by remember { mutableStateOf(setOf<Long>()) }
    val focus = remember { FocusRequester() }
    val events = remember(Repo.media, Repo.analysis) { Events.build(Repo.media, Repo.analysis) }
    val places = remember(events, Places.names) { placeIndex(events) }
    val (done, total) = remember(Repo.media, Repo.analysis) { Repo.analysisProgress() }
    BackHandler(selected.isNotEmpty()) { selected = emptySet() }
    LaunchedEffect(Unit) { if (s.initial.isEmpty()) try { focus.requestFocus() } catch (_: Exception) {} }
    LaunchedEffect(q, Repo.media, Repo.analysis, places) {
        if (q.isBlank()) { res = null; return@LaunchedEffect }
        delay(250)
        res = withContext(Dispatchers.Default) { SmartSearch.run(q, Repo.media, Repo.analysis, places) }
    }
    val items = res?.items ?: emptyList()

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).statusBarsPadding().navigationBarsPadding()) {
        if (selected.isEmpty()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { act.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "חזרה") }
                OutlinedTextField(
                    value = q, onValueChange = { q = it }, singleLine = true,
                    placeholder = { Text("מה לחפש? למשל: ילדים בים") },
                    leadingIcon = { Icon(Icons.Filled.Search, null) },
                    trailingIcon = { if (q.isNotEmpty()) IconButton(onClick = { q = "" }) { Icon(Icons.Filled.Clear, "ניקוי") } },
                    shape = RoundedCornerShape(28.dp),
                    colors = OutlinedTextFieldDefaults.colors(unfocusedContainerColor = CardBg, focusedContainerColor = CardBg, unfocusedBorderColor = Color.Transparent),
                    modifier = Modifier.weight(1f).focusRequester(focus),
                )
            }
        } else {
            val sel = items.filter { it.id in selected }
            SelectionBar(selected.size, sizeOf(ctx, sel), onClear = { selected = emptySet() }, onAll = { selected = items.map { it.id }.toSet() }) {
                PhotoActions(act, sel, { selected = emptySet() })
            }
        }
        val r = res
        if (r == null) {
            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                Text("אפשר לחפש לפי מה שיש בתמונה, אנשים, מסמכים, מקום, חודש או שנה. הכל מזוהה בטלפון.", color = Muted, fontSize = 14.sp)
                Spacer(Modifier.height(12.dp))
                examples.chunked(3).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(bottom = 6.dp)) {
                        row.forEach { e -> AssistChip(onClick = { q = e }, label = { Text(e) }) }
                    }
                }
                if (done < total) {
                    Spacer(Modifier.height(12.dp))
                    Text("עדיין מזהה תמונות ברקע (${fmtNum(done)} מתוך ${fmtNum(total)}). התוצאות ישתפרו בהדרגה.", color = Muted, fontSize = 12.sp)
                }
            }
        } else {
            Text(
                buildString {
                    append("${fmtNum(items.size)} תוצאות")
                    if (r.understood.isNotEmpty()) append(" · חיפשתי: " + r.understood.joinToString(" + "))
                    if (r.ignored.isNotEmpty()) append(" · לא זוהה: " + r.ignored.joinToString(", "))
                },
                fontSize = 12.sp, color = Muted, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
            MediaGrid(items, s.grid, selected, { selected = it }, { i -> act.go(Screen.Viewer(items.map { it.id }, i)) },
                empty = if (done < total) "לא נמצא עדיין — הזיהוי עוד רץ ברקע" else "לא נמצאו תמונות")
        }
    }
}

// ───────────────────────── trips & events ─────────────────────────

/** Row of trip/event cards for the albums tab */
@Composable
fun EventsRow(act: MainActivity, events: List<PhotoEvent>) {
    val ctx = LocalContext.current
    LaunchedEffect(events, Prefs.calNames) { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { CalNames.load(ctx, events) } }
    if (events.isEmpty()) return
    // Stage 3: calendar permission is offered here, in context, with an
    // explanation — not requested at first launch. Trips work without it.
    var calExplain by remember { mutableStateOf(false) }
    var calOfferHidden by remember { mutableStateOf(false) }
    val calPerm = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { ok ->
        Prefs.calNames = ok; CalNames.names = emptyMap()
        if (!ok) { calOfferHidden = true; toast(ctx, "בלי גישה ליומן הטיולים יקבלו שם לפי המקום") }
    }
    if (calExplain) PermExplainDialog("גישה ליומן",
        "כדי לתת לטיולים ולאירועים שם מהיומן (למשל \"חופשה ביוון\") גלריה+ קוראת כותרות וזמנים של אירועים. השמות נשמרים רק בטלפון. בלי ההרשאה הטיולים יקבלו שם לפי המקום.",
        onDismiss = { calExplain = false; calOfferHidden = true }) {
        calExplain = false; calPerm.launch(android.Manifest.permission.READ_CALENDAR)
    }
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("טיולים ואירועים", fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            Text("${events.size}", color = Muted, fontSize = 13.sp)
        }
        if (!calOfferHidden && Prefs.calNames && !CalNames.canRead(ctx)) Row(
            Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("אפשר לתת לטיולים שם מהיומן", fontSize = 13.sp, color = Muted, modifier = Modifier.weight(1f))
            AssistChip(onClick = { calExplain = true }, label = { Text("הפעלה") })
            AssistChip(onClick = { calOfferHidden = true }, label = { Text("לא עכשיו") },
                modifier = Modifier.padding(start = 6.dp))
        }
        Spacer(Modifier.height(8.dp))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            items(events, key = { it.key }) { e ->
                Column(Modifier.width(150.dp).clip(RoundedCornerShape(14.dp)).clickable { act.go(Screen.Event(e.key)) }) {
                    Box {
                        Thumb(e.items.getOrNull(e.items.size / 2) ?: e.items.first(), Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(14.dp)))
                        Text(if (e.isTrip) "🧳" else "🎉", fontSize = 16.sp, modifier = Modifier.align(Alignment.TopEnd).padding(6.dp)
                            .background(Color(0x66000000), RoundedCornerShape(8.dp)).padding(horizontal = 4.dp))
                    }
                    Text(eventTitle(e), fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp, start = 4.dp))
                    Text("${eventDates(e)} · ${fmtNum(e.items.size)}", fontSize = 11.sp, color = Muted, maxLines = 1, modifier = Modifier.padding(start = 4.dp))
                }
            }
        }
    }
}

@Composable
fun EventScreen(act: MainActivity, s: Screen.Event) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val events = remember(Repo.media, Repo.analysis) { Events.build(Repo.media, Repo.analysis) }
    LaunchedEffect(events) { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { CalNames.load(ctx, events) } }
    val e = events.find { it.key == s.key }
    if (e == null) { LaunchedEffect(Unit) { act.back() }; return }
    val items = remember(e, Prefs.gNewest) { if (Prefs.gNewest) e.items else e.items.asReversed() }
    var selected by remember { mutableStateOf(setOf<Long>()) }
    var menu by remember { mutableStateOf(false) }
    var memories by remember { mutableStateOf(false) }
    var saveAs by remember { mutableStateOf(false) }
    BackHandler(selected.isNotEmpty()) { selected = emptySet() }
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).statusBarsPadding().navigationBarsPadding()) {
        if (selected.isEmpty()) {
            TopBar(eventTitle(e), "${eventDates(e)} · ${fmtNum(items.size)} פריטים", onBack = { act.back() }) {
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "עוד") }
                    DropdownMenu(menu, { menu = false }) {
                        DropdownMenuItem({ Text("▶️ מצגת") }, { menu = false; act.go(Screen.Slideshow(items.map { it.id }, eventTitle(e))) })
                        DropdownMenuItem({ Text("💝 שליחה ל'הזכרונות שלנו'") }, { menu = false; memories = true })
                        DropdownMenuItem({ Text("📚 שמירה כאלבום") }, { menu = false; saveAs = true })
                        DropdownMenuItem({ Text("📤 שיתוף הכל") }, { menu = false; shareMedia(ctx, items) })
                    }
                }
            }
        } else {
            val sel = items.filter { it.id in selected }
            SelectionBar(selected.size, sizeOf(ctx, sel), onClear = { selected = emptySet() }, onAll = { selected = items.map { it.id }.toSet() }) {
                PhotoActions(act, sel, { selected = emptySet() })
            }
        }
        MediaGrid(items, s.grid, selected, { selected = it }, { i -> act.go(Screen.Viewer(items.map { it.id }, i)) })
    }
    if (memories) MemoriesDialog(act, items, suggestTitle = eventTitle(e), suggestStart = e.start, suggestEnd = e.end,
        suggestPlace = Places.of(e.lat, e.lng) ?: "") { memories = false }
    if (saveAs) NameDialog("שמירה כאלבום", eventTitle(e), onDismiss = { saveAs = false }) { n ->
        saveAs = false
        val db = Db.get(ctx)
        db.addToAlbum(db.createAlbum(n), items.map { it.id })
        scope.launch { Repo.reloadAlbums(ctx) }
        toast(ctx, "האלבום \"$n\" נוצר")
    }
}

// ───────────────────────── cleanup ─────────────────────────

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun CleanupScreen(act: MainActivity, s: Screen.Cleanup) {
    val ctx = LocalContext.current
    var tab by remember { mutableIntStateOf(0) }
    var days by remember { mutableIntStateOf(30) }
    val dups = remember(Repo.media, Repo.analysis) { Cleanup.duplicates(Repo.media, Repo.analysis) }
    val shots = remember(Repo.media, days) { Cleanup.oldScreenshots(Repo.media, days) }
    val videos = remember(Repo.media) { Cleanup.bigVideos(Repo.media) }
    // suggested selection: everything except the best photo of each group / all old screenshots / nothing for videos
    var selected by remember(tab, dups, shots) {
        mutableStateOf(when (tab) { 0 -> dups.flatMap { it.drop(1) }.map { it.id }.toSet(); 1 -> shots.map { it.id }.toSet(); else -> emptySet() })
    }
    val (done, total) = remember(Repo.media, Repo.analysis) { Repo.analysisProgress() }
    val pool = when (tab) { 0 -> dups.flatten(); 1 -> shots; else -> videos }
    val sel = pool.filter { it.id in selected }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).statusBarsPadding().navigationBarsPadding()) {
        TopBar("ניקוי הגלריה", "מה שתבחר יעבור לסל המיחזור של הטלפון", onBack = { act.back() })
        LazyRow(contentPadding = PaddingValues(horizontal = 10.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            item { FilterChip(tab == 0, { tab = 0 }, { Text("כפולות ודומות · ${fmtNum(dups.sumOf { it.size - 1 })}") }) }
            item { FilterChip(tab == 1, { tab = 1 }, { Text("צילומי מסך ישנים · ${fmtNum(shots.size)}") }) }
            item { FilterChip(tab == 2, { tab = 2 }, { Text("סרטונים גדולים · ${fmtNum(videos.size)}") }) }
        }
        when (tab) {
            0 -> {
                if (done < total) Text("הזיהוי עוד רץ (${fmtNum(done)}/${fmtNum(total)}) — יימצאו עוד כפולות בהמשך.", fontSize = 12.sp, color = Muted,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
                if (dups.isEmpty()) Hint2("לא נמצאו תמונות כפולות או דומות")
                else LazyColumn(Modifier.weight(1f)) {
                    itemsIndexed(dups, key = { _, g -> g.first().id }) { _, g ->
                        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                            Text("${fmtDate(g.first().date)} · ${g.size} דומות", fontSize = 12.sp, color = Muted)
                            Spacer(Modifier.height(4.dp))
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                itemsIndexed(g, key = { _, m -> m.id }) { i, m ->
                                    val on = m.id in selected
                                    Box(Modifier.size(104.dp).clip(RoundedCornerShape(8.dp)).combinedClickable(
                                        onClick = { selected = if (on) selected - m.id else selected + m.id },
                                        onLongClick = { act.go(Screen.Viewer(g.map { it.id }, i)) })) {
                                        Thumb(m, Modifier.fillMaxSize().then(if (on) Modifier.padding(6.dp).clip(RoundedCornerShape(6.dp)) else Modifier))
                                        Box(Modifier.align(Alignment.TopEnd).padding(4.dp)) { SelectDot(on, 22.dp) }
                                        if (i == 0) Text("הכי טובה", color = Color.White, fontSize = 10.sp,
                                            modifier = Modifier.align(Alignment.BottomStart).padding(4.dp).background(Color(0xAA1E9E74), RoundedCornerShape(6.dp)).padding(horizontal = 4.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            }
            1 -> {
                LazyRow(contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(listOf(7, 30, 90, 365)) { d -> FilterChip(days == d, { days = d }, { Text(if (d == 365) "ישנים משנה" else "ישנים מ-$d ימים") }) }
                }
                Box(Modifier.weight(1f)) {
                    MediaGrid(shots, s.grid, selected, { selected = it }, { i -> act.go(Screen.Viewer(shots.map { it.id }, i)) }, empty = "אין צילומי מסך ישנים")
                }
            }
            else -> Box(Modifier.weight(1f)) {
                MediaGrid(videos, s.grid2, selected, { selected = it }, { i -> act.go(Screen.Viewer(videos.map { it.id }, i)) }, empty = "אין סרטונים מעל 100MB", grouped = false)
            }
        }
        Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("נבחרו ${fmtNum(sel.size)} · ${fmtSize(ctx, sel.sumOf { it.size })}", modifier = Modifier.weight(1f))
            Button(enabled = sel.isNotEmpty(), onClick = { act.trash(sel) { selected = emptySet() } }) { Text("לסל המיחזור") }
        }
    }
}

@Composable
private fun Hint2(t: String) = Text(t, color = Muted, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(32.dp))


/** Photos taken between two moments — opened from a day or an event in סדר יום */
@Composable
fun RangeScreen(act: MainActivity, s: Screen.Range) {
    val items = remember(Repo.media, s, Prefs.gNewest) {
        Repo.media.filter { it.date in s.start until s.end }.let { if (Prefs.gNewest) it else it.asReversed() }
    }
    var selected by remember { mutableStateOf(setOf<Long>()) }
    BackHandler(selected.isNotEmpty()) { selected = emptySet() }
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).statusBarsPadding().navigationBarsPadding()) {
        if (selected.isEmpty()) TopBar(s.title.ifBlank { "תמונות מהיומן" },
            "${fmtDay(s.start)} – ${fmtDay(s.end - 1)} · " + if (items.isEmpty()) "אין תמונות בטווח הזה" else "${fmtNum(items.size)} פריטים",
            onBack = { act.back() }) {
            if (items.isNotEmpty()) IconButton(onClick = { act.go(Screen.Slideshow(items.map { it.id }, s.title.ifBlank { "מצגת" })) }) {
                Text("▶️", fontSize = 18.sp)
            }
        }
        else {
            val sel = items.filter { it.id in selected }
            SelectionBar(sel.size, null, onClear = { selected = emptySet() }, onAll = { selected = items.map { it.id }.toSet() }) {
                PhotoActions(act, sel, { selected = emptySet() })
            }
        }
        MediaGrid(items, s.grid, selected, { selected = it }, { i -> act.go(Screen.Viewer(items.map { it.id }, i)) },
            empty = if (!Repo.loaded) "טוען…" else "אין תמונות בטווח הזה\n${fmtDay(s.start)} – ${fmtDay(s.end - 1)}")
    }
}
