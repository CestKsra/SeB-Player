package com.ksra.sebplayer

import android.content.Context
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ClosedCaption
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Cast
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.MenuBook
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.People
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material.icons.outlined.QrCode
import androidx.compose.material.icons.outlined.School
import androidx.compose.material.icons.outlined.SportsEsports
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.sin

/*
 * Tutorials hub (v2.6.8, Shehab: "ظبطي توتريالز عشان اجربهم كلهم
 * التحديث الجي" + "كل توتوريال ب ستايلها الخاص حسب مكانها").
 *
 * One replayable hub (You sheet + Settings) of short topic cards —
 * never one long wall. Each topic carries its own visual identity
 * matching its place in the app: accent colour + animated motif
 * (cinematic cards, Netflix profile cards, subtitle pill, paper
 * page-fold, seek chevrons, equalizer bars, owl, discreet lock,
 * progress bar, update ring, QR frame) on the hub card AND on the
 * step sheet. Steps are short must-perform actions: tick "I tried
 * it" to move on, skip a step or the whole topic anytime.
 * Completion + furthest step are remembered (seb_tutorials prefs,
 * same store as the coach-mark tours). Arabic/English via
 * Settings.tr. Animations adapt: weak devices / animations off =
 * static motif, fade-only transitions, no infinite work.
 */

data class TutText(val en: String, val ar: String) {
    val t: String get() = Settings.tr(en, ar)
}

private fun lt(en: String, ar: String) = TutText(en, ar)

enum class TutMotif {
    CINEMATIC, NETFLIX, SUBTITLE, SEEK, PAPER, EQUALIZER,
    OWL, LOCK, PROGRESS, UPDATE, QR, GRID, CLOUD, SEARCH
}

data class TutStep(val title: TutText, val body: TutText, val tryIt: TutText)

data class TutTopic(
    val id: String,
    val icon: ImageVector,
    val accentSeed: Color,
    val motif: TutMotif,
    val title: TutText,
    val sub: TutText,
    val minutes: Int,
    /** Destination key for "Open it and try" (MainActivity maps it);
     *  null = no jump button (e.g. the discreet lock topic). */
    val dest: String?,
    val steps: List<TutStep>
) {
    /** Cinematic topics follow the user's chosen app colour. */
    val accent: Color get() =
        if (motif == TutMotif.CINEMATIC) Settings.accent else accentSeed
}

object TutorialProgress {
    private fun prefs(ctx: Context) =
        ctx.getSharedPreferences("seb_tutorials", Context.MODE_PRIVATE)

    /**
     * Bumped on EVERY write. Screens read [version.intValue] so a
     * topic finished in the hub updates the 0/14 badge immediately;
     * before this the You sheet and the hub showed a remembered count
     * that never saw a later completion (tester saw 0/14 forever).
     */
    val version = androidx.compose.runtime.mutableIntStateOf(0)

    private fun bump() { version.intValue = version.intValue + 1 }

    // Per-profile keys; legacy unscoped key still honoured.
    private fun key(id: String) =
        "hub_done_${Profile.activeId}_$id"

    /** Step and checklist keys are per-profile too. They used to be
     *  global ("hub_step_$id"), so one profile's half-finished
     *  topic appeared in another profile already ticked. */
    private fun stepKey(id: String) = "hub_step_${Profile.activeId}_$id"
    private fun checkedKey(id: String) =
        "hub_checked_${Profile.activeId}_$id"

    fun isDone(ctx: Context, id: String): Boolean {
        syncExternal(ctx)
        return prefs(ctx).getBoolean(key(id), false) ||
            prefs(ctx).getBoolean("hub_done_$id", false)
    }

    fun setDone(ctx: Context, id: String, done: Boolean = true) {
        prefs(ctx).edit().putBoolean(key(id), done).apply()
        bump()
    }

    /** Tutorials finished outside the hub record themselves:
     *  test book -> Books topic. No manual marking. */
    fun syncExternal(ctx: Context) {
        val p = prefs(ctx)
        if (p.getBoolean("testbook_done", false) &&
            !p.getBoolean(key("books"), false))
            p.edit().putBoolean(key("books"), true).apply()
    }

    fun furthestStep(ctx: Context, id: String): Int =
        maxOf(prefs(ctx).getInt(stepKey(id), 0),
            prefs(ctx).getInt("hub_step_$id", 0))

    fun setStep(ctx: Context, id: String, step: Int) {
        val p = prefs(ctx)
        if (step > p.getInt(stepKey(id), 0))
            p.edit().putInt(stepKey(id), step).apply()
        bump()
    }

    fun doneCount(ctx: Context): Int =
        tutorialTopics.count { isDone(ctx, it.id) }

    /** Performed steps, persisted: leaving a topic halfway
     *  used to keep only the furthest step, so ticked steps
     *  were lost and the topic could never honestly finish. */
    fun checkedSteps(ctx: Context, id: String): Set<Int> {
        val p = prefs(ctx)
        val mine = p.getString(checkedKey(id), null)
            ?: p.getString("hub_checked_$id", null)
        return mine?.split(',')?.mapNotNull { it.toIntOrNull() }
            ?.toSet() ?: emptySet()
    }

    fun setCheckedSteps(ctx: Context, id: String,
                        checked: Set<Int>) {
        prefs(ctx).edit().putString(checkedKey(id),
            checked.sorted().joinToString(",")).apply()
        bump()
    }

    // ---- First launch (Shehab: first open = tour + Settings
    // tutorial + cloud setup + everything) ----
    /** Topic shown first on a fresh install. */
    const val FIRST_LAUNCH_TOPIC_ID = "intro"

    /** Order the first-launch flow walks: welcome/tour, Home,
     *  Settings, cloud setup, then every mode's own tutorial. */
    val firstLaunchTopicOrder: List<String> = listOf(
        "intro", "newui", "appearance", "cloud", "films",
        "music", "books", "files", "photos", "downloads",
        "vault", "search", "profiles", "captions", "player",
        "arcade", "updates", "backup", "browser", "services")

    /** True until the first-launch tour is finished OR skipped.
     *  Parent gates this on fresh onboarding (Settings.onboarded
     *  flipping true / seb_tour offer_pending) so existing users
     *  are not re-toured; see firstLaunchTourSteps() in
     *  CoachMark.kt for the spotlight steps themselves. */
    fun firstLaunchTourPending(ctx: Context): Boolean =
        !prefs(ctx).getBoolean("first_launch_tour_seen", false)

    /** Call on tour Done AND on Skip: never nag twice. Skipping
     *  does not fake-complete the intro topic in the hub. */
    fun markFirstLaunchTourSeen(ctx: Context) {
        prefs(ctx).edit()
            .putBoolean("first_launch_tour_seen", true).apply()
        bump()
    }
}

/** Spotlight pointer style matching this topic's place, for when
 *  a destination coach tour is wired to the topic. Accents here
 *  and in [PointerStyle] are the same colours by design. */
val TutTopic.pointerStyle: PointerStyle
    get() = when (id) {
        "profiles" -> PointerStyle.NETFLIX
        "captions" -> PointerStyle.SUBTITLE
        "player" -> PointerStyle.SEEK
        "books" -> PointerStyle.PAPER
        "music" -> PointerStyle.EQUALIZER
        "arcade" -> PointerStyle.OWL
        "vault" -> PointerStyle.LOCK
        "downloads" -> PointerStyle.DOWNLOADS
        "updates" -> PointerStyle.UPDATE
        "backup" -> PointerStyle.QR
        "browser", "services" -> PointerStyle.DOWNLOADS
        "cloud" -> PointerStyle.CLOUD
        "search" -> PointerStyle.SEARCH
        "films", "files", "photos" -> PointerStyle.GRID
        else -> PointerStyle.CINEMATIC
    }

val tutorialTopics: List<TutTopic> = listOf(
    TutTopic(
        id = "intro", icon = Icons.Outlined.School,
        accentSeed = Color(0xFFE3B96B), motif = TutMotif.CINEMATIC,
        title = lt("Welcome — first-launch tour",
            "أهلًا بيك — جولة أول فتح"),
        sub = lt("Home, Settings, cloud setup, every mode",
            "الهوم، الإعدادات، إعداد السحابة، وكل الأقسام"),
        minutes = 2, dest = "tour",
        steps = listOf(
            TutStep(
                lt("Welcome to SeB", "أهلًا بيك في SeB"),
                lt("SeB is your films, music, books, files and photos in one calm app. This short tour shows where everything lives — skip any step, replay it anytime from Tutorials.",
                    "SeB هو أفلامك ومزيكتك وكتبك وملفاتك وصورك في برنامج واحد هادي. الجولة القصيرة دي بتوريك كل حاجة مكانها فين، تخطى أي خطوة وارجعلها أي وقت من الشروحات."),
                lt("Tap Next and follow the spotlight.",
                    "دوس التالي وامشِ مع السبوت لايت.")),
            TutStep(
                lt("Home is one screen", "الهوم شاشة واحدة"),
                lt("Home never scrolls: Films, Music, Books and Files cards, Photos in the centre, your stats and search at the bottom, and you/settings top-right.",
                    "الهوم عمره ما بيتمرّر: كروت الأفلام والمزيكا والكتب والملفات، والصور في النص، وإحصائياتك والبحث تحت، وانت والإعدادات فوق يمين."),
                lt("Look at the four cards and the centre Photos circle.",
                    "بص على الأربع كروت ودايرة الصور اللي في النص.")),
            TutStep(
                lt("Each mode has its own tutorial", "كل قسم له شرحه"),
                lt("Films, Music, Books, Files, Photos, Downloads, Vault, Settings, Cloud and Search each have a short guide in this hub — open one whenever you enter a mode for the first time.",
                    "الأفلام والمزيكا والكتب والملفات والصور والتنزيلات والخزنة والإعدادات والسحابة والبحث، كل واحد له شرح قصير هنا، افتحه أول مرة تدخل أي قسم."),
                lt("Open the Tutorials hub and scan the topics.",
                    "افتح الشروحات وبص على المواضيع.")),
            TutStep(
                lt("Settings tutorial: make it yours", "شرح الإعدادات: خلّيه على ذوقك"),
                lt("Tap your picture top-right for Settings. Language, colour, theme and shape apply across the whole app at once — change one and every screen follows.",
                    "دوس على صورتك فوق يمين عشان توصل للإعدادات. اللغة واللون والثيم والشكل بيطبقوا على البرنامج كله مرة واحدة، غيّر واحد وكل الشاشات هتلحقه."),
                lt("Open Settings and change the accent colour once.",
                    "افتح الإعدادات وغيّر لون التمييز مرة.")),
            TutStep(
                lt("Cloud setup (optional, 1 minute)", "إعداد السحابة (اختياري، دقيقة)"),
                lt("Cloud uses your own Google Drive: pick a Drive folder in the system picker and SeB streams from it, downloads for offline, and backs up there. The quota is your Drive's — SeB has no server and no extra account. Skip now and set it up later from the Cloud tutorial.",
                    "السحابة بتستخدم Google Drive بتاعك انت: اختار فولدر درايف من منتقي النظام وSeB هيشغّل منه، وينزّل للأوفلاين، ويعمل نسخ احتياطي هناك. المساحة من درايفك، وSeB ملوش سيرفر ولا حساب زيادة. تخطى دلوقتي وظبطه بعدين من شرح السحابة."),
                lt("Open Cloud and pick a Drive folder, or skip for now.",
                    "افتح السحابة واختار فولدر درايف، أو تخطى دلوقتي.")),
            TutStep(
                lt("Search finds the exact item", "البحث بيلاقي الحاجة بالظبط"),
                lt("The search bar at the bottom of Home searches everything together — films, music, books, files, photos and your cloud — and tapping a result opens that exact item, not just its mode.",
                    "شريط البحث تحت في الهوم بيدوّر في كل حاجة مع بعض: أفلام ومزيكا وكتب وملفات وصور وسحابتك، والدوس على نتيجة بيفتح الحاجة دي بالظبط مش قسمها بس."),
                lt("Search for something you own and open it.",
                    "دوّر على حاجة عندك وافتحها.")),
            TutStep(
                lt("This hub remembers you", "المكان ده بيفتكرك"),
                lt("Finished topics get a checkmark and half-finished ones keep your place. Come back anytime from your picture top-right → Tutorials.",
                    "المواضيع اللي خلصتها بيظهر عليها علامة صح، واللي في النص بيحتفظ بمكانك. ارجع أي وقت من صورتك فوق يمين ← الشروحات."),
                lt("Finish this topic to see your first checkmark.",
                    "خلّص الموضوع ده عشان تشوف أول علامة صح.")),
        )),
    TutTopic(
        id = "newui", icon = Icons.Outlined.Movie,
        accentSeed = Color(0xFFE3B96B), motif = TutMotif.GRID,
        title = lt("Home", "الهوم"),
        sub = lt("One screen: modes, centre Photos, stats, search",
            "شاشة واحدة: الأقسام، الصور في النص، الإحصائيات، البحث"),
        minutes = 1, dest = "home",
        steps = listOf(
            TutStep(
                lt("One screen, no scrolling", "شاشة واحدة من غير تمرير"),
                lt("Home is a single fixed screen — everything is visible at once and nothing hides below a scroll.",
                    "الهوم شاشة واحدة ثابتة، كل حاجة باينة مرة واحدة ومفيش حاجة مستخبية تحت تمرير."),
                lt("Look at Home top to bottom without swiping.",
                    "بص على الهوم من فوق لتحت من غير ما تمرّر.")),
            TutStep(
                lt("Films, Music, Books, Files", "أفلام ومزيكا وكتب وملفات"),
                lt("The four cards are the four modes, each with its real count. Tap a card to enter that mode; back returns here.",
                    "الأربع كروت هم الأربع أقسام، كل واحد بعدّاده الحقيقي. دوس كارت عشان تدخل قسمه، والرجوع بيرجعك هنا."),
                lt("Open Films, then come back.",
                    "افتح الأفلام وارجع.")),
            TutStep(
                lt("Photos in the centre", "الصور في النص"),
                lt("The circle in the middle is Photos, showing your latest real photo. It is its own mode, not part of Files.",
                    "الدايرة اللي في النص هي الصور، وبتوريك أحدث صورة حقيقية عندك. ده قسم لوحده، مش جزء من الملفات."),
                lt("Tap the centre Photos circle, then come back.",
                    "دوس دايرة الصور اللي في النص وارجع.")),
            TutStep(
                lt("Stats at the bottom", "الإحصائيات تحت"),
                lt("Under the cards, simple honest stats summarise your library — real counts only, never invented numbers.",
                    "تحت الكروت، إحصائيات بسيطة وصادقة بتلخص مكتبتك، أرقام حقيقية بس وعمرها ما بتخترع أرقام."),
                lt("Read your three stats.",
                    "اقرأ إحصائياتك التلاتة.")),
            TutStep(
                lt("Search at the bottom", "البحث تحت"),
                lt("The search bar under the stats searches every mode together and opens the exact film, song, book, file or photo you tap.",
                    "شريط البحث تحت الإحصائيات بيدوّر في كل الأقسام مع بعض وبيفتح الفيلم أو الأغنية أو الكتاب أو الملف أو الصورة اللي دوست عليها بالظبط."),
                lt("Search for a film you own and open it.",
                    "دوّر على فيلم عندك وافتحه.")),
            TutStep(
                lt("You and Settings, top-right", "انت والإعدادات فوق يمين"),
                lt("Your picture top-right (with the small gear) opens your profile and Settings: language, colour, theme, shape, profiles, Vault, Downloads, Tutorials and more.",
                    "صورتك فوق يمين (مع الترس الصغير) بتفتح بروفايلك والإعدادات: اللغة واللون والثيم والشكل والحسابات والخزنة والتنزيلات والشروحات وحاجات تانية."),
                lt("Tap your picture and read the sheet.",
                    "دوس على صورتك واقرأ الشيت.")),
        )),
    TutTopic(
        id = "films", icon = Icons.Outlined.Movie,
        accentSeed = Color(0xFFE3B96B), motif = TutMotif.CINEMATIC,
        title = lt("Films", "الأفلام"),
        sub = lt("Library poster grid, Discovery shelves, Downloads",
            "شبكة بوسترات المكتبة، رفوف الاكتشاف، التنزيلات"),
        minutes = 2, dest = "media",
        steps = listOf(
            TutStep(
                lt("Library is only yours", "المكتبة حاجاتك بس"),
                lt("Films opens on Library: a poster grid of the films and series actually on your phone or in your cloud. Nothing you do not own appears here.",
                    "الأفلام بتفتح على المكتبة: شبكة بوسترات للأفلام والمسلسلات اللي على موبايلك أو في سحابتك فعلًا. مفيش حاجة مش عندك بتظهر هنا."),
                lt("Open Films and look at the poster grid.",
                    "افتح الأفلام وبص على شبكة البوسترات.")),
            TutStep(
                lt("Discovery is for browsing", "الاكتشاف للتصفح"),
                lt("Discovery is a Letterboxd-style catalogue of shelves to browse for ideas — it is browse-only, separate from your Library, and titles there are not in your collection until you add them yourself.",
                    "الاكتشاف كتالوج رفوف على ستايل Letterboxd للتصفح والأفكار، للتصفح بس ومنفصل عن مكتبتك، والعناوين اللي هناك مش في مجموعتك لحد ما تزودها بنفسك."),
                lt("Open Discovery and browse one shelf.",
                    "افتح الاكتشاف وتصفح رف واحد.")),
            TutStep(
                lt("One simple bottom bar", "شريط تحت واحد وبسيط"),
                lt("Films has one bottom bar: Library, Discovery, Downloads. That is the whole navigation — no hidden tabs.",
                    "الأفلام ليها شريط تحت واحد: المكتبة، الاكتشاف، التنزيلات. ده التنقل كله، من غير تبويبات مستخبية."),
                lt("Tap Library, Discovery, then Downloads.",
                    "دوس المكتبة، الاكتشاف، وبعدين التنزيلات.")),
            TutStep(
                lt("Open the exact film", "افتح الفيلم بالظبط"),
                lt("Tap a poster for that film's page — play, resume where you left off, captions and details all live there.",
                    "دوس بوستر عشان توصل لصفحة الفيلم ده: التشغيل والاستكمال من مكانك والترجمة والتفاصيل كلها هناك."),
                lt("Open a film you have started before.",
                    "افتح فيلم بدأته قبل كده.")),
            TutStep(
                lt("Downloads stay simple", "التنزيلات بسيطة"),
                lt("The Downloads tab here is the same simple list as everywhere: link and torrent downloads together, duplicates merged, progress you can pause and resume.",
                    "تبويب التنزيلات هنا هو نفس القائمة البسيطة في كل مكان: تنزيلات اللينكات والتورنت مع بعض، والتكرارات مدموجة، وتقدم تقدر توقفه وتكمله."),
                lt("Open Downloads from the Films bar.",
                    "افتح التنزيلات من شريط الأفلام.")),
        )),
    TutTopic(
        id = "music", icon = Icons.Outlined.GraphicEq,
        accentSeed = Color(0xFFE58BB1), motif = TutMotif.EQUALIZER,
        title = lt("Music, rebuilt", "المزيكا بشكلها الجديد"),
        sub = lt("Continue hero, Now Playing, swipe actions",
            "كارت المتابعة، شاشة التشغيل، حركات السحب"),
        minutes = 2, dest = "music",
        steps = listOf(
            TutStep(
                lt("Music has its own Library", "المزيكا ليها مكتبتها"),
                lt("Music's Library is songs, albums, artists and playlists from your audio only — it is completely separate from the Films library and never opens it. The bar is Home, Search, Your Library; Podcasts & recordings live on Home.",
                    "مكتبة المزيكا أغاني وألبومات وفنانين وقوائم تشغيل من صوتياتك بس، منفصلة تمامًا عن مكتبة الأفلام وعمرها ما بتفتحها. الشريط: الهوم والبحث ومكتبتك، والبودكاست والتسجيلات على الهوم."),
                lt("Tap Your Library, then Home — find Podcasts & recordings.",
                    "دوس مكتبتك، وبعدين الهوم، ولاقي البودكاست والتسجيلات.")),
            TutStep(
                lt("Continue hero", "كارت المتابعة"),
                lt("Music opens with a Continue hero: your last song's artwork, blur and progress — one tap resumes exactly there.",
                    "المزيكا بتفتح بكارت متابعة: صورة آخر أغنية وضبابيتها وتقدمها، دوسة واحدة بتكمل من نفس المكان."),
                lt("Tap the Continue hero to resume.",
                    "دوس كارت المتابعة عشان تكمل.")),
            TutStep(
                lt("Now Playing", "شاشة التشغيل"),
                lt("Tap the mini-player for full Now Playing: artwork colors, lyrics, queue, sleep timer and equalizer/boost.",
                    "دوس المشغّل الصغير لشاشة التشغيل الكاملة: ألوان الصورة، الكلمات، قائمة الانتظار، مؤقت النوم والإيكولايزر."),
                lt("Open Now Playing and peek at the queue.",
                    "افتح شاشة التشغيل وبص على قائمة الانتظار.")),
            TutStep(
                lt("Swipe: queue & favorite", "اسحب: انتظار ومفضلة"),
                lt("Swipe a song row one way to queue it next, the other way to favorite it. Playing rows show a little equalizer dance.",
                    "اسحب صف أغنية ناحية عشان تحطها تالية في الانتظار، والناحية التانية للمفضلة. الصف الشغال بيظهر رقصة إيكولايزر صغيرة."),
                lt("Queue one song and favorite another by swiping.",
                    "حط أغنية في الانتظار وفضّل تانية بالسحب.")),
            TutStep(
                lt("Search & sections", "بحث وأقسام"),
                lt("Search finds songs, albums and artists instantly. Sections are distinct cards — nothing melts into the background.",
                    "البحث بيلاقي الأغاني والألبومات والفنانين على طول. الأقسام كروت واضحة، مفيش حاجة سايحة في الخلفية."),
                lt("Search for an artist you love.",
                    "دوّر على فنان بتحبه.")),
            TutStep(
                lt("Download a song from a link", "نزّل أغنية من لينك"),
                lt("The download button saves full songs from legal sources into your offline library; previews are labeled honestly.",
                    "زرار التنزيل بيحفظ أغاني كاملة من مصادر قانونية في مكتبتك الأوفلاين، والمعاينات متعلمة بصراحة."),
                lt("Find the download-from-link button in Music.",
                    "دوّر على زرار التنزيل من لينك في المزيكا.")),
        )),
    TutTopic(
        id = "books", icon = Icons.Outlined.MenuBook,
        accentSeed = Color(0xFFD9B380), motif = TutMotif.PAPER,
        title = lt("Books & the page fold", "الكتب وطيّة الصفحة"),
        sub = lt("Fold from your finger, release settles back",
            "اطوِ من صوبعك، وسيبها ترجع مكانها"),
        minutes = 1, dest = "books",
        steps = listOf(
            TutStep(
                lt("One bottom bar: Books / Reviews", "شريط تحت واحد: الكتب / المراجعات"),
                lt("Books has a single bottom bar with two places: Books (Continue, My books and shelf folders) and Reviews (your summaries and star ratings). No Discovery, no duplicated Library, no scrolling tabs.",
                    "الكتب ليها شريط تحت واحد بمكانين: المكتبة (كتبك) والاكتشاف (تصفح كتب جديدة). مفيش شرايط تانية ولا تبويبات بتتمرّر."),
                lt("Tap Reviews, rate a book, then back to Books.",
                    "دوس الاكتشاف، وبعدين ارجع للمكتبة.")),
            TutStep(
                lt("Start with the test book", "ابدأ بالكتاب التجريبي"),
                lt("Books has a built-in test book so you can feel the reader before adding your own EPUB/PDF.",
                    "قسم الكتب فيه كتاب تجريبي جاهز عشان تحس القارئ قبل ما تزود EPUB/PDF بتوعك."),
                lt("Open Books and open the test book.",
                    "افتح الكتب وافتح الكتاب التجريبي.")),
            TutStep(
                lt("Fold from your finger", "اطوِ من صوبعك"),
                lt("Drag from the page edge and the page folds under your finger, following it — like real paper.",
                    "اسحب من طرف الصفحة وهتتطوي تحت صوبعك وتلحقه، زي الورق الحقيقي."),
                lt("Drag slowly halfway and hold the fold.",
                    "اسحب ببطء للنص وامسك الطيّة.")),
            TutStep(
                lt("Release settles back", "السيبان بيرجعها مكانها"),
                lt("Let go before halfway and the page settles back smoothly — it never flips backward or jumps pages.",
                    "سيب قبل النص والصفحة هترجع مكانها بنعومة، عمرها ما هتتقلب لورا أو تنط صفحات."),
                lt("Release a half-fold and watch it settle.",
                    "سيب طيّة نص وشوفها وهي بترجع.")),
            TutStep(
                lt("Turn the page", "اقلّب الصفحة"),
                lt("Drag past halfway, swipe, or tap the page edge to turn. Your place is remembered per book.",
                    "اسحب بعد النص، أو مرّر، أو دوس على طرف الصفحة للتقليب. مكانك بيتحفظ لكل كتاب."),
                lt("Turn 3 pages, leave, and reopen the book.",
                    "اقلّب 3 صفحات، اخرج، وافتح الكتاب تاني.")),
            TutStep(
                lt("Whole page, last line safe", "صفحة كاملة وآخر سطر بأمان"),
                lt("Pages are fitted to your screen so the last line is never clipped. Set a daily reading goal on the Books home.",
                    "الصفحات متفصلة على شاشتك عشان آخر سطر ميتمسحش أبدًا. وحط هدف قراءة يومي من هوم الكتب."),
                lt("Check the last line, then set a reading goal.",
                    "بص على آخر سطر، وبعدين حط هدف قراءة.")),
            TutStep(
                lt("Zoom + pencil tools", "الزوم وأدوات القلم"),
                lt("Zoom in/out with the −/+ buttons or pinch, in portrait and landscape. The pencil icon opens Edit, Laser, Highlight and Notes — one clean place, like PDF apps.",
                    "زوّم بالـ −/+ أو بالقرص، في البرتريت واللاندسكيب. أيقونة القلم بتفتح الإيدت والليزر والتظليل والملاحظات، مكان واحد نضيف زي برامج الـPDF."),
                lt("Zoom in, then open the pencil tools.",
                    "زوّم، وبعدين افتح أدوات القلم.")),
        )),
    TutTopic(
        id = "files", icon = Icons.Outlined.FolderOpen,
        accentSeed = Color(0xFF7BD88F), motif = TutMotif.GRID,
        title = lt("Files", "الملفات"),
        sub = lt("Files, Folders and the Space donut",
            "الملفات والفولدرات ودونات المساحة"),
        minutes = 2, dest = "files",
        steps = listOf(
            TutStep(
                lt("Three places: Files / Folders / Space", "تلات أماكن: ملفات / فولدرات / مساحة"),
                lt("Files has three tabs: Files (everything in one list), Folders (grouped by their real folders) and Space (where your storage goes).",
                    "الملفات ليها تلات تبويبات: الملفات (كل حاجة في قائمة واحدة)، الفولدرات (متجمعة بفولدراتها الحقيقية)، والمساحة (تخزينك رايح فين)."),
                lt("Tap Files, Folders, then Space.",
                    "دوس الملفات، الفولدرات، وبعدين المساحة.")),
            TutStep(
                lt("The Space donut", "دونات المساحة"),
                lt("Space draws a donut of real categories — apps, photos, videos, audio, documents, other — measured, never guessed, with counts beside it.",
                    "المساحة بترسم دونات لفئات حقيقية: تطبيقات وصور وفيديو وصوت ومستندات وغيره، متقاسة وعمرها ما بتتخمّن، وبأعداد جنبها."),
                lt("Open Space and find your biggest category.",
                    "افتح المساحة ودوّر على أكبر فئة عندك.")),
            TutStep(
                lt("Storage warning", "تحذير المساحة"),
                lt("When storage runs low SeB warns you plainly before downloads or backups fail — free space from Space instead of finding out mid-download.",
                    "لما المساحة تقل SeB بيحذرك بوضوح قبل ما التنزيلات أو النسخ الاحتياطي يفشلوا، فضّي مساحة من تبويب المساحة بدل ما تكتشف في نص تنزيل."),
                lt("Check how much free space Space reports.",
                    "بص المساحة بتقول فاضي قد إيه.")),
            TutStep(
                lt("Search filters this mode", "البحث بيصفّي القسم ده"),
                lt("Search inside Files filters every tab — files, folders and categories — while Home search looks across all modes and opens the exact item.",
                    "البحث جوه الملفات بيصفّي كل التبويبات: الملفات والفولدرات والفئات، وبحث الهوم بيدوّر في كل الأقسام وبيفتح الحاجة بالظبط."),
                lt("Search Files for a document name.",
                    "دوّر في الملفات على اسم مستند.")),
            TutStep(
                lt("Undo bar saves mistakes", "شريط التراجع بينقذ الغلطات"),
                lt("After a delete or move, an Undo bar appears where the result is reported. Tap Undo quickly and exactly what moved comes back.",
                    "بعد حذف أو نقل، شريط تراجع بيظهر مكان ما النتيجة بتتقال. دوس تراجع بسرعة واللي اتنقل بالظبط هيرجع."),
                lt("Move one file and use Undo to bring it back.",
                    "انقل ملف واحد واستخدم التراجع عشان ترجعه.")),
        )),
    TutTopic(
        id = "photos", icon = Icons.Outlined.PhotoLibrary,
        accentSeed = Color(0xFFE58BB1), motif = TutMotif.GRID,
        title = lt("Photos", "الصور"),
        sub = lt("Date grid, Albums, Organise, pro editor",
            "شبكة التاريخ، الألبومات، التنظيم، المحرر الاحترافي"),
        minutes = 2, dest = "photos",
        steps = listOf(
            TutStep(
                lt("Date grid first", "شبكة التاريخ الأول"),
                lt("Photos opens on a date-ordered grid of every photo — newest first, day headings if you want them (Settings).",
                    "الصور بتفتح على شبكة مرتبة بالتاريخ لكل الصور، الأحدث الأول، وعناوين أيام لو عايزها (من الإعدادات)."),
                lt("Scroll the date grid to last month.",
                    "مرّر شبكة التاريخ لحد الشهر اللي فات.")),
            TutStep(
                lt("Albums as cards", "الألبومات كروت"),
                lt("Albums shows each album as a card with its real cover and count — tap a card for that album only.",
                    "الألبومات بتوري كل ألبوم ككارت بغلافه الحقيقي وعدده، دوس كارت عشان تشوف الألبوم ده بس."),
                lt("Open Albums and tap one album card.",
                    "افتح الألبومات ودوس كارت ألبوم واحد.")),
            TutStep(
                lt("Organise", "التنظيم"),
                lt("Organise gathers smart albums and cleanup helpers — screenshots, duplicates and the like — so sorting thousands of photos stays a few taps, not an afternoon.",
                    "التنظيم بيجمع ألبومات ذكية ومساعدات تنضيف: سكرين شوتس وتكرارات وحاجات شبهها، عشان ترتيب آلاف الصور يفضل دوسات قليلة مش بعد ضهر كامل."),
                lt("Open Organise and look at one smart album.",
                    "افتح التنظيم وبص على ألبوم ذكي واحد.")),
            TutStep(
                lt("Pro editor", "المحرر الاحترافي"),
                lt("Open any photo and edit it properly: crop, looks/filters, adjustments and drawing, with undo for strokes. Saving keeps the edit honest — check before/after before you commit.",
                    "افتح أي صورة وعدّلها صح: قص ولوكس/فلاتر وتعديلات ورسم، مع تراجع للخطوط. الحفظ بيخلي التعديل صادق، بص على قبل/بعد قبل ما تأكد."),
                lt("Edit one photo, undo a stroke, then save a copy.",
                    "عدّل صورة واحدة، تراجع عن خط، واحفظ نسخة.")),
            TutStep(
                lt("Trash has an Undo bar", "المهملات ليها شريط تراجع"),
                lt("Deleting photos moves them to the system trash and an Undo bar appears right where the result is reported — tap Undo and exactly those photos come back.",
                    "حذف الصور بينقلها لمهملات النظام وشريط تراجع بيظهر مكان ما النتيجة بتتقال بالظبط، دوس تراجع والصور دي بالظبط هترجع."),
                lt("Trash one test photo and undo it.",
                    "ارمِ صورة تجريبية واحدة وتراجع عنها.")),
        )),
    TutTopic(
        id = "downloads", icon = Icons.Outlined.CloudDownload,
        accentSeed = Color(0xFF6EA8E4), motif = TutMotif.PROGRESS,
        title = lt("Downloads in background", "تنزيلات في الخلفية"),
        sub = lt("Progress you can follow anywhere",
            "تقدم تقدر تتابعه من أي مكان"),
        minutes = 2, dest = "downloads",
        steps = listOf(
            TutStep(
                lt("Start a download", "ابدأ تنزيل"),
                lt("Paste a magnet or link, or share one to SeB. Pick quality/format when offered — every option shows its size in MB, photo posts show each slide and the total, and anything SeB cannot price says \"size unknown\" instead of guessing.",
                    "الصق ماجنت أو لينك، أو شاركه لـSeB. اختار الجودة/الصيغة لما تتعرض، كل اختيار بحجمه بالميجا، ومنشورات الصور بكل صورة والمجموع، وأي حاجة SeB ميعرفش سعرها بيقول «الحجم غير معروف» بدل ما يخمّن."),
                lt("Open Downloads and look at the add box.",
                    "افتح التنزيلات وبص على خانة الإضافة.")),
            TutStep(
                lt("Leave — it keeps going", "سيبه وهو بيكمل"),
                lt("Downloads run in the background. Close SeB, watch a film, lock the phone — progress continues.",
                    "التنزيلات بتشتغل في الخلفية. اقفل SeB، اتفرج على فيلم، اقفل الموبايل، والتقدم بيكمل."),
                lt("Start one, leave SeB, and come back to it.",
                    "ابدأ واحد، سيب SeB، وارجع له.")),
            TutStep(
                lt("Progress in the notification", "التقدم في الإشعار"),
                lt("The notification shows the poster, percent and speed with pause/cancel — no need to reopen SeB to check.",
                    "الإشعار بيوريك البوستر والنسبة والسرعة مع إيقاف/إلغاء، مش لازم تفتح SeB عشان تطمن."),
                lt("Pull down notifications during a download.",
                    "اسحب الإشعارات أثناء تنزيل شغال.")),
            TutStep(
                lt("Pause, resume, cancel", "إيقاف واستكمال وإلغاء"),
                lt("Each download row can pause and resume where it stopped, even after a restart, and shows done MB of total MB. Cancel stops it; Resume picks the partial file back up.",
                    "كل صف تنزيل يقدر يقف ويكمل من مكانه، حتى بعد إعادة التشغيل، وبيوريك الميجا اللي خلصت من المجموع. الإلغاء بيوقفه، والاستكمال بيرجع للملف الجزئي."),
                lt("Pause a download, then resume it.",
                    "وقّف تنزيل، وبعدين كمّله.")),
            TutStep(
                lt("Links and torrents, deduplicated", "لينكات وتورنت من غير تكرار"),
                lt("Link downloads and torrents live in one simple list. Adding the same link at the same quality twice does not create two jobs — SeB deduplicates it into one.",
                    "تنزيلات اللينكات والتورنت في قائمة واحدة بسيطة. إضافة نفس اللينك بنفس الجودة مرتين مش بتعمل شغلتين، SeB بيدمجها في واحدة."),
                lt("Add a link you already downloaded and watch it merge.",
                    "زوّد لينك نزّلته قبل كده وشوفه وهو بيندمج.")),
            TutStep(
                lt("Finished = in your library", "خلص يعني في مكتبتك"),
                lt("Completed files appear in their mode's Library automatically — films in Films, songs in Music — with no rescanning by hand.",
                    "الملفات اللي خلصت بتظهر في مكتبة قسمها لوحدها: الأفلام في الأفلام والأغاني في المزيكا، من غير إعادة مسح يدوي."),
                lt("Find a finished download in its Library.",
                    "دوّر على تنزيل خلص في مكتبته.")),
        )),
    TutTopic(
        id = "vault", icon = Icons.Outlined.Lock,
        accentSeed = Color(0xFF8FA3B8), motif = TutMotif.LOCK,
        title = lt("Your private corner", "ركنك الخاص"),
        sub = lt("One discreet lock, nothing advertised",
            "قفل واحد هادي، من غير إعلان"),
        minutes = 1, dest = null,
        steps = listOf(
            TutStep(
                lt("Only the small lock", "القفل الصغير بس"),
                lt("Tap your avatar: Vault sits in the YOURS group with a lock icon. It asks for your PIN — or fingerprint if you turned it on — before showing anything.",
                    "دوس على صورتك: الخزنة في مجموعة «حاجاتك» بأيقونة قفل، وبتطلب رقمك السري — أو البصمة لو مفعّلها — قبل ما توري أي حاجة."),
                lt("Tap your avatar and find Vault (don't tap yet).",
                    "دوس على صورتك ودوّر على الخزنة (متدوسش لسه).")),
            TutStep(
                lt("Your PIN (4 to 8 digits)", "رقمك السري (من 4 لـ 8 أرقام)"),
                lt("Tap Vault and enter your PIN (4 to 8 digits). First time, you set the PIN — there is no recovery, so keep it safe.",
                    "دوس القفل وادخل رقمك السري (من 4 لـ 8 أرقام). أول مرة هتحط الرقم، ومفيش استرجاع، فحافظ عليه."),
                lt("Tap the lock and unlock your corner.",
                    "دوس القفل وافتح ركنك.")),
            TutStep(
                lt("Private, not encrypted", "خاص، مش مشفّر"),
                lt("Honest label: Vault files are hidden in SeB's private space behind your fingerprint and PIN, but they are NOT encrypted. It keeps them out of your gallery and other apps — it is not encryption against someone who already has your unlocked phone.",
                    "تسمية صادقة: ملفات الخزنة مستخبية في مساحة SeB الخاصة ورا بصمتك ورقمك السري، بس هي مش مشفّرة. هي بتبعدها عن الجاليري وباقي البرامج، مش تشفير ضد حد معاه موبايلك مفتوح أصلًا."),
                lt("Read that once more — private means hidden + locked.",
                    "اقرأ دي مرة كمان: خاص يعني مستخبي ومقفول.")),
            TutStep(
                lt("Files move in, one copy", "الملفات بتتنقل، نسخة واحدة"),
                lt("Adding a file moves it into SeB's private locked space — it disappears from your gallery and other apps. Exactly one copy exists.",
                    "إضافة ملف بتنقله لمساحة SeB الخاصة المقفولة، وبيختفي من الجاليري وباقي البرامج. نسخة واحدة بس موجودة."),
                lt("Add one file and check your gallery after.",
                    "زوّد ملف واحد وبص على الجاليري بعدها.")),
            TutStep(
                lt("Restore returns it home", "الاسترجاع بيرجعه بيته"),
                lt("Restore puts the file back in its original place — no choosing folders, no duplicates left behind.",
                    "الاسترجاع بيرجع الملف مكانه الأصلي، من غير اختيار فولدرات ولا نسخ زيادة."),
                lt("Restore that file and find it back home.",
                    "استرجع الملف ده ولاقيه رجع مكانه.")),
            TutStep(
                lt("Fingerprint unlock", "الفتح بالبصمة"),
                lt("Turn on fingerprint in the ⋯ menu inside your private corner. Your PIN always stays as the fallback.",
                    "فعّل البصمة من قائمة ⋯ جوه ركنك الخاص. الرقم السري هيفضل دايمًا البديل."),
                lt("Enable fingerprint, lock, and unlock with it.",
                    "فعّل البصمة، اقفل، وافتح بيها.")),
        )),
    TutTopic(
        id = "appearance", icon = Icons.Outlined.Palette,
        accentSeed = Color(0xFFE3B96B), motif = TutMotif.CINEMATIC,
        title = lt("Settings", "الإعدادات"),
        sub = lt("Language, colour, theme, shape — app-wide",
            "اللغة واللون والثيم والشكل، على البرنامج كله"),
        minutes = 2, dest = "settings",
        steps = listOf(
            TutStep(
                lt("Where Settings lives", "الإعدادات مكانها فين"),
                lt("Tap your picture top-right on Home, then Settings. Everything below applies across the whole app at once — Home, every mode, sheets and tutorials.",
                    "دوس على صورتك فوق يمين في الهوم، وبعدين الإعدادات. كل اللي تحت بيطبق على البرنامج كله مرة واحدة: الهوم وكل الأقسام والشيتات والشروحات."),
                lt("Open Settings from your picture.",
                    "افتح الإعدادات من صورتك.")),
            TutStep(
                lt("Language", "اللغة"),
                lt("Your app language (English/Arabic) drives the whole interface, subtitle/audio defaults and messages. Arabic mirrors layouts and tour arrows automatically.",
                    "لغة البرنامج (إنجليزي/عربي) بتقود الواجهة كلها وافتراضيات الترجمة والصوت والرسايل. والعربي بيعكس التخطيط وأسهم الجولة لوحده."),
                lt("Check your language in Settings.",
                    "بص على لغتك في الإعدادات.")),
            TutStep(
                lt("Colour", "اللون"),
                lt("Pick an accent colour and buttons, highlights, progress and tutorials everywhere follow it. Amber is the house default.",
                    "اختار لون تمييز والزراير والإبراز والتقدم والشروحات في كل مكان هتلحقه. الكهرماني هو افتراضي البيت."),
                lt("Change the accent and look at Home.",
                    "غيّر لون التمييز وبص على الهوم.")),
            TutStep(
                lt("Theme", "الثيم"),
                lt("Theme sets how dark SeB is — pure black, dark or charcoal. Dark, calm and uncluttered is the house style.",
                    "الثيم بيحدد SeB غامق قد إيه: أسود صافي أو داكن أو فحمي. الغامق والهادي والنضيف هو ستايل البيت."),
                lt("Try another theme for one minute.",
                    "جرّب ثيم تاني لمدة دقيقة.")),
            TutStep(
                lt("Shape", "الشكل"),
                lt("Shape — rounded, soft or sharp — rescales every card and button corner in the app together, so nothing looks half-changed.",
                    "الشكل (مدوّر أو ناعم أو حاد) بيغيّر أركان كل كارت وزرار في البرنامج مع بعض، عشان مفيش حاجة تبان نص متغيّرة."),
                lt("Flip Shape once and check a mode card.",
                    "بدّل الشكل مرة وبص على كارت قسم.")),
            TutStep(
                lt("Animations & text size", "الأنيميشن وحجم الخط"),
                lt("Smooth animation everywhere, but weak devices and animations-off get calm fades instead of jank. Text size scales reading text without clipping buttons.",
                    "أنيميشن ناعم في كل حاجة، بس الأجهزة الضعيفة وإيقاف الأنيميشن بياخدوا تلاشي هادي بدل التقطيع. وحجم الخط بيكبّر نص القراءة من غير ما يقص الزراير."),
                lt("Toggle animations and feel the difference.",
                    "بدّل الأنيميشن وحس الفرق.")),
            TutStep(
                lt("The rest of Settings", "باقي الإعدادات"),
                lt("Profiles & users, Storage & backup (QR/file), Cloud, Services, Privacy and updates all live in Settings too — each has its own tutorial in this hub.",
                    "الحسابات والمستخدمين والتخزين والنسخ الاحتياطي (QR/ملف) والسحابة والخدمات والخصوصية والتحديثات كلها في الإعدادات برضه، وكل واحدة ليها شرحها هنا."),
                lt("Scroll Settings once and spot Cloud.",
                    "مرّر الإعدادات مرة ودوّر على السحابة.")),
        )),
    TutTopic(
        id = "cloud", icon = Icons.Outlined.Cloud,
        accentSeed = Color(0xFF6EC1E4), motif = TutMotif.CLOUD,
        title = lt("Cloud — your Google Drive", "السحابة — Google Drive بتاعك"),
        sub = lt("Pick a Drive folder: stream, offline, backup",
            "اختار فولدر درايف: تشغيل، أوفلاين، نسخ احتياطي"),
        minutes = 2, dest = "cloud",
        steps = listOf(
            TutStep(
                lt("Your Drive, no SeB server", "درايفك انت، من غير سيرفر SeB"),
                lt("Cloud is your own Google Drive, nothing else: SeB runs no server, holds no copy, and the storage quota is simply your Drive's quota.",
                    "السحابة هي Google Drive بتاعك وبس: SeB مش مشغّل سيرفر ولا ماسك نسخة، ومساحة التخزين هي مساحة درايفك ببساطة."),
                lt("Open Cloud and read the quota line.",
                    "افتح السحابة واقرأ سطر المساحة.")),
            TutStep(
                lt("Pick a Drive folder", "اختار فولدر درايف"),
                lt("Setup is one system picker: choose the Drive folder SeB may use and confirm in Android's own picker. No password is typed into SeB, ever.",
                    "الإعداد منتقي نظام واحد: اختار فولدر الدرايف اللي SeB يقدر يستخدمه وأكد في منتقي أندرويد نفسه. مفيش باسورد بيتكتب في SeB أبدًا."),
                lt("Pick your Drive folder in the system picker.",
                    "اختار فولدر الدرايف بتاعك في منتقي النظام.")),
            TutStep(
                lt("Stream from Drive", "شغّل من الدرايف"),
                lt("Films, music, books and files in that folder appear in their modes and stream straight from Drive — no need to download first on good Wi-Fi.",
                    "الأفلام والمزيكا والكتب والملفات في الفولدر ده بتظهر في أقسامها وبتشتغل من الدرايف على طول، مش لازم تنزّل الأول على واي فاي كويس."),
                lt("Stream one cloud film for a minute.",
                    "شغّل فيلم سحابي واحد لمدة دقيقة.")),
            TutStep(
                lt("Download for offline", "نزّل للأوفلاين"),
                lt("Any cloud item can be downloaded to the phone for offline — flights, weak signal, saving data. It then plays from the phone copy.",
                    "أي حاجة سحابية تقدر تنزّلها للموبايل للأوفلاين: طيارات أو إشارة ضعيفة أو توفير بيانات. وبعدين بتشتغل من نسخة الموبايل."),
                lt("Download one cloud item for offline.",
                    "نزّل حاجة سحابية واحدة للأوفلاين.")),
            TutStep(
                lt("Backup + auto-backup", "نسخ احتياطي + تلقائي"),
                lt("Back up your profile, settings, lists and history into the same Drive folder, and turn on auto-backup so SeB keeps it fresh by itself. QR/file backup still works with no cloud at all.",
                    "اعمل نسخ احتياطي لبروفايلك وإعداداتك وقوائمك وتاريخك في نفس فولدر الدرايف، وشغّل النسخ التلقائي عشان SeB يخليه جديد لوحده. ونسخ QR/الملف لسه شغال من غير سحابة خالص."),
                lt("Run one backup, then turn auto-backup on.",
                    "اعمل نسخ احتياطي واحد، وبعدين شغّل التلقائي.")),
            TutStep(
                lt("Storage warning", "تحذير المساحة"),
                lt("If your Drive or phone storage runs low, SeB warns you before a backup or offline download fails — the warning names which side is full.",
                    "لو مساحة درايفك أو موبايلك قلّت، SeB بيحذرك قبل ما نسخ احتياطي أو تنزيل أوفلاين يفشل، والتحذير بيقول أنهي ناحية اللي مليانة."),
                lt("Check both quota lines in Cloud.",
                    "بص على سطري المساحة في السحابة.")),
            TutStep(
                lt("Undo bar for cloud mistakes", "شريط التراجع لغلطات السحابة"),
                lt("Removed or moved something by mistake? The Undo bar appears where the result is reported — tap Undo and it comes back exactly as it was.",
                    "شلت أو نقلت حاجة بالغلط؟ شريط التراجع بيظهر مكان ما النتيجة بتتقال، دوس تراجع وهترجع زي ما كانت بالظبط."),
                lt("Move one cloud file and undo it.",
                    "انقل ملف سحابي واحد وتراجع عنه.")),
        )),
    TutTopic(
        id = "search", icon = Icons.Outlined.Search,
        accentSeed = Color(0xFFF0B24A), motif = TutMotif.SEARCH,
        title = lt("Search everything", "دوّر في كل حاجة"),
        sub = lt("One search, opens the exact item",
            "بحث واحد، بيفتح الحاجة بالظبط"),
        minutes = 1, dest = "search",
        steps = listOf(
            TutStep(
                lt("Search lives at the bottom of Home", "البحث تحت في الهوم"),
                lt("The search bar under Home's stats is the one unified search. Mode searches still filter inside their own mode.",
                    "شريط البحث تحت إحصائيات الهوم هو البحث الموحد الواحد. وبحث كل قسم لسه بيصفّي جوه قسمه."),
                lt("Tap the Home search bar.",
                    "دوس شريط بحث الهوم.")),
            TutStep(
                lt("Every mode together", "كل الأقسام مع بعض"),
                lt("One query looks across films, music, books, files, photos and your cloud folder together — you do not need to remember where something lives.",
                    "استعلام واحد بيدوّر في الأفلام والمزيكا والكتب والملفات والصور وفولدر سحابتك مع بعض، مش لازم تفتكر الحاجة عايشة فين."),
                lt("Search a name that exists in two modes.",
                    "دوّر على اسم موجود في قسمين.")),
            TutStep(
                lt("Tap opens the exact item", "الدوس بيفتح الحاجة بالظبط"),
                lt("Tapping a result opens that exact film, song, book, file or photo — never just its mode's home page, and never an old screen.",
                    "الدوس على نتيجة بيفتح الفيلم أو الأغنية أو الكتاب أو الملف أو الصورة دي بالظبط، عمره ما بيفتح هوم قسمها بس ولا شاشة قديمة."),
                lt("Open one result and check it is the item itself.",
                    "افتح نتيجة واحدة واتأكد إنها الحاجة نفسها.")),
            TutStep(
                lt("Honest no-results", "لا نتائج بصراحة"),
                lt("If nothing matches, search says so plainly instead of filling the screen with guesses. Shorten the name and try again.",
                    "لو مفيش حاجة مطابقة، البحث بيقول كده بوضوح بدل ما يملى الشاشة تخمينات. قصّر الاسم وجرّب تاني."),
                lt("Search gibberish once and read the empty state.",
                    "دوّر على كلام عشوائي مرة واقرأ حالة الفراغ.")),
        )),
    TutTopic(
        id = "profiles", icon = Icons.Outlined.People,
        accentSeed = Color(0xFFE4574D), motif = TutMotif.NETFLIX,
        title = lt("Profiles & users", "الحسابات والمستخدمين"),
        sub = lt("Who's watching, PINs, permissions",
            "مين بيتفرج، الأرقام السرية، الصلاحيات"),
        minutes = 2, dest = "settings",
        steps = listOf(
            TutStep(
                lt("Who's watching on open", "مين بيتفرج عند الفتح"),
                lt("Settings → Profiles & users → turn on \"Who's watching at launch\". With 2+ profiles, SeB asks who is watching every time it opens.",
                    "الإعدادات ← الحسابات والمستخدمين ← شغّل «مين بيتفرج عند الفتح». لو عندك حسابين أو أكتر، SeB هيسأل مين بيتفرج كل مرة يفتح."),
                lt("Open Settings → Profiles & users and flip the switch.",
                    "افتح الإعدادات ← الحسابات والمستخدمين وشغّل الزر.")),
            TutStep(
                lt("Up to 3 profiles", "لحد 3 حسابات"),
                lt("Add profiles from the picker, your avatar → Users, or Settings. Three is the max — at the cap SeB says so plainly instead of a dead button.",
                    "زوّد حسابات من شاشة الاختيار أو صورتك ← المستخدمين أو الإعدادات. الحد الأقصى 3، وعند الحد SeB بيقولك بوضوح بدل زرار ميت."),
                lt("Add a second profile (or check the 3-profile note).",
                    "زوّد حساب تاني (أو شوف ملحوظة حد الـ3 حسابات).")),
            TutStep(
                lt("Set or change a PIN", "حط أو غيّر الرقم السري"),
                lt("In Profiles & users, tap a profile's PIN to set or change it. A locked profile asks for its PIN before switching in. Five wrong tries pause entry for 30 seconds.",
                    "في الحسابات والمستخدمين، دوس على الرقم السري لأي حساب عشان تحطه أو تغيّره. الحساب المقفول بيطلب رقمه قبل الدخول، و5 محاولات غلط بتوقف الدخول 30 ثانية."),
                lt("Set a PIN on one profile, then switch away and back.",
                    "حط رقم سري لحساب، وبدّل بعيد عنه وارجع له.")),
            TutStep(
                lt("Permissions per profile", "صلاحيات لكل حساب"),
                lt("Toggle what each profile can reach: the lock, Downloads, Browser, Services, Storage, Backup, Settings, Arcade, Music, Books, Media. Denied areas simply disappear for them.",
                    "اتحكم كل حساب يوصل لإيه: القفل، التنزيلات، المتصفح، الخدمات، التخزين، النسخ الاحتياطي، الإعدادات، الأركيد، المزيكا، الكتب، الميديا. اللي ممنوع بيختفي من عندهم."),
                lt("Turn one area off for a profile and switch into it.",
                    "اقفل منطقة واحدة عن حساب وادخل عليه وشوف.")),
            TutStep(
                lt("Admin & guest", "الأدمن والضيف"),
                lt("The admin (first) profile always has full access and can reset any PIN. A guest profile starts with the private areas already hidden.",
                    "حساب الأدمن (الأول) دايمًا له كل الصلاحيات ويقدر يصفّر أي رقم سري. حساب الضيف بيبدأ والمناطق الخاصة مخفية عنه."),
                lt("Find the Admin badge in Profiles & users.",
                    "دوّر على علامة الأدمن في الحسابات والمستخدمين.")),
            TutStep(
                lt("Quick switch from your avatar", "تبديل سريع من صورتك"),
                lt("Tap your avatar, then the gold Switch pill: profiles switch instantly — locked ones pop the PIN pad. Favorites, history and scores stay separate per profile.",
                    "دوس على صورتك وبعدين زرار التبديل الذهبي: الحسابات بتبدّل على طول، والمقفول بيطلع لوحة الرقم السري. المفضلة والتاريخ والنقط منفصلين لكل حساب."),
                lt("Tap your avatar → Switch and pick a profile.",
                    "دوس على صورتك ← تبديل واختار حساب.")),
        )),
    TutTopic(
        id = "captions", icon = Icons.Outlined.ClosedCaption,
        accentSeed = Color(0xFF6EC1E4), motif = TutMotif.SUBTITLE,
        title = lt("Captions that just work", "ترجمة شغالة على طول"),
        sub = lt("Arabic + English, diagnostics, Repair",
            "عربي + إنجليزي، التشخيص، الإصلاح"),
        minutes = 2, dest = "media",
        steps = listOf(
            TutStep(
                lt("Open Captions", "افتح الترجمة"),
                lt("Play a film, tap the screen, then the CC button. SeB focuses on Arabic and English subtitles — English is the default, switching is live, downloaded ones show a checkmark.",
                    "شغّل فيلم، دوس على الشاشة، وبعدين زرار CC. SeB مركز على الترجمة العربي والإنجليزي، الإنجليزي هو الافتراضي والتبديل فوري، واللي اتنزّل عليه علامة صح."),
                lt("Play any film and open the Captions sheet.",
                    "شغّل أي فيلم وافتح شاشة الترجمة.")),
            TutStep(
                lt("Diagnostics: see the truth", "التشخيص: شوف الحقيقة"),
                lt("The diagnostics line shows the selected file, how many lines (cues) it has, first/last line times, and where you are now. Zero cues or times far from the film = wrong file.",
                    "سطر التشخيص بيوريك الملف المختار، عدد سطوره، وقت أول وآخر سطر، ومكانك دلوقتي. صفر سطور أو أوقات بعيدة عن الفيلم يعني ملف غلط."),
                lt("Read the diagnostics line for your current subtitle.",
                    "اقرأ سطر التشخيص للترجمة الحالية.")),
            TutStep(
                lt("Repair in one tap", "إصلاح بدوسة واحدة"),
                lt("Repair clears the bad slot and re-downloads the best-matching release for this exact film, then applies it.",
                    "الإصلاح بيمسح الملف البايظ وبينزّل أنسب نسخة للفيلم ده بالظبط وبيفعّلها."),
                lt("Tap Repair and watch the lines come back.",
                    "دوس إصلاح وشوف السطور وهي راجعة.")),
            TutStep(
                lt("Other subtitles picker", "اختيار ترجمات تانية"),
                lt("\"Other English subtitles\" (or Arabic) lists alternative results with their release names — pick the one matching your file's release if lines are early or late.",
                    "«ترجمات إنجليزية تانية» (أو عربية) بتعرض بدائل بأسماء نسخها، اختار اللي شبه نسخة ملفك لو السطور بدري أو متأخرة."),
                lt("Open the Other subtitles list and compare releases.",
                    "افتح قائمة الترجمات التانية وقارن النسخ.")),
            TutStep(
                lt("Drag the position", "اسحب مكان الترجمة"),
                lt("Drag the subtitle line itself up or down on the picture, or use the Position slider. It stays where you left it.",
                    "اسحب سطر الترجمة نفسه لفوق أو لتحت على الصورة، أو استخدم منزلق المكان. هيفضل في مكانه."),
                lt("Drag the subtitle line to a comfy height.",
                    "اسحب سطر الترجمة لارتفاع مريح.")),
            TutStep(
                lt("Layouts & Smart", "الأشكال والوضع الذكي"),
                lt("Classic, boxed and other layouts change the look; Smart keeps lines clear of faces and dark scenes. Size, color and timing live in the same sheet.",
                    "الأشكال (كلاسيك، بوكس وغيرها) بتغيّر الشكل، والوضع الذكي بيبعد السطور عن الوشوش والمشاهد الضلمة. الحجم واللون والتوقيت في نفس الشاشة."),
                lt("Try a layout, then turn Smart on.",
                    "جرّب شكل، وبعدين شغّل الوضع الذكي.")),
        )),
    TutTopic(
        id = "player", icon = Icons.Outlined.PlayCircle,
        accentSeed = Color(0xFFF0B24A), motif = TutMotif.SEEK,
        title = lt("Player powers", "قوى المشغّل"),
        sub = lt("Frame-step, A-B repeat, zoom, lock",
            "خطوة إطار، تكرار A-B، زوم، قفل"),
        minutes = 2, dest = "media",
        steps = listOf(
            TutStep(
                lt("Seek arrows", "أسهم التقديم والترجيع"),
                lt("The ‹‹ ›› arrows jump back/forward; double-tap left or right side does the same. Drag the seekbar for big jumps.",
                    "أسهم ‹‹ ›› بترجع وتقدم، والدوس مرتين على الشمال أو اليمين بيعمل نفس الحاجة. اسحب شريط التقدم للقفزات الكبيرة."),
                lt("Double-tap right, then left, on a playing film.",
                    "دوس مرتين يمين وبعدين شمال على فيلم شغال.")),
            TutStep(
                lt("Frame-step", "خطوة إطار بإطار"),
                lt("Pause, then use frame-step in the player menu to move one frame at a time — perfect for catching a detail.",
                    "وقّف، وبعدين استخدم خطوة الإطار من قائمة المشغّل للتحرك إطار إطار، مثالي لالتقاط تفصيلة."),
                lt("Pause on a face and step 3 frames forward.",
                    "وقّف على وش وامشِ 3 إطارات لقدام.")),
            TutStep(
                lt("A-B repeat", "تكرار A-B"),
                lt("Mark point A, mark point B, and SeB loops just that scene until you clear it. Great for rewatching a line or a move.",
                    "علّم نقطة A ونقطة B، وSeB هيكرر المشهد ده بس لحد ما تمسحه. حلو لإعادة جملة أو حركة."),
                lt("Loop a 10-second scene with A-B, then clear it.",
                    "كرر مشهد 10 ثواني بـA-B وبعدين امسحه.")),
            TutStep(
                lt("Screenshot", "لقطة شاشة"),
                lt("The screenshot button in the player menu saves the exact frame as a picture, subtitles included if shown.",
                    "زرار لقطة الشاشة في قائمة المشغّل بيحفظ الإطار بالظبط كصورة، بالترجمة لو ظاهرة."),
                lt("Take a screenshot of a frame you like.",
                    "خد لقطة شاشة لإطار عاجبك.")),
            TutStep(
                lt("Pinch zoom", "زوم بالقرص"),
                lt("Pinch with two fingers to zoom into the picture, drag to look around, pinch back (or double-tap) to fit again.",
                    "اقرص بصوبعين للزوم في الصورة، واسحب عشان تلف، واقرص العكس (أو دوس مرتين) عشان ترجع للمقاس."),
                lt("Zoom into a corner, then reset to fit.",
                    "زوّم على ركن، وبعدين ارجع للمقاس الطبيعي.")),
            TutStep(
                lt("The notification card", "كارت الإشعارات"),
                lt("While something plays, pull down the notification shade: poster, title and prev / -10s / play-pause / +10s / next live there and on the lock screen. If no card appears, open Downloads — SeB explains if notifications are blocked and links to the exact system page.",
                    "وأي حاجة شغالة، اسحب شريط الإشعارات: البوستر والاسم والسابق والترجيع 10 ثواني والتشغيل والإيقاف والتقديم 10 ثواني والتالي هناك وعلى شاشة القفل. لو مفيش كارت، افتح التنزيلات وSeB هيشرح لو الإشعارات مقفولة."),
                lt("Play a film, pull down the shade, pause from the card.",
                    "شغّل فيلم، اسحب الإشعارات، ووقّف من الكارت.")),
            TutStep(
                lt("Lock controls", "قفل التحكم"),
                lt("Lock hides every button so pocket touches do nothing. Tap the screen to reveal the lock, tap it to unlock.",
                    "القفل بيخفي كل الزراير عشان لمسات الجيب متعملش حاجة. دوس على الشاشة عشان القفل يظهر، ودوس عليه للفتح."),
                lt("Lock the controls, tap around, then unlock.",
                    "اقفل التحكم، دوس حوالين، وبعدين افتح.")),
        )),
    TutTopic(
        id = "arcade", icon = Icons.Outlined.SportsEsports,
        accentSeed = Color(0xFF4FD1A5), motif = TutMotif.OWL,
        title = lt("SeB Arcade: 12 games", "أركيد SeB: 12 لعبة"),
        sub = lt("Owl Runner & Glide, leaderboard, streak",
            "بومة Runner وGlide، الترتيب، السلسلة"),
        minutes = 2, dest = "arcade",
        steps = listOf(
            TutStep(
                lt("Twelve offline games", "12 لعبة أوفلاين"),
                lt("Runner, Memory, Reel Merge, Snake, Reel Catch, Poster Puzzle, Cine Quiz, Moon Stack, Owl Glide, Bookworm, Owl Breakout and Lantern Sort — all offline, scores on this phone.",
                    "Runner وMemory وReel Merge وSnake وReel Catch وPoster Puzzle وCine Quiz وMoon Stack وOwl Glide وBookworm وOwl Breakout وLantern Sort، كلها أوفلاين والنقط على موبايلك."),
                lt("Open Arcade and count the 12 game cards.",
                    "افتح الأركيد وعدّ كروت الـ12 لعبة.")),
            TutStep(
                lt("Owl Runner", "بومة Runner"),
                lt("Tap or swipe up and the owl jumps the reels and books. Wings, blink and landing squash included.",
                    "دوس أو مرّر لفوق والبومة هتنط فوق البكرات والكتب، بجناحات وغمضة ونطّة هبوط."),
                lt("Play Runner and clear 3 obstacles.",
                    "العب Runner وعدّي 3 عوائق.")),
            TutStep(
                lt("Owl Glide", "Owl Glide"),
                lt("Tap to flap the owl through the film-reel gates. Steady rhythm beats fast tapping.",
                    "دوس عشان البومة ترفرف بين بوابات بكرات الفيلم. الإيقاع الثابت يكسب الدوس السريع."),
                lt("Glide through 3 gates in a row.",
                    "عدّي 3 بوابات ورا بعض.")),
            TutStep(
                lt("Full-screen, back top-left", "شاشة كاملة ورجوع فوق شمال"),
                lt("Every game is full-screen with the back button top-left. Swipes steer the game — nothing steals them.",
                    "كل لعبة شاشة كاملة وزرار الرجوع فوق شمال. التمرير بيوجّه اللعبة، والقائمة عمرها ما بتسرقه."),
                lt("In Snake, swipe from the left edge to steer.",
                    "في Snake، مرّر من الطرف الشمال للتوجيه.")),
            TutStep(
                lt("Stats & streak", "الإحصائيات والسلسلة"),
                lt("The hub ranks your best scores and tracks your daily streak — play a little every day to keep the flame.",
                    "الهوم بيرتب أحسن نقطك وبيتابع سلسلتك اليومية، العب شوية كل يوم عشان الشعلة تفضل."),
                lt("Check your leaderboard and streak in the hub.",
                    "بص على ترتيبك وسلسلتك في الهوم.")),
        )),
    TutTopic(
        id = "updates", icon = Icons.Outlined.SystemUpdate,
        accentSeed = Color(0xFF7BD88F), motif = TutMotif.UPDATE,
        title = lt("Check for updates", "التحقق من التحديثات"),
        sub = lt("Manual check, plain answers",
            "تحقق يدوي وإجابات واضحة"),
        minutes = 1, dest = "settings",
        steps = listOf(
            TutStep(
                lt("Where the button lives", "الزرار فين"),
                lt("Settings → About & contact → \"Check for updates\". It also rechecks by itself when you return to SeB.",
                    "الإعدادات ← حول والتواصل ← «التحقق من التحديثات». وبيععيد التحقق لوحده لما ترجع لـSeB."),
                lt("Open Settings → About & contact and find the button.",
                    "افتح الإعدادات ← حول والتواصل ودوّر على الزرار.")),
            TutStep(
                lt("Tap it — plain answer", "دوسه وهتلاقي إجابة واضحة"),
                lt("You get a clear result: up to date, a new version with its size, or a plain-language reason it could not check. Never silence.",
                    "هتلاقي نتيجة واضحة: محدّث، أو نسخة جديدة بحجمها، أو سبب بلغة بسيطة ليه معرفش يتحقق. عمره ما بيسكت."),
                lt("Tap Check for updates and read the result.",
                    "دوس التحقق من التحديثات واقرأ النتيجة.")),
            TutStep(
                lt("Update popup", "نافذة التحديث"),
                lt("When a new version is ready, a popup offers it — even if it was published while SeB was open. Snooze is respected.",
                    "لما نسخة جديدة تجهز، نافذة بتعرضها حتى لو اتنشرت وSeB مفتوح. والتأجيل بيتحترم."),
                lt("Next popup, read the version before tapping.",
                    "النافذة الجاية، اقرأ النسخة قبل ما تدوس.")),
            TutStep(
                lt("Install over, never uninstall", "ثبّت فوق، ومتحذفش أبدًا"),
                lt("Updates install over the old version and keep everything: library, profiles, private corner. Uninstalling would erase them.",
                    "التحديثات بتتثبت فوق القديمة وبتحافظ على كل حاجة: المكتبة والحسابات وركنك الخاص. الحذف هيمسحهم."),
                lt("Remember: update = install over, always.",
                    "افتكر: التحديث تثبيت فوق، دايمًا.")),
        )),
    TutTopic(
        id = "backup", icon = Icons.Outlined.QrCode,
        accentSeed = Color(0xFFE8C87A), motif = TutMotif.QR,
        title = lt("Backup by QR", "نسخ احتياطي بالـQR"),
        sub = lt("Its own page, scan and it imports itself",
            "صفحته لوحده، امسح وهو بيستورد لوحده"),
        minutes = 1, dest = "backup",
        steps = listOf(
            TutStep(
                lt("Backup has its own page", "النسخ الاحتياطي له صفحته"),
                lt("Your picture → Settings → Storage & backup. Profile, settings, favorites, lists and history — QR/file backup uploads nothing anywhere; cloud backup to your own Drive is a separate, optional setup (see the Cloud tutorial).",
                    "صورتك ← الإعدادات ← التخزين والنسخ الاحتياطي. الحساب والإعدادات والمفضلة والقوائم والتاريخ، ونسخ QR/الملف مش بيرفع حاجة لأي مكان، والنسخ السحابي لدرايفك إعداد منفصل واختياري (شوف شرح السحابة)."),
                lt("Open Settings → Storage & backup.",
                    "افتح الإعدادات ← التخزين والنسخ الاحتياطي.")),
            TutStep(
                lt("QR is right there", "الـQR قدامك على طول"),
                lt("The QR code shows immediately — no extra taps. Big backups split into pages; swipe through them in order.",
                    "كود الـQR بيظهر على طول من غير دوسات زيادة. النسخ الكبيرة بتتقسم صفحات، مرّر بينها بالترتيب."),
                lt("Look at the QR and its page counter.",
                    "بص على الـQR وعداد صفحاته.")),
            TutStep(
                lt("Scan with the other phone", "امسح بالموبايل التاني"),
                lt("Point the other phone's camera at the QR: SeB opens there and imports by itself, code filled in for you.",
                    "وجّه كاميرا الموبايل التاني على الـQR: SeB هيفتح هناك ويستورد لوحده، والكود مليان جاهز."),
                lt("Try scanning it with any camera app.",
                    "جرّب تمسحه بأي برنامج كاميرا.")),
            TutStep(
                lt("Multi-page: scan them all", "صفحات كتير: امسحهم كلهم"),
                lt("If it says page 1 of 3, keep scanning the rest — SeB collects them and imports when complete.",
                    "لو قال صفحة 1 من 3، كمّل مسح الباقي، وSeB بيجمعهم ويستورد لما يكملوا."),
                lt("Swipe to the last QR page and back.",
                    "مرّر لآخر صفحة QR وارجع.")),
            TutStep(
                lt("File fallback", "بديل الملف"),
                lt("Prefer a file? Export/import a backup file (or encrypted) from the same page — same data, your choice.",
                    "تفضل ملف؟ صدّر/استورد ملف نسخ احتياطي (أو مشفّر) من نفس الصفحة، نفس البيانات واختيارك."),
                lt("Find the export/import file buttons.",
                    "دوّر على زراير تصدير/استيراد الملف.")),
        )),
    TutTopic(
        id = "browser", icon = Icons.Outlined.Language,
        accentSeed = Color(0xFF6EA8E4), motif = TutMotif.PROGRESS,
        title = lt("Browser & link downloads",
            "المتصفح وتنزيل اللينكات"),
        sub = lt("YouTube, TikTok, Instagram — sizes in MB",
            "يوتيوب وتيك توك وإنستجرام، الأحجام بالميجا"),
        minutes = 2, dest = "browser",
        steps = listOf(
            TutStep(
                lt("Open a link inside SeB", "افتح لينك جوه SeB"),
                lt("Open any film's sheet → Sources → Link and paste a URL, or share a link to SeB. The logo is not a button. Pages open inside SeB, with ad/tracker blocking on.",
                    "افتح شيت أي فيلم ← المصادر ← لينك والصق الرابط، أو شارك لينك لـSeB. اللوجو مش زرار، والصفحات بتفتح جوه SeB وحجب الإعلانات شغال."),
                lt("Paste a video link into a film's Sources and load it.",
                    "افتح المتصفح وحمّل أي صفحة فيديو.")),
            TutStep(
                lt("The gold download button", "زرار التنزيل الذهبي"),
                lt("On a video or photo post, the gold button at the bottom-right reads the link: real title, thumbnail and quality cards — Video, Audio, Images or Subtitles, only what the post really has.",
                    "على فيديو أو منشور صور، الزرار الذهبي تحت يمين بيقرأ اللينك: الاسم والصورة وكروت الجودة الحقيقية، فيديو أو صوت أو صور أو ترجمة، اللي موجود فعلًا بس."),
                lt("Tap it on a TikTok or Instagram post.",
                    "دوسه على منشور تيك توك أو إنستجرام.")),
            TutStep(
                lt("Sizes you can trust", "أحجام تثق فيها"),
                lt("Every quality shows its size in MB. Photo posts show each slide and the selected total. If SeB cannot price something it says \"size unknown\" — it never invents a size.",
                    "كل جودة بحجمها بالميجا. منشورات الصور بكل صورة والمجموع المختار. ولو SeB معرفش يحسب حاجة بيقول الحجم غير معروف، عمره ما بيخترع حجم."),
                lt("Compare two qualities and their MB sizes.",
                    "قارن جودتين وأحجامهم بالميجا.")),
            TutStep(
                lt("Share to SeB", "شارك لـSeB"),
                lt("From any app: Share \u2192 SeB Player to choose options, or Share \u2192 SeB Quick download to start instantly in the background. Only download content you own or may legally download.",
                    "من أي برنامج: مشاركة ثم SeB Player لاختيار الخيارات، أو SeB Quick download للبدء فورًا في الخلفية. نزّل بس اللي تملكه أو مسموح قانونيًا."),
                lt("Share a link to SeB from another app.",
                    "شارك لينك لـSeB من برنامج تاني.")),
        )),
    TutTopic(
        id = "services", icon = Icons.Outlined.Cast,
        accentSeed = Color(0xFF6EA8E4), motif = TutMotif.CINEMATIC,
        title = lt("Services, network & cast",
            "الخدمات والشبكة والكاست"),
        sub = lt("Letterboxd, Serializd, DLNA, SMB, Chromecast",
            "Letterboxd وSerializd وDLNA وSMB وكروم كاست"),
        minutes = 2, dest = "services",
        steps = listOf(
            TutStep(
                lt("Letterboxd in SeB", "Letterboxd جوه SeB"),
                lt("Settings \u2192 Services \u2192 Letterboxd: import your export CSV (watchlist, watched, ratings, diary). Matched films light up in your library. Nothing is uploaded.",
                    "الإعدادات ثم الخدمات ثم Letterboxd: استورد ملف التصدير بتاعك. الأفلام المتطابقة بتنور في مكتبتك، ومفيش حاجة بتترفع."),
                lt("Open Services and find the Letterboxd card.",
                    "افتح الخدمات ودوّر على كارت Letterboxd.")),
            TutStep(
                lt("Serializd lists", "قوائم Serializd"),
                lt("Paste your shows one per line, rating optional, and add your username to jump to your profile. Stored on this phone only.",
                    "الصق مسلسلاتك واحد في كل سطر، والتقييم اختياري، وحط اسمك عشان توصل لبروفايلك. كل ده على موبايلك بس."),
                lt("Paste two shows and import them.",
                    "الصق مسلسلين واستوردهم.")),
            TutStep(
                lt("DLNA & SMB on your Wi-Fi", "DLNA وSMB على الواي فاي"),
                lt("Find DLNA servers or browse an SMB share (NAS/PC) on the same Wi-Fi and stream in SeB. Offline, a previously fetched SMB file still plays from the phone copy.",
                    "دوّر على سيرفرات DLNA أو تصفح مشاركة SMB على نفس الواي فاي وشغّل في SeB. وأوفلاين، الملف اللي اتجاب قبل كده بيشتغل من نسخة الموبايل."),
                lt("Tap Find DLNA servers on your home Wi-Fi.",
                    "دوس البحث عن سيرفرات DLNA على واي فاي البيت.")),
            TutStep(
                lt("Chromecast", "كروم كاست"),
                lt("Tap Chromecast, then Pick a TV. Casting starts from the player's cast button while a film plays.",
                    "دوس كروم كاست وبعدين اختار تلفزيون. الكاست بيبدأ من زرار الكاست في المشغّل والفيلم شغال."),
                lt("Find the Chromecast button in Services.",
                    "دوّر على زرار كروم كاست في الخدمات.")),
        ))
)


/**
 * Per-topic animated motif art, drawn in code (no assets, no
 * jank): each tutorial looks like its place. [phase] 0..1 loops;
 * callers pass a static phase on weak devices / animations off,
 * so the art still reads perfectly frozen.
 */
@Composable
private fun TutMotifArt(topic: TutTopic, modifier: Modifier = Modifier) {
    val animate = Settings.animationsOn
    // Gated: animations off = frozen motif, no infinite
    // transition running behind it.
    val phaseState = if (animate)
        rememberInfiniteTransition(label = "tutMotif")
            .animateFloat(0f, 1f,
                infiniteRepeatable(tween(
                    if (Perf.tier <= 0) 4000 else 2600,
                    easing = FastOutSlowInEasing),
                    RepeatMode.Reverse), label = "phase")
    else remember {
        androidx.compose.runtime.mutableFloatStateOf(0.35f) }
    val phase by phaseState
    val p = if (animate) phase else 0.35f
    val a = topic.accent
    Canvas(modifier) {
        val w = size.width; val h = size.height
        // v2.6.9 (Shehab: nicer symbol shapes, equal cards): every
        // motif is optically normalised to one bounding box
        // (~120 wide x ~66 tall units) and centre, whatever its
        // native proportions — wide pill/chevrons shrink a touch,
        // narrow page/lock/QR grow, asymmetric art (seek line,
        // hooded owl, download arrow) is re-centred. Stroke
        // weights below sit in one family: 2.6 outlines, ~4-5
        // filled-line work, round caps throughout.
        val (motifScale, motifDy) = when (topic.motif) {
            TutMotif.CINEMATIC -> 1.06f to 0f
            TutMotif.NETFLIX -> 1.10f to 0f
            TutMotif.SUBTITLE -> 0.98f to 0f
            TutMotif.SEEK -> 1.08f to -5f
            TutMotif.PAPER -> 1.30f to 0f
            TutMotif.EQUALIZER -> 1.10f to 0f
            TutMotif.OWL -> 0.98f to 0f
            TutMotif.LOCK -> 0.94f to 0f
            TutMotif.PROGRESS -> 1.08f to 4f
            TutMotif.UPDATE -> 1.02f to 0f
            TutMotif.QR -> 0.98f to 0f
            TutMotif.GRID -> 1.02f to 0f
            TutMotif.CLOUD -> 1.04f to 0f
            TutMotif.SEARCH -> 1.02f to 0f
        }
        val cx = w / 2f
        val u = minOf(w / 148f, h / 80f) * motifScale
        val cy = h / 2f + motifDy * u
        fun wave(offset: Float) = sin((p + offset) * 2f * PI).toFloat()
        when (topic.motif) {
            TutMotif.CINEMATIC -> {
                // Three film cards flying in, centre card + play.
                listOf(-1f, 1f, 0f).forEachIndexed { i, side ->
                    val cw = 34f * u; val ch = 46f * u
                    val x = cx + side * (30f + wave(i * 0.15f) * 3f) * u - cw / 2f
                    val y = cy - ch / 2f + (if (side == 0f) wave(0f) * 3f else 6f) * u
                    rotate(side * 10f, Offset(x + cw / 2f, y + ch / 2f)) {
                        drawRoundRect(a.copy(alpha = if (side == 0f) 0.95f else 0.45f),
                            Offset(x, y), Size(cw, ch),
                            CornerRadius(6f * u), style = Stroke(2.6f * u))
                        drawRoundRect(a.copy(alpha = 0.16f), Offset(x, y),
                            Size(cw, ch), CornerRadius(6f * u))
                    }
                }
                val tri = Path().apply {
                    moveTo(cx - 6f * u, cy - 9f * u + wave(0f) * 3f * u)
                    lineTo(cx - 6f * u, cy + 9f * u + wave(0f) * 3f * u)
                    lineTo(cx + 9f * u, cy + wave(0f) * 3f * u); close()
                }
                drawPath(tri, a)
            }
            TutMotif.NETFLIX -> {
                // Who's-watching avatar cards, centre raised.
                listOf(-1f, 0f, 1f).forEachIndexed { i, side ->
                    val s = (if (side == 0f) 40f else 32f) * u
                    val x = cx + side * 38f * u - s / 2f
                    val y = cy - s / 2f - (if (side == 0f) 4f + wave(0f) * 3f else 0f) * u
                    drawRoundRect(a.copy(alpha = if (side == 0f) 0.28f else 0.14f),
                        Offset(x, y), Size(s, s), CornerRadius(9f * u))
                    drawRoundRect(a.copy(alpha = if (side == 0f) 1f else 0.55f),
                        Offset(x, y), Size(s, s), CornerRadius(9f * u),
                        style = Stroke(2.6f * u))
                    drawCircle(a.copy(alpha = 0.9f), 6f * u,
                        Offset(x + s / 2f, y + s * 0.40f))
                    drawArc(a.copy(alpha = 0.9f), 200f, 140f, false,
                        Offset(x + s * 0.28f, y + s * 0.52f),
                        Size(s * 0.44f, s * 0.36f), style = Stroke(2.6f * u,
                            cap = StrokeCap.Round))
                    if (i == 2) { // tiny lock badge on third card
                        drawCircle(Color.Black.copy(alpha = 0.55f), 7f * u,
                            Offset(x + s - 4f * u, y + s - 4f * u))
                        drawRoundRect(a, Offset(x + s - 8f * u, y + s - 7f * u),
                            Size(8f * u, 7f * u), CornerRadius(2f * u))
                    }
                }
            }
            TutMotif.SUBTITLE -> {
                // Subtitle pill with two text lines + timing ticks.
                val pw = 96f * u; val ph = 34f * u
                val x = cx - pw / 2f; val y = cy - ph / 2f + wave(0f) * 2.5f * u
                drawRoundRect(Color.Black.copy(alpha = 0.55f), Offset(x, y),
                    Size(pw, ph), CornerRadius(ph / 2f))
                drawRoundRect(a, Offset(x, y), Size(pw, ph),
                    CornerRadius(ph / 2f), style = Stroke(2.6f * u))
                val reveal = 0.45f + 0.45f * p
                drawLine(a, Offset(x + 16f * u, y + 12f * u),
                    Offset(x + 16f * u + 52f * u * reveal, y + 12f * u),
                    4.5f * u, StrokeCap.Round)
                drawLine(Color.White.copy(alpha = 0.85f),
                    Offset(x + 26f * u, y + 23f * u),
                    Offset(x + 26f * u + 38f * u * reveal, y + 23f * u),
                    4.5f * u, StrokeCap.Round)
                listOf(-1f, 1f).forEach { side ->
                    drawCircle(a.copy(alpha = 0.8f), 3f * u,
                        Offset(cx + side * 58f * u, cy + wave(0.2f) * 2f * u))
                }
            }
            TutMotif.SEEK -> {
                // Seek chevrons over a progress line with playhead.
                listOf(-1f, 1f).forEach { side ->
                    for (i in 0..1) {
                        val bx = cx + side * (16f + i * 15f + wave(i * 0.12f) * 2.5f) * u
                        val chev = Path().apply {
                            moveTo(bx - side * 7f * u, cy - 14f * u)
                            lineTo(bx + side * 7f * u, cy)
                            lineTo(bx - side * 7f * u, cy + 14f * u)
                        }
                        drawPath(chev, a.copy(alpha = if (i == 0) 1f else 0.5f),
                            style = Stroke(4.2f * u, cap = StrokeCap.Round,
                                join = StrokeJoin.Round))
                    }
                }
                val ly = cy + 26f * u; val lx = cx - 52f * u
                drawLine(Color.White.copy(alpha = 0.25f), Offset(lx, ly),
                    Offset(lx + 104f * u, ly), 4f * u, StrokeCap.Round)
                drawLine(a, Offset(lx, ly),
                    Offset(lx + 104f * u * (0.25f + 0.55f * p), ly),
                    4f * u, StrokeCap.Round)
                drawCircle(a, 6f * u,
                    Offset(lx + 104f * u * (0.25f + 0.55f * p), ly))
            }
            TutMotif.PAPER -> {
                // Open page with a folding corner breathing.
                val pw = 62f * u; val ph = 50f * u
                val x = cx - pw / 2f; val y = cy - ph / 2f
                val fold = (14f + wave(0f) * 5f) * u
                val page = Path().apply {
                    moveTo(x, y); lineTo(x + pw - fold, y)
                    lineTo(x + pw, y + fold); lineTo(x + pw, y + ph)
                    lineTo(x, y + ph); close()
                }
                drawPath(page, Color(0xFFF3E7CF).copy(alpha = 0.92f))
                val flap = Path().apply {
                    moveTo(x + pw - fold, y); lineTo(x + pw - fold, y + fold)
                    lineTo(x + pw, y + fold); close()
                }
                drawPath(flap, a.copy(alpha = 0.85f))
                for (i in 0..3) {
                    val ly = y + (13f + i * 9f) * u
                    drawLine(Color(0xFF6B5636).copy(alpha = 0.65f),
                        Offset(x + 9f * u, ly),
                        Offset(x + pw - (if (i == 0) fold + 8f * u else 10f * u), ly),
                        3f * u, StrokeCap.Round)
                }
                drawLine(a, Offset(cx, y + 4f * u), Offset(cx, y + ph - 4f * u),
                    2f * u, StrokeCap.Round)
            }
            TutMotif.EQUALIZER -> {
                // Dancing equalizer bars.
                val bars = 7; val bw = 9f * u; val gap = 7f * u
                val total = bars * bw + (bars - 1) * gap
                for (i in 0 until bars) {
                    val bh = (16f + 30f * (0.5f + 0.5f * wave(i * 0.14f))) * u
                    val x = cx - total / 2f + i * (bw + gap)
                    drawRoundRect(a.copy(alpha = 0.55f + 0.45f * (bh / (46f * u))),
                        Offset(x, cy - bh / 2f), Size(bw, bh),
                        CornerRadius(bw / 2f))
                }
            }
            TutMotif.OWL -> {
                // The same hooded barn owl as Arcade (v2.6.9
                // redesign): white heart face, deep dark eyes,
                // dark hood/cloak, gold play clasp — simplified
                // to motif linework, gentle bob + cloak sway +
                // smooth blink. Same normalised box as before.
                val bob = wave(0f) * 2f * u
                val oy = cy + bob
                val sway = wave(0.15f) * 2.2f * u
                val hoodHi = Color(0xFF6E5C48)
                val hoodMid = Color(0xFF42362A)
                val hoodDeep = Color(0xFF1E1712)
                val cloakHi = Color(0xFF4D3D2D)
                val cloakDeep = Color(0xFF130F0C)
                val gold = Color(0xFFF0C25E)
                // soft accent halo + ground shadow (topic tie-in)
                drawCircle(a.copy(alpha = 0.13f), 34f * u, Offset(cx, cy))
                drawCircle(a.copy(alpha = 0.32f), 34f * u, Offset(cx, cy),
                    style = Stroke(1.8f * u))
                drawOval(Color.Black.copy(alpha = 0.30f),
                    Offset(cx - 17f * u, cy + 31f * u),
                    Size(34f * u, 5f * u))
                // cloak trail fluttering behind her
                drawPath(Path().apply {
                    moveTo(cx - 13f * u, oy - 2f * u)
                    quadraticBezierTo(cx - 33f * u, oy + (6f * u + sway),
                        cx - 29f * u, oy + (22f * u + sway))
                    quadraticBezierTo(cx - 19f * u, oy + 27f * u,
                        cx - 12f * u, oy + 24f * u)
                    quadraticBezierTo(cx - 15f * u, oy + 10f * u,
                        cx - 13f * u, oy - 2f * u)
                    close()
                }, cloakDeep)
                // slim legs + talons peeking under the hem
                listOf(-1f, 1f).forEach { side ->
                    val foot = Offset(cx + side * 9f * u, oy + 31f * u)
                    drawLine(Color(0xFFB98A5E),
                        Offset(cx + side * 6f * u, oy + 22f * u), foot,
                        3.4f * u, StrokeCap.Round)
                    for (toe in -1..1) drawLine(Color(0xFFC79A6B), foot,
                        foot + Offset((3f + toe * 2.4f) * u,
                            (2f + kotlin.math.abs(toe) * 1.2f) * u),
                        2.2f * u, StrokeCap.Round)
                }
                // cloak torso, pointed fluttering hem
                val torso = Path().apply {
                    moveTo(cx - 17f * u, oy - 6f * u)
                    quadraticBezierTo(cx - 22f * u, oy + 10f * u,
                        cx - 24f * u, oy + 23f * u + sway * 0.5f)
                    lineTo(cx - 12f * u, oy + 27f * u)
                    lineTo(cx, oy + 23.5f * u + sway * 0.4f)
                    lineTo(cx + 12f * u, oy + 27f * u)
                    lineTo(cx + 24f * u, oy + 23f * u - sway * 0.5f)
                    quadraticBezierTo(cx + 22f * u, oy + 10f * u,
                        cx + 17f * u, oy - 6f * u)
                    quadraticBezierTo(cx, oy - 11f * u,
                        cx - 17f * u, oy - 6f * u)
                    close()
                }
                drawPath(torso, Brush.verticalGradient(
                    listOf(cloakHi, cloakDeep),
                    startY = oy - 8f * u, endY = oy + 27f * u))
                drawPath(torso, a.copy(alpha = 0.45f),
                    style = Stroke(2.2f * u))
                // crossed wrap + gold play clasp, as in Arcade
                drawLine(cloakHi, Offset(cx - 13f * u, oy - 4f * u),
                    Offset(cx + 12f * u, oy + 11f * u), 3.4f * u,
                    StrokeCap.Round)
                drawLine(cloakDeep, Offset(cx - 16f * u, oy + 12f * u),
                    Offset(cx + 16f * u, oy + 12f * u), 4.4f * u,
                    StrokeCap.Round)
                val clasp = Offset(cx + 1f * u, oy + 13.5f * u)
                drawCircle(gold, 5.2f * u, clasp)
                drawCircle(cloakDeep, 3.7f * u, clasp)
                drawPath(Path().apply {
                    moveTo(clasp.x - 1.4f * u, clasp.y - 2.3f * u)
                    lineTo(clasp.x - 1.4f * u, clasp.y + 2.3f * u)
                    lineTo(clasp.x + 2.7f * u, clasp.y); close()
                }, gold)
                // folded wing-sleeves sweeping at her sides
                listOf(-1f, 1f).forEach { side ->
                    val tipY = oy + 17f * u + side * sway * 0.7f
                    drawPath(Path().apply {
                        moveTo(cx + side * 15f * u, oy - 5f * u)
                        quadraticBezierTo(cx + side * 29f * u,
                            oy + 2f * u, cx + side * 31f * u, tipY)
                        quadraticBezierTo(cx + side * 21f * u,
                            oy + 13f * u, cx + side * 18f * u,
                            oy + 19f * u)
                        quadraticBezierTo(cx + side * 13f * u,
                            oy + 6f * u, cx + side * 15f * u,
                            oy - 5f * u)
                        close()
                    }, hoodMid)
                    drawPath(Path().apply {
                        moveTo(cx + side * 16f * u, oy - 1f * u)
                        quadraticBezierTo(cx + side * 24f * u,
                            oy + 6f * u, cx + side * 25f * u,
                            oy + 14f * u)
                    }, Color.Black.copy(alpha = 0.35f),
                        style = Stroke(2f * u, cap = StrokeCap.Round))
                }
                // tall hood framing the face
                val hood = Path().apply {
                    moveTo(cx - 3f * u, oy - 33f * u)
                    cubicTo(cx + 10f * u, oy - 32f * u,
                        cx + 20f * u, oy - 27f * u,
                        cx + 22f * u, oy - 17f * u)
                    cubicTo(cx + 23f * u, oy - 7f * u,
                        cx + 19f * u, oy + 1f * u,
                        cx + 15f * u, oy + 3f * u)
                    quadraticBezierTo(cx, oy - 1f * u,
                        cx - 15f * u, oy + 3f * u)
                    cubicTo(cx - 20f * u, oy - 2f * u,
                        cx - 22f * u, oy - 11f * u,
                        cx - 20f * u, oy - 21f * u)
                    cubicTo(cx - 17f * u, oy - 29f * u,
                        cx - 11f * u, oy - 32f * u,
                        cx - 3f * u, oy - 33f * u)
                    close()
                }
                drawPath(hood, Brush.linearGradient(
                    listOf(hoodHi, hoodMid, hoodDeep),
                    start = Offset(cx - 18f * u, oy - 32f * u),
                    end = Offset(cx + 20f * u, oy + 3f * u)))
                drawOval(Color(0xFF0D0A08),
                    Offset(cx - 16f * u, oy - 28.5f * u),
                    Size(32f * u, 29f * u))
                // rim light on the hood's lit edge
                drawPath(Path().apply {
                    moveTo(cx - 16f * u, oy - 26f * u)
                    quadraticBezierTo(cx - 8f * u, oy - 32.5f * u,
                        cx + 4f * u, oy - 32f * u)
                }, Color(0xFFFFE3B0).copy(alpha = 0.60f),
                    style = Stroke(2.6f * u, cap = StrokeCap.Round))
                // white heart-shaped barn-owl face
                val face = Path().apply {
                    moveTo(cx, oy - 24.5f * u)
                    cubicTo(cx - 5f * u, oy - 28f * u,
                        cx - 13f * u, oy - 28f * u,
                        cx - 16f * u, oy - 22f * u)
                    cubicTo(cx - 18f * u, oy - 14f * u,
                        cx - 11f * u, oy - 6f * u, cx, oy - 1.5f * u)
                    cubicTo(cx + 11f * u, oy - 6f * u,
                        cx + 18f * u, oy - 14f * u,
                        cx + 16f * u, oy - 22f * u)
                    cubicTo(cx + 13f * u, oy - 28f * u,
                        cx + 5f * u, oy - 28f * u, cx, oy - 24.5f * u)
                    close()
                }
                drawPath(face, Brush.verticalGradient(
                    listOf(Color(0xFFFFFBF1), Color(0xFFF4EAD8),
                        Color(0xFFD8C3A4)),
                    startY = oy - 28f * u, endY = oy - 1.5f * u))
                drawPath(face, Color(0xFFB99B72).copy(alpha = 0.70f),
                    style = Stroke(1.8f * u))
                // deep dark almond eyes, smooth blink, no brows
                val blink = if (p > 0.88f)
                    sin((p - 0.88f) / 0.12f * PI).toFloat() else 0f
                listOf(-1f, 1f).forEach { side ->
                    val eye = Offset(cx + side * 6.8f * u, oy - 17f * u)
                    val open = 1f - blink * 0.90f
                    drawOval(Color(0xFF120D0A),
                        Offset(eye.x - 2.8f * u, eye.y - 2.0f * u * open),
                        Size(5.6f * u, 4.0f * u * open))
                    if (blink < 0.75f) drawCircle(
                        Color(0xFFFFE3B0), 0.9f * u,
                        eye + Offset(-1f * u, -1.1f * u))
                }
                // small pale beak
                drawPath(Path().apply {
                    moveTo(cx - 2.2f * u, oy - 11.5f * u)
                    quadraticBezierTo(cx, oy - 10f * u,
                        cx + 2.2f * u, oy - 11.5f * u)
                    quadraticBezierTo(cx + 1f * u, oy - 7f * u,
                        cx, oy - 5.5f * u)
                    quadraticBezierTo(cx - 1f * u, oy - 7f * u,
                        cx - 2.2f * u, oy - 11.5f * u)
                    close()
                }, Color(0xFFC49A80))
                // hood flaps + overhang over the face edges
                listOf(-1f, 1f).forEach { side ->
                    drawPath(Path().apply {
                        moveTo(cx + side * 20f * u, oy - 22f * u)
                        quadraticBezierTo(cx + side * 13.5f * u,
                            oy - 24f * u, cx + side * 14.5f * u,
                            oy - 14f * u)
                        quadraticBezierTo(cx + side * 15f * u,
                            oy - 5f * u, cx + side * 15f * u,
                            oy + 3f * u)
                        quadraticBezierTo(cx + side * 20f * u,
                            oy - 2f * u, cx + side * 21.5f * u,
                            oy - 11f * u)
                        quadraticBezierTo(cx + side * 22f * u,
                            oy - 18f * u, cx + side * 20f * u,
                            oy - 22f * u)
                        close()
                    }, hoodMid)
                }
                // thin hood shadow arc; heart lobes stay visible
                drawPath(Path().apply {
                    moveTo(cx - 13f * u, oy - 23f * u)
                    quadraticBezierTo(cx, oy - 28f * u,
                        cx + 13f * u, oy - 23f * u)
                }, hoodDeep.copy(alpha = 0.45f),
                    style = Stroke(2.6f * u, cap = StrokeCap.Round))
            }
            TutMotif.LOCK -> {
                // Discreet lock, calm breathing ring.
                val r = (34f + wave(0f) * 2.5f) * u
                drawCircle(a.copy(alpha = 0.16f), r, Offset(cx, cy))
                drawCircle(a.copy(alpha = 0.45f), r, Offset(cx, cy),
                    style = Stroke(1.8f * u))
                drawArc(a, 180f, 180f, false,
                    Offset(cx - 13f * u, cy - 26f * u), Size(26f * u, 26f * u),
                    style = Stroke(4.5f * u, cap = StrokeCap.Round))
                drawRoundRect(a.copy(alpha = 0.92f),
                    Offset(cx - 18f * u, cy - 12f * u), Size(36f * u, 30f * u),
                    CornerRadius(7f * u))
                drawCircle(Color(0xFF14100A), 4.5f * u, Offset(cx, cy + 1f * u))
                drawLine(Color(0xFF14100A), Offset(cx, cy + 3f * u),
                    Offset(cx, cy + 10f * u), 4f * u, StrokeCap.Round)
            }
            TutMotif.PROGRESS -> {
                // Download arrow into a filling progress bar.
                val drop = wave(0f) * 4f * u
                drawLine(a, Offset(cx, cy - 30f * u + drop),
                    Offset(cx, cy - 8f * u + drop), 5f * u, StrokeCap.Round)
                val head = Path().apply {
                    moveTo(cx - 11f * u, cy - 16f * u + drop)
                    lineTo(cx, cy - 4f * u + drop)
                    lineTo(cx + 11f * u, cy - 16f * u + drop)
                }
                drawPath(head, a, style = Stroke(5f * u, cap = StrokeCap.Round,
                    join = StrokeJoin.Round))
                val bw = 104f * u; val bh = 13f * u
                val x = cx - bw / 2f; val y = cy + 12f * u
                drawRoundRect(Color.White.copy(alpha = 0.18f), Offset(x, y),
                    Size(bw, bh), CornerRadius(bh / 2f))
                drawRoundRect(a, Offset(x, y),
                    Size(bw * (0.2f + 0.7f * p), bh), CornerRadius(bh / 2f))
                drawCircle(a, 4f * u,
                    Offset(x + bw * (0.2f + 0.7f * p), y + bh / 2f))
            }
            TutMotif.UPDATE -> {
                // Circular update arrow rotating with phase.
                rotate(p * 140f - 70f, Offset(cx, cy)) {
                    drawArc(a, -40f, 290f, false,
                        Offset(cx - 26f * u, cy - 26f * u),
                        Size(52f * u, 52f * u),
                        style = Stroke(5f * u, cap = StrokeCap.Round))
                    val head = Path().apply {
                        moveTo(cx + 26f * u, cy - 14f * u)
                        lineTo(cx + 33f * u, cy + 2f * u)
                        lineTo(cx + 17f * u, cy + 1f * u); close()
                    }
                    drawPath(head, a)
                }
                drawCircle(a.copy(alpha = 0.9f), 5f * u, Offset(cx, cy))
            }
            TutMotif.QR -> {
                // QR frame corners + finder squares.
                val s = 58f * u; val x = cx - s / 2f; val y = cy - s / 2f
                val arm = 16f * u; val inset = (4f + wave(0f) * 2f) * u
                listOf(0f to 0f, 1f to 0f, 0f to 1f, 1f to 1f)
                    .forEach { (fx, fy) ->
                        val px = x - inset + fx * (s + inset * 2f)
                        val py = y - inset + fy * (s + inset * 2f)
                        val dx = if (fx == 0f) 1f else -1f
                        val dy = if (fy == 0f) 1f else -1f
                        drawLine(a, Offset(px, py),
                            Offset(px + dx * arm, py), 4.2f * u, StrokeCap.Round)
                        drawLine(a, Offset(px, py),
                            Offset(px, py + dy * arm), 4.2f * u, StrokeCap.Round)
                    }
                listOf(0f to 0f, 1f to 0f, 0f to 1f).forEach { (fx, fy) ->
                    val fs = 17f * u
                    val px = x + 5f * u + fx * (s - fs - 10f * u)
                    val py = y + 5f * u + fy * (s - fs - 10f * u)
                    drawRoundRect(a, Offset(px, py), Size(fs, fs),
                        CornerRadius(4f * u), style = Stroke(3.4f * u))
                    drawRoundRect(a, Offset(px + 5f * u, py + 5f * u),
                        Size(7f * u, 7f * u), CornerRadius(2f * u))
                }
                // Data dots bottom-right quadrant.
                for (i in 0..2) for (j in 0..2) {
                    if ((i + j) % 2 == 0) drawRect(
                        a.copy(alpha = 0.75f),
                        Offset(x + (34f + i * 8f) * u, y + (34f + j * 8f) * u),
                        Size(5.5f * u, 5.5f * u))
                }
            }
            TutMotif.GRID -> {
                // Mode cards around a centre circle (Home/Files/Photos).
                listOf(-1f to -1f, 1f to -1f, -1f to 1f, 1f to 1f)
                    .forEachIndexed { i, (sx, sy) ->
                        val cw = 34f * u; val ch = 26f * u
                        val x = cx + sx * 24f * u - cw / 2f
                        val y = cy + sy * 19f * u - ch / 2f +
                            wave(i * 0.18f) * 2f * u
                        drawRoundRect(a.copy(alpha = 0.16f), Offset(x, y),
                            Size(cw, ch), CornerRadius(7f * u))
                        drawRoundRect(a.copy(alpha = 0.75f), Offset(x, y),
                            Size(cw, ch), CornerRadius(7f * u),
                            style = Stroke(2.6f * u))
                    }
                drawCircle(Color.Black.copy(alpha = 0.45f), 15f * u,
                    Offset(cx, cy))
                drawCircle(a, 15f * u, Offset(cx, cy),
                    style = Stroke(2.8f * u))
                drawCircle(a.copy(alpha = 0.9f), 4f * u, Offset(cx, cy))
            }
            TutMotif.CLOUD -> {
                // Cloud outline with a rising backup arrow.
                val bob = wave(0f) * 3f * u
                drawArc(a, 180f, 180f, false,
                    Offset(cx - 34f * u, cy - 12f * u + bob),
                    Size(34f * u, 34f * u),
                    style = Stroke(4.5f * u, cap = StrokeCap.Round))
                drawArc(a, 180f, 180f, false,
                    Offset(cx - 6f * u, cy - 24f * u + bob),
                    Size(42f * u, 42f * u),
                    style = Stroke(4.5f * u, cap = StrokeCap.Round))
                drawLine(a, Offset(cx - 34f * u, cy + 5f * u + bob),
                    Offset(cx + 36f * u, cy + 5f * u + bob),
                    4.5f * u, StrokeCap.Round)
                val rise = (0.5f + 0.5f * wave(0.25f)) * 6f * u
                drawLine(a.copy(alpha = 0.95f),
                    Offset(cx, cy + 26f * u - rise),
                    Offset(cx, cy + 12f * u - rise),
                    5f * u, StrokeCap.Round)
                val head = Path().apply {
                    moveTo(cx - 9f * u, cy + 19f * u - rise)
                    lineTo(cx, cy + 9f * u - rise)
                    lineTo(cx + 9f * u, cy + 19f * u - rise)
                }
                drawPath(head, a, style = Stroke(5f * u,
                    cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
            TutMotif.SEARCH -> {
                // Magnifier sweeping a row of result cards.
                listOf(-1f, 0f, 1f).forEachIndexed { i, side ->
                    val cw = 30f * u; val ch = 20f * u
                    val x = cx + side * 36f * u - cw / 2f
                    val y = cy + 16f * u - ch / 2f
                    drawRoundRect(
                        a.copy(alpha = if (i == 1) 0.30f else 0.14f),
                        Offset(x, y), Size(cw, ch), CornerRadius(6f * u))
                    drawRoundRect(
                        a.copy(alpha = if (i == 1) 0.95f else 0.45f),
                        Offset(x, y), Size(cw, ch), CornerRadius(6f * u),
                        style = Stroke(2.6f * u))
                }
                val sweep = wave(0f) * 14f * u
                val lens = Offset(cx + sweep, cy - 14f * u)
                drawCircle(a.copy(alpha = 0.16f), 17f * u, lens)
                drawCircle(a, 17f * u, lens, style = Stroke(4.5f * u))
                drawLine(a, Offset(lens.x + 12f * u, lens.y + 12f * u),
                    Offset(lens.x + 24f * u, lens.y + 24f * u),
                    5.5f * u, StrokeCap.Round)
            }
        }
    }
}

/** Staggered card entrance; weak devices fade only, animations
 *  off = instant. Single composition, no ghosting. */
@Composable
private fun TutEnter(index: Int, content: @Composable () -> Unit) {
    val enter = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        if (!Settings.animationsOn) { enter.snapTo(1f); return@LaunchedEffect }
        kotlinx.coroutines.delay((index *
            if (Motion.fadeOnly) 20L else 40L).coerceAtMost(280L))
        enter.animateTo(1f, tween(Motion.ms(400),
            easing = FastOutSlowInEasing))
    }
    Box(Modifier.fillMaxWidth().graphicsLayer {
        // Alpha floor: cards sat invisible then ghosted in.
        alpha = 0.86f + 0.14f * enter.value
        translationY = if (Motion.fadeOnly) 0f
            else (1f - enter.value) * 14.dp.toPx()
    }) { content() }
}

/** One equal pill slot: both pills in a card (and every card in
 *  the grid) share width, height and baseline; long Arabic text
 *  ellipsises inside its slot instead of pushing the row ragged. */
@Composable
private fun TutPill(text: String, container: Color, content: Color,
                    border: Color?, modifier: Modifier = Modifier) {
    Box(modifier.height(27.dp).clip(RoundedCornerShape(50))
        .background(container)
        .then(if (border != null) Modifier.border(1.dp, border,
            RoundedCornerShape(50)) else Modifier)
        .padding(horizontal = 6.dp),
        contentAlignment = Alignment.Center) {
        SebLabel(text, color = content, fontSize = 12.sp)
    }
}

@Composable
private fun TutTopicCard(topic: TutTopic, done: Boolean,
                         onOpen: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    // v2.6.9 (Shehab: "أحجام الكروت تبقا متساوية"): ONE fixed
    // card height with a reserved slot for every element —
    // banner, 2-line title, 2-line subtitle, pill row — so all
    // 11 cards are pixel-identical in size and every title,
    // subtitle and pill lines up across the grid, in Arabic and
    // English, done or not. Overflow ellipsises in its slot.
    Column(Modifier.fillMaxWidth().height(228.dp)
        .pressScale(interaction)
        .clip(RoundedCornerShape(20.dp)).background(Card)
        .border(1.dp, if (done) topic.accent.copy(alpha = 0.65f)
            else topic.accent.copy(alpha = 0.30f), RoundedCornerShape(20.dp))
        .clickable(interactionSource = interaction,
            indication = androidx.compose.foundation
                .LocalIndication.current) { onOpen() }) {
        // Motif banner: the topic's own place, in its accent,
        // same height and optically normalised symbol on all.
        Box(Modifier.fillMaxWidth().height(86.dp)
            .background(Brush.linearGradient(listOf(
                topic.accent.copy(alpha = 0.26f), Card)))) {
            TutMotifArt(topic, Modifier.fillMaxSize())
            if (done) Box(Modifier.align(Alignment.TopEnd)
                .padding(8.dp).size(26.dp).clip(CircleShape)
                .background(topic.accent)
                .border(1.dp, Color.Black.copy(alpha = 0.25f),
                    CircleShape),
                contentAlignment = Alignment.Center) {
                Icon(Icons.Outlined.Check,
                    Settings.tr("Done", "خلص"), tint = Color.Black,
                    modifier = Modifier.size(16.dp))
            }
            // Arrow lives in the banner corner (same spot, same
            // 28dp circle on every card) so the pill row below
            // never has to squeeze around it.
            Box(Modifier.align(Alignment.BottomEnd)
                .padding(8.dp).size(28.dp).clip(CircleShape)
                .background(Color.Black.copy(alpha = 0.38f))
                .border(1.dp, topic.accent.copy(alpha = 0.55f),
                    CircleShape),
                contentAlignment = Alignment.Center) {
                Icon(Icons.AutoMirrored.Outlined.ArrowForward, null,
                    tint = topic.accent, modifier = Modifier.size(16.dp))
            }
        }
        Column(Modifier.fillMaxSize()
            .padding(horizontal = 13.dp, vertical = 11.dp)) {
            Row(Modifier.height(38.dp),
                verticalAlignment = Alignment.CenterVertically) {
                // Uniform icon chip: every topic symbol sits in
                // the same 36dp rounded square, same border and
                // optical size, whatever the glyph's own shape.
                Box(Modifier.size(36.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(topic.accent.copy(alpha = 0.16f))
                    .border(1.dp, topic.accent.copy(alpha = 0.45f),
                        RoundedCornerShape(12.dp)),
                    contentAlignment = Alignment.Center) {
                    Icon(topic.icon, null, tint = topic.accent,
                        modifier = Modifier.size(20.dp))
                }
                Spacer(Modifier.width(9.dp))
                Text(topic.title.t, color = TextMain, fontSize = 15.sp,
                    lineHeight = 19.sp,
                    fontWeight = FontWeight.SemiBold, maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f))
            }
            Spacer(Modifier.height(6.dp))
            Text(topic.sub.t, color = TextMuted, fontSize = 12.sp,
                lineHeight = 16.sp, maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth().height(32.dp))
            Spacer(Modifier.weight(1f))
            Row(Modifier.fillMaxWidth().height(27.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                TutPill(
                    Settings.tr("≈${topic.minutes} min",
                        "≈${topic.minutes} دقيقة"),
                    container = topic.accent.copy(alpha = 0.16f),
                    content = topic.accent, border = null,
                    modifier = Modifier.weight(1f))
                TutPill(
                    Settings.tr("${topic.steps.size} steps",
                        "${topic.steps.size} خطوات"),
                    container = Bg, content = TextMuted,
                    border = GoldBorder,
                    modifier = Modifier.weight(1f))
            }
        }
    }
}

/**
 * The Tutorials hub. Reachable from the You sheet and Settings;
 * [onReplayMainTour] runs the spotlight CoachTour, and
 * [onOpenDestination] jumps to a topic's real screen so steps can
 * be performed for real (keys: tour/settings/media/books/music/
 * arcade/downloads/backup).
 */
@Composable
fun TutorialsHubScreen(onBack: () -> Unit,
                       onReplayMainTour: () -> Unit = {},
                       onOpenDestination: (String) -> Unit = {}) {
    val ctx = LocalContext.current
    var openId by remember { mutableStateOf<String?>(null) }
    var tick by remember { mutableIntStateOf(0) }
    val openTopic = tutorialTopics.firstOrNull { it.id == openId }
    // Direct swap (v2.7.2 audit): quarter-slide
    // AnimatedContent overlapped hub/topic 75% (ghost
    // split-screen + double composition).
    val hubKey = openTopic?.id ?: "hub"
    Box(Modifier.fillMaxSize()) {
    SebSpecBackground()
    Box(Modifier.fillMaxSize().screenEnter(hubKey,
        if (hubKey == "hub") -1 else 1)) {
    androidx.compose.runtime.key(hubKey) {
        val key = hubKey
        val topic = tutorialTopics.firstOrNull { it.id == key }
        if (topic != null) {
            TutTopicRunner(topic,
                onClose = { openId = null; tick++ },
                onOpenDestination = onOpenDestination)
        } else {
            val done = remember(tick,
                TutorialProgress.version.intValue) {
                TutorialProgress.doneCount(ctx) }
            val total = tutorialTopics.size
            val frac by animateFloatAsState(
                if (total == 0) 0f else done.toFloat() / total,
                tween(Motion.ms(600)),
                label = "tutFrac")
            LazyColumn(Modifier.fillMaxSize().statusBarsPadding()
                .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                contentPadding = PaddingValues(bottom = 28.dp)) {
                item {
                    SebScreenHeader(
                        title = Settings.tr("Tutorials", "الشروحات"),
                        onBack = onBack,
                        subtitle = Settings.tr(
                            "Short guides — try each one for real.",
                            "شروحات قصيرة، جرّب كل واحدة بنفسك."),
                        modifier = Modifier.padding(top = 4.dp)) {
                        SebCountPill("$done/$total")
                    }
                    Spacer(Modifier.height(10.dp))
                    LinearProgressIndicator(progress = { frac },
                        color = Amber,
                        trackColor = SebSpec.Hairline,
                        modifier = Modifier.fillMaxWidth().height(5.dp)
                            .clip(RoundedCornerShape(3.dp)))
                    if (done == total && total > 0) {
                        Spacer(Modifier.height(8.dp))
                        Text(Settings.tr(
                            "All tutorials done — you know SeB inside out.",
                            "كل الشروحات خلصت، بقيت عارف SeB من جوه."),
                            color = Amber, fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold)
                    }
                }
                item {
                    // First-visit hint (existing HintCard system,
                    // remembered once).
                    var showHint by remember { mutableStateOf(
                        !ctx.getSharedPreferences("seb_tutorials",
                            Context.MODE_PRIVATE)
                            .getBoolean("hub_hint_seen", false)) }
                    if (showHint) HintCard(
                        Settings.tr("Start with any topic",
                            "ابدأ بأي موضوع"),
                        Settings.tr(
                            "Every area of SeB has a 1–2 minute guide " +
                            "here. Open one, do the steps in the real " +
                            "app, tick them off — progress is saved, " +
                            "even if you leave halfway.",
                            "كل منطقة في SeB ليها شرح دقيقة أو اتنين هنا. " +
                            "افتح واحد، نفّذ الخطوات في البرنامج " +
                            "الحقيقي، وعلّم عليها، والتقدم بيتحفظ " +
                            "حتى لو سيبته في النص."),
                        onDismiss = {
                            showHint = false
                            ctx.getSharedPreferences("seb_tutorials",
                                Context.MODE_PRIVATE).edit()
                                .putBoolean("hub_hint_seen", true).apply()
                        },
                        accent = PointerStyle.CINEMATIC.accent)
                }
                item {
                    TutEnter(0) {
                        Row(Modifier.fillMaxWidth().height(86.dp)
                            .clip(RoundedCornerShape(20.dp))
                            .background(Brush.linearGradient(listOf(
                                Amber.copy(alpha = 0.30f), Card)))
                            .border(1.dp, GoldBorder,
                                RoundedCornerShape(20.dp))
                            .clickable { onReplayMainTour() }
                            .padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(48.dp)
                                .clip(RoundedCornerShape(15.dp))
                                .background(Amber.copy(alpha = 0.18f))
                                .border(1.dp, Amber.copy(alpha = 0.45f),
                                    RoundedCornerShape(15.dp)),
                                contentAlignment = Alignment.Center) {
                                Icon(Icons.Outlined.School, null,
                                    tint = Amber,
                                    modifier = Modifier.size(25.dp))
                            }
                            Spacer(Modifier.width(14.dp))
                            Column(Modifier.weight(1f)) {
                                Text(Settings.tr("Guided tour",
                                    "الجولة التعريفية"),
                                    color = TextMain, fontSize = 16.sp,
                                    lineHeight = 20.sp, maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    fontWeight = FontWeight.SemiBold)
                                Text(Settings.tr(
                                    "One-minute walk: Home, Settings, cloud, every mode",
                                    "جولة دقيقة: الهوم والإعدادات والسحابة وكل الأقسام"),
                                    color = TextMuted, fontSize = 13.sp,
                                    lineHeight = 17.sp, maxLines = 2,
                                    overflow = TextOverflow.Ellipsis)
                            }
                            Box(Modifier.size(32.dp).clip(CircleShape)
                                .background(Color.Black.copy(alpha = 0.32f))
                                .border(1.dp, Amber.copy(alpha = 0.5f),
                                    CircleShape),
                                contentAlignment = Alignment.Center) {
                                Icon(Icons.AutoMirrored.Outlined
                                    .ArrowForward, null, tint = Amber,
                                    modifier = Modifier.size(17.dp))
                            }
                        }
                    }
                }
                itemsIndexed(tutorialTopics.chunked(2)) { rowIdx, row ->
                    Row(Modifier.fillMaxWidth(),
                        horizontalArrangement =
                        Arrangement.spacedBy(12.dp)) {
                        row.forEachIndexed { colIdx, topic ->
                            Box(Modifier.weight(1f)) {
                                TutEnter(rowIdx * 2 + colIdx + 1) {
                                    TutTopicCard(topic,
                                        done = remember(tick, topic.id,
                                            TutorialProgress
                                                .version.intValue) {
                                            TutorialProgress
                                                .isDone(ctx, topic.id) },
                                        onOpen = { openId = topic.id })
                                }
                            }
                        }
                        if (row.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
    }
    }
    }
}

@Composable
private fun TutTopicRunner(topic: TutTopic, onClose: () -> Unit,
                           onOpenDestination: (String) -> Unit) {
    val ctx = LocalContext.current
    val alreadyDone = remember(topic.id) {
        TutorialProgress.isDone(ctx, topic.id) }
    var step by remember(topic.id) { mutableIntStateOf(
        if (alreadyDone) 0 else TutorialProgress
            .furthestStep(ctx, topic.id)
            .coerceIn(0, topic.steps.lastIndex)) }
    var checked by remember(topic.id) { mutableStateOf(
        if (alreadyDone) topic.steps.indices.toSet()
        else TutorialProgress.checkedSteps(ctx, topic.id)
            .filter { it in topic.steps.indices }.toSet()) }
    var finished by remember(topic.id) { mutableStateOf(false) }
    // Furthest step actually reached by walking (or restored):
    // segment taps may revisit those, never jump past them —
    // jumping straight to the last segment and skipping used
    // to mark the topic done without seeing a single step.
    var visitedMax by remember(topic.id) {
        mutableIntStateOf(step) }
    var forward by remember { mutableStateOf(true) }
    val isChecked = step in checked

    fun goNext() {
        forward = true
        if (step >= topic.steps.lastIndex) {
            // Reading a topic to its last step IS completing it
            // (Shehab 2026-12-16: "إكمال أي توتوريال بأي مسار يرفع
            // العدّاد"). The old rule required all 6 "try it" boxes
            // ticked inside the hub, so anyone who actually went and
            // did the thing on the real screen scored 0/14 forever.
            // The boxes stay as a checklist and still record
            // themselves; they no longer gate the counter.
            TutorialProgress.setDone(ctx, topic.id)
            finished = true
        } else {
            step++
            if (step > visitedMax) visitedMax = step
            TutorialProgress.setStep(ctx, topic.id, step)
        }
    }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onClose) {
                Icon(Icons.AutoMirrored.Outlined.ArrowBack,
                    Settings.tr("Back to tutorials",
                        "رجوع للشروحات"), tint = TextMain)
            }
            Icon(topic.icon, null, tint = topic.accent,
                modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text(topic.title.t, style = SebSpecType.rowName,
                color = TextMain, fontSize = 18.sp, maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f))
            // Skip anytime — progress so far is already saved.
            TextButton(modifier = Modifier.heightIn(min = 48.dp), onClick = onClose) {
                Text(Settings.tr("Skip", "تخطي"), color = TextMuted,
                    maxLines = 1, softWrap = false)
            }
        }
        // Topic-styled motif banner (its own place, its accent).
        Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp)
            .height(128.dp).clip(RoundedCornerShape(22.dp))
            .background(Brush.linearGradient(listOf(
                topic.accent.copy(alpha = 0.30f), Card, Bg)))
            .border(1.dp, topic.accent.copy(alpha = 0.45f),
                RoundedCornerShape(22.dp))) {
            TutMotifArt(topic, Modifier.fillMaxSize())
            if (!finished) SebPill(
                Settings.tr("Step ${step + 1} of ${topic.steps.size}",
                    "خطوة ${step + 1} من ${topic.steps.size}"),
                containerColor = Color.Black.copy(alpha = 0.45f),
                contentColor = Color.White, fontSize = 12.sp,
                minHeight = 28.dp,
                modifier = Modifier.align(Alignment.BottomStart)
                    .padding(12.dp))
        }
        Spacer(Modifier.height(14.dp))
        // Progress segments with checkmarks for performed steps.
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically) {
            topic.steps.indices.forEach { i ->
                val segColor by animateColorAsState(
                    when {
                        i in checked -> topic.accent
                        i == step && !finished ->
                            topic.accent.copy(alpha = 0.55f)
                        else -> Color.White.copy(alpha = 0.14f)
                    }, tween(Motion.ms(320)),
                    label = "seg$i")
                Box(Modifier.weight(1f).height(22.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(segColor.copy(alpha = 0.22f))
                    .border(1.dp, segColor, RoundedCornerShape(8.dp))
                    .clickable(enabled = alreadyDone ||
                        i <= visitedMax || i in checked) {
                        forward = i > step; step = i },
                    contentAlignment = Alignment.Center) {
                    if (i in checked) Icon(Icons.Outlined.Check, null,
                        tint = topic.accent,
                        modifier = Modifier.size(14.dp))
                    else SebLabel("${i + 1}",
                        color = if (i == step) topic.accent else TextMuted,
                        fontSize = 12.sp)
                }
            }
        }
        Spacer(Modifier.height(14.dp))
        if (finished) {
            val pop = remember { Animatable(0.6f) }
            LaunchedEffect(Unit) {
                if (Settings.animationsOn)
                    pop.animateTo(1f, spring(dampingRatio = 0.55f,
                        stiffness = 260f))
                else pop.snapTo(1f)
            }
            Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.size(84.dp).graphicsLayer {
                        scaleX = pop.value; scaleY = pop.value }
                    .clip(CircleShape)
                    .background(topic.accent.copy(alpha = 0.18f))
                    .border(2.dp, topic.accent, CircleShape),
                    contentAlignment = Alignment.Center) {
                    Icon(Icons.Outlined.CheckCircle, null,
                        tint = topic.accent,
                        modifier = Modifier.size(46.dp))
                }
                Spacer(Modifier.height(16.dp))
                val allDone = checked.size == topic.steps.size
                Text(Settings.tr(
                    "Topic done!",
                    "الموضوع خلص!"),
                    color = TextMain, fontSize = 21.sp,
                    fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(6.dp))
                Text(Settings.tr(
                    "${checked.size} of ${topic.steps.size} steps " +
                        "performed." +
                        " The checkmark is saved in the hub." +
                        if (allDone) ""
                        else " Skipped steps stay unticked — " +
                            "do them anytime from Replay.",
                    "نفذت ${checked.size} من ${topic.steps.size} " +
                        "خطوات. علامة الصح اتحفظت في الشروحات." +
                        if (allDone) ""
                        else " الخطوات المتخطية لسه من غير علامة، " +
                            "نفذها أي وقت من الإعادة."),
                    color = TextMuted, fontSize = 14.sp,
                    lineHeight = 20.sp)
                if (!allDone) {
                    Spacer(Modifier.height(14.dp))
                    OutlinedButton(onClick = {
                        finished = false
                        step = topic.steps.indices
                            .firstOrNull { it !in checked } ?: 0
                        forward = false
                    }, shape = RoundedCornerShape(14.dp),
                        border = androidx.compose.foundation
                            .BorderStroke(1.dp,
                                topic.accent.copy(alpha = 0.7f)),
                        modifier = Modifier.heightIn(min = 48.dp).fillMaxWidth()
                            .height(48.dp)) {
                        SebLabel(Settings.tr(
                            "Do the skipped steps",
                            "نفّذ الخطوات المتخطية"),
                            color = topic.accent, fontSize = 14.5.sp)
                    }
                }
                Spacer(Modifier.height(22.dp))
                Button(onClick = onClose,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = topic.accent,
                        contentColor = Color.Black),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.heightIn(min = 48.dp).fillMaxWidth().height(50.dp)) {
                    SebLabel(Settings.tr("Back to tutorials",
                        "رجوع للشروحات"), fontSize = 15.sp)
                }
                Spacer(Modifier.height(8.dp))
                TextButton(modifier = Modifier.heightIn(min = 48.dp), onClick = {
                    // Replay means re-performing: untick all
                    // (the hub checkmark stays earned).
                    finished = false; step = 0; forward = false
                    checked = emptySet()
                    TutorialProgress.setCheckedSteps(
                        ctx, topic.id, checked)
                }) {
                    Text(Settings.tr("Replay this topic",
                        "إعادة الموضوع"), color = topic.accent)
                }
            }
            return@Column
        }
        // Direct swap: third-slide AnimatedContent ghosted
        // both step cards through each other.
        Box(Modifier.weight(1f).fillMaxWidth()) {
        androidx.compose.runtime.key(step) {
            val st = step
            val s = topic.steps[st]
            LazyColumn(Modifier.fillMaxSize()
                .screenEnter(step,
                    (if (forward) 1 else -1) *
                        if (Settings.isArabic) -1 else 1)
                .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                contentPadding = PaddingValues(bottom = 16.dp)) {
                item {
                    Column(Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(20.dp)).background(Card)
                        .border(1.dp, GoldBorder,
                            RoundedCornerShape(20.dp))
                        .padding(18.dp)) {
                        Text(s.title.t, color = TextMain,
                            fontSize = 19.sp,
                            fontWeight = FontWeight.SemiBold,
                            lineHeight = 25.sp)
                        Spacer(Modifier.height(7.dp))
                        Text(s.body.t, color = TextMuted,
                            fontSize = 15.sp, lineHeight = 22.sp)
                    }
                }
                item {
                    // Must-perform box in the topic accent.
                    val boxColor by animateColorAsState(
                        if (st in checked)
                            topic.accent.copy(alpha = 0.20f)
                        else topic.accent.copy(alpha = 0.08f),
                        tween(Motion.ms(280)),
                        label = "tryBox")
                    Row(Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(boxColor)
                        .border(1.dp, topic.accent.copy(alpha = 0.55f),
                            RoundedCornerShape(18.dp))
                        .clickable {
                            checked = if (st in checked)
                                checked - st else checked + st
                            TutorialProgress.setCheckedSteps(
                                ctx, topic.id, checked)
                        }.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(30.dp).clip(CircleShape)
                            .background(if (st in checked) topic.accent
                                else Color.Transparent)
                            .border(2.dp, topic.accent, CircleShape),
                            contentAlignment = Alignment.Center) {
                            if (st in checked) Icon(
                                Icons.Outlined.Check, null,
                                tint = Color.Black,
                                modifier = Modifier.size(18.dp))
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(Settings.tr("Try it now",
                                "جرّبها دلوقتي"), color = topic.accent,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold)
                            Text(s.tryIt.t, color = TextMain,
                                fontSize = 14.5.sp, lineHeight = 20.sp)
                        }
                    }
                }
                if (topic.dest != null) item {
                    OutlinedButton(
                        onClick = { onOpenDestination(topic.dest) },
                        shape = RoundedCornerShape(14.dp),
                        border = androidx.compose.foundation.BorderStroke(
                            1.dp, topic.accent.copy(alpha = 0.7f)),
                        modifier = Modifier.fillMaxWidth()
                            .height(48.dp)) {
                        SebLabel(Settings.tr("Open it and try",
                            "افتح وجرّب"), color = topic.accent,
                            fontSize = 14.5.sp)
                        Spacer(Modifier.width(8.dp))
                        Icon(Icons.AutoMirrored.Outlined.ArrowForward,
                            null, tint = topic.accent,
                            modifier = Modifier.size(18.dp))
                    }
                }
            }
        }
        }
        // Footer: Back / Skip step / Next (Next unlocks after the
        // step is performed; skipping is always allowed).
        Row(Modifier.fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically) {
            if (step > 0) TextButton(modifier = Modifier.heightIn(min = 48.dp), onClick = {
                forward = false; step--
            }) {
                Text(Settings.tr("Back", "رجوع"), color = topic.accent,
                    maxLines = 1, softWrap = false)
            }
            TextButton(modifier = Modifier.heightIn(min = 48.dp), onClick = { goNext() }) {
                Text(Settings.tr("Skip step", "تخطي الخطوة"),
                    color = TextMuted, maxLines = 1, softWrap = false)
            }
            Spacer(Modifier.weight(1f))
            // Performed? A slim curved cue (topic accent) nudges
            // toward Next — same pointer language as the spotlight
            // arrow, static on weak devices, RTL-correct side.
            androidx.compose.animation.AnimatedVisibility(
                visible = isChecked,
                enter = fadeIn(tween(
                    Motion.screenMs)),
                exit = fadeOut(tween(
                    Motion.screenMs))) {
                PointerCue(topic.accent)
            }
            Button(onClick = { goNext() },
                enabled = isChecked,
                colors = ButtonDefaults.buttonColors(
                    containerColor = topic.accent,
                    contentColor = Color.Black,
                    disabledContainerColor =
                        Color.White.copy(alpha = 0.10f),
                    disabledContentColor = TextMuted),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.heightIn(min = 48.dp).widthIn(min = 116.dp).height(48.dp),
                contentPadding = PaddingValues(horizontal = 18.dp,
                    vertical = 0.dp)) {
                SebLabel(
                    if (step >= topic.steps.lastIndex)
                        Settings.tr("Finish", "إنهاء")
                    else Settings.tr("Next", "التالي"),
                    fontSize = 15.sp)
            }
        }
        if (!isChecked) Text(Settings.tr(
            "Tick \"Try it now\" after doing it to continue — or skip.",
            "علّم على «جرّبها دلوقتي» بعد ما تنفذها عشان تكمل، أو تخطى."),
            color = TextMuted, fontSize = 12.sp,
            modifier = Modifier.padding(horizontal = 20.dp)
                .padding(bottom = 12.dp))
    }
}
