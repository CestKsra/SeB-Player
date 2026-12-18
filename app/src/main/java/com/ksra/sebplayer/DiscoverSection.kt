package com.ksra.sebplayer

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap

/** One Discover row: a title and three posters, never a carousel. */
data class SebDiscoverRow(
    val title: String,
    val items: List<SebDiscoverItem>,
    val trailing: String? = null,
)

data class SebDiscoverItem(
    val id: String,
    val title: String,
    val art: ImageBitmap? = null,
)

/**
 * DISCOVER — for films and series only.
 *
 * Three posters per row, equal, no horizontal swipe (the approved
 * rule: nothing that needs a precise sideways drag on a 720-wide
 * screen). Rows are: Continue, New for you, Because you watched X,
 * Arabic, then the genres the library actually has.
 */
@Composable
fun DiscoverSection(
    rows: List<SebDiscoverRow>,
    motion: SebMotion,
    onOpen: (String) -> Unit,
    onMore: (String) -> Unit,
) {
    val m = rememberSebMetrics()
    Column(Modifier.fillMaxWidth()) {
        rows.forEachIndexed { r, row ->
            // Expanded chunks repeat the same title ("More to
            // explore" over every 3 posters): one header per
            // run of equal titles, not one per chunk.
            val showTitle = r == 0 || rows[r - 1].title != row.title
            if (r > 0) Spacer(Modifier.height(
                if (showTitle) m.l else m.s))
            if (showTitle) {
                SebSectionTitle(row.title, m, trailing = row.trailing,
                    onTrailing = { onMore(row.title) })
                Spacer(Modifier.height(m.s))
            }
          SebStagger(r, motion) {
            EqualRow(count = 3, gap = m.s) { i, cell ->
                // Three posters per row by contract; extra items
                // are the caller's next row, never silently cut
                // inside a cell.
                val item = row.items.take(3).getOrNull(i)
                if (item == null) {
                    Spacer(cell)
                } else {
                    SebStagger(i, motion) {
                        Column(cell.sebPress(motion) { onOpen(item.id) }) {
                            Box(
                                Modifier.fillMaxWidth()
                                    .aspectRatio(1f / 1.4f)
                                    .clip(RoundedCornerShape(m.rS))
                                    .background(Card),
                            ) {
                                Art(item.art, Modifier.fillMaxWidth()
                                    .aspectRatio(1f / 1.4f))
                            }
                            Spacer(Modifier.height(m.s))
                            SebFitText(item.title, m.caption,
                                color = TextMain, maxLines = 1)
                        }
                    }
                }
            }
          }
        }
    }
}
