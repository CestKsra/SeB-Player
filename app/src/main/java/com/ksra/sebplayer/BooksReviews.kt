package com.ksra.sebplayer

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.Book
import androidx.compose.material.icons.outlined.ChevronLeft
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** One honest, user-written review. No rating or summary is ever
 *  invented for a book: both start empty until Shehab writes them. */
data class BookReview(val rating: Int = 0, val summary: String = "")

object BookReviewsStore {
    fun review(ctx: Context, id: String): BookReview {
        val p = BooksStore.prefs(ctx)
        return BookReview(
            rating = p.getInt("review_rating:$id", 0).coerceIn(0, 5),
            summary = p.getString("review_summary:$id", "") ?: "",
        )
    }

    fun save(ctx: Context, id: String, review: BookReview) {
        BooksStore.prefs(ctx).edit()
            .putInt("review_rating:$id", review.rating.coerceIn(0, 5))
            .putString("review_summary:$id", review.summary.trim())
            .apply()
    }

    fun clear(ctx: Context, id: String) {
        BooksStore.prefs(ctx).edit()
            .remove("review_rating:$id")
            .remove("review_summary:$id")
            .apply()
    }
}

private data class ReviewRow(
    val book: BookItem,
    val review: BookReview,
    val progress: Int,
    val lastAt: Long,
    val highlights: Int,
)

/**
 * Reviews replaces the duplicated Books Library. Books Home owns
 * Continue/My books/Shelf folders; this page owns only summaries,
 * star ratings and reading notes for those same downloaded items.
 * There is deliberately no Discovery tab or catalogue here.
 */
@Composable
fun BooksReviewsScreen(
    books: List<BookItem>,
    onHome: () -> Unit,
    onMenu: () -> Unit,
    onOpenBook: (BookItem) -> Unit,
    onModeSelect: (SebBooksMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    val ctx = LocalContext.current
    var refresh by remember { mutableIntStateOf(0) }
    val rows by produceState(emptyList<ReviewRow>(), books, refresh) {
        value = withContext(Dispatchers.Default) {
            val readable = books.filter { !it.missing }
            val groups = groupBookCopies(readable,
                BooksStore.preferredCopies(ctx)) {
                BooksStore.progress(ctx, it.id) }
            groups.map { group ->
                val book = group.primary
                ReviewRow(
                    book = book,
                    review = BookReviewsStore.review(ctx, book.id),
                    progress = group.copies.maxOf {
                        BooksStore.progress(ctx, it.id) },
                    lastAt = group.copies.maxOf {
                        BooksStore.lastAt(ctx, it.id) },
                    highlights = group.copies.sumOf {
                        BooksStore.highlights(ctx, it.id).size },
                )
            }.sortedWith(
                compareByDescending<ReviewRow> { it.review.rating }
                    .thenByDescending { it.review.summary.isNotBlank() }
                    .thenByDescending { it.progress }
                    .thenByDescending { it.lastAt }
                    .thenBy { it.book.cleanDisplayTitle.lowercase() })
        }
    }

    var query by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf("All") }
    var editing by remember { mutableStateOf<ReviewRow?>(null) }
    BackHandler(enabled = editing != null) { editing = null }

    val reviewed = rows.count {
        it.review.rating > 0 || it.review.summary.isNotBlank() }
    val rated = rows.filter { it.review.rating > 0 }
    val average = if (rated.isEmpty()) 0f
        else rated.sumOf { it.review.rating }.toFloat() / rated.size
    val finished = rows.count { it.progress >= 100 }
    val shown = rows.filter { row ->
        val matchesQuery = query.isBlank() ||
            row.book.cleanDisplayTitle.contains(query, true) ||
            row.book.author.contains(query, true) ||
            row.review.summary.contains(query, true) ||
            bookCategoryFolder(row.book).contains(query, true)
        val matchesFilter = when (filter) {
            "Rated" -> row.review.rating > 0
            "Summaries" -> row.review.summary.isNotBlank()
            "To review" -> row.review.rating == 0 &&
                row.review.summary.isBlank()
            "Finished" -> row.progress >= 100
            else -> true
        }
        matchesQuery && matchesFilter
    }
    val featured = rows.firstOrNull {
        it.review.rating > 0 || it.review.summary.isNotBlank() }
        ?: rows.maxByOrNull { it.progress }

    Box(modifier.fillMaxSize().background(Bg)) {
        Column(Modifier.fillMaxSize()) {
            SebModeHeader(
                title = Settings.tr("Reviews", "المراجعات"),
                subtitle = Settings.tr(
                    "Summaries and ratings, your way",
                    "ملخصات وتقييمات على مزاجك"),
                onHome = onHome,
                onMenu = onMenu,
            )
            LazyColumn(
                Modifier.weight(1f).fillMaxWidth()
                    .padding(horizontal = SebSpec.Margin),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        ReviewStat("$reviewed",
                            Settings.tr("Reviewed", "اتقيّم"),
                            Modifier.weight(1f))
                        ReviewStat(
                            if (average == 0f) "—"
                            else String.format(java.util.Locale.US,
                                "%.1f", average),
                            Settings.tr("Avg rating", "متوسط التقييم"),
                            Modifier.weight(1f))
                        ReviewStat("$finished",
                            Settings.tr("Finished", "خلصتهم"),
                            Modifier.weight(1f))
                    }
                }
                if (featured != null) item {
                    FeaturedReview(featured) { editing = featured }
                }
                item {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        leadingIcon = {
                            Icon(Icons.Outlined.Search, null,
                                tint = TextMuted)
                        },
                        placeholder = {
                            Text(Settings.tr(
                                "Search title, author or summary…",
                                "دوّر بالعنوان أو الكاتب أو الملخص…"),
                                color = TextMuted)
                        },
                        shape = RoundedCornerShape(18.dp),
                    )
                }
                item {
                    Row(
                        Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        listOf("All", "Rated", "Summaries",
                            "To review", "Finished").forEach { name ->
                            val on = filter == name
                            Box(
                                Modifier.clip(RoundedCornerShape(50))
                                    .background(if (on) Amber
                                        else SebSpec.SurfaceHi)
                                    .border(1.dp,
                                        if (on) Amber
                                        else SebSpec.Hairline,
                                        RoundedCornerShape(50))
                                    .sebModePress { filter = name }
                                    .padding(horizontal = 14.dp,
                                        vertical = 9.dp),
                            ) {
                                Text(reviewFilterLabel(name),
                                    color = if (on) SebSpec.OnAccent
                                        else TextMain,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1)
                            }
                        }
                    }
                }
                if (shown.isEmpty()) item {
                    Column(
                        Modifier.fillMaxWidth()
                            .clip(RoundedCornerShape(22.dp))
                            .background(SebSpec.SurfaceHi)
                            .padding(20.dp),
                    ) {
                        Text(Settings.tr(
                            if (rows.isEmpty())
                                "No downloaded books yet"
                            else "Nothing matches here",
                            if (rows.isEmpty())
                                "لسه مفيش كتب متحملة"
                            else "مفيش حاجة مطابقة هنا"),
                            color = TextMain, fontSize = 17.sp,
                            fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(5.dp))
                        Text(Settings.tr(
                            if (rows.isEmpty())
                                "Books you download will appear here for a summary and rating."
                            else "Try another search or filter.",
                            if (rows.isEmpty())
                                "الكتب اللي تحملها هتظهر هنا للملخص والتقييم."
                            else "جرّب بحث أو فلتر تاني."),
                            color = TextMuted, fontSize = 13.5.sp)
                    }
                }
                items(shown, key = { it.book.id }) { row ->
                    ReviewCard(row) { editing = row }
                }
                item { Spacer(Modifier.height(18.dp)) }
            }
            SebModeBar(
                items = listOf(
                    SebBarItem(Settings.tr("Books", "الكتب"),
                        Icons.Outlined.Book),
                    SebBarItem(Settings.tr("Reviews", "المراجعات"),
                        Icons.Outlined.Star),
                ),
                selectedIndex = 1,
                onSelect = { i ->
                    onModeSelect(if (i == 0) SebBooksMode.BOOKS
                        else SebBooksMode.REVIEWS)
                },
            )
        }

        editing?.let { row ->
            ReviewEditor(
                row = row,
                onClose = { editing = null },
                onSave = { review ->
                    BookReviewsStore.save(ctx, row.book.id, review)
                    refresh++
                    editing = null
                },
                onClear = {
                    BookReviewsStore.clear(ctx, row.book.id)
                    refresh++
                    editing = null
                },
                onOpenBook = {
                    editing = null
                    onOpenBook(row.book)
                },
            )
        }
    }
}

private fun reviewFilterLabel(name: String): String =
    Settings.tr(name, when (name) {
        "All" -> "الكل"
        "Rated" -> "متقيّم"
        "Summaries" -> "فيه ملخص"
        "To review" -> "لسه"
        "Finished" -> "خلصته"
        else -> name
    })

@Composable
private fun ReviewStat(value: String, label: String,
                       modifier: Modifier = Modifier) {
    Column(
        modifier.clip(RoundedCornerShape(18.dp))
            .background(SebSpec.SurfaceHi)
            .border(1.dp, SebSpec.Hairline, RoundedCornerShape(18.dp))
            .padding(vertical = 13.dp, horizontal = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(value, color = Amber, fontSize = 21.sp,
            fontWeight = FontWeight.Bold, maxLines = 1)
        Text(label, color = TextMuted, fontSize = 11.5.sp,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun FeaturedReview(row: ReviewRow, onOpen: () -> Unit) {
    Box(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp))
            .background(Brush.horizontalGradient(listOf(
                Amber.copy(alpha = 0.24f), SebSpec.SurfaceHi)))
            .border(1.dp, Amber.copy(alpha = 0.45f),
                RoundedCornerShape(24.dp))
            .sebModePress(onOpen)
            .padding(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            BookCover(row.book, Modifier.width(82.dp).height(114.dp))
            Spacer(Modifier.width(15.dp))
            Column(Modifier.weight(1f)) {
                Text(Settings.tr("FEATURED REVIEW", "مراجعة مميزة"),
                    color = Amber, fontSize = 11.sp,
                    fontWeight = FontWeight.Bold, maxLines = 1)
                Spacer(Modifier.height(5.dp))
                Text(row.book.cleanDisplayTitle, color = TextMain,
                    fontSize = 19.sp, fontWeight = FontWeight.Bold,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (row.book.author.isNotBlank()) Text(row.book.author,
                    color = TextMuted, fontSize = 13.sp, maxLines = 1,
                    overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(7.dp))
                StarRow(row.review.rating, 20.dp)
                Spacer(Modifier.height(7.dp))
                Text(row.review.summary.ifBlank {
                    Settings.tr("Add your summary and rating.",
                        "ضيف ملخصك وتقييمك.") },
                    color = TextMuted, fontSize = 13.5.sp,
                    maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun ReviewCard(row: ReviewRow, onOpen: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp))
            .background(SebSpec.SurfaceHi)
            .border(1.dp, SebSpec.Hairline, RoundedCornerShape(20.dp))
            .sebModePress(onOpen)
            .padding(13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BookCover(row.book, Modifier.width(66.dp).height(92.dp))
        Spacer(Modifier.width(13.dp))
        Column(Modifier.weight(1f)) {
            Text(row.book.cleanDisplayTitle, color = TextMain,
                fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(listOf(row.book.author,
                bookCategoryFolder(row.book),
                bookFileKind(row.book).label)
                .filter { it.isNotBlank() }.joinToString(" · "),
                color = TextMuted, fontSize = 12.sp, maxLines = 1,
                overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                StarRow(row.review.rating, 17.dp)
                Spacer(Modifier.width(8.dp))
                Text(if (row.progress > 0) "${row.progress}%"
                    else Settings.tr("Not started", "لسه مبدأتش"),
                    color = Amber, fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold, maxLines = 1)
                if (row.highlights > 0) {
                    Spacer(Modifier.width(8.dp))
                    Text(Settings.tr("${row.highlights} notes",
                        "${row.highlights} ملحوظة"),
                        color = TextMuted, fontSize = 12.sp,
                        maxLines = 1)
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(row.review.summary.ifBlank {
                Settings.tr("Tap to write your summary…",
                    "دوس واكتب ملخصك…") },
                color = if (row.review.summary.isBlank()) Amber
                    else TextMuted,
                fontSize = 13.sp, maxLines = 3,
                overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun StarRow(rating: Int, size: androidx.compose.ui.unit.Dp,
                    onRate: ((Int) -> Unit)? = null) {
    Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        for (i in 1..5) {
            val filled = i <= rating
            Box(
                Modifier.size(if (onRate == null) size else 42.dp)
                    .clip(RoundedCornerShape(50))
                    .then(if (onRate != null)
                        Modifier.sebModePress { onRate(i) }
                    else Modifier),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    if (filled) Icons.Filled.Star
                    else Icons.Outlined.StarBorder,
                    contentDescription = "$i",
                    tint = if (filled) Amber
                        else TextMuted.copy(alpha = 0.65f),
                    modifier = Modifier.size(size),
                )
            }
        }
    }
}

@Composable
private fun ReviewEditor(
    row: ReviewRow,
    onClose: () -> Unit,
    onSave: (BookReview) -> Unit,
    onClear: () -> Unit,
    onOpenBook: () -> Unit,
) {
    var rating by remember(row.book.id) {
        mutableIntStateOf(row.review.rating) }
    var summary by remember(row.book.id) {
        mutableStateOf(row.review.summary) }
    Column(
        Modifier.fillMaxSize().background(Bg)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = SebSpec.Margin, vertical = 12.dp),
    ) {
        Row(Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically) {
            SebCircleButton(Icons.Outlined.ChevronLeft,
                Settings.tr("Back", "رجوع"), onClose)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(Settings.tr("Your review", "مراجعتك"),
                    color = TextMain, fontSize = 21.sp,
                    fontWeight = FontWeight.Bold, maxLines = 1)
                Text(Settings.tr("Saved on this phone",
                    "محفوظة على موبايلك"),
                    color = TextMuted, fontSize = 12.5.sp, maxLines = 1)
            }
        }
        Spacer(Modifier.height(18.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            BookCover(row.book, Modifier.width(92.dp).height(128.dp))
            Spacer(Modifier.width(15.dp))
            Column(Modifier.weight(1f)) {
                Text(row.book.cleanDisplayTitle, color = TextMain,
                    fontSize = 20.sp, fontWeight = FontWeight.Bold,
                    maxLines = 3, overflow = TextOverflow.Ellipsis)
                if (row.book.author.isNotBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Text(row.book.author, color = TextMuted,
                        fontSize = 14.sp, maxLines = 2,
                        overflow = TextOverflow.Ellipsis)
                }
                Spacer(Modifier.height(6.dp))
                Text(bookCategoryFolder(row.book) + " · " +
                    bookFileKind(row.book).label +
                    if (row.progress > 0) " · ${row.progress}%" else "",
                    color = Amber, fontSize = 12.5.sp, maxLines = 2)
            }
        }
        Spacer(Modifier.height(24.dp))
        Text(Settings.tr("Your rating", "تقييمك"),
            color = TextMain, fontSize = 16.sp,
            fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(8.dp))
        StarRow(rating, 34.dp) { picked ->
            rating = if (picked == rating) 0 else picked
        }
        Spacer(Modifier.height(20.dp))
        Text(Settings.tr("Summary", "الملخص"),
            color = TextMain, fontSize = 16.sp,
            fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = summary,
            onValueChange = { summary = it },
            modifier = Modifier.fillMaxWidth().heightIn(min = 150.dp),
            placeholder = {
                Text(Settings.tr(
                    "What is it about? What did you like, learn or dislike?",
                    "بيتكلم عن إيه؟ عجبك إيه، اتعلمت إيه، أو معجبكش إيه؟"),
                    color = TextMuted)
            },
            shape = RoundedCornerShape(18.dp),
            minLines = 5,
        )
        Spacer(Modifier.height(18.dp))
        Box(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                .background(Amber)
                .sebModePress { onSave(BookReview(rating, summary)) }
                .padding(vertical = 15.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(Settings.tr("Save review", "احفظ المراجعة"),
                color = SebSpec.OnAccent, fontSize = 15.sp,
                fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(
                Modifier.weight(1f).clip(RoundedCornerShape(16.dp))
                    .background(SebSpec.SurfaceHi)
                    .border(1.dp, SebSpec.Hairline,
                        RoundedCornerShape(16.dp))
                    .sebModePress(onOpenBook)
                    .padding(vertical = 14.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(Settings.tr("Open book", "افتح الكتاب"),
                    color = TextMain, fontWeight = FontWeight.SemiBold)
            }
            Box(
                Modifier.weight(1f).clip(RoundedCornerShape(16.dp))
                    .background(Color.Transparent)
                    .border(1.dp, SebSpec.Hairline,
                        RoundedCornerShape(16.dp))
                    .sebModePress(onClear)
                    .padding(vertical = 14.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(Settings.tr("Clear", "امسح"),
                    color = TextMuted, fontWeight = FontWeight.SemiBold)
            }
        }
        Spacer(Modifier.height(28.dp))
    }
}
