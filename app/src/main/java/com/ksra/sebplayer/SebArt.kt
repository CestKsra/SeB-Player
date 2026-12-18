package com.ksra.sebplayer

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The ONLY way a new screen gets a poster.
 *
 * Same source the old cards used (Poster disk cache, then the
 * MediaProvider through GatedThumbLoader), so nothing new is
 * downloaded and nothing already cached is fetched twice.
 * Returns null while loading: Art() draws the placeholder then.
 */
@Composable
fun rememberSebArt(
    ctx: Context,
    type: String,          // "movie" / "series"
    title: String,
    year: Int?,
    /** Bump after Poster.prefetch so the disk cache is re-read. */
    revision: Int = 0,
): ImageBitmap? {
    val art by produceState<ImageBitmap?>(
        initialValue = null, ctx, type, title, year, revision,
    ) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                Poster.cached(ctx.applicationContext, type, title, year)
                    ?.asImageBitmap()
            }.getOrNull()
        }
    }
    return art
}
