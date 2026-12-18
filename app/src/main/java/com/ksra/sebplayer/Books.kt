package com.ksra.sebplayer

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.MediaStore
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.zIndex
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.ParagraphStyle
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextIndent
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.util.zip.ZipInputStream

/* Books: separate elegant section (Home card, no bottom tab).
 * Library = EPUB/PDF on device + downloaded; catalog = Project
 * Gutenberg via Gutendex (public domain, lawful); paste-link for a
 * direct EPUB/PDF. EPUB reader built in; PDF books open in the
 * study reader (pen/highlight/laser/notes/summary). */

data class BookItem(val id: String, val title: String, val author: String,
                    val uri: Uri, val epub: Boolean, val sizeBytes: Long,
                    val dateAdded: Long, val coverUrl: String = "",
                    val path: String = "",
                    // v2.6.9 publish gate "book data never
                    // disappears": an indexed book the latest scan
                    // could not see (permission change, MediaStore
                    // reindex, file moved) stays listed, flagged
                    // missing, instead of vanishing. forceBook
                    // remembers it WAS a book so a later path/
                    // classification flip cannot hide it in Files.
                    val missing: Boolean = false,
                    val forceBook: Boolean = false,
                    // Probed PDF page count (0 = unknown); the
                    // long-form signal that puts a real book in
                    // Books even from Download. Cached in the
                    // index so probing happens once per book.
                    val pages: Int = 0,
                    // User's explicit Move to Books/Files.
                    // Null = automatic classification. Remembered
                    // by id + fingerprint, beats every rule.
                    val manualBook: Boolean? = null,
                    // Real downloaded format (pdf/pptx/docx/...),
                    // kept separate from epub so Books Home can
                    // tell Book vs PDF vs PPTX vs File apart.
                    val format: String = "")

/** Canonical display names for books Shehab actually has, keyed
 *  by normalised title / raw download filename (v2.7.0: "يظبط
 *  اساميهم" — eb0014 and 6xloYeolk9JBncc are both يوتوبيا by
 *  cover/metadata; تحميل كتاب فن اللامبالاه -> فن اللامبالاة).
 *  Title to author; author only fills a blank. */
internal val knownBookNames: Map<String, Pair<String, String>> = mapOf(
    "eb0014" to ("يوتوبيا" to "أحمد خالد توفيق"),
    "6xloyeolk9jb" to ("يوتوبيا" to "أحمد خالد توفيق"),
    "6xloyeolk9jbncc" to ("يوتوبيا" to "أحمد خالد توفيق"),
    "يوتوبيا" to ("يوتوبيا" to "أحمد خالد توفيق"),
    "فن اللامبالاه" to ("فن اللامبالاة" to "مارك مانسون"),
    "the subtle art of not giving a f ck" to
        ("فن اللامبالاة" to "مارك مانسون"),
    "atomic habits" to ("Atomic Habits" to "James Clear"),
    "العادات الذريه" to ("العادات الذرية" to "James Clear"),
    "ارض زيكولا" to ("أرض زيكولا" to "عمرو عبد الحميد"),
    "في قلبي انثي عبريه" to
        ("في قلبي أنثى عبرية" to "خولة حمدي"))

/** True for download-junk titles: hashes, random alnum tokens,
 *  "Untitled", bare numbers — never a real book name. */
private val junkTokenRegex = Regex("(?i)^[0-9a-f]{8,}$")
private val copySuffixRegex = Regex("(?i)\\s*\\(\\d+\\)\\s*$")
private val copyWordRegex =
    Regex("(?i)\\s*-\\s*copy(\\s*\\(\\d+\\))?\\s*$")
private val bracketTagRegex = Regex(
    "(?i)[\\[(][^\\])]*(pdfdrive|z-?lib|annas|download|ebook|epub|pdf)[^\\])]*[\\])]")
private val siteWordRegex = Regex(
    "(?i)\\b(pdfdrive|z-?library|z-?lib|annas archive|oceanofpdf|pdfdrive\\.com)\\b")
private val arabicPrefixRegex =
    Regex("^(تحميل|تنزيل|قراءة|كتاب|رواية)\\s+(كتاب\\s+|رواية\\s+)?")
private val englishPrefixRegex =
    Regex("(?i)^(download|free download|ebook|epub|pdf)\\s*[-:]?\\s+")
private val formatSuffixRegex =
    Regex("(?i)\\s+(pdf|epub|mobi|azw3?|fb2|docx?|txt)\\s*$")
private val hashWordRegex = Regex("(?i)\\b[0-9a-f]{8,}\\b")
private val spacesRegex = Regex("\\s+")
private val diacriticsRegex = Regex("[\u064B-\u0652\u0640]")
private val nonWordRegex = Regex("[^\\p{L}\\p{N}]+")

internal fun isJunkBookTitle(raw: String): Boolean {
    val t = raw.trim()
    if (t.length < 2) return true
    val low = t.lowercase()
    if (low in setOf("untitled", "unknown", "book", "ebook",
            "document", "file", "download", "pdf")) return true
    if (t.none { it.isLetter() }) return true
    // One token mixing letters+digits with no spaces: eb0014,
    // 6xloYeolk9JBncc, a1b2c3d4... (real titles have spaces or
    // no digits).
    if (!t.contains(' ') && t.any { it.isDigit() } &&
        t.any { it.isLetter() }) return true
    if (junkTokenRegex.matches(t)) return true
    // Producer junk from PDF metadata.
    if (listOf("microsoft word", "adobe", "pdfdrive", "z-lib",
            "zlibrary", "annas archive", "http", "www.")
            .any { low.contains(it) }) return true
    return false
}

/** Clean display title (v2.7.0): strip download-site prefixes /
 *  suffixes (PDFDrive, تحميل كتاب, z-lib...), bracket tags and
 *  hashes, then apply the known-name map so the same book
 *  always shows one proper name. Pure/JVM. */
private val bookFileExtensions = setOf(
    "pdf", "epub", "mobi", "azw", "azw3", "txt", "docx", "doc",
    "pptx", "ppt", "cbz", "cbr", "fb2", "djvu", "rtf", "odt")
private val cleanTitleMemo =
    java.util.concurrent.ConcurrentHashMap<String, String>()
fun cleanBookTitle(raw: String): String {
    // Grouping/classification re-clean the same titles on every
    // scan and regroup; the regex chain below was main-thread
    // lag in Library. Memoised (bounded) like cleanDisplayTitle.
    cleanTitleMemo[raw]?.let { return it }
    val cleaned = cleanBookTitleUncached(raw)
    if (cleanTitleMemo.size > 2048) cleanTitleMemo.clear()
    cleanTitleMemo[raw] = cleaned
    return cleaned
}

private fun cleanBookTitleUncached(raw: String): String {
    var t = raw.substringAfterLast('/').substringAfterLast('\\')
        .replace("%20", " ").replace('+', ' ')
    // Strip only a real file extension: substringBeforeLast('.')
    // ate "Dr. Jekyll" -> "Dr" and dotted titles whole.
    val ext = t.substringAfterLast('.', "")
    if (ext.lowercase() in bookFileExtensions)
        t = t.substringBeforeLast('.')
    // Filename separators are not title text:
    // "Atomic_Habits.by.James--Clear" -> words.
    t = t.replace('_', ' ')
        .replace(Regex("(?<=[A-Za-z])\\.(?=[A-Za-z])"), " ")
        .replace(Regex("\\s*--\\s*"), " - ")
        .trim()
    // Download copies: "6xloYeolk9JBncc (1).pdf" is the same
    // junk hash with a copy suffix — strip it BEFORE the
    // known-name lookup or يوتوبيا never matches (v2.7.1
    // trial screenshot). Same for " - Copy" / " (2)".
    t = t.replace(copySuffixRegex, "")
        .replace(copyWordRegex, "")
        .trim()
    // Known download filename (before any mangling).
    knownBookNames[t.lowercase().filter { it.isLetterOrDigit() }]
        ?.let { return it.first }
    // Bracketed site tags anywhere: [PDFDrive], (z-lib.org)...
    t = t.replace(bracketTagRegex, " ")
    t = t.replace(siteWordRegex, " ")
    // Arabic download prefixes: تحميل كتاب / تحميل رواية / تنزيل...
    t = t.replace(arabicPrefixRegex, "")
    t = t.replace(englishPrefixRegex, "")
    // "يوتوبيا - أحمد خالد توفيق" / "Atomic Habits - James Clear":
    // a known title before the dash is the title; the author half
    // must not make it a different (duplicate) book on the shelf.
    // (Checked before dashes are flattened below.)
    for (sep in listOf(" - ", " – ", " — ", " by ")) {
        val head = t.substringBefore(sep).trim()
        if (head.isNotBlank() && head != t)
            knownBookNames[normalizeBookTitle(head)]
                ?.let { return it.first }
    }
    t = t.replace('-', ' ')
    // Trailing format word: "فن اللامبالاه PDF.pdf" showed
    // "فن اللامبالاه PDF" — the format is never part of a
    // book's name (v2.7.1 trial).
    t = t.replace(formatSuffixRegex, "")
    t = t.replace(hashWordRegex, " ")
    t = t.replace(spacesRegex, " ").trim(' ', '-', '·', '(', ')', '[', ']')
    if (t.isBlank()) return "Untitled"
    // Canonical known name (ة/ه, hamza variants unified).
    knownBookNames[normalizeBookTitle(t)]?.let { return it.first }
    return t
}

/** Display title that NEVER shows a junk download filename
 *  (v2.7.1 trial: eb0014 / 6xloYeolk9JBncc visible on cards).
 *  Known books show their real name; unknown junk shows a plain
 *  generic label instead of the hash. Internal identity/grouping
 *  still uses the raw title, so distinct junk files never merge.
 *  Pure/JVM. */
internal fun cleanDisplayBookTitle(raw: String): String {
    val t = cleanBookTitle(raw)
    return if (isJunkBookTitle(t)) "Untitled book" else t
}

/** Short display name for cards/spines: cleaned, then cut at a
 *  word boundary with an ellipsis so a long download filename
 *  never clips mid-word or overlaps its neighbours. Pure/JVM. */
internal fun shortBookTitle(raw: String, maxChars: Int = 42): String {
    val t = cleanDisplayBookTitle(raw)
    if (t.length <= maxChars) return t
    val cut = t.take(maxChars).substringBeforeLast(' ')
        .trim(' ', '-', '·', ',', '(', '[')
    return (if (cut.length >= maxChars / 2) cut
        else t.take(maxChars - 1).trim()) + "…"
}

internal val BookItem.shortDisplayTitle: String
    get() = shortBookTitle(title)

/** The only title any Books UI may render for a library book. */
private val cleanTitleCache =
    java.util.concurrent.ConcurrentHashMap<String, String>()
internal val BookItem.cleanDisplayTitle: String
    get() = cleanTitleCache.getOrPut(title) {
        cleanDisplayBookTitle(title) }

/** Best display title from filename + embedded metadata: a
 *  junk filename loses to real metadata (EPUB dc:title / PDF
 *  /Title); a known book always shows its canonical name; a
 *  real filename beats junk metadata. Pure/JVM. */
internal fun displayBookTitle(fileTitle: String,
        metadataTitle: String = ""): String {
    val file = cleanBookTitle(fileTitle)
    val meta = metadataTitle.trim()
    if (!isJunkBookTitle(file)) return file
    if (meta.isNotBlank() && !isJunkBookTitle(meta))
        return cleanBookTitle(meta)
    return file
}

/** Author for a known book when nothing else provides one. */
internal fun knownBookAuthor(title: String): String =
    knownBookNames[normalizeBookTitle(title)]?.second ?: ""

/** Arabic-insensitive normalisation for title matching:
 *  diacritics/tatweel dropped, ة/ه and ي/ى unified, so
 *  "فنّ اللامبالاة" and "فن اللامبالاه" match the same book. */
internal fun normalizeBookTitle(raw: String): String =
    raw.lowercase()
        .replace(diacriticsRegex, "")
        .replace('ة', 'ه').replace('ى', 'ي')
        .replace('إ', 'ا').replace('أ', 'ا').replace('آ', 'ا')
        .replace(nonWordRegex, " ")
        .replace(spacesRegex, " ").trim()

/** True when the title is mostly Arabic script (RTL display). */
internal fun isArabicTitle(title: String): Boolean {
    var ar = 0; var letters = 0
    for (c in title) if (c.isLetter()) {
        letters++; if (c in '\u0600'..'\u06FF') ar++
    }
    return letters > 0 && ar * 2 >= letters
}

/** Split "Atomic Habits - James Clear" / "يوتوبيا - أحمد خالد
 *  توفيق" / "Dune by Frank Herbert" into title + author. The
 *  author half must look like a name (1-4 letter-only words, no
 *  digits), so "Summary - sec2" never invents an author. */
internal fun parseBookName(raw: String): Pair<String, String> {
    val base = raw.substringBeforeLast('.')
        .replace('_', ' ').trim()
    for (sep in listOf(" - ", " – ", " — ", " by ")) {
        val idx = base.lastIndexOf(sep, ignoreCase = true)
        if (idx <= 0) continue
        val title = base.substring(0, idx).trim()
        val author = base.substring(idx + sep.length).trim()
        val words = author.split(spacesRegex)
            .filter { it.isNotBlank() }
        if (title.isNotBlank() && words.size in 1..4 &&
            author.none { it.isDigit() } &&
            words.all { w -> w.all { it.isLetter() || it == '.' } })
            // cleanBookTitle strips only real extensions,
            // so "Dr. Jekyll" keeps its dot.
            return cleanBookTitle(title) to
                author.replace(spacesRegex, " ")
    }
    return cleanBookTitle(base) to ""
}

/** Study/document signals (English + Arabic). Beats every
 *  book signal except the user's manual move: a 200-page
 *  lecture pack is still Files. */
// Hoisted: hasStudySignal runs per book per regroup; building
// these lists/Regexes per call was measurable main-thread lag.
private val studyWords = listOf(
    "section", "lecture", "summary", "summaries", "troubleshooting",
    "term paper", "assignment", "practical", "revision", "worksheet",
    "homework", "quiz", "exam", "course", "university", "molecular genetics",
    "handwritten", "notes", "guide", "sheet", "study pack", "mlgn",
    "custom domain", "invoice", "receipt", "form", "email",
    "slides", "syllabus", "timetable", "lab report")
private val studyRegex = listOf(
    Regex("\\bsec\\b"), Regex("\\bsec\\d"),
    Regex("\\blec\\b"), Regex("\\blec\\d"),
    Regex("\\bpcr\\b"), Regex("\\bmust\\b"),
    Regex("\\blab\\b"), Regex("\\bcv\\b"),
    Regex("\\b[a-z]{2,4} ?\\d{3}\\b"), // course codes e.g. MLGN304
    Regex("[0-9a-f]{8,}"))              // hash-named downloads
private val studyPath = listOf("telegram", "whatsapp", "university",
    "lecture", "course", "study", "must/")
private val arabicStudy = listOf("محاضره", "ملخص", "مذكره", "امتحان",
    "اختبار", "واجب", "تكليف", "سكشن", "منهج", "مراجعه نهائيه",
    "بنك اسئله", "اسئله وامتحانات", "عملي", "جامعه")
internal fun hasStudySignal(title: String, path: String = ""): Boolean {
    val t = title.lowercase()
    val p = path.lowercase().replace('\\', '/')
    if (studyWords.any { t.contains(it) } ||
        studyRegex.any { it.containsMatchIn(t) } ||
        studyPath.any { p.contains(it) }) return true
    val nt = normalizeBookTitle(title)
    return arabicStudy.any { nt.contains(it) }
}

/** Well-known real books (Shehab's own shelf first): a title
 *  match is a book even before page probing, unless it arrived
 *  via a chat app or carries a study signal. Kept deliberately
 *  small — page count is the general signal, this only covers
 *  the books he actually named. */
private val knownBookTitles = setOf(
    "atomic habits", "العادات الذريه",
    "يوتوبيا", "utopia",
    "فن اللامبالاه",
    "the subtle art of not giving a f ck",
    "ارض زيكولا", "في قلبي انثي عبريه")

/** Books vs Files (v2.6.4, Shehab: "لسا متقسموش صح"; v2.6.9
 *  worker 17: Atomic Habits / يوتوبيا / فن اللامبالاة sat in
 *  Files). Order: manual move > study signals > EPUB / SeB
 *  download / book-or-ReadEra folder > author metadata >
 *  known title > LONG-FORM (a PDF of 80+ pages is a book
 *  wherever it lives; 40+ pages in Download/Documents/Books
 *  with a cover or real size is a book). A short or unknown
 *  ambiguous PDF still defaults to Files — never Books.
 *  Pure function (no Android types), unit-tested. */
fun isBookClassification(title: String, epub: Boolean, id: String,
                         path: String = "", author: String = "",
                         pages: Int = 0, sizeBytes: Long = 0L,
                         hasCover: Boolean = false,
                         manual: Boolean? = null): Boolean {
    if (manual != null) return manual
    if (epub) return true
    val p = path.lowercase().replace('\\', '/')
    if (hasStudySignal(title, path)) return false
    if (id.startsWith("file:")) return true // downloaded via SeB Books
    if (id.startsWith("uri:")) return true  // explicitly imported
    val bookFolders = listOf("/books/", "books/", "/ebooks/", "ebooks/",
        "ebook/", "/library/", "novels/", "kindle/",
        "readera", "moon reader", "librera", "koreader")
    if (bookFolders.any { p.contains(it) }) return true
    if (author.isNotBlank() &&
        author.lowercase() !in setOf("unknown", "admin", "user"))
        return true
    val chatPath = p.contains("telegram") || p.contains("whatsapp")
    if (!chatPath && normalizeBookTitle(title) in knownBookTitles)
        return true
    // Long-form: real books are long; lectures/summaries were
    // already excluded above, however many pages they run.
    if (pages >= 80) return true
    val downloadish = listOf("download", "documents", "document",
        "books", "ebooks").any { p.contains(it) }
    if (pages >= 40 && downloadish &&
        (hasCover || sizeBytes >= 1_000_000L)) return true
    if (pages >= 40 && sizeBytes >= 3_000_000L) return true
    return false // ambiguous short/unknown PDF -> Files
}

fun isBookItem(b: BookItem): Boolean = b.manualBook ?:
    (b.forceBook || isBookClassification(b.title, b.epub, b.id,
        b.path, b.author, pages = b.pages, sizeBytes = b.sizeBytes,
        hasCover = b.pages > 0))

/** Downloaded formats Books Home collects under My books. */
internal val bookHomeFormats = setOf("epub", "pdf", "pptx", "ppt",
    "docx", "doc", "txt", "md", "rtf", "odt", "odp", "xls",
    "xlsx", "csv")

internal fun bookFormatOf(name: String, mime: String = ""): String {
    val ext = name.substringBefore('?').substringAfterLast('.', "")
        .lowercase()
    if (ext in bookHomeFormats) return ext
    val m = mime.lowercase()
    return when {
        m == "application/epub+zip" -> "epub"
        m == "application/pdf" -> "pdf"
        m.contains("presentation") -> "pptx"
        m.contains("wordprocessing") -> "docx"
        m == "application/msword" -> "doc"
        m.startsWith("text/") -> "txt"
        else -> ext
    }
}

enum class BookFileKind(val label: String) {
    BOOK("Book"), PDF("PDF"), PPTX("PPTX"), FILE("File")
}

/** Exact Books Home type: a real book stays Book even when its
 *  file is PDF; a non-book PDF is PDF; presentations are PPTX;
 *  every other downloaded document is File. Pure/JVM. */
internal fun bookFileKind(b: BookItem): BookFileKind {
    val fmt = b.format.ifBlank {
        bookFormatOf(b.path.ifBlank { b.title }) }
    return when {
        b.epub || fmt == "epub" -> BookFileKind.BOOK
        fmt == "pptx" || fmt == "ppt" -> BookFileKind.PPTX
        fmt == "pdf" && isBookItem(b) -> BookFileKind.BOOK
        fmt == "pdf" -> BookFileKind.PDF
        fmt.isNotBlank() -> BookFileKind.FILE
        isBookItem(b) -> BookFileKind.BOOK
        else -> BookFileKind.FILE
    }
}

/** Automatic shelf folder for My books. Manual shelves override
 *  this in BooksHomeData; otherwise title/path/author decide,
 *  with honest format fallbacks. Pure/JVM. */
internal fun bookCategoryFolder(b: BookItem): String {
    val raw = (b.title + " " + b.author + " " + b.path).lowercase()
    val norm = normalizeBookTitle(raw)
    fun has(vararg words: String) = words.any { word ->
        if (word.any { it in '\u0600'..'\u06FF' }) {
            // Arabic keywords must match whole words/phrases:
            // substring matching filed "معلومات عامة" (general
            // knowledge) under Science because معلومات contains
            // the letters of علوم.
            (" $norm ").contains(
                " ${normalizeBookTitle(word)} ")
        } else raw.contains(word) ||
            norm.contains(normalizeBookTitle(word)) }
    return when {
        has("english", "grammar", "vocabulary", "ielts", "toefl",
            "انجليزي", "إنجليزي", "لغة انجليزية") -> "English"
        has("science", "biology", "biotech", "chemistry", "physics",
            "genetics", "molecular", "microbial", "plant tissue",
            "biochemistry", "anatomy", "علوم", "احياء", "أحياء",
            "كيمياء", "فيزياء", "وراثة", "تقنية حيوية") -> "Science"
        has("lecture", "section", "summary", "assignment", "exam",
            "quiz", "course", "university", "محاضرة", "محاضره",
            "سكشن", "ملخص", "امتحان", "مذكرة", "مذكره") -> "Study"
        has("novel", "fiction", "story", "stories", "رواية",
            "روايه", "قصة", "قصه", "يوتوبيا", "زيكولا") ->
            "Novels & stories"
        has("habit", "productivity", "self development",
            "self-development", "mindset", "عادات", "تطوير الذات",
            "اللامبالاة", "اللامبالاه") -> "Self-development"
        has("general knowledge", "معلومات عامة", "معلومات عامه",
            "facts", "history", "تاريخ", "ثقافة", "ثقافه") ->
            "General knowledge"
        else -> when (bookFileKind(b)) {
            BookFileKind.PPTX -> "Presentations"
            BookFileKind.FILE -> "Files"
            else -> "General knowledge"
        }
    }
}

/** One book, possibly several copies on the phone (v2.7.0:
 *  يوتوبيا x3 showed three times). The shelf shows ONE entry
 *  per group with no copies badge (v2.7.1: "2 copies" on cards
 *  read as duplicates); long-press still lists every copy. */
data class BookGroup(val primary: BookItem,
                     val copies: List<BookItem>) {
    val key: String get() = bookGroupKey(primary)
    val title: String get() = primary.cleanDisplayTitle
}

/** Author key for grouping: junk/placeholder authors count as
 *  no author, so one copy probed as "Unknown" and another with
 *  the real author still group as ONE book. Pure/JVM. */
internal fun bookAuthorKey(author: String): String {
    val a = normalizeBookTitle(author)
    return if (a in setOf("", "unknown", "admin", "user",
            "untitled")) "" else a
}

/** Canonical known titles: copies group by title alone, even
 *  when metadata authors disagree between files. */
private val knownCanonicalTitles: Set<String> =
    knownBookNames.values.map { normalizeBookTitle(it.first) }
        .toSet()

/** Copy-group kind: BOOK vs PDF is only how one readable copy
 *  classified (author metadata/pages), so copies of the same
 *  book must group across that line; a PPTX or a File with the
 *  same title stays its own My-books entry. Pure/JVM. */
internal fun bookGroupKindKey(b: BookItem): String =
    when (bookFileKind(b)) {
        BookFileKind.BOOK, BookFileKind.PDF -> "READ"
        BookFileKind.PPTX -> "PPTX"
        BookFileKind.FILE -> "FILE"
    }

/** Group identity: normalised canonical title, split by author
 *  only when both sides name different authors. Pure/JVM. */
internal fun bookGroupKey(b: BookItem): String {
    val titleKey = bookGroupKindKey(b) + ":" +
        normalizeBookTitle(cleanBookTitle(b.title))
    val authorKey = if (titleKey.substringAfter(':') in knownCanonicalTitles) ""
        else bookAuthorKey(b.author)
    return titleKey + "|" + authorKey
}

/** Group copies of the same book. Primary copy = the one to
 *  open: present over missing, preferred id first, then the
 *  copy with pages/progress-sized file, newest last tiebreak.
 *  Order of first appearance preserved. Pure/JVM. */
internal fun groupBookCopies(items: List<BookItem>,
        preferred: Map<String, String> = emptyMap(),
        progressOf: (BookItem) -> Int = { 0 }): List<BookGroup> {
    // O(n): index groups by title once. The old keys.firstOrNull
    // scan recomputed author/title normalisation per comparison
    // and froze Books with hundreds of PDFs.
    val byKey = linkedMapOf<String, MutableList<BookItem>>()
    val keysByTitle = mutableMapOf<String, MutableList<String>>()
    for (b in items) {
        val titleKey = bookGroupKindKey(b) + ":" +
            normalizeBookTitle(cleanBookTitle(b.title))
        val authorKey = bookAuthorKey(b.author)
        val existing = keysByTitle[titleKey]?.firstOrNull { k ->
            titleKey.substringAfter(':') in knownCanonicalTitles ||
                k.substringAfter('|').isBlank() ||
                authorKey.isBlank() ||
                k.substringAfter('|') == authorKey }
        val key = existing ?: (titleKey + "|" +
            if (titleKey.substringAfter(':') in knownCanonicalTitles) "" else authorKey)
        if (existing == null)
            keysByTitle.getOrPut(titleKey) { mutableListOf() } += key
        byKey.getOrPut(key) { mutableListOf() } += b
    }
    val preferredIds = preferred.values.toSet()
    // progressOf hits SharedPreferences; a sort comparator calls
    // it O(n log n) times per group. Read each copy once.
    val progressMemo = HashMap<String, Int>()
    fun progress(it: BookItem) =
        progressMemo.getOrPut(it.id) { progressOf(it) }
    return byKey.values.map { copies ->
        val prefId = preferred[bookGroupKey(copies.first())]
            ?: copies.firstOrNull { it.id in preferredIds }?.id
        val primary = copies.sortedWith(
            compareByDescending<BookItem> { it.id == prefId }
                .thenBy { it.missing }
                .thenByDescending { progress(it) }
                .thenByDescending { it.pages }
                .thenByDescending { it.sizeBytes }
                .thenByDescending { it.dateAdded }).first()
        BookGroup(primary, copies.sortedByDescending {
            it.id == primary.id })
    }
}

data class CatalogBook(val id: Int, val title: String, val author: String,
                       val cover: String, val epubUrl: String,
                       val subjects: String, val downloads: Int,
                       val language: String = "en")

object BooksStore {
    fun prefs(ctx: Context) = ctx.getSharedPreferences("seb_books", Context.MODE_PRIVATE)
    fun page(ctx: Context, id: String) = prefs(ctx).getInt("page:$id", 0)
    fun pages(ctx: Context, id: String) = prefs(ctx).getInt("pages:$id", 0)
    fun savePage(ctx: Context, id: String, page: Int, pages: Int) =
        prefs(ctx).edit().putInt("page:$id", page).putInt("pages:$id", pages)
            .putLong("at:$id", System.currentTimeMillis()).apply()
    fun lastAt(ctx: Context, id: String) = prefs(ctx).getLong("at:$id", 0L)
    fun bookmarks(ctx: Context, id: String): Set<Int> =
        (prefs(ctx).getString("bm:$id", "") ?: "").split(",")
            .mapNotNull { it.toIntOrNull() }.toSet()
    fun toggleBookmark(ctx: Context, id: String, page: Int) {
        val cur = bookmarks(ctx, id).toMutableSet()
        if (!cur.add(page)) cur.remove(page)
        prefs(ctx).edit().putString("bm:$id", cur.sorted().joinToString(",")).apply()
    }
    fun progress(ctx: Context, id: String): Int {
        val p = pages(ctx, id); if (p <= 0) return 0
        return ((page(ctx, id) + 1) * 100 / p).coerceIn(0, 100)
    }
    // Highlights + notes (v2.6.5): "page\tword\tnote" lines.
    data class Highlight(val page: Int, val word: String, val note: String)
    fun highlights(ctx: Context, id: String): List<Highlight> =
        (prefs(ctx).getString("hl:$id", "") ?: "").lines()
            .mapNotNull { line ->
                val parts = line.split("\t")
                if (parts.size < 2) null else Highlight(
                    parts[0].toIntOrNull() ?: return@mapNotNull null,
                    parts[1], parts.getOrNull(2) ?: "")
            }
    fun addHighlight(ctx: Context, id: String, h: Highlight) {
        val cur = highlights(ctx, id)
            .filterNot { it.page == h.page &&
                it.word.equals(h.word, true) } + h
        prefs(ctx).edit().putString("hl:$id", cur.joinToString("\n") {
            "${it.page}\t${it.word.replace("\t", " ")}\t" +
                it.note.replace("\n", " ").replace("\t", " ")
        }).apply()
    }
    /** One-time v2.7.0 pagination-density change: bookmarks
     *  and highlights move by book fraction, like resume,
     *  instead of pointing at the old page numbers. */
    fun remapPages(ctx: Context, id: String,
            oldPages: Int, newPages: Int) {
        if (newPages <= 0) return
        val bm = bookmarks(ctx, id)
            .map { remapBookPage(it, oldPages, newPages) }
            .toSet()
        val hl = highlights(ctx, id).map {
            it.copy(page = remapBookPage(it.page, oldPages,
                newPages)) }
        prefs(ctx).edit()
            .putString("bm:$id", bm.sorted().joinToString(","))
            .putString("hl:$id", hl.joinToString("\n") {
                "${it.page}\t${it.word.replace("\t", " ")}\t" +
                    it.note.replace("\n", " ").replace("\t", " ")
            }).apply()
    }
    // Reading stats + daily goal.
    private fun todayKey() = java.text.SimpleDateFormat(
        "yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())
    fun addReadingSeconds(ctx: Context, sec: Long) {
        if (sec <= 0) return
        val p = prefs(ctx)
        p.edit()
            .putLong("read_total_sec",
                p.getLong("read_total_sec", 0) + sec)
            .putLong("read_day_sec:" + todayKey(),
                p.getLong("read_day_sec:" + todayKey(), 0) + sec)
            .apply()
    }
    fun todayMinutes(ctx: Context): Int =
        (prefs(ctx).getLong("read_day_sec:" + todayKey(), 0) / 60).toInt()
    fun totalMinutes(ctx: Context): Int =
        (prefs(ctx).getLong("read_total_sec", 0) / 60).toInt()
    fun dailyGoal(ctx: Context): Int =
        prefs(ctx).getInt("daily_goal_min", 30)
    fun setDailyGoal(ctx: Context, min: Int) =
        prefs(ctx).edit().putInt("daily_goal_min", min).apply()
    /** Copy reading state from an old id to the stable id a
     *  recovered book now carries (MediaStore reindex / file
     *  moved changes ms:<id>). Never overwrites existing state
     *  on the target, never deletes the source. */
    /** Manual Move to Books/Files, remembered by id AND by
     *  fingerprint (survives MediaStore reindex / file move). */
    fun setManual(ctx: Context, book: BookItem, toBooks: Boolean) {
        prefs(ctx).edit()
            .putBoolean("manual:" + book.id, toBooks)
            .putBoolean("manualfp:" + bookFingerprint(
                book.title, book.epub, book.sizeBytes), toBooks)
            .apply()
    }
    fun manualFor(ctx: Context, book: BookItem): Boolean? {
        val p = prefs(ctx)
        if (p.contains("manual:" + book.id))
            return p.getBoolean("manual:" + book.id, false)
        val fp = "manualfp:" + bookFingerprint(
            book.title, book.epub, book.sizeBytes)
        if (p.contains(fp)) return p.getBoolean(fp, false)
        return null
    }
    /** All remembered manual moves, loaded once per scan. */
    fun manualMaps(ctx: Context):
            Pair<Map<String, Boolean>, Map<String, Boolean>> {
        val byId = mutableMapOf<String, Boolean>()
        val byFp = mutableMapOf<String, Boolean>()
        for ((k, v) in prefs(ctx).all) {
            if (v !is Boolean) continue
            when {
                k.startsWith("manualfp:") ->
                    byFp[k.removePrefix("manualfp:")] = v
                k.startsWith("manual:") ->
                    byId[k.removePrefix("manual:")] = v
            }
        }
        return byId to byFp
    }
    // ---- v2.7.0 long-press controls: rename / favourite /
    // remove-from-library / preferred copy. All remembered by
    // id AND by URI hash (survives MediaStore reindex); the
    // file itself is never renamed, moved or deleted. ----
    // SHA-256 per book per regroup/decorate (fav/hidden/rename
    // fallback keys) was pure main-thread waste; cache by URI.
    private val uriKeyCache =
        java.util.concurrent.ConcurrentHashMap<String, String>()
    private fun uriKey(book: BookItem): String {
        val uri = book.uri.toString()
        uriKeyCache[uri]?.let { return it }
        val key = SecureStore.sha256Hex(uri).take(24)
        if (uriKeyCache.size > 2048) uriKeyCache.clear()
        uriKeyCache[uri] = key
        return key
    }
    fun setRename(ctx: Context, book: BookItem, title: String) {
        val e = prefs(ctx).edit()
        if (title.isBlank()) e.remove("rename:" + book.id)
            .remove("renameuri:" + uriKey(book))
        else e.putString("rename:" + book.id, title.trim())
            .putString("renameuri:" + uriKey(book), title.trim())
        e.apply()
    }
    fun renameFor(ctx: Context, book: BookItem): String? =
        prefs(ctx).getString("rename:" + book.id, null)
            ?: prefs(ctx).getString("renameuri:" + uriKey(book), null)
    fun setFavorite(ctx: Context, book: BookItem, fav: Boolean) {
        prefs(ctx).edit().putBoolean("fav:" + book.id, fav)
            .putBoolean("favuri:" + uriKey(book), fav).apply()
    }
    fun isFavorite(ctx: Context, book: BookItem): Boolean {
        val p = prefs(ctx)
        if (p.contains("fav:" + book.id))
            return p.getBoolean("fav:" + book.id, false)
        return p.getBoolean("favuri:" + uriKey(book), false)
    }
    /** Remove from SeB library only — file stays on the phone,
     *  index entry stays, Undo/restore brings it back. */
    fun setHidden(ctx: Context, book: BookItem, hidden: Boolean) {
        prefs(ctx).edit().putBoolean("hidden:" + book.id, hidden)
            .putBoolean("hiddenuri:" + uriKey(book), hidden).apply()
    }
    fun isHidden(ctx: Context, book: BookItem): Boolean {
        val p = prefs(ctx)
        if (p.contains("hidden:" + book.id))
            return p.getBoolean("hidden:" + book.id, false)
        return p.getBoolean("hiddenuri:" + uriKey(book), false)
    }
    fun setPreferredCopy(ctx: Context, groupKey: String,
            book: BookItem) {
        prefs(ctx).edit()
            .putString("prefcopy:" + groupKey, book.id).apply()
    }
    fun preferredCopies(ctx: Context): Map<String, String> =
        prefs(ctx).all.entries
            .filter { it.key.startsWith("prefcopy:") &&
                it.value is String }
            .associate { it.key.removePrefix("prefcopy:") to
                it.value as String }
    /** Reset reading progress (page + last-read). Bookmarks and
     *  highlights are kept. */
    fun resetProgress(ctx: Context, id: String) {
        prefs(ctx).edit().remove("page:$id").remove("at:$id")
            .apply()
    }
    /** Apply rename + hidden + known-author to a scanned list:
     *  the single place display state is layered over the
     *  index, so cached and fresh lists agree. */
    fun decorate(ctx: Context, items: List<BookItem>):
            List<BookItem> = items.filterNot { isHidden(ctx, it) }
        .map { b ->
            val renamed = renameFor(ctx, b)
            b.copy(
                title = renamed ?: cleanBookTitle(b.title),
                author = b.author.ifBlank {
                    knownBookAuthor(renamed ?: b.title) })
        }

    // Imported books/folders (ReadEra -> SeB): URIs only, the
    // files themselves are never moved, copied or deleted.
    fun importedUris(ctx: Context): Map<String, Long> =
        (prefs(ctx).getStringSet("import_uris", emptySet())
            ?: emptySet()).mapNotNull { e ->
            val parts = e.split("\n")
            if (parts.size < 2) null
            else parts[0] to (parts[1].toLongOrNull() ?: 0L)
        }.toMap()
    fun addImportedUri(ctx: Context, uri: String) {
        val cur = importedUris(ctx).toMutableMap()
        if (uri !in cur) cur[uri] = System.currentTimeMillis()
        prefs(ctx).edit().putStringSet("import_uris",
            cur.map { it.key + "\n" + it.value }.toSet()).apply()
    }
    fun importedTrees(ctx: Context): Set<String> =
        prefs(ctx).getStringSet("import_trees", emptySet())
            ?: emptySet()
    fun addImportedTree(ctx: Context, uri: String) {
        prefs(ctx).edit().putStringSet("import_trees",
            importedTrees(ctx) + uri).apply()
    }

    fun migrateProgress(ctx: Context, fromId: String, toId: String) {
        if (fromId == toId || fromId.isBlank() || toId.isBlank()) return
        val p = prefs(ctx)
        if (p.getInt("page:$toId", 0) > 0 ||
            p.getLong("at:$toId", 0L) > 0L) return
        if (p.getInt("page:$fromId", 0) <= 0 &&
            p.getLong("at:$fromId", 0L) <= 0L &&
            p.getString("bm:$fromId", "").isNullOrBlank() &&
            p.getString("hl:$fromId", "").isNullOrBlank()) return
        p.edit()
            .putInt("page:$toId", p.getInt("page:$fromId", 0))
            .putInt("pages:$toId", p.getInt("pages:$fromId", 0))
            .putLong("at:$toId", p.getLong("at:$fromId", 0L))
            .putString("bm:$toId", p.getString("bm:$fromId", ""))
            .putString("hl:$toId", p.getString("hl:$fromId", ""))
            .apply()
    }
}

/* ---- Durable book index (v2.6.9, Shehab 21:59: "Books hung +
 * his book disappeared") ----
 * ROOT CAUSE: there was NO index. The library was exactly one
 * live MediaStore.Files query (+ filesDir/books top level),
 * replaced wholesale on every scan, errors swallowed by
 * runCatching. On Android 13+ the app holds READ_MEDIA_VIDEO
 * only, so other apps' EPUB/PDFs can drop out of MediaStore.
 * Files visibility at any time (permission/model change,
 * reindex, .nomedia, file moved into a subfolder); a transient
 * empty/failed scan then erased the whole list, and progress
 * keyed by the unstable ms:<MediaStore id> was orphaned.
 * FIX: a persistent index merged with every scan. A scan can
 * add/update/recover entries; it can NEVER remove one. */
data class BookIndexEntry(val id: String, val title: String,
    val author: String, val uri: String, val epub: Boolean,
    val sizeBytes: Long, val dateAdded: Long, val path: String,
    val book: Boolean, val missing: Boolean = false,
    val pages: Int = 0, val manual: Boolean? = null,
    val format: String = "")

/** Identity that survives a MediaStore reindex / file move:
 *  normalised title + format + exact size. */
internal fun bookFingerprint(title: String, epub: Boolean,
        sizeBytes: Long): String =
    title.lowercase().filter { it.isLetterOrDigit() } +
        "|" + (if (epub) "epub" else "pdf") + "|" + sizeBytes

/** Union of the saved index and a fresh scan. Scanned entries
 *  win for uri/path, but adopt the indexed id (so page:/
 *  progress/bookmarks survive) and keep book=true once a book.
 *  Indexed entries the scan cannot see are KEPT, flagged
 *  missing — a scan never deletes book data. Pure/JVM. */
internal fun mergeBookIndex(indexed: List<BookIndexEntry>,
        scanned: List<BookIndexEntry>): List<BookIndexEntry> {
    val byId = indexed.associateBy { it.id }
    val byPrint = indexed.groupBy {
        bookFingerprint(it.title, it.epub, it.sizeBytes) }
    val matched = mutableSetOf<String>()
    val out = mutableListOf<BookIndexEntry>()
    // v2.7.0 copies: the same FILE seen via MediaStore + walk +
    // import collapses (same uri, or same filename+size+title),
    // but real copies (يوتوبيا x3, different files) all survive
    // so the shelf can group them with a copies count.
    val seenFiles = mutableSetOf<String>()
    for (s in scanned) {
        val print = bookFingerprint(s.title, s.epub, s.sizeBytes)
        // v2.7.1 (audit): dedupe only the SAME file — same uri, or
        // same parent-folder/filename + size (MediaStore relative
        // path vs filesystem walk of one file). Filename+size+title
        // alone collapsed real same-name copies in different
        // folders into one.
        val tail = s.path.replace('\\', '/').trim('/')
            .split('/').takeLast(2).joinToString("/")
            .lowercase()
        val fileKey = s.uri
        val tailKey = if (s.sizeBytes > 0 && tail.contains('/'))
            "tail:$tail|${s.sizeBytes}" else ""
        if ((fileKey.isNotBlank() && fileKey in seenFiles) ||
            (tailKey.isNotBlank() && tailKey in seenFiles)) continue
        if (fileKey.isNotBlank()) seenFiles += fileKey
        if (tailKey.isNotBlank()) seenFiles += tailKey
        val old = byId[s.id]?.takeIf { it.id !in matched }
            ?: byPrint[print]?.firstOrNull { it.id !in matched }
            // Size unknown on one side: title+format match only
            // when it is unambiguous in the index.
            ?: if (s.sizeBytes <= 0) indexed.filter {
                    it.epub == s.epub && it.id !in matched &&
                    bookFingerprint(it.title, it.epub, 0) ==
                        bookFingerprint(s.title, s.epub, 0) }
                .singleOrNull() else null
        if (old != null) matched += old.id
        // Reclassification: the fresh scan's verdict applies
        // (Atomic Habits moves Files -> Books) under the OLD id,
        // so progress/bookmarks/notes are untouched. A book is
        // never auto-demoted (book data never disappears) and a
        // manual move beats both sides.
        val manual = s.manual ?: old?.manual
        out += s.copy(id = old?.id ?: s.id,
            author = s.author.ifBlank { old?.author ?: "" },
            pages = maxOf(s.pages, old?.pages ?: 0),
            manual = manual,
            book = manual ?: (s.book || old?.book == true),
            missing = false)
    }
    for (old in indexed) if (old.id !in matched)
        out += old.copy(missing = true)
    return out.sortedByDescending { it.dateAdded }
}

/** Never write an empty index over a non-empty one. */
internal fun shouldWriteBookIndex(oldCount: Int, newCount: Int) =
    newCount > 0 || oldCount == 0

private fun b64(s: String): String = java.util.Base64
    .getUrlEncoder().withoutPadding()
    .encodeToString(s.toByteArray(Charsets.UTF_8))
private fun unb64(s: String): String = String(
    java.util.Base64.getUrlDecoder().decode(s), Charsets.UTF_8)

internal fun encodeBookIndex(entries: List<BookIndexEntry>): String =
    buildString {
        appendLine("SEBBOOKS1")
        for (e in entries) appendLine(listOf(b64(e.id), b64(e.title),
            b64(e.author), b64(e.uri), if (e.epub) "1" else "0",
            e.sizeBytes.toString(), e.dateAdded.toString(),
            b64(e.path), if (e.book) "1" else "0",
            if (e.missing) "1" else "0",
            e.pages.toString(),
            when (e.manual) { true -> "1"; false -> "0"; null -> "-" },
            b64(e.format)
            ).joinToString("\t"))
    }

internal fun decodeBookIndex(raw: String): List<BookIndexEntry> {
    val lines = raw.lines()
    if (lines.firstOrNull()?.trim() != "SEBBOOKS1") return emptyList()
    return lines.drop(1).mapNotNull { line ->
        runCatching {
            val f = line.split("\t"); if (f.size < 10) return@runCatching null
            BookIndexEntry(unb64(f[0]), unb64(f[1]), unb64(f[2]),
                unb64(f[3]), f[4] == "1", f[5].toLongOrNull() ?: 0L,
                f[6].toLongOrNull() ?: 0L, unb64(f[7]), f[8] == "1",
                f[9] == "1",
                pages = f.getOrNull(10)?.toIntOrNull() ?: 0,
                manual = when (f.getOrNull(11)) {
                    "1" -> true; "0" -> false; else -> null },
                format = f.getOrNull(12)?.let {
                    runCatching { unb64(it) }.getOrDefault("") } ?: "")
        }.getOrNull()
    }.filter { it.id.isNotBlank() && it.uri.isNotBlank() }
}

internal fun loadBookIndex(file: File): List<BookIndexEntry> {
    val main = runCatching { decodeBookIndex(file.readText()) }
        .getOrDefault(emptyList())
    if (main.isNotEmpty()) return main
    // Main copy torn/corrupt/empty: fall back to the backup.
    return runCatching {
        decodeBookIndex(File(file.path + ".bak").readText())
    }.getOrDefault(emptyList())
}

/** Transactional write: temp file -> backup copy of the old
 *  index -> rename over it. Refuses empty-over-non-empty. */
internal fun writeBookIndex(file: File,
        entries: List<BookIndexEntry>): Boolean = runCatching {
    val old = loadBookIndex(file)
    if (!shouldWriteBookIndex(old.size, entries.size)) return false
    file.parentFile?.mkdirs()
    val tmp = File(file.path + ".tmp")
    tmp.writeText(encodeBookIndex(entries))
    if (file.exists() && file.length() > 0)
        runCatching { file.copyTo(File(file.path + ".bak"),
            overwrite = true) }
    if (!tmp.renameTo(file)) {
        // Some filesystems refuse rename-over: the .bak above
        // still holds the previous index if this goes wrong.
        if (file.exists() && !file.delete()) return false
        if (!tmp.renameTo(file)) return false
    }
    true
}.getOrDefault(false)

private fun BookItem.toIndexEntry() = BookIndexEntry(id, title,
    author, uri.toString(), epub, sizeBytes, dateAdded, path,
    isBookItem(this), missing, pages = pages, manual = manualBook,
    format = format.ifBlank { bookFormatOf(path.ifBlank { title }) })
private fun BookIndexEntry.toBookItem() = BookItem(id, title,
    author, Uri.parse(uri), epub, sizeBytes, dateAdded, path = path,
    missing = missing, forceBook = book, pages = pages,
    manualBook = manual, format = format)


/* ---- Import (ReadEra -> SeB) + bounded metadata probing ----
 * Import records URIs only: files stay exactly where they are,
 * nothing is moved, copied or deleted. Picker grants are made
 * persistable where Android allows; share grants that cannot
 * persist keep their index entry + progress and flag missing
 * if access later lapses. */

private fun queryNameSize(ctx: Context, uri: Uri): Pair<String, Long> {
    var name = uri.lastPathSegment ?: "Book"
    var size = 0L
    runCatching {
        ctx.contentResolver.query(uri,
            arrayOf(OpenableColumns.DISPLAY_NAME,
                OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                c.getString(0)?.takeIf { it.isNotBlank() }?.let { name = it }
                size = runCatching { c.getLong(1) }.getOrDefault(0L)
            }
        }
    }
    return name to size
}

private fun importId(uri: Uri): String =
    "uri:" + SecureStore.sha256Hex(uri.toString()).take(24)

/** Books the user explicitly imported one by one (picker or
 *  Share/Open-with). Manual Books, in place. */
internal fun importedBookItems(ctx: Context): List<BookItem> =
    BooksStore.importedUris(ctx).mapNotNull { (uriStr, ts) ->
        runCatching {
            val uri = Uri.parse(uriStr)
            val (name, size) = queryNameSize(ctx, uri)
            val mime = runCatching { ctx.contentResolver.getType(uri) }
                .getOrNull() ?: ""
            val format = bookFormatOf(name, mime)
            val epub = format == "epub"
            if (format !in bookHomeFormats) return@mapNotNull null
            val (title, author) = parseBookName(name)
            BookItem(importId(uri), title, author, uri, epub, size,
                if (ts > 0) ts else System.currentTimeMillis(),
                path = name, manualBook = true, format = format)
        }.getOrNull()
    }

/** Bounded walk of an imported folder tree (DocumentsContract,
 *  no extra dependency). Classification still applies per file,
 *  so a folder of lectures lands in Files, novels in Books. */
internal fun treeBookItems(ctx: Context, treeUri: Uri): List<BookItem> {
    val out = mutableListOf<BookItem>()
    var visited = 0
    val rootName = runCatching {
        val docUri = DocumentsContract.buildDocumentUriUsingTree(
            treeUri, DocumentsContract.getTreeDocumentId(treeUri))
        ctx.contentResolver.query(docUri,
            arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
            null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null }
    }.getOrNull() ?: "Imported folder"
    fun walk(docId: String, folderPath: String, depth: Int) {
        if (depth > 6 || visited > 2000) return
        val rows = mutableListOf<Array<String?>>()
        runCatching {
            val children = DocumentsContract
                .buildChildDocumentsUriUsingTree(treeUri, docId)
            ctx.contentResolver.query(children, arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
                DocumentsContract.Document.COLUMN_SIZE,
                DocumentsContract.Document.COLUMN_LAST_MODIFIED),
                null, null, null)?.use { c ->
                while (c.moveToNext() && rows.size < 2000) rows +=
                    arrayOf(c.getString(0), c.getString(1),
                        c.getString(2),
                        runCatching { c.getLong(3).toString() }
                            .getOrNull(),
                        runCatching { c.getLong(4).toString() }
                            .getOrNull())
            }
        }
        for (r in rows) {
            if (++visited > 2000) return
            val id = r[0] ?: continue
            val name = r[1] ?: continue
            val mime = r[2] ?: ""
            if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                walk(id, "$folderPath/$name", depth + 1); continue
            }
            val format = bookFormatOf(name, mime)
            val epub = format == "epub"
            if (format !in bookHomeFormats) continue
            val docUri = DocumentsContract
                .buildDocumentUriUsingTree(treeUri, id)
            val (title, author) = parseBookName(name)
            out += BookItem(importId(docUri), title, author, docUri,
                epub, r[3]?.toLongOrNull() ?: 0L,
                r[4]?.toLongOrNull() ?: 0L,
                path = "$folderPath/$name", format = format)
        }
    }
    runCatching {
        walk(DocumentsContract.getTreeDocumentId(treeUri), rootName, 0) }
    return out
}

/** Merge imported items into the durable index right away, so
 *  a share-import is in Books even before the next full scan. */
private fun refreshIndexFromImports(ctx: Context) {
    runCatching {
        val items = importedBookItems(ctx) +
            BooksStore.importedTrees(ctx).flatMap {
                treeBookItems(ctx, Uri.parse(it)) }
        if (items.isEmpty()) return
        val indexFile = File(ctx.filesDir, "books_index.tsv")
        val merged = mergeBookIndex(loadBookIndex(indexFile),
            items.map { it.toIndexEntry() })
        writeBookIndex(indexFile, merged)
    }
}

/** Import picked/shared book files in place. Returns count. */
fun importBookUris(ctx: Context, uris: List<Uri>): Int {
    var n = 0
    for (uri in uris) runCatching {
        runCatching {
            ctx.contentResolver.takePersistableUriPermission(uri,
                android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        BooksStore.addImportedUri(ctx, uri.toString()); n++
    }
    if (n > 0) refreshIndexFromImports(ctx)
    return n
}

/** Import a whole folder (e.g. ReadEra's Books folder) in
 *  place; rescans keep finding new books added to it.
 *  Returns how many PDF/EPUB files it holds now. */
fun importBookTree(ctx: Context, treeUri: Uri): Int {
    runCatching {
        ctx.contentResolver.takePersistableUriPermission(treeUri,
            android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    BooksStore.addImportedTree(ctx, treeUri.toString())
    val count = treeBookItems(ctx, treeUri).size
    refreshIndexFromImports(ctx)
    return count
}

/** PDF /Author from the trailer (bounded tail read). Junk
 *  authors (Word/Adobe/URLs) are rejected — no author is
 *  better than a fake one flipping classification. */
private fun pdfAuthor(ctx: Context, uri: Uri): String {
    val tail = ctx.contentResolver.openInputStream(uri)?.use { ins ->
        val len = runCatching {
            ctx.contentResolver.openAssetFileDescriptor(uri, "r")
                ?.use { it.length } }.getOrNull() ?: -1L
        if (len > 131_072L) {
            var toSkip = len - 131_072L
            while (toSkip > 0) {
                val skipped = ins.skip(toSkip)
                if (skipped <= 0) break
                toSkip -= skipped
            }
        }
        SafePaths.readCapped(ins, 131_072)
    } ?: return ""
    val text = String(tail, Charsets.ISO_8859_1)
    val m = Regex("/Author\\s*\\(([^)]{1,120})\\)")
        .findAll(text).lastOrNull() ?: return ""
    var raw = m.groupValues[1]
        .replace("\\(", "(").replace("\\)", ")")
        .replace("\\\\", "\\")
    if (raw.startsWith("\u00FE\u00FF")) { // UTF-16BE with BOM
        val bytes = raw.toByteArray(Charsets.ISO_8859_1)
        raw = runCatching { String(bytes, 2, bytes.size - 2,
            Charsets.UTF_16BE) }.getOrDefault("")
    }
    val author = raw.trim()
    val low = author.lowercase()
    if (author.length !in 2..60 || author.any { it.isDigit() } ||
        listOf("microsoft", "word", "adobe", "http", "@", "unknown",
            "admin", "pdf", "creator", "producer")
            .any { low.contains(it) }) return ""
    return author
}

/** PDF /Title from the trailer (bounded tail read), junk
 *  producer titles rejected. */
private fun pdfTitle(ctx: Context, uri: Uri): String {
    val tail = ctx.contentResolver.openInputStream(uri)?.use { ins ->
        val len = runCatching {
            ctx.contentResolver.openAssetFileDescriptor(uri, "r")
                ?.use { it.length } }.getOrNull() ?: -1L
        if (len > 131_072L) {
            var toSkip = len - 131_072L
            while (toSkip > 0) {
                val skipped = ins.skip(toSkip)
                if (skipped <= 0) break
                toSkip -= skipped
            }
        }
        SafePaths.readCapped(ins, 131_072)
    } ?: return ""
    val text = String(tail, Charsets.ISO_8859_1)
    val m = Regex("/Title\\s*\\(([^)]{1,200})\\)")
        .findAll(text).lastOrNull() ?: return ""
    var raw = m.groupValues[1]
        .replace("\\(", "(").replace("\\)", ")")
        .replace("\\\\", "\\")
    if (raw.startsWith("\u00FE\u00FF")) {
        val bytes = raw.toByteArray(Charsets.ISO_8859_1)
        raw = runCatching { String(bytes, 2, bytes.size - 2,
            Charsets.UTF_16BE) }.getOrDefault("")
    }
    val title = raw.trim()
    return if (isJunkBookTitle(title)) "" else title
}

/** Bounded PDF probe: page count (the long-form signal) +
 *  author + metadata title. Never throws, never reads the
 *  whole file. */
private fun probePdf(ctx: Context, uri: Uri):
        Triple<Int, String, String> =
    runCatching {
        var pages = 0
        runCatching {
            ctx.contentResolver.openFileDescriptor(uri, "r")?.use { fd ->
                android.graphics.pdf.PdfRenderer(fd).use {
                    pages = it.pageCount }
            }
        }
        Triple(pages,
            runCatching { pdfAuthor(ctx, uri) }.getOrDefault(""),
            runCatching { pdfTitle(ctx, uri) }.getOrDefault(""))
    }.getOrDefault(Triple(0, "", ""))

/** Bounded EPUB metadata probe: OPF dc:title / dc:creator. */
private fun probeEpubMeta(ctx: Context, uri: Uri): Pair<String, String> =
    runCatching {
        var title = ""; var author = ""
        ctx.contentResolver.openInputStream(uri)?.use { ins ->
            ZipInputStream(ins).use { zip ->
                var e = zip.nextEntry; var seen = 0
                while (e != null && seen++ < 400 &&
                        (title.isBlank() || author.isBlank())) {
                    if (e.name.lowercase().endsWith(".opf")) {
                        val bytes = SafePaths.readCapped(zip, 524_288)
                        if (bytes != null) {
                            val xml = String(bytes, Charsets.UTF_8)
                            fun tag(name: String): String =
                                Regex("<(?:\\w+:)?$name[^>]*>([^<]{1,200})<")
                                    .find(xml)?.groupValues?.get(1)
                                    ?.replace("&amp;", "&")
                                    ?.replace("&lt;", "<")
                                    ?.replace("&gt;", ">")
                                    ?.replace("&quot;", "\"")
                                    ?.trim() ?: ""
                            title = tag("title"); author = tag("creator")
                        }
                    }
                    e = zip.nextEntry
                }
            }
        }
        title to author
    }.getOrDefault("" to "")

/** Share / Open-with target ("SeB Books"): imports the book
 *  into the library in place, then opens it — EPUB in the SeB
 *  reader, PDF in the study reader. Separate from the plain
 *  "SeB Player" document target, which only opens the file. */
class BookImportActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: android.os.Bundle?) {
        super.onCreate(savedInstanceState)
        Settings.init(this)
        enableEdgeToEdge(
            statusBarStyle = androidx.activity.SystemBarStyle
                .dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = androidx.activity.SystemBarStyle
                .dark(android.graphics.Color.TRANSPARENT))
        window.clearFlags(
            android.view.WindowManager.LayoutParams.FLAG_SECURE)
        val uris = mutableListOf<Uri>()
        when (intent?.action) {
            android.content.Intent.ACTION_VIEW ->
                intent.data?.let { uris += it }
            android.content.Intent.ACTION_SEND ->
                @Suppress("DEPRECATION")
                (intent.getParcelableExtra<Uri>(
                    android.content.Intent.EXTRA_STREAM))
                    ?.let { uris += it }
            android.content.Intent.ACTION_SEND_MULTIPLE ->
                @Suppress("DEPRECATION")
                intent.getParcelableArrayListExtra<Uri>(
                    android.content.Intent.EXTRA_STREAM)
                    ?.let { uris += it }
        }
        if (uris.isEmpty()) { finish(); return }
        kotlin.concurrent.thread {
            val n = runCatching { importBookUris(this, uris) }
                .getOrDefault(0)
            val first = uris.first()
            val (name, size) = queryNameSize(this, first)
            val mime = intent?.type ?: runCatching {
                contentResolver.getType(first) }.getOrNull() ?: ""
            val epub = name.lowercase().endsWith(".epub") ||
                mime == "application/epub+zip"
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                android.widget.Toast.makeText(this,
                    if (n > 0) Settings.tr(
                        "Added to SeB Books — the file stays " +
                            "where it is.",
                        "اتضاف لكتب SeB — الملف فضل مكانه.")
                    else Settings.tr("Couldn't add that book.",
                        "معرفناش نضيف الكتاب ده."),
                    android.widget.Toast.LENGTH_LONG).show()
                when {
                    uris.size > 1 -> {
                        startActivity(android.content.Intent(
                            this, MainActivity::class.java)
                            .addFlags(android.content.Intent
                                .FLAG_ACTIVITY_SINGLE_TOP))
                        finish()
                    }
                    epub -> {
                        val (title, author) = parseBookName(name)
                        val book = BookItem(importId(first), title,
                            author, first, true, size,
                            System.currentTimeMillis(),
                            path = name, manualBook = true)
                        setContent {
                            // RTL/font-scale/shape wrapper; the
                            // reader's per-book direction wins inside.
                            SebActivityTheme {
                                Box(Modifier.fillMaxSize()
                                    .background(Bg).sebSpecBackground()
                                    .safeDrawingPadding()) {
                                    EpubReader(book) { finish() }
                                }
                            }
                        }
                    }
                    else -> {
                        openDocument(this, first, name,
                            "application/pdf")
                        finish()
                    }
                }
            }
        }
    }
}

/** Home count from the saved index only — opening Home must
 *  never trigger a full book scan (that was part of the lag). */
internal fun cachedBookCount(ctx: Context): Int =
    loadBookIndex(java.io.File(ctx.filesDir, "books_index.tsv"))
        .filter { !it.missing && (it.book || it.epub) }
        .distinctBy { bookFingerprint(it.title, it.epub, it.sizeBytes) }
        .size

/** Newest indexed book's already-cached cover, for the Home Books
 *  card background. Disk cache only: Home never scans or downloads
 *  for decoration. Null when no cover has been cached yet. */
internal fun cachedBookCoverArt(ctx: Context): Bitmap? {
    val entries = loadBookIndex(java.io.File(ctx.filesDir, "books_index.tsv"))
        .filter { !it.missing && (it.book || it.epub) &&
            // A real book cover only: reports/study PDFs that
            // slipped into the index must not become the Home
            // Books poster.
            !hasStudySignal(it.title, it.path) &&
            isBookClassification(it.title, it.epub, it.id, it.path,
                it.author, pages = it.pages,
                sizeBytes = it.sizeBytes, manual = it.manual) }
        .sortedByDescending { it.dateAdded }
    for (e in entries.take(12)) {
        val f = java.io.File(ctx.cacheDir,
            "book_covers/" + e.id.hashCode().toString(16) + ".jpg")
        if (f.exists()) Avatar.load(f, 420)?.let { return it }
    }
    return null
}

/** Scan + recovery + index merge. Returns the union of the
 *  saved index and everything found now (MediaStore Files AND
 *  Downloads collections, app book dirs recursively, and a
 *  bounded filesystem recovery walk of known book folders:
 *  Download/Downloads/Documents/Books/ebooks/SeB dirs), so a
 *  book MediaStore stopped exposing is re-indexed from its
 *  file, with its old id/progress. Missing indexed BOOKS stay
 *  listed flagged; missing study PDFs stay in the index file
 *  (not surfaced) and resurface if the file returns. All IO;
 *  [onCached] fires with the saved library first so the screen
 *  is never blank while scanning, [onStage] reports progress. */
/** A finished Discovery/link download lands in
 *  filesDir/books/<Title>.epub (LinkDownloads subDir "books").
 *  Registering it must (a) clear any old Remove-from-library
 *  hidden flag for that exact file id — decorate() filters
 *  hidden, so a re-downloaded removed book vanished again on
 *  the rescan — and (b) drop the 90 s scan cache, so the next
 *  Home/Library scan cannot serve the pre-download list. */
internal fun downloadedBookItem(f: File): BookItem = BookItem(
    "file:" + f.name, cleanBookTitle(f.name), "",
    Uri.fromFile(f), f.name.lowercase().endsWith(".epub"),
    f.length(), f.lastModified(), path = f.absolutePath,
    format = bookFormatOf(f.name))

internal fun registerDownloadedBook(ctx: Context, f: File): BookItem {
    val item = downloadedBookItem(f)
    runCatching { BooksStore.setHidden(ctx, item, false) }
    invalidateBooksScanCache()
    return item
}

internal fun invalidateBooksScanCache() {
    scanBooksCache = null
    scanBooksCacheAt = 0L
    // A rescan can bring a book back with a different file, or the
    // same id with a cover that now exists: "no cover" is only true
    // for the file it was decided on.
    coverMissCache.clear()
}

private val scanBooksMutex = kotlinx.coroutines.sync.Mutex()
@Volatile private var scanBooksCache: List<BookItem>? = null
@Volatile private var scanBooksCacheAt = 0L

/** Scan cache window. Was 90 s: leaving Books to read a
 *  message and coming back re-ran the full MediaStore +
 *  walk + probe scan inside the entrance animation. Five
 *  minutes is safe because every in-app change invalidates
 *  or forces: downloads (registerDownloadedBook), imports
 *  and manual Rescan (force), remove/rename (local list +
 *  index write). A book added by another app while SeB sat
 *  open appears on Rescan or after the window. */
internal const val BOOKS_SCAN_CACHE_MS = 300_000L

/** Single-flight + cached: Home/Shell/Library/Search used to
 *  run overlapping full scans that contended and froze Books.
 *  [deferHeavyMs] lets entry callers paint the cached index
 *  first and hold the heavy scan until the entrance
 *  animation has finished. */
suspend fun scanBooks(ctx: Context,
        onStage: (String) -> Unit = {},
        onCached: (List<BookItem>) -> Unit = {},
        force: Boolean = false,
        deferHeavyMs: Long = 0L): List<BookItem> {
    val fresh = scanBooksCache?.takeIf {
        !force && System.currentTimeMillis() - scanBooksCacheAt <
            BOOKS_SCAN_CACHE_MS }
    if (fresh != null) { onCached(fresh); return fresh }
    return scanBooksMutex.withLock {
        val again = scanBooksCache?.takeIf {
            !force &&
                System.currentTimeMillis() - scanBooksCacheAt <
                    BOOKS_SCAN_CACHE_MS }
        if (again != null) { onCached(again); again }
        else scanBooksUncached(ctx, onStage, onCached,
            deferHeavyMs).also {
            scanBooksCache = it
            scanBooksCacheAt = System.currentTimeMillis()
        }
    }
}

/** Cheap identity of everything Books/Home actually display
 *  from a list. A rescan that found the same books (the
 *  common case) must not replace the list: replacement
 *  rebuilt the whole Home model (grouping + prefs reads)
 *  a second time inside the entrance animation. Fields the
 *  UI never shows (uri, path, dateAdded) are excluded on
 *  purpose; anything visible changing flips the signature.
 *  Pure/JVM. */
internal fun booksDisplaySignature(books: List<BookItem>): Int {
    var h = books.size
    for (b in books) {
        h = h * 31 + b.id.hashCode()
        h = h * 31 + b.title.hashCode()
        h = h * 31 + b.author.hashCode()
        h = h * 31 + b.pages
        h = h * 31 + b.sizeBytes.hashCode()
        h = h * 31 + b.format.hashCode()
        h = h * 31 + (if (b.missing) 1 else 0)
        h = h * 31 + (if (b.epub) 1 else 0)
        h = h * 31 + (b.manualBook?.hashCode() ?: 7)
        h = h * 31 + (if (b.forceBook) 1 else 0)
    }
    return h
}

/** Entrance gate for cover decoding: armed by the Books
 *  shell on entry so the first shelf's cover decodes (EPUB
 *  zip scan / PDF render) start after the entrance
 *  animation instead of competing with it. Memory-cached
 *  covers never wait; after the gate time passes this is a
 *  no-op until the next Books entry re-arms it. */
@Volatile private var booksEntranceReadyAtMs = 0L
internal fun armBooksEntranceGate(waitMs: Long) {
    booksEntranceReadyAtMs =
        System.currentTimeMillis() + waitMs.coerceAtLeast(0L)
}
internal suspend fun awaitBooksEntranceGate() {
    val wait = booksEntranceReadyAtMs -
        System.currentTimeMillis()
    if (wait > 0) delay(wait)
}

private suspend fun scanBooksUncached(ctx: Context,
        onStage: (String) -> Unit = {},
        onCached: (List<BookItem>) -> Unit = {},
        deferHeavyMs: Long = 0L): List<BookItem> =
    withContext(Dispatchers.IO) {
    val indexFile = File(ctx.filesDir, "books_index.tsv")
    val indexed = loadBookIndex(indexFile)
    var paintedCached = false
    if (indexed.isNotEmpty()) runCatching {
        onCached(BooksStore.decorate(ctx,
            indexed.filter { !it.missing || it.book || it.epub }
                .map { it.toBookItem() }))
        paintedCached = true }
    // Cached library is on screen: hold the heavy scan
    // (MediaStore + file walk + PDF/EPUB probing) until the
    // entrance animation is done instead of fighting it for
    // CPU/IO. First-ever entry (nothing cached to paint)
    // never waits — there is nothing to show meanwhile.
    if (paintedCached && deferHeavyMs > 0) delay(deferHeavyMs)
    val out = mutableListOf<BookItem>()
    onStage("Checking your saved library…")
    // Explicitly imported books/folders first (dedupe keeps the
    // imported URI when the same book also sits in Download).
    runCatching { out += importedBookItems(ctx) }
    runCatching {
        for (tree in BooksStore.importedTrees(ctx))
            out += treeBookItems(ctx, Uri.parse(tree))
    }
    // MediaStore: Files + Downloads, by extension AND by MIME
    // (a renamed/odd-extension book still surfaces).
    val collections = listOfNotNull(
        MediaStore.Files.getContentUri("external"),
        if (android.os.Build.VERSION.SDK_INT >= 29)
            MediaStore.Downloads.getContentUri(
                MediaStore.VOLUME_EXTERNAL) else null)
    for (uri in collections) runCatching {
        val proj = arrayOf(MediaStore.Files.FileColumns._ID,
            MediaStore.Files.FileColumns.DISPLAY_NAME,
            MediaStore.Files.FileColumns.SIZE,
            MediaStore.Files.FileColumns.DATE_ADDED,
            MediaStore.Files.FileColumns.MIME_TYPE,
            MediaStore.Files.FileColumns.DATA) +
            if (android.os.Build.VERSION.SDK_INT >= 29)
                arrayOf(MediaStore.Files.FileColumns.RELATIVE_PATH)
            else emptyArray()
        val n = MediaStore.Files.FileColumns.DISPLAY_NAME
        val m = MediaStore.Files.FileColumns.MIME_TYPE
        ctx.contentResolver.query(uri, proj,
            bookHomeFormats.joinToString(" OR ") { "$n LIKE ?" } +
                " OR $m = ? OR $m = ? OR $m LIKE ? OR $m LIKE ?",
            (bookHomeFormats.map { "%.$it" } + listOf(
                "application/epub+zip", "application/pdf",
                "%presentation%", "%wordprocessing%")).toTypedArray(),
            "${MediaStore.Files.FileColumns.DATE_ADDED} DESC")
            ?.use { c ->
            while (c.moveToNext()) {
                val name = c.getString(1) ?: continue
                val lower = name.lowercase()
                val mime = runCatching { c.getString(4) }
                    .getOrNull() ?: ""
                val format = bookFormatOf(name, mime)
                val epub = format == "epub"
                if (format !in bookHomeFormats) continue
                val id = c.getLong(0)
                val path = listOfNotNull(
                    runCatching { c.getString(5) }.getOrNull(),
                    if (c.columnCount > 6)
                        runCatching { c.getString(6) }.getOrNull()
                    else null).joinToString("/")
                if (path.lowercase().contains("/vault/")) continue
                val (bTitle, bAuthor) = parseBookName(name)
                out += BookItem("ms:$id", bTitle, bAuthor,
                    Uri.withAppendedPath(uri, id.toString()), epub,
                    c.getLong(2), c.getLong(3) * 1000, path = path,
                    format = format)
            }
        }
    }
    // Recovery walk: bounded, known folders only, Vault never
    // touched. Finds books in subfolders / .nomedia folders /
    // Downloads that MediaStore no longer exposes (scoped
    // storage hides other apps' documents on Android 13+;
    // where the walk itself is denied it simply finds less —
    // the index above still keeps the entry listed).
    onStage("Searching Downloads and book folders…")
    val roots = mutableListOf<File>()
    roots += File(ctx.filesDir, "books")
    roots += ctx.filesDir
    runCatching { ctx.getExternalFilesDir(null)?.let { roots += it } }
    runCatching {
        val ext = android.os.Environment
            .getExternalStorageDirectory()
        listOf("Download", "Downloads", "Documents", "Books",
            "ebooks", "SeB Player", "Download/SeB Player",
            "Download/Books", "Documents/Books")
            .forEach { roots += File(ext, it) }
    }
    runCatching {
        roots += android.os.Environment.getExternalStoragePublicDirectory(
            android.os.Environment.DIRECTORY_DOWNLOADS)
        roots += android.os.Environment.getExternalStoragePublicDirectory(
            android.os.Environment.DIRECTORY_DOCUMENTS)
    }
    val appBooksDir = File(ctx.filesDir, "books").absolutePath
    var visited = 0
    val seenPaths = mutableSetOf<String>()
    fun walk(dir: File, depth: Int, maxDepth: Int = 5) {
        if (depth > maxDepth || visited > 6000) return
        val kids = runCatching { dir.listFiles() }.getOrNull()
            ?: return
        for (f in kids) {
            if (++visited > 6000) return
            val low = f.absolutePath.lowercase()
            if (low.contains("/vault/") || low.endsWith("/vault"))
                continue
            if (f.isDirectory) { walk(f, depth + 1, maxDepth); continue }
            val name = f.name.lowercase()
            if (bookFormatOf(name) !in bookHomeFormats) continue
            if (f.length() <= 0L) continue
            if (!seenPaths.add(f.absolutePath)) continue
            // Legacy id for SeB-downloaded books keeps their
            // progress; recovered files get a path id that the
            // index merge then stabilises across moves.
            val id = if (f.parentFile?.absolutePath == appBooksDir)
                "file:${f.name}" else "path:${f.absolutePath}"
            val (bTitle, bAuthor) = parseBookName(f.name)
            out += BookItem(id, bTitle, bAuthor,
                Uri.fromFile(f), name.endsWith(".epub"),
                f.length(), f.lastModified(), path = f.absolutePath,
                format = bookFormatOf(name))
        }
    }
    // filesDir itself: top level only. filesDir/books (the
    // Discovery download dir) is already the first root; a
    // recursive filesDir walk re-listed it plus caches/music/
    // vault-adjacent app data on every scan and ate the shared
    // visit budget. Legacy top-level book files still surface.
    roots.distinctBy { it.absolutePath }.forEach { root ->
        walk(root, 0,
            if (root.absolutePath == ctx.filesDir.absolutePath)
                0 else 5) }
    onStage("Restoring your library…")
    // Reclassify the existing index in place: remembered manual
    // moves + cached pages/author are re-applied, then ambiguous
    // PDFs are probed (bounded: 48 files, 6s, largest first) for
    // the page count that separates a real book in Download
    // (Atomic Habits, يوتوبيا) from a study PDF. Ids — and with
    // them progress — never change here.
    val (manualById, manualByFp) = BooksStore.manualMaps(ctx)
    val indexedById = indexed.associateBy { it.id }
    val indexedByFp = indexed.associateBy {
        bookFingerprint(it.title, it.epub, it.sizeBytes) }
    val enriched = out.map { b ->
        val fp = bookFingerprint(b.title, b.epub, b.sizeBytes)
        val old = indexedById[b.id] ?: indexedByFp[fp]
        var x = b
        if (x.pages == 0 && (old?.pages ?: 0) > 0)
            x = x.copy(pages = old!!.pages)
        if (x.author.isBlank() && !old?.author.isNullOrBlank())
            x = x.copy(author = old!!.author)
        val manual = manualById[x.id] ?: manualByFp[fp]
            ?: old?.manual ?: x.manualBook
        if (manual != x.manualBook) x = x.copy(manualBook = manual)
        x
    }.toMutableList()
    onStage("Checking book details…")
    val probeDeadline = System.currentTimeMillis() + 6_000L
    val candidates = enriched.indices.filter { i ->
        val b = enriched[i]
        b.manualBook == null && b.sizeBytes in 30_000L..250_000_000L &&
            bookFileKind(b) != BookFileKind.PPTX &&
            bookFileKind(b) != BookFileKind.FILE &&
            (isJunkBookTitle(b.title) ||
                if (b.epub) b.author.isBlank()
                else b.pages == 0 && !isBookItem(b) &&
                    !hasStudySignal(b.title, b.path))
    }.sortedByDescending { enriched[it].sizeBytes }.take(48)
    for (i in candidates) {
        if (System.currentTimeMillis() > probeDeadline) break
        val b = enriched[i]
        enriched[i] = runCatching {
            if (b.epub) {
                val (t, a) = probeEpubMeta(ctx, b.uri)
                val title = displayBookTitle(b.title, t)
                b.copy(title = title,
                    author = a.ifBlank { b.author }
                        .ifBlank { knownBookAuthor(title) })
            } else {
                val (pages, a, t) = probePdf(ctx, b.uri)
                val title = displayBookTitle(b.title, t)
                b.copy(pages = pages, title = title,
                    author = a.ifBlank { b.author }
                        .ifBlank { knownBookAuthor(title) })
            }
        }.getOrDefault(b)
    }
    val scanned = enriched.sortedByDescending {
        it.dateAdded }.map { it.toIndexEntry() }
    val merged = mergeBookIndex(indexed, scanned)
    // Progress follows the book even if the adopted id is the
    // old one and reading state was saved under the new scan id.
    val scannedByPrint = scanned.associateBy {
        bookFingerprint(it.title, it.epub, it.sizeBytes) }
    for (e in merged) if (!e.missing) {
        val s = scannedByPrint[bookFingerprint(e.title, e.epub,
            e.sizeBytes)]
        if (s != null && s.id != e.id)
            BooksStore.migrateProgress(ctx, s.id, e.id)
    }
    writeBookIndex(indexFile, merged)
    BooksStore.decorate(ctx,
        merged.filter { !it.missing || it.book || it.epub }
            .map { it.toBookItem() })
}

private val coverCache =
    java.util.concurrent.ConcurrentHashMap<String, Bitmap>()
/** Bounded cover memory: unbounded 300x420 bitmaps (~0.5MB each)
 *  caused GC pressure and scroll jank on weak phones. */
private fun putCoverCache(id: String, bmp: Bitmap) {
    coverCache[id] = bmp
    while (coverCache.size > 64)
        coverCache.keys.firstOrNull { it != id }
            ?.let { coverCache.remove(it) } ?: break
}
/** Books whose cover has been resolved to "there is none": either the
 *  format cannot carry one (PPTX, docx, txt, a plain file) or the page
 *  rendered blank white. Resolving that costs a full PDF render / EPUB
 *  zip walk, and it used to be redone every time the tile came back
 *  into view, one book at a time behind the single cover permit, so a
 *  row of coverless files starved the real covers queued behind them. */
private val coverMissCache =
    java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
private fun rememberCoverMiss(id: String) {
    if (coverMissCache.size > 512) coverMissCache.clear()
    coverMissCache.add(id)
}
/** Discover cover memory cache: scrolling back must not
 *  re-download/re-decode (blank covers, late load). */
private val discoverCoverCache =
    java.util.concurrent.ConcurrentHashMap<String, Bitmap>()
/** Cover decode gate sized by the Perf tier, not a fixed 3:
 *  on the low-end tier Perf.imageConcurrency is 1, and three
 *  concurrent EPUB-zip/PDF-render decodes saturated the A5
 *  during Books entry/scroll. Recreated only when the tier
 *  changes (Settings performance mode); in-flight holders
 *  release the instance they acquired. */
private val bookCoverGateLock = Any()
@Volatile private var bookCoverGateTier = -1
@Volatile private var bookCoverGateHeld =
    kotlinx.coroutines.sync.Semaphore(1)
private fun bookCoverGate():
        kotlinx.coroutines.sync.Semaphore {
    val tier = Perf.tier
    if (tier != bookCoverGateTier) {
        synchronized(bookCoverGateLock) {
            if (tier != bookCoverGateTier) {
                bookCoverGateHeld = kotlinx.coroutines.sync
                    .Semaphore(Perf.imageConcurrency
                        .coerceAtLeast(1))
                bookCoverGateTier = tier
            }
        }
    }
    return bookCoverGateHeld
}
suspend fun bookCover(ctx: Context, book: BookItem): Bitmap? =
    withContext(Dispatchers.IO) {
        coverCache[book.id]?.let { return@withContext it }
        // A book that cannot have a cover must not take the cover
        // permit at all. Every File/PPTX/docx tile used to acquire
        // the one permit, look for a disk file, decide "no cover" and
        // release, once per appearance, ahead of the real covers
        // queued behind it. Same for a book already known to have no
        // cover: the answer does not change between scroll passes.
        val noCoverFormat = !book.epub &&
            bookFormatOf(book.path.ifBlank { book.title },
                "") != "pdf" && book.format != "pdf" &&
            book.format.isNotBlank()
        if (noCoverFormat) { rememberCoverMiss(book.id)
            return@withContext null }
        if (book.id in coverMissCache) return@withContext null
        // Disk cache: covers survive process death, no blank
        // flash / late load on Files or Home Continue.
        val diskFile = java.io.File(ctx.cacheDir,
            "book_covers/" + book.id.hashCode().toString(16) + ".jpg")
        // Bounded by Perf tier: every visible card used to
        // unzip/render its cover at once, saturating IO+CPU
        // and lagging scroll.
        val gate = bookCoverGate()
        gate.acquire()
        val bmp = try {
        coverCache[book.id]?.let { return@withContext it }
        val fromDisk = runCatching {
            if (diskFile.exists()) {
                // Sampled decode: never load a full-size cover
                // into a ~110dp card.
                val bounds = BitmapFactory.Options()
                    .apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(diskFile.absolutePath, bounds)
                var sample = 1
                while (maxOf(bounds.outWidth, bounds.outHeight) /
                    (sample * 2) >= 300) sample *= 2
                BitmapFactory.decodeFile(diskFile.absolutePath,
                    BitmapFactory.Options()
                        .apply { inSampleSize = sample })
                    ?.apply { putCoverCache(book.id, this) }
            } else null
        }.getOrNull()
        if (fromDisk != null) return@withContext fromDisk
        runCatching {
            if (!book.epub &&
                bookFormatOf(book.path.ifBlank { book.title },
                    "") != "pdf" && book.format != "pdf" &&
                book.format.isNotBlank()) null
            else if (book.epub) {
                var found: Bitmap? = null
                var firstImage: Bitmap? = null
                ctx.contentResolver.openInputStream(book.uri)?.use { ins ->
                    ZipInputStream(ins).use { zip ->
                        var e = zip.nextEntry
                        while (e != null && found == null) {
                            val n = e.name.lowercase()
                            val isImage = n.endsWith(".jpg") ||
                                n.endsWith(".jpeg") || n.endsWith(".png")
                            if (isImage && ((n.contains("cover") ||
                                    n.contains("titlepage")) ||
                                    firstImage == null)) {
                                // Capped + sampled: a zip-bomb cover
                                // must not OOM the library.
                                val bytes = SafePaths.readCapped(zip, 4_000_000)
                                if (bytes != null) {
                                    val bounds = BitmapFactory.Options()
                                        .apply { inJustDecodeBounds = true }
                                    BitmapFactory.decodeByteArray(
                                        bytes, 0, bytes.size, bounds)
                                    var sample = 1
                                    while (maxOf(bounds.outWidth, bounds.outHeight) /
                                        (sample * 2) >= 300) sample *= 2
                                    val decoded = BitmapFactory
                                        .decodeByteArray(bytes, 0,
                                        bytes.size, BitmapFactory.Options()
                                            .apply { inSampleSize = sample })
                                    // Pride & Prejudice class: cover
                                    // image not named "cover" — the
                                    // first image is the cover in
                                    // practice; a named cover still
                                    // wins whenever it appears.
                                    if (n.contains("cover") ||
                                        n.contains("titlepage"))
                                        found = decoded
                                    else if (firstImage == null)
                                        firstImage = decoded
                                }
                            }
                            e = zip.nextEntry
                        }
                    }
                }
                found ?: firstImage
            } else {
                val fd = ctx.contentResolver.openFileDescriptor(book.uri, "r")
                fd?.use {
                    android.graphics.pdf.PdfRenderer(it).use { r ->
                        if (r.pageCount == 0) null else r.openPage(0).use { pg ->
                            val b = Bitmap.createBitmap(300, 420, Bitmap.Config.ARGB_8888)
                            b.eraseColor(android.graphics.Color.WHITE)
                            pg.render(b, null, null,
                                android.graphics.pdf.PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            b
                        }
                    }
                }
            }
        }.getOrNull()
        } finally { gate.release() }
        // Out of the gate: the blank-page scan and the JPEG encode are
        // fixed per-cover work that no other tile can make faster, and
        // holding the only permit through them queued every other
        // tile behind one encode.
        // Never cache a failure: a transient IO/render miss used
        // to pin the placeholder forever (Home BOOK cell, Files
        // blank covers). Next visit retries.
        // Mostly-white PDF first page = no real cover: fall
        // through to the designed/bundled fallback instead of a
        // blank white card.
        val usable = bmp?.takeUnless { b ->
            var white = 0; var total = 0
            var x = 0
            while (x < b.width) { var y = 0
                while (y < b.height) {
                    val px = b.getPixel(x, y)
                    if (android.graphics.Color.red(px) > 242 &&
                        android.graphics.Color.green(px) > 242 &&
                        android.graphics.Color.blue(px) > 242) white++
                    total++; y += 16 }
                x += 16 }
            total > 0 && white * 100 / total > 92 }
        if (usable != null) {
            putCoverCache(book.id, usable)
            runCatching {
                diskFile.parentFile?.mkdirs()
                diskFile.outputStream().use { out ->
                    usable.compress(Bitmap.CompressFormat.JPEG, 82, out) }
            }
        } else if (bmp != null) {
            // Rendered, but blank: a real "this book has no cover",
            // not a transient failure, so it is not re-rendered on
            // every scroll pass. A throw above leaves bmp null and is
            // still retried on the next visit.
            rememberCoverMiss(book.id)
        }
        usable
    }

@Composable
fun BookCover(book: BookItem, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    var bmp by remember(book.id) {
        mutableStateOf(coverCache[book.id]) }
    LaunchedEffect(book.id) {
        if (bmp == null) {
            // Entry: let the entrance animation finish before
            // decode work starts (no-op after entry settles).
            awaitBooksEntranceGate()
            bmp = bookCover(ctx, book)
        } }
    Box(modifier.clip(RoundedCornerShape(12.dp))
        .background(Amber.copy(alpha = 0.14f))
        .border(1.dp, GoldBorder, RoundedCornerShape(12.dp)),
        contentAlignment = Alignment.Center) {
        val b = bmp
        // No per-item fade: an animateFloatAsState + graphicsLayer
        // on every card entering the viewport was scroll jank.
        // One cover filling its card (v2.7.3): PDF first pages
        // crop like EPUB covers instead of sitting fitted inside
        // letterbox bars; the upward bias keeps the page head.
        if (b != null) Image(b.asImageBitmap(), book.title,
            Modifier.fillMaxSize(),
            contentScale = ContentScale.Crop,
            alignment = androidx.compose.ui.BiasAlignment(0f, -0.25f))
        else {
            // Bundled fallback cover slot (v2.7.4): Canva
            // dark-gray/gold single-fill art in
            // assets/fallback_covers/<type>.(jpg|png) fills the
            // card when no real cover exists; real covers above
            // always win. Absent asset = designed placeholder.
            var fallback by remember(book.epub) {
                mutableStateOf<Bitmap?>(null) }
            LaunchedEffect(book.epub) {
                awaitBooksEntranceGate()
                fallback = withContext(Dispatchers.IO) {
                    loadFallbackCover(ctx,
                        if (book.epub) "book" else "document") } }
            val fb = fallback
            if (fb != null) Image(fb.asImageBitmap(), book.title,
                Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            else Column(Modifier.padding(10.dp),
            horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(Icons.Outlined.MenuBook, null, tint = Amber,
                modifier = Modifier.size(30.dp))
            Spacer(Modifier.height(6.dp))
            BookTitleText(book.shortDisplayTitle, TextMain, 12.sp, 16.sp,
                FontWeight.SemiBold, maxLines = 4)
            }
        }
    }
}

private val fallbackCoverCache =
    java.util.concurrent.ConcurrentHashMap<String, Bitmap>()
/** Keys already tried with no bundled asset: without this every
 *  placeholder card re-opened assets on every scroll pass. */
private val fallbackCoverMiss =
    java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
/** Bundled fallback cover by type/folder key, or null when the
 *  asset is not bundled yet. Generic: any device, any file. */
fun loadFallbackCover(ctx: Context, key: String): Bitmap? {
    fallbackCoverCache[key]?.let { return it }
    if (key in fallbackCoverMiss) return null
    val bmp = runCatching {
        listOf(key, "generic").firstNotNullOfOrNull { k ->
            listOf("png", "jpg", "webp").firstNotNullOfOrNull { ext ->
                runCatching {
                    // Sampled to card size (~300px), never full asset.
                    val bytes = ctx.assets
                        .open("fallback_covers/$k.$ext")
                        .use { it.readBytes() }
                    val bounds = BitmapFactory.Options()
                        .apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(
                        bytes, 0, bytes.size, bounds)
                    var sample = 1
                    while (maxOf(bounds.outWidth, bounds.outHeight) /
                        (sample * 2) >= 300) sample *= 2
                    BitmapFactory.decodeByteArray(bytes, 0,
                        bytes.size, BitmapFactory.Options()
                            .apply { inSampleSize = sample })
                }.getOrNull() } }
    }.getOrNull()
    if (bmp != null) fallbackCoverCache[key] = bmp
    else fallbackCoverMiss.add(key)
    return bmp
}

/* ---- Public library / Discover (v2.7.0 root cause) ----
 * Shehab: "المكتبة العامة مش شغالة مش بتجيب كتب". Verified
 * 2026-12-14: gutendex.com answers the cached ?sort=popular
 * query in <1s, but filtered queries (topic/languages/search/
 * sort=descending) timed out 4/4 at 20s — Gutendex is one
 * small server and uncached queries are very slow, worse on
 * mobile data. The old code retried 3x per URL x 2 URLs with
 * 15s+30s timeouts (minutes of skeleton), had NO cache and NO
 * fallback, and showed the same empty card for "server timed
 * out" as for "no matches". Fix: offline-first — curated
 * public-domain classics + last good response show instantly,
 * filters apply locally at once, ONE bounded live attempt
 * (8s connect / 15s read, then one unfiltered popular retry)
 * refreshes in the background, failure keeps the offline
 * shelf with a plain banner + Retry. Legal sources only:
 * Project Gutenberg public domain. */

/** Gutendex query URL. Pure/JVM. */
internal fun gutendexUrl(query: String, topic: String,
        lang: String, sort: String): String {
    val params = mutableListOf<String>()
    if (query.isNotBlank()) params += "search=" +
        java.net.URLEncoder.encode(query, "UTF-8")
    if (topic.isNotBlank()) params += "topic=" +
        java.net.URLEncoder.encode(topic, "UTF-8")
    if (lang.isNotBlank()) params += "languages=" + lang
    params += "sort=" + sort.ifBlank { "popular" }
    params += "mime_type=" + java.net.URLEncoder.encode(
        "application/epub+zip", "UTF-8")
    return "https://gutendex.com/books/?" + params.joinToString("&")
}

/** Parse a Gutendex response. Books without an EPUB format are
 *  dropped; cover/language/subjects carried through. */
internal fun parseGutendex(body: String): List<CatalogBook> =
    runCatching {
        val arr = JSONObject(body).optJSONArray("results")
            ?: return@runCatching emptyList()
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val formats = o.optJSONObject("formats")
                ?: return@mapNotNull null
            var epub = ""
            formats.keys().forEach { k ->
                if (k.startsWith("application/epub"))
                    epub = formats.optString(k) }
            if (epub.isBlank() || o.optString("title").isBlank())
                return@mapNotNull null
            val subjects = o.optJSONArray("subjects")
            CatalogBook(o.optInt("id"), o.optString("title"),
                o.optJSONArray("authors")?.optJSONObject(0)
                    ?.optString("name") ?: "",
                formats.optString("image/jpeg"), epub,
                (0 until (subjects?.length() ?: 0)).joinToString(" · ") {
                    subjects!!.optString(it) }.take(160),
                o.optInt("download_count"),
                o.optJSONArray("languages")?.optString(0) ?: "en")
        }.distinctBy { it.id }
    }.getOrDefault(emptyList())

/** Bundled offline classics: real Project Gutenberg ids, cover
 *  + EPUB URLs in Gutenberg's stable pattern (every cover
 *  verified HTTP 200 on 2026-12-14). Subjects carry the genre
 *  words the filter chips use, so offline filtering works. */
internal fun curatedClassics(): List<CatalogBook> {
    fun b(id: Int, title: String, author: String,
            subjects: String) = CatalogBook(id, title, author,
        "https://www.gutenberg.org/cache/epub/$id/" +
            "pg$id.cover.medium.jpg",
        "https://www.gutenberg.org/ebooks/$id.epub3.images",
        subjects, 0, "en")
    return listOf(
        b(1342, "Pride and Prejudice", "Austen, Jane",
            "fiction romance"),
        b(84, "Frankenstein", "Shelley, Mary Wollstonecraft",
            "fiction science mystery"),
        b(1661, "The Adventures of Sherlock Holmes",
            "Doyle, Arthur Conan", "mystery fiction adventure"),
        b(11, "Alice's Adventures in Wonderland",
            "Carroll, Lewis", "children fiction adventure"),
        b(98, "A Tale of Two Cities", "Dickens, Charles",
            "fiction history"),
        b(345, "Dracula", "Stoker, Bram", "fiction mystery"),
        b(2701, "Moby Dick", "Melville, Herman",
            "adventure fiction"),
        b(174, "The Picture of Dorian Gray", "Wilde, Oscar",
            "fiction philosophy"),
        b(1232, "The Prince", "Machiavelli, Niccolò",
            "philosophy history"),
        b(76, "Adventures of Huckleberry Finn", "Twain, Mark",
            "adventure children fiction"),
        b(1400, "Great Expectations", "Dickens, Charles",
            "fiction"),
        b(16328, "Beowulf", "", "poetry adventure history"),
        b(2591, "Grimms' Fairy Tales", "Grimm, Jacob",
            "children fiction"),
        b(6130, "The Iliad", "Homer", "poetry history adventure"),
        b(1727, "The Odyssey", "Homer", "poetry adventure"),
        b(2554, "Crime and Punishment",
            "Dostoyevsky, Fyodor", "fiction philosophy mystery"),
        b(2600, "War and Peace", "Tolstoy, Leo",
            "fiction history"),
        b(16, "Peter Pan", "Barrie, J. M.",
            "children adventure fiction"),
        b(120, "Treasure Island", "Stevenson, Robert Louis",
            "adventure children fiction"),
        b(514, "Little Women", "Alcott, Louisa May",
            "children fiction romance"),
        b(55, "The Wonderful Wizard of Oz", "Baum, L. Frank",
            "children adventure fiction"),
        b(35, "The Time Machine", "Wells, H. G.",
            "science fiction adventure"),
        b(36, "The War of the Worlds", "Wells, H. G.",
            "science fiction"),
        b(46, "A Christmas Carol", "Dickens, Charles",
            "fiction children"))
}

/** Local genre/language/search/sort over cached or curated
 *  books — the same filters the live query uses, so they
 *  visibly work offline and while the live fetch runs.
 *  Pure/JVM. */
internal fun filterCatalog(books: List<CatalogBook>,
        query: String, topic: String, lang: String,
        sort: String): List<CatalogBook> {
    val q = normalizeBookTitle(query)
    val filtered = books.filter { b ->
        (q.isBlank() || normalizeBookTitle(b.title).contains(q) ||
            normalizeBookTitle(b.author).contains(q)) &&
        (topic.isBlank() ||
            b.subjects.lowercase().contains(topic.lowercase())) &&
        (lang.isBlank() || b.language.equals(lang, true))
    }.distinctBy {
        normalizeBookTitle(it.title) + "|" +
            normalizeBookTitle(it.author) }
    return when (sort) {
        // No reliable date offline: newest Gutenberg ids first
        // is the honest local approximation of "Recent".
        "descending" -> filtered.sortedByDescending { it.id }
        // Stable: live books by downloads; curated shelf
        // (downloads unknown) keeps its curated order.
        else -> filtered.sortedByDescending { it.downloads }
    }
}

/** Live fetch, bounded: one attempt at the exact query, one
 *  unfiltered-popular retry (the query Gutendex serves from
 *  cache), then give up to the offline shelf. Returns null on
 *  failure so the UI can say so plainly instead of faking an
 *  empty result. Successful body is cached by the caller. */
suspend fun gutendex(query: String, topic: String, lang: String,
        sort: String,
        onBody: (String) -> Unit = {}): List<CatalogBook>? =
    withContext(Dispatchers.IO) {
        val urls = listOf(gutendexUrl(query, topic, lang, sort),
            "https://gutendex.com/books/?sort=popular&mime_type=" +
                java.net.URLEncoder.encode(
                    "application/epub+zip", "UTF-8")).distinct()
        for ((i, u) in urls.withIndex()) {
            val body = runCatching { netText(u,
                connectMs = 8000, readMs = 15000,
                userAgent = "SeBPlayer/2.7.0 (public library)")
            }.getOrNull() ?: continue
            val books = parseGutendex(body)
            if (i == 0) {
                // Exact query answered (even with zero matches:
                // that is a real empty result, not a failure).
                runCatching { onBody(body) }
                return@withContext books
            }
            // Popular fallback only after the exact query
            // failed; re-apply the user's filters locally and
            // stay honest if nothing matches them.
            return@withContext filterCatalog(books, query, topic,
                lang, sort)
        }
        null
    }

/** Book title with correct direction: Arabic titles render
 *  RTL (يوتوبيا, فن اللامبالاة), Latin titles LTR, whichever
 *  language the app UI is in. */
@Composable
fun BookTitleText(title: String, color: Color, fontSize: androidx.compose.ui.unit.TextUnit,
                  lineHeight: androidx.compose.ui.unit.TextUnit,
                  fontWeight: FontWeight = FontWeight.Normal,
                  minLines: Int = 1, maxLines: Int = 2,
                  modifier: Modifier = Modifier) {
    // Central guard: no card/sheet/cover can render a junk
    // filename (eb0014…) as a title, whatever path built it.
    val shown = cleanDisplayBookTitle(title).let {
        if (it == "Untitled book")
            Settings.tr("Untitled book", "كتاب بدون عنوان")
        else it }
    CompositionLocalProvider(LocalLayoutDirection provides
        if (isArabicTitle(shown)) LayoutDirection.Rtl
        else LayoutDirection.Ltr) {
        Text(shown, color = color, fontSize = fontSize,
            lineHeight = lineHeight, fontWeight = fontWeight,
            minLines = minLines, maxLines = maxLines,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Start,
            modifier = modifier.fillMaxWidth())
    }
}

/** Collapsing Books banner (v2.7.0): hides scrolling down,
 *  returns scrolling up or at the top. Pure/JVM. */
internal fun nextBannerVisible(visible: Boolean, atTop: Boolean,
        scrollingDown: Boolean, scrollingUp: Boolean): Boolean =
    when {
        atTop -> true
        scrollingDown -> false
        scrollingUp -> true
        else -> visible
    }

/**
 * Library download watcher, isolated from BooksScreen:
 * [LinkDownloads.jobs] mutates on every progress tick, and
 * reading it in the screen composition recomposed the whole
 * library (shelves, covers) per tick. Here snapshotFlow
 * observes jobs with no composition read at all; only a
 * finished book, a throttled progress line, or a failure
 * writes back through the callbacks.
 */
@Composable
private fun BooksScreenDownloadWatcher(
    currentBooks: () -> List<BookItem>,
    currentStatus: () -> String,
    onInsertBook: (BookItem) -> Unit,
    onRescan: () -> Unit,
    onStatus: (String) -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var seenDone by remember { mutableStateOf(
        LinkDownloads.jobs.filter { it.status.startsWith("Done") }
            .map { it.id }.toSet()) }
    LaunchedEffect(Unit) {
        var lastProgressAt = 0L
        snapshotFlow {
            val bookJobs = LinkDownloads.jobs
                .filter { it.quality == "Book" }
            Triple(
                bookJobs.filter {
                    it.status.startsWith("Done") }
                    .map { it.id }.toSet(),
                bookJobs.firstOrNull {
                    it.status.startsWith("Downloading") ||
                        it.status == "Queued" }
                    ?.let { it.id to it.status },
                bookJobs.firstOrNull {
                    it.status.startsWith("Failed") }?.id)
        }.distinctUntilChanged().collect { (doneIds, active, failedId) ->
            val justDone = LinkDownloads.jobs.firstOrNull {
                it.quality == "Book" && it.id in doneIds &&
                    it.id !in seenDone }
            when {
                justDone != null -> {
                    seenDone = seenDone + justDone.id
                    // Register immediately from the finished
                    // file, then rescan.
                    justDone.file?.let { f ->
                        if (f.exists()) {
                            val item =
                                registerDownloadedBook(ctx, f)
                            if (currentBooks().none {
                                    it.id == item.id })
                                onInsertBook(item)
                        }
                    }
                    onRescan()
                    onStatus("✓ \u201C${justDone.displayTitle}\u201D " +
                        "is in your Library.")
                    scope.launch {
                        delay(4000)
                        if (currentStatus().startsWith("✓"))
                            onStatus("")
                    }
                }
                active != null -> {
                    // Progress line at most ~1x/second: the
                    // text changing per tick recomposed the
                    // screen header for a percent digit.
                    val now = System.currentTimeMillis()
                    if (now - lastProgressAt >= 800L ||
                        !currentStatus()
                            .startsWith("Downloading")) {
                        lastProgressAt = now
                        val job = LinkDownloads.jobs
                            .firstOrNull { it.id == active.first }
                        if (job != null) onStatus(
                            "Downloading \u201C${job.displayTitle}\u201D — " +
                                job.status
                                    .removePrefix("Downloading")
                                    .trim()
                                    .ifBlank { "starting…" })
                    }
                }
                failedId != null && currentStatus()
                        .startsWith("Downloading") ->
                    onStatus("Download failed — open " +
                        "Downloads to retry.")
                currentStatus().startsWith("Downloading") ->
                    onStatus("")
            }
        }
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class,
    ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun BooksScreen(onBack: () -> Unit,
        initialTab: String? = null,
        onModeSelect: ((SebBooksMode) -> Unit)? = null,
        // The shell already scanned once for Books Home; handing
        // that list in stops Library/Discovery re-scanning (and
        // re-composing through scan stages) on every entry.
        initialBooks: List<BookItem> = emptyList(),
        // The shell owns the one library list across Books/
        // Discovery/Library switches. Without this report-up,
        // a book downloaded in Discovery lived only in this
        // screen's local state: Home kept the stale shell list
        // and re-entering Library re-seeded from it with no
        // rescan — "downloaded books don't show".
        onBooksChanged: (List<BookItem>) -> Unit = {}) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    // NOT keyed on initialBooks: remember(initialBooks) reset
    // local state (download-watcher insert, rename, remove)
    // every time the shell list changed identity. Local state
    // is seeded once, reported up to the shell, and a newer
    // shell list (its scan/download watcher) is adopted only
    // when it is a superset — never wiping local additions.
    var books by remember { mutableStateOf(initialBooks) }
    var loading by remember {
        mutableStateOf(initialBooks.isEmpty()) }
    LaunchedEffect(initialBooks) {
        if (initialBooks.isNotEmpty() && initialBooks !== books &&
            (books.isEmpty() ||
                initialBooks.map { it.id }.toSet()
                    .containsAll(books.map { it.id })))
            books = initialBooks
    }
    LaunchedEffect(books) { onBooksChanged(books) }
    var query by remember { mutableStateOf("") }
    // ONE bottom bar (Books / Reviews) is the only
    // navigation. Internal tabs are just Library ("Books") and
    // Discovery ("Discover"); documents live in Files mode, so a
    // stale "Files" request lands on Library.
    // Books Discovery was removed by Shehab: stale Discover
    // requests land on the reader host's book list, never a
    // catalogue. Visible navigation is Books / Reviews.
    var tab by remember { mutableStateOf("Books") }
    LaunchedEffect(Unit) { BooksTabRequest.consume() }
    var reading by remember { mutableStateOf<BookItem?>(null) }
    var catalog by remember { mutableStateOf<List<CatalogBook>>(emptyList()) }
    var catLoading by remember { mutableStateOf(false) }
    var catQuery by remember { mutableStateOf("") }
    var topic by remember { mutableStateOf("") }
    var lang by remember { mutableStateOf("") }
    var sort by remember { mutableStateOf("popular") }
    var link by remember { mutableStateOf("") }
    var showLink by remember { mutableStateOf(false) }
    // Discover filters live in a bottom sheet (v2.6.8 declutter):
    // the sheet edits drafts, Apply commits + reloads once.
    var showFilters by remember { mutableStateOf(false) }
    var draftTopic by remember { mutableStateOf("") }
    var draftLang by remember { mutableStateOf("") }
    var draftSort by remember { mutableStateOf("popular") }
    var catLoaded by remember { mutableStateOf(false) }
    // Discover offline-first state: curated/cached shelf shows
    // instantly; catError = live fetch failed (plain banner +
    // Retry), never a fake empty library.
    var catError by remember { mutableStateOf(false) }
    var catOffline by remember { mutableStateOf(true) }
    // Compact banner collapses on scroll down, returns on up.
    var bannerVisible by remember { mutableStateOf(true) }
    val booksListState = rememberLazyListState()
    val discoverListState = rememberLazyListState()
    LaunchedEffect(tab) {
        bannerVisible = true
        val state = if (tab == "Discover") discoverListState
            else booksListState
        var lastIndex = 0; var lastOffset = 0
        // v2.7.8 trial: banner hid on the first index change
        // (too fast) and flip-flopped, each toggle relayouting
        // the list (the hang). Now scroll delta ACCUMULATES:
        // ~150px of deliberate downward travel to shrink,
        // ~110px up to return, and a 500ms cooldown after
        // every toggle so it can never thrash. The search
        // row itself is pinned slim (below) — only the
        // secondary row collapses, so the shrink is small.
        var acc = 0f
        var lastToggleMs = 0L
        androidx.compose.runtime.snapshotFlow {
            state.firstVisibleItemIndex to
                state.firstVisibleItemScrollOffset
        }.collect { (index, offset) ->
            val delta = when {
                index == lastIndex ->
                    (offset - lastOffset).toFloat()
                index > lastIndex -> 56f
                else -> -56f
            }
            acc = if ((acc < 0f) == (delta < 0f))
                acc + delta else delta
            val now = System.currentTimeMillis()
            val atTop = index == 0 && offset < 8
            val want = nextBannerVisible(bannerVisible,
                atTop = atTop,
                scrollingDown = acc > 150f,
                scrollingUp = acc < -110f)
            if (want != bannerVisible &&
                (atTop || now - lastToggleMs > 500L)) {
                bannerVisible = want
                lastToggleMs = now
                acc = 0f
            }
            lastIndex = index; lastOffset = offset
        }
    }
    // Long-press controls state.
    var favTick by remember { mutableIntStateOf(0) }
    var removedUndo by remember {
        mutableStateOf<List<BookItem>>(emptyList()) }
    var status by remember { mutableStateOf("") }
    var tick by remember { mutableIntStateOf(0) }
    var viewMode by remember { mutableStateOf(
        BooksStore.prefs(ctx).getString("view_mode", "grid") ?: "grid") }
    var showGoal by remember { mutableStateOf(false) }

    var scanStage by remember { mutableStateOf("") }
    var menuFor by remember { mutableStateOf<BookItem?>(null) }
    // Import (ReadEra -> SeB): picker grants persist, files stay
    // exactly where they are — only their URIs are remembered.
    val importFiles = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) scope.launch {
            val n = withContext(Dispatchers.IO) {
                importBookUris(ctx, uris) }
            status = if (n > 0) Settings.tr(
                "✓ Imported $n book(s) — files stay where they are.",
                "✓ استوردنا $n كتاب — الملفات فضلت مكانها.")
            else Settings.tr("Import didn't work — try again.",
                "الاستيراد منفعش — جرّب تاني.")
            tab = "Books"; tick++
        }
    }
    val importFolder = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) scope.launch {
            val n = withContext(Dispatchers.IO) {
                importBookTree(ctx, uri) }
            status = Settings.tr(
                "✓ Folder imported — $n PDF/EPUB file(s), " +
                    "in place. New books added there appear " +
                    "on rescan.",
                "✓ استوردنا المجلد — $n ملف PDF/EPUB، في مكانهم.")
            tab = "Books"; tick++
        }
    }
    fun moveBook(b: BookItem, toBooks: Boolean) {
        BooksStore.setManual(ctx, b, toBooks)
        books = books.map {
            if (it.id == b.id) it.copy(manualBook = toBooks,
                forceBook = toBooks) else it }
        scope.launch(Dispatchers.IO) {
            runCatching {
                val indexFile = File(ctx.filesDir, "books_index.tsv")
                val fp = bookFingerprint(b.title, b.epub, b.sizeBytes)
                writeBookIndex(indexFile,
                    loadBookIndex(indexFile).map { e ->
                        if (e.id == b.id || bookFingerprint(
                                e.title, e.epub, e.sizeBytes) == fp)
                            e.copy(manual = toBooks, book = toBooks)
                        else e })
            }
        }
        status = if (toBooks) Settings.tr(
            "Moved \u201C${b.cleanDisplayTitle}\u201D to your library.",
            "نقلنا \u201C${b.cleanDisplayTitle}\u201D لمكتبتك.")
        else Settings.tr(
            "Moved \u201C${b.cleanDisplayTitle}\u201D out of the " +
                "library — it lives in Files mode now.",
            "نقلنا \u201C${b.cleanDisplayTitle}\u201D بره المكتبة — " +
                "هو في الملفات دلوقتي.")
        menuFor = null
    }
    // Never hang, never blank: saved library shows instantly,
    // the scan runs off-main with progress and a hard timeout,
    // and a failed/timed-out/empty scan keeps what was shown.
    // Also keyed on initialBooks arriving: when the shell's list
    // lands mid-scan, this effect restarts and returns instead of
    // finishing a second, duplicate scan.
    LaunchedEffect(tick, initialBooks.isEmpty()) {
        if (tick == 0 && initialBooks.isNotEmpty()) {
            loading = false; return@LaunchedEffect
        }
        loading = true
        try {
            val found = kotlinx.coroutines.withTimeoutOrNull(25_000) {
                scanBooks(ctx, force = tick > 0,
                    // Entry scan waits out the entrance
                    // animation after painting the cached
                    // library; explicit Rescan (tick > 0)
                    // starts at once.
                    deferHeavyMs = if (tick == 0)
                        Motion.screenMs + 60L else 0L,
                    onStage = { scanStage = it },
                    onCached = { cached ->
                        if (books.isEmpty()) books = cached }) }
            when {
                found == null -> status =
                    "Scan took too long — showing your saved " +
                    "library. Tap Rescan to try again."
                // Same displayable library: keep the current
                // list identity so shelves/Home don't rebuild.
                (found.isNotEmpty() || books.isEmpty()) &&
                    booksDisplaySignature(found) !=
                        booksDisplaySignature(books) ->
                    books = found
            }
        } finally { loading = false; scanStage = "" }
    }
    // Entry check: a download that finished while Books was not
    // composed (other mode, background, process restart) is in
    // seenDone from the first frame, so the watcher below never
    // fires for it and, with a non-empty initialBooks, no scan
    // ran at all. Force one scan when a Done book file is
    // missing from the list.
    LaunchedEffect(Unit) {
        runCatching { LinkDownloads.restore(ctx) }
        val missingDone = LinkDownloads.jobs.any { job ->
            job.quality == "Book" &&
                job.status.startsWith("Done") &&
                job.file?.let { f -> f.exists() &&
                    books.none { it.id == "file:" + f.name } } == true }
        if (missingDone) tick++
    }
    // Book downloads: watch jobs live so a finished book
    // appears in the Library immediately and the banner
    // never sticks on "Downloading". Isolated in its own
    // composable: reading LinkDownloads.jobs here subscribed
    // the whole library screen to every progress tick.
    BooksScreenDownloadWatcher(
        currentBooks = { books },
        currentStatus = { status },
        onInsertBook = { item ->
            if (books.none { it.id == item.id })
                books = listOf(item) + books },
        onRescan = { tick++ },
        onStatus = { status = it },
    )
    fun loadCatalog() {
        // Offline-first: cached shelf (or bundled classics)
        // filtered locally shows NOW; live fetch refreshes.
        val cacheFile = File(ctx.filesDir, "catalog_cache.json")
        scope.launch {
            val local = withContext(Dispatchers.IO) {
                val cached = runCatching {
                    parseGutendex(cacheFile.readText()) }
                    .getOrDefault(emptyList())
                // Merge: cached live books + curated classics,
                // deduped by Gutenberg id.
                (cached + curatedClassics()).distinctBy { it.id }
            }
            val localFiltered = filterCatalog(local, catQuery,
                topic, lang, sort)
            catalog = localFiltered
            catOffline = true
            catLoading = true
            val live = gutendex(catQuery, topic, lang, sort) { body ->
                // Cache only an unfiltered popular shelf: it is
                // the base every local filter re-derives from.
                if (catQuery.isBlank() && topic.isBlank() &&
                        lang.isBlank())
                    runCatching { cacheFile.writeText(body) }
            }
            catLoading = false
            catLoaded = true
            if (live != null) {
                catalog = live.distinctBy {
                    normalizeBookTitle(it.title) + "|" +
                        normalizeBookTitle(it.author) }
                catOffline = false
                catError = false
            } else {
                // Keep the offline shelf; say so plainly.
                catError = true
                if (catalog.isEmpty()) catalog = localFiltered
            }
        }
    }
    LaunchedEffect(tab) {
        if (tab == "Discover" && !catLoaded) loadCatalog() }

    val readingBook = reading
    if (readingBook != null) {
        // Closing the reader refreshes progress/order only
        // (favTick re-derives the shelves). It must NOT bump
        // tick: that is the force-rescan trigger, and rescanning
        // the whole library after every read froze the return.
        EpubReader(readingBook) {
            reading = null; favTick++
            // Reader host: closing returns to Books Home, never
            // to the old duplicated Library list underneath.
            if (onModeSelect != null) onBack()
        }
        return
    }
    fun open(book: BookItem) {
        if (book.missing) {
            status = "“${book.cleanDisplayTitle}” isn't where it was — " +
                "rescanning Downloads and book folders to " +
                "recover it. Your progress is saved."
            tick++; return
        }
        BooksStore.savePage(ctx, book.id,
            BooksStore.page(ctx, book.id),
            BooksStore.pages(ctx, book.id))
        if (book.epub) reading = book
        else {
            val fmt = book.format.ifBlank {
                bookFormatOf(book.path.ifBlank { book.title }) }
                .ifBlank { "pdf" }
            openDocument(ctx, book.uri, book.title + "." + fmt,
                when (fmt) {
                    "pdf" -> "application/pdf"
                    "pptx", "ppt" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
                    "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
                    "doc" -> "application/msword"
                    else -> "text/plain"
                }, book.cleanDisplayTitle)
            if (onModeSelect != null) onBack()
        }
    }
    // Books Home hand-off: open the exact book it asked for, once the
    // scan has it. Peek first so a not-yet-loaded library does not
    // eat the request.
    LaunchedEffect(books) {
        val wanted = BooksOpenRequest.peek() ?: return@LaunchedEffect
        val book = books.firstOrNull { it.id == wanted }
            ?: return@LaunchedEffect
        BooksOpenRequest.clear()
        open(book)
    }

    var showTestBook by remember { mutableStateOf(
        !ctx.getSharedPreferences("seb_tutorials", Context.MODE_PRIVATE)
            .getBoolean("testbook_done", false)) }
    if (showTestBook) {
        TestBookTutorial { showTestBook = false }
        return
    }
    var showBooksTutorial by remember { mutableStateOf(
        !ctx.getSharedPreferences("seb_tutorials", Context.MODE_PRIVATE)
            .getBoolean("books_seen", false)) }
    if (showBooksTutorial) {
        AlertDialog(onDismissRequest = { showBooksTutorial = false
            // Dismissing is a decision too: without this the dialog
            // nagged on every Books entry after back/outside-tap.
            ctx.getSharedPreferences("seb_tutorials", Context.MODE_PRIVATE)
                .edit().putBoolean("books_seen", true).apply() },
            containerColor = Card,
            title = { Text("Books 📚", color = TextMain) },
            text = { Text("Books: your reading home.\n" +
                "Books: Continue, My books and shelf folders.\n" +
                "Reviews: your summaries and star ratings.\n" +
                "Import: add books or a whole folder (ReadEra) — " +
                "files stay in place. Long-press a book to move " +
                "it out of the library to Files.\n" +
                "View toggle (top right): grid, list or compact.\n" +
                "Reader: drag anywhere to fold the page; let go " +
                "early and it springs back to its place. Tap the " +
                "centre or swipe down for buttons, swipe up to " +
                "hide them. Sepia eye-protection, bookmarks, resume.",
                color = TextMuted, fontSize = 14.sp, lineHeight = 21.sp) },
            confirmButton = { Button(modifier = Modifier.heightIn(min = 48.dp), onClick = {
                ctx.getSharedPreferences("seb_tutorials", Context.MODE_PRIVATE)
                    .edit().putBoolean("books_seen", true).apply()
                showBooksTutorial = false
            }, colors = ButtonDefaults.buttonColors(
                containerColor = Amber, contentColor = Color.Black)) {
                Text("Got it", fontWeight = FontWeight.SemiBold) } },
            dismissButton = { TextButton(modifier = Modifier.heightIn(min = 48.dp), onClick = {
                ctx.getSharedPreferences("seb_tutorials", Context.MODE_PRIVATE)
                    .edit().putBoolean("books_seen", true).apply()
                showBooksTutorial = false
            }) { Text("Skip", color = TextMuted) } })
    }
    if (showGoal) {
        val goal = BooksStore.dailyGoal(ctx)
        AlertDialog(onDismissRequest = { showGoal = false },
            containerColor = Card,
            title = { Text(Settings.tr("Daily reading goal",
                "هدف القراءة اليومي"), color = TextMain) },
            text = { Column {
                listOf(10, 15, 30, 45).forEach { g ->
                    Row(Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .clickable {
                            BooksStore.setDailyGoal(ctx, g)
                            showGoal = false; tick++
                        }.padding(horizontal = 12.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Icon(if (goal == g) Icons.Outlined.CheckCircle
                            else Icons.Outlined.Circle, null,
                            tint = if (goal == g) Amber else TextMuted,
                            modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(10.dp))
                        Text(Settings.tr("$g minutes a day",
                            "$g دقيقة في اليوم"), color = TextMain,
                            fontSize = 15.sp,
                            fontWeight = if (goal == g)
                                FontWeight.SemiBold else FontWeight.Normal)
                    }
                }
            } },
            confirmButton = { TextButton(modifier = Modifier.heightIn(min = 48.dp), onClick = { showGoal = false }) {
                Text(Settings.tr("Close", "اقفل"), color = Amber) } })
    }
    // Long-press details + controls sheet (v2.7.0: "لونج بريس
    // يجيب تفاصيله و تحكم فيهم"): open, rename (persisted,
    // file untouched), favourite, move Books/Files, reset
    // progress, remove from library (NOT delete file), file
    // info, and choose among duplicate copies.
    menuFor?.let { b ->
        // Regrouping the whole library inside composition on
        // every recomposition of the sheet was a long-press hang.
        val group = remember(b.id, books) {
            groupBookCopies(books,
                BooksStore.preferredCopies(ctx)) {
                BooksStore.progress(ctx, it.id) }
                .firstOrNull { g -> g.copies.any { it.id == b.id } }
                ?: BookGroup(b, listOf(b)) }
        val copies = group.copies
        val inBooks = isBookItem(b)
        val pr = BooksStore.progress(ctx, b.id)
        var showRename by remember(b.id) { mutableStateOf(false) }
        var renameText by remember(b.id) { mutableStateOf(b.cleanDisplayTitle) }
        var confirmRemove by remember(b.id) {
            mutableStateOf(false) }
        val isFav = remember(b.id, favTick) {
            BooksStore.isFavorite(ctx, b) }
        fun fmtSize(bytes: Long): String = when {
            bytes >= 1_000_000 -> "%.1f MB".format(
                bytes / 1_000_000.0)
            bytes >= 1_000 -> "${bytes / 1_000} KB"
            else -> "$bytes B" }
        @Composable
        fun ActionRow(icon: androidx.compose.ui.graphics.vector
                .ImageVector, label: String, danger: Boolean = false,
                onClick: () -> Unit) {
            Row(Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .clickable { onClick() }
                .padding(horizontal = 10.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, null,
                    tint = if (danger) Color(0xFFE05252) else Amber,
                    modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(12.dp))
                Text(label, fontSize = 14.sp,
                    color = if (danger) Color(0xFFE05252)
                        else TextMain)
            }
        }
        ModalBottomSheet(onDismissRequest = { menuFor = null },
            containerColor = Card) {
            Column(Modifier.fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    BookCover(b, Modifier.width(64.dp)
                        .aspectRatio(0.72f))
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        BookTitleText(b.title, TextMain, 17.sp,
                            22.sp, FontWeight.SemiBold, maxLines = 3)
                        if (b.author.isNotBlank()) Text(b.author,
                            color = TextMuted, fontSize = 13.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis)
                        Text(listOfNotNull(
                            if (b.epub) "EPUB" else "PDF",
                            fmtSize(b.sizeBytes),
                            if (b.pages > 0) "${b.pages} " +
                                Settings.tr("pages", "صفحة")
                                else null,
                            if (pr > 0) "$pr% " +
                                Settings.tr("read", "اتقرأ")
                                else null,
                            if (b.missing) Settings.tr("not found",
                                "مش موجود") else null)
                            .joinToString(" · "),
                            color = TextMuted, fontSize = 12.sp)
                    }
                    IconButton(onClick = {
                        copies.forEach {
                            BooksStore.setFavorite(ctx, it, !isFav) }
                        favTick++
                    }) {
                        Icon(if (isFav) Icons.Outlined.Favorite
                            else Icons.Outlined.FavoriteBorder,
                            Settings.tr("Favourite", "مفضلة"),
                            tint = Amber)
                    }
                }
                Spacer(Modifier.height(12.dp))
                Button(onClick = { menuFor = null; open(b) },
                    modifier = Modifier.heightIn(min = 48.dp).fillMaxWidth().height(48.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Amber,
                        contentColor = Color.Black),
                    shape = RoundedCornerShape(14.dp)) {
                    Icon(Icons.Outlined.MenuBook, null,
                        modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(if (pr in 1..99) Settings.tr(
                        "Continue reading · $pr%",
                        "كمّل قراءة · $pr%")
                        else Settings.tr("Open", "افتح"),
                        fontWeight = FontWeight.SemiBold)
                }
                Spacer(Modifier.height(8.dp))
                ActionRow(Icons.Outlined.Edit, Settings.tr(
                    "Rename in SeB (file keeps its name)",
                    "غيّر الاسم في SeB (الملف زي ما هو)")) {
                    renameText = b.cleanDisplayTitle; showRename = true }
                ActionRow(Icons.Outlined.SwapHoriz,
                    if (inBooks) Settings.tr("Move to Files",
                        "انقل للملفات")
                    else Settings.tr("Move to Books",
                        "انقل للكتب")) {
                    copies.forEach { moveBook(it, !inBooks) }
                    menuFor = null }
                if (pr > 0) ActionRow(Icons.Outlined.RestartAlt,
                    Settings.tr(
                        "Reset reading progress (bookmarks kept)",
                        "صفّر تقدم القراءة (العلامات بتفضل)")) {
                    copies.forEach {
                        BooksStore.resetProgress(ctx, it.id) }
                    status = Settings.tr(
                        "Progress reset for “${b.cleanDisplayTitle}”.",
                        "اتصفّر تقدم «${b.cleanDisplayTitle}».")
                    menuFor = null; tick++ }
                ActionRow(Icons.Outlined.RemoveCircleOutline,
                    Settings.tr(
                        "Remove from library (file stays on phone)",
                        "شيل من المكتبة (الملف يفضل على الموبايل)"),
                    danger = true) { confirmRemove = true }
                if (copies.size > 1) {
                    Spacer(Modifier.height(10.dp))
                    Text(Settings.tr(
                        "Copies — tap one to open it; it becomes " +
                            "the copy SeB opens",
                        "النسخ — دوس على نسخة عشان تفتحها وتبقى " +
                            "هي اللي SeB بيفتحها"),
                        color = TextMuted, fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(6.dp))
                    copies.forEach { c ->
                        Row(Modifier.fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (c.id == b.id)
                                Amber.copy(alpha = 0.14f)
                                else Color.Transparent)
                            .clickable {
                                BooksStore.setPreferredCopy(
                                    ctx, group.key, c)
                                menuFor = null; open(c)
                            }.padding(horizontal = 10.dp,
                                vertical = 9.dp),
                            verticalAlignment =
                                Alignment.CenterVertically) {
                            Icon(if (c.id == b.id)
                                Icons.Outlined.CheckCircle
                                else Icons.Outlined.Circle, null,
                                tint = if (c.id == b.id) Amber
                                    else TextMuted,
                                modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text((if (c.epub) "EPUB" else "PDF") +
                                    " · " + fmtSize(c.sizeBytes) +
                                    if (c.pages > 0)
                                        " · ${c.pages} " +
                                            Settings.tr("pages",
                                                "صفحة") else "",
                                    color = TextMain, fontSize = 13.sp)
                                Text(c.cleanDisplayTitle,
                                    color = TextMuted, fontSize = 12.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }
        if (showRename) AlertDialog(
            onDismissRequest = { showRename = false },
            containerColor = Card,
            title = { Text(Settings.tr("Rename book",
                "غيّر اسم الكتاب"), color = TextMain) },
            text = { Column {
                OutlinedTextField(renameText, { renameText = it },
                    singleLine = true,
                    placeholder = { Text(Settings.tr(
                        "Book name", "اسم الكتاب")) },
                    modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(6.dp))
                Text(Settings.tr(
                    "Only SeB's display name changes. The file " +
                        "itself is never renamed or moved.",
                    "الاسم اللي SeB بيعرضه بس هو اللي بيتغير. " +
                        "الملف نفسه عمره ما بيتنقل ولا يتسمى."),
                    color = TextMuted, fontSize = 12.sp,
                    lineHeight = 17.sp)
            } },
            confirmButton = { Button(modifier = Modifier.heightIn(min = 48.dp), onClick = {
                val name = renameText.trim()
                copies.forEach {
                    BooksStore.setRename(ctx, it, name) }
                books = books.map { x ->
                    if (copies.any { it.id == x.id })
                        x.copy(title = name.ifBlank {
                            cleanBookTitle(x.title) },
                            author = x.author.ifBlank {
                                knownBookAuthor(name) })
                    else x }
                showRename = false; menuFor = null
                status = Settings.tr("Renamed to “$name”.",
                    "اتسمى «$name».")
            }, colors = ButtonDefaults.buttonColors(
                containerColor = Amber, contentColor = Color.Black)) {
                Text(Settings.tr("Save", "احفظ"),
                    fontWeight = FontWeight.SemiBold) } },
            dismissButton = { TextButton(modifier = Modifier.heightIn(min = 48.dp), onClick = {
                copies.forEach { BooksStore.setRename(ctx, it, "") }
                showRename = false; menuFor = null; tick++
            }) { Text(Settings.tr("Reset name", "رجّع الاسم"),
                color = Amber) } })
        if (confirmRemove) AlertDialog(
            onDismissRequest = { confirmRemove = false },
            containerColor = Card,
            title = { Text(Settings.tr("Remove from library?",
                "نشيله من المكتبة؟"), color = TextMain) },
            text = { Text(Settings.tr(
                "“${b.cleanDisplayTitle}” disappears from SeB Books only. " +
                    "The file stays on your phone and your " +
                    "progress is kept — Undo brings it back.",
                "«${b.cleanDisplayTitle}» هيختفي من كتب SeB بس. الملف " +
                    "يفضل على موبايلك وتقدمك محفوظ — وتراجع " +
                    "بيرجّعه."),
                color = TextMuted, fontSize = 13.sp,
                lineHeight = 19.sp) },
            confirmButton = { Button(modifier = Modifier.heightIn(min = 48.dp), onClick = {
                copies.forEach {
                    BooksStore.setHidden(ctx, it, true) }
                removedUndo = copies
                books = books.filterNot { x ->
                    copies.any { it.id == x.id } }
                confirmRemove = false; menuFor = null
                status = Settings.tr(
                    "Removed “${b.cleanDisplayTitle}” from your library — " +
                        "file untouched.",
                    "شيلنا «${b.cleanDisplayTitle}» من مكتبتك — الملف زي ما هو.")
            }, colors = ButtonDefaults.buttonColors(
                containerColor = Amber, contentColor = Color.Black)) {
                Text(Settings.tr("Remove", "شيل"),
                    fontWeight = FontWeight.SemiBold) } },
            dismissButton = { TextButton(modifier = Modifier.heightIn(min = 48.dp), onClick = {
                confirmRemove = false }) {
                Text(Settings.tr("Cancel", "إلغاء"),
                    color = TextMuted) } })
    }
    // Spec layered background (grid/bloom/vignette/grain)
    // over the flat Bg fallback for non-Spec themes: the old
    // themed backdrop arc/blob no longer shows through.
    Column(Modifier.fillMaxSize().background(Bg)
        .sebSpecBackground()) {
        // Compact banner (v2.7.0 screenshot: header + segmented +
        // tall 2-line search + view toggle + import + helper +
        // goal ate half the screen). One slim title row, slim
        // segmented, single-line search; search/import collapse
        // on scroll down and return on scroll up. No arc blob,
        // no thick divider, no helper paragraph.
        // New style + declutter (v2.10.5): one header carries
        // the honest count; the old separate count/status row
        // below only appears while loading or with a status.
        // Count grouped books/files, matching the shelves below:
        // raw counts inflated the header with duplicate copies.
        // Grouped ONCE here and reused by the shelves below:
        // header + shelves used to each regroup the whole
        // library (with prefs reads) on the main thread.
        // Off-main: grouping + per-copy progress/lastAt/favourite
        // prefs reads ran in composition on the UI thread on
        // every books/favTick/tick change (scan landing, download
        // finishing, reader closing) — the Books hang. Previous
        // groups stay on screen while the new set computes.
        var libraryGroups by remember {
            mutableStateOf(Triple<List<BookGroup>, List<BookGroup>,
                List<BookGroup>>(emptyList(), emptyList(),
                emptyList())) }
        LaunchedEffect(books, favTick, tick) {
            libraryGroups = withContext(Dispatchers.Default) {
                val groups = groupBookCopies(
                    books.filter { isBookItem(it) },
                    BooksStore.preferredCopies(ctx)) {
                    BooksStore.progress(ctx, it.id) }
                // One prefs pass per copy, not per comparison.
                val progressById = HashMap<String, Int>()
                val lastAtById = HashMap<String, Long>()
                for (g in groups) for (c in g.copies) {
                    progressById[c.id] =
                        BooksStore.progress(ctx, c.id)
                    lastAtById[c.id] = BooksStore.lastAt(ctx, c.id)
                }
                val cont = groups.filter { g -> g.copies.any {
                    (progressById[it.id] ?: 0) in 1..99 } }
                    .sortedByDescending { g -> g.copies.maxOf {
                        lastAtById[it.id] ?: 0L } }
                val contSet = cont.toSet()
                val fav = groups.filter { g -> g !in contSet &&
                    g.copies.any { BooksStore.isFavorite(ctx, it) } }
                val favSet = fav.toSet()
                Triple(cont, fav, groups.filter {
                    it !in contSet && it !in favSet })
            }
        }
        val libraryCount = libraryGroups.first.size +
            libraryGroups.second.size + libraryGroups.third.size
        SebScreenHeader(
            title = Settings.tr("Books", "الكتب"),
            onBack = onBack,
            subtitle = Settings.tr(
                "$libraryCount downloaded books and files",
                "$libraryCount كتاب وملف متحمل")) {
            IconButton(onClick = { showTestBook = true }) {
                Icon(Icons.Outlined.School, "Reader tutorial", tint = Amber) }
        }
        // No top Books/Files/Discover bar: the ONE bottom bar
        // (Books / Reviews) is the only navigation.
        // The old segmented control duplicated it and dragged
        // Files (its own mode) into Books.
        // Reserved header line (v2.7.2 audit): status/loading
        // used to appear and vanish, jumping the shelves
        // below by a row each time. The line is always
        // reserved at one fixed height; blank state shows
        // the library count instead of dead space, loading
        // shows the S here (not as a list item that pushes
        // shelves down when the scan starts/stops).
        if (status.isNotBlank() || (loading && tab != "Discover"))
        Row(Modifier.fillMaxWidth().height(34.dp)
            .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically) {
            when {
                status.isNotBlank() -> {
                    Text(status, color = Amber, fontSize = 12.sp,
                        lineHeight = 15.sp, maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f))
                    if (removedUndo.isNotEmpty())
                        TextButton(onClick = {
                            removedUndo.forEach {
                                BooksStore.setHidden(ctx, it, false) }
                            books = removedUndo + books
                            removedUndo = emptyList(); status = ""
                        }, modifier = Modifier.heightIn(min = 48.dp).height(34.dp),
                            contentPadding = PaddingValues(
                                horizontal = 8.dp, vertical = 0.dp)) {
                            Text(Settings.tr("Undo", "تراجع"),
                                color = Amber,
                                fontWeight = FontWeight.SemiBold) }
                }
                loading && tab != "Discover" -> {
                    SebLoading(size = 20.dp)
                    Spacer(Modifier.width(8.dp))
                    Text(scanStage.ifBlank {
                        Settings.tr("Finding your books…",
                            "بندور على كتبك…") },
                        color = TextMuted, fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f))
                }
                else -> Spacer(Modifier.weight(1f))
            }
        }
        if (tab != "Discover") {
            // Pinned slim search (v2.7.8): the search row
            // never leaves — banner shrink only folds the
            // import row under it, slowly (340ms) and rarely
            // (accumulated trigger above), so the shelves
            // below barely move and never hang on relayout.
            Row(Modifier.fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(query, { query = it },
                    singleLine = true,
                    placeholder = { Text(
                        Settings.tr("Search your books",
                            "دوّر في كتبك"),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis) },
                    leadingIcon = { Icon(Icons.Outlined.Search,
                        null, tint = TextMuted) },
                    shape = RoundedCornerShape(13.dp),
                    modifier = Modifier.weight(1f).height(52.dp))
                IconButton(onClick = { if (!loading) tick++ }) {
                    Icon(Icons.Outlined.Refresh, "Rescan for books",
                        tint = if (loading) TextMuted else Amber) }
                // Import moved here as icon tiles (v2.10.5
                // declutter): same actions, one less full row.
                IconButton(onClick = {
                    importFiles.launch(arrayOf("application/pdf",
                        "application/epub+zip")) }) {
                    Icon(Icons.Outlined.Add,
                        Settings.tr("Import books", "استورد كتب"),
                        tint = Amber) }
                if (UiMode.shows("books.importFolder"))
                IconButton(onClick = { importFolder.launch(null) }) {
                    Icon(Icons.Outlined.FolderOpen,
                        Settings.tr("Import folder", "استورد مجلد"),
                        tint = Amber) }
            }
            // View toggle on its own slim row: sharing the search
            // row squeezed the field to ~70dp on a 360dp screen and
            // clipped its placeholder/text. Folds away on scroll
            // with the banner, like Discover's secondary block.
            androidx.compose.animation.AnimatedVisibility(
                visible = bannerVisible,
                modifier = Modifier.clipToBounds(),
                enter = androidx.compose.animation.expandVertically(
                    tween(340, easing = androidx.compose.animation
                        .core.FastOutSlowInEasing),
                    expandFrom = Alignment.Top) +
                    fadeIn(tween(Motion.screenMs)),
                exit = androidx.compose.animation.shrinkVertically(
                    tween(340, easing = androidx.compose.animation
                        .core.FastOutSlowInEasing),
                    shrinkTowards = Alignment.Top) +
                    fadeOut(tween(Motion.screenMs))) {
            Row(Modifier.fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text(Settings.tr("View", "العرض"), color = TextMuted,
                    fontSize = 12.5.sp, maxLines = 1)
                Spacer(Modifier.weight(1f))
                Row(Modifier.clip(RoundedCornerShape(11.dp))
                    .background(Card)
                    .border(1.dp, GoldBorder, RoundedCornerShape(11.dp))
                    .padding(3.dp),
                    horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    listOf("grid" to Icons.Outlined.GridView,
                        "list" to Icons.Outlined.ViewList,
                        "compact" to Icons.Outlined.ViewModule
                    ).forEach { (mode, icon) ->
                        val cellBg by androidx.compose.animation
                            .animateColorAsState(
                                if (viewMode == mode)
                                    Amber.copy(alpha = 0.25f)
                                else Color.Transparent,
                                tween(Motion.screenMs),
                                label = "bookViewCell")
                        Box(Modifier.size(width = 40.dp, height = 36.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(cellBg)
                            .sebModePress {
                                viewMode = mode
                                BooksStore.prefs(ctx).edit()
                                    .putString("view_mode", mode).apply()
                            }, contentAlignment = Alignment.Center) {
                            Icon(icon, mode, tint = if (viewMode == mode)
                                Amber else TextMuted,
                                modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
            }
            // Memoised shelves: regrouping (O(n^2) key scan +
            // progress prefs + preferredCopies prefs.all) on every
            // recomposition — banner collapse, scan stage, scroll —
            // was the scroll hang. Recompute only on real inputs.
            // Library = his books only, grouped once above:
            // duplicate copies are ONE card, and a book never
            // repeats across Continue / Favourites / My books.
            // Search filters the groups; it never regroups.
            // Memoised: these filters (and the gridRows chunk
            // keyed on their identity) re-ran on EVERY
            // recomposition — banner collapse, status, download
            // progress ticks — not just on query/group changes.
            val filteredGroups = remember(libraryGroups, query) {
                fun matches(g: BookGroup): Boolean =
                    query.isBlank() || g.copies.any {
                        it.cleanDisplayTitle.contains(query, true) ||
                        it.title.contains(query, true) ||
                        it.author.contains(query, true) }
                Triple(
                    libraryGroups.first.filter { matches(it) },
                    libraryGroups.second.filter { matches(it) },
                    libraryGroups.third.filter { matches(it) })
            }
            val contGroups = filteredGroups.first
            val favGroups = filteredGroups.second
            val gridGroups = filteredGroups.third
            val shownCount = contGroups.size + favGroups.size +
                gridGroups.size
            // Rows chunked once per group change, not per frame.
            val gridRows = remember(gridGroups, viewMode) {
                gridGroups.chunked(if (viewMode == "compact") 4 else 3) }
            LazyColumn(state = booksListState,
                modifier = Modifier.weight(1f).fillMaxWidth()
                .screenEnter(tab + viewMode)
                .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
                // Clear the mini-player / bottom nav: last cards
                // are never cut off.
                contentPadding = PaddingValues(bottom = 24.dp)) {
                // Loading lives in the reserved header line
                // above: a list item here pushed every shelf
                // down when a scan started and jumped them
                // back up when it finished. First load only
                // (nothing shown yet) gets a quiet skeleton in
                // the grid's shape instead of a blank page.
                if (loading && shownCount == 0) item(
                    key = "books-skeleton",
                    contentType = "skeleton") {
                    Column(verticalArrangement =
                        Arrangement.spacedBy(14.dp)) {
                        repeat(2) {
                            Row(horizontalArrangement =
                                Arrangement.spacedBy(14.dp)) {
                                repeat(3) {
                                    Column(Modifier.weight(1f)) {
                                        Box(Modifier.fillMaxWidth()
                                            .aspectRatio(0.72f)
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(Card)
                                            .border(1.dp, GoldBorder,
                                                RoundedCornerShape(12.dp)))
                                        Spacer(Modifier.height(6.dp))
                                        Box(Modifier.fillMaxWidth(0.85f)
                                            .height(12.dp)
                                            .clip(RoundedCornerShape(6.dp))
                                            .background(Card))
                                        Spacer(Modifier.height(4.dp))
                                        Box(Modifier.fillMaxWidth(0.55f)
                                            .height(10.dp)
                                            .clip(RoundedCornerShape(5.dp))
                                            .background(Card))
                                    }
                                }
                            }
                        }
                    }
                }
                if (tab == "Books") item {
                    val today = BooksStore.todayMinutes(ctx)
                    val goal = BooksStore.dailyGoal(ctx)
                    // One clear goal (v2.6.7): the strip shows a
                    // single goal; tap it to change the goal in a
                    // dialog — no competing 10m/15m/30m buttons.
                    Row(Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp)).background(Card)
                        .border(1.dp, GoldBorder, RoundedCornerShape(14.dp))
                        .sebModePress { showGoal = true }
                        .padding(horizontal = 12.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.AutoStories, null, tint = Amber,
                            modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(8.dp))
                        Column(Modifier.weight(1f)) {
                            Text(Settings.tr(
                                "Reading goal: $today of $goal min today" +
                                    if (today >= goal) " — reached ✓"
                                    else " · ${goal - today} min to go",
                                "هدف القراءة: $today من $goal دقيقة النهاردة" +
                                    if (today >= goal) " — وصلت ✓"
                                    else " · فاضل ${goal - today} دقيقة"),
                                color = TextMain, fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                fontWeight = FontWeight.SemiBold)
                            LinearProgressIndicator(
                                progress = { (today.toFloat() /
                                    goal.coerceAtLeast(1)).coerceIn(0f, 1f) },
                                color = Amber,
                                trackColor = TextMuted.copy(alpha = 0.25f),
                                modifier = Modifier.fillMaxWidth()
                                    .padding(top = 5.dp).height(4.dp)
                                    .clip(RoundedCornerShape(2.dp)))
                        }
                        Spacer(Modifier.width(8.dp))
                        Icon(Icons.Outlined.Edit, "Change reading goal",
                            tint = TextMuted, modifier = Modifier.size(17.dp))
                    }
                }
                if (contGroups.isNotEmpty()) {
                    item { SebSectionLabel(Settings.tr(
                        "Continue reading", "كمّل قراءة")) }
                    item {
                        // Equal cards (v2.6.9 "ظبطي احجام
                        // الكروت"): same width, same cover,
                        // title always reserves 2 lines and the
                        // progress block is always present, so
                        // every card is exactly as tall as its
                        // neighbours at any font scale.
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            items(contGroups, key = { it.key },
                                contentType = { "continue" }) { g ->
                                val b = g.primary
                                Column(Modifier.width(134.dp)
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(Card)
                                    .border(1.dp, GoldBorder,
                                        RoundedCornerShape(16.dp))
                                    .combinedClickable(
                                        onClick = { open(b) },
                                        onLongClick = { menuFor = b })
                                    .padding(8.dp)) {
                                    BookCover(b, Modifier.fillMaxWidth().aspectRatio(0.72f))
                                    Spacer(Modifier.height(8.dp))
                                    BookTitleText(b.title, TextMain,
                                        13.sp, 17.sp,
                                        FontWeight.SemiBold,
                                        minLines = 2, maxLines = 2)
                                    Spacer(Modifier.height(6.dp))
                                    val contPr = remember(b.id, favTick) {
                                        BooksStore.progress(ctx, b.id) }
                                    LinearProgressIndicator(
                                        progress = { contPr / 100f },
                                        color = Amber,
                                        trackColor = TextMuted
                                            .copy(alpha = 0.25f),
                                        modifier = Modifier.fillMaxWidth()
                                            .height(4.dp)
                                            .clip(RoundedCornerShape(2.dp)))
                                }
                            }
                        }
                    }
                }
                if (favGroups.isNotEmpty()) {
                    item { Row(verticalAlignment =
                            Alignment.CenterVertically) {
                        Icon(Icons.Outlined.Favorite, null,
                            tint = Amber,
                            modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(Settings.tr("Favourites", "المفضلة"),
                            color = TextMain, fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold)
                    } }
                    item {
                        LazyRow(horizontalArrangement =
                            Arrangement.spacedBy(12.dp)) {
                            items(favGroups, key = { it.key },
                                contentType = { "favourite" }) { g ->
                                val b = g.primary
                                Column(Modifier.width(110.dp)
                                    .combinedClickable(
                                        onClick = { open(b) },
                                        onLongClick = { menuFor = b })) {
                                    BookCover(b, Modifier.fillMaxWidth()
                                        .aspectRatio(0.72f))
                                    Spacer(Modifier.height(6.dp))
                                    BookTitleText(b.title, TextMain,
                                        12.sp, 16.sp,
                                        FontWeight.SemiBold,
                                        minLines = 2, maxLines = 2)
                                    if (b.author.isNotBlank())
                                    Text(b.author,
                                        color = TextMuted, fontSize = 12.sp,
                                        lineHeight = 14.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                }
                if (gridGroups.isNotEmpty()) item {
                    // Plain section title — the thick wooden
                    // plank divider is gone (v2.7.0 clutter).
                    Text(Settings.tr("My books", "كتبي"),
                        color = TextMain, fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold)
                }
                if (!loading && shownCount == 0) item {
                    Column(Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(SebSpec.RadiusPanel))
                        .background(Color.White.copy(alpha = 0.016f))
                        .border(1.dp, SebSpec.AccentDash,
                            RoundedCornerShape(SebSpec.RadiusPanel))
                        .padding(20.dp)) {
                        Text(Settings.tr(
                                "No books found", "مفيش كتب"),
                            style = SebSpecType.emptyTitle,
                            fontSize = 18.sp)
                        Text("Nothing was deleted. Books you had stay " +
                            "saved in SeB even if Android stops showing " +
                            "them. Rescan searches Downloads, Documents " +
                            "and book folders on your phone and restores " +
                            "anything it finds, with your progress. A PDF " +
                            "that looks like study material lives in " +
                            "Files mode instead. If a book still " +
                            "doesn't " +
                            "appear, tap Import books / Import folder " +
                            "above (for example your ReadEra folder) — " +
                            "files stay in place — or allow storage " +
                            "access for SeB Player in Android Settings, " +
                            "then rescan.",
                            color = TextMuted, fontSize = 13.sp,
                            lineHeight = 19.sp)
                        Spacer(Modifier.height(12.dp))
                        // Rescan + Discovery, equal halves.
                            Row(horizontalArrangement =
                                Arrangement.spacedBy(10.dp)) {
                                Button(onClick = { tick++ },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = Amber,
                                        contentColor = Color.Black),
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier.weight(1f)
                                        .height(48.dp)) {
                                    Icon(Icons.Outlined.Refresh, null,
                                        modifier = Modifier.size(17.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(Settings.tr("Rescan",
                                            "افحص تاني"),
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow =
                                            TextOverflow.Ellipsis)
                                }
                                OutlinedButton(
                                    onClick = { onModeSelect?.invoke(SebBooksMode.REVIEWS) },
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier.weight(1f)
                                        .height(48.dp)) {
                                    Text(Settings.tr("Reviews",
                                            "المراجعات"), color = Amber,
                                        maxLines = 1,
                                        overflow =
                                            TextOverflow.Ellipsis)
                                }
                            }
                    }
                }
                if (tab == "Books" && !loading && shownCount <= 3) {
                    item {
                        // Equal pair: IntrinsicSize.Max makes
                        // both cards as tall as the taller one;
                        // subtitles reserve 2 lines and a pill
                        // is pinned to the bottom of each, so
                        // empty space is balanced, never ragged.
                        Row(Modifier.height(IntrinsicSize.Max),
                            horizontalArrangement =
                                Arrangement.spacedBy(12.dp)) {
                            Column(Modifier.weight(1f).fillMaxHeight()
                                .clip(RoundedCornerShape(18.dp))
                                .background(Brush.verticalGradient(listOf(
                                    Amber.copy(alpha = 0.22f), Card)))
                                .border(1.dp, GoldBorder,
                                    RoundedCornerShape(18.dp))
                                .clickable { onModeSelect?.invoke(SebBooksMode.REVIEWS) }
                                .padding(16.dp)) {
                                Icon(Icons.Outlined.Explore, null,
                                    tint = Amber, modifier = Modifier.size(26.dp))
                                Spacer(Modifier.height(8.dp))
                                Text("Free classics", color = TextMain,
                                    fontSize = 15.sp, lineHeight = 19.sp,
                                    minLines = 1, maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    fontWeight = FontWeight.SemiBold)
                                Spacer(Modifier.height(3.dp))
                                Text(Settings.tr("Summaries and star ratings", "ملخصات وتقييمات بالنجوم"),
                                    color = TextMuted, fontSize = 12.sp,
                                    lineHeight = 16.sp,
                                    minLines = 2, maxLines = 2,
                                    overflow = TextOverflow.Ellipsis)
                                Spacer(Modifier.weight(1f))
                                Spacer(Modifier.height(10.dp))
                                Text(Settings.tr("Open Reviews ›",
                                    "افتح المراجعات ›"), color = Amber,
                                    fontSize = 12.sp, lineHeight = 15.sp,
                                    minLines = 1, maxLines = 1,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(50))
                                        .background(Amber.copy(
                                            alpha = 0.16f))
                                        .padding(horizontal = 10.dp,
                                            vertical = 5.dp))
                            }
                            Column(Modifier.weight(1f).fillMaxHeight()
                                .clip(RoundedCornerShape(18.dp))
                                .background(Card)
                                .border(1.dp, GoldBorder,
                                    RoundedCornerShape(18.dp))
                                .clickable { showTestBook = true }
                                .padding(16.dp)) {
                                Icon(Icons.Outlined.School, null,
                                    tint = Amber, modifier = Modifier.size(26.dp))
                                Spacer(Modifier.height(8.dp))
                                Text("Test book", color = TextMain,
                                    fontSize = 15.sp, lineHeight = 19.sp,
                                    minLines = 1, maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    fontWeight = FontWeight.SemiBold)
                                Spacer(Modifier.height(3.dp))
                                Text("Learn every reading gesture",
                                    color = TextMuted, fontSize = 12.sp,
                                    lineHeight = 16.sp,
                                    minLines = 2, maxLines = 2,
                                    overflow = TextOverflow.Ellipsis)
                                Spacer(Modifier.weight(1f))
                                Spacer(Modifier.height(10.dp))
                                Text(Settings.tr("Try it ›",
                                    "جرّبه ›"), color = Amber,
                                    fontSize = 12.sp, lineHeight = 15.sp,
                                    minLines = 1, maxLines = 1,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(50))
                                        .background(Amber.copy(
                                            alpha = 0.16f))
                                        .padding(horizontal = 10.dp,
                                            vertical = 5.dp))
                            }
                        }
                    }
                }
                when (viewMode) {
                    "list" -> items(gridGroups, key = { it.key },
                        contentType = { "book-list" }) { g ->
                        val b = g.primary
                        Row(Modifier.fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(Card)
                            .border(1.dp, GoldBorder, RoundedCornerShape(16.dp))
                            .combinedClickable(
                                onClick = { open(b) },
                                onLongClick = { menuFor = b })
                            .padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            BookCover(b, Modifier.width(52.dp).aspectRatio(0.72f))
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                BookTitleText(b.title, TextMain,
                                    15.sp, 19.sp, FontWeight.SemiBold,
                                    minLines = 2, maxLines = 2)
                                val pr = remember(b.id, tick, favTick) {
                                    BooksStore.progress(ctx, b.id) }
                                Text(listOfNotNull(
                                    b.author.takeIf { it.isNotBlank() },
                                    if (pr > 0) "$pr%" else null,
                                    if (b.epub) "EPUB" else "PDF",
                                    if (b.pages > 0) "${b.pages} " +
                                        Settings.tr("pages", "صفحة")
                                    else null,
                                    if (b.missing) "not found" else null)
                                    .joinToString(" · "),
                                    color = TextMuted, fontSize = 12.sp,
                                    lineHeight = 15.sp,
                                    minLines = 1, maxLines = 1,
                                    overflow = TextOverflow.Ellipsis)
                            }
                            IconButton(onClick = { menuFor = b }) {
                                Icon(Icons.Outlined.MoreVert,
                                    Settings.tr("Book options",
                                        "خيارات الكتاب"),
                                    tint = TextMuted) }
                        }
                    }
                    "compact" -> items(gridRows,
                        key = { it.first().key },
                        contentType = { "book-compact-row" }) { row ->
                        // No IntrinsicSize.Max / animateItem per row:
                        // double-measure + placement animation on
                        // every scroll pass was jank. Reserved title
                        // lines keep cards equal.
                        Row(
                            horizontalArrangement =
                                Arrangement.spacedBy(10.dp)) {
                            row.forEach { g ->
                                val b = g.primary
                                Column(Modifier.weight(1f)
                                    .combinedClickable(
                                        onClick = { open(b) },
                                        onLongClick = { menuFor = b })) {
                                    BookCover(b,
                                        Modifier.fillMaxWidth()
                                            .aspectRatio(0.72f))
                                    Spacer(Modifier.height(4.dp))
                                    BookTitleText(b.title, TextMain,
                                        11.sp, 14.sp,
                                        minLines = 2, maxLines = 2)
                                }
                            }
                            repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                    else -> items(gridRows,
                        key = { it.first().key },
                        contentType = { "book-grid-row" }) { row ->
                        // Equal grid cards: intrinsic row
                        // height, 2-line title reserve, 1-line
                        // subtitle, and the progress slot is
                        // always reserved (faint track when
                        // unread) so rows never go ragged.
                        Row(
                            horizontalArrangement =
                                Arrangement.spacedBy(14.dp)) {
                            row.forEach { g ->
                                val b = g.primary
                                Column(Modifier.weight(1f)
                                    .combinedClickable(
                                        onClick = { open(b) },
                                        onLongClick = { menuFor = b })) {
                                    Box {
                                        BookCover(b,
                                            Modifier.fillMaxWidth()
                                                .aspectRatio(0.72f))
                                        val isFav = remember(b.id, favTick) {
                                            BooksStore.isFavorite(ctx, b) }
                                        if (isFav) Icon(
                                            Icons.Outlined.Favorite,
                                            Settings.tr("Favourite",
                                                "مفضلة"),
                                            tint = Amber,
                                            modifier = Modifier
                                                .align(Alignment.TopStart)
                                                .padding(5.dp)
                                                .size(16.dp))
                                    }
                                    Spacer(Modifier.height(6.dp))
                                    BookTitleText(b.title, TextMain,
                                        13.sp, 17.sp,
                                        minLines = 2, maxLines = 2)
                                    val pr = remember(b.id, tick, favTick) {
                                        BooksStore.progress(ctx, b.id) }
                                    Spacer(Modifier.height(2.dp))
                                    Text(b.author.ifBlank {
                                            if (b.epub) "EPUB"
                                            else "PDF" } +
                                        if (pr > 0) " · $pr%" else "",
                                        overflow = TextOverflow.Ellipsis,
                                        color = TextMuted, fontSize = 12.sp,
                                        lineHeight = 14.sp,
                                        minLines = 1, maxLines = 1)
                                    Spacer(Modifier.height(5.dp))
                                    Box(Modifier.fillMaxWidth()
                                        .height(4.dp)
                                        .clip(RoundedCornerShape(2.dp))
                                        .background(TextMuted.copy(
                                            alpha = 0.18f))) {
                                        if (pr > 0) Box(
                                            Modifier.fillMaxWidth(
                                                pr / 100f)
                                                .fillMaxHeight()
                                                .clip(RoundedCornerShape(
                                                    2.dp))
                                                .background(Amber))
                                    }
                                }
                            }
                            repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
                if (tab == "Books" && !loading && shownCount > 0) item {
                    // Balanced footer (v2.7.4): shelves no longer
                    // centre-stack with dead space below — reading
                    // summary + Discover close the page.
                    Row(Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp)).background(Card)
                        .border(1.dp, GoldBorder, RoundedCornerShape(18.dp))
                        .clickable { onModeSelect?.invoke(SebBooksMode.REVIEWS) }
                        .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.Explore, null, tint = Amber,
                            modifier = Modifier.size(26.dp))
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(Settings.tr("More free classics",
                                "كلاسيكيات مجانية أكتر"),
                                color = TextMain, fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis)
                            Text(Settings.tr(
                                "${books.count { isBookItem(it) }} books · " +
                                    "${BooksStore.todayMinutes(ctx)} min read today",
                                "${books.count { isBookItem(it) }} كتاب · " +
                                    "${BooksStore.todayMinutes(ctx)} دقيقة قراءة النهاردة"),
                                color = TextMuted, fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis)
                        }
                        Icon(Icons.Outlined.ChevronRight,
                            null, tint = Amber,
                            modifier = Modifier.size(20.dp))
                    }
                }
            }
        } else {
            // Discover, decluttered (v2.6.8, Shehab: "ظبطي القايمة
            // دي زحمه"): search + ONE Filters button; genre /
            // language / sort live in a bottom sheet; active
            // filters show as removable summary chips; results
            // are a clean cover grid. Provider unchanged: Project
            // Gutenberg via Gutendex (public domain, lawful).
            val genres = listOf(
                "" to Settings.tr("All", "الكل"),
                "fiction" to Settings.tr("Fiction", "روايات"),
                "adventure" to Settings.tr("Adventure", "مغامرات"),
                "mystery" to Settings.tr("Mystery", "غموض"),
                "romance" to Settings.tr("Romance", "رومانسي"),
                "science" to Settings.tr("Science", "علمي"),
                "history" to Settings.tr("History", "تاريخ"),
                "philosophy" to Settings.tr("Philosophy", "فلسفة"),
                "poetry" to Settings.tr("Poetry", "شعر"),
                "children" to Settings.tr("Children", "أطفال"))
            val languages = listOf(
                "" to Settings.tr("Any language", "أي لغة"),
                "en" to Settings.tr("English", "الإنجليزية"),
                "ar" to Settings.tr("Arabic", "العربية"),
                "fr" to Settings.tr("French", "الفرنسية"),
                "de" to Settings.tr("German", "الألمانية"),
                "es" to Settings.tr("Spanish", "الإسبانية"))
            val sorts = listOf(
                "popular" to Settings.tr("Popular", "الأكثر تحميلًا"),
                "descending" to Settings.tr("Recent", "الأحدث"))
            fun labelOf(options: List<Pair<String, String>>, v: String) =
                options.firstOrNull { it.first == v }?.second ?: v
            val activeFilters = (if (topic.isNotBlank()) 1 else 0) +
                (if (lang.isNotBlank()) 1 else 0) +
                (if (sort != "popular") 1 else 0)
            val summaryChips = listOfNotNull(
                if (topic.isNotBlank()) labelOf(genres, topic) to
                    { topic = ""; loadCatalog() } else null,
                if (lang.isNotBlank()) labelOf(languages, lang) to
                    { lang = ""; loadCatalog() } else null,
                if (sort != "popular") labelOf(sorts, sort) to
                    { sort = "popular"; loadCatalog() } else null)
            // Pinned slim search + Filters (v2.7.8, same as
            // Books tab): only the secondary block below
            // (chips / add-by-link / count) folds away on
            // scroll, slowly and rarely — never the search.
            Column(Modifier.padding(horizontal = 16.dp)) {
                Row(Modifier.fillMaxWidth().padding(top = 6.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(catQuery, { catQuery = it },
                        singleLine = true,
                        placeholder = { Text(Settings.tr(
                            "Search free books",
                            "دوّر على كتاب مجاني"),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis) },
                        leadingIcon = { Icon(Icons.Outlined.Search, null,
                            tint = TextMuted) },
                        trailingIcon = { Row {
                            if (catQuery.isNotBlank()) IconButton(
                                onClick = { catQuery = "" }) {
                                Icon(Icons.Outlined.Close,
                                    Settings.tr("Clear search",
                                        "امسح البحث"), tint = TextMuted) }
                            IconButton(onClick = { loadCatalog() }) {
                                Icon(Icons.Outlined.ArrowForward,
                                    Settings.tr("Search", "ابحث"),
                                    tint = Amber) }
                        } },
                        shape = RoundedCornerShape(13.dp),
                        modifier = Modifier.weight(1f).height(46.dp))
                    Spacer(Modifier.width(10.dp))
                    // The ONE Filters button, with an active-count
                    // badge. Distinct surface, amber when active.
                    Box(Modifier.height(46.dp)
                        .clip(RoundedCornerShape(13.dp))
                        .background(if (activeFilters > 0)
                            Amber.copy(alpha = 0.18f) else Card)
                        .border(1.dp, if (activeFilters > 0) Amber
                            else GoldBorder, RoundedCornerShape(13.dp))
                        .clickable {
                            draftTopic = topic; draftLang = lang
                            draftSort = sort; showFilters = true
                        }.padding(horizontal = 14.dp),
                        contentAlignment = Alignment.Center) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Outlined.Tune,
                                Settings.tr("Filters", "الفلاتر"),
                                tint = Amber, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(Settings.tr("Filters", "الفلاتر"),
                                color = TextMain, fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold)
                            if (activeFilters > 0) {
                                Spacer(Modifier.width(7.dp))
                                Box(Modifier.size(20.dp)
                                    .clip(RoundedCornerShape(50))
                                    .background(Amber),
                                    contentAlignment = Alignment.Center) {
                                    Text("$activeFilters",
                                        color = Color.Black, fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                    }
                }
                androidx.compose.animation.AnimatedVisibility(
                    visible = bannerVisible ||
                        catQuery.isNotBlank() || showLink,
                    modifier = Modifier.clipToBounds(),
                    enter = androidx.compose.animation
                        .expandVertically(tween(340,
                            easing = androidx.compose.animation
                                .core.FastOutSlowInEasing),
                            expandFrom = Alignment.Top),
                    exit = androidx.compose.animation
                        .shrinkVertically(tween(340,
                            easing = androidx.compose.animation
                                .core.FastOutSlowInEasing),
                            shrinkTowards = Alignment.Top)) {
                Column {
                // Selected filters: removable summary chips, one
                // wrapping row at most (never more than three).
                androidx.compose.animation.AnimatedVisibility(
                    visible = summaryChips.isNotEmpty(),
                    enter = fadeIn(tween(Motion.screenMs)) +
                        androidx.compose.animation.expandVertically(
                            tween(Motion.screenMs)),
                    exit = fadeOut(tween(Motion.screenMs)) +
                        androidx.compose.animation.shrinkVertically(
                            tween(Motion.screenMs))) {
                    androidx.compose.foundation.layout.FlowRow(
                        Modifier.padding(top = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        summaryChips.forEach { (label, remove) ->
                            Row(Modifier.clip(RoundedCornerShape(50))
                                .background(Amber.copy(alpha = 0.16f))
                                .border(1.dp, GoldBorder,
                                    RoundedCornerShape(50))
                                .clickable { remove() }
                                .padding(start = 12.dp, end = 8.dp,
                                    top = 6.dp, bottom = 6.dp),
                                verticalAlignment =
                                    Alignment.CenterVertically) {
                                Text(label, color = TextMain, fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold)
                                Spacer(Modifier.width(5.dp))
                                Icon(Icons.Outlined.Close,
                                    Settings.tr("Remove filter",
                                        "شيل الفلتر"), tint = Amber,
                                    modifier = Modifier.size(15.dp))
                            }
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                // Add by link: a clear secondary action, collapsed
                // until tapped so it never crowds the results.
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                    .background(Card)
                    .border(1.dp, GoldBorder, RoundedCornerShape(14.dp))
                    .clickable { showLink = !showLink }
                    .padding(horizontal = 14.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.Link, null, tint = Amber,
                        modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(Settings.tr("Add a book by link",
                            "ضيف كتاب بلينك"), color = TextMain,
                            fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        Text(Settings.tr("Paste a direct EPUB/PDF link",
                            "الصق لينك EPUB أو PDF مباشر"),
                            color = TextMuted, fontSize = 12.sp)
                    }
                    Icon(if (showLink) Icons.Outlined.ExpandLess
                        else Icons.Outlined.ExpandMore, null,
                        tint = TextMuted)
                }
                androidx.compose.animation.AnimatedVisibility(
                    visible = showLink,
                    enter = fadeIn(tween(Motion.screenMs)) +
                        androidx.compose.animation.expandVertically(
                            tween(Motion.screenMs)),
                    exit = fadeOut(tween(Motion.screenMs)) +
                        androidx.compose.animation.shrinkVertically(
                            tween(Motion.screenMs))) {
                    Row(Modifier.padding(top = 10.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(link, { link = it },
                            singleLine = true,
                            placeholder = { Text(Settings.tr(
                                "Paste a direct EPUB/PDF link",
                                "الصق لينك EPUB أو PDF مباشر")) },
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.weight(1f))
                        Spacer(Modifier.width(8.dp))
                        Button(modifier = Modifier.heightIn(min = 48.dp), onClick = {
                            val u = link.trim()
                            if (!LinkDownloads.isValidUrl(u)) {
                                status = Settings.tr(
                                    "That doesn't look like a direct book link.",
                                    "اللينك ده مش شكله لينك كتاب مباشر.")
                            } else {
                                LinkDownloads.downloadDirectFile(ctx, u,
                                    u.substringAfterLast('/')
                                        .substringBefore('?')
                                        .ifBlank { "Book" }, "books")
                                status = Settings.tr(
                                    "Downloading into your library…",
                                    "بيتنزّل في مكتبتك…")
                                link = ""
                            }
                        }, colors = ButtonDefaults.buttonColors(
                            containerColor = Amber, contentColor = Color.Black),
                            shape = RoundedCornerShape(12.dp)) {
                            Text(Settings.tr("Get", "هاته"),
                                fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
                // Animated expand: the count row used to pop
                // in and jump the Discover list down.
                androidx.compose.animation.AnimatedVisibility(
                    visible = catalog.isNotEmpty(),
                    enter = fadeIn(tween(Motion.screenMs)) +
                        androidx.compose.animation.expandVertically(
                            tween(Motion.screenMs)),
                    exit = fadeOut(tween(Motion.screenMs)) +
                        androidx.compose.animation.shrinkVertically(
                            tween(Motion.screenMs))) {
                Row(
                    Modifier.fillMaxWidth().padding(top = 10.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(when {
                        catLoading -> Settings.tr(
                            "${catalog.size} free classics · updating…",
                            "${catalog.size} كتاب مجاني · بنحدّث…")
                        catError -> Settings.tr(
                            "Couldn't reach the public library — " +
                                "showing offline classics",
                            "معرفناش نوصل للمكتبة العامة — " +
                                "دي كلاسيكيات أوفلاين")
                        catOffline -> Settings.tr(
                            "${catalog.size} offline classics · " +
                                "Project Gutenberg",
                            "${catalog.size} كتاب أوفلاين · " +
                                "Project Gutenberg")
                        else -> Settings.tr(
                            "${catalog.size} free classics · " +
                                "Project Gutenberg",
                            "${catalog.size} كتاب كلاسيكي مجاني · " +
                                "Project Gutenberg") },
                        color = if (catError) Amber else TextMuted,
                        fontSize = 12.sp, maxLines = 2,
                        modifier = Modifier.weight(1f))
                    if (catError && !catLoading) TextButton(
                        onClick = { loadCatalog() }) {
                        Icon(Icons.Outlined.Refresh, null,
                            tint = Amber,
                            modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(Settings.tr("Retry", "حاول تاني"),
                            color = Amber,
                            fontWeight = FontWeight.SemiBold) }
                }
                }
                }
                }
            }
            // Per-card lookups precomputed once, not a linear
            // books/jobs scan inside every Discover card.
            // Title+author match: title-only matching made a
            // same-titled different book look "in library", so
            // tapping it opened the wrong book and the real one
            // could never download. Title-only is kept only
            // when that title is unique in the library (a fresh
            // download whose author is not probed yet).
            val libraryByTitle = remember(books) {
                val map = HashMap<String, BookItem>()
                val titleCounts = books.groupingBy {
                    normalizeBookTitle(it.title) }.eachCount()
                for (b in books) {
                    val t = normalizeBookTitle(b.title)
                    map["ta:$t|" + bookAuthorKey(b.author)] = b
                    if (titleCounts[t] == 1) map["t:$t"] = b
                }
                map
            }
            val catalogRows = remember(catalog) { catalog.chunked(3) }
            // Active downloads via snapshotFlow: reading jobs
            // in composition subscribed this whole list to
            // every progress tick.
            val activeBookJobs by produceState(
                    emptyMap<String, LinkJob>()) {
                snapshotFlow {
                    LinkDownloads.jobs.filter {
                        it.quality == "Book" &&
                            (it.status.startsWith("Downloading") ||
                                it.status == "Queued") }
                        .map { normalizeBookTitle(it.displayTitle) to
                            (it.progress * 100).toInt() }
                }.distinctUntilChanged().collect {
                    value = LinkDownloads.jobs.filter { j ->
                        j.quality == "Book" &&
                            (j.status.startsWith("Downloading") ||
                                j.status == "Queued") }
                        .associateBy { j ->
                            normalizeBookTitle(j.displayTitle) } } }
            LazyColumn(state = discoverListState,
                modifier = Modifier.weight(1f).fillMaxWidth()
                    .screenEnter(tab)
                .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
                contentPadding = PaddingValues(top = 14.dp, bottom = 104.dp)) {
                if (catLoading && catalog.isEmpty()) {
                    item {
                        Column {
                            Row(verticalAlignment =
                                Alignment.CenterVertically) {
                                SebLoading(size = 36.dp)
                                Spacer(Modifier.width(8.dp))
                                Text(Settings.tr("Loading free books…",
                                    "بنحمّل الكتب المجانية…"),
                                    color = TextMuted, fontSize = 13.sp)
                            }
                        }
                    }
                } else if (catalog.isEmpty() && catLoaded) {
                    item {
                        Column(Modifier.fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp)).background(Card)
                            .border(1.dp, GoldBorder, RoundedCornerShape(18.dp))
                            .padding(20.dp),
                            horizontalAlignment =
                                Alignment.CenterHorizontally) {
                            Icon(Icons.Outlined.Explore, null, tint = Amber,
                                modifier = Modifier.size(34.dp))
                            Spacer(Modifier.height(10.dp))
                            Text(if (catError) Settings.tr(
                                "Couldn't reach the public library",
                                "معرفناش نوصل للمكتبة العامة")
                                else Settings.tr("No free books found",
                                "مفيش كتب مجانية ظهرت"), color = TextMain,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(4.dp))
                            Text(if (catError) Settings.tr(
                                "Check your connection and tap Retry. " +
                                    "Offline classics still work from " +
                                    "the All filter.",
                                "اتأكد من النت ودوس حاول تاني. " +
                                    "الكلاسيكيات الأوفلاين شغالة من " +
                                    "فلتر الكل.")
                                else Settings.tr(
                                "Try another search, genre or language — " +
                                    "or check your connection and retry.",
                                "جرّب بحث أو نوع أو لغة تانية — أو اتأكد " +
                                    "من النت وحاول تاني."),
                                color = TextMuted, fontSize = 13.sp,
                                lineHeight = 19.sp)
                            Spacer(Modifier.height(14.dp))
                            Row(horizontalArrangement =
                                Arrangement.spacedBy(10.dp)) {
                                Button(onClick = { loadCatalog() },
                                    modifier = Modifier.heightIn(min = 48.dp).weight(1f),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = Amber,
                                        contentColor = Color.Black),
                                    shape = RoundedCornerShape(12.dp)) {
                                    Icon(Icons.Outlined.Refresh, null,
                                        modifier = Modifier.size(17.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(Settings.tr("Retry", "حاول تاني"),
                                        fontWeight = FontWeight.SemiBold)
                                }
                                if (activeFilters > 0) OutlinedButton(
                                    onClick = {
                                        topic = ""; lang = ""
                                        sort = "popular"; loadCatalog()
                                    },
                                    modifier = Modifier.weight(1f),
                                    colors = ButtonDefaults
                                        .outlinedButtonColors(
                                            contentColor = Amber),
                                    shape = RoundedCornerShape(12.dp)) {
                                    Text(Settings.tr("Clear filters",
                                        "امسح الفلاتر"),
                                        fontWeight = FontWeight.SemiBold)
                                } else if (catQuery.isNotBlank())
                                    OutlinedButton(
                                        onClick = {
                                            catQuery = ""; loadCatalog()
                                        },
                                        modifier = Modifier.weight(1f),
                                        colors = ButtonDefaults
                                            .outlinedButtonColors(
                                                contentColor = Amber),
                                        shape = RoundedCornerShape(12.dp)) {
                                        Text(Settings.tr("Clear search",
                                            "امسح البحث"),
                                            fontWeight = FontWeight.SemiBold)
                                    }
                            }
                        }
                    }
                } else {
                    items(catalogRows,
                        key = { it.first().id },
                        contentType = { "discover-row" }) { row ->
                        // No IntrinsicSize.Max/animateItem per row
                        // (scroll jank); reserved title/author
                        // lines keep cards near-equal.
                        Row(
                            horizontalArrangement =
                                Arrangement.spacedBy(12.dp)) {
                            row.forEach { b ->
                                val inLibrary = libraryByTitle[
                                    "ta:" + normalizeBookTitle(b.title) +
                                        "|" + bookAuthorKey(b.author)]
                                    ?: libraryByTitle[
                                        "t:" + normalizeBookTitle(b.title)]
                                val dlJob = activeBookJobs[
                                    normalizeBookTitle(b.title)]
                                val onTap: () -> Unit = {
                                    when {
                                        inLibrary != null -> open(inLibrary)
                                        dlJob != null -> Unit
                                        else -> {
                                            LinkDownloads.downloadDirectFile(
                                                ctx, b.epubUrl,
                                                b.title + ".epub", "books")
                                            status = Settings.tr(
                                                "Downloading \u201C${b.title}\u201D…",
                                                "بيتنزّل \u201C${b.title}\u201D…")
                                        }
                                    }
                                }
                                Column(Modifier.weight(1f)
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(Card)
                                    .border(1.dp, GoldBorder,
                                        RoundedCornerShape(16.dp))
                                    .sebModePress { onTap() }
                                    .padding(8.dp)) {
                                    var bmp by remember(b.id) {
                                        mutableStateOf(
                                            discoverCoverCache[b.id.toString()]) }
                                    LaunchedEffect(b.id) {
                                        if (bmp == null &&
                                            b.cover.isNotBlank()) {
                                            val loaded =
                                                withContext(Dispatchers.IO) {
                                                runCatching {
                                                    decodeSampled(
                                                        netBytesCapped(b.cover),
                                                        if (Perf.tier <= 0)
                                                            180 else 300)
                                                }.getOrNull() }
                                            if (loaded != null) {
                                                // Bounded like the
                                                // library cover cache.
                                                discoverCoverCache[b.id.toString()] =
                                                    loaded
                                                while (discoverCoverCache.size > 64)
                                                    discoverCoverCache.keys
                                                        .firstOrNull {
                                                            it != b.id.toString() }
                                                        ?.let {
                                                            discoverCoverCache
                                                                .remove(it) }
                                                        ?: break
                                                bmp = loaded
                                            }
                                        }
                                    }
                                    Box(Modifier.fillMaxWidth()
                                        .aspectRatio(0.72f)
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(Amber.copy(alpha = 0.14f))
                                        .border(1.dp, GoldBorder,
                                            RoundedCornerShape(12.dp)),
                                        contentAlignment = Alignment.Center) {
                                        val bb = bmp
                                        if (bb != null) Image(
                                            bb.asImageBitmap(), b.title,
                                            Modifier.fillMaxSize(),
                                            contentScale = ContentScale.Crop)
                                        else Column(Modifier.padding(8.dp),
                                            horizontalAlignment =
                                                Alignment.CenterHorizontally) {
                                            Icon(Icons.Outlined.MenuBook,
                                                null, tint = Amber,
                                                modifier = Modifier.size(26.dp))
                                            Spacer(Modifier.height(5.dp))
                                            Text(b.title, color = TextMain,
                                                fontSize = 12.sp,
                                                fontWeight =
                                                    FontWeight.SemiBold,
                                                maxLines = 3,
                                                overflow =
                                                    TextOverflow.Ellipsis)
                                        }
                                        // Download state badge.
                                        Box(Modifier.align(Alignment.TopEnd)
                                            .padding(6.dp).size(30.dp)
                                            .clip(RoundedCornerShape(50))
                                            .background(if (inLibrary != null)
                                                Amber else Card.copy(
                                                    alpha = 0.92f))
                                            .border(1.dp, GoldBorder,
                                                RoundedCornerShape(50)),
                                            contentAlignment =
                                                Alignment.Center) {
                                            when {
                                                inLibrary != null -> Icon(
                                                    Icons.Outlined.Check,
                                                    Settings.tr("In your library",
                                                        "في مكتبتك"),
                                                    tint = Color.Black,
                                                    modifier =
                                                        Modifier.size(17.dp))
                                                dlJob != null ->
                                                    SebLoading(size = 18.dp, showTrack = false)
                                                else -> Icon(
                                                    Icons.Outlined.Download,
                                                    Settings.tr("Download book",
                                                        "نزّل الكتاب"),
                                                    tint = Amber,
                                                    modifier =
                                                        Modifier.size(17.dp))
                                            }
                                        }
                                    }
                                    Spacer(Modifier.height(8.dp))
                                    Text(b.title, color = TextMain,
                                        fontSize = 13.sp,
                                        lineHeight = 17.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 2, minLines = 2,
                                        overflow = TextOverflow.Ellipsis)
                                    Spacer(Modifier.height(2.dp))
                                    Text(b.author.ifBlank { " " },
                                        color = TextMuted, fontSize = 12.sp,
                                        lineHeight = 14.sp,
                                        maxLines = 1, minLines = 1,
                                        overflow = TextOverflow.Ellipsis)
                                    Spacer(Modifier.weight(1f))
                                    Spacer(Modifier.height(6.dp))
                                    Row(verticalAlignment =
                                        Alignment.CenterVertically) {
                                        Text(Settings.tr("Free", "مجاني"),
                                            color = Amber, fontSize = 12.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1)
                                        if (b.downloads > 0) Text(
                                            " · " + if (b.downloads >= 1000)
                                                String.format(
                                                    java.util.Locale.US,
                                                    "%.1fk",
                                                    b.downloads / 1000.0)
                                                    .removeSuffix(".0k")
                                                    .let { if (it.endsWith("k"))
                                                        it else it + "k" }
                                            else "${b.downloads}",
                                            color = TextMuted, fontSize = 12.sp,
                                            maxLines = 1)
                                        Spacer(Modifier.weight(1f))
                                        Text(when {
                                            inLibrary != null -> Settings.tr(
                                                "Open", "افتح")
                                            dlJob != null ->
                                                if (dlJob.progress > 0)
                                                    "${(dlJob.progress * 100)
                                                        .toInt()}%"
                                                else "…"
                                            else -> Settings.tr(
                                                "Download", "نزّل")
                                        }, color = Amber, fontSize = 12.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1)
                                    }
                                }
                            }
                            repeat(3 - row.size) {
                                Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            }
            if (showFilters) {
                ModalBottomSheet(onDismissRequest = { showFilters = false },
                    containerColor = Card) {
                    val draftActive = (if (draftTopic.isNotBlank()) 1 else 0) +
                        (if (draftLang.isNotBlank()) 1 else 0) +
                        (if (draftSort != "popular") 1 else 0)
                    Column(Modifier.fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp)
                        .padding(bottom = 28.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(Settings.tr("Filters", "الفلاتر"),
                                    color = TextMain, fontSize = 18.sp,
                                    fontWeight = FontWeight.SemiBold)
                                Text(Settings.tr(
                                    "Pick, then Apply — one reload.",
                                    "اختار وبعدين طبّق — تحميل واحد بس."),
                                    color = TextMuted, fontSize = 12.sp)
                            }
                            if (draftActive > 0) Text(
                                Settings.tr("$draftActive active",
                                    "$draftActive شغّال"),
                                color = Amber, fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold)
                        }
                        Text(Settings.tr("Genre", "النوع"),
                            color = TextMuted, fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(top = 18.dp,
                                bottom = 8.dp))
                        androidx.compose.foundation.layout.FlowRow(
                            horizontalArrangement =
                                Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            genres.forEach { (v, label) ->
                                FilterChip(modifier = Modifier.heightIn(min = 48.dp), selected = draftTopic == v,
                                    onClick = { draftTopic = v },
                                    label = { Text(label) },
                                    colors = FilterChipDefaults
                                        .filterChipColors(
                                            selectedContainerColor = Amber,
                                            selectedLabelColor = Color.Black,
                                            labelColor = TextMuted,
                                            containerColor = Bg))
                            }
                        }
                        Text(Settings.tr("Language", "اللغة"),
                            color = TextMuted, fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(top = 16.dp,
                                bottom = 8.dp))
                        androidx.compose.foundation.layout.FlowRow(
                            horizontalArrangement =
                                Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            languages.forEach { (v, label) ->
                                FilterChip(modifier = Modifier.heightIn(min = 48.dp), selected = draftLang == v,
                                    onClick = { draftLang = v },
                                    label = { Text(label) },
                                    colors = FilterChipDefaults
                                        .filterChipColors(
                                            selectedContainerColor = Amber,
                                            selectedLabelColor = Color.Black,
                                            labelColor = TextMuted,
                                            containerColor = Bg))
                            }
                        }
                        Text(Settings.tr("Sort", "الترتيب"),
                            color = TextMuted, fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(top = 16.dp,
                                bottom = 8.dp))
                        Row(horizontalArrangement =
                            Arrangement.spacedBy(8.dp)) {
                            sorts.forEach { (v, label) ->
                                FilterChip(modifier = Modifier.heightIn(min = 48.dp), selected = draftSort == v,
                                    onClick = { draftSort = v },
                                    label = { Text(label) },
                                    colors = FilterChipDefaults
                                        .filterChipColors(
                                            selectedContainerColor = Amber,
                                            selectedLabelColor = Color.Black,
                                            labelColor = TextMuted,
                                            containerColor = Bg))
                            }
                        }
                        Spacer(Modifier.height(22.dp))
                        Row(horizontalArrangement =
                            Arrangement.spacedBy(10.dp)) {
                            OutlinedButton(onClick = {
                                draftTopic = ""; draftLang = ""
                                draftSort = "popular"
                            }, modifier = Modifier.heightIn(min = 48.dp).weight(1f).height(50.dp),
                                colors = ButtonDefaults
                                    .outlinedButtonColors(
                                        contentColor = Amber),
                                shape = RoundedCornerShape(14.dp)) {
                                Text(Settings.tr("Clear", "امسح"),
                                    fontWeight = FontWeight.SemiBold)
                            }
                            Button(onClick = {
                                topic = draftTopic; lang = draftLang
                                sort = draftSort; showFilters = false
                                loadCatalog()
                            }, modifier = Modifier.heightIn(min = 48.dp).weight(1f).height(50.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = Amber,
                                    contentColor = Color.Black),
                                shape = RoundedCornerShape(14.dp)) {
                                Text(Settings.tr("Apply", "طبّق"),
                                    fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }
        }
        // The ONE bottom bar: Books / Reviews. No Discovery,
        // no duplicated Library. This host is only the reader
        // surface behind an opened book.
        SebModeBar(
            items = listOf(
                SebBarItem(Settings.tr("Books", "الكتب"),
                    androidx.compose.material.icons.Icons.Outlined.MenuBook),
                SebBarItem(Settings.tr("Reviews", "المراجعات"),
                    androidx.compose.material.icons.Icons.Outlined.Star),
            ),
            selectedIndex = 0,
            onSelect = { i ->
                val picked = if (i == 0) SebBooksMode.BOOKS
                    else SebBooksMode.REVIEWS
                if (onModeSelect != null) onModeSelect(picked)
                else if (i == 0) onBack()
            })
    }
}

/** Decode the entities EPUB XHTML actually uses. `&amp;`
 *  goes last so `&amp;nbsp;` stays literal text. */
internal fun decodeBookEntities(raw: String): String {
    var s = raw
    val named = listOf(
        "&nbsp;" to "\u00A0", "&shy;" to "\u00AD",
        "&hyphen;" to "-", "&mdash;" to "—",
        "&ndash;" to "–", "&hellip;" to "…",
        "&lsquo;" to "‘", "&rsquo;" to "’",
        "&ldquo;" to "“", "&rdquo;" to "”",
        "&laquo;" to "«", "&raquo;" to "»",
        "&bull;" to "•", "&middot;" to "·",
        "&quot;" to "\"", "&apos;" to "'",
        "&lt;" to "<", "&gt;" to ">")
    for ((entity, value) in named)
        s = s.replace(entity, value, ignoreCase = true)
    s = Regex("&#(x[0-9a-fA-F]+|[0-9]+);").replace(s) { m ->
        val body = m.groupValues[1]
        val code = if (body.startsWith("x", true))
            body.drop(1).toIntOrNull(16)
        else body.toIntOrNull()
        if (code == null || code !in 1..0x10FFFF ||
            code in 0xD800..0xDFFF) " "
        else String(Character.toChars(code))
    }
    return s.replace("&amp;", "&", ignoreCase = true)
}

/** EPUB XHTML -> semantic book text.
 *
 *  ROOT CAUSE of the screenshot gaps (v2.7.0, Shehab:
 *  "كلام بينه مسافة ليه خليه نفس الكتاب بالظبط"): book XHTML
 *  is hard-wrapped in the source file (the pictured lines
 *  are ~72 chars each), and the old extractor kept those
 *  formatting newlines while pagination split on EVERY
 *  newline and inserted a blank line — so each wrapped
 *  source line became a fake paragraph with a huge gap.
 *  In HTML a source newline is just a space; only block
 *  elements are paragraph breaks and <br> is a forced
 *  line break. This converter therefore marks block/<br>
 *  breaks with sentinels first, collapses all remaining
 *  source whitespace (the hard wraps) to single spaces,
 *  then restores the real breaks: blank line = paragraph,
 *  U+2028 = forced line inside a paragraph. Inline tags
 *  vanish without a space so <em>split</em> words and
 *  Arabic shaping stay intact. */
internal fun epubHtmlToText(raw: String): String {
    val paraMark = "\uE000"
    val lineMark = "\uE001"
    var s = raw.replace("\uE000", "").replace("\uE001", "")
        .replace(Regex("(?is)<script.*?</script>"), " ")
        .replace(Regex("(?is)<style.*?</style>"), " ")
        .replace(Regex("(?is)<head.*?</head>"), " ")
    // Preformatted text keeps its line breaks.
    s = Regex("(?is)<pre[^>]*>(.*?)</pre>").replace(s) { m ->
        paraMark + m.groupValues[1]
            .replace(Regex("<[^>]+>"), "")
            .replace("\r\n", "\n").replace('\r', '\n')
            .replace("\n", lineMark) + paraMark
    }
    s = s.replace(Regex("(?i)<hr[^>]*>"),
        paraMark + "***" + paraMark)
        .replace(Regex("(?i)<br[^>]*>"), lineMark)
        .replace(Regex(
            "(?i)</?(p|div|h[1-6]|li|ul|ol|blockquote|" +
                "section|article|header|footer|figure|" +
                "figcaption|table|tr|address|aside|main|" +
                "nav|pre)[^>]*>"), paraMark)
        .replace(Regex("(?i)</?(td|th)[^>]*>"), " ")
        .replace(Regex("<[^>]+>"), "")
    s = decodeBookEntities(s)
    // Every remaining newline/tab run is source formatting
    // (a wrapped line), never a paragraph break.
    s = s.replace(Regex("[ \\t\\r\\n\\u000B\\f]+"), " ")
        .replace(Regex(" *$paraMark *"), "\n\n")
        .replace(Regex(" *$lineMark *"), "\u2028")
        // <br><br> is a paragraph/scene break, not two
        // forced lines with a gap between them.
        .replace(Regex("\u2028{2,}"), "\n\n")
        .replace(Regex("\\n{3,}"), "\n\n")
    return s.trim()
}

/** EPUB text extraction: spine XHTML stripped to readable text. */
suspend fun epubText(ctx: Context, book: BookItem): String =
    withContext(Dispatchers.IO) {
        runCatching {
            val parts = mutableListOf<Pair<String, String>>()
            ctx.contentResolver.openInputStream(book.uri)?.use { ins ->
                ZipInputStream(ins).use { zip ->
                    var e = zip.nextEntry
                    var entries = 0; var totalChars = 0
                    while (e != null && entries < 1000 && totalChars < 4_000_000) {
                        entries++
                        val n = e.name.lowercase()
                        if ((n.endsWith(".xhtml") || n.endsWith(".html") ||
                                n.endsWith(".htm")) && !n.contains("toc") &&
                            !n.contains("nav") && !n.contains("cover")) {
                            val entryBytes = SafePaths.readCapped(zip, 2_000_000)
                            val raw = if (entryBytes == null) ""
                                else String(entryBytes, Charsets.UTF_8)
                            val text = epubHtmlToText(raw)
                            if (text.length > 80) {
                                parts += e.name to text.take(4_000_000 - totalChars)
                                totalChars += text.length
                            }
                        }
                        e = zip.nextEntry
                    }
                }
            }
            parts.sortedBy { it.first }.joinToString("\n\n") { it.second }
        }.getOrDefault("")
    }

/* Reader page geometry — ONE source of truth shared by
 * pagination and the rendered page, so the two can never
 * drift apart again.
 *
 * ROOT CAUSE of the repeat last-line clip (v2.6.8 -> v2.6.9,
 * Shehab: "اخر سطر لسا متاكل و مفيش سكرول"): pagination counted
 * CHARACTERS, not lines. A contents/dialogue/poetry page of
 * many short lines packs ~500 chars into ~45 rendered lines
 * (each short entry + its blank separator line), while the
 * page only fits ~19 whole lines. The fixed-height Text then
 * clipped the overflow mid-line, the clipped lines were
 * unreachable (no scroll), and turning the page jumped past
 * text that was never visible. No spare-line tweak can fix a
 * char budget; pagination below therefore wraps the text into
 * visual lines first and only ever places WHOLE lines inside
 * a floored line budget. v2.7.0 keeps that whole-line budget
 * (last line always fully inside the insets) but reconstructs
 * real paragraphs first — wrapped source lines join with a
 * space, only blank-line/indent breaks are paragraphs — and
 * returns reflowable paragraph chunks, not pre-wrapped lines,
 * so the renderer can justify them like a printed book with
 * a first-line indent instead of blank gaps. */
internal const val BOOK_PAGE_TOP_DP = 30f
/** Bottom inset of the text block: page number sits at
 *  [BOOK_PAGE_NUMBER_BOTTOM_DP] with ~12sp height, so this
 *  leaves a clear gap between the last text line and it.
 *  The live safe-area (nav/gesture bar) inset is added on
 *  top of both at render time and in [bookPageLines]. */
internal const val BOOK_PAGE_BOTTOM_DP = 50f
internal const val BOOK_PAGE_NUMBER_BOTTOM_DP = 14f
/** Small reserve for rounding on top of the measured reader
 *  size (v2.6.9: size is measured and the safe-area inset
 *  is counted separately, so the old 24dp display-vs-window
 *  reserve would just leave awkward empty space). The real
 *  safety margin is the spare line in [bookPageLines]. */
internal const val BOOK_WINDOW_RESERVE_DP = 4f

/** Whole text lines that fully fit on a page at the ACTUAL
 *  rendered line height (fontSize x system fontScale x line
 *  spacing). Floored (a fractional line is exactly a
 *  half-clipped last line), one spare line held back for
 *  font-metric variance, and the safe-area bottom inset
 *  subtracted so the last line also clears the nav bar. */
internal fun bookPageLines(screenHeightDp: Float, fontSize: Float,
        fontScale: Float, lineSpacing: Float,
        bottomInsetDp: Float = 0f): Int {
    val textH = (screenHeightDp - BOOK_PAGE_TOP_DP -
        BOOK_PAGE_BOTTOM_DP - BOOK_WINDOW_RESERVE_DP -
        bottomInsetDp.coerceIn(0f, 64f)).coerceAtLeast(96f)
    // 1.2 floor = the slider minimum; the old 1.4 floor
    // silently overrode tighter settings. Default is a
    // normal book 1.45 (see EpubReader).
    val lineH = (fontSize * fontScale.coerceAtLeast(0.5f) *
        lineSpacing.coerceAtLeast(1.2f)).coerceAtLeast(1f)
    // No spare line held back any more (v2.7.1: page 829
    // half-empty): the floored budget + 8dp reserve +
    // overflow self-correction in the reader already guard
    // the last line; the spare line only wasted a line.
    return kotlin.math.floor(textH / lineH).toInt()
        .coerceAtLeast(3)
}

/** Characters that fit one rendered line. Conservative glyph
 *  advance 0.53em plus the reader's 0.2sp letter spacing,
 *  both scaled by the system font scale: if the real font is
 *  narrower the page simply ends a little early, it can
 *  never spill a line past the bottom inset. */
internal fun bookCharsPerLine(screenWidthDp: Float,
        fontSize: Float, fontScale: Float,
        marginDp: Float, rtl: Boolean = false): Int {
    val textW = (screenWidthDp - marginDp * 2f).coerceAtLeast(96f)
    // Arabic glyphs advance narrower than Latin serif; the
    // Latin 0.53em estimate left Arabic pages visibly
    // half-empty (v2.7.1 p829). Overflow self-correction
    // in the reader remains the safety net.
    val advance = fontScale.coerceAtLeast(0.5f) *
        (fontSize * (if (rtl) 0.45f else 0.53f) + 0.2f)
    return kotlin.math.floor(textW / advance).toInt()
        .coerceAtLeast(8)
}

/** Approximate characters per page. ONLY for rescaling the
 *  saved reading position when settings change — real
 *  pagination is line-based ([paginateBookByLines]). */
internal fun bookCharsPerPage(screenWidthDp: Float,
        screenHeightDp: Float, fontSize: Float, fontScale: Float,
        lineSpacing: Float, marginDp: Float): Int {
    val perLine = bookCharsPerLine(screenWidthDp, fontSize,
        fontScale, marginDp)
    val lines = bookPageLines(screenHeightDp, fontSize,
        fontScale, lineSpacing)
    return (perLine * lines * 0.92f).toInt().coerceIn(40, 2600)
}

/** Paragraph kinds the reader typesets differently:
 *  prose/dialogue justified with a first-line indent,
 *  headings/scene breaks centred, lists hanging-indented,
 *  verse/forced lines ragged so short lines never stretch. */
internal enum class BookParagraphKind {
    PROSE, HEADING, SCENE, LIST, VERSE
}

internal data class BookParagraph(
    val text: String,
    val kind: BookParagraphKind,
    val blankBefore: Boolean = false)

private val bookSceneRegex =
    Regex("^([*•·.\\-—–_]\\s*){3,}$")
private val bookListRegex = Regex(
    "^([•·▪◦*]|[0-9]{1,3}[.)]|[A-Za-z][.)])\\s+\\S")
private val bookHeadingWords = listOf(
    "chapter", "part", "book", "section", "prologue",
    "epilogue", "introduction", "conclusion", "appendix",
    "الفصل", "الباب", "الجزء", "المقدمة", "المقدمه",
    "الخاتمة", "الخاتمه")

internal fun bookParagraphKind(text: String): BookParagraphKind {
    val t = text.trim()
    if (t.isEmpty()) return BookParagraphKind.PROSE
    if (bookSceneRegex.matches(t)) return BookParagraphKind.SCENE
    if (bookListRegex.containsMatchIn(t))
        return BookParagraphKind.LIST
    val words = t.split(Regex("\\s+")).filter { it.isNotEmpty() }
    val firstWord = words.firstOrNull()
        ?.trim(':', '·')?.lowercase()
    if (firstWord in bookHeadingWords &&
        t.length <= 100 && words.size <= 12) {
        // "Chapter 1 · Title" / "الفصل الأول" are headings;
        // "Part of the problem was…" is prose.
        val second = words.getOrNull(1)?.trim(':', '·')
        val numbered = second?.firstOrNull()?.isDigit() == true ||
            second?.lowercase() in setOf(
                "one", "two", "three", "four", "five", "six",
                "seven", "eight", "nine", "ten", "i", "ii",
                "iii", "iv", "v", "vi", "vii", "viii", "ix", "x")
        if (words.size <= 4 || numbered ||
            t.contains(':') || t.contains('·'))
            return BookParagraphKind.HEADING
    }
    val letters = t.filter { it.isLetter() }
    if (t.length <= 90 && words.size <= 12 &&
        letters.length >= 3 &&
        letters.count { it.isUpperCase() } * 100 /
            letters.length >= 82 &&
        t.none { it in ".!?؟" })
        return BookParagraphKind.HEADING
    if (t.contains('\u2028')) {
        val segments = t.split('\u2028')
            .filter { it.isNotBlank() }
        if (segments.size >= 3 ||
            (segments.size == 2 &&
                segments.sumOf { it.length } / segments.size <= 72))
            return BookParagraphKind.VERSE
    }
    return BookParagraphKind.PROSE
}

/** Dominant-script RTL test (Arabic/Hebrew vs Latin), used
 *  for reader direction, tap zones and fold mirroring. */
internal fun bookTextIsRtl(text: String): Boolean {
    var rtl = 0; var ltr = 0
    for (c in text.take(60_000)) {
        if (!c.isLetter()) continue
        if (c in '\u0590'..'\u08FF') rtl++ else ltr++
    }
    return rtl > 0 && rtl >= ltr
}

/** Dominant-script direction for one paragraph, so an
 *  English quote inside an Arabic book (and vice versa)
 *  typesets in its own direction, while an Arabic
 *  paragraph that merely starts with an English term
 *  stays RTL. */
internal fun bookParagraphIsRtl(text: String): Boolean =
    bookTextIsRtl(text)

/** Map a saved page onto a new pagination by book fraction
 *  (v2.7.0 density change): resume/bookmarks land at the
 *  same place in the book, at or just before it, instead
 *  of jumping ahead by the removed blank gaps. */
internal fun remapBookPage(oldPage: Int, oldPages: Int,
        newPages: Int): Int {
    if (newPages <= 0) return 0
    if (oldPages > 1) {
        val clamped = oldPage.coerceIn(0, oldPages - 1)
        return (clamped.toLong() * (newPages - 1) /
            (oldPages - 1)).toInt()
            .coerceIn(0, newPages - 1)
    }
    return (oldPage * 0.82f).toInt()
        .coerceIn(0, newPages - 1)
}

/**
 * Drag distance -> fold progress for a page turn (v2.7.2,
 * shared by the text reader and the PDF reader so both
 * settle identically). Next page: the fold is the bisector
 * between the grabbed fore-edge and the spine, softened
 * (1.55 widths, not 2) so the fold visibly follows the
 * finger instead of lagging half a screen behind it, yet
 * still starts flat wherever the finger grabs — no jump.
 * Previous page: the settling page's fold tracks the
 * finger 1:1. Pure/JVM.
 */
internal fun readerDragProgress(dispPx: Float,
        widthPx: Float, dir: Int, base: Float = 0f): Float {
    if (widthPx <= 0f) return base.coerceIn(0f, 1f)
    val scale = widthPx * if (dir > 0) 1.55f else 1.0f
    return (base + dispPx / scale).coerceIn(0f, 1f)
}

/**
 * Release decision: commit past the fold threshold or on a
 * forward flick, but a backward flick always settles the
 * page home — releasing can never flip it the wrong way
 * or commit a turn the finger already took back.
 * [velDirPxPerSec] is signed in the turn direction.
 * Pure/JVM.
 */
internal fun readerShouldCommit(p: Float,
        velDirPxPerSec: Float, dir: Int): Boolean {
    if (p <= 0.04f) return false
    if (velDirPxPerSec > 900f) return true
    if (velDirPxPerSec < -700f) return false
    return p > if (dir > 0) 0.16f else 0.20f
}

/** Commit/settle duration from fold progress [fromP]:
 *  proportional to the travel left, shorter on weak
 *  devices (fadeOnly) so the turn never feels heavy. */
internal fun readerSettleMs(fromP: Float,
        fadeOnly: Boolean): Int =
    ((1f - fromP.coerceIn(0f, 1f)) *
        if (fadeOnly) 380 else 520).toInt().coerceIn(220, 520)

/** Real contents from the book itself (v2.7.1): heading
 *  chunks the typesetter already recognises, in page order,
 *  de-duplicated. Empty when the book has no detectable
 *  headings — the UI then falls back to progress jumps and
 *  says so, instead of dressing 10% jumps up as chapters.
 *  Pure/JVM. */
internal fun bookTocEntries(pages: List<String>):
        List<Pair<String, Int>> {
    val out = mutableListOf<Pair<String, Int>>()
    val seen = mutableSetOf<String>()
    pages.forEachIndexed { idx, page ->
        for (chunk in page.split("\n")) {
            val t = chunk.trim()
            if (t.length in 3..90 &&
                bookParagraphKind(t) ==
                    BookParagraphKind.HEADING &&
                seen.add(normalizeBookTitle(t)))
                out += t to idx
        }
    }
    return out.take(200)
}

/** Translate direction for a selected word/phrase: Arabic
 *  text goes to English, everything else to Arabic (the
 *  reader's two languages). Pure/JVM. */
internal fun bookTranslatePair(text: String): String =
    if (bookTextIsRtl(text)) "ar|en" else "en|ar"

/** The sentence around [offset] in [pageText], for phrase
 *  highlight/translate from a long-press (Kindle-style
 *  selection without fragile drag handles). Pure/JVM. */
internal fun bookSentenceAt(pageText: String,
        offset: Int): String {
    if (pageText.isBlank()) return ""
    val at = offset.coerceIn(0, pageText.lastIndex)
    val ends = ".!?؟…\n"
    var start = at
    while (start > 0 && pageText[start - 1] !in ends) start--
    var end = at
    while (end < pageText.length && pageText[end] !in ends) end++
    if (end < pageText.length && pageText[end] != '\n') end++
    return pageText.substring(start, end)
        .replace(Regex("\\s+"), " ").trim()
}

private fun String.trimBook(): String = trim {
    it == ' ' || it == '\t' || it == '\u00A0' ||
        it in '\u2000'..'\u200A' || it == '\u202F' ||
        it == '\u205F' || it == '\u3000'
}

private fun collapseBookSpaces(s: String): String {
    val collapsed = s
        .replace(Regex("[ \\t\\u000B\\f]+"), " ").trimBook()
    // A soft hyphen INSIDE a line is invisible markup and
    // goes; a TRAILING one is the word-split marker
    // joinBookFragments needs to rejoin a split word
    // with no space, so it must survive until
    // the join (stripping it here turned the split into
    // "labo riously"). Any marker still left after all
    // joins is removed in bookParagraphs.
    return if (collapsed.endsWith('\u00AD'))
        collapsed.dropLast(1).replace("\u00AD", "") + "\u00AD"
    else collapsed.replace("\u00AD", "")
}

private val bookCompoundHeads = setOf(
    "well", "long", "short", "high", "low", "full",
    "half", "first", "second", "third", "two", "three",
    "dead", "self", "cross", "all", "ever", "never",
    "mid", "pre", "post", "anti", "non", "multi", "over",
    "under", "inter", "trans", "super", "sub", "semi",
    "auto", "ill", "old", "new", "good", "bad", "big",
    "small", "hard", "soft", "open", "free", "black",
    "white", "dark", "light", "hot", "cold", "top",
    "left", "right", "front", "back", "one")
private val bookCompoundTails = setOf(
    "known", "alive", "term", "time", "line", "hand",
    "made", "free", "based", "driven", "hearted",
    "minded", "spirited", "tempered", "natured",
    "looking", "going", "coming", "running", "working",
    "living", "thinking", "speaking", "reading",
    "writing", "standing", "sitting", "lying")

/** Join two wrapped-line fragments into continuous prose:
 *  a space normally, nothing after a soft hyphen / slash /
 *  opening quote or before closing punctuation, and
 *  dehyphenation for a word split at the line end
 *  ("labo-" + "riously" -> "laboriously") while keeping
 *  real compounds ("dead-" + "alive", "Anglo-" + "Saxon"). */
private fun joinBookFragments(leftRaw: String,
        rightRaw: String): String {
    val left = leftRaw.trimEnd()
    val right = rightRaw.trimStart()
    if (left.isEmpty()) return right
    if (right.isEmpty()) return left
    if (left.endsWith('\u00AD')) return left.dropLast(1) + right
    val last = left.last(); val first = right.first()
    if (last == '-' && left.length >= 2 &&
        left[left.length - 2].isLetter() && first.isLetter()) {
        val leftWord = left.dropLast(1)
            .takeLastWhile { it.isLetter() }.lowercase()
        val rightWord = right.takeWhile { it.isLetter() }
            .lowercase()
        val arabic = left[left.length - 2] in
            '\u0600'..'\u06FF' && first in '\u0600'..'\u06FF'
        val keep = !arabic && (first.isUpperCase() ||
            leftWord.length <= 1 ||
            leftWord in bookCompoundHeads ||
            rightWord in bookCompoundTails)
        return if (keep) left + right
            else left.dropLast(1) + right
    }
    if (last == '\u0640' && first in '\u0600'..'\u06FF')
        return left.dropLast(1) + right
    if (last == '/' || last == '–' ||
        last in "([{\"“‘" ||
        first in ",.;:!?%)]}،؛؟")
        return left + right
    return "$left $right"
}

private val bookFunctionWords = setOf(
    "the", "a", "an", "and", "or", "but", "of", "to",
    "in", "on", "at", "for", "with", "by", "from", "as",
    "is", "was", "were", "are", "be", "been", "that",
    "this", "it", "he", "she", "they", "we", "you",
    "not", "no", "any", "some", "more", "most", "other",
    "into", "over", "after", "before", "when", "while",
    "if", "then", "than", "so", "such", "own", "same",
    "can", "could", "will", "would", "shall", "should",
    "may", "might", "must", "do", "does", "did", "have",
    "has", "had", "في", "من", "إلى", "على", "أن", "إن",
    "ما", "لا", "لم", "لن", "هو", "هي", "كان", "كانت",
    "مع", "عن", "بعد", "قبل", "عند", "لدى", "بين",
    "غير", "كل", "أي", "هذا", "هذه", "ذلك", "التي",
    "الذي")

/** 0 = real paragraph boundary, 1 = weak fragment signal,
 *  2 = strong signal that [next] continues [prev]'s
 *  sentence, 3 = unambiguous word split at the line end
 *  (hyphen / soft hyphen between letters). Used only
 *  across blank lines, for EPUBs that turned every
 *  printed line into its own block. */
private fun bookFragmentBoundary(prev: String,
        next: String): Int {
    if (prev.contains('\u2028') || next.contains('\u2028'))
        return 0
    val p = prev.trimBook(); val n = next.trimBook()
    if (p.isEmpty() || n.isEmpty()) return 0
    val last = p.last(); val first = n.first()
    // A word split across blocks continues however short
    // the fragments are — checked before the length/kind
    // guards below, which exist for the weaker signals.
    // Letters on both sides keep scene breaks ("---")
    // and ranges from counting as a split word.
    if ((last == '-' || last == '\u00AD') &&
        p.length >= 2 && p[p.length - 2].isLetter() &&
        first.isLetter()) return 3
    if (bookParagraphKind(prev) != BookParagraphKind.PROSE ||
        bookParagraphKind(next) != BookParagraphKind.PROSE)
        return 0
    if (p.length !in 32..180) return 0
    val core = p.trimEnd('"', '\'', '”', '’', ')', ']', '}')
    if (core.lastOrNull() in setOf('.', '!', '?', '…', '؟', '。'))
        return 0
    if (last == ':') return 0
    if (first in "\"“‘'([{•·-—–") return 0
    val prevWord = core.takeLastWhile { it.isLetter() }
        .lowercase()
    val arabicContinuation = last in '\u0600'..'\u06FF' &&
        first in '\u0600'..'\u06FF'
    if (last == ',' || last == ';' || last == '،' ||
        last == '؛' || prevWord in bookFunctionWords ||
        first.isLowerCase() || first.isDigit() ||
        arabicContinuation)
        return 2
    return if (p.length in 55..115 && first.isUpperCase())
        1 else 0
}

private fun bookLineIndent(line: String): Int {
    var width = 0
    for (c in line) when {
        c == '\t' -> width += 4
        c == ' ' || c == '\u00A0' -> width += 1
        c in '\u2000'..'\u200A' -> width += 2
        else -> return width
    }
    return width
}

/** Reconstruct the book's real paragraphs from extracted
 *  text. A single newline is a wrapped line and joins with
 *  a space (dehyphenated when needed); only a blank line
 *  or a first-line indent starts a new paragraph.
 *  Headings, scene breaks and list items break even
 *  without a blank line, and a run of blank-separated
 *  printed-line fragments (PDF-converted EPUBs) merges
 *  back into the continuous paragraph it came from.
 *  Forced breaks (U+2028, from <br>) stay inside their
 *  paragraph for verse/addresses. */
internal fun bookParagraphs(text: String): List<BookParagraph> {
    if (text.isBlank()) return emptyList()
    val normalized = text.replace("\r\n", "\n")
        .replace('\r', '\n').replace("\u2029", "\n\n")
    data class Raw(val text: String, val blankBefore: Boolean)
    val raw = mutableListOf<Raw>()
    var cur: StringBuilder? = null
    var curBlankBefore = false
    var curIsList = false
    var prevIndent = 0
    var prevWasHeading = false
    var pendingBlank = false
    fun finish() {
        cur?.let {
            val t = it.toString().trimBook()
            if (t.isNotEmpty()) raw += Raw(t, curBlankBefore)
        }
        cur = null; curIsList = false
    }
    for (physical in normalized.split('\n')) {
        val line = physical.trimBook()
        if (line.isEmpty()) {
            finish(); pendingBlank = true
            prevIndent = 0; prevWasHeading = false
            continue
        }
        val indent = bookLineIndent(physical)
        var clean = line.split('\u2028')
            .joinToString("\u2028") { collapseBookSpaces(it) }
            .trim('\u2028', ' ')
        if (clean.isEmpty()) continue
        // <br> after every printed line (PDF-converted
        // EPUB): long segments that mostly end mid-sentence
        // are wrapped prose, not verse — rejoin them.
        // Short segments (poetry, addresses) keep breaks.
        val forced = clean.split('\u2028')
            .filter { it.isNotBlank() }
        if (forced.size >= 3 &&
            forced.sumOf { it.length } / forced.size >= 48) {
            val terminal = forced.dropLast(1).count { seg ->
                seg.trimEnd('"', '\'', '”', '’')
                    .lastOrNull() in
                    setOf('.', '!', '?', '…', '؟')
            }
            if (terminal * 3 <= forced.size - 1)
                clean = forced.reduce { acc, seg ->
                    joinBookFragments(acc, seg) }
        }
        val kind = bookParagraphKind(clean)
        val headingLike = kind == BookParagraphKind.HEADING ||
            kind == BookParagraphKind.SCENE
        val listLike = kind == BookParagraphKind.LIST
        val indentBreak = cur != null && !curIsList &&
            indent >= 2 && indent > prevIndent + 1
        val breakBefore = cur != null &&
            (headingLike || listLike || prevWasHeading ||
                indentBreak)
        when {
            cur == null -> {
                cur = StringBuilder(clean)
                curBlankBefore = pendingBlank
                curIsList = listLike
            }
            breakBefore -> {
                finish()
                cur = StringBuilder(clean)
                curBlankBefore = pendingBlank
                curIsList = listLike
            }
            else -> cur = StringBuilder(
                joinBookFragments(cur.toString(), clean))
        }
        pendingBlank = false
        prevIndent = indent
        prevWasHeading = headingLike
    }
    finish()
    // Merge printed-line fragment runs across blank lines.
    // A run of 3+ fragment blocks is the converter-chopped
    // pattern (the screenshot: every printed line its own
    // block) and merges whole. An isolated PAIR merges
    // only on an unambiguous word split (signal 3): a
    // blank line is explicit paragraph markup, and one
    // block ending mid-sentence with the next starting
    // lowercase is just as often two real paragraphs
    // (dialogue, Arabic prose with no case signal) —
    // merging those destroyed real paragraph breaks and
    // with them widow/orphan control, which then had no
    // paragraph boundary left to keep off the page foot.
    val merged = mutableListOf<Raw>()
    var i = 0
    while (i < raw.size) {
        var runEnd = i
        while (runEnd + 1 < raw.size &&
            raw[runEnd + 1].blankBefore &&
            bookFragmentBoundary(raw[runEnd].text,
                raw[runEnd + 1].text) > 0)
            runEnd++
        val mergeEnd = when {
            runEnd - i + 1 >= 3 -> runEnd
            runEnd > i && bookFragmentBoundary(raw[i].text,
                raw[i + 1].text) == 3 -> i + 1
            else -> i
        }
        var combined = raw[i].text
        for (k in i + 1..mergeEnd)
            combined = joinBookFragments(combined, raw[k].text)
        merged += Raw(combined, raw[i].blankBefore)
        i = mergeEnd + 1
    }
    return merged.map {
        // Drop any soft-hyphen marker no join consumed
        // (end of book, verse line end): it is markup,
        // never visible text.
        val text = it.text.replace("\u00AD", "")
        BookParagraph(text, bookParagraphKind(text),
            it.blankBefore)
    }
}

/** One estimated visual line plus the separator that
 *  rejoins it to the previous line when a page chunk is
 *  reconstructed as continuous text: " " for a wrapped
 *  line, "" for a hard-split word fragment, U+2028 for a
 *  forced break. Rejoining (instead of returning
 *  pre-wrapped lines) is what lets the renderer justify
 *  the paragraph like a printed book. */
internal data class WrappedBookLine(
    val text: String, val separatorBefore: String)

/** First/rest line capacities: prose reserves ~1em for the
 *  first-line indent, lists for the hanging indent, bold
 *  headings for their wider glyphs. */
private fun bookParagraphCapacities(
        kind: BookParagraphKind, cpl: Int): Pair<Int, Int> =
    when (kind) {
        BookParagraphKind.PROSE -> (cpl - 2) to cpl
        BookParagraphKind.LIST -> cpl to (cpl - 2)
        BookParagraphKind.HEADING -> {
            val cap = (cpl * 0.92f).toInt().coerceAtLeast(6)
            cap to cap
        }
        BookParagraphKind.SCENE,
        BookParagraphKind.VERSE -> cpl to cpl
    }

private fun bookWordSplitAt(word: String, cap: Int): Int {
    if (word.length <= cap) return word.length
    val minSplit = (cap / 2).coerceAtLeast(3)
    var best = -1
    for (i in minSplit..minOf(cap, word.length - 1))
        if (word[i - 1] == '-' || word[i - 1] == '/') best = i
    return if (best > 0) best else cap
}

/** Greedy word-wrap of one paragraph into visual lines of
 *  at most [charsPerLine] characters — the lines the
 *  renderer will produce (or fewer, if glyphs are narrower
 *  than the conservative advance). Over-long words (URLs)
 *  hard-split so their line cost is still counted. */
internal fun wrapBookParagraphLines(paragraph: String,
        charsPerLine: Int, firstLineChars: Int,
        restLineChars: Int): List<WrappedBookLine> {
    val cpl = charsPerLine.coerceAtLeast(8)
    val firstCap = firstLineChars.coerceIn(6, cpl)
    val restCap = restLineChars.coerceIn(6, cpl)
    val lines = mutableListOf<WrappedBookLine>()
    val segments = paragraph.split('\u2028')
    segments.forEachIndexed { segIndex, segment ->
        val words = segment.split(Regex("\\s+"))
            .filter { it.isNotEmpty() }
        if (words.isEmpty()) return@forEachIndexed
        var cur = StringBuilder()
        var curSep = if (segIndex == 0) "" else "\u2028"
        fun capacity(): Int =
            if (lines.isEmpty()) firstCap else restCap
        fun flush() {
            if (cur.isNotEmpty()) {
                lines += WrappedBookLine(cur.toString(), curSep)
                cur = StringBuilder(); curSep = " "
            }
        }
        for (rawWord in words) {
            var word = rawWord.replace("\u00AD", "")
            while (word.isNotEmpty()) {
                val cap = capacity()
                when {
                    cur.isEmpty() && word.length <= cap -> {
                        cur.append(word); word = ""
                    }
                    cur.isNotEmpty() &&
                        cur.length + 1 + word.length <= cap -> {
                        cur.append(' ').append(word); word = ""
                    }
                    cur.isNotEmpty() -> flush()
                    else -> {
                        // Over-long word: split at a hyphen/
                        // slash if one is in range, else hard.
                        val splitAt = bookWordSplitAt(word, cap)
                        lines += WrappedBookLine(
                            word.substring(0, splitAt), curSep)
                        curSep = ""
                        word = word.substring(splitAt)
                    }
                }
            }
        }
        flush()
    }
    return lines
}

internal fun wrapBookParagraph(paragraph: String,
        charsPerLine: Int,
        firstLineChars: Int? = null): List<String> {
    val cpl = charsPerLine.coerceAtLeast(8)
    val (first, rest) = bookParagraphCapacities(
        bookParagraphKind(paragraph), cpl)
    return wrapBookParagraphLines(paragraph, cpl,
        firstLineChars ?: first, rest).map { it.text }
}

/** Paginate by WHOLE visual lines (v2.6.9 last-line fix,
 *  kept): a page never holds more than [linesPerPage]
 *  estimated lines, so its last line always renders fully
 *  inside the page insets. v2.7.0: paragraphs are
 *  reconstructed first ([bookParagraphs]) and each page
 *  returns reflowable paragraph chunks joined by single
 *  newlines — no pre-wrapped lines, no blank separator
 *  lines — so the renderer justifies continuous prose
 *  with a first-line indent, exactly like the book.
 *  Widow/orphan control and heading keep-with-next match
 *  print typesetting. No text is lost: words are
 *  preserved in order. */
internal fun paginateBookByLines(text: String,
        charsPerLine: Int, linesPerPage: Int,
        // Cooperative cancellation: whole-book pagination is
        // a long CPU loop with no suspension points, so a
        // cancelled LaunchedEffect (font/margin change, book
        // closed) used to keep burning a Default thread to
        // completion and queue the NEW pagination behind it.
        // Checked every 64 paragraphs; false aborts with
        // CancellationException, which callers must not
        // surface as an error.
        shouldContinue: () -> Boolean = { true }): List<String> {
    if (text.isBlank()) return emptyList()
    val cpl = charsPerLine.coerceAtLeast(8)
    val budget = linesPerPage.coerceAtLeast(3)
    val prepared = bookParagraphs(text).mapIndexed { i, p ->
        if (i % 64 == 0 && !shouldContinue())
            throw CancellationException("pagination superseded")
        val (first, rest) = bookParagraphCapacities(p.kind, cpl)
        p to wrapBookParagraphLines(p.text, cpl, first, rest)
    }.filter { it.second.isNotEmpty() }
    val pages = mutableListOf<String>()
    var curChunks = mutableListOf<String>()
    var curLines = 0
    fun flushPage() {
        if (curChunks.isNotEmpty())
            pages += curChunks.joinToString("\n")
        curChunks = mutableListOf(); curLines = 0
    }
    prepared.forEachIndexed { index, (paragraph, lines) ->
        if (index % 64 == 0 && !shouldContinue())
            throw CancellationException("pagination superseded")
        var i = 0
        var firstChunk = true
        while (i < lines.size) {
            val room = budget - curLines
            if (room <= 0) { flushPage(); continue }
            val remaining = lines.size - i
            val nextLines = prepared.getOrNull(index + 1)
                ?.second?.size ?: 0
            // A heading/scene break never sits alone at the
            // foot of a page: it moves with its first lines.
            val keepWithNext = firstChunk && nextLines > 0 &&
                (paragraph.kind == BookParagraphKind.HEADING ||
                    paragraph.kind == BookParagraphKind.SCENE)
            if (curChunks.isNotEmpty() && keepWithNext &&
                room < remaining + minOf(2, nextLines)) {
                flushPage(); continue
            }
            // Orphan: one lone first line of a paragraph at
            // the page foot moves to the next page.
            if (curChunks.isNotEmpty() && firstChunk &&
                paragraph.kind == BookParagraphKind.PROSE &&
                remaining > 1 && room == 1) {
                flushPage(); continue
            }
            // Short paragraph that would leave a widow line
            // moves whole; longer ones adjust below.
            if (curChunks.isNotEmpty() && firstChunk &&
                remaining in 3..4 && remaining == room + 1) {
                flushPage(); continue
            }
            var take = minOf(room, remaining)
            // Widow: never leave a single last line for the
            // next page when one line can move with it.
            if (remaining - take == 1 && take >= 3) take -= 1
            val chunk = buildString {
                for (k in i until i + take) {
                    if (k > i) append(lines[k].separatorBefore)
                    append(lines[k].text)
                }
            }
            curChunks += chunk
            curLines += take
            i += take; firstChunk = false
            if (i < lines.size) flushPage()
        }
    }
    flushPage()
    return pages
}

/** On-device extractive summary: score sentences by word
 *  frequency + position, return top ones in original order.
 *  Honestly labelled in UI; no cloud, works offline. */
fun extractiveSummary(text: String, maxSentences: Int = 10): String {
    val clean = text.replace(Regex("\\s+"), " ").trim()
    if (clean.length < 400) return clean
    val sentences = clean.split(Regex("(?<=[.!?])\\s+"))
        .map { it.trim() }.filter { it.length in 40..320 }
    if (sentences.size <= maxSentences) return sentences.joinToString(" ")
    val stop = setOf("the","and","that","with","from","this","were",
        "have","been","will","would","there","their","which","when",
        "what","your","into","than","then","them","they","over")
    val freq = mutableMapOf<String, Int>()
    clean.lowercase().split(Regex("[^a-z]+")).forEach { w ->
        if (w.length > 3 && w !in stop) freq[w] = (freq[w] ?: 0) + 1 }
    val scored = sentences.mapIndexed { i, sent ->
        val words = sent.lowercase().split(Regex("[^a-z]+"))
            .filter { it.length > 3 && it !in stop }
        val score = if (words.isEmpty()) 0.0 else
            words.sumOf { (freq[it] ?: 0).toDouble() } / words.size +
            if (i < sentences.size / 10) 1.5 else 0.0
        i to score
    }
    val top = scored.sortedByDescending { it.second }
        .take(maxSentences).map { it.first }.sorted()
    return top.joinToString(" ") { sentences[it] }
}

/** Page text typeset like the printed book (v2.7.0) with
 *  this page's highlights painted on. Shared by the paged
 *  (curl) and scroll reader modes. Paragraph chunks are
 *  separated by single newlines; each gets its own
 *  direction (Arabic RTL / English LTR by dominant
 *  script), prose is justified with a first-line
 *  indent (never on the page's first chunk, which may be
 *  a continuation), headings/scene breaks centre, lists
 *  hang, verse stays ragged. No blank lines anywhere. */
internal fun bookAnnotated(raw: String,
        highlights: List<BooksStore.Highlight>,
        fontSize: Float = 19f) =
    buildAnnotatedString {
        append(raw)
        var start = 0
        var chunkIndex = 0
        while (start <= raw.length) {
            val nl = raw.indexOf('\n', start)
            val end = if (nl < 0) raw.length else nl
            if (end > start) {
                val chunk = raw.substring(start, end)
                val kind = bookParagraphKind(chunk)
                val rtl = bookParagraphIsRtl(chunk)
                val indent = (fontSize * 1.0f).sp
                val style = when (kind) {
                    BookParagraphKind.HEADING,
                    BookParagraphKind.SCENE -> ParagraphStyle(
                        textAlign = TextAlign.Center,
                        textDirection = if (rtl)
                            TextDirection.Rtl
                        else TextDirection.Ltr)
                    BookParagraphKind.LIST -> ParagraphStyle(
                        textAlign = TextAlign.Start,
                        textDirection = if (rtl)
                            TextDirection.Rtl
                        else TextDirection.Ltr,
                        textIndent = TextIndent(
                            firstLine = 0.sp, restLine = indent))
                    BookParagraphKind.VERSE -> ParagraphStyle(
                        textAlign = TextAlign.Start,
                        textDirection = if (rtl)
                            TextDirection.Rtl
                        else TextDirection.Ltr)
                    BookParagraphKind.PROSE -> ParagraphStyle(
                        textAlign = TextAlign.Justify,
                        textDirection = if (rtl)
                            TextDirection.Rtl
                        else TextDirection.Ltr,
                        textIndent = TextIndent(
                            firstLine = if (chunkIndex == 0)
                                0.sp else indent,
                            restLine = 0.sp))
                }
                addStyle(style, start, end)
                if (kind == BookParagraphKind.HEADING)
                    addStyle(SpanStyle(
                        fontWeight = FontWeight.SemiBold),
                        start, end)
            }
            if (nl < 0) break
            start = nl + 1
            chunkIndex++
        }
        highlights.forEach { h ->
            var from = 0
            while (true) {
                val at = raw.indexOf(h.word, from, true)
                if (at < 0) break
                addStyle(SpanStyle(background =
                    Amber.copy(alpha = 0.38f)),
                    at, at + h.word.length)
                from = at + h.word.length
            }
        }
    }

/** Pagination cache key: book + exact text identity +
 *  layout inputs (charsPerLine/linesPerPage already encode
 *  font size, line spacing, margins, screen size and the
 *  overflow trim). Pure/JVM. */
internal fun paginationCacheKey(bookId: String, text: String,
        charsPerLine: Int, linesPerPage: Int): String =
    bookId + "|" + text.length + "|" + text.hashCode() +
        "|" + charsPerLine + "|" + linesPerPage

/** One-entry pagination cache: reopening the same book at
 *  the same layout (the common case) skips whole-book
 *  repagination entirely. One entry bounds memory to a
 *  single book's pages; very large books are not retained. */
@Volatile private var paginationCacheKeyHeld: String? = null
@Volatile private var paginationCachePages: List<String>? = null
internal fun cachedPagination(key: String): List<String>? =
    if (key == paginationCacheKeyHeld) paginationCachePages
    else null
internal fun storePagination(key: String, textLength: Int,
        pages: List<String>) {
    if (textLength > 2_000_000) return
    paginationCacheKeyHeld = key
    paginationCachePages = pages
}

@Composable
fun EpubReader(book: BookItem, onBack: () -> Unit) {
    val ctx = LocalContext.current
    var text by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(true) }
    val prefs = remember { BooksStore.prefs(ctx) }
    var fontSize by remember { mutableFloatStateOf(prefs.getFloat("font2", 18f)) }
    var theme by remember { mutableStateOf(prefs.getString("theme", "dark") ?: "dark") }
    // Normal book line spacing by default (v2.7.0); a
    // spacing Shehab chose himself stays stored and kept.
    var lineSpacing by remember { mutableFloatStateOf(prefs.getFloat("line2", 1.45f)) }
    // Reading direction from the book itself: Arabic books
    // turn pages right-to-left (tap zones, drag, fold).
    val bookRtl = remember(text, book.title) {
        if (text.isNotBlank()) bookTextIsRtl(text)
        else isArabicTitle(book.title)
    }
    // Normal margins, full-width text (v2.7.1 trial: huge side
    // margins / narrow column). New key + 18dp default so a big
    // margin2 stored by older builds no longer narrows the page;
    // slider range capped at a sane 32dp.
    var margin by remember { mutableFloatStateOf(
        prefs.getFloat("margin3", 18f).coerceIn(12f, 32f)) }
    var brightness by remember { mutableFloatStateOf(prefs.getFloat("bright", 1f)) }
    // Warm night filter (Moon+/Librera eye-protection):
    // amber veil over the page, independent of brightness.
    var warm by remember { mutableFloatStateOf(
        prefs.getFloat("warm", 0f).coerceIn(0f, 1f)) }
    var autoScroll by remember { mutableStateOf(false) }
    var autoSpeed by remember { mutableFloatStateOf(
        prefs.getFloat("auto_speed", 1f).coerceIn(0.3f, 3f)) }
    var ttsRate by remember { mutableFloatStateOf(
        prefs.getFloat("tts_rate", 1f).coerceIn(0.6f, 1.6f)) }
    var keepOn by remember { mutableStateOf(prefs.getBoolean("keep_on", false)) }
    var serif by remember { mutableStateOf(prefs.getBoolean("serif", true)) }
    val config = androidx.compose.ui.platform.LocalConfiguration.current
    val density = androidx.compose.ui.platform.LocalDensity.current
    val fontScale = density.fontScale
    // Safe-area bottom inset (nav/gesture bar) in dp: the
    // last line and the page number must clear it too.
    val safeBottomDp = with(density) {
        WindowInsets.safeDrawing.getBottom(density).toDp().value
    }.coerceIn(0f, 64f)
    // Actual measured reader size (dp), not the display size:
    // the host may give the reader less than the full screen
    // (bars, mini-player), and pagination must fit the box
    // the text really renders in. Config is only the
    // pre-measure fallback for the first frame.
    var measuredW by remember { mutableFloatStateOf(0f) }
    var measuredH by remember { mutableFloatStateOf(0f) }
    val readerW = if (measuredW > 0f) measuredW
        else config.screenWidthDp.toFloat()
    val readerH = if (measuredH > 0f) measuredH
        else config.screenHeightDp.toFloat()
    // Scroll mode (v2.6.9, "مفيش سكرول"): vertical scroll
    // through pages instead of page turns, for readers who
    // prefer it and as a guaranteed no-clip path.
    var scrollMode by remember {
        mutableStateOf(prefs.getBoolean("scroll_mode", false)) }
    // Page turn: Slide (reference default) / Curl / Scroll,
    // chosen in the Books menu; scroll_mode stays in step.
    val pageTurn = remember { BooksPrefs.pageTurn(ctx) }
    val scrollListState = rememberLazyListState()
    // Overflow self-correction: if the real font metrics ever
    // beat the conservative estimate and a page still reports
    // didOverflowHeight, shrink the line budget and
    // repaginate instead of clipping the last line.
    var overflowTrim by remember(book.id) { mutableIntStateOf(0) }
    LaunchedEffect(fontSize, lineSpacing, margin, serif) {
        overflowTrim = 0
    }
    fun charsFor(font: Float, line: Float, marg: Float): Int =
        bookCharsPerPage(readerW, readerH, font, fontScale,
            line, marg)
    // v2.7.0 paragraph reconstruction removes the blank
    // gaps, so pages hold more text: the saved page is
    // remapped by book fraction once the new page count is
    // known (below), per book, instead of jumping ahead.
    val savedPage0 = remember(book.id) {
        BooksStore.page(ctx, book.id) }
    val savedPages0 = remember(book.id) {
        BooksStore.pages(ctx, book.id) }
    var resumeRemapPending by remember(book.id) {
        mutableStateOf(savedPage0 > 0 &&
            !prefs.getBoolean("paginate_v272:" + book.id,
                false)) }
    var page by remember {
        val saved = savedPage0
        // One-time migrations so resume lands at the same place
        // in the book when pagination density changes.
        val migrated = when {
            resumeRemapPending -> saved
            saved > 0 &&
                !prefs.getBoolean("paginate_v267", false) -> {
                val oldChars = (2050f * 20f / fontSize)
                    .coerceAtLeast(1f)
                (saved * oldChars /
                    charsFor(fontSize, lineSpacing, margin)).toInt()
            }
            saved > 0 &&
                !prefs.getBoolean("paginate_v268", false) -> {
                // v2.6.7 estimate, reproduced only to rescale
                // the saved page onto the v2.6.8 density.
                val textW = (config.screenWidthDp - margin * 2f)
                    .coerceAtLeast(170f)
                val textH = (config.screenHeightDp - 158f)
                    .coerceAtLeast(280f)
                val oldChars = (textW / (fontSize * fontScale *
                    0.50f) * (textH / (fontSize * fontScale *
                    lineSpacing.coerceAtLeast(1.4f))) * 0.90f)
                    .coerceIn(320f, 2600f)
                (saved * oldChars /
                    charsFor(fontSize, lineSpacing, margin)).toInt()
            }
            saved > 0 &&
                !prefs.getBoolean("paginate_v269", false) -> {
                // v2.6.9 line-based pagination: prose density
                // is ~2% lower than the v2.6.8 char estimate,
                // so nudge the saved page to stay in place.
                // Short-line books gain pages; landing a little
                // early there is the safe direction.
                (saved * 1.02f).toInt()
            }
            else -> saved
        }
        prefs.edit().putBoolean("paginate_v267", true)
            .putBoolean("paginate_v268", true)
            .putBoolean("paginate_v269", true).apply()
        mutableIntStateOf(migrated)
    }
    var bmTick by remember { mutableIntStateOf(0) }
    var showChrome by remember { mutableStateOf(true) }
    var showHint by remember { mutableStateOf(true) }
    var showOptions by remember { mutableStateOf(false) }
    var showToc by remember { mutableStateOf(false) }
    var searchQ by remember { mutableStateOf("") }
    // Page fold state (v2.6.7): while dragging, dragP is set
    // directly from the finger (no coroutine lag, exact follow);
    // on release the Animatable takes over for commit/settle.
    val curl = remember { androidx.compose.animation.core.Animatable(0f) }
    var dragP by remember { mutableFloatStateOf(-1f) }
    var curlJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var curlDir by remember { mutableIntStateOf(1) }
    var curling by remember { mutableStateOf(false) }
    var grabY by remember { mutableFloatStateOf(0.6f) }
    val readerScope = rememberCoroutineScope()
    var coverOpen by remember { mutableStateOf(true) }
    LaunchedEffect(Unit) {
        kotlinx.coroutines.delay(if (Motion.fadeOnly) 250 else 650)
        coverOpen = false
    }
    // Reading time stats.
    DisposableEffect(book.id) {
        val started = System.currentTimeMillis()
        onDispose {
            BooksStore.addReadingSeconds(ctx,
                (System.currentTimeMillis() - started) / 1000)
        }
    }
    // Highlights + dictionary + TTS.
    var hlTick by remember { mutableIntStateOf(0) }
    var wordDialog by remember { mutableStateOf<String?>(null) }
    var sentenceText by remember { mutableStateOf("") }
    var dictText by remember { mutableStateOf("") }
    var noteText by remember { mutableStateOf("") }
    var layoutResult by remember {
        mutableStateOf<androidx.compose.ui.text.TextLayoutResult?>(null) }
    var speaking by remember { mutableStateOf(false) }
    val tts = remember {
        var engine: android.speech.tts.TextToSpeech? = null
        engine = android.speech.tts.TextToSpeech(ctx) { status ->
            if (status == android.speech.tts.TextToSpeech.SUCCESS) {
                engine?.language = if (Settings.isArabic)
                    java.util.Locale("ar") else java.util.Locale.ENGLISH
            }
        }
        engine
    }
    DisposableEffect(Unit) {
        onDispose { runCatching { tts?.stop(); tts?.shutdown() } }
    }
    LaunchedEffect(book.id) {
        loading = true
        try {
            text = kotlinx.coroutines.withTimeoutOrNull(30_000) {
                epubText(ctx, book) } ?: ""
        } finally { loading = false }
    }
    // Chrome auto-hides while reading and does NOT come back on
    // page turns — only tap centre/top or swipe down shows it.
    LaunchedEffect(showChrome) {
        if (showChrome) { kotlinx.coroutines.delay(3500); showChrome = false }
    }
    LaunchedEffect(Unit) {
        kotlinx.coroutines.delay(4500); showHint = false
    }
    DisposableEffect(keepOn) {
        val window = (ctx as? android.app.Activity)?.window
        if (keepOn) window?.addFlags(
            android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose { window?.clearFlags(
            android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    }
    // Line-based pagination (v2.6.9): wrap first, then place
    // only whole lines inside the floored budget (spare line
    // + page-number clearance + safe-area inset included).
    val charsPerLine = bookCharsPerLine(readerW, fontSize,
        fontScale, margin, rtl = bookRtl)
    val linesPerPage = (bookPageLines(readerH, fontSize,
        fontScale, lineSpacing, safeBottomDp) - overflowTrim - 1)
        .coerceAtLeast(3)
    val charsPerPage = (charsPerLine * linesPerPage * 0.92f)
        .toInt().coerceAtLeast(40)
    // Pagination OFF the main thread (v2.6.9 hang: wrapping up
    // to 4M chars inside composition froze Books on open and
    // on every font/margin/overflow repaginate). Previous
    // pages stay on screen while new ones are prepared.
    var pages by remember(book.id) {
        mutableStateOf<List<String>>(emptyList()) }
    var paginating by remember(book.id) { mutableStateOf(false) }
    // Generation counter: a superseded pagination must not
    // clear the spinner (or land its pages) over the newer
    // run that replaced it.
    var paginateGen by remember(book.id) { mutableIntStateOf(0) }
    LaunchedEffect(text, charsPerLine, linesPerPage) {
        if (text.isBlank()) { pages = emptyList(); return@LaunchedEffect }
        val gen = ++paginateGen
        val cacheKey = paginationCacheKey(book.id, text,
            charsPerLine, linesPerPage)
        cachedPagination(cacheKey)?.let { hit ->
            pages = hit; paginating = false
            return@LaunchedEffect }
        paginating = true
        try {
            val result = withContext(Dispatchers.Default) {
                val job = currentCoroutineContext()
                paginateBookByLines(text, charsPerLine,
                    linesPerPage,
                    shouldContinue = { job.isActive }) }
            if (gen == paginateGen) {
                storePagination(cacheKey, text.length, result)
                pages = result
            }
        } catch (e: CancellationException) {
            // Superseded by a newer layout/book: the newer
            // run owns pages + spinner. Never an error UI.
            throw e
        } finally {
            if (gen == paginateGen) paginating = false
        }
    }
    val safePage = page.coerceIn(0, maxOf(0, pages.lastIndex))
    // Latest pages/page for the TTS callback (binder thread
    // must never capture a stale page list).
    val pagesNow by rememberUpdatedState(pages)
    val speakingNow by rememberUpdatedState(speaking)
    // Font/margin changes keep the reader at the same place in
    // the book instead of the same page number.
    var prevChars by remember { mutableIntStateOf(charsPerPage) }
    LaunchedEffect(charsPerPage) {
        if (prevChars != charsPerPage && pages.isNotEmpty()) {
            val offset = safePage.toLong() * prevChars
            page = (offset / charsPerPage).toInt()
                .coerceIn(0, pages.lastIndex)
        }
        prevChars = charsPerPage
    }
    // One-time v2.7.0 resume remap by book fraction, as
    // soon as the denser pagination is known. Saving and
    // scroll-landing wait for it, so the old page number
    // is never written back over the remapped one.
    LaunchedEffect(pages.size) {
        // v2.7.1 denser pages (smaller insets, Arabic advance,
        // no spare line): remap resume/bookmarks/highlights by
        // book fraction once, exactly like the v2.7.0 change.
        val key = "paginate_v272:" + book.id
        if (pages.isNotEmpty() &&
            !prefs.getBoolean(key, false)) {
            if (resumeRemapPending) {
                page = remapBookPage(savedPage0, savedPages0,
                    pages.size)
                BooksStore.remapPages(ctx, book.id,
                    savedPages0, pages.size)
                bmTick++; hlTick++
            }
            prefs.edit().putBoolean(key, true)
                .putBoolean("paginate_v271:" + book.id, true)
                .putBoolean("paginate_v270:" + book.id, true)
                .apply()
            resumeRemapPending = false
        }
    }
    LaunchedEffect(safePage, pages.size, resumeRemapPending) {
        if (pages.isNotEmpty() && !resumeRemapPending &&
            BooksPrefs.syncPosition(ctx))
            BooksStore.savePage(ctx, book.id, safePage,
                pages.size)
    }
    // Scroll mode: entering it lands on the current page;
    // scrolling updates the saved page/progress live, so
    // switching back to page turns resumes in place.
    LaunchedEffect(scrollMode, pages.size,
            resumeRemapPending) {
        if (scrollMode && pages.isNotEmpty() &&
            !resumeRemapPending)
            scrollListState.scrollToItem(safePage)
    }
    LaunchedEffect(scrollMode) {
        if (scrollMode) snapshotFlow {
            scrollListState.firstVisibleItemIndex
        }.collect { idx ->
            if (pages.isNotEmpty() && !resumeRemapPending)
                page = idx.coerceIn(0, pages.lastIndex)
        }
    }
    val (bg, fg) = when (theme) {
        "dark" -> Color(0xFF121110) to Color(0xFFE8E2D4)
        "black" -> Color(0xFF000000) to Color(0xFFD8D2C4)
        "light" -> Color(0xFFFAF7F0) to Color(0xFF23201B)
        else -> Color(0xFFF3E7CF) to Color(0xFF3A2E1E)
    }
    fun flipTo(dir: Int, atY: Float = 0.6f) {
        if (scrollMode || curling || dragP >= 0f ||
            pages.isEmpty()) return
        val target = safePage + dir
        if (target !in pages.indices) return
        curlDir = dir; grabY = atY; curling = true
        curlJob?.cancel()
        curlJob = readerScope.launch {
            curl.snapTo(0f)
            curl.animateTo(1f, tween(
                readerSettleMs(0f, Motion.fadeOnly),
                easing = androidx.compose.animation.core
                    .FastOutSlowInEasing))
            page = target
            curl.snapTo(0f); curling = false
        }
    }
    // Incomplete/cancelled drag: the page springs back to its
    // exact place. Damping is high and CurlBox clamps t, so it
    // can never overshoot into a backward flip.
    fun settleBack(fromP: Float) {
        curlJob?.cancel()
        curlJob = readerScope.launch {
            curl.snapTo(fromP.coerceIn(0f, 1f)); dragP = -1f
            curling = true
            curl.animateTo(0f,
                androidx.compose.animation.core.spring(
                    dampingRatio = 0.9f, stiffness = 300f))
            curl.snapTo(0f); curling = false
        }
    }
    fun commitFlip(fromP: Float, dir: Int) {
        val target = safePage + dir
        if (target !in pages.indices) { settleBack(fromP); return }
        curlJob?.cancel()
        curlJob = readerScope.launch {
            curl.snapTo(fromP.coerceIn(0f, 1f)); dragP = -1f
            curling = true
            val ms = readerSettleMs(fromP, Motion.fadeOnly)
            curl.animateTo(1f, tween(ms,
                easing = androidx.compose.animation.core
                    .FastOutSlowInEasing))
            page = target
            curl.snapTo(0f); curling = false
        }
    }
    fun next() = flipTo(1)
    fun prev() = flipTo(-1)
    // Read-aloud (Android TTS, offline voices): speaks the
    // page in the BOOK's language and keeps going page after
    // page until stopped or the book ends (v2.7.1: it used
    // the UI language and stopped after one page).
    fun speakFrom(idx: Int) {
        val txt = pagesNow.getOrNull(idx) ?: run {
            speaking = false; return }
        val engine = tts ?: run { speaking = false; return }
        engine.language = if (bookRtl) java.util.Locale("ar")
            else java.util.Locale.ENGLISH
        engine.setSpeechRate(ttsRate)
        engine.setOnUtteranceProgressListener(
            object : android.speech.tts.UtteranceProgressListener() {
                override fun onStart(id: String?) {}
                override fun onError(id: String?) {
                    android.os.Handler(
                        android.os.Looper.getMainLooper()).post {
                        speaking = false }
                }
                override fun onDone(id: String?) {
                    android.os.Handler(
                        android.os.Looper.getMainLooper()).post {
                        if (!speakingNow) return@post
                        val next = idx + 1
                        if (next in pagesNow.indices) {
                            page = next; speakFrom(next)
                        } else speaking = false
                    }
                }
            })
        speaking = true
        engine.speak(txt.take(3500),
            android.speech.tts.TextToSpeech.QUEUE_FLUSH,
            null, "seb-page-$idx")
    }
    fun speakPage() {
        if (speaking) { tts?.stop(); speaking = false; return }
        if (!BooksPrefs.ttsEnabled(ctx)) return
        speakFrom(safePage)
    }
    // Auto-scroll (scroll mode): gentle teleprompter pace,
    // speed adjustable; any page-mode switch stops it.
    LaunchedEffect(autoScroll, scrollMode, autoSpeed) {
        if (!autoScroll || !scrollMode) return@LaunchedEffect
        while (scrollListState.canScrollForward) {
            scrollListState.animateScrollBy(
                28f * autoSpeed,
                tween(90, easing = androidx.compose.animation
                    .core.LinearEasing))
            kotlinx.coroutines.delay(10)
        }
    }
    Box(Modifier.fillMaxSize().background(bg)
        .onSizeChanged { sz ->
            val wDp = with(density) { sz.width.toDp().value }
            val hDp = with(density) { sz.height.toDp().value }
            if (kotlin.math.abs(wDp - measuredW) > 1f)
                measuredW = wDp
            if (kotlin.math.abs(hDp - measuredH) > 1f)
                measuredH = hDp
        }) {
        // Page area: grab anywhere and drag — the fold forms at
        // the finger's height and follows it; tap edges flip,
        // tap centre/top toggles buttons, swipe down/up shows/
        // hides buttons, long-press a word for dictionary/
        // highlight/note. Release early: page springs home.
        // Scroll mode: vertical scroll owns drags (the fold
        // detector is not installed), tap centre/top still
        // toggles the auto-hiding chrome.
        Box(Modifier.fillMaxSize()
            .pointerInput(pages.size, safePage, scrollMode,
                bookRtl) {
                detectTapGestures(
                    onTap = { offset ->
                        val yFrac = offset.y / size.height
                        when {
                            scrollMode -> {
                                if (yFrac < 0.10f ||
                                    offset.x in size.width * 0.26f..
                                        size.width * 0.74f)
                                    showChrome = !showChrome
                            }
                            yFrac < 0.10f -> showChrome = !showChrome
                            // Arabic books turn the other
                            // way: left edge is next page.
                            offset.x < size.width * 0.26f ->
                                flipTo(if (bookRtl) 1 else -1,
                                    yFrac)
                            offset.x > size.width * 0.74f ->
                                flipTo(if (bookRtl) -1 else 1,
                                    yFrac)
                            else -> showChrome = !showChrome
                        }
                    },
                    onLongPress = { offset ->
                        if (scrollMode) return@detectTapGestures
                        val lr = layoutResult
                        val txt = pages.getOrNull(safePage) ?: ""
                        if (lr != null && txt.isNotBlank()) {
                            val local = androidx.compose.ui.geometry.Offset(
                                offset.x - margin.dp.toPx(),
                                offset.y - BOOK_PAGE_TOP_DP.dp.toPx())
                            val idx = lr.getOffsetForPosition(local)
                                .coerceIn(0, txt.lastIndex)
                            var s = idx; var e = idx
                            while (s > 0 && txt[s - 1].isLetter()) s--
                            while (e < txt.length && txt[e].isLetter()) e++
                            val word = txt.substring(s, e).trim()
                            if (word.length >= 2) {
                                wordDialog = word; dictText = ""
                                noteText = ""
                                sentenceText =
                                    bookSentenceAt(txt, idx)
                            }
                        }
                    })
            }
            .pointerInput(pages.size, safePage, scrollMode,
                bookRtl) {
                // Scroll mode: never install the fold drag
                // detector — it would consume vertical drags
                // and the page could not scroll ("مفيش سكرول").
                if (scrollMode) return@pointerInput
                var totalX = 0f; var totalY = 0f
                var vertical = false
                var lockedDir = 0
                var baseP = 0f
                var velX = 0f; var lastX = 0f; var lastT = 0L
                detectDragGestures(
                    onDragStart = { offset ->
                        totalX = 0f; totalY = 0f; vertical = false
                        velX = 0f; lastX = offset.x; lastT = 0L
                        // Grabbing mid-flip catches the page where
                        // it is; otherwise the fold starts flat.
                        baseP = if (dragP >= 0f) dragP else curl.value
                        lockedDir = if (baseP > 0.01f) curlDir else 0
                        curlJob?.cancel(); curling = false
                        // Fold forms at the finger's height.
                        grabY = (offset.y / size.height)
                            .coerceIn(0.08f, 0.94f)
                    },
                    onDrag = { change, drag ->
                        change.consume()
                        totalX += drag.x; totalY += drag.y
                        val now = change.uptimeMillis
                        if (lastT > 0L && now > lastT) {
                            val v = (change.position.x - lastX) /
                                (now - lastT) * 1000f
                            velX = velX * 0.6f + v * 0.4f
                        }
                        lastX = change.position.x; lastT = now
                        if (!vertical && lockedDir == 0 &&
                            kotlin.math.abs(totalY) > 56f &&
                            kotlin.math.abs(totalY) >
                                kotlin.math.abs(totalX) * 1.6f)
                            vertical = true
                        if (!vertical) {
                            // Direction locks for the whole drag:
                            // dragging back only unfolds the same
                            // page, never flips the other way.
                            if (lockedDir == 0 &&
                                kotlin.math.abs(totalX) > 24f)
                                // Next page: drag left in an
                                // LTR book, right in RTL.
                                lockedDir = if ((totalX < 0) xor
                                    bookRtl) 1 else -1
                            val dir = lockedDir
                            if (dir != 0) {
                                curlDir = dir
                                val disp = if ((dir > 0) xor
                                    bookRtl) -totalX else totalX
                                // Fold follows the finger
                                // (shared physics, see
                                // readerDragProgress); the fold
                                // height also eases toward the
                                // finger so the tilt tracks it.
                                grabY += ((change.position.y /
                                    size.height).coerceIn(
                                        0.08f, 0.94f) - grabY) * 0.35f
                                dragP = if (safePage + dir in
                                    pages.indices)
                                    readerDragProgress(disp,
                                        size.width.toFloat(), dir,
                                        baseP)
                                    else 0f
                            }
                        }
                    },
                    onDragEnd = {
                        val p = if (dragP >= 0f) dragP else 0f
                        if (vertical) {
                            showChrome = totalY > 0
                            if (p > 0f) settleBack(p) else dragP = -1f
                            return@detectDragGestures
                        }
                        val dir = lockedDir
                        if (dir == 0 || p <= 0f) {
                            dragP = -1f
                            return@detectDragGestures
                        }
                        val velDir = if ((dir > 0) xor bookRtl)
                            -velX else velX
                        if (readerShouldCommit(p, velDir, dir))
                            commitFlip(p, dir)
                        else settleBack(p)
                    },
                    onDragCancel = {
                        val p = if (dragP >= 0f) dragP else 0f
                        if (p > 0f) settleBack(p) else dragP = -1f
                    })
            }) {
            when {
                loading || (paginating && pages.isEmpty()) ->
                    Column(Modifier.align(Alignment.Center),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    SebLoading(size = 72.dp)
                    Spacer(Modifier.height(8.dp))
                    Text(if (loading) "Opening your book…"
                        else "Preparing pages…",
                        color = fg, fontSize = 14.sp)
                }
                pages.isEmpty() -> Text(
                    "This EPUB couldn't be read as text. It may be " +
                        "image-only or protected.",
                    color = fg, modifier = Modifier.align(Alignment.Center)
                        .padding(28.dp), fontSize = 15.sp)
                else -> {
                    val neighborIdx = (safePage + curlDir)
                        .coerceIn(0, pages.lastIndex)
                    // Book typesetting: justified paragraphs
                    // (per-paragraph direction/indent in
                    // bookAnnotated), automatic hyphenation
                    // so justification never opens huge word
                    // gaps, paragraph line-breaking.
                    val readerTextStyle = TextStyle(
                        hyphens = Hyphens.Auto,
                        lineBreak = LineBreak.Paragraph,
                        textDirection = if (bookRtl)
                            TextDirection.Rtl
                        else TextDirection.Ltr)
                    @Composable
                    fun PageSurface(idx: Int, trackLayout: Boolean) {
                        Box(Modifier.fillMaxSize().background(bg)) {
                            PaperTexture(dark = theme in
                                listOf("dark", "black"),
                                rtl = bookRtl)
                            // Page-stack thickness on the
                            // fore-edge (left in RTL books).
                            val remain = if (pages.size > 1)
                                (pages.size - idx).toFloat() / pages.size
                                else 0f
                            Box(Modifier.align(
                                if (bookRtl) Alignment.CenterStart
                                else Alignment.CenterEnd)
                                .fillMaxHeight()
                                .width((3 + remain * 7).dp)
                                .background(
                                    androidx.compose.ui.graphics.Brush
                                        .horizontalGradient(
                                            if (bookRtl) listOf(
                                                fg.copy(alpha = 0.18f),
                                                Color.Transparent)
                                            else listOf(
                                                Color.Transparent,
                                                fg.copy(alpha = 0.18f)))))
                            val raw = pages[idx]
                            val highlights = remember(hlTick, idx) {
                                BooksStore.highlights(ctx, book.id)
                                    .filter { it.page == idx } }
                            val annotated = remember(raw, highlights,
                                    idx, fontSize) {
                                bookAnnotated(raw, highlights,
                                    fontSize)
                            }
                            // Continuous justified paragraphs
                            // like the printed book; pagination
                            // already budgeted whole lines, and
                            // overflow still repaginates below.
                            Text(annotated, color = fg,
                                style = readerTextStyle,
                                textAlign = TextAlign.Justify,
                                fontSize = fontSize.sp,
                                letterSpacing = 0.2.sp,
                                lineHeight = (fontSize *
                                    lineSpacing.coerceAtLeast(1.2f)).sp,
                                fontFamily = if (serif) FontFamily.Serif
                                    else FontFamily.SansSerif,
                                onTextLayout = {
                                    if (trackLayout) {
                                        layoutResult = it
                                        // Never clip: if real
                                        // metrics overflow the
                                        // insets, shrink the line
                                        // budget and repaginate.
                                        if (it.didOverflowHeight &&
                                            overflowTrim < 10)
                                            overflowTrim += 2
                                    }
                                },
                                modifier = Modifier.fillMaxSize()
                                    .padding(start = margin.dp,
                                        end = margin.dp,
                                        top = BOOK_PAGE_TOP_DP.dp,
                                        bottom = (BOOK_PAGE_BOTTOM_DP +
                                            safeBottomDp).dp))
                            // Running header like a printed
                            // book: title small at the top,
                            // page number at the foot.
                            Text(book.cleanDisplayTitle,
                                color = fg.copy(alpha = 0.45f),
                                fontSize = 12.sp, maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.align(
                                    Alignment.TopCenter)
                                    .padding(top = 12.dp,
                                        start = 44.dp, end = 44.dp))
                            Text("${idx + 1}", color = fg.copy(alpha = 0.5f),
                                fontSize = 12.sp,
                                modifier = Modifier.align(
                                    Alignment.BottomCenter)
                                    .padding(bottom =
                                        (BOOK_PAGE_NUMBER_BOTTOM_DP +
                                            safeBottomDp).dp))
                            // Bookmark ribbon hanging from
                            // the top edge (fore-edge side).
                            val ribbonMarked = remember(bmTick, idx) {
                                BooksStore.bookmarks(ctx, book.id)
                                    .contains(idx) }
                            if (ribbonMarked) BookmarkRibbon(
                                Modifier.align(
                                    if (bookRtl)
                                        Alignment.TopStart
                                    else Alignment.TopEnd)
                                    .padding(horizontal = 18.dp))
                        }
                    }
                    // Flip progress is read ONLY in draw phase
                    // (graphicsLayer / CurlBoxLive providers).
                    // Reading dragP/curl.value here recomposed
                    // the whole reader — both full pages, text
                    // layout, paper texture — every drag frame.
                    // `flipping` is a derived boolean: it
                    // recomposes once at flip start/end, never
                    // per frame, and at rest only the plain
                    // page composes (no neighbor, no clip).
                    val flipping by remember {
                        derivedStateOf {
                            dragP >= 0f || curling ||
                                curl.value > 0.001f } }
                    fun displayPNow(): Float =
                        if (dragP >= 0f) dragP else curl.value
                    if (scrollMode) {
                        // Vertical scroll through whole pages:
                        // each page wraps at its natural height
                        // inside the list, so no line can ever
                        // be clipped; page numbers separate
                        // pages, progress/chrome stay live.
                        Box(Modifier.fillMaxSize().background(bg)) {
                            PaperTexture(dark = theme in
                                listOf("dark", "black"),
                                rtl = bookRtl)
                            LazyColumn(state = scrollListState,
                                modifier = Modifier.fillMaxSize(),
                                contentPadding = PaddingValues(
                                    top = BOOK_PAGE_TOP_DP.dp,
                                    bottom = (BOOK_PAGE_BOTTOM_DP +
                                        safeBottomDp).dp)) {
                                items(pages.size, key = { it }) { idx ->
                                    val raw = pages[idx]
                                    val highlights = remember(
                                        hlTick, idx) {
                                        BooksStore.highlights(
                                            ctx, book.id)
                                            .filter { it.page == idx } }
                                    val annotated = remember(
                                        raw, highlights, idx,
                                        fontSize) {
                                        bookAnnotated(raw, highlights,
                                            fontSize) }
                                    Column(Modifier.fillMaxWidth()
                                        .padding(
                                            horizontal = margin.dp,
                                            vertical = 14.dp)) {
                                        Text(annotated, color = fg,
                                            style = readerTextStyle,
                                            textAlign =
                                                TextAlign.Justify,
                                            fontSize = fontSize.sp,
                                            letterSpacing = 0.2.sp,
                                            lineHeight = (fontSize *
                                                lineSpacing
                                                    .coerceAtLeast(1.2f)).sp,
                                            fontFamily = if (serif)
                                                FontFamily.Serif
                                                else FontFamily.SansSerif,
                                            modifier =
                                                Modifier.fillMaxWidth())
                                        Spacer(Modifier.height(12.dp))
                                        Text("${idx + 1} / ${pages.size}",
                                            color = fg.copy(alpha = 0.5f),
                                            fontSize = 12.sp,
                                            modifier = Modifier.align(
                                                Alignment.CenterHorizontally))
                                    }
                                    Box(Modifier.fillMaxWidth()
                                        .padding(horizontal = margin.dp)
                                        .height(1.dp)
                                        .background(
                                            fg.copy(alpha = 0.14f)))
                                }
                            }
                        }
                    } else if (!flipping) {
                        // At rest: one plain page. The neighbor
                        // page, fold clip and overlay compose
                        // only while a flip is actually moving.
                        PageSurface(safePage, true)
                    } else if (pageTurn == "slide") {
                        // Slide: the current page leaves one
                        // side, the next enters from the other,
                        // driven by the same drag/animation
                        // progress as the curl, read inside
                        // graphicsLayer (draw phase only).
                        val sign = if ((curlDir >= 0) != bookRtl)
                            -1f else 1f
                        Box(Modifier.fillMaxSize()
                            .clip(RoundedCornerShape(0.dp))) {
                            Box(Modifier.fillMaxSize()
                                .graphicsLayer {
                                    translationX = -sign *
                                        (1f - displayPNow()) *
                                        size.width
                                }) { PageSurface(neighborIdx, false) }
                            Box(Modifier.fillMaxSize()
                                .graphicsLayer {
                                    translationX = sign *
                                        displayPNow() * size.width
                                }) { PageSurface(safePage, true) }
                        }
                    } else if (curlDir >= 0) {
                        CurlBoxLive(t = { displayPNow() },
                            dir = 1, bg = bg,
                            grabY = { grabY }, rtl = bookRtl,
                            neighbor = { PageSurface(neighborIdx, false) },
                            current = { PageSurface(safePage, true) })
                    } else {
                        // Previous page settles into its place
                        // from the binding side — never a
                        // backward flip (mirrored in RTL).
                        CurlBoxLive(t = { 1f - displayPNow() },
                            dir = -1, bg = bg,
                            grabY = { grabY }, rtl = bookRtl,
                            neighbor = { PageSurface(safePage, true) },
                            current = { PageSurface(neighborIdx, false) })
                    }
                }
            }
            if (brightness < 1f) Box(Modifier.fillMaxSize()
                .background(Color.Black.copy(alpha = (1f - brightness) * 0.75f)))
            if (warm > 0f) Box(Modifier.fillMaxSize()
                .background(Color(0xFFFF9A3C)
                    .copy(alpha = warm * 0.20f)))
            // Cover-opening animation.
            androidx.compose.animation.AnimatedVisibility(
                visible = coverOpen && !loading,
                exit = androidx.compose.animation.fadeOut(tween(420))) {
                Box(Modifier.fillMaxSize().background(
                    androidx.compose.ui.graphics.Brush.verticalGradient(
                        listOf(Color(0xFF241B10), Color(0xFF120E08)))),
                    contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment =
                        Alignment.CenterHorizontally,
                        modifier = Modifier.graphicsLayer {
                            rotationY = if (Motion.fadeOnly) 0f else -18f
                            cameraDistance = 14f * density.density
                        }) {
                        BookCover(book, Modifier.width(170.dp)
                            .aspectRatio(0.72f))
                        Spacer(Modifier.height(16.dp))
                        Text(book.cleanDisplayTitle, color = TextMain, fontSize = 20.sp,
                            fontWeight = FontWeight.SemiBold, maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = androidx.compose.ui.text.style
                                .TextAlign.Center,
                            modifier = Modifier.padding(horizontal = 32.dp))
                        if (book.author.isNotBlank()) Text(book.author,
                            color = TextMuted, fontSize = 14.sp)
                    }
                }
            }
        }
        // Auto-hiding chrome.
        androidx.compose.animation.AnimatedVisibility(visible = showChrome,
            enter = androidx.compose.animation.slideInVertically(tween(Motion.screenMs)) { -it } +
                fadeIn(tween(Motion.screenMs)),
            exit = androidx.compose.animation.slideOutVertically(tween(Motion.screenMs)) { -it } +
                fadeOut(tween(Motion.screenMs)),
            modifier = Modifier.align(Alignment.TopCenter)
                .statusBarsPadding()) {
            Row(Modifier.fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(bg.copy(alpha = 0.94f))
                .border(1.dp, fg.copy(alpha = 0.14f),
                    RoundedCornerShape(18.dp))
                .padding(horizontal = 4.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back", tint = fg) }
                Column(Modifier.weight(1f)) {
                    Text(book.cleanDisplayTitle, color = fg, fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold, maxLines = 1,
                        overflow = TextOverflow.Ellipsis)
                    if (pages.isNotEmpty()) Text(
                        "Page ${safePage + 1} of ${pages.size} · " +
                            "${(safePage + 1) * 100 / pages.size}%",
                        color = fg.copy(alpha = 0.65f), fontSize = 12.sp)
                }
                IconButton(onClick = { showToc = true }) {
                    Icon(Icons.Outlined.MenuBook, "Contents & bookmarks", tint = fg) }
                IconButton(onClick = {
                    BooksStore.toggleBookmark(ctx, book.id, safePage); bmTick++
                }) {
                    val marked = remember(bmTick, safePage) {
                        BooksStore.bookmarks(ctx, book.id).contains(safePage) }
                    Icon(if (marked) Icons.Outlined.Bookmark
                        else Icons.Outlined.BookmarkBorder, "Bookmark",
                        tint = if (marked) Amber else fg)
                }
                IconButton(onClick = { showOptions = true }) {
                    Icon(Icons.Outlined.Tune, "Reading options", tint = fg) }
            }
        }
        androidx.compose.animation.AnimatedVisibility(visible = showChrome,
            enter = androidx.compose.animation.slideInVertically(tween(Motion.screenMs)) { it } +
                fadeIn(tween(Motion.screenMs)),
            exit = androidx.compose.animation.slideOutVertically(tween(Motion.screenMs)) { it } +
                fadeOut(tween(Motion.screenMs)),
            modifier = Modifier.align(Alignment.BottomCenter)) {
            Column(Modifier.fillMaxWidth()
                .padding(horizontal = 10.dp,
                    vertical = (8f + safeBottomDp).dp)
                .clip(RoundedCornerShape(18.dp))
                .background(bg.copy(alpha = 0.94f))
                .border(1.dp, fg.copy(alpha = 0.14f),
                    RoundedCornerShape(18.dp))
                .padding(horizontal = 14.dp, vertical = 4.dp)) {
                if (pages.isNotEmpty()) {
                    // One slim row: page, jump slider (its fill
                    // IS the progress), percent. No stacked bar.
                    var sliderP by remember(safePage) {
                        mutableFloatStateOf(safePage.toFloat()) }
                    Row(Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text("${sliderP.toInt() + 1} / ${pages.size}",
                            color = fg.copy(alpha = 0.8f),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold)
                        SebSlider(value = sliderP,
                            onValueChange = { sliderP = it },
                            onValueChangeFinished = {
                                page = sliderP.toInt().coerceIn(
                                    0, pages.lastIndex) },
                            valueRange = 0f..
                                pages.lastIndex.toFloat()
                                    .coerceAtLeast(1f),
                            modifier = Modifier.weight(1f)
                                .padding(horizontal = 8.dp))
                        Text("${(safePage + 1) * 100 / pages.size}%",
                            color = fg.copy(alpha = 0.55f),
                            fontSize = 12.sp)
                    }
                }
            }
        }
    // Scroll-mode chrome fallback: a small quiet button so
    // the auto-hidden bars can always be brought back, even
    // if a tap is swallowed by the scrolling list.
    if (scrollMode && !showChrome && !loading &&
        pages.isNotEmpty()) {
        Box(Modifier.align(Alignment.BottomEnd)
            .padding(end = 14.dp,
                bottom = (28f + safeBottomDp).dp)
            .size(40.dp).clip(RoundedCornerShape(50))
            .background(bg.copy(alpha = 0.85f))
            .border(1.dp, fg.copy(alpha = 0.25f),
                RoundedCornerShape(50))
            .clickable { showChrome = true },
            contentAlignment = Alignment.Center) {
            Icon(Icons.Outlined.Tune,
                Settings.tr("Reading buttons", "أزرار القراءة"),
                tint = fg.copy(alpha = 0.8f),
                modifier = Modifier.size(19.dp))
        }
    }
    androidx.compose.animation.AnimatedVisibility(
        visible = showHint && !showChrome && !loading &&
            pages.isNotEmpty(),
        enter = fadeIn(tween(Motion.screenMs)),
        exit = fadeOut(tween(Motion.screenMs)),
        modifier = Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize(), contentAlignment =
            Alignment.BottomCenter) {
            Text(if (scrollMode) Settings.tr(
                "Scroll to read · tap centre for buttons",
                "اسكرول عشان تقرا · دوس في النص للأزرار")
            else Settings.tr(
                "Drag anywhere to turn · tap centre for buttons",
                "اسحب من أي مكان لتقليب الصفحة · دوس في النص للأزرار"),
                color = fg.copy(alpha = 0.85f), fontSize = 12.sp,
                modifier = Modifier.padding(bottom = 28.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(bg.copy(alpha = 0.85f))
                    .border(1.dp, fg.copy(alpha = 0.2f),
                        RoundedCornerShape(999.dp))
                    .padding(horizontal = 14.dp, vertical = 7.dp))
        }
    }
    }
    wordDialog?.let { word ->
        AlertDialog(onDismissRequest = { wordDialog = null },
            containerColor = Card,
            title = { Text(word, color = TextMain,
                fontWeight = FontWeight.SemiBold) },
            text = {
                Column {
                    if (dictText.isBlank()) Text(
                        Settings.tr("Look it up, highlight it, or " +
                            "add a note.", "دور على معناها أو ظللها " +
                            "أو ضيف ملحوظة."),
                        color = TextMuted, fontSize = 13.sp)
                    else Text(dictText, color = TextMain, fontSize = 14.sp,
                        lineHeight = 20.sp)
                    if (sentenceText.isNotBlank() &&
                        sentenceText != word) {
                        Spacer(Modifier.height(8.dp))
                        Text("“$sentenceText”", color = TextMuted,
                            fontSize = 13.sp, lineHeight = 19.sp,
                            maxLines = 4,
                            overflow = TextOverflow.Ellipsis)
                    }
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(noteText, { noteText = it },
                        placeholder = { Text(Settings.tr(
                            "Note (optional)", "ملحوظة (اختياري)")) },
                        modifier = Modifier.fillMaxWidth())
                }
            },
            confirmButton = {
                Column {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(modifier = Modifier.heightIn(min = 48.dp), onClick = {
                        // Dictionary language from the Books
                        // menu: Arabic looks the word up as an
                        // Arabic translation instead.
                        if (BooksPrefs.dictionaryLang(ctx) == "ar") {
                            dictText = Settings.tr("Looking up…", "بدور…")
                            readerScope.launch {
                                dictText = withContext(Dispatchers.IO) {
                                    runCatching {
                                        val url = "https://api." +
                                            "mymemory.translated.net" +
                                            "/get?q=" +
                                            java.net.URLEncoder.encode(
                                                word, "UTF-8") +
                                            "&langpair=en|ar"
                                        org.json.JSONObject(
                                            String(netBytesCapped(url),
                                                Charsets.UTF_8))
                                            .getJSONObject("responseData")
                                            .optString("translatedText")
                                            .ifBlank { "No definition found." }
                                    }.getOrDefault(Settings.tr(
                                        "Couldn't look it up — check " +
                                            "connection and try again.",
                                        "معرفتش أدور — اتأكد من النت " +
                                            "وجرب تاني."))
                                }
                            }
                            return@TextButton
                        }
                        dictText = Settings.tr("Looking up…", "بدور…")
                        readerScope.launch {
                            dictText = withContext(Dispatchers.IO) {
                                runCatching {
                                    val bytes = netBytesCapped(
                                        "https://api.dictionaryapi.dev/" +
                                            "api/v2/entries/en/" +
                                            java.net.URLEncoder.encode(
                                                word.lowercase(), "UTF-8"))
                                    val arr = org.json.JSONArray(
                                        String(bytes, Charsets.UTF_8))
                                    val meanings = arr.getJSONObject(0)
                                        .getJSONArray("meanings")
                                    val defs = mutableListOf<String>()
                                    for (i in 0 until minOf(2,
                                        meanings.length())) {
                                        val m = meanings.getJSONObject(i)
                                        val d = m.getJSONArray("definitions")
                                            .getJSONObject(0)
                                            .optString("definition")
                                        defs += m.optString("partOfSpeech") +
                                            ": " + d
                                    }
                                    defs.joinToString("\n\n")
                                        .ifBlank { "No definition found." }
                                }.getOrDefault(Settings.tr(
                                    "Couldn't look it up — check " +
                                        "connection and try again.",
                                    "معرفتش أدور — اتأكد من النت " +
                                        "وجرب تاني."))
                            }
                        }
                    }) { Text(Settings.tr("Dictionary", "القاموس"),
                        color = Amber) }
                    TextButton(modifier = Modifier.heightIn(min = 48.dp), onClick = {
                        // Translate the sentence when there is
                        // one (context beats a lone word),
                        // else the word. Online, keyless.
                        val q = sentenceText.ifBlank { word }
                        dictText = Settings.tr("Translating…",
                            "بترجم…")
                        readerScope.launch {
                            dictText = withContext(Dispatchers.IO) {
                                runCatching {
                                    val url = "https://api." +
                                        "mymemory.translated.net" +
                                        "/get?q=" +
                                        java.net.URLEncoder.encode(
                                            q.take(450), "UTF-8") +
                                        "&langpair=" +
                                        bookTranslatePair(q)
                                    val obj = org.json.JSONObject(
                                        String(netBytesCapped(url),
                                            Charsets.UTF_8))
                                    obj.getJSONObject("responseData")
                                        .optString("translatedText")
                                        .ifBlank { Settings.tr(
                                            "No translation found.",
                                            "ملقيتش ترجمة.") }
                                }.getOrDefault(Settings.tr(
                                    "Couldn't translate — check " +
                                        "connection and try again.",
                                    "معرفتش أترجم — اتأكد من النت " +
                                        "وجرب تاني."))
                            }
                        }
                    }) { Text(Settings.tr("Translate", "ترجم"),
                        color = Amber) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (sentenceText.isNotBlank() &&
                        sentenceText != word)
                        TextButton(modifier = Modifier.heightIn(min = 48.dp), onClick = {
                            BooksStore.addHighlight(ctx, book.id,
                                BooksStore.Highlight(safePage,
                                    sentenceText.take(300),
                                    noteText))
                            hlTick++; wordDialog = null
                        }) { Text(Settings.tr(
                            "Highlight sentence", "ظلّل الجملة"),
                            color = Amber) }
                    Button(modifier = Modifier.heightIn(min = 48.dp), onClick = {
                        BooksStore.addHighlight(ctx, book.id,
                            BooksStore.Highlight(safePage, word, noteText))
                        hlTick++; wordDialog = null
                    }, colors = ButtonDefaults.buttonColors(
                        containerColor = Amber, contentColor = Color.Black)) {
                        Text(Settings.tr("Highlight", "ظلّل"),
                            fontWeight = FontWeight.SemiBold) }
                }
                }
            },
            dismissButton = {
                TextButton(modifier = Modifier.heightIn(min = 48.dp), onClick = { wordDialog = null }) {
                    Text(Settings.tr("Close", "اقفل"), color = TextMuted) }
            })
    }
    if (showOptions) {
        AlertDialog(onDismissRequest = { showOptions = false },
            containerColor = Card,
            title = { Text("Reading options", color = TextMain) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Row(verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { speakPage() }
                            .padding(vertical = 10.dp)) {
                        Icon(if (speaking) Icons.Outlined.StopCircle
                            else Icons.Outlined.VolumeUp, null, tint = Amber)
                        Spacer(Modifier.width(10.dp))
                        Text(if (speaking) "Stop reading aloud"
                            else "Read aloud — keeps turning pages",
                            color = TextMain, fontSize = 15.sp)
                    }
                    var showSummary by remember { mutableStateOf(false) }
                    Row(verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { showSummary = true }
                            .padding(vertical = 10.dp)) {
                        Icon(Icons.Outlined.AutoAwesome, null, tint = Amber)
                        Spacer(Modifier.width(10.dp))
                        Column {
                            Text("Smart summary", color = TextMain,
                                fontSize = 15.sp)
                            Text("Key sentences, picked on this phone — works offline",
                                color = TextMuted, fontSize = 12.sp)
                        }
                    }
                    if (showSummary) {
                        val summary = remember(text) {
                            extractiveSummary(text) }
                        AlertDialog(onDismissRequest = { showSummary = false },
                            containerColor = Card,
                            title = { Text("Smart summary", color = TextMain) },
                            text = { Column(
                                Modifier.verticalScroll(rememberScrollState())) {
                                Text("On-device extractive summary — the " +
                                    "book's own key sentences, no internet, " +
                                    "no cloud AI.", color = TextMuted,
                                    fontSize = 12.sp)
                                Spacer(Modifier.height(10.dp))
                                Text(summary.ifBlank {
                                    "Not enough text to summarize yet." },
                                    color = TextMain, fontSize = 15.sp,
                                    lineHeight = 23.sp)
                            } },
                            confirmButton = { TextButton(
                                onClick = { showSummary = false }) {
                                Text("Close", color = Amber) } })
                    }
                    Text("Theme", color = TextMain, fontWeight = FontWeight.SemiBold)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(vertical = 8.dp)) {
                        listOf("sepia" to Color(0xFFF3E7CF),
                            "light" to Color(0xFFFAF7F0),
                            "dark" to Color(0xFF121110),
                            "black" to Color(0xFF000000)).forEach { (name, c) ->
                            Box(Modifier.weight(1f).height(44.dp)
                                .clip(RoundedCornerShape(12.dp)).background(c)
                                .border(if (theme == name) 2.dp else 1.dp,
                                    if (theme == name) Amber else GoldBorder,
                                    RoundedCornerShape(12.dp))
                                .clickable {
                                    theme = name
                                    prefs.edit().putString("theme", name).apply()
                                }, contentAlignment = Alignment.Center) {
                                Text(name.replaceFirstChar { it.uppercase() },
                                    fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                                    color = if (name in listOf("dark", "black"))
                                        Color(0xFFE8E2D4) else Color(0xFF3A2E1E))
                            }
                        }
                    }
                    SliderRow("Font size", fontSize, 14f..26f,
                        "${fontSize.toInt()}sp") {
                        fontSize = it; prefs.edit().putFloat("font2", it).apply() }
                    SliderRow("Line spacing", lineSpacing, 1.2f..2f,
                        "%.2f".format(lineSpacing)) {
                        lineSpacing = it; prefs.edit().putFloat("line2", it).apply() }
                    SliderRow("Margins", margin, 12f..32f, "${margin.toInt()}dp") {
                        margin = it; prefs.edit().putFloat("margin3", it).apply() }
                    SliderRow("Brightness", brightness, 0.25f..1f,
                        "${(brightness * 100).toInt()}%") {
                        brightness = it; prefs.edit().putFloat("bright", it).apply() }
                    SliderRow(Settings.tr("Warm night filter",
                        "فلتر ليلي دافي"), warm, 0f..1f,
                        "${(warm * 100).toInt()}%") {
                        warm = it
                        prefs.edit().putFloat("warm", it).apply() }
                    SliderRow(Settings.tr("Read-aloud speed",
                        "سرعة القراءة بصوت"), ttsRate, 0.6f..1.6f,
                        "%.1fx".format(ttsRate)) {
                        ttsRate = it
                        prefs.edit().putFloat("tts_rate", it)
                            .apply() }
                    SwitchRow("Serif font", serif) {
                        serif = it; prefs.edit().putBoolean("serif", it).apply() }
                    SwitchRow("Keep screen on", keepOn) {
                        keepOn = it; prefs.edit().putBoolean("keep_on", it).apply() }
                    SwitchRow(Settings.tr("Scroll mode",
                        "وضع السكرول"), scrollMode) {
                        scrollMode = it
                        BooksPrefs.setPageTurn(ctx,
                            if (it) "scroll" else "slide")
                        if (it) showChrome = true
                    }
                    SwitchRow(Settings.tr("Auto-scroll",
                        "سكرول تلقائي"), autoScroll) {
                        autoScroll = it
                        if (it && !scrollMode) {
                            scrollMode = true
                            prefs.edit()
                                .putBoolean("scroll_mode", true)
                                .apply()
                        }
                    }
                    if (autoScroll) SliderRow(
                        Settings.tr("Auto-scroll speed",
                            "سرعة السكرول"),
                        autoSpeed, 0.3f..3f,
                        "%.1fx".format(autoSpeed)) {
                        autoSpeed = it
                        prefs.edit()
                            .putFloat("auto_speed", it).apply() }
                    Text(Settings.tr(
                        "Scroll vertically through pages instead " +
                            "of turning them. Tap the centre for " +
                            "buttons; they hide by themselves.",
                        "اسكرول لتحت بين الصفحات بدل تقليبها. " +
                            "دوس في النص للأزرار، وبتختفي لوحدها."),
                        color = TextMuted, fontSize = 12.sp,
                        lineHeight = 17.sp,
                        modifier = Modifier.padding(
                            start = 4.dp, bottom = 8.dp))
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(searchQ, { searchQ = it }, singleLine = true,
                        placeholder = { Text("Search in book") },
                        leadingIcon = { Icon(Icons.Outlined.Search, null, tint = TextMuted) },
                        modifier = Modifier.fillMaxWidth())
                    if (searchQ.length >= 3) {
                        val hits = pages.mapIndexedNotNull { i, pg ->
                            if (pg.contains(searchQ, true)) i else null }.take(8)
                        if (hits.isEmpty()) Text("No matches", color = TextMuted,
                            fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp))
                        hits.forEach { i ->
                            TextButton(modifier = Modifier.heightIn(min = 48.dp), onClick = {
                                page = i; showOptions = false }) {
                                Text("Page ${i + 1} — " +
                                    pages[i].substring(
                                        maxOf(0, pages[i].indexOf(searchQ, 0, true) - 24))
                                        .take(64).replace("\n", " ") + "…",
                                    color = Amber, maxLines = 1,
                                    overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(modifier = Modifier.heightIn(min = 48.dp), onClick = { showOptions = false },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Amber, contentColor = Color.Black)) {
                    Text("Done", fontWeight = FontWeight.SemiBold) }
            })
    }
    if (showToc) {
        val bookmarks = remember(bmTick) {
            BooksStore.bookmarks(ctx, book.id).sorted() }
        AlertDialog(onDismissRequest = { showToc = false },
            containerColor = Card,
            title = { Text("Contents", color = TextMain) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(book.cleanDisplayTitle, color = TextMuted, fontSize = 13.sp)
                    if (book.author.isNotBlank())
                        Text(book.author, color = TextMuted, fontSize = 13.sp)
                    Spacer(Modifier.height(10.dp))
                    if (pages.isNotEmpty()) {
                        // Real contents from the book's own
                        // headings; only when none are
                        // detectable, honest progress jumps.
                        val toc = remember(pages) {
                            bookTocEntries(pages) }
                        if (toc.isNotEmpty()) toc.forEach {
                                (title, i) ->
                            TextButton(modifier = Modifier.heightIn(min = 48.dp), onClick = {
                                page = i; showToc = false }) {
                                Text(title, color = if (i ==
                                    safePage) Amber else TextMain,
                                    maxLines = 2,
                                    overflow =
                                        TextOverflow.Ellipsis)
                                Spacer(Modifier.weight(1f))
                                Text("${i + 1}",
                                    color = TextMuted,
                                    fontSize = 13.sp)
                            }
                        } else {
                            Text(Settings.tr(
                                "No chapter headings found in " +
                                    "this book — jump by progress:",
                                "ملقيتش عناوين فصول في الكتاب " +
                                    "ده — اقفز بالنسبة:"),
                                color = TextMuted, fontSize = 13.sp)
                            val jumps = (0..9).map {
                                it * pages.size / 10 }.distinct()
                            jumps.forEach { i ->
                                TextButton(modifier = Modifier.heightIn(min = 48.dp), onClick = {
                                    page = i; showToc = false }) {
                                    Text("Page ${i + 1} · " +
                                        "${(i + 1) * 100 / pages.size}%",
                                        color = if (i == safePage)
                                            Amber else TextMain)
                                }
                            }
                        }
                    }
                    // Notebook: every highlight + note in one
                    // place (Kindle My Notebook / Apple Notes).
                    val notebook = remember(hlTick) {
                        BooksStore.highlights(ctx, book.id)
                            .sortedBy { it.page } }
                    if (notebook.isNotEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        Text(Settings.tr("Highlights & notes",
                            "التظليلات والملحوظات"), color = Amber,
                            fontWeight = FontWeight.SemiBold)
                        notebook.forEach { h ->
                            TextButton(modifier = Modifier.heightIn(min = 48.dp), onClick = {
                                page = h.page.coerceIn(0,
                                    maxOf(0, pages.lastIndex))
                                showToc = false }) {
                                Column(Modifier.weight(1f)) {
                                    Text(h.word, color = TextMain,
                                        fontSize = 14.sp,
                                        maxLines = 2,
                                        overflow =
                                            TextOverflow.Ellipsis)
                                    if (h.note.isNotBlank()) Text(
                                        h.note, color = TextMuted,
                                        fontSize = 12.sp,
                                        maxLines = 2,
                                        overflow =
                                            TextOverflow.Ellipsis)
                                }
                                Text("${h.page + 1}",
                                    color = TextMuted,
                                    fontSize = 13.sp)
                            }
                        }
                    }
                    if (bookmarks.isNotEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        Text("Bookmarks", color = Amber,
                            fontWeight = FontWeight.SemiBold)
                        bookmarks.forEach { i ->
                            TextButton(modifier = Modifier.heightIn(min = 48.dp), onClick = { page = i; showToc = false }) {
                                Text("🔖 Page ${i + 1}", color = TextMain) }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(modifier = Modifier.heightIn(min = 48.dp), onClick = { showToc = false }) {
                    Text("Close", color = Amber) }
            })
    }
}

/** Interactive illustrated test book (v2.6.5 rebuild): a real
 *  little book — cover + distinct illustrated pages — teaching
 *  every reader gesture with animated hints; each gesture must be
 *  performed to advance. Skip anytime; remembered; re-triggerable. */
@Composable
fun TestBookTutorial(onDone: () -> Unit) {
    val ctx = LocalContext.current
    data class TPage(val art: Int, val title: String, val body: String)
    val pages = listOf(
        TPage(0, "The Little Test Book",
            "A tiny illustrated book that teaches your fingers " +
                "every reading gesture in SeB Player."),
        TPage(1, "Chapter One · The Lighthouse",
            "Mina kept the light burning through every storm, " +
                "so the little boats could always find home. " +
                "Every night she climbed the ninety-nine steps, " +
                "trimmed the wick, and read one page to the sea."),
        TPage(2, "Chapter Two · The Whale",
            "Under the silver waves swam a gentle whale who " +
                "collected lost stories and returned them at dawn. " +
                "Mina traded him a poem for a map of everywhere " +
                "the light had ever reached."),
        TPage(3, "Chapter Three · The Forest",
            "The pines whispered in a language older than " +
                "roads, and Mina finally understood every word. " +
                "They told her where the wind keeps its spare " +
                "keys, and which roots remember the rain."),
        TPage(4, "Chapter Four · The Rocket",
            "She built a rocket from library cards and " +
                "moonlight, and packed exactly one sandwich. " +
                "The stars, politely, moved aside to let her " +
                "pass, and one of them waved."),
        TPage(5, "Chapter Five · The Garden",
            "Every flower in the garden was a bookmark, " +
                "holding a place in somebody's favourite day. " +
                "Mina watered the chapters that nobody had " +
                "opened in years, and they bloomed first."),
        TPage(6, "Chapter Six · The Castle",
            "The castle library had a door for every reader, " +
                "and behind each door, a chair by a warm fire. " +
                "Behind Mina's door the fire was already lit, " +
                "and the book was open to her page."),
        TPage(7, "The End · Sunrise",
            "And so Mina read happily ever after — which, " +
                "as every reader knows, is only the beginning. " +
                "Now the next book is yours: drag, flip, and " +
                "make every page your own."))
    val steps = listOf(
        "Drag the page" to
            "Grab anywhere and drag left — the fold forms at your finger and follows it. Let go early and the page springs back to its place.",
        "Tap the right edge" to "Tap the right side to turn the page.",
        "Return the page" to "Drag right (or tap the left edge) — the previous page settles back into place.",
        "Buttons" to "Tap the centre or swipe down for buttons; they hide by themselves. Swipe up hides them now.",
        "Make text bigger" to "Tap A+ to grow the font.",
        "Bookmark this page" to "Tap the bookmark icon.",
        "Switch theme" to "Tap the theme button to change paper.",
        "Open contents" to "Tap the contents button, then pick a chapter.")
    var step by remember { mutableIntStateOf(0) }
    var page by remember { mutableIntStateOf(0) }
    var font by remember { mutableFloatStateOf(17f) }
    var dark by remember { mutableStateOf(false) }
    var marked by remember { mutableStateOf(false) }
    var chrome by remember { mutableStateOf(true) }
    // Tutorial ring reads the REAL button Rect (boundsInRoot),
    // never hand-computed padding that drifts from the icon.
    var rootBounds by remember {
        mutableStateOf(androidx.compose.ui.geometry.Rect.Zero) }
    val btnBounds = remember {
        mutableStateMapOf<Int,
            androidx.compose.ui.geometry.Rect>() }
    var doneFlash by remember { mutableStateOf(false) }
    var showContents by remember { mutableStateOf(false) }
    val curl = remember {
        androidx.compose.animation.core.Animatable(0f) }
    var dragP by remember { mutableFloatStateOf(-1f) }
    var curlDir by remember { mutableIntStateOf(1) }
    var curling by remember { mutableStateOf(false) }
    var grabY by remember { mutableFloatStateOf(0.6f) }
    val scope = rememberCoroutineScope()
    fun finish() {
        ctx.getSharedPreferences("seb_tutorials", Context.MODE_PRIVATE)
            .edit().putBoolean("testbook_done", true).apply()
        onDone()
    }
    fun advance(action: Int) {
        if (action != step || doneFlash) return
        doneFlash = true
        scope.launch {
            kotlinx.coroutines.delay(650)
            doneFlash = false
            if (step >= steps.lastIndex) finish() else step++
        }
    }
    fun flip(dir: Int, action: Int, atY: Float = 0.6f) {
        if (curling || dragP >= 0f) return
        val target = page + dir
        // The gesture IS the step, even at the first/last page.
        // This used to return silently, so a reader who was on the
        // last page could never satisfy "Tap the right edge" and
        // the tutorial sat on step 2 forever (tank's report).
        if (target !in pages.indices) { advance(action); return }
        curlDir = dir; grabY = atY; curling = true
        scope.launch {
            curl.snapTo(0f)
            curl.animateTo(1f, tween(if (Motion.fadeOnly) 240 else 430,
                easing = androidx.compose.animation.core
                    .FastOutSlowInEasing))
            page = target; curl.snapTo(0f); curling = false
            advance(action)
        }
    }
    val bg = if (dark) Color(0xFF121110) else Color(0xFFF3E7CF)
    val fg = if (dark) Color(0xFFE8E2D4) else Color(0xFF3A2E1E)
    @Composable
    fun TPageSurface(idx: Int) {
        val p = pages[idx.coerceIn(0, pages.lastIndex)]
        Box(Modifier.fillMaxSize().background(bg)) {
            PaperTexture(dark = dark)
            Column(Modifier.fillMaxSize()
                .padding(horizontal = 18.dp, vertical = 64.dp),
                horizontalAlignment = Alignment.CenterHorizontally) {
                TestBookArt(p.art, Modifier.fillMaxWidth()
                    .aspectRatio(1.05f).clip(RoundedCornerShape(18.dp))
                    .border(1.dp, fg.copy(alpha = 0.25f),
                        RoundedCornerShape(18.dp)))
                Spacer(Modifier.height(18.dp))
                Text("✦", color = Amber, fontSize = 16.sp)
                Text(p.title, color = fg, fontSize = (font + 5).sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = FontFamily.Serif)
                Spacer(Modifier.height(10.dp))
                Text(p.body, color = fg, fontSize = font.sp,
                    textAlign = androidx.compose.ui.text.style
                        .TextAlign.Justify,
                    lineHeight = (font * 1.6f).sp,
                    fontFamily = FontFamily.Serif,
                    modifier = Modifier.fillMaxWidth())
            }
            Text("${idx + 1} / ${pages.size}",
                color = fg.copy(alpha = 0.5f), fontSize = 12.sp,
                modifier = Modifier.align(Alignment.BottomCenter)
                    .padding(bottom = 150.dp))
        }
    }
    Box(Modifier.fillMaxSize().background(bg)
        .onGloballyPositioned { rootBounds = it.boundsInRoot() }) {
        Box(Modifier.fillMaxSize()
            .pointerInput(step, page) {
                detectTapGestures { offset ->
                    val yFrac = offset.y / size.height
                    when {
                        yFrac < 0.10f -> { chrome = !chrome; advance(3) }
                        offset.x < size.width * 0.26f -> flip(-1, 2, yFrac)
                        offset.x > size.width * 0.74f -> flip(1, 1, yFrac)
                        else -> { chrome = !chrome; advance(3) }
                    }
                }
            }
            .pointerInput(step, page) {
                var totalX = 0f; var totalY = 0f; var vertical = false
                var lockedDir = 0
                detectDragGestures(
                    onDragStart = { offset ->
                        totalX = 0f; totalY = 0f; vertical = false
                        lockedDir = 0
                        grabY = (offset.y / size.height)
                            .coerceIn(0.08f, 0.94f) },
                    onDrag = { change, drag ->
                        change.consume(); totalX += drag.x
                        totalY += drag.y
                        if (!vertical && lockedDir == 0 &&
                            kotlin.math.abs(totalY) > 56f &&
                            kotlin.math.abs(totalY) >
                                kotlin.math.abs(totalX) * 1.6f)
                            vertical = true
                        if (!vertical) {
                            if (lockedDir == 0 &&
                                kotlin.math.abs(totalX) > 24f)
                                lockedDir = if (totalX < 0) 1 else -1
                            val dir = lockedDir
                            if (dir != 0 && !curling) {
                                curlDir = dir
                                val disp = if (dir > 0) -totalX
                                    else totalX
                                val scale = if (dir > 0)
                                    size.width * 2f
                                    else size.width * 1.15f
                                dragP = if (page + dir in
                                    pages.indices)
                                    (disp / scale).coerceIn(0f, 1f)
                                    else 0f
                            }
                        }
                    },
                    onDragEnd = {
                        val p = if (dragP >= 0f) dragP else 0f
                        if (vertical) {
                            chrome = totalY > 0; advance(3)
                            if (p > 0f) scope.launch {
                                curl.snapTo(p); dragP = -1f
                                curl.animateTo(0f,
                                    androidx.compose.animation.core
                                        .spring(dampingRatio = 0.9f,
                                            stiffness = 300f))
                            } else dragP = -1f
                            return@detectDragGestures
                        }
                        if (curling || lockedDir == 0 || p <= 0f) {
                            dragP = -1f
                            return@detectDragGestures
                        }
                        val dir = lockedDir
                        val target = page + dir
                        scope.launch {
                            curl.snapTo(p); dragP = -1f
                            if (p > (if (dir > 0) 0.15f else 0.20f) &&
                                target in pages.indices) {
                                curling = true
                                curl.animateTo(1f, tween(
                                    if (Motion.fadeOnly) 200 else 320,
                                    easing = androidx.compose.animation
                                        .core.FastOutSlowInEasing))
                                page = target; curl.snapTo(0f)
                                curling = false
                                advance(if (dir >= 0) 0 else 2)
                            } else if (p > (if (dir > 0) 0.15f
                                     else 0.20f)) {
                                // Same rule as flip(): a committed
                                // swipe in the right direction
                                // counts even when there is no next
                                // page to turn to.
                                curl.animateTo(0f,
                                    androidx.compose.animation.core
                                        .spring(dampingRatio = 0.9f,
                                            stiffness = 300f))
                                curl.snapTo(0f)
                                advance(if (dir >= 0) 0 else 2)
                            } else {
                                // Springs back to its exact place,
                                // never a backward flip.
                                curl.animateTo(0f,
                                    androidx.compose.animation.core
                                        .spring(dampingRatio = 0.9f,
                                            stiffness = 300f))
                                curl.snapTo(0f)
                            }
                        }
                    },
                    onDragCancel = {
                        val p = if (dragP >= 0f) dragP else 0f
                        if (p > 0f) scope.launch {
                            curl.snapTo(p); dragP = -1f
                            curl.animateTo(0f,
                                androidx.compose.animation.core.spring(
                                    dampingRatio = 0.9f,
                                    stiffness = 300f))
                            curl.snapTo(0f)
                        } else dragP = -1f
                    })
            }) {
            // Draw-phase flip progress (see EpubReader):
            // no per-frame recomposition of both pages, and
            // at rest only the plain page composes. The
            // curl.value term keeps spring-backs (which run
            // without curling=true) on the fold until flat.
            val flipping by remember {
                derivedStateOf {
                    dragP >= 0f || curling ||
                        curl.value > 0.001f } }
            fun displayPNow(): Float =
                if (dragP >= 0f) dragP else curl.value
            if (!flipping) TPageSurface(page)
            else if (curlDir >= 0) CurlBoxLive(
                t = { displayPNow() }, dir = 1, bg = bg,
                grabY = { grabY },
                neighbor = { TPageSurface(page + 1) },
                current = { TPageSurface(page) })
            else CurlBoxLive(t = { 1f - displayPNow() },
                dir = -1, bg = bg,
                grabY = { grabY },
                neighbor = { TPageSurface(page) },
                current = { TPageSurface(page - 1) })
        }
        // Animated gesture hint: pulsing ring at the target zone.
        if (!doneFlash) {
            // Gated: animations off = no infinite transition at
            // all (it used to run forever behind a static ring).
            val sAnimState = if (Settings.animationsOn)
                androidx.compose.animation.core
                    .rememberInfiniteTransition(label = "hint")
                    .animateFloat(0.75f, 1.25f,
                        androidx.compose.animation.core
                            .infiniteRepeatable(
                                tween(if (Perf.tier <= 0) 1200
                                    else 750),
                                androidx.compose.animation.core
                                    .RepeatMode.Reverse),
                        label = "hintScale")
            else remember { mutableFloatStateOf(1f) }
            val sAnim by sAnimState
            val s = if (Settings.animations)
                0.92f + (sAnim - 0.75f) * 0.16f else 1f
            val hintAlign = when (step) {
                0, 1 -> Alignment.CenterEnd
                2 -> Alignment.CenterStart
                3 -> Alignment.TopCenter
                else -> Alignment.TopEnd
            }
            // Steps 4-7 ring the exact top-bar IconButton
            // (48dp each, row padding 8dp): A+ rightmost,
            // then Theme, Bookmark, Contents leftwards.
            // Never scaled past the button, never clipped.
            val density = androidx.compose.ui.platform
                .LocalDensity.current
            val targetRect = if (step >= 4) btnBounds[step]
                else null
            val ringMod = if (targetRect != null &&
                    rootBounds != androidx.compose.ui.geometry
                        .Rect.Zero) {
                val cx = with(density) {
                    (targetRect.center.x - rootBounds.left)
                        .toDp() }
                val cy = with(density) {
                    (targetRect.center.y - rootBounds.top)
                        .toDp() }
                Modifier.align(Alignment.TopStart)
                    .offset(x = cx - 24.dp, y = cy - 24.dp)
            } else Modifier.align(hintAlign)
                .padding(PaddingValues(28.dp))
            Box(ringMod.zIndex(20f)
                .graphicsLayer { scaleX = s; scaleY = s }
                .size(if (step >= 4) 48.dp else 52.dp)
                .border(3.dp, Amber.copy(alpha = 0.85f),
                    androidx.compose.foundation.shape.CircleShape)
                .background(Amber.copy(alpha = 0.18f),
                    androidx.compose.foundation.shape.CircleShape),
                contentAlignment = Alignment.Center) {
                Text(when (step) {
                    0 -> "⟵"; 1 -> "›"; 2 -> "⟶"; 3 -> "↓"
                    4 -> "A+"; 5 -> "🔖"; 6 -> "◐"; else -> "☰"
                }, color = Amber, fontSize = 20.sp,
                    fontWeight = FontWeight.SemiBold)
            }
        }
        if (doneFlash) {
            val flashRect = btnBounds[step]
            val flashDensity = androidx.compose.ui.platform
                .LocalDensity.current
            val flashMod = if (flashRect != null &&
                    rootBounds != androidx.compose.ui.geometry.Rect.Zero) {
                val fx = with(flashDensity) {
                    (flashRect.center.x - rootBounds.left).toDp() }
                val fy = with(flashDensity) {
                    (flashRect.center.y - rootBounds.top).toDp() }
                Modifier.align(Alignment.TopStart)
                    .offset(x = fx - 32.dp, y = fy - 32.dp)
            } else Modifier.align(Alignment.TopCenter)
                .padding(top = 76.dp)
            Box(flashMod.zIndex(30f)
            .size(64.dp).clip(
                androidx.compose.foundation.shape.CircleShape)
            .background(Amber), contentAlignment = Alignment.Center) {
            Text("✓", color = Color.Black, fontSize = 34.sp,
                fontWeight = FontWeight.SemiBold)
            }
        }
        if (chrome || step >= 4) Row(Modifier.align(Alignment.TopCenter).fillMaxWidth()
            .background(bg.copy(alpha = 0.97f)).padding(8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text("Test book", color = fg, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f).padding(start = 8.dp))
            IconButton(onClick = { showContents = true },
                modifier = Modifier.onGloballyPositioned {
                    btnBounds[7] = it.boundsInRoot() }) {
                Icon(Icons.Outlined.MenuBook, "Contents", tint = fg) }
            IconButton(onClick = { marked = !marked; advance(5) },
                modifier = Modifier.onGloballyPositioned {
                    btnBounds[5] = it.boundsInRoot() }) {
                Icon(if (marked) Icons.Outlined.Bookmark
                    else Icons.Outlined.BookmarkBorder, "Bookmark",
                    tint = if (marked) Amber else fg) }
            IconButton(onClick = { dark = !dark; advance(6) },
                modifier = Modifier.onGloballyPositioned {
                    btnBounds[6] = it.boundsInRoot() }) {
                Icon(Icons.Outlined.Contrast, "Theme", tint = fg) }
            IconButton(onClick = {
                font = (font + 2f).coerceAtMost(26f); advance(4) },
                modifier = Modifier.onGloballyPositioned {
                    btnBounds[4] = it.boundsInRoot() }) {
                Text("A+", color = fg, fontWeight = FontWeight.SemiBold) }
        }
        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth()
            .padding(16.dp).clip(RoundedCornerShape(20.dp)).background(Card)
            .border(1.dp, GoldBorder, RoundedCornerShape(20.dp))
            .padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Step ${step + 1} of ${steps.size}: ${steps[step].first}",
                    color = TextMain, fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f))
                TextButton(modifier = Modifier.heightIn(min = 48.dp), onClick = { finish() }) {
                    Text("Skip", color = TextMuted) }
            }
            Text(steps[step].second, color = TextMuted, fontSize = 14.sp,
                lineHeight = 20.sp)
            Spacer(Modifier.height(10.dp))
            LinearProgressIndicator(
                progress = { (step + 1).toFloat() / steps.size },
                color = Amber, trackColor = TextMuted.copy(alpha = 0.25f),
                modifier = Modifier.fillMaxWidth().height(5.dp)
                    .clip(RoundedCornerShape(3.dp)))
        }
        if (showContents) AlertDialog(
            onDismissRequest = { showContents = false },
            containerColor = Card,
            title = { Text("Contents", color = TextMain) },
            text = { Column {
                pages.forEachIndexed { i, p ->
                    TextButton(modifier = Modifier.heightIn(min = 48.dp), onClick = {
                        page = i; showContents = false; advance(7) }) {
                        Text("${i + 1}. ${p.title}",
                            color = if (i == page) Amber else TextMain)
                    }
                }
            } },
            confirmButton = { TextButton(
                onClick = { showContents = false; advance(7) }) {
                Text("Close", color = Amber) } })
    }
}
