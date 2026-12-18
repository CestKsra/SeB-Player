package com.ksra.sebplayer

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.unit.dp

/**
 * Photo looks, the way a phone gallery means them: a colour recipe plus
 * an intensity, and a few optional effects on top.
 *
 * Every look is a ColorMatrix, so it costs nothing at draw time and works
 * on any Compose Image without decoding the bitmap again. The intensity
 * blends between the identity matrix and the look's matrix, which is what
 * makes the slider in the render behave like a real one instead of
 * switching between presets.
 */
data class PhotoLook(
    val id: String,
    val label: String,
    /** Row-major 4x5 colour matrix. */
    val matrix: FloatArray,
)

/** Identity: the photo untouched. */
private val Identity = floatArrayOf(
    1f, 0f, 0f, 0f, 0f,
    0f, 1f, 0f, 0f, 0f,
    0f, 0f, 1f, 0f, 0f,
    0f, 0f, 0f, 1f, 0f,
)

object PhotoLooks {

    /** The seven in the render's look strip, in its order. */
    val all: List<PhotoLook> = listOf(
        PhotoLook("orig", "أصلي", Identity),
        // Warm: lift red, hold green, pull blue.
        PhotoLook("warm", "دافئ", floatArrayOf(
            1.14f, 0.03f, 0f, 0f, 10f,
            0.02f, 1.04f, 0f, 0f, 2f,
            0f, 0f, 0.88f, 0f, -6f,
            0f, 0f, 0f, 1f, 0f)),
        // Film: slight lift in the shadows, softer contrast, a little warmth.
        PhotoLook("film", "فيلم", floatArrayOf(
            1.05f, 0.02f, 0.02f, 0f, 6f,
            0.02f, 1.00f, 0.02f, 0f, 6f,
            0.02f, 0.02f, 0.95f, 0f, 8f,
            0f, 0f, 0f, 1f, 0f)),
        // Cool: pull red, lift blue.
        PhotoLook("cool", "بارد", floatArrayOf(
            0.90f, 0f, 0.04f, 0f, -4f,
            0f, 1.00f, 0.04f, 0f, 0f,
            0.02f, 0f, 1.16f, 0f, 8f,
            0f, 0f, 0f, 1f, 0f)),
        // Black and white: luminance weights, slightly contrasty.
        PhotoLook("bw", "أبيض وأسود", floatArrayOf(
            0.36f, 0.60f, 0.10f, 0f, -6f,
            0.36f, 0.60f, 0.10f, 0f, -6f,
            0.36f, 0.60f, 0.10f, 0f, -6f,
            0f, 0f, 0f, 1f, 0f)),
        // Faded: lifted blacks, desaturated, low contrast.
        PhotoLook("fade", "باهت", floatArrayOf(
            0.82f, 0.10f, 0.06f, 0f, 26f,
            0.08f, 0.84f, 0.06f, 0f, 24f,
            0.06f, 0.10f, 0.80f, 0f, 22f,
            0f, 0f, 0f, 1f, 0f)),
        // Grey: monochrome with a cooler cast.
        PhotoLook("grey", "رمادي", floatArrayOf(
            0.33f, 0.55f, 0.14f, 0f, 2f,
            0.33f, 0.56f, 0.13f, 0f, 4f,
            0.33f, 0.57f, 0.14f, 0f, 8f,
            0f, 0f, 0f, 1f, 0f)),
    )

    fun byId(id: String): PhotoLook = all.firstOrNull { it.id == id } ?: all.first()

    /**
     * The matrix for a look at an intensity: 0 = untouched, 1 = the full
     * look. Linear blend per coefficient, which is exactly what the
     * slider promises.
     */
    fun matrix(look: PhotoLook, intensity: Float): ColorMatrix {
        val t = intensity.coerceIn(0f, 1f)
        val out = FloatArray(20)
        for (i in 0 until 20) {
            out[i] = Identity[i] + (look.matrix[i] - Identity[i]) * t
        }
        return ColorMatrix(out)
    }

    /**
     * Look + the four adjustment sliders as one matrix, so the hero
     * preview and the saved file are the same recipe. Brightness is an
     * offset, contrast a scale about mid-grey, warmth shifts red/blue.
     * Sharpness is spatial, not colour: it is baked at save time only.
     */
    fun matrix(state: PhotoEditState): ColorMatrix {
        val base = matrix(byId(state.lookId), state.intensity).values
        val c = 1f + state.contrast / 100f * 0.6f
        val b = state.brightness / 100f * 60f + (1f - c) * 127.5f
        val w = state.warmth / 100f * 24f
        val out = FloatArray(20)
        for (r in 0 until 3) {
            for (col in 0 until 4) out[r * 5 + col] = base[r * 5 + col] * c
            out[r * 5 + 4] = base[r * 5 + 4] * c + b
        }
        out[4] += w
        out[14] -= w
        for (i in 15 until 20) out[i] = base[i]
        return ColorMatrix(out)
    }
}

/** The four effects under the look strip, each independently on or off. */
enum class PhotoEffect(val label: String) {
    GRAIN("حبيبات"),
    VIGNETTE("فينييت"),
    BLUR("ضباب"),
    GLOW("توهج"),
}

/**
 * Draws the effects over an image. Kept as an overlay rather than baked
 * into the bitmap so toggling one costs a recomposition, not a re-encode.
 */
@Composable
fun PhotoEffectOverlay(
    effects: Set<PhotoEffect>,
    modifier: Modifier = Modifier,
) {
    Box(modifier.fillMaxSize()) {
        if (PhotoEffect.BLUR in effects) {
            Box(
                Modifier.fillMaxSize().blur(3.dp)
                    .background(Color.White.copy(alpha = 0.001f))
            )
        }
        if (PhotoEffect.GLOW in effects) {
            Box(
                Modifier.fillMaxSize().background(
                    Brush.radialGradient(
                        0f to Color.White.copy(alpha = 0.16f),
                        0.55f to Color.White.copy(alpha = 0.04f),
                        1f to Color.Transparent,
                    )
                )
            )
        }
        if (PhotoEffect.VIGNETTE in effects) {
            Box(
                Modifier.fillMaxSize().background(
                    Brush.radialGradient(
                        0.55f to Color.Transparent,
                        1f to Color.Black.copy(alpha = 0.42f),
                    )
                )
            )
        }
        if (PhotoEffect.GRAIN in effects) {
            // A deterministic dot pattern: no bitmap, no per-frame cost.
            androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
                val step = 3f
                var y = 0f
                var i = 0
                while (y < size.height) {
                    var x = (i % 2) * 1.5f
                    while (x < size.width) {
                        val a = 0.045f + ((i * 37) % 11) * 0.004f
                        drawCircle(
                            color = Color.White.copy(alpha = a),
                            radius = 0.9f, center = androidx.compose.ui.geometry.Offset(x, y),
                        )
                        x += step
                    }
                    y += step
                    i++
                }
            }
        }
    }
}
