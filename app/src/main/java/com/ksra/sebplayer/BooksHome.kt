package com.ksra.sebplayer

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Book
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.layout
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Books mode has two visible cells only: Books and Reviews.
 *  READER is the internal host for an opened book, never a tab;
 *  there is no Books Discovery or duplicated Library. */
enum class SebBooksMode(val label: String) {
    BOOKS("Books"),
    REVIEWS("Reviews"),
    READER("Reader"),
}

/**
 * Books Home, as approved.
 *
 * Header (Home left, burger right, "Books" centred), the continue-reading
 * card, three counted stat tiles, the Reading now row, his shelves as
 * spines he can drag a book between, and the framed quote card. The quote
 * and the books move forward one step every time the mode opens; the
 * header and the shelves stay put.
 */
@Composable
fun BooksHomeScreen(
    books: List<BookItem>,
    onHome: () -> Unit,
    onMenu: () -> Unit,
    onOpenBook: (BookItem) -> Unit,
    onOpenShelf: (Shelf) -> Unit,
    onSeeAll: () -> Unit,
    onModeSelect: (SebBooksMode) -> Unit,
    selectedMode: SebBooksMode = SebBooksMode.BOOKS,
    modifier: Modifier = Modifier,
) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    // Rebuilt once per open, and again when a book or a shelf changes.
    // Off-main: building/grouping on the UI thread froze Books
    // open and ate the entrance animation frames.
    val model by produceState(BooksHomeModel(), books) {
        value = kotlinx.coroutines.withContext(
            kotlinx.coroutines.Dispatchers.Default) {
            BooksHomeData.build(ctx, books) }
    }
    // booksCount comes from the model: one grouped count shared
    // by the tile and the shelves (a second grouping here was
    // duplicate off-main work and a second source of truth).
    // "Reading now" means opened: never-opened books (lastAt 0)
    // and finished ones do not belong in the row. The Continue
    // book is NOT excluded here — BooksHomeData already excludes
    // it when other opened books exist, and keeps it when it is
    // the only opened book (excluding it again emptied the row
    // into a false "Nothing opened yet").
    // No second filter here: the model already applied opened/
    // unfinished across each book's copies. Re-checking the
    // primary copy's prefs in composition could empty the row
    // again when progress lives on another copy.
    val readingNow = model.readingNow
    var selectedFolder by remember { mutableStateOf<String?>(null) }
    var myBooksExpanded by remember { mutableStateOf(false) }
    val shownMyBooks = selectedFolder?.let {
        model.shelfBooks[it].orEmpty() } ?: model.myBooks
    val selectedFolderName = model.shelves.firstOrNull {
        it.id == selectedFolder }?.name
    // Expanded grid rows, memoised on the list identity so
    // recompositions (folder tap, model landing) don't
    // re-chunk the whole library.
    val myBookRows = remember(shownMyBooks, myBooksExpanded) {
        if (myBooksExpanded) shownMyBooks.chunked(3)
        else emptyList() }

    Column(modifier.fillMaxSize().background(Bg)) {
        SebModeHeader(title = Settings.tr("Books", "الكتب"),
            onHome = onHome, onMenu = onMenu)
        // LazyColumn, not Column+verticalScroll: expanded
        // "My books" used to compose EVERY downloaded book's
        // tile (cover decode included) up front in chunked
        // rows — entry/scroll lag with a real library. Rows
        // now compose only near the viewport; layout, order
        // and spacing are unchanged.
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(
                horizontal = SebSpec.Margin),
        ) {
            item(key = "continue") {
                // Last opened item, even at page 0 (PDF/PPTX/File).
                val cont = model.continueBook
                if (cont != null) {
                    ContinueCard(
                        book = cont,
                        page = model.continuePage,
                        pages = model.continuePages,
                        minutesLeft = model.continueMinutesLeft,
                        onOpen = { onOpenBook(cont) },
                    )
                } else {
                    EmptyContinueCard(onBrowse = onSeeAll)
                }
                Spacer(Modifier.height(16.dp))
                Row(horizontalArrangement =
                    Arrangement.spacedBy(10.dp)) {
                    StatTile("${model.booksCount}",
                        Settings.tr("Books", "كتاب"),
                        Modifier.weight(1f))
                    StatTile("${model.pagesRead}",
                        Settings.tr("Pages", "صفحة"),
                        Modifier.weight(1f))
                    StatTile("${model.streakDays}",
                        Settings.tr("Day streak", "أيام ورا بعض"),
                        Modifier.weight(1f))
                }
                Spacer(Modifier.height(24.dp))
                Row(Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(selectedFolderName ?: Settings.tr(
                        "My books", "كتبي"),
                        color = TextMain, fontSize = 19.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f))
                    Text(
                        if (selectedFolder == null)
                            Settings.tr(if (myBooksExpanded)
                                "Show less" else "See all",
                                if (myBooksExpanded) "اعرض أقل"
                                else "شوف الكل")
                        else Settings.tr("All", "الكل"),
                        color = Amber, fontSize = 14.sp,
                        maxLines = 1,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .sebModePress {
                                if (selectedFolder == null)
                                    myBooksExpanded =
                                        !myBooksExpanded
                                else selectedFolder = null }
                            .padding(horizontal = 6.dp,
                                vertical = 4.dp),
                    )
                }
                Spacer(Modifier.height(12.dp))
                if (shownMyBooks.isEmpty()) {
                    Text(
                        Settings.tr(
                            "No downloaded books or files yet.",
                            "لسه مفيش كتب أو ملفات متحملة."),
                        color = TextMuted, fontSize = 13.5.sp,
                    )
                } else if (!myBooksExpanded) {
                    // ALL downloaded items, one grouped entry
                    // each. Collapsed is a lazy row; See all
                    // expands in place to lazy 3-column rows
                    // below. It never leaves for a duplicated
                    // Library page.
                    LazyRow(
                        Modifier.clipToBounds(),
                        horizontalArrangement =
                            Arrangement.spacedBy(12.dp),
                        contentPadding = PaddingValues(end = 4.dp)) {
                        items(shownMyBooks, key = { it.id }) { b ->
                            MyBookTile(b, Modifier.width(112.dp),
                                onOpenBook)
                        }
                    }
                }
            }
            if (myBooksExpanded && shownMyBooks.isNotEmpty()) {
                items(myBookRows,
                        key = { row -> "mybooks:" + row.first().id }) {
                        rowBooks ->
                    Row(
                        Modifier.fillMaxWidth()
                            .padding(bottom = 16.dp),
                        horizontalArrangement =
                            Arrangement.spacedBy(12.dp)) {
                        rowBooks.forEach { b ->
                            MyBookTile(b, Modifier.weight(1f),
                                onOpenBook)
                        }
                        repeat(3 - rowBooks.size) {
                            Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
            item(key = "shelves") {
                Spacer(Modifier.height(
                    if (myBooksExpanded &&
                        shownMyBooks.isNotEmpty()) 10.dp else 26.dp))
                Text(Settings.tr("Shelf folders", "فولدرات الرف"),
                    color = TextMain, fontSize = 19.sp,
                    fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(12.dp))
                if (model.shelves.isEmpty()) {
                    Text(
                        Settings.tr("No shelves yet — books you " +
                            "add will stand here.",
                            "لسه مفيش رفوف — كتبك هتقف هنا."),
                        color = TextMuted, fontSize = 13.5.sp,
                    )
                } else {
                    ShelfRow(
                        shelves = model.shelves,
                        shelfBooks = model.shelfBooks,
                        onShelfTap = { shelf ->
                            selectedFolder = shelf.id },
                        onOpenBook = onOpenBook,
                    )
                }
            }
            item(key = "quote") {
                Spacer(Modifier.height(28.dp))
                model.quote?.let { q ->
                    QuoteCard(q)
                    // Clear of the bottom bar / mini-player
                    // overlay: the quote card was clipped
                    // at rest.
                    Spacer(Modifier.height(56.dp))
                }
            }
        }
        SebModeBar(
            items = listOf(
                SebBarItem(Settings.tr("Books", "الكتب"),
                    Icons.Outlined.Book),
                SebBarItem(Settings.tr("Reviews", "المراجعات"),
                    Icons.Outlined.Star),
            ),
            selectedIndex = if (selectedMode == SebBooksMode.REVIEWS)
                1 else 0,
            onSelect = { i -> onModeSelect(
                if (i == 0) SebBooksMode.BOOKS
                else SebBooksMode.REVIEWS) },
        )
    }
}


@Composable
private fun MyBookTile(
    b: BookItem,
    modifier: Modifier,
    onOpenBook: (BookItem) -> Unit,
) {
    // Both are pure functions of the book but they were recomputed
    // on every recomposition of the tile: bookFileKind -> isBookItem
    // -> isBookClassification -> hasStudySignal runs eight regexes,
    // and bookCategoryFolder runs about sixty keyword normalisations
    // on top. A recycled tile paid all of it on the UI thread during
    // a fling. Same answer for the same book, so remember it.
    val kind = remember(b) { bookFileKind(b) }
    val folder = remember(b) { bookCategoryFolder(b) }
    Column(
        // Plain clickable, not sebModePress: a press-animation
        // state per tile in a lazy row was scroll jank, and the
        // scale dip drew tiles over their neighbours.
        modifier.clip(RoundedCornerShape(12.dp))
            .clickable { onOpenBook(b) },
    ) {
        Box(Modifier.fillMaxWidth().height(150.dp)
            .clip(RoundedCornerShape(12.dp))) {
            BookCover(b, Modifier.fillMaxSize())
            Box(
                Modifier.align(Alignment.TopStart).padding(6.dp)
                    .clip(RoundedCornerShape(50)).background(Amber)
                    .padding(horizontal = 7.dp, vertical = 3.dp)) {
                Text(kind.label, color = SebSpec.OnAccent,
                    fontSize = 10.5.sp, fontWeight = FontWeight.Bold,
                    maxLines = 1)
            }
        }
        Spacer(Modifier.height(8.dp))
        // minLines = 2, not a dp height. A tile's title block must be
        // the same height whether the title wrapped or not, or the row
        // re-flows tile by tile. Asking the text for two lines lets the
        // text engine size that block itself: it includes the font's own
        // padding and it is already in sp, so no font scale can clip the
        // second line and no scale leaves a hole. The previous
        // .height(34.dp) was dp against 17.sp lines (a hole at his font
        // scale), and .height(17.sp.toDp() * 2) was exactly two line
        // heights with nothing left over, so the second line's
        // descenders were cut. BookTitleText in Books.kt:2249 reserves
        // its two lines the same way.
        Text(b.shortDisplayTitle, color = TextMain, fontSize = 13.5.sp,
            fontWeight = FontWeight.Medium, minLines = 2, maxLines = 2,
            overflow = TextOverflow.Ellipsis, lineHeight = 17.sp,
            modifier = Modifier.fillMaxWidth())
        // Single-line rows need no fixed height: one line is already
        // the same height on every tile. The old 15.dp / 16.dp boxes
        // were shorter than the scaled line at a large font size and
        // sliced the top off the glyphs.
        Text(kind.label + " · " + folder,
            color = Amber, fontSize = 11.5.sp, maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth())
        Text(b.author, color = TextMuted,
            fontSize = 12.sp, maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth())
    }
}

@Composable
private fun ContinueCard(
    book: BookItem,
    page: Int,
    pages: Int,
    minutesLeft: Int,
    onOpen: () -> Unit,
) {
    val frac = if (pages > 0) (page.toFloat() / pages).coerceIn(0f, 1f) else 0f
    val anim by animateFloatAsState(frac, tween(Motion.ms(400)), label = "bookProgress")
    Box(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp))
            .background(SebSpec.SurfaceHi)
            .padding(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(width = 76.dp, height = 104.dp)
                .clip(RoundedCornerShape(10.dp))) {
                BookCover(book, Modifier.fillMaxSize())
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = book.shortDisplayTitle,
                    color = TextMain,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = bookFileKind(book).label + " · " +
                        bookCategoryFolder(book) +
                        if (book.author.isNotBlank())
                            " · " + book.author else "",
                    color = TextMuted,
                    fontSize = 14.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = if (pages > 0) "${page + 1} of $pages"
                        else "Page ${page + 1}",
                    color = TextMuted,
                    fontSize = 13.sp,
                )
                Spacer(Modifier.height(6.dp))
                Box(Modifier.fillMaxWidth().height(6.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(Color.White.copy(alpha = 0.09f))) {
                    Box(Modifier.fillMaxWidth(anim).height(6.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(Brush.horizontalGradient(
                            listOf(Amber.copy(alpha = 0.7f), Amber))))
                }
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    // The button owns the leftover width and its label
                    // ellipsises inside it; the minutes text can no
                    // longer push the label outside the card.
                    Box(
                        Modifier.weight(1f)
                            .clip(RoundedCornerShape(14.dp))
                            .background(Amber)
                            .sebModePress(onOpen)
                            .padding(horizontal = 12.dp, vertical = 9.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            Settings.tr("Continue reading", "كمّل قراءة"),
                            color = SebSpec.OnAccent,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (minutesLeft > 0) {
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = "~" + if (minutesLeft >= 60)
                                "${minutesLeft / 60}h " +
                                    "${minutesLeft % 60}m left"
                                else "$minutesLeft min left",
                            color = TextMuted,
                            fontSize = 12.5.sp,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StatTile(value: String, label: String, modifier: Modifier = Modifier) {
    Column(
        modifier.clip(RoundedCornerShape(18.dp))
            .background(SebSpec.SurfaceHi)
            .padding(vertical = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(value, color = Amber, fontSize = 22.sp,
            fontWeight = FontWeight.SemiBold, maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 6.dp))
        Spacer(Modifier.height(2.dp))
        Text(label, color = TextMuted, fontSize = 12.5.sp, maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 6.dp))
    }
}

/**
 * Your shelves as standing books: each shelf is a short run of
 * vertical spines, one per real book on it, coloured per book with
 * the title running up the spine. Tapping a spine opens that book;
 * tapping the shelf name opens the library. The row scrolls
 * sideways so six shelves never squeeze the spines thin.
 */
@Composable
private fun ShelfRow(
    shelves: List<Shelf>,
    shelfBooks: Map<String, List<BookItem>>,
    onShelfTap: (Shelf) -> Unit,
    onOpenBook: (BookItem) -> Unit,
) {
    LazyRow(
        Modifier.fillMaxWidth().clipToBounds(),
        horizontalArrangement = Arrangement.spacedBy(18.dp),
        contentPadding = PaddingValues(end = 4.dp),
    ) {
        items(shelves, key = { it.id }) { shelf ->
            val books = shelfBooks[shelf.id].orEmpty()
            // Fixed width from the spines themselves: a long
            // shelf name used to widen the column past its
            // spines and overlap the next shelf's label.
            val spineCount = maxOf(1, minOf(books.size, 5) +
                if (books.size > 5) 1 else 0)
            Column(Modifier.width(
                (spineCount * 34 + (spineCount - 1) * 5).dp)) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalAlignment = Alignment.Bottom,
                ) {
                    if (books.isEmpty()) {
                        // An empty shelf still stands, honestly.
                        Spine(title = shelf.name, seed = shelf.id,
                            height = 132.dp, onClick = { onShelfTap(shelf) })
                    }
                    books.take(5).forEachIndexed { i, b ->
                        Spine(
                            title = b.shortDisplayTitle,
                            seed = b.id,
                            // Slight height steps, like real books
                            // of different sizes on one shelf.
                            height = (132 + (i % 3) * 9).dp,
                            onClick = { onOpenBook(b) },
                        )
                    }
                    if (books.size > 5) {
                        Spine(title = "+${books.size - 5}",
                            seed = shelf.id + "more", height = 132.dp,
                            onClick = { onShelfTap(shelf) })
                    }
                }
                Spacer(Modifier.height(6.dp))
                // The shelf board the spines stand on.
                Box(Modifier.fillMaxWidth().height(3.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(Color.White.copy(alpha = 0.14f)))
                Spacer(Modifier.height(7.dp))
                Text(
                    text = shelf.name,
                    color = TextMain,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(6.dp))
                        .clickable { onShelfTap(shelf) }
                        .padding(horizontal = 2.dp, vertical = 2.dp),
                )
                // Count the books actually standing here, not the
                // stored shelf size (missing files are not shown).
                Text(
                    text = if (books.size == 1)
                        Settings.tr("1 book", "كتاب واحد")
                        else Settings.tr("${books.size} books",
                            "${books.size} كتاب"),
                    color = TextMuted,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

/** The tallest spine step (132 + 2 * 9). Every spine stands in a slot
 *  this tall, bottom aligned, so all shelf columns are the same height
 *  and the board, name and count under each shelf share one baseline. */
private val SPINE_SLOT = 150.dp

@Composable
private fun Spine(
    title: String,
    seed: String,
    height: androidx.compose.ui.unit.Dp,
    onClick: () -> Unit,
) {
    // A LazyRow aligns its items at the top, and a shelf column is as
    // tall as its tallest spine. Spine heights step 132 / 141 / 150 by
    // position, so a shelf with one book was 18dp shorter than a shelf
    // with three: its board, name and count sat higher than its
    // neighbour's. While the row moved, those boards and labels ran past
    // each other at different heights, which is the shelves looking like
    // they overlap. The slot fixes the column height, the spine still
    // keeps its own height and still stands on the board.
    Box(Modifier.height(SPINE_SLOT),
        contentAlignment = Alignment.BottomCenter) {
        Box(
            Modifier.width(34.dp).height(height)
                .clip(RoundedCornerShape(topStart = 5.dp, topEnd = 5.dp,
                    bottomStart = 2.dp, bottomEnd = 2.dp))
                .background(spineColor(seed))
                .border(1.dp, Color.White.copy(alpha = 0.10f),
                    RoundedCornerShape(topStart = 5.dp, topEnd = 5.dp,
                        bottomStart = 2.dp, bottomEnd = 2.dp))
                .clickable { onClick() },
        ) {
            // Rotated label measured with swapped constraints and
            // clipped to the spine: Modifier.rotate(-90f) on a
            // 118dp-wide Text kept a 118dp layout width inside a
            // 34dp spine, drawing the title over neighbouring
            // spines (the overlapping-labels trial bug).
            // No second clip: the spine's clip(RoundedCornerShape)
            // above already bounds this rotated layer, and a second
            // graphics layer per spine was scroll jank (code156).
            Box(
                Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = title,
                    color = Color.White.copy(alpha = 0.92f),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.layout { measurable, _ ->
                        val placeable = measurable.measure(
                            androidx.compose.ui.unit.Constraints(
                                maxWidth = (height - 18.dp)
                                    .roundToPx().coerceAtLeast(0),
                                maxHeight = 34.dp.roundToPx()))
                        layout(34.dp.roundToPx(),
                            height.roundToPx()) {
                            placeable.placeRelativeWithLayer(
                                x = (34.dp.roundToPx() -
                                    placeable.width) / 2,
                                y = (height.roundToPx() -
                                    placeable.height) / 2) {
                                rotationZ = -90f
                            }
                        }
                    },
                )
            }
            // Two bands, top and bottom, like a bound spine.
            Box(Modifier.fillMaxWidth().height(3.dp)
                .align(Alignment.TopCenter)
                .background(Amber.copy(alpha = 0.55f)))
            Box(Modifier.fillMaxWidth().height(3.dp)
                .align(Alignment.BottomCenter)
                .background(Color.White.copy(alpha = 0.22f)))
        }
    }
}

/** Spine colour from the book id, so a book keeps its colour
 *  across opens. Muted book-cloth tones, never a rainbow. */
private fun spineColor(id: String): Color {
    val palette = listOf(
        Color(0xFF5B2A3C), Color(0xFF3E4A3A), Color(0xFF2F3B4C),
        Color(0xFF4A3520), Color(0xFF44324E), Color(0xFF2B4441),
        Color(0xFF5A3A22), Color(0xFF333A55),
    )
    val i = (id.hashCode().let { if (it < 0) -it else it }) % palette.size
    return palette[i]
}

/** No book opened yet: the hero slot says so and offers the
 *  library, instead of vanishing and shifting the whole page. */
@Composable
private fun EmptyContinueCard(onBrowse: () -> Unit) {
    Box(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp))
            .background(SebSpec.SurfaceHi)
            .padding(18.dp),
    ) {
        Column {
            Text(Settings.tr("Start reading", "ابدأ القراءة"),
                color = TextMain, fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(4.dp))
            Text(
                Settings.tr("Open a book and it will wait for " +
                    "you here, right where you stopped.",
                    "افتح كتاب وهيستناك هنا، من مكان ما وقفت."),
                color = TextMuted, fontSize = 13.5.sp,
            )
            Spacer(Modifier.height(12.dp))
            Box(
                Modifier.clip(RoundedCornerShape(14.dp))
                    .background(Amber)
                    .sebModePress(onBrowse)
                    .padding(horizontal = 16.dp, vertical = 9.dp),
            ) {
                Text(Settings.tr("Open Reviews", "افتح المراجعات"),
                    color = SebSpec.OnAccent,
                    fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/**
 * The framed quote card: a thin outer frame, an inner amber frame with
 * four corner brackets, the quote in a serif face, a short amber rule,
 * the author in amber, then the book and the page.
 */
@Composable
private fun QuoteCard(q: BooksQuote) {
    Box(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(
                Brush.verticalGradient(listOf(
                    Color.White.copy(alpha = 0.045f),
                    Color.White.copy(alpha = 0.015f)))
            )
            .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(20.dp))
            .padding(20.dp),
    ) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = q.text,
                color = TextMain,
                fontSize = 18.sp,
                lineHeight = 30.sp,
                fontFamily = FontFamily.Serif,
                textAlign = TextAlign.Center,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(14.dp))
            Box(Modifier.width(28.dp).height(2.dp).background(Amber))
            Spacer(Modifier.height(12.dp))
            Text(
                text = q.author,
                color = Amber,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (q.bookTitle.isNotBlank() && q.page > 0) {
            Spacer(Modifier.height(3.dp))
            Text(
                text = "${q.bookTitle} · p. ${q.page}",
                color = TextMuted,
                fontSize = 12.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            }
        }
        // Four corner brackets, drawn inside the frame.
        CornerBrackets()
    }
}

@Composable
private fun androidx.compose.foundation.layout.BoxScope.CornerBrackets() {
    val len = 16.dp
    val w = 1.5.dp
    val c = Amber.copy(alpha = 0.55f)
    Box(Modifier.matchParentSize()) {
        Box(Modifier.align(Alignment.TopStart).size(len, w).background(c))
        Box(Modifier.align(Alignment.TopStart).size(w, len).background(c))
        Box(Modifier.align(Alignment.TopEnd).size(len, w).background(c))
        Box(Modifier.align(Alignment.TopEnd).size(w, len).background(c))
        Box(Modifier.align(Alignment.BottomStart).size(len, w).background(c))
        Box(Modifier.align(Alignment.BottomStart).size(w, len).background(c))
        Box(Modifier.align(Alignment.BottomEnd).size(len, w).background(c))
        Box(Modifier.align(Alignment.BottomEnd).size(w, len).background(c))
    }
}
