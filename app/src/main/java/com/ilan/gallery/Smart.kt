package com.ilan.gallery

import android.content.Context
import android.location.Geocoder
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Calendar
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

// ───────────────────────── free search in Hebrew (on the phone) ─────────────────────────

/** Hebrew words → on-device image labels (English, from ML Kit) */
private val heLabels: Map<String, List<String>> = mapOf(
    "ים" to listOf("beach", "sea", "ocean", "sand", "surfing", "swimwear", "wave", "coast", "lake"),
    "חוף" to listOf("beach", "sand", "sea", "swimwear", "coast"),
    "בריכה" to listOf("swimming pool", "pool", "swimwear", "swimming"),
    "מים" to listOf("water", "sea", "lake", "river", "swimming pool", "waterfall"),
    "נהר" to listOf("river", "lake", "waterfall"), "אגם" to listOf("lake", "river"), "מפל" to listOf("waterfall"),
    "שקיעה" to listOf("sunset", "dusk", "sky"), "זריחה" to listOf("sunset", "dusk", "sky"),
    "שמיים" to listOf("sky", "cloud"), "ענן" to listOf("cloud", "sky"), "עננים" to listOf("cloud", "sky"),
    "הר" to listOf("mountain", "hill", "rock", "cliff", "glacier"), "הרים" to listOf("mountain", "hill", "rock", "cliff"),
    "טבע" to listOf("nature", "mountain", "forest", "tree", "flora", "plant", "flower", "hill", "grass", "field", "jungle"),
    "יער" to listOf("forest", "tree", "jungle", "wood"), "עץ" to listOf("tree", "forest", "wood"), "עצים" to listOf("tree", "forest"),
    "פרח" to listOf("flower", "petal", "flora", "plant"), "פרחים" to listOf("flower", "petal", "flora", "plant"),
    "צמח" to listOf("plant", "flora", "flower"), "דשא" to listOf("grass", "lawn", "field"),
    "אוכל" to listOf("food", "dish", "cuisine", "meal", "dessert", "cake", "pizza", "bread", "cheeseburger", "bento", "fast food", "vegetable", "fruit", "tableware", "sushi", "soup", "salad"),
    "ארוחה" to listOf("food", "dish", "cuisine", "meal", "tableware"), "מסעדה" to listOf("restaurant", "food", "dish", "cuisine", "tableware", "menu"),
    "קפה" to listOf("coffee", "cup", "cafe", "drink"), "שתייה" to listOf("drink", "cup", "wine", "beer", "cocktail"),
    "יין" to listOf("wine", "glass"), "בירה" to listOf("beer"), "פיצה" to listOf("pizza"), "סושי" to listOf("sushi"),
    "עוגה" to listOf("cake", "dessert", "baked goods", "birthday"), "קינוח" to listOf("dessert", "cake", "ice cream"), "גלידה" to listOf("ice cream", "dessert"),
    "יומולדת" to listOf("birthday", "cake", "candle", "balloon", "party"), "הולדת" to listOf("birthday", "cake", "candle", "balloon", "party"),
    "מסיבה" to listOf("party", "balloon", "crowd", "fun", "event"), "חתונה" to listOf("wedding", "bride", "dress", "suit", "event"),
    "אירוע" to listOf("event", "party", "crowd", "wedding", "stage", "concert"),
    "הופעה" to listOf("concert", "stage", "musician", "music", "crowd", "musical instrument", "performance"),
    "קונצרט" to listOf("concert", "stage", "musician", "music", "crowd"), "מוזיקה" to listOf("music", "musician", "musical instrument", "guitar"),
    "כלב" to listOf("dog", "pet"), "כלבים" to listOf("dog", "pet"), "חתול" to listOf("cat", "pet"), "חתולים" to listOf("cat", "pet"),
    "ציפור" to listOf("bird"), "סוס" to listOf("horse"), "דגים" to listOf("fish", "aquarium"),
    "חיות" to listOf("animal", "dog", "cat", "bird", "horse", "pet", "fish", "insect", "zoo"), "חיה" to listOf("animal", "dog", "cat", "bird", "pet"),
    "מכונית" to listOf("car", "vehicle", "wheel"), "רכב" to listOf("car", "vehicle", "wheel"), "אופנוע" to listOf("motorcycle", "vehicle"),
    "אופניים" to listOf("bicycle"), "מטוס" to listOf("airplane", "aircraft", "airport"), "רכבת" to listOf("train", "railway"), "סירה" to listOf("boat", "watercraft"),
    "עיר" to listOf("city", "building", "skyscraper", "street", "road", "tower", "town"), "רחוב" to listOf("street", "road", "building"),
    "בניין" to listOf("building", "skyscraper", "tower", "house"), "גשר" to listOf("bridge"), "בית" to listOf("house", "room", "home", "building"),
    "שלג" to listOf("snow", "ski", "skiing", "winter", "ice"), "סקי" to listOf("ski", "skiing", "snow"),
    "ספורט" to listOf("sports", "ball", "stadium", "team", "football", "basketball", "soccer"), "כדורגל" to listOf("football", "soccer", "ball", "stadium"),
    "כדורסל" to listOf("basketball", "ball"), "משחק" to listOf("toy", "game", "ball", "play"), "צעצוע" to listOf("toy"),
    "טיול" to listOf("mountain", "beach", "hiking", "nature", "forest", "landmark", "tourism", "vacation", "monument"),
    "חופשה" to listOf("beach", "vacation", "swimming pool", "hotel", "resort", "tourism"), "מלון" to listOf("hotel", "resort", "room"),
    "מוזיאון" to listOf("museum", "painting", "art", "sculpture", "statue"), "אומנות" to listOf("art", "painting", "sculpture"),
    "מחשב" to listOf("computer", "laptop", "monitor", "keyboard", "screen"), "טלפון" to listOf("mobile phone", "phone", "screen"),
    "ספר" to listOf("book", "paper"), "ספרים" to listOf("book"), "שולחן" to listOf("table", "desk"),
    "תינוק" to listOf("baby", "child", "infant"), "חיוך" to listOf("smile"), "סלפי" to listOf("selfie", "smile"),
    "לילה" to listOf("night", "darkness", "moon", "light"), "אור" to listOf("light", "lamp", "candle"), "זיקוקים" to listOf("fireworks"),
    "נר" to listOf("candle"), "נרות" to listOf("candle"), "חנוכה" to listOf("candle", "menorah"), "בגדים" to listOf("clothing", "dress", "shoe", "jacket", "jeans"),
)

/** Words that mean a whole category */
private val heCats: Map<String, Cat> = mapOf(
    "מסמך" to Cat.DOCS, "מסמכים" to Cat.DOCS, "טופס" to Cat.DOCS, "טפסים" to Cat.DOCS, "קבלה" to Cat.DOCS, "קבלות" to Cat.DOCS,
    "חשבונית" to Cat.DOCS, "חשבוניות" to Cat.DOCS, "מכתב" to Cat.DOCS, "אישור" to Cat.DOCS, "דף" to Cat.DOCS, "תעודה" to Cat.DOCS, "מרשם" to Cat.DOCS,
    "אנשים" to Cat.PEOPLE, "ילדים" to Cat.PEOPLE, "ילד" to Cat.PEOPLE, "ילדה" to Cat.PEOPLE, "משפחה" to Cat.PEOPLE, "פנים" to Cat.PEOPLE,
    "חברים" to Cat.PEOPLE, "אני" to Cat.PEOPLE, "פורטרט" to Cat.PEOPLE,
    "צילומי" to Cat.SCREENSHOTS, "צילום" to Cat.SCREENSHOTS, "מסך" to Cat.SCREENSHOTS, "סקרינשוט" to Cat.SCREENSHOTS,
    "סרטון" to Cat.VIDEOS, "סרטונים" to Cat.VIDEOS, "וידאו" to Cat.VIDEOS, "וידיאו" to Cat.VIDEOS,
    "וואטסאפ" to Cat.WHATSAPP, "ווטסאפ" to Cat.WHATSAPP, "הורדות" to Cat.DOWNLOADS, "מצלמה" to Cat.CAMERA,
)

private val heMonths = listOf("ינואר", "פברואר", "מרץ", "אפריל", "מאי", "יוני", "יולי", "אוגוסט", "ספטמבר", "אוקטובר", "נובמבר", "דצמבר")
private val stop = setOf("של", "עם", "את", "על", "גם", "או", "כל", "זה", "זו", "שלי", "שלנו", "תמונה", "תמונות", "תמונת", "ליד", "אצל")

data class SearchResult(val items: List<MediaItem>, val understood: List<String>, val ignored: List<String>)

object SmartSearch {
    private fun candidates(word: String): List<String> {
        val out = mutableListOf(word)
        var w = word
        repeat(2) { if (w.length > 2 && w[0] in "בהלמוש") { w = w.drop(1); out += w } }
        return out
    }

    /** One word → a test for a photo, plus a human description (null if the word means nothing to us) */
    private fun termFor(raw: String, places: Map<Long, String>): Pair<(MediaItem, Analysis?) -> Boolean, String>? {
        val now = Calendar.getInstance()
        for (w in candidates(raw)) {
            heCats[w]?.let { c -> return { m: MediaItem, _: Analysis? -> Repo.matches(m, c) } to c.title }
            heLabels[w]?.let { ls -> return { _: MediaItem, a: Analysis? -> a != null && ls.any { l -> a.labels.contains(l) } } to w }
            val mi = heMonths.indexOf(w)
            if (mi >= 0) return { m: MediaItem, _: Analysis? -> Calendar.getInstance().apply { timeInMillis = m.date }.get(Calendar.MONTH) == mi } to w
            when (w) {
                "היום" -> return { m: MediaItem, _: Analysis? -> sameDay(m.date, now.timeInMillis) } to "היום"
                "אתמול" -> return { m: MediaItem, _: Analysis? -> sameDay(m.date, now.timeInMillis - 86_400_000L) } to "אתמול"
                "השבוע" -> return { m: MediaItem, _: Analysis? -> now.timeInMillis - m.date < 7 * 86_400_000L } to "השבוע"
                "החודש" -> return { m: MediaItem, _: Analysis? -> now.timeInMillis - m.date < 31 * 86_400_000L } to "החודש"
                "השנה" -> return { m: MediaItem, _: Analysis? -> year(m.date) == now.get(Calendar.YEAR) } to "השנה"
            }
        }
        raw.toIntOrNull()?.let { y -> if (y in 1990..2100) return { m: MediaItem, _: Analysis? -> year(m.date) == y } to "$y" }
        // names of close people
        for (w in candidates(raw)) {
            val ps = People.byName(w)
            if (ps.isNotEmpty() && w.length >= 2) {
                val ids = ps.flatMap { People.mediaOf[it.id] ?: emptySet() }.toSet()
                return { m: MediaItem, _: Analysis? -> m.id in ids } to ps.joinToString("/") { it.name }
            }
        }
        // free text: folder, file name, place name, English text or labels
        val low = raw.lowercase()
        return { m: MediaItem, a: Analysis? ->
            m.bucket.lowercase().contains(low) || m.name.lowercase().contains(low) ||
                (places[m.id]?.contains(raw) == true) ||
                (a != null && (a.text.contains(low) || a.labels.contains(low)))
        } to "\"$raw\""
    }

    fun run(q: String, media: List<MediaItem>, analysis: Map<Long, Analysis>, places: Map<Long, String>): SearchResult {
        val words = q.trim().split(Regex("[\\s,.־-]+")).filter { it.isNotBlank() && it !in stop }
        if (words.isEmpty()) return SearchResult(emptyList(), emptyList(), emptyList())
        val terms = words.mapNotNull { w -> termFor(w, places)?.let { Triple(w, it.first, it.second) } }
        val understood = ArrayList<String>(); val ignored = ArrayList<String>()
        var list = media
        for ((w, test, desc) in terms) {
            val next = list.filter { test(it, analysis[it.id]) }
            if (next.isEmpty() && desc.startsWith("\"")) { ignored += w; continue }   // unknown word with no match: skip it
            list = next; understood += desc
        }
        if (understood.isEmpty()) list = emptyList()
        return SearchResult(list, understood, ignored)
    }

    private fun year(ms: Long) = Calendar.getInstance().apply { timeInMillis = ms }.get(Calendar.YEAR)
    private fun sameDay(a: Long, b: Long): Boolean {
        val c1 = Calendar.getInstance().apply { timeInMillis = a }; val c2 = Calendar.getInstance().apply { timeInMillis = b }
        return c1.get(Calendar.YEAR) == c2.get(Calendar.YEAR) && c1.get(Calendar.DAY_OF_YEAR) == c2.get(Calendar.DAY_OF_YEAR)
    }
}

// ───────────────────────── trips & events (automatic albums) ─────────────────────────

data class PhotoEvent(val key: Long, val items: List<MediaItem>, val start: Long, val end: Long, val isTrip: Boolean,
                      val lat: Double, val lng: Double) {
    val days get() = ((end - start) / 86_400_000L).toInt() + 1
}

fun distanceKm(a1: Double, o1: Double, a2: Double, o2: Double): Double {
    val r = 6371.0
    val dLat = Math.toRadians(a2 - a1); val dLon = Math.toRadians(o2 - o1)
    val h = sin(dLat / 2) * sin(dLat / 2) + cos(Math.toRadians(a1)) * cos(Math.toRadians(a2)) * sin(dLon / 2) * sin(dLon / 2)
    return 2 * r * atan2(sqrt(h), sqrt(1 - h))
}

object Events {
    /** Events not yet saved as an album (most of their photos are already in one album) */
    fun unsaved(events: List<PhotoEvent>, albums: List<Album>): List<PhotoEvent> {
        if (albums.isEmpty()) return events
        val sets = albums.map { it.itemIds.toHashSet() }
        return events.filter { e -> sets.none { s -> e.items.count { it.id in s } >= e.items.size * 0.8 } }
    }

    /** Splits the camera roll into outings: a new one starts after a long gap or a big move */
    fun build(media: List<MediaItem>, analysis: Map<Long, Analysis>): List<PhotoEvent> {
        val cam = media.filter { !it.isScreenshot && !it.isWhatsApp && !it.isDownload && (it.isCamera || it.path.startsWith("DCIM", true)) }
            .sortedBy { it.date }
        if (cam.isEmpty()) return emptyList()
        // "home" = the most common rounded location
        val home = cam.mapNotNull { analysis[it.id]?.takeIf { a -> a.hasGps } }
            .groupingBy { (Math.round(it.lat * 20) / 20.0) to (Math.round(it.lng * 20) / 20.0) }.eachCount().maxByOrNull { it.value }?.key
        val groups = ArrayList<MutableList<MediaItem>>()
        var cur = mutableListOf<MediaItem>()
        var lastGps: Analysis? = null
        for (m in cam) {
            val a = analysis[m.id]?.takeIf { it.hasGps }
            val gap = if (cur.isEmpty()) 0L else m.date - cur.last().date
            val moved = a != null && lastGps != null && distanceKm(a.lat, a.lng, lastGps.lat, lastGps.lng) > 40
            if (cur.isNotEmpty() && (gap > 12 * 3_600_000L || moved)) { groups += cur; cur = mutableListOf() }
            cur += m
            if (a != null) lastGps = a
        }
        if (cur.isNotEmpty()) groups += cur
        return groups.mapNotNull { g ->
            val start = g.first().date; val end = g.last().date
            val days = ((end - start) / 86_400_000L) + 1
            if (g.size < 12 && !(days >= 2 && g.size >= 8)) return@mapNotNull null
            val gps = g.mapNotNull { analysis[it.id]?.takeIf { a -> a.hasGps } }
            val lat = gps.map { it.lat }.sorted().getOrNull(gps.size / 2) ?: 0.0
            val lng = gps.map { it.lng }.sorted().getOrNull(gps.size / 2) ?: 0.0
            val far = home != null && gps.isNotEmpty() && distanceKm(lat, lng, home.first, home.second) > 30
            PhotoEvent(g.first().id, g.sortedByDescending { it.date }, start, end, isTrip = days >= 2 || far, lat = lat, lng = lng)
        }.sortedByDescending { it.start }.take(150)
    }
}

/** Place names (in Hebrew) for locations, cached on the phone */
object Places {
    var names by mutableStateOf<Map<String, String>>(emptyMap()); private set
    fun key(lat: Double, lng: Double) = "%.2f,%.2f".format(java.util.Locale.US, lat, lng)

    fun load(ctx: Context) {
        val sp = ctx.getSharedPreferences("places", Context.MODE_PRIVATE)
        names = sp.all.mapNotNull { (k, v) -> (v as? String)?.let { k to it } }.toMap()
    }

    @Suppress("DEPRECATION")
    suspend fun resolve(ctx: Context, points: List<Pair<Double, Double>>) = withContext(Dispatchers.IO) {
        if (!Geocoder.isPresent()) return@withContext
        val sp = ctx.getSharedPreferences("places", Context.MODE_PRIVATE)
        val g = Geocoder(ctx, he)
        var changed = false
        for ((lat, lng) in points) {
            if (lat == 0.0 && lng == 0.0) continue
            val k = key(lat, lng)
            if (sp.contains(k)) continue
            val name = try {
                g.getFromLocation(lat, lng, 1)?.firstOrNull()?.let { a ->
                    listOfNotNull(a.locality ?: a.subAdminArea ?: a.adminArea, a.countryName?.takeIf { it != "ישראל" }).joinToString(", ")
                }
            } catch (_: Exception) { null } ?: continue
            if (name.isBlank()) continue
            sp.edit().putString(k, name).apply(); changed = true
        }
        if (changed) withContext(Dispatchers.Main) { load(ctx) }
    }

    fun of(lat: Double, lng: Double): String? = if (lat == 0.0 && lng == 0.0) null else names[key(lat, lng)]
}

fun eventTitle(e: PhotoEvent): String {
    CalNames.names[e.key]?.let { return it }   // named after the diary event most photos were taken in
    val place = Places.of(e.lat, e.lng)
    return when {
        place != null && e.isTrip -> "טיול ל$place"
        place != null -> place
        e.isTrip -> "טיול"
        else -> "אירוע"
    }
}

fun eventDates(e: PhotoEvent): String {
    val c1 = Calendar.getInstance().apply { timeInMillis = e.start }; val c2 = Calendar.getInstance().apply { timeInMillis = e.end }
    val sameDay = c1.get(Calendar.YEAR) == c2.get(Calendar.YEAR) && c1.get(Calendar.DAY_OF_YEAR) == c2.get(Calendar.DAY_OF_YEAR)
    return if (sameDay) java.text.SimpleDateFormat("d בMMMM yyyy", he).format(java.util.Date(e.start))
    else if (c1.get(Calendar.MONTH) == c2.get(Calendar.MONTH) && c1.get(Calendar.YEAR) == c2.get(Calendar.YEAR))
        "${c1.get(Calendar.DAY_OF_MONTH)}–" + java.text.SimpleDateFormat("d בMMMM yyyy", he).format(java.util.Date(e.end))
    else java.text.SimpleDateFormat("d.M", he).format(java.util.Date(e.start)) + "–" + java.text.SimpleDateFormat("d.M.yyyy", he).format(java.util.Date(e.end))
}

// ───────────────────────── cleanup ─────────────────────────

object Cleanup {
    /** Groups of identical / near-identical photos (burst shots, copies) — best one first */
    fun duplicates(media: List<MediaItem>, analysis: Map<Long, Analysis>): List<List<MediaItem>> {
        val imgs = media.filter { !it.isVideo && (analysis[it.id]?.hash ?: 0L) != 0L }.sortedBy { it.date }
        val parent = IntArray(imgs.size) { it }
        fun find(x: Int): Int { var a = x; while (parent[a] != a) { parent[a] = parent[parent[a]]; a = parent[a] }; return a }
        fun union(a: Int, b: Int) { val ra = find(a); val rb = find(b); if (ra != rb) parent[rb] = ra }
        val hash = imgs.map { analysis[it.id]!!.hash }
        // identical anywhere (e.g. the same photo saved twice)
        val byHash = HashMap<Long, Int>()
        hash.forEachIndexed { i, h -> byHash[h]?.let { union(it, i) } ?: run { byHash[h] = i } }
        // near-identical within a few minutes (burst / several takes)
        for (i in imgs.indices) {
            var j = i + 1
            while (j < imgs.size && imgs[j].date - imgs[i].date < 3 * 60_000L) {
                if (java.lang.Long.bitCount(hash[i] xor hash[j]) <= 6) union(i, j)
                j++
            }
        }
        return imgs.indices.groupBy { find(it) }.values.filter { it.size > 1 }
            .map { g -> g.map { imgs[it] }.sortedWith(compareByDescending<MediaItem> { it.width.toLong() * it.height }.thenByDescending { it.size }) }
            .sortedByDescending { g -> g.first().date }
    }

    fun oldScreenshots(media: List<MediaItem>, days: Int): List<MediaItem> {
        val limit = System.currentTimeMillis() - days * 86_400_000L
        return media.filter { it.isScreenshot && it.date < limit }
    }

    fun bigVideos(media: List<MediaItem>, minMb: Int = 100): List<MediaItem> =
        media.filter { it.isVideo && it.size > minMb * 1_048_576L }.sortedByDescending { it.size }
}

@Suppress("unused")
private fun near(a: Double, b: Double) = abs(a - b) < 1e-9
