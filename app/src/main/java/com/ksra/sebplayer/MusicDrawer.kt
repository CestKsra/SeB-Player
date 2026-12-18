package com.ksra.sebplayer

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Bedtime
import androidx.compose.material.icons.outlined.LightMode
import androidx.compose.material.icons.outlined.CreditCard
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.PersonOutline
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.List
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * The Music drawer, opened from the three-line button on the right.
 *
 * Account sheet: avatar and name at the top,
 * then the rows in his order, then the version at the bottom. Every row
 * is real: Local files opens the indexed audio on the device,
 * Downloads opens the download sheet the mode already has, and the rest
 * route to screens that exist.
 */
@Composable
fun MusicDrawer(
    open: Boolean,
    onDismiss: () -> Unit,
    onLocalFiles: () -> Unit,
    onDownloads: () -> Unit,
    onStorage: () -> Unit,
    onSettings: () -> Unit,
    onAudioQuality: () -> Unit,
    onEqualizer: () -> Unit,
    onSleepTimer: () -> Unit,
    onProfile: () -> Unit,
    onAccount: () -> Unit,
    onAbout: () -> Unit,
    onStats: () -> Unit = {}, // kept for call-site compat; no drawer row in reference
    localFilesCount: String,
    downloadsCount: String,
    storageSize: String,
    qualityLabel: String,
    sleepLabel: String,
    userName: String,
) {
  Box(Modifier.fillMaxSize()) {
    AnimatedVisibility(
        visible = open,
        enter = fadeIn(tween(Motion.ms(160))),
        exit = fadeOut(tween(Motion.ms(140))),
    ) {
        Box(
            Modifier.fillMaxSize()
                .background(Color.Black.copy(alpha = 0.55f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss,
                )
        )
    }
    AnimatedVisibility(
        visible = open,
        modifier = Modifier.align(Alignment.CenterEnd),
        enter = slideInHorizontally(
            animationSpec = tween(Motion.ms(300)),
            initialOffsetX = { it },
        ) + fadeIn(tween(Motion.ms(200))),
        exit = slideOutHorizontally(
            animationSpec = tween(Motion.ms(240)),
            targetOffsetX = { it },
        ) + fadeOut(tween(Motion.ms(160))),
    ) {
        val w = minOf(320f, LocalConfiguration.current.screenWidthDp * 0.78f).dp
        Column(
            Modifier.width(w).fillMaxHeight()
                .clip(RoundedCornerShape(topStart = 24.dp, bottomStart = 24.dp))
                .background(SebSpec.MenuTop)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                )
                .statusBarsPadding().navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 22.dp),
        ) {
          Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()),
          ) {
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                    .sebModePress(onProfile),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // Real profile photo when one is set; initials on
                // amber only as the fallback (panel 3 F10).
                val avatarBmp = remember(Profile.activeId, open) {
                    Avatar.load(Profile.avatarFile()) }
                Box(
                    Modifier.size(60.dp).clip(CircleShape).background(Amber),
                    contentAlignment = Alignment.Center,
                ) {
                    if (avatarBmp != null) {
                        androidx.compose.foundation.Image(
                            bitmap = avatarBmp.asImageBitmap(),
                            contentDescription = userName,
                            contentScale =
                                androidx.compose.ui.layout.ContentScale.Crop,
                            modifier = Modifier.fillMaxSize())
                    } else Text(
                        text = initials(userName),
                        color = SebSpec.OnAccent,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = userName,
                        color = TextMain,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(Settings.tr("View profile", "عرض الملف الشخصي"),
                        color = TextMuted, fontSize = 14.sp,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Spacer(Modifier.height(10.dp))
            DrawerDivider()
            DrawerRow(Icons.Outlined.Folder,
                Settings.tr("Local files", "الملفات المحلية"),
                localFilesCount, onLocalFiles)
            DrawerRow(Icons.Outlined.Download,
                Settings.tr("Downloads", "التنزيلات"),
                downloadsCount, onDownloads)
            DrawerRow(Icons.Outlined.List,
                Settings.tr("Storage", "التخزين"), storageSize, onStorage)
            DrawerDivider()
            DrawerRow(Icons.Outlined.LightMode,
                Settings.tr("Settings", "الإعدادات"), "", onSettings)
            // Reference rows/icons exactly (sheet 3): waveform =
            // Audio quality, sliders = Equalizer, crescent = Sleep
            // timer, person = Profile, card = Account, (i) = About.
            // No Listening-stats row and no header chevron: neither
            // is in the reference (trial 22123).
            DrawerRow(Icons.Outlined.GraphicEq,
                Settings.tr("Audio quality", "جودة الصوت"),
                qualityLabel, onAudioQuality)
            DrawerRow(Icons.Outlined.Tune,
                Settings.tr("Equalizer", "المعادل"), "", onEqualizer)
            DrawerRow(Icons.Outlined.Bedtime,
                Settings.tr("Sleep timer", "مؤقت النوم"),
                sleepLabel, onSleepTimer)
            DrawerDivider()
            DrawerRow(Icons.Outlined.PersonOutline,
                Settings.tr("Profile", "الملف الشخصي"), "", onProfile)
            DrawerRow(Icons.Outlined.CreditCard,
                Settings.tr("Account", "الحساب"), "", onAccount)
            DrawerRow(Icons.Outlined.Info,
                Settings.tr("About", "حول التطبيق"), "", onAbout)
          }
            // Version footer pinned to the bottom, real versionName.
            Spacer(Modifier.height(14.dp))
            Text(
                text = "SeB Player · " + appVersionLabel(androidx.compose.ui.platform.LocalContext.current),
                color = SebSpec.TextMicro,
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
  }
}

@Composable
private fun DrawerRow(
    icon: ImageVector,
    label: String,
    value: String,
    onClick: () -> Unit,
) {
    Row(
        // Press dip like every other row (was a bare clickable
        // with no feedback at all).
        Modifier.fillMaxWidth().height(56.dp)
            .clip(RoundedCornerShape(14.dp))
            .sebModePress(onClick)
            .padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = TextMain.copy(alpha = 0.86f),
            modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(16.dp))
        Text(
            text = label,
            color = TextMain,
            fontSize = 17.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (value.isNotBlank()) {
            Spacer(Modifier.width(10.dp))
            Text(value, color = TextMuted, fontSize = 14.sp, maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 130.dp))
        }
    }
}

@Composable
private fun DrawerDivider() {
    Box(
        Modifier.fillMaxWidth().padding(vertical = 8.dp).height(1.dp)
            .background(SebSpec.Hairline)
    )
}

/** "Shehab Emam" -> "SE". Never more than two letters. */
fun initials(name: String): String {
    val parts = name.trim().split(" ").filter { it.isNotBlank() }
    return when {
        parts.isEmpty() -> "?"
        parts.size == 1 -> parts[0].take(1).uppercase()
        else -> (parts[0].take(1) + parts[1].take(1)).uppercase()
    }
}

/** Version line at the bottom of the drawer: the installed
 *  package's real versionName, never a stale constant. */
fun appVersionLabel(ctx: android.content.Context): String = runCatching {
    ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: ""
}.getOrDefault("")
