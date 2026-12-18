package com.ksra.sebplayer

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * EDIT PROFILE — name, photo, PIN, colour. A sheet, not a page,
 * because it is three fields and a photo.
 *
 * The photo is picked and saved HERE (code140). Before, "Change
 * photo" closed this sheet and routed to the old EditProfile
 * screen, so in the new UI the button appeared to do nothing
 * useful and there was no preview to confirm a pick landed
 * (Tank: can't set profile photo). Now: OpenDocument picker ->
 * Avatar.saveForProfile copies into filesDir/avatars/<id>.jpg
 * immediately (picker grants die), preview refreshes in place,
 * and a failed pick says exactly why in the sheet.
 *
 * [onPickAvatar] is kept for call-site compatibility and is no
 * longer called; [onAvatarChanged] lets the host refresh its own
 * avatar copies. Name/PIN/colour still save via [onSave].
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun EditProfileSheet(
    name0: String,
    pin0: String,
    accent0: Int,
    accents: List<Int>,
    motion: SebMotion,
    onSave: (name: String, pin: String, accentArgb: Int) -> Unit,
    onPickAvatar: () -> Unit = {},
    onDismiss: () -> Unit,
    profileId: String? = null,
    onAvatarChanged: () -> Unit = {},
) {
    val m = rememberSebMetrics()
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val pid = profileId ?: Profile.activeId
    var name by remember { mutableStateOf(name0) }
    var pin by remember { mutableStateOf(pin0) }
    var accent by remember { mutableStateOf(accent0) }
    var photoTick by remember { mutableIntStateOf(0) }
    var photoBusy by remember { mutableStateOf(false) }
    var photoStatus by remember { mutableStateOf<String?>(null) }
    var photoFailed by remember { mutableStateOf(false) }

    // Keyed on the tick + global revision: a save here (or in the
    // old screen) re-reads the file instead of showing the stale
    // bitmap this sheet opened with.
    val photo = remember(photoTick, Avatar.revision, pid) {
        runCatching { Avatar.loadFor(ctx, pid) }.getOrNull()
    }

    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        photoBusy = true
        photoStatus = Settings.tr("Saving photo…", "بيحفظ الصورة…")
        photoFailed = false
        scope.launch {
            val why = withContext(Dispatchers.IO) {
                Avatar.saveForProfile(ctx, uri, pid) }
            photoBusy = false
            if (why == null) {
                photoTick++
                photoStatus = Settings.tr(
                    "Photo saved.", "اتحفظت الصورة.")
                photoFailed = false
                onAvatarChanged()
            } else {
                // Honest reason, in the sheet, wrapping — never a
                // silent no-op.
                photoStatus = why
                photoFailed = true
            }
        }
    }

    SebSheet(motion = motion, onDismiss = onDismiss) {
        // ---- Photo: preview + pick/remove, first thing seen ----
        Row(Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(m.dp(72f)).clip(CircleShape)
                    .background(Card)
                    .border(m.hairline * 2,
                        Amber.copy(alpha = 0.55f), CircleShape)
                    .sebPress(motion) {
                        if (!photoBusy)
                            picker.launch(arrayOf("image/*")) },
                contentAlignment = Alignment.Center,
            ) {
                if (photo != null) Image(photo.asImageBitmap(),
                    Settings.tr("Profile photo", "صورة البروفايل"),
                    Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop)
                else SebFitText(
                    name.take(1).uppercase().ifBlank { "S" },
                    m.title, color = Amber,
                    fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.width(m.m))
            Column(Modifier.weight(1f)) {
                SebFitText(Settings.tr("Profile photo",
                    "صورة البروفايل"), m.section, color = TextMain,
                    fontWeight = FontWeight.SemiBold, maxLines = 1)
                Spacer(Modifier.height(m.xs))
                SebFitText(
                    if (photo != null) Settings.tr(
                        "Tap the photo to change it.",
                        "دوس على الصورة عشان تغيّرها.")
                    else Settings.tr(
                        "No photo yet — tap to add one.",
                        "لسه مفيش صورة — دوس عشان تضيف واحدة."),
                    m.label, color = TextMuted, maxLines = 2)
                if (photo != null) {
                    Spacer(Modifier.height(m.s))
                    Box(
                        Modifier.clip(RoundedCornerShape(m.rS))
                            .background(Card)
                            .sebPress(motion) {
                                if (photoBusy) return@sebPress
                                scope.launch {
                                    val removed =
                                        withContext(Dispatchers.IO) {
                                            Avatar.removeForProfile(
                                                ctx, pid) }
                                    if (removed) {
                                        photoTick++
                                        photoStatus = Settings.tr(
                                            "Photo removed.",
                                            "اتشالت الصورة.")
                                        photoFailed = false
                                        onAvatarChanged()
                                    } else {
                                        photoStatus = Settings.tr(
                                            "Could not remove the photo.",
                                            "معرفناش نشيل الصورة.")
                                        photoFailed = true
                                    }
                                }
                            }
                            .padding(horizontal = m.m,
                                vertical = m.s),
                    ) {
                        SebFitText(Settings.tr("Remove photo",
                            "شيل الصورة"), m.body, color = TextMuted,
                            maxLines = 1)
                    }
                }
            }
        }
        photoStatus?.let { status ->
            Spacer(Modifier.height(m.s))
            SebFitText(status, m.label,
                color = if (photoFailed) Amber else TextMuted,
                maxLines = 3)
        }

        Spacer(Modifier.height(m.m))
        SebKicker(Settings.tr("Name", "الاسم"), m)
        Spacer(Modifier.height(m.s))
        Box(
            Modifier.fillMaxWidth().height(m.dp(68f))
                .clip(RoundedCornerShape(m.rM)).background(Card)
                .border(m.hairline, TextMuted.copy(alpha = 0.22f),
                    RoundedCornerShape(m.rM))
                .padding(horizontal = m.m),
            contentAlignment = Alignment.CenterStart,
        ) {
            BasicTextField(
                value = name,
                onValueChange = { name = it },
                singleLine = true,
                textStyle = TextStyle(color = TextMain, fontSize = m.section),
                cursorBrush = SolidColor(Amber),
                modifier = Modifier.fillMaxWidth(),
            )
        }

        Spacer(Modifier.height(m.m))
        SebKicker("PIN", m)
        Spacer(Modifier.height(m.s))
        Box(
            Modifier.fillMaxWidth().height(m.dp(68f))
                .clip(RoundedCornerShape(m.rM)).background(Card)
                .border(m.hairline, TextMuted.copy(alpha = 0.22f),
                    RoundedCornerShape(m.rM))
                .padding(horizontal = m.m),
            contentAlignment = Alignment.CenterStart,
        ) {
            BasicTextField(
                value = pin,
                onValueChange = { v ->
                    pin = v.filter { it.isDigit() }.take(4)
                },
                singleLine = true,
                textStyle = TextStyle(color = TextMain, fontSize = m.section),
                cursorBrush = SolidColor(Amber),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        Spacer(Modifier.height(m.xs))
        SebFitText(Settings.tr("4 digits to set or change. Empty keeps your current PIN.",
            "4 أرقام للتعيين أو التغيير. سيبه فاضي عشان الرقم الحالي يفضل."), m.label,
            color = TextMuted, maxLines = 2)

        Spacer(Modifier.height(m.m))
        SebKicker(Settings.tr("Colour", "اللون"), m)
        Spacer(Modifier.height(m.s))
        androidx.compose.foundation.layout.FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = androidx.compose.foundation.layout
                .Arrangement.spacedBy(m.s),
            verticalArrangement = androidx.compose.foundation.layout
                .Arrangement.spacedBy(m.s)) {
            accents.forEach { a ->
                Box(
                    Modifier.size(m.dp(56f)).clip(CircleShape)
                        .background(Color(a))
                        .border(
                            if (a == accent) m.dp(2f) else m.hairline,
                            if (a == accent) TextMain
                            else TextMuted.copy(alpha = 0.25f),
                            CircleShape)
                        .sebPress(motion) { accent = a },
                )
            }
        }

        Spacer(Modifier.height(m.m))
        Row(Modifier.fillMaxWidth(),
            horizontalArrangement = androidx.compose.foundation.layout
                .Arrangement.spacedBy(m.s)) {
            Box(
                Modifier.weight(1f).height(m.dp(64f))
                    .clip(RoundedCornerShape(m.rS)).background(Card)
                    .sebPress(motion) {
                        if (!photoBusy)
                            picker.launch(arrayOf("image/*")) },
                contentAlignment = Alignment.Center,
            ) {
                SebFitText(
                    if (photoBusy) Settings.tr("Saving…", "بيحفظ…")
                    else Settings.tr("Change photo", "غيّر الصورة"),
                    m.body, color = TextMain,
                    textAlign = TextAlign.Center, maxLines = 1)
            }
            Box(
                Modifier.weight(1f).height(m.dp(64f))
                    .clip(RoundedCornerShape(m.rS)).background(Amber)
                    .sebPress(motion) { onSave(name.trim(), pin, accent) },
                contentAlignment = Alignment.Center,
            ) {
                SebFitText(Settings.tr("Save", "حفظ"), m.cardTitle, color = Color.Black,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center, maxLines = 1)
            }
        }
        Spacer(Modifier.height(m.s))
    }
}
