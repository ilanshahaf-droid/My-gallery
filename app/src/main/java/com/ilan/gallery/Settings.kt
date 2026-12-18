package com.ilan.gallery

import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty

private class PInt(private val key: String, private val def: Int) : ReadWriteProperty<Any?, Int> {
    private var st: MutableIntState? = null
    private fun s() = st ?: mutableIntStateOf(Prefs.sp.getInt(key, def)).also { st = it }
    override fun getValue(thisRef: Any?, property: KProperty<*>) = s().intValue
    override fun setValue(thisRef: Any?, property: KProperty<*>, value: Int) {
        s().intValue = value; Prefs.sp.edit().putInt(key, value).apply()
    }
}

private class PBool(private val key: String, private val def: Boolean) : ReadWriteProperty<Any?, Boolean> {
    private var st: MutableState<Boolean>? = null
    private fun s() = st ?: mutableStateOf(Prefs.sp.getBoolean(key, def)).also { st = it }
    override fun getValue(thisRef: Any?, property: KProperty<*>) = s().value
    override fun setValue(thisRef: Any?, property: KProperty<*>, value: Boolean) {
        s().value = value; Prefs.sp.edit().putBoolean(key, value).apply()
    }
}

val Accents = listOf(
    Color(0xFF4F6FE8), Color(0xFF1E9E74), Color(0xFF8E4FE0),
    Color(0xFFE0654F), Color(0xFFD6457A), Color(0xFF3D7FA3), Color(0xFF55606E),
)

/** Quick-share targets: name, package */
val QuickTargets = listOf(
    "ללא" to "", "וואטסאפ" to "com.whatsapp", "Gmail" to "com.google.android.gm",
    "OneDrive" to "com.microsoft.skydrive", "Google Drive" to "com.google.android.apps.docs",
)

fun isInstalled(ctx: Context, pkg: String): Boolean = pkg.isNotEmpty() && try {
    ctx.packageManager.getPackageInfo(pkg, 0); true
} catch (_: PackageManager.NameNotFoundException) { false }

object Prefs {
    lateinit var sp: SharedPreferences
    fun init(ctx: Context) { sp = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE) }

    // design (all tabs)
    var theme by PInt("theme", 0)              // 0 system, 1 light, 2 dark
    var accent by PInt("accent", 0)
    var haptic by PBool("haptic", true)        // vibrate when selection starts
    var quickTarget by PInt("quick_target", 1) // index in QuickTargets

    // gallery
    var gCols by PInt("g_cols", 4)
    var gGroup by PInt("g_group", 0)           // 0 days, 1 months, 2 none
    var gNewest by PBool("g_newest", true)
    var gShowDur by PBool("g_dur", true)
    var gRound by PBool("g_round", true)
    var gHeaderSelect by PBool("g_header_select", true)
    var gShowSize by PBool("g_show_size", true)
    var shareReduced by PBool("share_reduced", false)

    // albums
    var aCols by PInt("a_cols", 2)
    var aSort by PInt("a_sort", 0)             // 0 newest, 1 name, 2 size
    var aShowFolders by PBool("a_folders", true)
    var aMinFolder by PInt("a_min_folder", 0)  // hide device folders with fewer items

    // files
    var fHidden by PBool("f_hidden", false)
    var fFoldersFirst by PBool("f_folders_first", true)
    var fSort by PInt("f_sort", 0)             // 0 name, 1 date, 2 size, 3 type
    var fDesc by PBool("f_desc", false)
    var fSelectDirs by PBool("f_select_dirs", true)
    var fZip by PBool("f_zip", false)          // share several files as one zip
}

// ───────────────────────── settings sheet ─────────────────────────

@Composable
fun SettingsSheet(title: String, onDismiss: () -> Unit, content: @Composable () -> Unit) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
                Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onDismiss) { Icon(Icons.Filled.Close, "סגירה") }
                    Text(title, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                }
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp)) {
                    content()
                    Spacer(Modifier.height(32.dp))
                }
            }
        }
    }
}

@Composable
fun SetSection(title: String, content: @Composable () -> Unit) {
    Text(title, fontWeight = FontWeight.Bold, fontSize = 15.sp, color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 18.dp, bottom = 8.dp))
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.surface).padding(vertical = 4.dp)
    ) { content() }
}

@Composable
fun SetSwitch(label: String, sub: String? = null, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable { onChange(!checked) }.padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(label)
            if (sub != null) Text(sub, fontSize = 12.sp, color = Muted)
        }
        Switch(checked, onChange)
    }
}

@Composable
fun SetChoice(label: String, options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Text(label)
        Spacer(Modifier.height(6.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            options.forEachIndexed { i, o -> FilterChip(selected = i == selected, onClick = { onSelect(i) }, label = { Text(o) }) }
        }
    }
}

/** Theme + accent colour — shown at the top of every tab's settings */
@Composable
fun DesignCommon() {
    SetChoice("ערכת נושא", listOf("לפי הטלפון", "בהירה", "כהה"), Prefs.theme) { Prefs.theme = it }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Text("צבע מוביל")
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Accents.forEachIndexed { i, c ->
                Box(
                    Modifier.size(34.dp).clip(CircleShape).background(c)
                        .border(if (i == Prefs.accent) 3.dp else 0.dp, MaterialTheme.colorScheme.onBackground, CircleShape)
                        .clickable { Prefs.accent = i },
                    contentAlignment = Alignment.Center,
                ) { if (i == Prefs.accent) Icon(Icons.Filled.Check, null, tint = Color.White, modifier = Modifier.size(18.dp)) }
            }
        }
    }
}

@Composable
fun QuickTargetChoice() {
    val ctx = LocalContext.current
    val avail = QuickTargets.withIndex().filter { it.index == 0 || isInstalled(ctx, it.value.second) }
    val pos = avail.indexOfFirst { it.index == Prefs.quickTarget }.coerceAtLeast(0)
    SetChoice("כפתור שיתוף מהיר", avail.map { it.value.first }, pos) { Prefs.quickTarget = avail[it].index }
}

@Composable
fun GallerySettings(onDismiss: () -> Unit) = SettingsSheet("הגדרות גלריה", onDismiss) {
    SetSection("עיצוב") {
        DesignCommon()
        SetChoice("עמודות", listOf("3", "4", "5", "6"), Prefs.gCols - 3) { Prefs.gCols = it + 3 }
        SetChoice("חלוקה לפי", listOf("ימים", "חודשים", "בלי חלוקה"), Prefs.gGroup) { Prefs.gGroup = it }
        SetChoice("סדר", listOf("החדשות קודם", "הישנות קודם"), if (Prefs.gNewest) 0 else 1) { Prefs.gNewest = it == 0 }
        SetSwitch("פינות מעוגלות לתמונות", checked = Prefs.gRound) { Prefs.gRound = it }
        SetSwitch("אורך סרטון על התמונה הממוזערת", checked = Prefs.gShowDur) { Prefs.gShowDur = it }
    }
    SetSection("בחירה") {
        SetSwitch("לחיצה על תאריך בוחרת את כל התמונות שלו", "בזמן בחירה", Prefs.gHeaderSelect) { Prefs.gHeaderSelect = it }
        SetSwitch("הצגת הגודל הכולל של הנבחרים", checked = Prefs.gShowSize) { Prefs.gShowSize = it }
        SetSwitch("רטט כשמתחילים לבחור", checked = Prefs.haptic) { Prefs.haptic = it }
    }
    SetSection("שיתוף") {
        SetChoice("איכות תמונות בשיתוף", listOf("מקורית", "מוקטנת"), if (Prefs.shareReduced) 1 else 0) { Prefs.shareReduced = it == 1 }
        Text("מוקטנת: קבצים קלים ומהירים לשליחה, בלי נתוני מיקום. סרטונים נשלחים תמיד כמו שהם.",
            fontSize = 12.sp, color = Muted, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
        QuickTargetChoice()
    }
}

@Composable
fun AlbumsSettings(onDismiss: () -> Unit) = SettingsSheet("הגדרות אלבומים", onDismiss) {
    SetSection("עיצוב") {
        DesignCommon()
        SetChoice("עמודות", listOf("2", "3", "4"), Prefs.aCols - 2) { Prefs.aCols = it + 2 }
        SetChoice("מיון אלבומים", listOf("החדשים קודם", "לפי שם", "הגדולים קודם"), Prefs.aSort) { Prefs.aSort = it }
        SetSwitch("הצגת תיקיות המכשיר", checked = Prefs.aShowFolders) { Prefs.aShowFolders = it }
        SetChoice("הסתרת תיקיות קטנות", listOf("להציג הכל", "פחות מ-3", "פחות מ-10"), when (Prefs.aMinFolder) { 3 -> 1; 10 -> 2; else -> 0 }) {
            Prefs.aMinFolder = when (it) { 1 -> 3; 2 -> 10; else -> 0 }
        }
    }
    SetSection("בחירה") {
        SetSwitch("רטט כשמתחילים לבחור", checked = Prefs.haptic) { Prefs.haptic = it }
    }
    SetSection("שיתוף") {
        SetChoice("איכות תמונות בשיתוף", listOf("מקורית", "מוקטנת"), if (Prefs.shareReduced) 1 else 0) { Prefs.shareReduced = it == 1 }
        QuickTargetChoice()
    }
}

@Composable
fun FilesSettings(onDismiss: () -> Unit) = SettingsSheet("הגדרות קבצים", onDismiss) {
    SetSection("עיצוב") {
        DesignCommon()
        SetChoice("מיון", listOf("שם", "תאריך", "גודל", "סוג"), Prefs.fSort) { Prefs.fSort = it }
        SetChoice("כיוון", listOf("עולה", "יורד"), if (Prefs.fDesc) 1 else 0) { Prefs.fDesc = it == 1 }
        SetSwitch("תיקיות לפני קבצים", checked = Prefs.fFoldersFirst) { Prefs.fFoldersFirst = it }
        SetSwitch("הצגת קבצים ותיקיות מוסתרים", "שמות שמתחילים בנקודה", Prefs.fHidden) { Prefs.fHidden = it }
    }
    SetSection("בחירה") {
        SetSwitch("אפשר לבחור גם תיקיות", checked = Prefs.fSelectDirs) { Prefs.fSelectDirs = it }
        SetSwitch("רטט כשמתחילים לבחור", checked = Prefs.haptic) { Prefs.haptic = it }
    }
    SetSection("שיתוף") {
        SetSwitch("כמה קבצים נשלחים כקובץ ZIP אחד", "תיקיות נשלחות תמיד כ-ZIP", Prefs.fZip) { Prefs.fZip = it }
        QuickTargetChoice()
    }
}
