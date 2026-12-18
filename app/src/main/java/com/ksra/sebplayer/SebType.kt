package com.ksra.sebplayer

import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * The app's one type scale and layout grid.
 *
 * Why this file exists: every screen was designed on a 720 px canvas and
 * then written at 1x, so on a 360 dp phone the text came out at half the
 * size it was designed at. That is the whole reason everything felt
 * small. The numbers below are the design values at 2x density, which is
 * what sp means on the phone: 40 px on the canvas is 20 sp in code.
 *
 * Nothing else may declare a font size for app text. A screen that needs
 * a new size adds it here, so one change moves the whole app.
 */
object SebType {
    // ---- type scale (design px @2x = sp) -------------------------------
    /** Screen title: "الملفات", "Music", "Books". 40 px. */
    val screenTitle = 20.sp
    /** Section and card title: rail headers, card names. 38 px. */
    val sectionTitle = 19.sp
    /** Body copy and card names in a list. 28 px. */
    val body = 14.sp
    /** Labels: buttons, chips, tab cells. 24 px. */
    val label = 12.sp
    /** Captions and meta: size, date, count. 22 px. */
    val caption = 11.sp
    /** Display numbers: the storage hero, big counters. 56 px. */
    val display = 28.sp

    // ---- ready TextStyles, so a screen never invents weights ----------
    val ScreenTitle = TextStyle(
        fontSize = screenTitle, fontWeight = FontWeight.SemiBold,
        letterSpacing = (-0.2).sp)
    val SectionTitle = TextStyle(
        fontSize = sectionTitle, fontWeight = FontWeight.SemiBold,
        letterSpacing = (-0.1).sp)
    val Body = TextStyle(fontSize = body, fontWeight = FontWeight.Normal)
    val BodyStrong = TextStyle(fontSize = body, fontWeight = FontWeight.Medium)
    val Label = TextStyle(fontSize = label, fontWeight = FontWeight.Medium)
    val Caption = TextStyle(fontSize = caption, fontWeight = FontWeight.Normal)
    val Display = TextStyle(
        fontSize = display, fontWeight = FontWeight.SemiBold,
        letterSpacing = (-0.6).sp)

    // ---- layout grid ---------------------------------------------------
    /** Screen margin: 32 design px = 16 dp. */
    val margin = 16.dp
    /** Gutter between two cards: 16 design px = 8 dp. */
    val gutter = 8.dp
    /** Card width in a two-per-row grid: 320 design px = 160 dp. */
    val cardWidth = 160.dp
    /** Thumbnail height inside a card: 180 design px = 90 dp. */
    val thumbHeight = 90.dp
    /** Rail card, slightly wider so a title fits on one line. */
    val railCardWidth = 168.dp
    /** Bottom bar height. */
    val barHeight = 64.dp
    /** Header control size (the Home and menu circles). */
    val control = 48.dp
    /** Card corner. One radius for every card in the app. */
    val cardRadius: androidx.compose.ui.unit.Dp
        get() = (18f * Settings.shapeFactor).dp
    /** Hairline. */
    val hairline = 1.dp
}

/**
 * Section accents. The Files rails colour their count chip and their
 * progress segment with these; the app's one accent (Amber) stays the
 * only colour used for actions.
 */
object SebSectionAccent {
    val video: androidx.compose.ui.graphics.Color get() = Settings.accent
    val documents = androidx.compose.ui.graphics.Color(0xFF5B84D6)
    val audio = androidx.compose.ui.graphics.Color(0xFF9B7BE0)
    val apps = androidx.compose.ui.graphics.Color(0xFF63B27A)
    val images = androidx.compose.ui.graphics.Color(0xFFD98A6A)
    val archive = androidx.compose.ui.graphics.Color(0xFF8A8F98)
}
