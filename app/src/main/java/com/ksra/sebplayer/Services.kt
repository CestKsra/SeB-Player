package com.ksra.sebplayer

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

/**
 * Services: Letterboxd + Serializd only (v2.2.7 removed the unused
 * Stremio addons and connector cards to keep this screen clean).
 *
 * Everything is local-first: imports live in encrypted SharedPreferences
 * JSON on this device, no account, no server of ours. Letterboxd and
 * Serializd have no public API for this, so import is by the user's own
 * export file / pasted list and "open" is a deep link to the site.
 * Previously stored addon data is simply no longer read.
 */

// ---------------------------------------------------------------------------
// Shared helpers
// ---------------------------------------------------------------------------

/** "The Dark-Knight!" -> "dark knight" (keeps non-Latin letters, drops articles). */
fun normalizeServiceTitle(s: String): String = s.lowercase()
    .replace(Regex("[^\\p{L}\\p{N} ]"), " ")
    .replace(Regex("\\b(the|a|an)\\b"), " ")
    .replace(Regex("\\s+"), " ").trim()

fun serviceTitleKey(title: String, year: Int?): String =
    normalizeServiceTitle(title) + "|" + (year?.toString() ?: "")

/** Minimal RFC-4180 CSV parser: quoted fields, "" escapes, CRLF, BOM. */
fun parseCsv(text: String): List<List<String>> {
    val src = text.removePrefix("\uFEFF")
    val rows = mutableListOf<List<String>>()
    var row = mutableListOf<String>()
    val field = StringBuilder()
    var inQuotes = false
    var i = 0
    fun endField() { row.add(field.toString()); field.clear() }
    fun endRow() { endField(); if (row.any { it.isNotBlank() }) rows.add(row); row = mutableListOf() }
    while (i < src.length) {
        val c = src[i]
        when {
            inQuotes && c == '"' && i + 1 < src.length && src[i + 1] == '"' -> { field.append('"'); i += 2 }
            c == '"' -> { inQuotes = !inQuotes; i++ }
            !inQuotes && c == ',' -> { endField(); i++ }
            !inQuotes && (c == '\n' || c == '\r') -> {
                if (c == '\r' && i + 1 < src.length && src[i + 1] == '\n') i++
                endRow(); i++
            }
            else -> { field.append(c); i++ }
        }
    }
    if (field.isNotEmpty() || row.isNotEmpty()) endRow()
    return rows
}

private fun openUrl(ctx: Context, url: String): Boolean = try {
    ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    true
} catch (e: Exception) { false }

private fun stars(rating: Double?): String {
    if (rating == null) return ""
    val full = rating.toInt()
    val half = if (rating - full >= 0.5) "½" else ""
    return "★".repeat(full.coerceIn(0, 5)) + half
}

// ---------------------------------------------------------------------------
// Letterboxd (CSV export import)
// ---------------------------------------------------------------------------

/** kind: "watched" | "watchlist" | "ratings" | "diary" */
data class LetterboxdEntry(
    val name: String,
    val year: Int?,
    val uri: String,
    val date: String,
    val rating: Double?,
    val kind: String
) {
    val watched: Boolean get() = kind != "watchlist"
    val key: String get() = serviceTitleKey(name, year)
}

/**
 * Parses a Letterboxd export CSV. Known shapes (header row always present):
 *  watchlist.csv / watched.csv: Date,Name,Year,Letterboxd URI
 *  ratings.csv:                 Date,Name,Year,Letterboxd URI,Rating
 *  diary.csv:                   Date,Name,Year,Letterboxd URI,Rating,Rewatch,Tags,Watched Date,Review
 * watched vs watchlist is only distinguishable by file name, so pass
 * [sourceName] (the picked file's display name) when known.
 */
fun parseLetterboxdCsv(text: String, sourceName: String = ""): List<LetterboxdEntry> {
    val rows = parseCsv(text)
    if (rows.size < 2) return emptyList()
    val header = rows.first().map { it.trim().lowercase() }
    fun col(vararg names: String): Int = header.indexOfFirst { it in names }
    val nameI = col("name", "title")
    if (nameI < 0) return emptyList()
    val dateI = col("date"); val yearI = col("year")
    val uriI = col("letterboxd uri", "uri", "url")
    val ratingI = col("rating")
    val isDiary = col("watched date", "rewatch", "review") >= 0
    val kind = when {
        isDiary -> "diary"
        ratingI >= 0 -> "ratings"
        sourceName.lowercase().contains("watchlist") -> "watchlist"
        else -> "watched"
    }
    return rows.drop(1).mapNotNull { r ->
        val name = r.getOrNull(nameI)?.trim().orEmpty()
        if (name.isBlank()) return@mapNotNull null
        LetterboxdEntry(
            name = name,
            year = r.getOrNull(yearI)?.trim()?.toIntOrNull(),
            uri = r.getOrNull(uriI)?.trim().orEmpty(),
            date = r.getOrNull(dateI)?.trim().orEmpty(),
            rating = r.getOrNull(ratingI)?.trim()?.toDoubleOrNull()?.takeIf { it in 0.5..5.0 },
            kind = kind
        )
    }
}

/** Opens the film on Letterboxd (app if installed, else browser). */
fun openLetterboxd(ctx: Context, entry: LetterboxdEntry): Boolean =
    entry.uri.startsWith("http") && openUrl(ctx, entry.uri)

/** Plain text the user can paste as a Letterboxd/Serializd review. */
fun reviewShareText(title: String, year: Int?, rating: Double?, review: String = ""): String {
    val head = title + (year?.let { " ($it)" } ?: "") +
        (rating?.let { " — ${stars(it)}" } ?: "")
    return if (review.isBlank()) head else "$head\n\n${review.trim()}"
}


// ---------------------------------------------------------------------------
// Serializd (manual paste import — no public API)
// ---------------------------------------------------------------------------

data class SerializdEntry(
    val name: String,
    val year: Int? = null,
    val rating: Double? = null,      // 0.5..5 scale
    val status: String = "watched"   // watched | watching | watchlist | paused | dropped
)

/** Verified 2026-12-11: profiles live at https://www.serializd.com/user/<name> */
fun serializdProfileUrl(username: String): String =
    if (username.isBlank()) "https://www.serializd.com/"
    else "https://www.serializd.com/user/" + Uri.encode(username.trim())

fun openSerializd(ctx: Context, username: String = ""): Boolean =
    openUrl(ctx, serializdProfileUrl(username))

/**
 * Parses a pasted list, one show per line. Accepted per line (all optional
 * except the name): "Dark", "Dark - 4.5", "Dark (2017) 9/10",
 * "Dark, 2017, 4.5, watched", "Dark | watching".
 * A CSV with a name/title header row is also understood.
 */
fun parseSerializdText(text: String): List<SerializdEntry> {
    val lines = text.lines().map { it.trim() }.filter { it.isNotBlank() }
    if (lines.isEmpty()) return emptyList()
    val statuses = listOf("watched", "watching", "watchlist", "paused", "dropped")
    // CSV-ish with header
    val first = lines.first().lowercase()
    if (first.contains(",") && (first.startsWith("name") || first.startsWith("title") || first.contains("rating"))) {
        val rows = parseCsv(text)
        val header = rows.first().map { it.trim().lowercase() }
        val nameI = header.indexOfFirst { it == "name" || it == "title" || it == "show" }
        if (nameI >= 0) {
            val yearI = header.indexOf("year"); val ratingI = header.indexOf("rating")
            val statusI = header.indexOf("status")
            return rows.drop(1).mapNotNull { r ->
                val name = r.getOrNull(nameI)?.trim().orEmpty()
                if (name.isBlank()) null else SerializdEntry(
                    name = name,
                    year = r.getOrNull(yearI)?.trim()?.toIntOrNull(),
                    rating = normalizeRating(r.getOrNull(ratingI)?.trim()),
                    status = r.getOrNull(statusI)?.trim()?.lowercase()
                        ?.takeIf { it in statuses } ?: "watched"
                )
            }
        }
    }
    return lines.mapNotNull { raw ->
        var line = raw.removePrefix("- ").removePrefix("• ").trim()
        if (line.lowercase() in listOf("name", "title", "show")) return@mapNotNull null
        var status = "watched"
        statuses.firstOrNull { Regex("(?i)\\b$it\\b").containsMatchIn(line) }?.let {
            status = it; line = line.replace(Regex("(?i)[,|\\-–—]?\\s*\\b$it\\b"), " ")
        }
        var rating: Double? = null
        Regex("(\\d+(?:\\.\\d+)?)\\s*/\\s*(5|10)\\b").find(line)?.let { m ->
            rating = normalizeRating(m.value); line = line.replace(m.value, " ")
        }
        var year: Int? = null
        Regex("\\((19\\d{2}|20\\d{2})\\)").find(line)?.let { m ->
            year = m.groupValues[1].toIntOrNull(); line = line.replace(m.value, " ")
        }
        // trailing ", 2017" / ", 4.5" / " - 4.5"
        val parts = line.split(Regex("[,|]")).map { it.trim() }.filter { it.isNotBlank() }
        var name = parts.firstOrNull().orEmpty()
        for (p in parts.drop(1)) {
            val y = p.toIntOrNull()
            when {
                y != null && y in 1900..2099 && year == null -> year = y
                rating == null -> rating = normalizeRating(p)
            }
        }
        if (rating == null) {
            Regex("[-–—]\\s*(\\d+(?:\\.\\d+)?)\\s*$").find(name)?.let { m ->
                normalizeRating(m.groupValues[1])?.let { rating = it; name = name.removeSuffix(m.value) }
            }
        }
        name = name.trim().trim('-', '–', '—', ',').trim()
        if (name.isBlank()) null else SerializdEntry(name, year, rating, status)
    }
}

/** "4.5" -> 4.5, "9/10" -> 4.5, "8" -> 4.0 (assumed /10), junk -> null. */
private fun normalizeRating(raw: String?): Double? {
    val s = raw?.trim().orEmpty()
    if (s.isBlank()) return null
    Regex("^(\\d+(?:\\.\\d+)?)\\s*/\\s*(5|10)$").find(s)?.let { m ->
        val v = m.groupValues[1].toDoubleOrNull() ?: return null
        val scale = m.groupValues[2].toDouble()
        return (v / scale * 5).takeIf { it in 0.5..5.0 }
    }
    val v = s.toDoubleOrNull() ?: return null
    return when {
        v in 0.5..5.0 -> v
        v in 5.0..10.0 -> v / 2
        else -> null
    }
}

// ---------------------------------------------------------------------------
// Local storage (SharedPreferences JSON, separate file from Store)
// ---------------------------------------------------------------------------

object ServicesStore {
    private fun prefs(ctx: Context) =
        ctx.getSharedPreferences("sebplayer_services", Context.MODE_PRIVATE)

    // Encrypted at rest (SecureStore); legacy plaintext migrates on read.
    private fun getStr(ctx: Context, key: String, default: String): String =
        SecureStore.getString(prefs(ctx), key, default) ?: default

    private fun putStr(ctx: Context, key: String, plain: String) {
        val e = prefs(ctx).edit(); SecureStore.putString(e, key, plain); e.apply()
    }

    // ---- Letterboxd ----
    fun letterboxd(ctx: Context): List<LetterboxdEntry> {
        val arr = runCatching { JSONArray(getStr(ctx, "letterboxd", "[]")) }
            .getOrDefault(JSONArray())
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            LetterboxdEntry(
                name = o.optString("name"),
                year = o.optInt("year", -1).takeIf { it > 0 },
                uri = o.optString("uri"), date = o.optString("date"),
                rating = o.optDouble("rating", Double.NaN).takeIf { !it.isNaN() },
                kind = o.optString("kind", "watched")
            ).takeIf { it.name.isNotBlank() }
        }
    }

    /** Merges an import into what's stored; returns total stored count. */
    fun importLetterboxd(ctx: Context, entries: List<LetterboxdEntry>): Int {
        val byKey = LinkedHashMap<String, LetterboxdEntry>()
        fun put(e: LetterboxdEntry) {
            val k = e.kind + "|" + e.uri.ifBlank { e.key }
            val old = byKey[k]
            byKey[k] = if (old == null) e else old.copy(
                rating = e.rating ?: old.rating,
                date = maxOf(old.date, e.date),
                uri = e.uri.ifBlank { old.uri }
            )
        }
        letterboxd(ctx).forEach(::put)
        entries.forEach(::put)
        val arr = JSONArray()
        byKey.values.forEach { e ->
            arr.put(JSONObject().apply {
                put("name", e.name); e.year?.let { put("year", it) }
                put("uri", e.uri); put("date", e.date)
                e.rating?.let { put("rating", it) }; put("kind", e.kind)
            })
        }
        putStr(ctx, "letterboxd", arr.toString())
        return byKey.size
    }

    fun clearLetterboxd(ctx: Context) =
        prefs(ctx).edit().remove("letterboxd").apply()

    /**
     * Best entry per film: key = normalizeServiceTitle(name)|year.
     * Diary/ratings/watched beat watchlist; a rating beats no rating.
     * Also keyed by title-only ("name|") when unambiguous, for year-less files.
     */
    fun letterboxdLookup(ctx: Context): Map<String, LetterboxdEntry> {
        fun rank(e: LetterboxdEntry) =
            (if (e.watched) 2 else 0) + (if (e.rating != null) 1 else 0)
        val out = HashMap<String, LetterboxdEntry>()
        for (e in letterboxd(ctx)) {
            val cur = out[e.key]
            if (cur == null || rank(e) > rank(cur)) out[e.key] = e
        }
        val byTitle = out.values.groupBy { normalizeServiceTitle(it.name) }
        for ((title, list) in byTitle) if (list.size == 1) out["$title|"] = list.first()
        return out
    }

    /** video.id -> Letterboxd entry, matched by normalized title + year. */
    fun matchLibrary(ctx: Context, library: List<VideoItem>): Map<Long, LetterboxdEntry> {
        val lookup = letterboxdLookup(ctx)
        if (lookup.isEmpty()) return emptyMap()
        val out = HashMap<Long, LetterboxdEntry>()
        for (v in library) {
            val title = v.show ?: v.title
            val hit = lookup[serviceTitleKey(title, v.year)]
                ?: if (v.year == null) lookup[serviceTitleKey(title, null)] else null
            if (hit != null) out[v.id] = hit
        }
        return out
    }

    // ---- Serializd ----
    fun serializd(ctx: Context): List<SerializdEntry> {
        val arr = runCatching { JSONArray(getStr(ctx, "serializd", "[]")) }
            .getOrDefault(JSONArray())
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            SerializdEntry(
                name = o.optString("name"),
                year = o.optInt("year", -1).takeIf { it > 0 },
                rating = o.optDouble("rating", Double.NaN).takeIf { !it.isNaN() },
                status = o.optString("status", "watched")
            ).takeIf { it.name.isNotBlank() }
        }
    }

    fun importSerializd(ctx: Context, entries: List<SerializdEntry>): Int {
        val byKey = LinkedHashMap<String, SerializdEntry>()
        (serializd(ctx) + entries).forEach { e ->
            byKey[serviceTitleKey(e.name, e.year)] = e
        }
        val arr = JSONArray()
        byKey.values.forEach { e ->
            arr.put(JSONObject().apply {
                put("name", e.name); e.year?.let { put("year", it) }
                e.rating?.let { put("rating", it) }; put("status", e.status)
            })
        }
        putStr(ctx, "serializd", arr.toString())
        return byKey.size
    }

    fun clearSerializd(ctx: Context) = prefs(ctx).edit().remove("serializd").apply()

    fun serializdUsername(ctx: Context): String =
        getStr(ctx, "serializd_user", "")

    fun setSerializdUsername(ctx: Context, user: String) =
        putStr(ctx, "serializd_user", user.trim())

    /** Show-name (normalized) -> entry, for badges on series cards. */
    fun serializdLookup(ctx: Context): Map<String, SerializdEntry> =
        serializd(ctx).associateBy { normalizeServiceTitle(it.name) }

}

// ---------------------------------------------------------------------------
// Compose UI
// ---------------------------------------------------------------------------

@Composable
private fun ServiceButton(text: String, enabled: Boolean = true, onClick: () -> Unit) {
    Button(
        onClick = onClick, enabled = enabled,
        colors = ButtonDefaults.buttonColors(containerColor = Amber, contentColor = Color.Black),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.heightIn(min = 48.dp)
    ) { SebLabel(text, fontSize = 14.sp) }
}

@Composable
private fun ServiceField(
    value: String, onChange: (String) -> Unit, label: String,
    singleLine: Boolean = true, minLines: Int = 1
) {
    OutlinedTextField(
        value = value, onValueChange = onChange, label = { Text(label) },
        singleLine = singleLine, minLines = minLines,
        modifier = Modifier.fillMaxWidth(),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = Amber, unfocusedBorderColor = TextMuted,
            focusedLabelColor = Amber, unfocusedLabelColor = TextMuted,
            focusedTextColor = TextMain, unfocusedTextColor = TextMain,
            cursorColor = Amber
        )
    )
}

@Composable
private fun EntryRow(title: String, subtitle: String, onClick: (() -> Unit)? = null) {
    Column(
        Modifier.fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable { onClick() } else Modifier)
            .padding(vertical = 6.dp)
    ) {
        Text(title, color = TextMain, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (subtitle.isNotBlank())
            Text(subtitle, color = TextMuted, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun ServicesScreen(
    library: List<VideoItem> = emptyList(),
    onBack: () -> Unit = {}
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }

    // Lazy + guarded: nothing heavy/native on entry (Services
    // crashed on open). Stores load off-main after first paint.
    var lbEntries by remember { mutableStateOf<List<LetterboxdEntry>>(emptyList()) }
    var szEntries by remember { mutableStateOf<List<SerializdEntry>>(emptyList()) }
    var szUser by remember { mutableStateOf("") }
    LaunchedEffect(Unit) {
        kotlinx.coroutines.delay(300)
        val loaded = withContext(Dispatchers.IO) {
            Triple(
                runCatching { ServicesStore.letterboxd(ctx) }
                    .onFailure { CrashLog.record(ctx, "services-lb", it) }
                    .getOrDefault(emptyList()),
                runCatching { ServicesStore.serializd(ctx) }
                    .onFailure { CrashLog.record(ctx, "services-sz", it) }
                    .getOrDefault(emptyList()),
                runCatching { ServicesStore.serializdUsername(ctx) }
                    .getOrDefault(""))
        }
        lbEntries = loaded.first; szEntries = loaded.second
        szUser = loaded.third
    }
    var szPaste by remember { mutableStateOf("") }
    val matched = remember(lbEntries, library) { runCatching { ServicesStore.matchLibrary(ctx, library) }.getOrDefault(emptyMap()) }

    fun fail(e: Throwable) { status = e.message ?: "Something went wrong. Try again." }

    val csvPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = true
        scope.launch {
            try {
                val (text, fileName) = withContext(Dispatchers.IO) {
                    val name = ctx.contentResolver.query(uri, null, null, null, null)?.use { c ->
                        val i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (i >= 0 && c.moveToFirst()) c.getString(i) else null
                    } ?: ""
                    // Capped: a mis-picked huge file must not OOM /
                    // hang the import behind the busy indicator.
                    val bytes = ctx.contentResolver.openInputStream(uri)
                        ?.use { SafePaths.readCapped(it, 10 * 1024 * 1024) }
                        ?: throw IOException("Could not read that file " +
                            "(missing, or larger than 10 MB).")
                    val body = String(bytes, Charsets.UTF_8)
                    body to name
                }
                val parsed = parseLetterboxdCsv(text, fileName)
                if (parsed.isEmpty()) {
                    status = "No films found — pick a Letterboxd export CSV " +
                        "(watchlist.csv, watched.csv, ratings.csv or diary.csv)."
                } else {
                    val total = ServicesStore.importLetterboxd(ctx, parsed)
                    lbEntries = ServicesStore.letterboxd(ctx)
                    status = "Imported ${parsed.size} ${parsed.first().kind} entries. " +
                        "$total stored on this device."
                }
            } catch (e: Exception) { fail(e) }
            finally { busy = false }
        }
    }

    LazyColumn(
        Modifier.fillMaxSize().background(Bg).padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        contentPadding = PaddingValues(vertical = 12.dp)
    ) {
        item {
            SebScreenHeader(title = "Services", onBack = onBack,
                subtitle = "Letterboxd · Serializd") {
                if (busy) SebLoading(size = 22.dp)
            }
            if (status.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                Text(status, color = Amber, fontSize = 14.sp)
            }
            Spacer(Modifier.height(12.dp))
            var showHelp by remember { mutableStateOf(true) }
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp))
                .background(Card).border(1.dp, GoldBorder, RoundedCornerShape(18.dp))
                .padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                        .clickable { showHelp = !showHelp }) {
                    Icon(Icons.Outlined.Info, null, tint = Amber,
                        modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("What is Services?", color = TextMain, fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f))
                    Icon(if (showHelp) Icons.Outlined.KeyboardArrowUp
                        else Icons.Outlined.KeyboardArrowDown, null, tint = TextMuted)
                }
                if (showHelp) {
                    Spacer(Modifier.height(8.dp))
                    Text("Bring your film & series lists into SeB: " +
                        "Letterboxd for movies (watchlist, watched, ratings), " +
                        "Serializd for series tracking. SeB matches them to " +
                        "files on your phone, so you see what you already have.",
                        color = TextMuted, fontSize = 13.sp, lineHeight = 19.sp)
                    Spacer(Modifier.height(8.dp))
                    Text("1. Export from Letterboxd (Settings → Import & Export) " +
                        "and pick the CSV below.\n" +
                        "2. For Serializd, add your username / paste your list.\n" +
                        "3. Matched titles light up in your library.",
                        color = TextMuted, fontSize = 13.sp, lineHeight = 19.sp)
                    Spacer(Modifier.height(6.dp))
                    Text("Your own accounts only — nothing is uploaded, " +
                        "and no pirate sources are added.",
                        color = Amber, fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold)
                }
            }
        }

        // ---- Network: DLNA + SMB + Chromecast ----
        item {
            var dlnaServers by remember { mutableStateOf<List<Dlna.Server>>(emptyList()) }
            var dlnaItems by remember { mutableStateOf<List<NetItem>>(emptyList()) }
            var dlnaServer by remember { mutableStateOf<Dlna.Server?>(null) }
            var smbHost by remember { mutableStateOf("") }
            var smbShare by remember { mutableStateOf("") }
            var smbUser by remember { mutableStateOf("") }
            var smbPass by remember { mutableStateOf("") }
            var smbPath by remember { mutableStateOf("") }
            var smbItems by remember { mutableStateOf<List<Smb.Entry>>(emptyList()) }
            SectionCard("Network & Cast") {
                Text("DLNA servers on your Wi-Fi, SMB shares (NAS / PC), " +
                    "and Chromecast. Streams play in SeB; cast from the " +
                    "player's cast button.",
                    color = TextMuted, fontSize = 14.sp)
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    ServiceButton("Find DLNA servers", enabled = !busy) {
                        if (!Offline.hasNetwork(ctx)) {
                            status = Offline.lanMsg(ctx)
                        } else {
                            busy = true; status = "Searching your Wi-Fi…"
                            scope.launch {
                                try {
                                    val found = withContext(Dispatchers.IO) {
                                        runCatching { Dlna.discover() }
                                            .getOrDefault(emptyList()) }
                                    // Keep the last known servers on a
                                    // failed/empty re-search instead of
                                    // blanking a list that may still work.
                                    if (found.isNotEmpty())
                                        dlnaServers = found
                                    status = when {
                                        found.isNotEmpty() ->
                                            "Found ${found.size} DLNA server(s)."
                                        dlnaServers.isNotEmpty() ->
                                            "No new DLNA server answered — " +
                                                "showing the ones found before."
                                        else -> "No DLNA server found. " +
                                            "Same Wi-Fi? Server on? " +
                                            "Tap Find to try again."
                                    }
                                } finally { busy = false }
                            }
                        }
                    }
                    // Cast/MediaRouter init is LAZY: only after an
                    // explicit tap, never on Services entry (native
                    // Cast init crashed entry on weak ROMs).
                    var showCast by remember { mutableStateOf(false) }
                    if (!showCast) {
                        ServiceButton("Chromecast", enabled = !busy) {
                            showCast = true
                        }
                    } else {
                        // No MediaRouteButton: its constructor throws
                        // on translucent background (#0) and crashed
                        // playback. Guarded chooser dialog on tap.
                        ServiceButton("Pick a TV", enabled = !busy) {
                            if (!Offline.hasNetwork(ctx)) {
                                status = Offline.lanMsg(ctx)
                            } else if (!CastServer.showChooser(ctx)) {
                                status = "Cast unavailable on this device"
                            }
                        }
                    }
                }
                dlnaServers.forEach { server ->
                    EntryRow(server.name, "DLNA · tap to browse") {
                        if (!Offline.hasNetwork(ctx)) {
                            status = Offline.lanMsg(ctx)
                        } else {
                            busy = true
                            scope.launch {
                                try {
                                    val items = withContext(Dispatchers.IO) {
                                        runCatching {
                                            Dlna.browse(server, "0") }
                                            .getOrNull() }
                                    if (items == null) {
                                        status = "Couldn't reach " +
                                            "${server.name}. Same Wi-Fi? " +
                                            "Server on? Tap it to try again."
                                    } else {
                                        dlnaServer = server
                                        dlnaItems = items
                                        status = "${server.name}: " +
                                            "${items.size} items"
                                    }
                                } finally { busy = false }
                            }
                        }
                    }
                }
                dlnaItems.take(40).forEach { item ->
                    EntryRow(item.title,
                        if (item.isContainer) "Folder"
                        else fmtSize(item.sizeBytes)) {
                        val server = dlnaServer ?: return@EntryRow
                        if (item.isContainer) {
                            if (!Offline.hasNetwork(ctx)) {
                                status = Offline.lanMsg(ctx)
                            } else {
                                busy = true
                                scope.launch {
                                    try {
                                        val items = withContext(
                                            Dispatchers.IO) {
                                            runCatching {
                                                Dlna.browse(server, item.id) }
                                                .getOrNull() }
                                        if (items == null) status =
                                            "Couldn't open that folder — " +
                                                "connection lost? Tap it " +
                                                "to try again."
                                        else dlnaItems = items
                                    } finally { busy = false }
                                }
                            }
                        } else if (!Offline.hasNetwork(ctx)) {
                            status = Offline.lanMsg(ctx)
                        } else playStream(ctx, item.url, item.title)
                    }
                }
                Spacer(Modifier.height(12.dp))
                Text("SMB share", color = TextMain, fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(6.dp))
                ServiceField(smbHost, { smbHost = it }, "Host / IP (e.g. 192.168.1.10)")
                Spacer(Modifier.height(6.dp))
                ServiceField(smbShare, { smbShare = it }, "Share name")
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.weight(1f)) {
                        ServiceField(smbUser, { smbUser = it }, "User (blank = guest)") }
                    Box(Modifier.weight(1f)) {
                        ServiceField(smbPass, { smbPass = it }, "Password") }
                }
                Spacer(Modifier.height(8.dp))
                ServiceButton("Browse SMB", enabled = !busy &&
                    smbHost.isNotBlank() && smbShare.isNotBlank()) {
                    if (!Offline.hasNetwork(ctx)) {
                        status = Offline.lanMsg(ctx)
                    } else {
                        busy = true
                        scope.launch {
                            try {
                                val items = withContext(Dispatchers.IO) {
                                    runCatching { Smb.list(smbHost.trim(),
                                        smbShare.trim(), smbUser.trim(),
                                        smbPass, "") }.getOrNull() }
                                if (items == null) {
                                    // Plain message; previous listing
                                    // stays on screen (cached data).
                                    status = "Couldn't reach that SMB " +
                                        "share. Same Wi-Fi? Check host, " +
                                        "share, user and password, " +
                                        "then try again."
                                } else {
                                    smbPath = ""; smbItems = items
                                    status = "SMB: ${items.size} items"
                                }
                            } finally { busy = false }
                        }
                    }
                }
                if (smbPath.isNotBlank()) TextButton(modifier = Modifier.heightIn(min = 48.dp), onClick = {
                    val parent = smbPath.substringBeforeLast('\\', "")
                    if (!Offline.hasNetwork(ctx)) {
                        status = Offline.lanMsg(ctx)
                    } else {
                        busy = true
                        scope.launch {
                            try {
                                val items = withContext(Dispatchers.IO) {
                                    runCatching { Smb.list(smbHost.trim(),
                                        smbShare.trim(), smbUser.trim(),
                                        smbPass, parent) }.getOrNull() }
                                if (items == null) status =
                                    "Couldn't go up — connection lost? " +
                                        "Tap Up to try again."
                                else { smbItems = items; smbPath = parent }
                            } finally { busy = false }
                        }
                    }
                }) { Text("⬆ Up ($smbPath)", color = Amber) }
                smbItems.take(40).forEach { entry ->
                    EntryRow(entry.name,
                        if (entry.isDirectory) "Folder"
                        else fmtSize(entry.sizeBytes)) {
                        if (entry.isDirectory) {
                            if (!Offline.hasNetwork(ctx)) {
                                status = Offline.lanMsg(ctx)
                            } else {
                                busy = true
                                scope.launch {
                                    try {
                                        val items = withContext(
                                            Dispatchers.IO) {
                                            runCatching { Smb.list(
                                                smbHost.trim(),
                                                smbShare.trim(),
                                                smbUser.trim(), smbPass,
                                                entry.path) }.getOrNull() }
                                        if (items == null) status =
                                            "Couldn't open that folder — " +
                                                "connection lost? Tap it " +
                                                "to try again."
                                        else {
                                            smbItems = items
                                            smbPath = entry.path
                                        }
                                    } finally { busy = false }
                                }
                            }
                        } else {
                            // Already fetched once? It plays offline
                            // from the phone copy, no SMB connect.
                            val cached = Smb.cachedFile(ctx, entry.path)
                            if (!Offline.hasNetwork(ctx) &&
                                cached != null) {
                                status = "Offline — playing the copy " +
                                    "saved on this phone."
                                playStream(ctx,
                                    Uri.fromFile(cached).toString(),
                                    entry.name)
                            } else if (!Offline.hasNetwork(ctx)) {
                                status = Offline.lanMsg(ctx)
                            } else {
                                busy = true
                                status = "Streaming ${entry.name}…"
                                scope.launch {
                                    try {
                                        var lastPct = -1
                                        val file = withContext(
                                            Dispatchers.IO) {
                                            runCatching {
                                                Smb.fetchToCache(ctx,
                                                    smbHost.trim(),
                                                    smbShare.trim(),
                                                    smbUser.trim(), smbPass,
                                                    entry.path) { frac ->
                                                    val pct =
                                                        (frac * 100).toInt()
                                                    if (pct != lastPct) {
                                                        lastPct = pct
                                                        status = "Streaming " +
                                                            "${entry.name}… " +
                                                            "$pct%"
                                                    }
                                                } }.getOrNull() }
                                        when {
                                            file != null -> playStream(ctx,
                                                Uri.fromFile(file)
                                                    .toString(), entry.name)
                                            cached != null -> {
                                                status = "Couldn't reach " +
                                                    "the share — playing " +
                                                    "the copy saved on " +
                                                    "this phone."
                                                playStream(ctx,
                                                    Uri.fromFile(cached)
                                                        .toString(),
                                                    entry.name)
                                            }
                                            else -> status = "Couldn't " +
                                                "stream that file. Same " +
                                                "Wi-Fi? Tap it to try again."
                                        }
                                    } finally { busy = false }
                                }
                            }
                        }
                    }
                }
            }
        }

        // ---- Smart Collections + Offline Pack ----
        item {
            val collections = remember(library) {
                runCatching { SmartCollections.all(ctx, library) }.getOrDefault(emptyList()) }
            SectionCard("Smart Collections") {
                if (collections.isEmpty()) Text(
                    "Collections appear automatically: Continue watching, " +
                    "Favorites, Watchlist, Recently added, Unwatched, " +
                    "Short clips, Long films.",
                    color = TextMuted, fontSize = 14.sp)
                collections.forEach { (name, items) ->
                    EntryRow(name, "${items.size} items · tap to play first") {
                        playVideos(ctx, items, 0)
                    }
                }
                Spacer(Modifier.height(10.dp))
                ServiceButton("Download Offline Pack", enabled = !busy) {
                    busy = true
                    scope.launch {
                        try {
                            status = runCatching {
                                OfflinePack.run(ctx, library) { status = it }
                            }.getOrElse {
                                "Offline pack stopped — saved items " +
                                    "are kept; run it again to continue." }
                        } finally { busy = false }
                    }
                }
                Text("Posters + subtitles for your films and lyrics for " +
                    "your songs, saved on this phone for offline use.",
                    color = TextMuted, fontSize = 13.sp)
            }
        }

        // ---- Letterboxd ----
        item {
            SectionCard("Letterboxd") {
                val watched = lbEntries.count { it.watched }
                val watchlist = lbEntries.count { !it.watched }
                val rated = lbEntries.count { it.rating != null }
                Text(
                    if (lbEntries.isEmpty())
                        "Import your Letterboxd export CSVs (Settings → Import & Export on letterboxd.com). " +
                            "Watched, watchlist, ratings and diary files all work, one at a time."
                    else "$watched watched · $watchlist watchlist · $rated rated" +
                        if (library.isNotEmpty()) " · ${matched.size} matched in your library" else "",
                    color = TextMuted, fontSize = 14.sp
                )
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ServiceButton("Import CSV", enabled = !busy) {
                        csvPicker.launch(arrayOf("*/*"))
                    }
                    if (lbEntries.isNotEmpty()) TextButton(modifier = Modifier.heightIn(min = 48.dp), onClick = {
                        ServicesStore.clearLetterboxd(ctx)
                        lbEntries = emptyList(); status = "Letterboxd import cleared."
                    }) { Text("Clear", color = TextMuted) }
                }
            }
        }
        if (lbEntries.isNotEmpty()) {
            items(lbEntries.sortedByDescending { it.date }.take(30)) { e ->
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                        .background(Card).padding(horizontal = 14.dp, vertical = 4.dp)
                ) {
                    EntryRow(
                        title = e.name + (e.year?.let { " ($it)" } ?: ""),
                        subtitle = listOf(
                            e.kind.replaceFirstChar { it.uppercase() },
                            stars(e.rating), e.date,
                            if (matched.values.any { it.key == e.key }) "In your library" else ""
                        ).filter { it.isNotBlank() }.joinToString(" · "),
                        onClick = {
                            if (!Offline.isOnline(ctx))
                                status = Offline.msg(ctx)
                            else if (!openLetterboxd(ctx, e))
                                status = "No Letterboxd link stored for ${e.name}."
                        }
                    )
                }
            }
        }

        // ---- Serializd ----
        item {
            SectionCard("Serializd") {
                Text("No public API, so paste your shows — one per line, " +
                    "rating optional (\"Dark - 4.5\", \"Severance, 2022, 9/10, watched\").",
                    color = TextMuted, fontSize = 14.sp)
                Spacer(Modifier.height(10.dp))
                ServiceField(szUser, { szUser = it }, "Serializd username")
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ServiceButton("Open my Serializd") {
                        if (szUser.isBlank()) {
                            status = "Enter your Serializd username first."
                        } else {
                            ServicesStore.setSerializdUsername(ctx, szUser)
                            if (!Offline.isOnline(ctx))
                                status = Offline.msg(ctx)
                            else if (!openSerializd(ctx, szUser))
                                status = "Could not open Serializd."
                        }
                    }
                    TextButton(modifier = Modifier.heightIn(min = 48.dp), onClick = {
                        if (!Offline.isOnline(ctx))
                            status = Offline.msg(ctx)
                        else if (!openUrl(ctx, "https://www.serializd.com/"))
                            status = "Could not open Serializd."
                    }) { Text("serializd.com", color = Amber) }
                }
                Spacer(Modifier.height(12.dp))
                ServiceField(szPaste, { szPaste = it }, "Paste shows, one per line",
                    singleLine = false, minLines = 4)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ServiceButton("Import list", enabled = szPaste.isNotBlank()) {
                        val parsed = parseSerializdText(szPaste)
                        if (parsed.isEmpty()) status = "Nothing readable in that list."
                        else {
                            val total = ServicesStore.importSerializd(ctx, parsed)
                            szEntries = ServicesStore.serializd(ctx)
                            szPaste = ""
                            status = "Imported ${parsed.size} shows. $total stored on this device."
                        }
                    }
                    if (szEntries.isNotEmpty()) TextButton(modifier = Modifier.heightIn(min = 48.dp), onClick = {
                        ServicesStore.clearSerializd(ctx)
                        szEntries = emptyList(); status = "Serializd list cleared."
                    }) { Text("Clear", color = TextMuted) }
                }
                if (szEntries.isNotEmpty()) {
                    Spacer(Modifier.height(6.dp))
                    Text("${szEntries.size} shows stored", color = TextMuted, fontSize = 13.sp)
                }
            }
        }
        if (szEntries.isNotEmpty()) {
            items(szEntries.take(30)) { e ->
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                        .background(Card).padding(horizontal = 14.dp, vertical = 4.dp)
                ) {
                    EntryRow(
                        title = e.name + (e.year?.let { " ($it)" } ?: ""),
                        subtitle = listOf(
                            e.status.replaceFirstChar { it.uppercase() }, stars(e.rating)
                        ).filter { it.isNotBlank() }.joinToString(" · "),
                        onClick = {
                            if (!Offline.isOnline(ctx))
                                status = Offline.msg(ctx)
                            else if (!openSerializd(ctx, szUser))
                                status = "Could not open Serializd."
                        }
                    )
                }
            }
        }

        item { Spacer(Modifier.height(24.dp)) }
    }
}
