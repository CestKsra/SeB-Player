package com.ksra.sebplayer

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

// ---- sizes this page needs, all from the same scale ----
private val SebMetrics.userCardH: Dp get() = dp(104f)
private val SebMetrics.avatarM: Dp get() = dp(72f)
private val SebMetrics.avatarL: Dp get() = dp(112f)
private val SebMetrics.userHeroH: Dp get() = dp(248f)
private val SebMetrics.statH: Dp get() = dp(84f)
private val SebMetrics.userMiniH: Dp get() = dp(80f)
private val SebMetrics.userMiniAvatar: Dp get() = dp(52f)
private val SebMetrics.iconS: Dp get() = dp(21f)

/** One person on this phone. */
data class SebUser(
    val id: String,
    val name: String,
    val initial: String,
    val level: Int,
    val films: Int,
    val books: Int,
    /** "Active now" / "2h ago". Empty hides it. */
    val activity: String = "",
    val accentArgb: Int = 0xFFE8A458.toInt(),
    val avatar: ImageBitmap? = null,
    /** On-disk photo (Avatar.existingFileFor). When set, the
     *  avatar re-reads it whenever Avatar.revision moves, so a
     *  photo changed in Edit profile shows here immediately
     *  instead of the bitmap this list was built with. */
    val avatarFile: java.io.File? = null,
)

data class SebUserPage(
    val continueItems: List<SebItem> = emptyList(),
    val lists: List<SebItem> = emptyList(),
    val stats: List<Pair<String, String>> = emptyList(),
)

/** Circular avatar: the photo if there is one, else the initial.
 *  With [SebUser.avatarFile] set it re-reads the file on every
 *  Avatar.revision bump; without it, it shows the bitmap it was
 *  handed (legacy callers). */
@Composable
fun SebAvatar(user: SebUser, size: Dp, m: SebMetrics,
              ring: Boolean = false) {
    val ctx = LocalContext.current
    val fresh = androidx.compose.runtime.remember(
        user.id, user.avatarFile, Avatar.revision) {
        user.avatarFile?.let { f ->
            runCatching { Avatar.load(f) }.getOrNull()
                ?.asImageBitmap() }
            ?: runCatching { Avatar.loadFor(ctx, user.id) }
                .getOrNull()?.asImageBitmap()
    }
    val shown = fresh ?: user.avatar
    Box(Modifier.size(size).clip(CircleShape)
        .background(Card)
        .then(if (ring) Modifier.border(m.hairline * 2,
            Amber.copy(alpha = 0.55f), CircleShape) else Modifier),
        contentAlignment = Alignment.Center) {
        if (shown != null) Art(shown, Modifier.fillMaxSize())
        else SebFitText(user.initial,
            if (size > m.avatarM) m.title else m.section,
            color = Amber, fontWeight = FontWeight.Bold)
    }
}

/**
 * USERS — the list. Every row is the same height, the same avatar
 * and the same trailing chevron, so the rhythm never breaks.
 */
@Composable
fun UsersScreen(
    users: List<SebUser>,
    activeId: String?,
    motion: SebMotion,
    onBack: () -> Unit,
    onOpen: (SebUser) -> Unit,
    onNewProfile: () -> Unit,
) {
    val m = rememberSebMetrics()
    Column(Modifier.fillMaxSize().background(Bg)
        .statusBarsPadding().navigationBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = m.m)
            .height(m.touch),
            verticalAlignment = Alignment.CenterVertically) {
            SebBubble(m, onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back",
                    tint = TextMain, modifier = Modifier.size(m.touch / 2))
            }
            Spacer(Modifier.size(m.s))
            SebFitText(Settings.tr("Users", "المستخدمين"), m.display, color = TextMain,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f))
            SebFitText(if (users.size == 1) Settings.tr("1 user", "مستخدم واحد")
                else Settings.tr("${users.size} users", "${users.size} مستخدمين"), m.body,
                color = TextMuted, textAlign = TextAlign.End)
        }
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = m.m),
            verticalArrangement = Arrangement.spacedBy(m.s),
            contentPadding = PaddingValues(bottom = m.l)) {
            items(users, key = { it.id }) { u ->
                SebStagger(users.indexOf(u), motion) {
                    UserRow(u, m, motion,
                        isActive = u.id == activeId,
                        onOpen = { onOpen(u) })
                }
            }
            item {
                Spacer(Modifier.height(m.s))
                Column(Modifier.fillMaxWidth()
                    .clip(RoundedCornerShape(m.rM)).background(Card)
                    .padding(m.m)) {
                    SebFitText(Settings.tr("Profiles stay on this phone", "البروفايلات بتفضل على الموبايل ده"), m.section,
                        color = TextMain, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(m.xs))
                    SebFitText(Settings.tr(
                        "Each profile keeps its own progress, lists and PIN. Guest stays limited.",
                        "كل بروفايل له تقدّمه وقوائمه ورقمه السري. الضيف بيبقى محدود."),
                        m.label, color = TextMuted)
                }
                Spacer(Modifier.height(m.s))
                Box(Modifier.fillMaxWidth().height(m.buttonH)
                    .clip(RoundedCornerShape(m.rS))
                    .background(Card)
                    .sebPress(motion, onNewProfile),
                    contentAlignment = Alignment.Center) {
                    SebFitText(Settings.tr("+  New profile", "+  بروفايل جديد"), m.cardTitle,
                        color = Amber, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun UserRow(u: SebUser, m: SebMetrics, motion: SebMotion,
                    isActive: Boolean, onOpen: () -> Unit) {
    Row(Modifier.fillMaxWidth().height(m.userCardH)
        .clip(RoundedCornerShape(m.rM))
        .background(Card)
        .sebPress(motion, onOpen)
        .padding(horizontal = m.m),
        verticalAlignment = Alignment.CenterVertically) {
        SebAvatar(u, m.avatarM, m, ring = isActive)
        Spacer(Modifier.size(m.m))
        Column(Modifier.weight(1f)) {
            SebFitText(u.name, m.cardTitle, color = TextMain,
                fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(m.xs))
            SebFitText(if (u.level>0) "Level ${u.level} · ${u.films} films" else u.activity.ifBlank{"Local profile"},
                m.label, color = TextMuted)
        }
        if (u.activity.isNotBlank()) SebFitText(u.activity, m.body,
            color = if (u.activity.startsWith("Active")) Amber
            else TextMuted, textAlign = TextAlign.End)
        Spacer(Modifier.width(m.xs))
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null,
            tint = TextMuted, modifier = Modifier.size(m.iconS))
    }
}

/**
 * USER PROFILE — hero, three equal stats, what they are watching,
 * their lists, and OTHER USERS: tapping one pushes that user's page,
 * so back returns here.
 */
@Composable
fun UserProfileScreen(
    user: SebUser,
    page: SebUserPage,
    others: List<SebUser>,
    isActiveProfile: Boolean,
    motion: SebMotion,
    onBack: () -> Unit,
    onUsers: () -> Unit,
    onOther: (SebUser) -> Unit,
    onItem: (SebItem) -> Unit,
    onSettings: () -> Unit,
    /** Edit profile (photo/name/PIN). Null hides the button —
     *  hosts that have not wired it yet keep the old page. */
    onEditProfile: (() -> Unit)? = null,
) {
    val m = rememberSebMetrics()
    LazyColumn(Modifier.fillMaxSize().background(Bg)
        .statusBarsPadding().navigationBarsPadding(),
        contentPadding = PaddingValues(horizontal = m.m, vertical = m.s),
        verticalArrangement = Arrangement.spacedBy(m.m)) {

        item {
            Row(Modifier.fillMaxWidth().height(m.touch),
                verticalAlignment = Alignment.CenterVertically) {
                SebBubble(m, onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back",
                        tint = TextMain,
                        modifier = Modifier.size(m.touch / 2))
                }
                Spacer(Modifier.size(m.s))
                SebFitText(Settings.tr("Users", "المستخدمين"), m.body, color = TextMuted,
                    modifier = Modifier
                        .sebPress(motion, onUsers)
                        .padding(vertical = m.xs))
            }
        }

        item { UserHero(user, m) }

        if (page.stats.isNotEmpty()) item {
            EqualRow(count = page.stats.size.coerceIn(1, 3),
                gap = m.s) { i, cell ->
                val s = page.stats.getOrNull(i)
                Column(cell.height(m.statH)
                    .clip(RoundedCornerShape(m.rM))
                    .background(Card)
                    .padding(m.s),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center) {
                    SebFitText(s?.first ?: "", m.title, color = TextMain,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center)
                    Spacer(Modifier.height(m.xs))
                    SebFitText(s?.second ?: "", m.caption,
                        color = TextMuted, textAlign = TextAlign.Center)
                }
            }
        }

        if (page.continueItems.isNotEmpty()) item {
            Column {
                Settings.tr("Continue watching", "كمّل مشاهدة").let { SebSectionTitle(it, m) }
                Spacer(Modifier.height(m.s))
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    EqualRow(count = 3, gap = m.m) { i, cell ->
                        val it0 = page.continueItems.getOrNull(i)
                        if (it0 != null) {
                            Column(cell.sebPress(motion) { onItem(it0) }) {
                                Box(Modifier.fillMaxWidth()
                                    .aspectRatio(16f / 9f)
                                    .clip(RoundedCornerShape(m.rM))
                                    .background(Card)) {
                                    Art(it0.art, Modifier.fillMaxSize())
                                    SebProgress(it0.fraction, m,
                                        Modifier.align(
                                            Alignment.BottomCenter))
                                }
                                Spacer(Modifier.height(m.xs))
                                SebFitText(it0.title, m.label,
                                    color = TextMain)
                            }
                        } else Spacer(cell)
                    }
                }
            }
        }

        if (page.lists.isNotEmpty()) item {
            Column {
                Settings.tr("Lists", "القوائم").let { SebSectionTitle(it, m) }
                Spacer(Modifier.height(m.s))
                page.lists.forEach { l ->
                    Row(Modifier.fillMaxWidth().height(m.rowH)
                        .clip(RoundedCornerShape(m.rS))
                        .sebPress(motion) { onItem(l) }
                        .padding(horizontal = m.s),
                        verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(m.rowThumb)
                            .clip(RoundedCornerShape(m.rS))
                            .background(Card)) {
                            Art(l.art, Modifier.fillMaxSize()) }
                        Spacer(Modifier.size(m.s))
                        Column(Modifier.weight(1f)) {
                            SebFitText(l.title, m.body, color = TextMain,
                                fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(m.xs))
                            SebFitText(l.meta, m.caption, color = TextMuted)
                        }
                        SebFitText(l.state, m.label, color = TextMuted,
                            textAlign = TextAlign.End)
                    }
                }
            }
        }

        // ---- user -> user ----
        if (others.isNotEmpty()) item {
            Column {
                Settings.tr("Other users", "مستخدمين تانيين").let { SebSectionTitle(it, m) }
                Spacer(Modifier.height(m.s))
                others.forEach { o ->
                    Row(Modifier.fillMaxWidth().height(m.userMiniH)
                        .clip(RoundedCornerShape(m.rM))
                        .background(Card)
                        .sebPress(motion) { onOther(o) }
                        .padding(horizontal = m.m),
                        verticalAlignment = Alignment.CenterVertically) {
                        SebAvatar(o, m.userMiniAvatar, m)
                        Spacer(Modifier.size(m.m))
                        Column(Modifier.weight(1f)) {
                            SebFitText(o.name, m.body, color = TextMain,
                                fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(m.xs))
                            SebFitText(if(o.level>0) "Level ${o.level}" else o.activity.ifBlank{"Local profile"}, m.caption,
                                color = TextMuted)
                        }
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight,
                            null, tint = TextMuted,
                            modifier = Modifier.size(m.iconS))
                    }
                }
            }
        }

        if (isActiveProfile && onEditProfile != null) item {
            Box(Modifier.fillMaxWidth().height(m.buttonH)
                .clip(RoundedCornerShape(m.rS))
                .background(Amber)
                .sebPress(motion, onEditProfile),
                contentAlignment = Alignment.Center) {
                SebFitText(Settings.tr("Edit profile — photo, name, PIN",
                    "عدّل البروفايل — صورة، اسم، رقم سري"),
                    m.cardTitle, color = Color.Black,
                    fontWeight = FontWeight.SemiBold, maxLines = 1)
            }
        }

        if (isActiveProfile) item {
            Box(Modifier.fillMaxWidth().height(m.buttonH)
                .clip(RoundedCornerShape(m.rS))
                .background(Card)
                .sebPress(motion, onSettings),
                contentAlignment = Alignment.Center) {
                SebFitText(Settings.tr("Settings", "الإعدادات"), m.cardTitle, color = TextMain,
                    fontWeight = FontWeight.SemiBold)
            }
        }

        item { Spacer(Modifier.height(m.l)) }
    }
}

@Composable
private fun UserHero(u: SebUser, m: SebMetrics) {
    Box(Modifier.fillMaxWidth().height(m.userHeroH)
        .clip(RoundedCornerShape(m.rXl))
        .background(Card)) {
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(
            listOf(Color(u.accentArgb).copy(alpha = 0.22f),
                Card, Bg))))
        Column(Modifier.fillMaxSize().padding(m.l),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center) {
            SebAvatar(u, m.avatarL, m, ring = true)
            Spacer(Modifier.height(m.m))
            SebFitText(u.name, m.display, color = TextMain,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center)
            Spacer(Modifier.height(m.xs))
            SebFitText(if(u.level>0) "Level ${u.level} · ${u.films} films · ${u.books} books"
                else Settings.tr("Local profile", "بروفايل محلي"), m.body, color = TextMuted,
                textAlign = TextAlign.Center)
            if (u.activity.isNotBlank()) {
                Spacer(Modifier.height(m.xs))
                SebFitText(u.activity, m.label,
                    color = if (u.activity.startsWith("Active")) Amber
                    else TextMuted, textAlign = TextAlign.Center)
            }
        }
    }
}
