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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import kotlin.random.Random

/**
 * Filter, sort, random: three controls, one row, one shape each.
 *
 * The audit cut the six-chip strip down to these three. Everything the
 * six chips did still exists, one tap deeper, in the filter sheet - the
 * screen keeps only what has to be visible at a glance.
 *
 * The index is local: it reads the metadata already on the films, so
 * filtering costs nothing and needs no network. An item with no rating
 * never wins a rating sort and never passes "top rated"; it is not given
 * a made-up score to make the sort look tidy.
 */

data class SebFilterState(
    val genre: String? = null,
    val decade: Int? = null,
    val maxMinutes: Int? = null,
    val unwatchedOnly: Boolean = false,
    val topRatedOnly: Boolean = false,
) {
    val active: Boolean
        get() = genre != null || decade != null || maxMinutes != null ||
            unwatchedOnly || topRatedOnly
}

enum class SebSort(val label: String) {
    RECENT("Recently watched"),
    TITLE("A-Z"),
    RATING("Rating"),
    YEAR("Year"),
    LONGEST("Longest"),
}

fun sebApplyFilters(
    films: List<SebFilm>,
    filter: SebFilterState,
    sort: SebSort,
): List<SebFilm> {
    val kept = films.filter { f ->
        if (filter.genre != null && filter.genre !in f.genres) return@filter false
        if (filter.decade != null) {
            val y = f.year ?: return@filter false
            if (y / 10 * 10 != filter.decade) return@filter false
        }
        if (filter.maxMinutes != null) {
            val r = f.runtimeMin ?: return@filter false
            if (r > filter.maxMinutes) return@filter false
        }
        if (filter.unwatchedOnly && f.watchedCount > 0) return@filter false
        if (filter.topRatedOnly) {
            val r = f.rating?.toFloatOrNull() ?: return@filter false
            if (r < 7.0f) return@filter false
        }
        true
    }
    return when (sort) {
        SebSort.RECENT -> kept.sortedWith(
            compareByDescending<SebFilm> { it.lastPlayedAt }
                .thenByDescending { it.dateAdded })
        SebSort.TITLE -> kept.sortedBy { it.title.lowercase() }
        SebSort.RATING -> kept.sortedWith(
            compareByDescending<SebFilm> { it.rating?.toFloatOrNull() ?: -1f }
                .thenBy { it.title.lowercase() })
        SebSort.YEAR -> kept.sortedWith(
            compareByDescending<SebFilm> { it.year ?: 0 })
        SebSort.LONGEST -> kept.sortedWith(
            compareByDescending<SebFilm> { it.runtimeMin ?: 0 })
    }
}

/** Genres that actually exist in his library, alphabetical. */
fun sebGenres(films: List<SebFilm>): List<String> =
    films.flatMap { it.genres }.map { it.trim() }.filter { it.isNotEmpty() }
        .distinct().sorted()

/** Decades present, newest first. */
fun sebDecades(films: List<SebFilm>): List<Int> =
    films.mapNotNull { it.year }.map { it / 10 * 10 }.distinct().sortedDescending()

/**
 * Random: one pick from what is currently on screen (filter applied), so
 * it can never open something the filter hid. [seed] makes it stable
 * across recomposition and new on every tap.
 */
fun sebRandom(films: List<SebFilm>, seed: Int): SebFilm? {
    if (films.isEmpty()) return null
    return films[Random(seed).nextInt(films.size)]
}

/** One pill. Selected = amber fill, unselected = hairline. */
@Composable
fun SebPillButton(
    label: String,
    selected: Boolean,
    m: SebMetrics,
    motion: SebMotion,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier.height(m.chipH)
            .clip(RoundedCornerShape(m.chipH))
            .background(if (selected) Amber else Card)
            .border(m.hairline,
                if (selected) Amber else TextMuted.copy(alpha = 0.22f),
                RoundedCornerShape(m.chipH))
            .sebPress(motion, onClick)
            .padding(horizontal = m.m),
        contentAlignment = Alignment.Center,
    ) {
        Text(label,
            color = if (selected) SebSpec.OnAccent else TextMain,
            fontSize = m.label,
            fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
            maxLines = 1)
    }
}

/**
 * The control row: Filter, Sort, Random. Equal width, one gap, one
 * height - the only row of controls on the screen.
 */
@Composable
fun SebControlRow(
    filterActive: Boolean,
    sortLabel: String,
    m: SebMetrics,
    motion: SebMotion,
    onFilter: () -> Unit,
    onSort: () -> Unit,
    onRandom: () -> Unit,
) {
    EqualRow(
        count = 3,
        gap = m.s,
        modifier = Modifier.fillMaxWidth().padding(horizontal = m.m),
    ) { index, cell ->
        when (index) {
            0 -> SebPillButton(
                label = if (filterActive) "Filter \u2022" else "Filter",
                selected = filterActive, m = m, motion = motion,
                onClick = onFilter, modifier = cell)
            1 -> SebPillButton(
                label = sortLabel, selected = false, m = m, motion = motion,
                onClick = onSort, modifier = cell)
            else -> SebPillButton(
                label = "Random", selected = false, m = m, motion = motion,
                onClick = onRandom, modifier = cell)
        }
    }
}

/**
 * A grid of pills, [perRow] to a row.
 *
 * Compose's stable foundation has no flow layout, and a horizontal
 * scroller would hide chips. Chips are short here, so fixed rows are
 * exact: no clipping, no hidden scroll, no measurement guesswork.
 */
@Composable
fun SebChipGrid(
    labels: List<String>,
    isSelected: (String) -> Boolean,
    onPick: (String) -> Unit,
    m: SebMetrics,
    motion: SebMotion,
    perRow: Int = 3,
) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(m.s)) {
        labels.chunked(perRow).forEach { row ->
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(m.s),
            ) {
                row.forEach { label ->
                    SebPillButton(
                        label = label,
                        selected = isSelected(label),
                        m = m, motion = motion,
                        onClick = { onPick(label) },
                        modifier = Modifier.weight(1f),
                    )
                }
                repeat(perRow - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

/** The filter sheet's body. Lives inside SebSheet. */
@Composable
fun SebFilterSheetBody(
    state: SebFilterState,
    genres: List<String>,
    decades: List<Int>,
    m: SebMetrics,
    motion: SebMotion,
    onChange: (SebFilterState) -> Unit,
    onClose: () -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Filter", color = TextMain, fontSize = m.section,
                fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            Text("Reset", color = TextMuted, fontSize = m.micro,
                modifier = Modifier.sebPress(motion) {
                    onChange(SebFilterState()); onClose()
                })
        }
        Spacer(Modifier.height(m.m))
        if (genres.isNotEmpty()) {
            SebKicker("GENRE", m)
            Spacer(Modifier.height(m.s))
            SebChipGrid(
                labels = listOf("All") + genres.take(9),
                isSelected = { label ->
                    if (label == "All") state.genre == null else state.genre == label
                },
                onPick = { label ->
                    onChange(state.copy(genre = if (label == "All") null
                    else if (state.genre == label) null else label))
                },
                m = m, motion = motion,
            )
            Spacer(Modifier.height(m.m))
        }
        if (decades.isNotEmpty()) {
            SebKicker("DECADE", m)
            Spacer(Modifier.height(m.s))
            SebChipGrid(
                labels = decades.take(6).map { "${it}s" },
                isSelected = { label -> state.decade == label.dropLast(1).toIntOrNull() },
                onPick = { label ->
                    val d = label.dropLast(1).toIntOrNull()
                    onChange(state.copy(decade = if (state.decade == d) null else d))
                },
                m = m, motion = motion,
            )
            Spacer(Modifier.height(m.m))
        }
        SebKicker("DURATION", m)
        Spacer(Modifier.height(m.s))
        val durations = listOf("Any", "under 90", "under 2h", "under 3h")
        SebChipGrid(
            labels = durations,
            isSelected = { label ->
                val min = when (label) {
                    "under 90" -> 90; "under 2h" -> 120; "under 3h" -> 180; else -> null
                }
                state.maxMinutes == min
            },
            onPick = { label ->
                val min = when (label) {
                    "under 90" -> 90; "under 2h" -> 120; "under 3h" -> 180; else -> null
                }
                onChange(state.copy(maxMinutes = if (state.maxMinutes == min) null else min))
            },
            m = m, motion = motion,
        )
        Spacer(Modifier.height(m.m))
        SebChipGrid(
            labels = listOf("Unwatched", "Top rated"),
            isSelected = { label ->
                if (label == "Unwatched") state.unwatchedOnly else state.topRatedOnly
            },
            onPick = { label ->
                if (label == "Unwatched") onChange(state.copy(unwatchedOnly = !state.unwatchedOnly))
                else onChange(state.copy(topRatedOnly = !state.topRatedOnly))
            },
            m = m, motion = motion, perRow = 2,
        )
        Spacer(Modifier.height(m.l))
    }
}

/** The sort sheet's body. One option per row, the current one in amber. */
@Composable
fun SebSortSheetBody(
    current: SebSort,
    m: SebMetrics,
    motion: SebMotion,
    onPick: (SebSort) -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        Text("Sort", color = TextMain, fontSize = m.section,
            fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(m.m))
        SebSort.values().forEach { option ->
            Row(
                Modifier.fillMaxWidth().height(m.touch)
                    .clip(RoundedCornerShape(m.rS))
                    .sebPress(motion) { onPick(option) }
                    .padding(horizontal = m.s),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(option.label,
                    color = if (option == current) Amber else TextMain,
                    fontSize = m.label,
                    fontWeight = if (option == current) FontWeight.Medium else FontWeight.Normal,
                    modifier = Modifier.weight(1f), maxLines = 1)
                if (option == current) {
                    Text("\u2713", color = Amber, fontSize = m.label, maxLines = 1)
                }
            }
        }
        Spacer(Modifier.height(m.m))
    }
}
