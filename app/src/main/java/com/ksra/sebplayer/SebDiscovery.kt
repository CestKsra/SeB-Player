package com.ksra.sebplayer

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.LocalDate

/**
 * Discovery: a Letterboxd-style catalogue library, browse-only.
 *
 * Cinemeta publishes three real catalogues for each type:
 *   top        -> Popular (its returned order is the ranking)
 *   year       -> New (we sort its real release dates ourselves)
 *   imdbRating -> Featured (we sort by the real IMDb rating)
 * Each is paged with skip=0/50/100, so a shelf is a library, not the
 * first screenful. No download, torrent, source index or Play action
 * is created here: a poster opens the existing catalogue info sheet.
 */
data class SebCatalogueItem(
    val imdbId: String,
    val type: String,
    val title: String,
    val year: Int?,
    val rating: String?,
    val released: String?,
    val blurb: String?,
    val runtimeMin: Int?,
    val genres: List<String>,
    val cast: List<String>,
    val director: List<String>,
    val posterUrl: String? = null,
    val backgroundUrl: String? = null,
    val votes: Long? = null,
    val rank: Int? = null,
    val inLibrary: Boolean = false,
) {
    val hasRating: Boolean get() = !rating.isNullOrBlank()
    val ratingValue: Double get() = rating?.toDoubleOrNull() ?: 0.0
}

data class SebDiscoveryShelf(
    val id: String,
    val titleEn: String,
    val titleAr: String,
    val subtitleEn: String,
    val subtitleAr: String,
    val items: List<SebCatalogueItem>,
) {
    val title: String get() = Settings.tr(titleEn, titleAr)
    val subtitle: String get() = Settings.tr(subtitleEn, subtitleAr)
}

object SebDiscovery {
    const val POPULAR = "popular"
    const val LATEST = "latest"
    const val HIGHEST = "highest"
    const val COMING = "coming"

    private const val TTL_MS = 6L * 3600 * 1000
    private const val STALE_MAX_MS = 30L * 24 * 3600 * 1000
    private val PAGE_SKIPS = listOf(0, 50, 100)

    @Volatile private var mem: MutableMap<String, List<SebDiscoveryShelf>> =
        mutableMapOf()

    fun clearMemory() { mem = mutableMapOf() }

    private fun file(ctx: Context, type: String): File =
        File(ctx.filesDir, "seb_discovery_shelves_$type.json")

    /** Blocking (disk, then network). IO dispatcher only. */
    fun shelves(ctx: Context,
                type: String = SebCinemeta.MOVIE): List<SebDiscoveryShelf> {
        mem[type]?.let { if (it.isNotEmpty()) return it }
        val f = file(ctx, type)
        val now = System.currentTimeMillis()
        readCache(f)?.let { (list, at) ->
            if (list.isNotEmpty() && now - at < TTL_MS) {
                mem[type] = list
                return list
            }
        }
        val fetched = fetch(type)
        if (fetched.isEmpty()) {
            readCache(f)?.let { (list, at) ->
                if (list.isNotEmpty() && now - at < STALE_MAX_MS) {
                    mem[type] = list
                    return list
                }
            }
            return emptyList()
        }
        writeCache(f, fetched, now)
        mem[type] = fetched
        return fetched
    }

    /**
     * The trending pool for the Featured hero: the Popular shelf's
     * own ranking, top titles only, one entry per title. Pure, so
     * the hero rule is unit-testable without the network.
     */
    internal fun trendingPool(
        shelves: List<SebDiscoveryShelf>,
        type: String,
        limit: Int = 20,
    ): List<SebCatalogueItem> =
        shelves.firstOrNull { it.id == POPULAR }?.items
            ?.filter { it.type == type }
            ?.distinctBy { it.imdbId }
            ?.take(limit)
            ?: emptyList()

    /** Backwards-compatible flat list for callers that only count. */
    fun items(ctx: Context, limit: Int = 20,
              type: String = SebCinemeta.MOVIE): List<SebCatalogueItem> =
        shelves(ctx, type).flatMap { it.items }
            .distinctBy { it.imdbId }.take(limit)

    private fun fetch(type: String): List<SebDiscoveryShelf> {
        val popular = fetchCatalogue(type, "top")
        val newest = fetchCatalogue(type, "year")
        val featured = fetchCatalogue(type, "imdbRating")
        return buildShelves(type, popular, newest, featured)
    }

    private fun fetchCatalogue(type: String,
                               catalogId: String): List<SebCatalogueItem> {
        val out = LinkedHashMap<String, SebCatalogueItem>()
        for (skip in PAGE_SKIPS) {
            val body = SebCinemeta.catalogueJson(type, catalogId, skip)
                ?: break
            val page = parseCatalogue(body, type, skip)
            if (page.isEmpty()) break
            page.forEach { out.putIfAbsent(it.imdbId, it) }
            if (page.size < 50) break
        }
        return out.values.toList()
    }

    internal fun buildShelves(
        type: String,
        popular: List<SebCatalogueItem>,
        newest: List<SebCatalogueItem>,
        featured: List<SebCatalogueItem>,
        today: String = LocalDate.now().toString(),
    ): List<SebDiscoveryShelf> {
        val isSeries = type == SebCinemeta.SERIES
        val latest = sortLatest(newest, today)
        val coming = newest
            .filter { (it.released ?: "") > today }
            .distinctBy { it.imdbId }
            .sortedWith(compareBy<SebCatalogueItem> { it.released ?: "9999" }
                .thenByDescending { it.ratingValue })
        val highest = sortHighest(featured, today)
        val rankedPopular = popular.distinctBy { it.imdbId }
            .mapIndexed { index, item -> item.copy(rank = index + 1) }
        val rankedHighest = highest
            .mapIndexed { index, item -> item.copy(rank = index + 1) }
        return listOf(
            SebDiscoveryShelf(
                LATEST,
                if (isSeries) "Latest series" else "Latest releases",
                if (isSeries) "أحدث المسلسلات" else "أحدث الأفلام",
                "Newest first, by real release date",
                "الأحدث أولًا حسب تاريخ الإصدار الحقيقي",
                latest,
            ),
            SebDiscoveryShelf(
                POPULAR,
                if (isSeries) "Popular series" else "Popular films",
                if (isSeries) "المسلسلات الشائعة" else "الأفلام الشائعة",
                "What everyone is watching now",
                "اللي الناس بتتابعه دلوقتي",
                rankedPopular,
            ),
            SebDiscoveryShelf(
                HIGHEST,
                "Highest rated",
                "الأعلى تقييمًا",
                "Ranked by IMDb rating",
                "مرتبة حسب تقييم IMDb",
                rankedHighest,
            ),
            SebDiscoveryShelf(
                COMING,
                "Coming soon",
                "قريبًا",
                "Announced and on the way",
                "أعمال جاية في الطريق",
                coming,
            ),
        ).filter { it.items.isNotEmpty() }
    }

    internal fun sortLatest(items: List<SebCatalogueItem>,
                            today: String): List<SebCatalogueItem> =
        items.filter { (it.released ?: "") <= today }
            .distinctBy { it.imdbId }
            .sortedWith(
                compareByDescending<SebCatalogueItem> { it.released ?: "" }
                    .thenByDescending { it.year ?: 0 }
                    .thenByDescending { it.ratingValue })

    internal fun sortHighest(items: List<SebCatalogueItem>,
                             today: String): List<SebCatalogueItem> =
        items.filter {
            it.hasRating && (it.released.isNullOrBlank() ||
                it.released <= today)
        }.distinctBy { it.imdbId }
            .sortedWith(
                compareByDescending<SebCatalogueItem> { it.ratingValue }
                    .thenByDescending { it.votes ?: 0L }
                    .thenByDescending { it.year ?: 0 })

    internal fun parseCatalogue(body: String, type: String,
                                rankOffset: Int = 0): List<SebCatalogueItem> {
        val metas = runCatching {
            JSONObject(body).optJSONArray("metas")
        }.getOrNull() ?: return emptyList()
        return (0 until metas.length()).mapNotNull { i ->
            val m = metas.optJSONObject(i) ?: return@mapNotNull null
            val id = m.optString("imdb_id").ifBlank { m.optString("id") }
            if (!id.startsWith("tt")) return@mapNotNull null
            fun strings(name: String): List<String> =
                m.optJSONArray(name)?.let { arr ->
                    (0 until arr.length()).mapNotNull {
                        arr.optString(it).takeIf { s -> s.isNotBlank() }
                    }
                } ?: emptyList()
            SebCatalogueItem(
                imdbId = id,
                type = m.optString("type", type).ifBlank { type },
                title = m.optString("name"),
                year = m.optString("releaseInfo").take(4).toIntOrNull()
                    ?: m.optString("year").take(4).toIntOrNull(),
                rating = m.optString("imdbRating")
                    .takeIf { it.isNotBlank() },
                released = m.optString("released")
                    .takeIf { it.isNotBlank() },
                blurb = m.optString("description")
                    .takeIf { it.isNotBlank() },
                runtimeMin = SebCinemeta.parseMinutes(
                    m.optString("runtime")),
                genres = strings("genres"),
                cast = strings("cast"),
                director = strings("director"),
                posterUrl = m.optString("poster")
                    .takeIf { it.startsWith("http") },
                backgroundUrl = m.optString("background")
                    .takeIf { it.startsWith("http") },
                votes = listOf("imdbVotes", "votes", "popularity")
                    .firstNotNullOfOrNull { key ->
                        m.optString(key).replace(",", "")
                            .toLongOrNull()
                    },
                rank = rankOffset + i + 1,
            )
        }
    }

    private fun itemJson(it: SebCatalogueItem): JSONObject =
        JSONObject().apply {
            put("imdbId", it.imdbId); put("type", it.type)
            put("title", it.title); put("year", it.year ?: 0)
            put("rating", it.rating ?: "")
            put("released", it.released ?: "")
            put("blurb", it.blurb ?: "")
            put("runtimeMin", it.runtimeMin ?: 0)
            put("genres", JSONArray(it.genres))
            put("cast", JSONArray(it.cast))
            put("director", JSONArray(it.director))
            put("posterUrl", it.posterUrl ?: "")
            put("backgroundUrl", it.backgroundUrl ?: "")
            put("votes", it.votes ?: 0L)
            put("rank", it.rank ?: 0)
        }

    private fun itemFromJson(m: JSONObject): SebCatalogueItem? {
        val id = m.optString("imdbId")
        if (!id.startsWith("tt")) return null
        fun strings(name: String): List<String> =
            m.optJSONArray(name)?.let { arr ->
                (0 until arr.length()).mapNotNull {
                    arr.optString(it).takeIf { s -> s.isNotBlank() }
                }
            } ?: emptyList()
        return SebCatalogueItem(
            imdbId = id,
            type = m.optString("type", SebCinemeta.MOVIE),
            title = m.optString("title"),
            year = m.optInt("year", 0).takeIf { it > 0 },
            rating = m.optString("rating").takeIf { it.isNotBlank() },
            released = m.optString("released")
                .takeIf { it.isNotBlank() },
            blurb = m.optString("blurb").takeIf { it.isNotBlank() },
            runtimeMin = m.optInt("runtimeMin", 0).takeIf { it > 0 },
            genres = strings("genres"),
            cast = strings("cast"),
            director = strings("director"),
            posterUrl = m.optString("posterUrl")
                .takeIf { it.startsWith("http") },
            backgroundUrl = m.optString("backgroundUrl")
                .takeIf { it.startsWith("http") },
            votes = m.optLong("votes", 0L).takeIf { it > 0L },
            rank = m.optInt("rank", 0).takeIf { it > 0 },
        )
    }

    private fun readCache(f: File): Pair<List<SebDiscoveryShelf>, Long>? {
        if (!f.exists() || f.length() == 0L) return null
        return runCatching {
            val o = JSONObject(f.readText())
            val at = o.optLong("fetchedAt", 0L)
            val arr = o.optJSONArray("shelves") ?: return null
            val list = (0 until arr.length()).mapNotNull { i ->
                val s = arr.optJSONObject(i) ?: return@mapNotNull null
                val itemsArr = s.optJSONArray("items")
                    ?: return@mapNotNull null
                val items = (0 until itemsArr.length()).mapNotNull {
                    itemsArr.optJSONObject(it)?.let(::itemFromJson)
                }
                if (items.isEmpty()) null else SebDiscoveryShelf(
                    id = s.optString("id"),
                    titleEn = s.optString("titleEn"),
                    titleAr = s.optString("titleAr"),
                    subtitleEn = s.optString("subtitleEn"),
                    subtitleAr = s.optString("subtitleAr"),
                    items = items,
                )
            }
            list to at
        }.getOrNull()
    }

    private fun writeCache(f: File, list: List<SebDiscoveryShelf>,
                           at: Long) {
        runCatching {
            val o = JSONObject().apply {
                put("fetchedAt", at)
                put("shelves", JSONArray().apply {
                    list.forEach { shelf ->
                        put(JSONObject().apply {
                            put("id", shelf.id)
                            put("titleEn", shelf.titleEn)
                            put("titleAr", shelf.titleAr)
                            put("subtitleEn", shelf.subtitleEn)
                            put("subtitleAr", shelf.subtitleAr)
                            put("items", JSONArray().apply {
                                shelf.items.forEach { put(itemJson(it)) }
                            })
                        })
                    }
                })
            }
            val tmp = File(f.absolutePath + ".tmp")
            tmp.writeText(o.toString())
            if (f.exists()) f.delete()
            tmp.renameTo(f)
        }
    }
}

/** Direct Cinemeta backdrop art for the trending Featured hero. */
@Composable
internal fun sebCatalogueBackdropArt(item: SebCatalogueItem): ImageBitmap? {
    val ctx = LocalContext.current
    var bmp by remember(item.imdbId, item.backgroundUrl) {
        mutableStateOf(
            runCatching {
                Poster.cachedBackdrop(ctx, item.type, item.title, item.year)
                    ?.asImageBitmap()
            }.getOrNull())
    }
    LaunchedEffect(item.imdbId, item.backgroundUrl) {
        if (bmp != null) return@LaunchedEffect
        val loaded = withContext(Dispatchers.IO) {
            runCatching {
                Poster.fetchCatalogueBackdrop(
                    ctx.applicationContext, item.type, item.title,
                    item.year, item.imdbId, item.backgroundUrl)
            }.getOrNull()
        }
        if (loaded != null) bmp = loaded.asImageBitmap()
    }
    return bmp
}

/** Direct Cinemeta poster art; no title search that can match wrong. */
@Composable
private fun sebCatalogueArt(item: SebCatalogueItem): ImageBitmap? {
    val ctx = LocalContext.current
    var bmp by remember(item.imdbId, item.posterUrl) {
        mutableStateOf(
            runCatching {
                Poster.cached(ctx, item.type, item.title, item.year)
                    ?.asImageBitmap()
            }.getOrNull())
    }
    LaunchedEffect(item.imdbId, item.posterUrl) {
        if (bmp != null) return@LaunchedEffect
        val loaded = withContext(Dispatchers.IO) {
            runCatching {
                Poster.fetchCatalogue(
                    ctx.applicationContext, item.type, item.title,
                    item.year, item.imdbId, item.posterUrl)
            }.getOrNull()
        }
        if (loaded != null) bmp = loaded.asImageBitmap()
    }
    return bmp
}

@Composable
private fun SebDiscoveryPoster(
    item: SebCatalogueItem,
    width: Dp,
    m: SebMetrics,
    motion: SebMotion,
    showRank: Boolean,
    onOpen: (SebCatalogueItem) -> Unit,
) {
    val art = sebCatalogueArt(item)
    Column(Modifier.width(width)) {
        Box(
            Modifier.width(width).aspectRatio(2f / 3f)
                .clip(RoundedCornerShape(m.dp(8f)))
                .background(Card)
                .border(m.hairline, TextMuted.copy(alpha = 0.16f),
                    RoundedCornerShape(m.dp(8f)))
                .sebPress(motion) { onOpen(item) },
        ) {
            Art(art, Modifier.fillMaxSize(), Icons.Outlined.Movie)
            if (showRank && item.rank != null && item.rank <= 20) {
                Box(
                    Modifier.align(Alignment.TopStart)
                        .padding(m.dp(6f))
                        .clip(RoundedCornerShape(m.dp(7f)))
                        .background(Bg.copy(alpha = 0.82f))
                        .padding(horizontal = m.dp(6f),
                            vertical = m.dp(3f)),
                ) {
                    Text("#${item.rank}", color = Amber,
                        fontSize = m.micro,
                        fontWeight = FontWeight.Bold, maxLines = 1)
                }
            }
            if (item.inLibrary) {
                Box(
                    Modifier.align(Alignment.TopEnd)
                        .padding(m.dp(6f)).size(m.dp(24f))
                        .clip(CircleShape).background(Amber),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Outlined.Check, null, tint = Bg,
                        modifier = Modifier.size(m.dp(15f)))
                }
            }
            if (item.hasRating) {
                // Same pill as library posters: one rating shape
                // everywhere, amber star on a dark scrim.
                SebRatingPill(item.rating!!, m,
                    Modifier.align(Alignment.BottomStart)
                        .padding(m.dp(5f)))
            }
        }
        Spacer(Modifier.height(m.dp(6f)))
        Text(item.title, color = TextMain, fontSize = m.label,
            fontWeight = FontWeight.SemiBold, maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth().height(m.dp(34f)))
        Text(
            buildString {
                item.year?.let { append(it) }
                item.genres.firstOrNull()?.let {
                    if (isNotEmpty()) append(" · ")
                    append(it)
                }
            },
            color = TextMuted, fontSize = m.micro, maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun SebDiscoveryGrid(
    items: List<SebCatalogueItem>,
    visible: Int,
    m: SebMetrics,
    motion: SebMotion,
    showRank: Boolean,
    onOpen: (SebCatalogueItem) -> Unit,
    onMore: () -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxWidth()
        .padding(horizontal = m.m)) {
        val columns = if (maxWidth < m.dp(330f)) 3 else 4
        val gap = m.dp(10f)
        val cardW = (maxWidth - gap * (columns - 1)) / columns
        Column(Modifier.fillMaxWidth()) {
            items.take(visible).chunked(columns)
                .forEachIndexed { rowIndex, row ->
                    Row(Modifier.fillMaxWidth(),
                        horizontalArrangement =
                            Arrangement.spacedBy(gap)) {
                        row.forEachIndexed { colIndex, item ->
                            SebStagger(
                                (rowIndex * columns + colIndex) % 8,
                                motion) {
                                SebDiscoveryPoster(item, cardW, m,
                                    motion, showRank, onOpen)
                            }
                        }
                        repeat(columns - row.size) {
                            Spacer(Modifier.width(cardW))
                        }
                    }
                    Spacer(Modifier.height(m.m))
                }
            if (visible < items.size) {
                Box(
                    Modifier.fillMaxWidth().height(m.buttonH)
                        .clip(RoundedCornerShape(m.rM))
                        .border(m.hairline, GoldBorder,
                            RoundedCornerShape(m.rM))
                        .sebPress(motion, onMore),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        Settings.tr(
                            "Show more (${items.size - visible} left)",
                            "عرض المزيد (${items.size - visible} متبقي)"),
                        color = Amber, fontSize = m.label,
                        fontWeight = FontWeight.SemiBold, maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun SebDiscoveryShelfView(
    shelf: SebDiscoveryShelf,
    expanded: Boolean,
    visible: Int,
    m: SebMetrics,
    motion: SebMotion,
    onToggle: () -> Unit,
    onMore: () -> Unit,
    onOpen: (SebCatalogueItem) -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = m.m),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(shelf.title, color = TextMain,
                    fontFamily = FontFamily.Serif,
                    fontSize = m.cardTitle,
                    fontWeight = FontWeight.SemiBold, maxLines = 1,
                    overflow = TextOverflow.Ellipsis)
                Text(shelf.subtitle, color = TextMuted,
                    fontSize = m.caption, maxLines = 1,
                    overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.width(m.s))
            Box(
                Modifier.clip(RoundedCornerShape(m.dp(999f)))
                    .border(m.hairline, GoldBorder,
                        RoundedCornerShape(m.dp(999f)))
                    .sebPress(motion, onToggle)
                    .padding(horizontal = m.dp(12f),
                        vertical = m.dp(7f)),
            ) {
                Text(
                    if (expanded) Settings.tr("Show less", "عرض أقل")
                    else Settings.tr(
                        "See all ${shelf.items.size}",
                        "الكل ${shelf.items.size}"),
                    color = Amber, fontSize = m.caption,
                    fontWeight = FontWeight.SemiBold, maxLines = 1)
            }
        }
        Spacer(Modifier.height(m.s))
        if (expanded) {
            SebDiscoveryGrid(
                items = shelf.items, visible = visible, m = m,
                motion = motion,
                showRank = shelf.id == SebDiscovery.POPULAR ||
                    shelf.id == SebDiscovery.HIGHEST,
                onOpen = onOpen, onMore = onMore)
        } else {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val gap = m.dp(10f)
                val cardW = ((maxWidth - m.m * 2 - gap * 3) / 3.35f)
                    .coerceAtLeast(m.dp(76f))
                LazyRow(
                    contentPadding = PaddingValues(horizontal = m.m),
                    horizontalArrangement = Arrangement.spacedBy(gap),
                ) {
                    itemsIndexed(shelf.items.take(24),
                        key = { _, item -> shelf.id + item.imdbId }) {
                        index, item ->
                        SebStagger(index % 8, motion) {
                            SebDiscoveryPoster(
                                item, cardW, m, motion,
                                showRank =
                                    shelf.id == SebDiscovery.POPULAR ||
                                        shelf.id == SebDiscovery.HIGHEST,
                                onOpen = onOpen)
                        }
                    }
                }
            }
        }
    }
}

/**
 * The full Discovery library: genre filter, then Latest / Popular /
 * Highest rated / Coming soon poster shelves. Every shelf expands
 * into the complete fetched grid; posters only open the info sheet.
 */
@Composable
fun SebDiscoverySection(
    shelves: List<SebDiscoveryShelf>,
    m: SebMetrics,
    motion: SebMotion,
    onOpen: (SebCatalogueItem) -> Unit,
) {
    if (shelves.isEmpty()) return
    val all = remember(shelves) {
        shelves.flatMap { it.items }.distinctBy { it.imdbId }
    }
    val genres = remember(all) {
        all.flatMap { it.genres }.groupingBy { it }.eachCount()
            .entries.sortedWith(
                compareByDescending<Map.Entry<String, Int>> { it.value }
                    .thenBy { it.key })
            .take(14).map { it.key }
    }
    var genre by remember(shelves) { mutableStateOf<String?>(null) }
    var expandedId by remember(shelves) {
        mutableStateOf<String?>(null)
    }
    var visible by remember(shelves) { mutableIntStateOf(24) }
    var genreVisible by remember(shelves) { mutableIntStateOf(24) }

    Column(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(horizontal = m.m)) {
            Text(
                Settings.tr("Browse the catalogue",
                    "تصفح المكتبة"),
                color = TextMain, fontFamily = FontFamily.Serif,
                fontSize = m.title, fontWeight = FontWeight.SemiBold,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(m.xs))
            Text(
                Settings.tr(
                    "${all.size} titles · latest, popular and highest rated",
                    "${all.size} عنوان · الأحدث والشائع والأعلى تقييمًا"),
                color = TextMuted, fontSize = m.caption, maxLines = 2)
        }
        Spacer(Modifier.height(m.m))
        LazyRow(
            contentPadding = PaddingValues(horizontal = m.m),
            horizontalArrangement = Arrangement.spacedBy(m.s),
        ) {
            item(key = "genre-all") {
                SebDiscoveryChip(
                    Settings.tr("All", "الكل"), genre == null, m, motion) {
                    genre = null; genreVisible = 24
                }
            }
            items(genres, key = { it }) { name ->
                SebDiscoveryChip(name, genre == name, m, motion) {
                    genre = if (genre == name) null else name
                    genreVisible = 24
                }
            }
        }
        Spacer(Modifier.height(m.l))
        val selectedGenre = genre
        if (selectedGenre != null) {
            val filtered = all.filter { selectedGenre in it.genres }
                .sortedWith(
                    compareByDescending<SebCatalogueItem> {
                        it.ratingValue }
                        .thenByDescending { it.released ?: "" })
            Column(Modifier.fillMaxWidth()
                .padding(horizontal = m.m)) {
                Text(selectedGenre, color = TextMain,
                    fontFamily = FontFamily.Serif,
                    fontSize = m.cardTitle,
                    fontWeight = FontWeight.SemiBold, maxLines = 1,
                    overflow = TextOverflow.Ellipsis)
                Text(
                    Settings.tr("${filtered.size} titles",
                        "${filtered.size} عنوان"),
                    color = TextMuted, fontSize = m.caption,
                    maxLines = 1)
            }
            Spacer(Modifier.height(m.s))
            SebDiscoveryGrid(
                items = filtered, visible = genreVisible, m = m,
                motion = motion, showRank = false, onOpen = onOpen,
                onMore = { genreVisible += 24 })
        } else {
            shelves.forEachIndexed { index, shelf ->
                SebStagger(index, motion) {
                    SebDiscoveryShelfView(
                        shelf = shelf,
                        expanded = expandedId == shelf.id,
                        visible = visible, m = m, motion = motion,
                        onToggle = {
                            expandedId =
                                if (expandedId == shelf.id) null
                                else shelf.id
                            visible = 24
                        },
                        onMore = { visible += 24 },
                        onOpen = onOpen)
                }
                Spacer(Modifier.height(m.l))
            }
        }
    }
}

@Composable
private fun SebDiscoveryChip(
    label: String,
    selected: Boolean,
    m: SebMetrics,
    motion: SebMotion,
    onClick: () -> Unit,
) {
    Box(
        Modifier.height(m.chipH)
            .clip(RoundedCornerShape(m.dp(999f)))
            .background(if (selected) Amber else Card)
            .border(m.hairline,
                if (selected) Amber else GoldBorder,
                RoundedCornerShape(m.dp(999f)))
            .sebPress(motion, onClick)
            .padding(horizontal = m.dp(14f)),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = if (selected) Bg else TextMain,
            fontSize = m.label, fontWeight = FontWeight.SemiBold,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
