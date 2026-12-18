package com.ilan.gallery

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.text.format.Formatter
import android.widget.Toast
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

val Accent = Color(0xFF4F6FE8)
val Bg = Color(0xFFF6F7FB)
val Muted = Color(0xFF6B7080)
val he: Locale = Locale("he")

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = lightColorScheme(
            primary = Accent, background = Bg, surface = Color.White,
            secondaryContainer = Color(0xFFE3E8FC), onSecondaryContainer = Color(0xFF1D2A6B),
        )
    ) {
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

fun shareMedia(ctx: Context, items: List<MediaItem>) {
    if (items.isEmpty()) return
    val uris = ArrayList<Uri>(items.map { it.uri })
    val i = if (uris.size == 1) Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0])
    else Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
    i.type = when {
        items.all { !it.isVideo } -> "image/*"
        items.all { it.isVideo } -> "video/*"
        else -> "*/*"
    }
    i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    ctx.startActivity(Intent.createChooser(i, "שיתוף"))
}

@Composable
fun TopBar(title: String, subtitle: String? = null, onBack: (() -> Unit)? = null, actions: @Composable () -> Unit = {}) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null) IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "חזרה") }
        else Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 22.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle != null) Text(subtitle, fontSize = 13.sp, color = Muted, maxLines = 1)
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

@Composable
fun ConfirmDialog(title: String, body: String, ok: String, onDismiss: () -> Unit, onOk: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(body) },
        confirmButton = { TextButton(onClick = onOk) { Text(ok, color = Color(0xFFD93A3A)) } },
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
        toast(ctx, "נוסף לאלבום \"$name\"")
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
                    Text("＋  אלבום חדש", color = Accent, fontWeight = FontWeight.Bold,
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

@Composable
fun Thumb(m: MediaItem?, modifier: Modifier) {
    Box(modifier.background(Color(0xFFE4E6EE))) {
        if (m != null) {
            AsyncImage(
                model = ImageRequest.Builder(LocalContext.current).data(m.uri).size(360).build(),
                contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

private sealed class GridEntry {
    data class Header(val label: String) : GridEntry()
    data class Cell(val item: MediaItem, val index: Int) : GridEntry()
}

/** Photo grid grouped by month, with long-press multi-select */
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
) {
    val entries = remember(items) {
        val out = ArrayList<GridEntry>(items.size + 24)
        var last = ""
        items.forEachIndexed { i, m ->
            val label = monthLabel(m.date)
            if (label != last) { out += GridEntry.Header(label); last = label }
            out += GridEntry.Cell(m, i)
        }
        out
    }
    if (items.isEmpty()) {
        Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text(empty, color = Muted) }
        return
    }
    LazyVerticalGrid(
        columns = GridCells.Fixed(4),
        state = state,
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 2.dp, end = 2.dp, bottom = 12.dp),
    ) {
        items(
            entries,
            key = { e -> if (e is GridEntry.Header) "h" + e.label else "c" + (e as GridEntry.Cell).item.id },
            span = { e -> if (e is GridEntry.Header) GridItemSpan(maxLineSpan) else GridItemSpan(1) },
            contentType = { e -> if (e is GridEntry.Header) 0 else 1 },
        ) { e ->
            when (e) {
                is GridEntry.Header -> Text(
                    e.label, fontWeight = FontWeight.Bold, fontSize = 15.sp,
                    modifier = Modifier.padding(start = 12.dp, end = 12.dp, top = 16.dp, bottom = 6.dp),
                )
                is GridEntry.Cell -> {
                    val m = e.item
                    val sel = m.id in selected
                    Box(
                        Modifier.padding(1.5.dp).aspectRatio(1f).clip(RoundedCornerShape(4.dp))
                            .combinedClickable(
                                onClick = {
                                    if (selected.isNotEmpty()) onSelect(if (sel) selected - m.id else selected + m.id)
                                    else onOpen(e.index)
                                },
                                onLongClick = { onSelect(if (sel) selected - m.id else selected + m.id) },
                            )
                    ) {
                        Thumb(m, Modifier.fillMaxSize().then(if (sel) Modifier.padding(8.dp).clip(RoundedCornerShape(6.dp)) else Modifier))
                        if (m.isVideo) {
                            Row(Modifier.align(Alignment.BottomStart).padding(4.dp)
                                .background(Color(0x88000000), RoundedCornerShape(6.dp)).padding(horizontal = 4.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Filled.PlayArrow, null, tint = Color.White, modifier = Modifier.size(14.dp))
                                Text(fmtDuration(m.duration), color = Color.White, fontSize = 11.sp)
                            }
                        }
                        if (selected.isNotEmpty()) {
                            Box(
                                Modifier.align(Alignment.TopEnd).padding(5.dp).size(22.dp).clip(CircleShape)
                                    .background(if (sel) Accent else Color(0x55000000))
                                    .border(1.5.dp, Color.White, CircleShape),
                                contentAlignment = Alignment.Center,
                            ) { if (sel) Icon(Icons.Filled.Check, null, tint = Color.White, modifier = Modifier.size(15.dp)) }
                        }
                    }
                }
            }
        }
    }
}

/** Bar shown instead of the title while photos are selected */
@Composable
fun SelectionBar(count: Int, onClear: () -> Unit, actions: @Composable () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        TextButton(onClick = onClear) { Text("ביטול") }
        Text("נבחרו ${fmtNum(count)}", fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
        actions()
    }
}

@Composable
fun BarAction(emoji: String, label: String, onClick: () -> Unit) {
    Column(
        Modifier.clip(RoundedCornerShape(10.dp)).clickable(onClick = onClick).padding(horizontal = 8.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(emoji, fontSize = 18.sp)
        Text(label, fontSize = 11.sp, color = Muted)
    }
}
