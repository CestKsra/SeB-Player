package com.ksra.sebplayer

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.BugReport
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.MailOutline
import androidx.compose.material.icons.outlined.PeopleOutline
import androidx.compose.material.icons.outlined.School
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.SportsEsports
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight

/** One row in the You sheet. */
data class YouAction(
    val id: String,
    val title: String,
    val detail: String = "",
    val badge: String? = null,      // "3" on Downloads, "Locked" on Vault
)

private fun youIcon(id: String): ImageVector = when (id) {
    "users" -> Icons.Outlined.PeopleOutline
    "vault" -> Icons.Outlined.Lock
    "downloads" -> Icons.Outlined.Download
    "arcade" -> Icons.Outlined.SportsEsports
    "tutorials" -> Icons.Outlined.School
    "settings" -> Icons.Outlined.Settings
    "contact" -> Icons.Outlined.MailOutline
    "about" -> Icons.Outlined.Info
    "edit" -> Icons.Outlined.Edit
    "diagnostics" -> Icons.Outlined.BugReport
    else -> Icons.Outlined.Info
}

/**
 * YOU — the sheet behind the avatar.
 *
 * Full redesign (Shehab trial 2026-12-16): the old sheet was a
 * plain text list with huge empty gaps, no icons, and "Switch"
 * clipped at the edge. Now: a profile header card with a solid,
 * always-visible Switch pill, then grouped rows (YOURS / APP) in
 * one card per group — icon tile, title over detail, badge pill,
 * chevron. Every count is real (passed in by the caller).
 */
@Composable
fun YouSheet(
    name: String,
    subtitle: String,           // "2 profiles · this phone"
    avatar: ImageBitmap?,
    actions: List<YouAction>,
    /** Profile id whose on-disk photo should win over the handed
     *  bitmap and refresh on Avatar.revision (photo just changed
     *  in Edit profile). Null = legacy handed-bitmap behaviour. */
    profileId: String? = null,
    motion: SebMotion,
    onAction: (String) -> Unit,
    onSwitchProfile: () -> Unit,
    onDismiss: () -> Unit,
) {
    val m = rememberSebMetrics()
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val shownAvatar = androidx.compose.runtime.remember(
        profileId, Avatar.revision, avatar) {
        profileId?.let { id ->
            runCatching { Avatar.loadFor(ctx, id) }.getOrNull()
                ?.asImageBitmap() } ?: avatar
    }
    SebSheet(motion = motion, onDismiss = onDismiss) {

        // ---- Who you are -------------------------------------------
        Row(
            Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(m.rL))
                .background(Card)
                .border(m.hairline, GoldBorder, RoundedCornerShape(m.rL))
                .padding(m.m),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(m.dp(72f)).clip(CircleShape)
                    .background(Bg)
                    .border(m.hairline, Amber.copy(alpha = 0.45f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                if (shownAvatar != null) {
                    Art(shownAvatar, Modifier.size(m.dp(72f)).clip(CircleShape))
                } else {
                    SebFitText(
                        name.take(1).uppercase().ifBlank { "S" }, m.display,
                        color = Amber, fontWeight = FontWeight.Bold)
                }
            }
            Spacer(Modifier.width(m.m))
            Column(Modifier.weight(1f)) {
                SebFitText(name, m.title, color = TextMain,
                    fontWeight = FontWeight.SemiBold, maxLines = 1)
                Spacer(Modifier.height(m.xs))
                SebFitText(subtitle, m.label, color = TextMuted,
                    maxLines = 1)
            }
            Spacer(Modifier.width(m.s))
            // Solid pill: never clipped, never mistaken for a label.
            Row(
                Modifier.clip(RoundedCornerShape(m.dp(999f)))
                    .background(Amber)
                    .sebPress(motion, onSwitchProfile)
                    .padding(horizontal = m.dp(18f), vertical = m.dp(12f)),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Outlined.SwapHoriz, null, tint = Bg,
                    modifier = Modifier.size(m.dp(19f)))
                Spacer(Modifier.width(m.dp(6f)))
                SebFitText(Settings.tr("Switch", "بدّل"), m.body, color = Bg,
                    fontWeight = FontWeight.Bold, maxLines = 1)
            }
        }

        // ---- Grouped rows ------------------------------------------
        val yours = actions.filter {
            it.id in setOf("users", "vault", "downloads", "arcade", "edit") }
        val app = actions.filter { it !in yours }
        var stagger = 0
        listOf("YOURS" to yours, "APP" to app).forEach { (label, rows) ->
            if (rows.isEmpty()) return@forEach
            Spacer(Modifier.height(m.l))
            SebFitText(Settings.tr(label, if (label == "YOURS") "بتاعك" else "التطبيق"),
                m.micro, color = TextMuted,
                fontWeight = FontWeight.Bold, maxLines = 1,
                modifier = Modifier.padding(start = m.xs))
            Spacer(Modifier.height(m.s))
            Column(
                Modifier.fillMaxWidth()
                    .clip(RoundedCornerShape(m.rL))
                    .background(Card)
                    .border(m.hairline, GoldBorder, RoundedCornerShape(m.rL))
                    .padding(vertical = m.xs),
            ) {
                rows.forEachIndexed { i, a ->
                    if (i > 0) Box(
                        Modifier.fillMaxWidth()
                            .padding(start = m.dp(72f), end = m.m)
                            .height(m.hairline)
                            .background(TextMuted.copy(alpha = 0.14f)))
                    SebStagger(stagger++, motion) {
                        Row(
                            Modifier.fillMaxWidth()
                                .sebPress(motion) { onAction(a.id) }
                                .padding(horizontal = m.m, vertical = m.dp(14f)),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                Modifier.size(m.dp(48f))
                                    .clip(RoundedCornerShape(m.rS))
                                    .background(Amber.copy(alpha = 0.13f)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(youIcon(a.id), null, tint = Amber,
                                    modifier = Modifier.size(m.dp(24f)))
                            }
                            Spacer(Modifier.width(m.m))
                            Column(Modifier.weight(1f)) {
                                SebFitText(a.title, m.section, color = TextMain,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1)
                                if (a.detail.isNotBlank()) {
                                    Spacer(Modifier.height(m.dp(2f)))
                                    SebFitText(a.detail, m.label,
                                        color = TextMuted, maxLines = 1)
                                }
                            }
                            if (a.badge != null) {
                                Spacer(Modifier.width(m.s))
                                Box(
                                    Modifier.clip(RoundedCornerShape(m.dp(999f)))
                                        .background(Amber.copy(alpha = 0.16f))
                                        .padding(horizontal = m.dp(9f),
                                            vertical = m.dp(4f)),
                                ) {
                                    SebFitText(a.badge, m.caption,
                                        color = Amber,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1)
                                }
                            }
                            Spacer(Modifier.width(m.dp(6f)))
                            Icon(
                                Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                                null, tint = TextMuted,
                                modifier = Modifier.size(m.dp(20f)))
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(m.m))
    }
}

/** The rows, in one place, with real counts from the caller. */
fun youActions(
    downloads: Int,
    vaultLocked: Boolean,
    profiles: Int = 1,
    games: Int = 0,
    tutorialsDone: Int = 0,
    tutorialsTotal: Int = 0,
    version: String = "",
): List<YouAction> = listOf(
    YouAction("users", Settings.tr("Users", "المستخدمين"),
        if (profiles == 1) Settings.tr("1 profile on this phone", "بروفايل واحد على الموبايل ده")
        else Settings.tr("$profiles profiles on this phone", "$profiles بروفايلات على الموبايل ده")),
    YouAction("vault", Settings.tr("Vault", "الخزنة"),
        Settings.tr("Private files, PIN protected", "ملفات خاصة، محمية برقم سري"),
        badge = if (vaultLocked) Settings.tr("Locked", "مقفولة") else null),
    YouAction("downloads", Settings.tr("Downloads", "التحميلات"),
        if (downloads > 0) Settings.tr("Downloading now", "بيتحمّل دلوقتي")
        else Settings.tr("Nothing downloading", "مفيش تحميل شغال"),
        badge = if (downloads > 0) downloads.toString() else null),
    YouAction("arcade", Settings.tr("Arcade", "الألعاب"),
        if (games > 0) Settings.tr("$games offline games", "$games لعبة أوفلاين")
        else Settings.tr("Offline games", "ألعاب أوفلاين")),
    YouAction("edit", Settings.tr("Edit profile", "عدّل البروفايل"),
        Settings.tr("Name, photo, colour, PIN", "الاسم، الصورة، اللون، الرقم السري")),
    YouAction("tutorials", Settings.tr("Tutorials", "الشروحات"),
        if (tutorialsTotal > 0)
            Settings.tr("$tutorialsDone of $tutorialsTotal done", "$tutorialsDone من $tutorialsTotal خلصوا")
        else Settings.tr("How SeB works", "إزاي SeB بيشتغل")),
    YouAction("settings", Settings.tr("Settings", "الإعدادات"),
        Settings.tr("8 sections", "8 أقسام")),
    YouAction("contact", Settings.tr("Contact", "تواصل"),
        Settings.tr("Server & support", "السيرفر والدعم")),
    YouAction("diagnostics",
        Settings.tr("Problem diagnostics", "تشخيص المشاكل"),
        Settings.tr("Check every system — films, music, books, downloads…",
            "افحص كل نظام — أفلام، أغاني، كتب، تحميلات…")),
    YouAction("about", Settings.tr("About", "حول"),
        if (version.isNotBlank())
            Settings.tr("Version $version · updates", "إصدار $version · التحديثات")
        else Settings.tr("Version & updates", "الإصدار والتحديثات")),
)
