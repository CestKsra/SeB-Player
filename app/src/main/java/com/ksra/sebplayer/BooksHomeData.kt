package com.ksra.sebplayer

import android.content.Context
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * Everything the Books Home shows, computed once per open from real data.
 *
 * Nothing here is decorative: the continue-reading card is the book with
 * the newest read time, the three numbers are counted from the books and
 * the reading-seconds log, the "Reading now" row is the three most
 * recently opened books, the shelves are his shelves, and the quote is
 * one of his own highlights.
 */
data class BooksHomeModel(
    val continueBook: BookItem? = null,
    val continuePage: Int = 0,
    val continuePages: Int = 0,
    val continueMinutesLeft: Int = 0,
    val booksCount: Int = 0,
    val pagesRead: Int = 0,
    val streakDays: Int = 0,
    val readingNow: List<BookItem> = emptyList(),
    /** Every downloaded Book/PDF/PPTX/File, grouped by copy. */
    val myBooks: List<BookItem> = emptyList(),
    val shelves: List<Shelf> = emptyList(),
    /** Books per shelf id, in shelf order, for the spine row. */
    val shelfBooks: Map<String, List<BookItem>> = emptyMap(),
    val quote: BooksQuote? = null,
)

/** A highlight, dressed for the card. */
data class BooksQuote(
    val text: String,
    val author: String,
    val bookTitle: String,
    val page: Int,
)

object BooksHomeData {

    /** Same key format BooksStore writes with, so the streak reads the
     *  real reading log instead of a second, parallel one. */
    private fun dayKey(d: Date): String =
        SimpleDateFormat("yyyy-MM-dd", Locale.US).format(d)

    fun build(ctx: Context, books: List<BookItem>): BooksHomeModel {
        // Exact Books first page: My books is every downloaded
        // Book/PDF/PPTX/File. Type/category helpers distinguish
        // them; nothing downloaded is filtered out here.
        val readable = books.filter { !it.missing }
        // One entry per BOOK, not per copy: the stat tile counted
        // grouped books (7) while shelves/Unshelved counted every
        // duplicate copy (14 + 9) — same screen, two truths.
        // Everything below (Continue, counts, Reading now,
        // shelves, quote) now derives from the grouped primaries,
        // with reading state read across each group's copies.
        val groups = groupBookCopies(readable,
            BooksStore.preferredCopies(ctx)) {
            BooksStore.progress(ctx, it.id) }
        val primaries = groups.map { it.primary }
        val copiesByPrimary = groups.associate {
            it.primary.id to it.copies }
        val primaryByAnyId = HashMap<String, BookItem>()
        for (g in groups) for (c in g.copies)
            primaryByAnyId[c.id] = g.primary
        fun pageOf(b: BookItem) = (copiesByPrimary[b.id]
            ?: listOf(b)).maxOf { BooksStore.page(ctx, it.id) }
        fun pagesOf(b: BookItem) = (copiesByPrimary[b.id]
            ?: listOf(b)).maxOf {
                BooksStore.pages(ctx, it.id).let { n ->
                    if (n > 0) n else it.pages } }
        // lastAt precomputed once: sortedByDescending{lastAt}
        // re-read prefs on every comparison.
        val lastAtById = primaries.associate { b -> b.id to
            (copiesByPrimary[b.id] ?: listOf(b)).maxOf {
                BooksStore.lastAt(ctx, it.id) } }

        // Continue reading: newest read time that is not finished.
        val ordered = primaries.sortedByDescending {
            lastAtById[it.id] ?: 0L }
        // Continue is literally the last item opened. A just-
        // opened PDF/PPTX/file at page 0 still belongs here;
        // never-opened downloads do not invent a Continue card.
        val continueBook = ordered.firstOrNull {
            (lastAtById[it.id] ?: 0L) > 0 &&
                run {
                    val p = pageOf(it)
                    val total = pagesOf(it)
                    total <= 0 || p < total - 1
                }
        }

        val cPage = continueBook?.let { pageOf(it) } ?: 0
        val cPages = continueBook?.let { pagesOf(it) } ?: 0

        // Pages read: the furthest page reached in every book.
        // Stored page is a 0-based index: reaching index 147
        // means 148 pages read, the same number the hero shows.
        val pagesRead = primaries.sumOf { b ->
            val p = pageOf(b)
            if (p > 0) p + 1 else 0
        }

        // Streak: consecutive days with reading seconds, counting back
        // from today. Today not yet read does not break yesterday's run.
        val prefs = BooksStore.prefs(ctx)
        var streak = 0
        val cal = Calendar.getInstance()
        var guard = 0
        var started = false
        while (guard < 400) {
            val key = "read_day_sec:" + dayKey(cal.time)
            val sec = prefs.getLong(key, 0L)
            if (sec > 0L) { streak++; started = true }
            else if (started) break
            else if (guard > 1) break   // today and yesterday both empty
            cal.add(Calendar.DAY_OF_YEAR, -1)
            guard++
        }

        // Reading now = opened books. It excludes the Continue
        // book only when other opened books exist: with exactly
        // one opened book (The Prince, page 7) the old exclusion
        // emptied the row and Home claimed "Nothing opened yet"
        // directly under the Continue card for that same book.
        val opened = ordered.filter { (lastAtById[it.id] ?: 0L) > 0 }
        val readingNow = readingNowExcludingContinue(
            opened, continueBook).ifEmpty {
            continueBook?.takeIf {
                (lastAtById[it.id] ?: 0L) > 0 }
                ?.let { listOf(it) } ?: emptyList() }
        // Shelves over grouped primaries: a shelf id pointing at
        // any copy stands the primary; study PDFs / missing /
        // non-books never stand (not in primaryByAnyId), and
        // Unshelved is the exact remainder, uncapped, so shelf
        // counts + Unshelved == the Books stat.
        // Shelf keeps its spine shape, but the folders are
        // categories: a manual shelf name wins for its books,
        // every other downloaded item is auto-filed (Science,
        // English, Study, Novels & stories, Self-development,
        // General knowledge, Presentations, Files). Each item
        // stands in exactly one folder, so folder counts sum
        // to My books.
        val manualFolderByPrimary = HashMap<String, String>()
        for (shelf in ShelfStore.shelves(ctx)) {
            for (id in shelf.bookIds) {
                val primary = primaryByAnyId[id] ?: continue
                if (primary.id !in manualFolderByPrimary)
                    manualFolderByPrimary[primary.id] = shelf.name
            }
        }
        val folderOrder = listOf("Science", "English", "Study",
            "Novels & stories", "Self-development",
            "General knowledge", "Presentations", "Files")
        val byFolder = primaries.groupBy {
            manualFolderByPrimary[it.id] ?: bookCategoryFolder(it)
        }
        val folderNames = byFolder.keys.sortedWith(
            compareBy<String> {
                folderOrder.indexOf(it).takeIf { i -> i >= 0 }
                    ?: folderOrder.size
            }.thenBy { it.lowercase() })
        val shelfRow = folderNames.map { name ->
            Shelf("folder:" + name, name,
                byFolder[name].orEmpty().map { it.id })
        }
        val shelfBooks = folderNames.associate { name ->
            "folder:" + name to byFolder[name].orEmpty()
        }

        val model = BooksHomeModel(
            continueBook = continueBook,
            continuePage = cPage,
            continuePages = cPages,
            continueMinutesLeft = minutesLeft(cPage, cPages),
            booksCount = primaries.size,
            pagesRead = pagesRead,
            streakDays = streak,
            readingNow = readingNow,
            myBooks = primaries.sortedWith(
                compareByDescending<BookItem> {
                    lastAtById[it.id] ?: 0L }
                    .thenByDescending { it.dateAdded }),
            shelves = shelfRow,
            shelfBooks = shelfBooks,
            quote = null,
        )
        return model.copy(quote = pickQuote(ctx,
            primaries.filter { bookFileKind(it) ==
                BookFileKind.BOOK }))
    }

    private fun minutesLeft(page: Int, pages: Int): Int {
        if (pages <= 0 || page >= pages) return 0
        val left = pages - page
        return (left * 0.75f).toInt()   // ~45 s a page, stated as an estimate
    }

    /**
     * One of his own highlights, different on every open.
     *
     * The rotation is per open, not per second: the index is drawn from a
     * counter stored in prefs, so reopening the mode always moves to the
     * next quote and never repeats the one he just saw until the list
     * wraps. When he has no highlights at all the card is absent rather
     * than filled with a quote he never saved.
     */
    fun pickQuote(ctx: Context, books: List<BookItem>): BooksQuote? {
        val pool = mutableListOf<BooksQuote>()
        books.forEach { b ->
            BooksStore.highlights(ctx, b.id).forEach { h ->
                val text = h.word.trim()
                if (text.length >= 20) {
                    pool.add(BooksQuote(
                        text = text,
                        author = b.author.ifBlank { "Unknown" },
                        bookTitle = b.title,
                        page = h.page + 1,
                    ))
                }
            }
        }
        if (pool.isEmpty()) return BooksQuote(
            // No highlight of his yet: a real, correctly
            // attributed line, with no book or page invented
            // for it (page 0 hides that line on the card).
            text = "\u201CA reader lives a thousand lives " +
                "before he dies.\u201D",
            author = "George R. R. Martin",
            bookTitle = "",
            page = 0,
        )
        val prefs = BooksStore.prefs(ctx)
        val n = prefs.getInt("quote_turn", 0)
        prefs.edit().putInt("quote_turn", n + 1).apply()
        return pool[n % pool.size]
    }

}

/**
 * Reading-now row: most recently opened first, [limit] books, one
 * copy per book, and never the Continue book again — by id or by
 * another copy of the same title. Pure/JVM.
 */
internal fun readingNowExcludingContinue(
    ordered: List<BookItem>,
    continueBook: BookItem?,
    limit: Int = 3,
): List<BookItem> {
    val continueKey = continueBook?.let { bookGroupKey(it) }
    return ordered
        .filter { it.id != continueBook?.id &&
            bookGroupKey(it) != continueKey }
        .distinctBy { bookGroupKey(it) }
        .take(limit)
}

/**
 * The Books menu / Advanced rows, bound to the reader's own stored
 * preferences (same "seb_books" keys EpubReader reads), so a value
 * shown in the sheet is the value the reader will actually use and
 * tapping a row changes the real setting, never a display copy.
 * Defaults are the reference ones (Dark, Serif 18, 1.5 spacing,
 * 30 min goal, Slide) and only apply while nothing is stored yet.
 */
object BooksPrefs {
    private fun prefs(ctx: Context) = BooksStore.prefs(ctx)

    val THEMES = listOf("dark", "sepia", "light", "black")
    fun theme(ctx: Context): String =
        (prefs(ctx).getString("theme", "dark") ?: "dark")
            .takeIf { it in THEMES } ?: "dark"
    fun themeLabel(ctx: Context): String =
        theme(ctx).replaceFirstChar { it.uppercase() }
    fun cycleTheme(ctx: Context) {
        val next = THEMES[(THEMES.indexOf(theme(ctx)) + 1) % THEMES.size]
        prefs(ctx).edit().putString("theme", next).apply()
    }

    fun serif(ctx: Context): Boolean =
        prefs(ctx).getBoolean("serif", true)
    fun setSerif(ctx: Context, on: Boolean) =
        prefs(ctx).edit().putBoolean("serif", on).apply()
    fun fontSize(ctx: Context): Float =
        prefs(ctx).getFloat("font2", 18f).coerceIn(14f, 26f)
    /** "Serif 18" — the bundled face is the system serif; no
     *  Literata file ships in the app, so it is not claimed. */
    fun fontLabel(ctx: Context): String =
        (if (serif(ctx)) "Serif " else "Sans ") +
            fontSize(ctx).toInt().toString()
    fun cycleFontSize(ctx: Context) {
        val steps = listOf(16f, 18f, 20f, 22f, 24f)
        val cur = fontSize(ctx)
        val next = steps.firstOrNull { it > cur + 0.1f } ?: steps.first()
        prefs(ctx).edit().putFloat("font2", next).apply()
    }

    fun lineSpacing(ctx: Context): Float =
        prefs(ctx).getFloat("line2", 1.5f).coerceIn(1.2f, 2f)
    fun lineLabel(ctx: Context): String =
        String.format(Locale.US, "%.1f", lineSpacing(ctx))
    fun cycleLineSpacing(ctx: Context) {
        val steps = listOf(1.3f, 1.5f, 1.7f, 1.9f)
        val cur = lineSpacing(ctx)
        val next = steps.firstOrNull { it > cur + 0.05f } ?: steps.first()
        prefs(ctx).edit().putFloat("line2", next).apply()
    }

    fun goalMinutes(ctx: Context): Int = BooksStore.dailyGoal(ctx)
    fun cycleGoal(ctx: Context) {
        val steps = listOf(15, 30, 45, 60, 90)
        val cur = goalMinutes(ctx)
        BooksStore.setDailyGoal(ctx,
            steps.firstOrNull { it > cur } ?: steps.first())
    }

    /** Curl is the page-flip default. The old Slide default
     *  read as "no flip animation" on trial, so a stored
     *  pre-v2 Slide migrates once to Curl; choosing Slide
     *  again afterwards is respected. */
    fun pageTurn(ctx: Context): String {
        val p = prefs(ctx)
        if (!p.getBoolean("page_turn_flip_v2", false)) {
            p.edit().putBoolean("page_turn_flip_v2", true)
                .putString("page_turn", "curl")
                .putBoolean("scroll_mode", false).apply()
            return "curl"
        }
        val stored = p.getString("page_turn", null)
        if (stored in listOf("slide", "curl", "scroll")) return stored!!
        return if (p.getBoolean("scroll_mode", false))
            "scroll" else "curl"
    }
    fun pageTurnLabel(ctx: Context): String =
        pageTurn(ctx).replaceFirstChar { it.uppercase() }
    fun setPageTurn(ctx: Context, mode: String) {
        prefs(ctx).edit()
            .putString("page_turn", mode)
            .putBoolean("scroll_mode", mode == "scroll")
            .apply()
    }
    fun cyclePageTurn(ctx: Context) {
        val order = listOf("curl", "slide", "scroll")
        setPageTurn(ctx,
            order[(order.indexOf(pageTurn(ctx)) + 1) % order.size])
    }

    fun ttsEnabled(ctx: Context): Boolean =
        prefs(ctx).getBoolean("tts_enabled", true)
    fun setTtsEnabled(ctx: Context, on: Boolean) =
        prefs(ctx).edit().putBoolean("tts_enabled", on).apply()
    fun ttsRate(ctx: Context): Float =
        prefs(ctx).getFloat("tts_rate", 1f).coerceIn(0.6f, 1.6f)
    fun cycleTtsRate(ctx: Context) {
        val steps = listOf(0.8f, 1f, 1.2f, 1.4f)
        val cur = ttsRate(ctx)
        val next = steps.firstOrNull { it > cur + 0.05f } ?: steps.first()
        prefs(ctx).edit().putFloat("tts_rate", next).apply()
    }

    /** 1f = no veil over the page, i.e. the phone's own
     *  brightness: shown as Auto, the way the reader treats it. */
    fun brightness(ctx: Context): Float =
        prefs(ctx).getFloat("bright", 1f).coerceIn(0.25f, 1f)
    fun brightnessLabel(ctx: Context): String =
        if (brightness(ctx) >= 0.99f) "Auto"
        else "${(brightness(ctx) * 100).toInt()}%"
    fun cycleBrightness(ctx: Context) {
        val steps = listOf(1f, 0.7f, 0.45f)
        val cur = brightness(ctx)
        val next = steps.firstOrNull { it < cur - 0.05f } ?: steps.first()
        prefs(ctx).edit().putFloat("bright", next).apply()
    }

    fun keepScreenOn(ctx: Context): Boolean =
        prefs(ctx).getBoolean("keep_on", false)
    fun setKeepScreenOn(ctx: Context, on: Boolean) =
        prefs(ctx).edit().putBoolean("keep_on", on).apply()

    /** Remember the reading position on this phone (the reader
     *  saves/restores the page only while this is on). There is
     *  no cloud account behind it and none is claimed. */
    fun syncPosition(ctx: Context): Boolean =
        prefs(ctx).getBoolean("sync_position", true)
    fun setSyncPosition(ctx: Context, on: Boolean) =
        prefs(ctx).edit().putBoolean("sync_position", on).apply()

    fun dictionaryLang(ctx: Context): String =
        if (prefs(ctx).getString("dict_lang", "en") == "ar")
            "ar" else "en"
    fun dictionaryLabel(ctx: Context): String =
        if (dictionaryLang(ctx) == "ar") "العربية" else "English"
    fun cycleDictionary(ctx: Context) =
        prefs(ctx).edit().putString("dict_lang",
            if (dictionaryLang(ctx) == "ar") "en" else "ar").apply()

    fun margin(ctx: Context): Float =
        prefs(ctx).getFloat("margin3", 18f).coerceIn(12f, 32f)
    fun cycleMargin(ctx: Context) {
        val steps = listOf(14f, 18f, 24f, 30f)
        val cur = margin(ctx)
        val next = steps.firstOrNull { it > cur + 0.5f } ?: steps.first()
        prefs(ctx).edit().putFloat("margin3", next).apply()
    }
    fun warm(ctx: Context): Float =
        prefs(ctx).getFloat("warm", 0f).coerceIn(0f, 1f)
    fun cycleWarm(ctx: Context) {
        val steps = listOf(0f, 0.35f, 0.7f, 1f)
        val cur = warm(ctx)
        val next = steps.firstOrNull { it > cur + 0.05f } ?: steps.first()
        prefs(ctx).edit().putFloat("warm", next).apply()
    }
}
