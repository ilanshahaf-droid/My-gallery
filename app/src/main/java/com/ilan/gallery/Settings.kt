package com.ilan.gallery

import androidx.compose.foundation.layout.PaddingValues
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import androidx.lifecycle.lifecycleScope
import androidx.work.WorkManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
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

private class PLong(private val key: String, private val def: Long) : ReadWriteProperty<Any?, Long> {
    private var st: androidx.compose.runtime.MutableLongState? = null
    private fun s() = st ?: androidx.compose.runtime.mutableLongStateOf(Prefs.sp.getLong(key, def)).also { st = it }
    override fun getValue(thisRef: Any?, property: KProperty<*>) = s().longValue
    override fun setValue(thisRef: Any?, property: KProperty<*>, value: Long) {
        s().longValue = value; Prefs.sp.edit().putLong(key, value).apply()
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

private class PStr(private val key: String, private val def: String) : ReadWriteProperty<Any?, String> {
    private var st: MutableState<String>? = null
    private fun s() = st ?: mutableStateOf(Prefs.sp.getString(key, def) ?: def).also { st = it }
    override fun getValue(thisRef: Any?, property: KProperty<*>) = s().value
    override fun setValue(thisRef: Any?, property: KProperty<*>, value: String) {
        s().value = value; Prefs.sp.edit().putString(key, value).apply()
    }
}

/**
 * Stage 2: a cloud refresh token, stored AES-GCM-encrypted (KeyStore key)
 * under "<key>_enc". The plaintext key only ever exists before migration
 * (see Prefs.init) and is removed there. If decryption ever fails (key
 * gone/corrupted) the value reads as empty — a clean sign-out, no crash —
 * and the dead ciphertext is dropped. A new token is never written in
 * plaintext, even if encryption itself fails; it then lives in memory
 * for this session only and the user signs in again next launch.
 */
private class PSecret(private val key: String) : ReadWriteProperty<Any?, String> {
    private var st: MutableState<String>? = null
    private fun load(): String {
        val enc = Prefs.sp.getString(key + "_enc", null) ?: return ""
        val plain = AppCrypto.decryptString(AppCrypto.TOKENS, enc)
        if (plain == null) Prefs.sp.edit().remove(key + "_enc").apply()
        return plain ?: ""
    }
    private fun s() = st ?: mutableStateOf(load()).also { st = it }
    override fun getValue(thisRef: Any?, property: KProperty<*>) = s().value
    override fun setValue(thisRef: Any?, property: KProperty<*>, value: String) {
        s().value = value
        val e = Prefs.sp.edit().remove(key)
        if (value.isEmpty()) e.remove(key + "_enc")
        else try { e.putString(key + "_enc", AppCrypto.encryptString(AppCrypto.TOKENS, value)) }
        catch (_: Exception) { e.remove(key + "_enc") }
        e.apply()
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

/** Cloud apps we connect to — always opened in their own app, with their own look */
data class CloudApp(val name: String, val pkg: String, val emoji: String, val color: Color)
val CloudApps = listOf(
    CloudApp("OneDrive", "com.microsoft.skydrive", "☁️", Color(0xFF0F6CBD)),
    CloudApp("Google Drive", "com.google.android.apps.docs", "🔺", Color(0xFF1E8E3E)),
)

fun isInstalled(ctx: Context, pkg: String): Boolean = pkg.isNotEmpty() && try {
    ctx.packageManager.getPackageInfo(pkg, 0); true
} catch (_: PackageManager.NameNotFoundException) { false }

/** Opens an app (its own interface); if it isn't installed, opens its Play Store page */
fun launchApp(ctx: Context, pkg: String) {
    val i = ctx.packageManager.getLaunchIntentForPackage(pkg)
    try {
        if (i != null) ctx.startActivity(i)
        else ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$pkg")))
    } catch (e: Exception) { toast(ctx, "לא ניתן לפתוח") }
}

fun appLabel(ctx: Context, pkg: String): String = try {
    ctx.packageManager.getApplicationLabel(ctx.packageManager.getApplicationInfo(pkg, 0)).toString()
} catch (_: Exception) { pkg }

object Prefs {
    lateinit var sp: SharedPreferences
    fun init(ctx: Context) {
        sp = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)
        migrateSecrets()
    }

    /**
     * Stage 2 one-time migration: pre-stage-2 refresh tokens sat in
     * plaintext under "od_refresh"/"mem_refresh". Encrypt them in place
     * and remove the plaintext (commit, so it is gone from disk before
     * anything else runs). If encryption fails the plaintext stays and
     * migration retries next launch — losing the connection silently
     * would be worse. An encrypted value that no longer decrypts means
     * the key is gone: sign that account out cleanly instead of looping.
     */
    private fun migrateSecrets() {
        for (key in listOf("od_refresh", "mem_refresh")) {
            val plain = sp.getString(key, null)
            if (!plain.isNullOrEmpty() && sp.getString(key + "_enc", null) == null) {
                try {
                    sp.edit().putString(key + "_enc", AppCrypto.encryptString(AppCrypto.TOKENS, plain))
                        .remove(key).commit()
                } catch (_: Exception) { /* retry next launch */ }
            } else if (plain != null) {
                sp.edit().remove(key).commit()
            }
            val enc = sp.getString(key + "_enc", null)
            if (enc != null && AppCrypto.decryptString(AppCrypto.TOKENS, enc) == null) {
                val e = sp.edit().remove(key + "_enc")
                if (key == "od_refresh") e.putBoolean("od_connected", false)
                else e.remove("mem_email").remove("mem_uid")
                e.commit()
            }
        }
    }

    // general
    var theme by PInt("theme", 0)              // 0 system, 1 light, 2 dark
    var accent by PInt("accent", 0)
    var haptic by PBool("haptic", true)
    var quickTarget by PInt("quick_target", 1)

    // gallery — view
    var gCols by PInt("g_cols", 4)
    var gGroup by PInt("g_group", 0)           // 0 days, 1 months, 2 none
    var gNewest by PBool("g_newest", true)
    var gShowDur by PBool("g_dur", true)
    var gRound by PBool("g_round", true)
    var gExternalPlayer by PBool("g_ext_player", false)
    var gEditorPkg by PStr("g_editor", "")
    // gallery — selection / sharing
    var gHeaderSelect by PBool("g_header_select", true)
    var gShowSize by PBool("g_show_size", true)
    var shareReduced by PBool("share_reduced", false)
    // gallery — on-device sorting
    var autoSort by PBool("auto_sort", true)
    var docSense by PInt("doc_sense", 1)       // 0 low, 1 normal, 2 high
    var facesOn by PBool("faces_on", true)     // recognise close people (on the phone)

    // albums
    var aCols by PInt("a_cols", 2)
    var aSort by PInt("a_sort", 0)             // 0 newest, 1 name, 2 size
    var aShowFolders by PBool("a_folders", true)
    var aShowPeople by PBool("a_people", true)
    var fRecentSort by PInt("f_recent_sort", 1)
    var fRecentDesc by PBool("f_recent_desc", true)
    var calNames by PBool("cal_names", true)
    var favAlbum by PLong("fav_album", -1L)
    var fActOrder by PStr("f_act_order2", "")   // new key: the files actions got a new default order
    var fActMain by PInt("f_act_main", 4)
    var fActPos by PInt("f_act_pos", 1)
    var actMain by PInt("act_main", 0)
    var fActHidden by PStr("f_act_hidden2", "")
    var fActStyles by PStr("f_act_styles", "")
    var actOrder by PStr("act_order", "")        // order of the actions after selecting photos
    var actHidden by PStr("act_hidden", "")
    var actStyles by PStr("act_styles", "")      // key:0 icon / 1 emoji / 2 text only
    var actSize by PInt("act_size", 1)           // 0 small, 1 medium, 2 large
    var actLabels by PBool("act_labels", true)
    var actPos by PInt("act_pos", 0)             // 0 top, 1 bottom of the screen          // trips named after diary events
    var cleanupMonthly by PBool("cleanup_monthly", true)
    var onThisDayNotify by PBool("onthisday_notify", false)  // morning memories reminder, off by default
    var gpAuto by PBool("gp_auto", false)        // new albums go to Google Photos automatically
    var gpSince by PLong("gp_since", 0L)         // albums with a bigger id count as "new"
    var gpUpdate by PBool("gp_update", true)     // keep synced albums up to date
    var gpWifi by PBool("gp_wifi", true)
    var gpStatus by PStr("gp_status", "")
    var sortSkipped by PInt("sort_skipped", 0)
    var sortError by PStr("sort_error", "")
    var aShowEvents by PBool("a_events", true)
    var aShowAlbums by PBool("a_albums", true)
    var aOrder by PStr("a_order", "pinned,people,events,albums,folders")  // order of the albums-tab sections
    var aPins by PStr("a_pins", "")                                        // pinned album/folder keys, in order
    var aPinMode by PInt("a_pin_mode", 0)                                  // 0 = own section, 1 = top of each list
    var aMinFolder by PInt("a_min_folder", 0)
    var aMerge by PBool("a_merge", true)       // folders with the same name shown as one
    var aCovers by PBool("a_covers", true)
    var aEssentialOn by PBool("a_essential_on", false)
    var aEssential by PStr("a_essential", "")  // keys, one per line

    // files
    var fHidden by PBool("f_hidden", false)
    var fFoldersFirst by PBool("f_folders_first", true)
    var fSort by PInt("f_sort", 0)             // 0 name, 1 date, 2 size, 3 type
    var trashSort by PInt("trash_sort", 0)     // recycle-bin sort, see TrashScreen
    var trashView by PInt("trash_view", 0)     // 0 = gallery grid, 1 = list
    var slideSecs by PInt("slide_secs", 5)     // slideshow interval, seconds
    var placesTiles by PBool("places_tiles", false)  // OSM map tiles, off by default (privacy)
    var fDesc by PBool("f_desc", false)
    var fSelectDirs by PBool("f_select_dirs", true)
    var fZip by PBool("f_zip", false)
    var fInAppViewer by PBool("f_in_app_viewer", true)
    var fShowCats by PBool("f_home_cats", true)
    var fShowRecent by PBool("f_home_recent", true)
    var fShowStorage by PBool("f_home_storage", true)
    var fShowQuick by PBool("f_home_quick", true)
    var fShowCloud by PBool("f_home_cloud", true)
    var fOrder by PStr("f_order", "cats,recent,storage,cloud,quick")   // order of the files home sections
    var fCatsOff by PStr("f_cats_off", "")                               // hidden category circles
    var fQuick by PStr("f_quick", "")                                    // custom quick-access folders ("" = default)
    var aHidden by PStr("a_hidden", "")                                  // device folders hidden from the albums tab
    // Google Drive (direct connection) — this app only
    var driveConnected by PBool("drive_connected", false)
    var driveEmail by PStr("drive_email", "")
    var driveFree by PStr("drive_free", "")
    // OneDrive (direct connection) — this app only
    var odConnected by PBool("od_connected", false)
    var odEmail by PStr("od_email", "")
    var odFree by PStr("od_free", "")
    var odRefresh by PSecret("od_refresh")
    // "הזכרונות שלנו" connection
    var memRefresh by PSecret("mem_refresh")
    var memEmail by PStr("mem_email", "")
    var memUid by PStr("mem_uid", "")

    val essentials: Set<String> get() = aEssential.split('\n').filter { it.isNotBlank() }.toSet()
    val hiddenFolders: Set<String> get() = aHidden.split('\n').filter { it.isNotBlank() }.toSet()
    val pins: List<String> get() = aPins.split('\n').filter { it.isNotBlank() }.distinct()
    fun pin(keys: Collection<String>) { aPins = (pins + keys.filter { it !in pins }).joinToString("\n") }
    fun unpin(keys: Collection<String>) { aPins = (pins - keys.toSet()).joinToString("\n") }
    fun hideFolders(keys: Collection<String>) { aHidden = (hiddenFolders + keys).joinToString("\n") }
    fun showFolders(keys: Collection<String>) { aHidden = (hiddenFolders - keys.toSet()).joinToString("\n") }
}

// ───────────────────────── building blocks (Samsung-style) ─────────────────────────

@Composable
fun SettingsSheet(title: String, onDismiss: () -> Unit, content: @Composable () -> Unit) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
                Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onDismiss) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "חזרה") }
                    Text(title, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                }
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 4.dp)) {
                    content()
                    Spacer(Modifier.height(32.dp))
                }
            }
        }
    }
}

class SetCat(val icon: String, val title: String, val sub: String, val content: @Composable () -> Unit)

/** Samsung-style: a list of categories, each opens its own page */
@Composable
fun CategorizedSettings(title: String, onDismiss: () -> Unit, groups: List<List<SetCat>>) {
    var open by remember { mutableStateOf<String?>(null) }
    SettingsSheet(title, onDismiss) {
        groups.forEach { g ->
            SetSection(null) {
                g.forEachIndexed { i, c -> SetLink(c.title, sub = c.sub, leading = c.icon, divider = i < g.lastIndex) { open = c.title } }
            }
        }
    }
    groups.flatten().firstOrNull { it.title == open }?.let { c -> SettingsSheet(c.title, { open = null }) { c.content() } }
}

/** Grey heading + rounded card, rows separated by thin lines */
@Composable
fun SetSection(title: String?, footer: String? = null, content: @Composable () -> Unit) {
    if (title != null) Text(title, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = Muted,
        modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 8.dp))
    else Spacer(Modifier.height(16.dp))
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(MaterialTheme.colorScheme.surface).padding(vertical = 4.dp)) {
        content()
    }
    if (footer != null) Text(footer, fontSize = 12.sp, color = Muted, modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp))
}

@Composable
private fun RowDivider() = HorizontalDivider(Modifier.padding(horizontal = 20.dp), color = MaterialTheme.colorScheme.surfaceVariant)

@Composable
fun SetSwitch(label: String, sub: String? = null, checked: Boolean, divider: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable { onChange(!checked) }.heightIn(min = 60.dp).padding(horizontal = 20.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, fontSize = 16.sp)
            if (sub != null) Text(sub, fontSize = 13.sp, color = Muted)
        }
        Spacer(Modifier.width(8.dp))
        Switch(checked, onChange)
    }
    if (divider) RowDivider()
}

/** Title with the current value underneath in the accent colour (tap to change) */
@Composable
fun SetLink(label: String, value: String? = null, sub: String? = null, divider: Boolean = true, leading: String? = null,
            leadingIcon: (@Composable () -> Unit)? = null, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 60.dp).padding(horizontal = 20.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leadingIcon != null) { leadingIcon(); Spacer(Modifier.width(14.dp)) }
        else if (leading != null) { Text(leading, fontSize = 24.sp); Spacer(Modifier.width(14.dp)) }
        Column(Modifier.weight(1f)) {
            Text(label, fontSize = 16.sp)
            if (value != null) Text(value, fontSize = 14.sp, color = MaterialTheme.colorScheme.primary)
            if (sub != null) Text(sub, fontSize = 13.sp, color = Muted)
        }
    }
    if (divider) RowDivider()
}

@Composable
fun SetPick(label: String, options: List<String>, selected: Int, divider: Boolean = true, onSelect: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    SetLink(label, options.getOrElse(selected) { "" }, divider = divider) { open = true }
    if (open) RadioDialog(label, options, selected, { open = false }) { onSelect(it); open = false }
}

@Composable
fun RadioDialog(title: String, options: List<String>, selected: Int, onDismiss: () -> Unit, onSelect: (Int) -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                options.forEachIndexed { i, o ->
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { onSelect(i) }.padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(i == selected, onClick = { onSelect(i) })
                        Text(o)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("ביטול") } },
    )
}

/** Inline chips — used in the gallery filter */
@Composable
fun SetChoice(label: String, options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 8.dp)) {
        Text(label)
        Spacer(Modifier.height(6.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            options.forEachIndexed { i, o -> FilterChip(selected = i == selected, onClick = { onSelect(i) }, label = { Text(o) }) }
        }
    }
}

@Composable
private fun AccentRow() {
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp)) {
        Text("צבע מוביל", fontSize = 16.sp)
        Spacer(Modifier.height(10.dp))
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
private fun DesignSection() = SetSection("עיצוב") {
    SetPick("ערכת נושא", listOf("לפי הטלפון", "בהירה", "כהה"), Prefs.theme) { Prefs.theme = it }
    AccentRow()
}

@Composable
private fun QuickTargetPick(divider: Boolean = true) {
    val ctx = LocalContext.current
    val avail = QuickTargets.withIndex().filter { it.index == 0 || isInstalled(ctx, it.value.second) }
    val pos = avail.indexOfFirst { it.index == Prefs.quickTarget }.coerceAtLeast(0)
    SetPick("כפתור שיתוף מהיר", avail.map { it.value.first }, pos, divider) { Prefs.quickTarget = avail[it].index }
}

@Composable
private fun SharingSection(withZip: Boolean = false) = SetSection("שיתוף", footer = "מוקטנת: קבצים קלים ומהירים לשליחה, בלי נתוני מיקום. סרטונים נשלחים תמיד כמו שהם.") {
    SetPick("איכות תמונות בשיתוף", listOf("מקורית", "מוקטנת"), if (Prefs.shareReduced) 1 else 0) { Prefs.shareReduced = it == 1 }
    if (withZip) SetSwitch("כמה קבצים נשלחים כקובץ ZIP אחד", "תיקיות נשלחות תמיד כ-ZIP", Prefs.fZip) { Prefs.fZip = it }
    QuickTargetPick(divider = false)
}

@Composable
private fun AboutSection(extra: @Composable () -> Unit = {}) {
    val ctx = LocalContext.current
    val version = remember { try { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName } catch (_: Exception) { "" } }
    var privacy by remember { mutableStateOf(false) }
    if (privacy) AlertDialog(
        onDismissRequest = { privacy = false },
        title = { Text("איפה המידע שלי?") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    "• המיון (אנשים, מסמכים, טקסט מהתמונות) נעשה בטלפון. התוצאות — טקסט OCR, מיקומי GPS, וקטורי פנים ושמות אנשים — נשמרות במסד נתונים מקומי בטלפון, שאינו נכנס לגיבוי הענן של הטלפון ואינו עובר למכשיר אחר.\n\n" +
                    "• שמות מקומות: כדי להפוך קואורדינטות לשם מקום, הקואורדינטות נשלחות לשירות המיקום של מערכת הטלפון (Geocoder) — התמונה עצמה לא נשלחת.\n\n" +
                    "• שמות מהיומן: אם אישרת גישה ליומן, כותרות אירועים נקראות כדי לתת שם לטיולים ונשמרות רק בטלפון.\n\n" +
                    "• התיקייה הנעולה וטוקני הענן מוצפנים בטלפון ואינם נכנסים לגיבוי.\n\n" +
                    "• תמונות יוצאות מהטלפון רק כשאתה בוחר: שיתוף, או העלאה לענן שחיברת (Drive, OneDrive, Google Photos, 'הזכרונות שלנו').",
                    fontSize = 14.sp)
            }
        },
        confirmButton = { TextButton(onClick = { privacy = false }) { Text("סגירה") } },
    )
    SetSection("פרטיות") {
        extra()
        SetLink("הרשאות", sub = "גישה לתמונות, לקבצים ועוד — בהגדרות הטלפון") {
            ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}")))
        }
        SetLink("איפה המידע שלי?", sub = "מה נשמר בטלפון, מה יוצא לשירות המערכת, ומה מגובה", divider = false) { privacy = true }
    }
    SetSection(null) { SetLink("אודות 'התמונות והקבצים שלי'", "גרסה $version", divider = false) {} }
}

// ───────────────────────── gallery ─────────────────────────

@Composable
fun GallerySettings(onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    var editorPick by remember { mutableStateOf(false) }
    var rescan by remember { mutableStateOf(false) }
    val editors = remember {
        ctx.packageManager.queryIntentActivities(Intent(Intent.ACTION_EDIT).setType("image/*"), 0)
            .map { it.activityInfo.packageName }.distinct().filter { it != ctx.packageName }
    }
    val (done, total) = Repo.analysisProgress()
    CategorizedSettings("הגדרות 'גלריה'", onDismiss, listOf(
        listOf(
            SetCat("🖼️", "תצוגה וצפייה", "חלוקה, עמודות, סדר, נגן סרטונים") { GalleryView() },
            SetCat("✏️", "עריכה", if (Prefs.gEditorPkg.isEmpty() || !isInstalled(ctx, Prefs.gEditorPkg)) "העורך המובנה" else appLabel(ctx, Prefs.gEditorPkg)) {
                SetSection("עריכה") {
                    SetLink("עורך תמונות", if (Prefs.gEditorPkg.isEmpty() || !isInstalled(ctx, Prefs.gEditorPkg)) "העורך המובנה" else appLabel(ctx, Prefs.gEditorPkg),
                        sub = "חיתוך, סיבוב, התאמות, פילטרים וציור — בתוך האפליקציה", divider = false) { editorPick = true }
                }
                if (editorPick) {
                    val opts = listOf("העורך המובנה (מומלץ)") + editors.map { appLabel(ctx, it) }
                    val cur = editors.indexOf(Prefs.gEditorPkg).let { if (it < 0) 0 else it + 1 }
                    RadioDialog("עורך תמונות", opts, cur, { editorPick = false }) { i ->
                        Prefs.gEditorPkg = if (i == 0) "" else editors[i - 1]; editorPick = false
                    }
                }
            },
        ),
        listOf(
            SetCat("🧠", "מיון ואנשים", if (done < total) "ממיין · ${fmtNum(done)} מתוך ${fmtNum(total)}" else "${People.named().size} קרובים · מסמכים · מיקום") {
                SortingSections(onDismiss) { rescan = true }
                if (rescan) ConfirmDialog("למיין מחדש?", "כל התמונות ייסרקו שוב בטלפון. זה לוקח זמן ורץ ברקע.", "מיון מחדש", onDismiss = { rescan = false }) {
                    rescan = false
                    AppScope.launch {
                        withContext(Dispatchers.IO) { Db.get(ctx).clearAnalysis() }
                        Repo.reloadAnalysis(ctx)
                        Prefs.autoSort = true
                        AnalyzeWorker.restart(ctx)
                    }
                }
            },
            SetCat("🔗", "חיבורים", "סדר יום · הזכרונות שלנו · גוגל תמונות") {
                SetSection("חיבורים") {
                    SetLink("💝 הזכרונות שלנו", if (Prefs.memRefresh.isNotBlank()) Prefs.memEmail.ifBlank { "מחובר" } else "לא מחובר",
                        sub = if (Prefs.memRefresh.isNotBlank()) "לחיצה כדי להתנתק" else "מתחברים בפעם הראשונה ששולחים תמונות", divider = false) {
                        if (Prefs.memRefresh.isNotBlank()) { MemoriesApi.signOut(); toast(ctx, "נותק מ'הזכרונות שלנו'") }
                    }
                }
                GPhotosSection()
                SederYomSection()
            },
        ),
        listOf(
            SetCat("☑️", "בחירה ושיתוף", "פעולות אחרי בחירה, איכות שיתוף, שיתוף מהיר") {
                var actEdit by remember { mutableStateOf(false) }
                SetSection("פעולות אחרי בחירה") {
                    SetLink("סדר, מראה ומיקום של הפעולות", SelActions.order().filter { it !in SelActions.hidden() }.size.toString() + " פעולות · " +
                        (if (Prefs.actPos == 0) "למעלה" else "למטה"), divider = false) { actEdit = true }
                }
                if (actEdit) SelActionsSheet { actEdit = false }
                SetSection("בחירה") {
                    SetSwitch("לחיצה על תאריך בוחרת את כל התמונות שלו", "בזמן בחירה", Prefs.gHeaderSelect) { Prefs.gHeaderSelect = it }
                    SetSwitch("הצגת הגודל הכולל של הנבחרים", checked = Prefs.gShowSize) { Prefs.gShowSize = it }
                    SetSwitch("רטט כשמתחילים לבחור", checked = Prefs.haptic, divider = false) { Prefs.haptic = it }
                }
                SharingSection()
            },
            SetCat("💾", "גיבוי ונתונים", "ייצוא וייבוא של נתוני האפליקציה") { DataTransferSection() },
            SetCat("🕰️", "ביום הזה", "זכרונות מקומיים ותזכורת בוקר") { OnThisDaySection(onDismiss) },
            SetCat("🗑️", "סל מיחזור", "שחזור או מחיקה לצמיתות של מה שנמחק") {
                SetSection("סל מיחזור", footer = "פריטים שנמחקו נשמרים בסל של הטלפון כ־30 יום ואז נמחקים לבד.") {
                    SetLink("פתיחת סל המיחזור", sub = "שחזור, מחיקה לצמיתות וריקון הסל", divider = false) {
                        onDismiss(); (ctx as? MainActivity)?.go(Screen.Trash)
                    }
                }
            },
            SetCat("🎨", "עיצוב", "ערכת נושא וצבע") { DesignSection() },
            SetCat("ℹ️", "פרטיות ואודות", "הרשאות, איפה המידע, גרסה") { AboutSection() },
        ),
    ))
}

@Composable
private fun GalleryView() {
    SetSection("תצוגה") {
        SetPick("חלוקה לפי", listOf("ימים", "חודשים", "בלי חלוקה"), Prefs.gGroup) { Prefs.gGroup = it }
        SetPick("מספר עמודות", listOf("3", "4", "5", "6"), Prefs.gCols - 3) { Prefs.gCols = it + 3 }
        SetPick("סדר", listOf("החדשות קודם", "הישנות קודם"), if (Prefs.gNewest) 0 else 1) { Prefs.gNewest = it == 0 }
        SetSwitch("פינות מעוגלות לתמונות", checked = Prefs.gRound) { Prefs.gRound = it }
        SetSwitch("אורך סרטון על התמונה הממוזערת", checked = Prefs.gShowDur, divider = false) { Prefs.gShowDur = it }
    }
    SetSection("צפייה") {
        SetSwitch("הפעלת סרטונים בנגן הווידאו של הטלפון", "כבוי: הסרטון מתנגן כאן, בתוך הגלריה", Prefs.gExternalPlayer, divider = false) { Prefs.gExternalPlayer = it }
    }
}

@Composable
private fun SortingSections(onDismiss: () -> Unit, onRescan: () -> Unit) {
    val ctx = LocalContext.current
    val (done, total) = Repo.analysisProgress()
    SetSection("מיון בטלפון", footer = "המיון לאנשים ולמסמכים נעשה בטלפון בלבד ורץ ברקע, עם התראה קטנה בזמן שהוא פועל.") {
        SetSwitch("מיון אוטומטי של אנשים ומסמכים", checked = Prefs.autoSort) {
            Prefs.autoSort = it
            if (it) AnalyzeWorker.start(ctx) else WorkManager.getInstance(ctx).cancelUniqueWork("analyze")
        }
        SetLink("מצב המיון", if (done < total) "${fmtNum(done)} מתוך ${fmtNum(total)}" else "הושלם",
            sub = listOfNotNull(
                Prefs.sortSkipped.takeIf { it > 0 }?.let { "$it תמונות דולגו כי לא ניתנו לקריאה" },
                Prefs.sortError.ifBlank { null }?.let { "תקלה אחרונה: $it" },
                if (done < total) "תקוע? לחיצה מפעילה את המיון מחדש מאותה נקודה" else null,
            ).joinToString("\n").ifBlank { null }) {
            AnalyzeWorker.restart(ctx); toast(ctx, "המיון הופעל מחדש")
        }
        SetPick("רגישות לזיהוי מסמכים וטפסים", listOf("נמוכה – רק דפים מלאים בטקסט", "רגילה", "גבוהה – גם פתקים וקבלות"), Prefs.docSense) { Prefs.docSense = it }
        SetLink("מיון מחדש של כל התמונות", sub = "מתחיל את הסריקה מההתחלה", divider = false) { onRescan() }
    }
    SetSection("אנשים קרובים", footer = "הפנים מזוהות בטלפון בלבד. מי שנתת לו שם נחשב 'קרוב'; זרים אפשר להסתיר.") {
        SetSwitch("זיהוי פנים וקיבוץ לפי אנשים", checked = Prefs.facesOn) {
            Prefs.facesOn = it; if (it) AnalyzeWorker.restart(ctx)
        }
        SetLink("ניהול אנשים", "${People.named().size} קרובים · ${People.visibleUnnamed().size} ממתינים לשם", divider = false) {
            onDismiss(); (ctx as? MainActivity)?.go(Screen.People)
        }
    }
    SetSection("מיקום בתמונות", footer = "אנדרואיד נותן את ההרשאה הזו יחד עם הגישה לתמונות, בלי חלון נפרד. בלי מיקום אין שמות מקומות לטיולים.") {
        val granted = ctx.checkSelfPermission(android.Manifest.permission.ACCESS_MEDIA_LOCATION) == android.content.pm.PackageManager.PERMISSION_GRANTED
        val withGps = Repo.analysis.values.count { it.hasGps }
        SetLink("גישה למיקום שבתמונות", if (granted) "מאושרת · ${fmtNum(withGps)} תמונות עם מיקום עד עכשיו" else "לא מאושרת — לחיצה לפתיחת ההרשאות",
            sub = if (granted && withGps == 0) "אם גם אחרי הסריקה יש 0, כנראה שהמצלמה לא שומרת מיקום (בהגדרות המצלמה: 'תגי מיקום')" else null, divider = false) {
            if (!granted) ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}")))
        }
    }
}

@Composable
fun GPhotosSection() {
    val ctx = LocalContext.current
    GPhotos.version
    val n = remember(GPhotos.version) { GPhotos.syncedCount(ctx) }
    SetSection("גוגל תמונות", footer = "אלבום מסונכרן מסומן באייקון של גוגל תמונות. גוגל מאפשרת להוסיף תמונות רק לאלבומים שהאפליקציה יצרה, ולא מוחקת שם כלום.") {
        SetSwitch("סנכרון אוטומטי של אלבומים חדשים", "כל אלבום שתיצור מעכשיו יעלה לגוגל תמונות", Prefs.gpAuto) {
            Prefs.gpAuto = it
            if (it) { Prefs.gpSince = Repo.albums.maxOfOrNull { a -> a.id } ?: 0L; GPhotosWorker.schedule(ctx, 0) }
        }
        SetSwitch("עדכון אלבומים שכבר סונכרנו", "תמונות שתוסיף לאלבום יעלו גם לגוגל", Prefs.gpUpdate) { Prefs.gpUpdate = it; if (it) GPhotosWorker.schedule(ctx, 0) }
        SetSwitch("רק ב-Wi-Fi", checked = Prefs.gpWifi) { Prefs.gpWifi = it }
        SetLink("סנכרון עכשיו", "$n אלבומים מסונכרנים", sub = Prefs.gpStatus.ifBlank { null }) {
            GPhotosWorker.schedule(ctx, 0, force = true); toast(ctx, "הסנכרון התחיל ברקע")
        }
        SetLink("פתיחת גוגל תמונות", leadingIcon = { GPhotosIcon(26.dp) }, divider = false) { launchApp(ctx, GPhotos.APP) }
    }
}

// ───────────────────────── albums ─────────────────────────

@Composable
fun AlbumsSettings(onDismiss: () -> Unit) {
    var choosing by remember { mutableStateOf(false) }
    var hiddenPick by remember { mutableStateOf(false) }
    var orderEdit by remember { mutableStateOf(false) }
    var pinsEdit by remember { mutableStateOf(false) }
    CategorizedSettings("הגדרות 'אלבומים'", onDismiss, listOf(
        listOf(
            SetCat("🗂️", "ארגון הלשונית", "סדר המרכיבים · ${Prefs.pins.size} מוצמדים") {
                SetSection("ארגון הלשונית", footer = "הצמדה: לחיצה ארוכה על אלבום או תיקייה ← 📌 \"הצמדה\".") {
                    SetLink("סדר המרכיבים ומה יופיע", albumsOrder().filter { albumSectionOn(it) }.joinToString(" · ") { AlbumSections[it] ?: it }) { orderEdit = true }
                    SetLink("אלבומים ותיקיות מוצמדים", if (Prefs.pins.isEmpty()) "אין" else "${Prefs.pins.size} מוצמדים · סידור והסרה") { pinsEdit = true }
                    SetPick("מקום המוצמדים", listOf("קבוצה נפרדת \"מוצמדים\"", "בראש כל רשימה"), Prefs.aPinMode, divider = false) { Prefs.aPinMode = it }
                }
                if (orderEdit) AlbumsOrderSheet { orderEdit = false }
                if (pinsEdit) PinsSheet { pinsEdit = false }
            },
            SetCat("🖼️", "תצוגה", "עמודות, מיון, עטיפות") {
                SetSection("תצוגה") {
                    SetPick("מספר עמודות", listOf("2", "3", "4"), Prefs.aCols - 2) { Prefs.aCols = it + 2 }
                    SetPick("מיון אלבומים", listOf("החדשים קודם", "לפי שם", "הגדולים קודם"), Prefs.aSort) { Prefs.aSort = it }
                    SetSwitch("הצגת עטיפות אלבומים", "כבוי: רשימה קומפקטית בלי תמונות", Prefs.aCovers, divider = false) { Prefs.aCovers = it }
                }
            },
            SetCat("📚", "אלבומים ותיקיות", "חיוניים, מיזוג, תיקיות מוסתרות") {
                SetSection("אלבומים ותיקיות", footer = "אלבומים חיוניים: הלשונית מציגה רק את מה שבחרת, במקום את כולם.") {
                    SetSwitch("אלבומים חיוניים", if (Prefs.aEssentialOn) "${Prefs.essentials.size} נבחרו" else null, Prefs.aEssentialOn) {
                        Prefs.aEssentialOn = it; if (it && Prefs.essentials.isEmpty()) choosing = true
                    }
                    if (Prefs.aEssentialOn) SetLink("בחירת האלבומים החיוניים") { choosing = true }
                    SetSwitch("מיזוג אלבומים", "תיקיות בעלות אותו שם (למשל בזיכרון ובכרטיס SD) יוצגו כאלבום אחד", Prefs.aMerge) { Prefs.aMerge = it }
                    SetSwitch("הצגת תיקיות המכשיר", checked = Prefs.aShowFolders) { Prefs.aShowFolders = it }
                    SetLink("תיקיות מוסתרות", if (Prefs.hiddenFolders.isEmpty()) "אין" else "${Prefs.hiddenFolders.size} מוסתרות · לחיצה להחזרה",
                        sub = "תיקייה מוסתרת: לחיצה ארוכה עליה בלשונית ← \"הסתרה\"") { hiddenPick = true }
                    SetPick("הסתרת תיקיות קטנות", listOf("להציג הכל", "פחות מ-3 פריטים", "פחות מ-10 פריטים"),
                        when (Prefs.aMinFolder) { 3 -> 1; 10 -> 2; else -> 0 }, divider = false) { Prefs.aMinFolder = when (it) { 1 -> 3; 2 -> 10; else -> 0 } }
                }
                if (choosing) EssentialsDialog { choosing = false }
                if (hiddenPick) HiddenFoldersDialog { hiddenPick = false }
            },
        ),
        listOf(
            SetCat("☁️", "גוגל תמונות", if (Prefs.gpAuto) "סנכרון אוטומטי פועל" else "סנכרון אלבומים") { GPhotosSection() },
        ),
        listOf(
            SetCat("☑️", "בחירה ושיתוף", "רטט, איכות שיתוף, שיתוף מהיר") {
                SetSection("בחירה") { SetSwitch("רטט כשמתחילים לבחור", checked = Prefs.haptic, divider = false) { Prefs.haptic = it } }
                SharingSection()
            },
            SetCat("🎨", "עיצוב", "ערכת נושא וצבע") { DesignSection() },
            SetCat("ℹ️", "פרטיות ואודות", "הרשאות, איפה המידע, גרסה") { AboutSection() },
        ),
    ))
}

// ───────────────────────── albums tab: order + pins ─────────────────────────

val AlbumSections = linkedMapOf("pinned" to "📌 מוצמדים", "people" to "👤 אנשים", "events" to "🧳 טיולים ואירועים", "albums" to "📚 האלבומים שלי", "folders" to "📁 תיקיות במכשיר")

fun albumsOrder(): List<String> {
    val saved = Prefs.aOrder.split(',').filter { it in AlbumSections.keys }.distinct()
    return saved + AlbumSections.keys.filter { it !in saved }
}
fun albumSectionOn(k: String) = when (k) { "people" -> Prefs.aShowPeople; "events" -> Prefs.aShowEvents; "albums" -> Prefs.aShowAlbums; "folders" -> Prefs.aShowFolders; else -> Prefs.aPinMode == 0 }
private fun setAlbumSection(k: String, v: Boolean) { when (k) { "people" -> Prefs.aShowPeople = v; "events" -> Prefs.aShowEvents = v; "albums" -> Prefs.aShowAlbums = v; "folders" -> Prefs.aShowFolders = v; else -> Prefs.aPinMode = if (v) 0 else 1 } }

@Composable
fun AlbumsOrderSheet(onDismiss: () -> Unit) = SettingsSheet("סדר מרכיבי הלשונית", onDismiss) {
    val order = albumsOrder()
    SetSection("סדר ומה יופיע", footer = "החצים מזיזים מרכיב למעלה או למטה. המתג מציג או מסתיר אותו. כיבוי \"מוצמדים\" מציג את המוצמדים בראש כל רשימה.") {
        order.forEachIndexed { i, k ->
            Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = 12.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(enabled = i > 0, onClick = { Prefs.aOrder = order.toMutableList().apply { add(i - 1, removeAt(i)) }.joinToString(",") }) { Text("▲") }
                TextButton(enabled = i < order.lastIndex, onClick = { Prefs.aOrder = order.toMutableList().apply { add(i + 1, removeAt(i)) }.joinToString(",") }) { Text("▼") }
                Text(AlbumSections[k] ?: k, fontSize = 16.sp, modifier = Modifier.weight(1f))
                Switch(albumSectionOn(k), { setAlbumSection(k, it) })
            }
            if (i < order.lastIndex) RowDivider()
        }
    }
    SetSection(null) {
        SetLink("החזרת ברירת המחדל", divider = false) {
            Prefs.aOrder = ""; Prefs.aShowPeople = true; Prefs.aShowEvents = true; Prefs.aShowAlbums = true; Prefs.aShowFolders = true; Prefs.aPinMode = 0
        }
    }
}

@Composable
fun PinsSheet(onDismiss: () -> Unit) = SettingsSheet("מוצמדים", onDismiss) {
    val pins = Prefs.pins
    val names = remember(Repo.albums, Repo.media) {
        Repo.albums.associate { "a:${it.id}" to "📚 ${it.name}" } + Repo.buckets().associate { "b:${it.key}" to "📁 ${it.title}" }
    }
    SetSection("סדר המוצמדים", footer = "להצמדה: בלשונית אלבומים, לחיצה ארוכה על אלבום או תיקייה ← 📌 \"הצמדה\".") {
        if (pins.isEmpty()) Text("אין עדיין אלבומים או תיקיות מוצמדים", color = Muted, modifier = Modifier.padding(20.dp))
        pins.forEachIndexed { i, k ->
            Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = 12.dp, top = 2.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(enabled = i > 0, onClick = { Prefs.aPins = pins.toMutableList().apply { add(i - 1, removeAt(i)) }.joinToString("\n") }) { Text("▲") }
                TextButton(enabled = i < pins.lastIndex, onClick = { Prefs.aPins = pins.toMutableList().apply { add(i + 1, removeAt(i)) }.joinToString("\n") }) { Text("▼") }
                Text(names[k] ?: "(לא נמצא)", fontSize = 16.sp, maxLines = 1, modifier = Modifier.weight(1f))
                TextButton(onClick = { Prefs.unpin(listOf(k)) }) { Text("הסרה", color = Danger) }
            }
            if (i < pins.lastIndex) RowDivider()
        }
    }
}

@Composable
private fun EssentialsDialog(onDismiss: () -> Unit) {
    val all = remember(Repo.albums, Repo.media) {
        Repo.albums.map { "a:${it.id}" to "📚 ${it.name}" } + Repo.buckets().map { "b:${it.key}" to "📁 ${it.title}" }
    }
    var chosen by remember { mutableStateOf(Prefs.essentials) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("אלבומים חיוניים") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                all.forEach { (k, label) ->
                    Row(Modifier.fillMaxWidth().clickable { chosen = if (k in chosen) chosen - k else chosen + k },
                        verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(k in chosen, { chosen = if (it) chosen + k else chosen - k })
                        Text(label)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { Prefs.aEssential = chosen.joinToString("\n"); onDismiss() }) { Text("שמירה") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("ביטול") } },
    )
}

// ───────────────────────── files ─────────────────────────

@Composable
fun FilesSettings(onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val act = ctx as? MainActivity
    CategorizedSettings("הגדרות 'הקבצים שלי'", onDismiss, listOf(
        listOf(
            SetCat("☁️", "חשבונות בענן", CloudKind.entries.filter { it.connected }.joinToString(" · ") { it.title }.ifBlank { "לא מחובר" }) {
                SetSection("חשבונות בענן", footer = "Google Drive ו-OneDrive מחוברים ישירות: דפדוף, צפייה, הורדה, העלאה ומחיקה מתוך הגלריה.") {
                    CloudKind.entries.forEachIndexed { i, k ->
                        SetLink(k.title, if (k.connected) k.email.ifBlank { "מחובר" } else "לא מחובר · התחברות",
                            sub = if (k.connected) listOf("נפתח בתוך הגלריה", k.free.ifBlank { null }?.let { "פנוי $it" }).filterNotNull().joinToString(" · ") else null,
                            leadingIcon = { CloudIcon(k, 30.dp) }) { onDismiss(); act?.openCloud(k) }
                        if (k.connected) SetLink("ניתוק ${k.title} מהגלריה", sub = "לא משפיע על אפליקציות אחרות", divider = i < CloudKind.entries.lastIndex) { act?.disconnectCloud(k) }
                    }
                }
            },
            SetCat("🏠", "מסך הבית", "סדר, מה יופיע, קטגוריות, גישה מהירה") { HomeEditContent() },
        ),
        listOf(
            SetCat("📂", "ניהול קבצים", "מיון, תיקיות, קבצים מוסתרים") {
                SetSection("ניהול קבצים") {
                    SetPick("מיון", listOf("שם", "תאריך", "גודל", "סוג"), Prefs.fSort) { Prefs.fSort = it }
                    SetPick("כיוון", listOf("עולה", "יורד"), if (Prefs.fDesc) 1 else 0) { Prefs.fDesc = it == 1 }
                    SetSwitch("תיקיות לפני קבצים", checked = Prefs.fFoldersFirst) { Prefs.fFoldersFirst = it }
                    SetSwitch("הצגת קבצי מערכת מוסתרים", "שמות שמתחילים בנקודה", Prefs.fHidden, divider = false) { Prefs.fHidden = it }
                }
            },
            SetCat("☑️", "פעולות אחרי בחירה", "סדר, מראה ומיקום") {
                var fa by remember { mutableStateOf(false) }
                SetSection("פעולות אחרי בחירה") {
                    SetLink("סדר, מראה ומיקום של הפעולות", "${FileActions.order().count { it !in FileActions.hidden() }} פעולות · " +
                        (if (FileActions.pos == 0) "למעלה" else "סרגל צף למטה"), divider = false) { fa = true }
                }
                if (fa) SelActionsSheet(FileActions, "פעולות אחרי בחירת קבצים") { fa = false }
            },
            SetCat("⭐", "אפליקציית ברירת מחדל", "הורדות, תיקיות ובחירת קבצים") { DefaultAppSection() },
            SetCat("⚙️", "מתקדם", "מציג פנימי, בחירת תיקיות") {
                SetSection("מתקדם") {
                    SetSwitch("שימוש במציג שבתוך האפליקציה", "תמונות וסרטונים נפתחים בגלריה, לא באפליקציה אחרת", Prefs.fInAppViewer) { Prefs.fInAppViewer = it }
                    SetSwitch("אפשר לבחור גם תיקיות", checked = Prefs.fSelectDirs) { Prefs.fSelectDirs = it }
                    SetSwitch("רטט כשמתחילים לבחור", checked = Prefs.haptic, divider = false) { Prefs.haptic = it }
                }
            },
        ),
        listOf(
            SetCat("📤", "שיתוף", "איכות, ZIP, שיתוף מהיר") { SharingSection(withZip = true) },
            SetCat("🎨", "עיצוב", "ערכת נושא וצבע") { DesignSection() },
            SetCat("ℹ️", "פרטיות ואודות", "הרשאות, גישה לכל הקבצים, גרסה") {
                AboutSection {
                    SetLink("גישה לכל הקבצים", if (android.os.Environment.isExternalStorageManager()) "מופעלת" else "כבויה") {
                        ctx.startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:${ctx.packageName}")))
                    }
                }
            },
        ),
    ))
}

// ───────────────────────── files home: order + what appears ─────────────────────────

val HomeSections = linkedMapOf("cats" to "קטגוריות", "recent" to "קבצים אחרונים", "storage" to "אחסון", "cloud" to "ענן", "quick" to "גישה מהירה")

fun homeOrder(): List<String> {
    val saved = Prefs.fOrder.split(',').filter { it in HomeSections.keys }.distinct()
    return saved + HomeSections.keys.filter { it !in saved }
}

private fun sectionOn(k: String) = when (k) { "cats" -> Prefs.fShowCats; "recent" -> Prefs.fShowRecent; "storage" -> Prefs.fShowStorage; "cloud" -> Prefs.fShowCloud; else -> Prefs.fShowQuick }
private fun setSection(k: String, v: Boolean) { when (k) { "cats" -> Prefs.fShowCats = v; "recent" -> Prefs.fShowRecent = v; "storage" -> Prefs.fShowStorage = v; "cloud" -> Prefs.fShowCloud = v; else -> Prefs.fShowQuick = v } }

@Composable
fun HomeEditSheet(onDismiss: () -> Unit) = SettingsSheet("עריכת מסך הבית", onDismiss) { HomeEditContent() }

@Composable
fun HomeEditContent() {
    val order = homeOrder()
    SetSection("סדר ומה יופיע", footer = "החצים מזיזים חלק למעלה או למטה. המתג מציג או מסתיר אותו.") {
        order.forEachIndexed { i, k ->
            Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = 12.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(enabled = i > 0, onClick = { Prefs.fOrder = order.toMutableList().apply { add(i - 1, removeAt(i)) }.joinToString(",") }) { Text("▲") }
                TextButton(enabled = i < order.lastIndex, onClick = { Prefs.fOrder = order.toMutableList().apply { add(i + 1, removeAt(i)) }.joinToString(",") }) { Text("▼") }
                Text(HomeSections[k] ?: k, fontSize = 16.sp, modifier = Modifier.weight(1f))
                Switch(sectionOn(k), { setSection(k, it) })
            }
            if (i < order.lastIndex) RowDivider()
        }
    }
    SetSection("עיגולי הקטגוריות") {
        val off = Prefs.fCatsOff.split(',').filter { it.isNotBlank() }.toSet()
        HomeCatNames.forEach { (key, title) ->
            SetSwitch(title, checked = key !in off, divider = key != HomeCatNames.keys.last()) { on ->
                Prefs.fCatsOff = (if (on) off - key else off + key).joinToString(",")
            }
        }
    }
    SetSection("גישה מהירה", footer = "להוספת תיקייה: בכל תיקייה ברשימת הקבצים, ⋮ ← \"הוספה לגישה מהירה\". לחיצה ארוכה על משבצת מסירה אותה.") {
        val q = FileRepo.quick()
        if (q.isEmpty()) Text("אין תיקיות בגישה מהירה", color = Muted, modifier = Modifier.padding(20.dp))
        q.forEachIndexed { i, f ->
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(f.emoji, fontSize = 22.sp); Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) { Text(f.title); Text(f.dir.absolutePath.removePrefix(FileRepo.root.absolutePath), fontSize = 11.sp, color = Muted) }
                TextButton(onClick = { FileRepo.removeQuick(f.dir) }) { Text("הסרה", color = Danger) }
            }
            if (i < q.lastIndex) RowDivider()
        }
        SetLink("החזרת ברירת המחדל", divider = false) { Prefs.fQuick = "" }
    }
}

@Composable
private fun HiddenFoldersDialog(onDismiss: () -> Unit) {
    val all = remember(Repo.media) { Repo.buckets() }
    var hidden by remember { mutableStateOf(Prefs.hiddenFolders) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("תיקיות שיופיעו באלבומים") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("מסומן = מופיע. בטל סימון כדי להסתיר תיקייה (למשל אם הפכת אותה לאלבום).", fontSize = 12.sp, color = Muted)
                all.forEach { f ->
                    val k = "b:${f.key}"
                    Row(Modifier.fillMaxWidth().clickable { hidden = if (k in hidden) hidden - k else hidden + k }, verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(k !in hidden, { on -> hidden = if (on) hidden - k else hidden + k })
                        Text("${f.title} · ${f.items.size}")
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { Prefs.aHidden = hidden.joinToString("\n"); onDismiss() }) { Text("שמירה") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("ביטול") } },
    )
}


@Composable
fun SederYomSection() {
    val ctx = LocalContext.current
    val calPerm = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { ok ->
        Prefs.calNames = ok; CalNames.names = emptyMap()
        if (!ok) toast(ctx, "בלי גישה ליומן הטיולים יקבלו שם לפי המקום")
    }
    val notifPerm = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { ok ->
        if (!ok) toast(ctx, "בלי הרשאת התראות התזכורת לא תופיע")
    }
    var calExplain by remember { mutableStateOf(false) }
    var notifExplain by remember { mutableStateOf(false) }
    if (calExplain) PermExplainDialog("גישה ליומן",
        "כדי לתת לטיולים ולאירועים שם מהיומן (למשל \"חופשה ביוון\") גלריה+ קוראת כותרות וזמנים של אירועים. השמות נשמרים רק בטלפון. בלי ההרשאה הטיולים יקבלו שם לפי המקום.",
        onDismiss = { calExplain = false }) { calExplain = false; calPerm.launch(android.Manifest.permission.READ_CALENDAR) }
    if (notifExplain) PermExplainDialog("הרשאת התראות",
        "כדי שהתזכורת החודשית לניקוי הגלריה תופיע צריך הרשאת התראות. בלי ההרשאה התזכורת פשוט לא תופיע, ושאר האפליקציה עובדת כרגיל.",
        onDismiss = { notifExplain = false }) { notifExplain = false; notifPerm.launch(android.Manifest.permission.POST_NOTIFICATIONS) }
    val installed = remember { SederYom.installed(ctx) }
    SetSection("סדר יום", footer = "בבחירת תמונות: 🗂️ לסדר יום — אירוע מצילום מסך, תזכורת עם התמונה או סריקה ל-PDF. בסדר יום: 🖼️ ביום או באירוע פותח את התמונות מאותו זמן.") {
        SetLink("אפליקציית סדר יום", if (installed) "מותקנת · מחוברת" else "לא מותקנת", divider = true) { if (installed) launchApp(ctx, SederYom.PKG) }
        SetSwitch("שמות לטיולים ואירועים מהיומן", "למשל \"חופשה ביוון\" במקום \"טיול לכרתים\"", Prefs.calNames && CalNames.canRead(ctx)) {
            if (it && !CalNames.canRead(ctx)) calExplain = true else { Prefs.calNames = it; CalNames.names = emptyMap() }
        }
        SetSwitch("תזכורת ניקוי חודשית", "התראה עם מספר הכפולות והמקום שאפשר לפנות; לחיצה פותחת את הניקוי", Prefs.cleanupMonthly, divider = false) {
            Prefs.cleanupMonthly = it; CleanupReminder.schedule(ctx)
            if (it && android.os.Build.VERSION.SDK_INT >= 33 && ctx.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED)
                notifExplain = true
        }
    }
}


// ───────────────────────── actions after selecting photos ─────────────────────────

/** A configurable row of actions (order, visibility, look) — one for photos, one for files */
class ActionSet(
    val all: LinkedHashMap<String, Pair<String, String>>,     // key → (emoji, name)
    private val getOrder: () -> String, private val setOrder: (String) -> Unit,
    private val getHidden: () -> String, private val setHidden: (String) -> Unit,
    private val getStyles: () -> String, private val setStyles: (String) -> Unit,
    private val getMain: () -> Int = { 0 }, private val setMain: (Int) -> Unit = {},
    private val getPos: () -> Int = { Prefs.actPos }, private val setPos: (Int) -> Unit = { Prefs.actPos = it },
) {
    /** how many actions are buttons in the bar; the rest are under "עוד" (0 = all) */
    fun mainCount() = getMain()
    fun setMainCount(n: Int) = setMain(n)
    var pos: Int
        get() = getPos()
        set(v) = setPos(v)
    fun order(): List<String> {
        val saved = getOrder().split(',').filter { it in all.keys }.distinct()
        return saved + all.keys.filter { it !in saved }
    }
    fun move(i: Int, d: Int) { val o = order().toMutableList(); o.add(i + d, o.removeAt(i)); setOrder(o.joinToString(",")) }
    fun hidden(): Set<String> = getHidden().split(',').filter { it.isNotBlank() }.toSet()
    fun setShown(k: String, on: Boolean) { setHidden((if (on) hidden() - k else hidden() + k).joinToString(",")) }
    fun style(k: String): Int = getStyles().split(',').firstOrNull { it.startsWith("$k:") }?.substringAfter(':')?.toIntOrNull() ?: 0
    fun setStyle(k: String, v: Int) {
        setStyles((getStyles().split(',').filter { it.isNotBlank() && !it.startsWith("$k:") } + "$k:$v").joinToString(","))
    }
    fun reset() { setOrder(""); setHidden(""); setStyles("") }
    val styles = listOf("אייקון", "אימוג'י", "טקסט בלבד")
}

val SelActions = ActionSet(
    linkedMapOf(
        "cloud" to ("☁️" to "לענן"), "album" to ("📚" to "לאלבום"), "share" to ("📤" to "שיתוף"),
        "quick" to ("🟢" to "שיתוף מהיר"), "memories" to ("💝" to "לזכרונות"), "seder" to ("🗂️" to "לסדר יום"),
        "fav" to ("❤️" to "מועדף"), "lock" to ("🔒" to "לנעולה"), "text" to ("🔤" to "טקסט ו-QR"), "delete" to ("🗑️" to "מחיקה"),
    ),
    { Prefs.actOrder }, { Prefs.actOrder = it }, { Prefs.actHidden }, { Prefs.actHidden = it }, { Prefs.actStyles }, { Prefs.actStyles = it },
    { Prefs.actMain }, { Prefs.actMain = it },
)

val FileActions = ActionSet(
    linkedMapOf(
        "moveto" to ("📂" to "העברה"), "copyto" to ("📁" to "העתקה"), "share" to ("📤" to "שיתוף"), "delete" to ("🗑️" to "מחיקה"),
        "quick" to ("🟢" to "שיתוף מהיר"), "cloud" to ("☁️" to "לענן"), "rename" to ("✏️" to "שינוי שם"),
        "copy" to ("📋" to "העתקה ללוח"), "move" to ("✂️" to "גזירה ללוח"), "lock" to ("🔒" to "העברה לתיקייה הנעולה"),
    ),
    { Prefs.fActOrder }, { Prefs.fActOrder = it }, { Prefs.fActHidden }, { Prefs.fActHidden = it }, { Prefs.fActStyles }, { Prefs.fActStyles = it },
    { Prefs.fActMain }, { Prefs.fActMain = it }, { Prefs.fActPos }, { Prefs.fActPos = it },
)

@Composable
fun SelActionsSheet(set: ActionSet = SelActions, title: String = "פעולות אחרי בחירה", onDismiss: () -> Unit) = SettingsSheet(title, onDismiss) {
    SetSection("מראה ומיקום", footer = "גודל האייקונים והשמות משותפים לגלריה ולקבצים.") {
        SetPick("מיקום הפעולות", listOf("למעלה, מתחת למספר הנבחרים", "למטה, בסרגל צף"), set.pos) { set.pos = it }
        SetPick("כפתורים בסרגל (השאר תחת \"עוד\")", listOf("הכל בסרגל", "3", "4", "5", "6"),
            when (set.mainCount()) { 3 -> 1; 4 -> 2; 5 -> 3; 6 -> 4; else -> 0 }) { set.setMainCount(listOf(0, 3, 4, 5, 6)[it]) }
        SetPick("גודל האייקונים", listOf("קטן", "בינוני", "גדול"), Prefs.actSize) { Prefs.actSize = it }
        SetSwitch("שם מתחת לכל אייקון", checked = Prefs.actLabels, divider = false) { Prefs.actLabels = it }
    }
    // live preview
    SetSection("תצוגה מקדימה") {
        Box(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterHorizontally)) {
                ActionItems(set, set.all.map { (k, v) -> ActItem(k, v.first, v.second, appIcon = if (k == "quick") "com.whatsapp" else null) {} })
            }
        }
    }
    val order = set.order()
    val hidden = set.hidden()
    var stylePick by remember { mutableStateOf<String?>(null) }
    SetSection("סדר, הצגה ומראה לכל פעולה", footer = "החצים מזיזים פעולה; הראשונות מופיעות בסרגל והשאר תחת \"עוד\". המתג מציג או מסתיר. לחיצה על המראה מחליפה בין אייקון, אימוג'י וטקסט בלבד.") {
        order.forEachIndexed { i, k ->
            val (e, n) = set.all[k]!!
            Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 8.dp, top = 2.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(enabled = i > 0, onClick = { set.move(i, -1) }, contentPadding = PaddingValues(4.dp)) { Text("▲") }
                TextButton(enabled = i < order.lastIndex, onClick = { set.move(i, 1) }, contentPadding = PaddingValues(4.dp)) { Text("▼") }
                val ic = iconFor(e)
                Box(Modifier.size(28.dp), contentAlignment = Alignment.Center) {
                    if (set.style(k) == 0 && ic != null) Icon(ic, null, Modifier.size(22.dp)) else if (set.style(k) == 1) Text(e, fontSize = 18.sp)
                }
                Text(n, fontSize = 16.sp, modifier = Modifier.weight(1f).padding(start = 6.dp))
                TextButton(onClick = { stylePick = k }) { Text(set.styles[set.style(k)], fontSize = 13.sp) }
                Switch(k !in hidden, { on -> set.setShown(k, on) })
            }
            if (i < order.lastIndex) RowDivider()
        }
    }
    SetSection(null) {
        SetLink("החזרת ברירת המחדל", divider = false) {
            set.reset(); Prefs.actSize = 1; Prefs.actLabels = true; set.pos = if (set === FileActions) 1 else 0
            set.setMainCount(if (set === FileActions) 4 else 0)
        }
    }
    stylePick?.let { k ->
        RadioDialog("מראה: ${set.all[k]!!.second}", set.styles, set.style(k), { stylePick = null }) { v -> set.setStyle(k, v); stylePick = null }
    }
}


/** How to make גלריה+ the app that opens downloads/folders and picks files for other apps */
@Composable
fun DefaultAppSection() {
    val ctx = LocalContext.current
    SetSection("גלריה+ כאפליקציית ברירת המחדל לקבצים", footer = "אנדרואיד לא מאפשר לאפליקציה לקבוע את עצמה כברירת מחדל — זה נעשה פעם אחת בחלון הבחירה: בוחרים \"גלריה+\" ולוחצים \"תמיד\". אם כבר נבחרה אפליקציה אחרת עם \"תמיד\", קודם מנקים אותה (הכפתור למטה).") {
        SetLink("📥 פתיחת ההורדות", sub = "התראת הורדה ← \"פתיחת תיקייה\" / \"הורדות\" ← בוחרים גלריה+ ← תמיד") {
            try { ctx.startActivity(android.content.Intent(android.app.DownloadManager.ACTION_VIEW_DOWNLOADS)) } catch (_: Exception) {}
        }
        SetLink("📂 בחירת קבצים לאפליקציות אחרות", sub = "כשאפליקציה מבקשת לצרף קובץ (וואטסאפ, Gmail…) תופיע גלריה+ ברשימה, עם חיפוש וקבצים אחרונים") {}
        SetLink("🧹 ניקוי ברירת מחדל קודמת", sub = "פותח את הגדרות \"הקבצים שלי\" של סמסונג ← \"הגדרה כברירת מחדל\" ← ניקוי") {
            try { ctx.startActivity(android.content.Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:com.sec.android.app.myfiles"))) }
            catch (_: Exception) { try { ctx.startActivity(android.content.Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)) } catch (_: Exception) {} }
        }
        SetLink("⚙️ אפליקציות ברירת מחדל בטלפון", divider = false) {
            try { ctx.startActivity(android.content.Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)) } catch (_: Exception) {}
        }
    }
}
