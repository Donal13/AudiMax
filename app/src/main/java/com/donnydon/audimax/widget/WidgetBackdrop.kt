package com.donnydon.audimax.widget

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.os.Build
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.blue
import androidx.core.graphics.createBitmap
import androidx.core.graphics.green
import androidx.core.graphics.red
import androidx.core.graphics.scale
import com.donnydon.audimax.ui.components.mainColor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/** A cover made ready to put white text and buttons on. */
internal class WidgetBackdrop private constructor(
    val path: String,
    private val sharp: Bitmap,
    /** For small widgets, where the title would run right across the words most covers have on them. */
    private val blurred: Bitmap,
    /** A very dark tone of the cover's main colour, to darken it with. */
    val shade: Int,
    /** From 0 (black) to 1 (white), on average. */
    private val brightness: Float,
) {
    companion object {
        /** AudiMax's own colour, for books without a cover. The same as in widget_no_cover.xml. */
        private const val OWN_COLOR = 0xFF006A62.toInt()
        const val OWN_SHADE = 0xFF06302C.toInt()

        const val CORNER_DP = 24

        /** Of the picture sent to the home screen, which limits how much memory widgets may use. */
        private const val MAX_PX = 720
        private const val BLURRED_PX = 120
        private const val BLUR_RADIUS = 5
        private const val BLUR_PASSES = 3

        /** The last one, as the widget is redrawn often and the book rarely changes. */
        @Volatile private var last: WidgetBackdrop? = null

        suspend fun load(path: String?): WidgetBackdrop? {
            if (path == null) return null
            last?.takeIf { it.path == path }?.let { return it }
            val sharp = WidgetArt.load(path, MAX_PX) ?: return null
            return withContext(Dispatchers.Default) {
                val pixels = blur(sharp)
                WidgetBackdrop(
                    path = path,
                    sharp = sharp,
                    blurred = Bitmap.createBitmap(pixels, BLURRED_PX, BLURRED_PX, Bitmap.Config.ARGB_8888),
                    shade = mainColor(sharp)?.let(::darken) ?: Color.BLACK,
                    brightness = pixels.map { Color.luminance(it) }.average().toFloat(),
                ).also { last = it }
            }
        }

        private fun darken(color: Int): Int {
            val hsl = FloatArray(3)
            ColorUtils.colorToHSL(color, hsl)
            hsl[1] = hsl[1].coerceAtMost(0.6f)
            hsl[2] = hsl[2].coerceAtMost(0.1f)
            return ColorUtils.HSLToColor(hsl)
        }

        /** The cover at [BLURRED_PX] square, blurred. Stretching it over the widget smooths it further. */
        private fun blur(bitmap: Bitmap): IntArray {
            var pixels = IntArray(BLURRED_PX * BLURRED_PX)
            // The middle square, or a tall cover would come out squashed.
            val side = minOf(bitmap.width, bitmap.height)
            Bitmap.createBitmap(bitmap, (bitmap.width - side) / 2, (bitmap.height - side) / 2, side, side)
                .scale(BLURRED_PX, BLURRED_PX)
                .getPixels(pixels, 0, BLURRED_PX, 0, 0, BLURRED_PX, BLURRED_PX)
            repeat(BLUR_PASSES) { pixels = blurRows(blurRows(pixels)) }
            return pixels
        }

        /** Averages each pixel with its neighbours in the row, and turns rows into columns for the next time. */
        private fun blurRows(from: IntArray): IntArray {
            val to = IntArray(from.size)
            val count = 2 * BLUR_RADIUS + 1
            for (y in 0 until BLURRED_PX) for (x in 0 until BLURRED_PX) {
                var r = 0
                var g = 0
                var b = 0
                for (i in x - BLUR_RADIUS..x + BLUR_RADIUS) {
                    val c = from[y * BLURRED_PX + i.coerceIn(0, BLURRED_PX - 1)]
                    r += c.red
                    g += c.green
                    b += c.blue
                }
                to[x * BLURRED_PX + y] = Color.rgb(r / count, g / count, b / count)
            }
            return to
        }

        /**
         * The whole background of a widget of this size in dp: the cover, darkened enough to read
         * white text on (more for a bright one), or a gradient of AudiMax's own colour. It is one
         * picture so the listener's transparency applies evenly, and so it can bring its own round
         * corners before Android 12. On a card, the cover is clear for [clear] dp from the top.
         */
        fun draw(
            context: Context,
            cover: WidgetBackdrop?,
            layout: PlayerWidgetLayout,
            width: Float,
            height: Float,
            clear: Float,
        ): Bitmap {
            val scale = minOf(context.resources.displayMetrics.density, MAX_PX / maxOf(width, height))
            val w = (width * scale).roundToInt().coerceAtLeast(1)
            val h = (height * scale).roundToInt().coerceAtLeast(1)
            val bitmap = createBitmap(w, h)
            val canvas = Canvas(bitmap)
            if (cover == null) {
                val own = LinearGradient(0f, 0f, w.toFloat(), h.toFloat(), OWN_COLOR, OWN_SHADE, Shader.TileMode.CLAMP)
                canvas.drawPaint(Paint().apply { shader = own })
            } else {
                val small = layout == PlayerWidgetLayout.ROW || layout == PlayerWidgetLayout.STACK
                val art = if (small) cover.blurred else cover.sharp
                canvas.drawBitmap(art, middleOf(art, w, h), Rect(0, 0, w, h), Paint(Paint.FILTER_BITMAP_FLAG))
                val dim = when (layout) {
                    PlayerWidgetLayout.BUTTON -> 0.3f * cover.brightness
                    PlayerWidgetLayout.TOWER -> 0.5f + 0.2f * cover.brightness
                    PlayerWidgetLayout.CARD -> 0.15f * cover.brightness
                    else -> 0.4f + 0.36f * cover.brightness
                }
                canvas.drawColor(cover.shadeAt(dim))
                if (layout == PlayerWidgetLayout.CARD) {
                    canvas.drawPaint(Paint().apply { shader = cover.fade(h.toFloat(), clear / height) })
                }
            }
            return if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) rounded(bitmap, CORNER_DP * scale) else bitmap
        }

        /** The largest part from the middle of [art] with the proportions of [w] by [h]. */
        private fun middleOf(art: Bitmap, w: Int, h: Int): Rect {
            val fit = minOf(art.width.toFloat() / w, art.height.toFloat() / h)
            val x = ((art.width - w * fit) / 2).roundToInt()
            val y = ((art.height - h * fit) / 2).roundToInt()
            return Rect(x, y, art.width - x, art.height - y)
        }

        private fun rounded(bitmap: Bitmap, radius: Float): Bitmap {
            val result = createBitmap(bitmap.width, bitmap.height)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
            }
            Canvas(result).drawRoundRect(RectF(0f, 0f, bitmap.width.toFloat(), bitmap.height.toFloat()), radius, radius, paint)
            return result
        }
    }

    private fun shadeAt(alpha: Float): Int = ColorUtils.setAlphaComponent(shade, (alpha * 255).roundToInt())

    /** Clear at the top and nearly solid behind the text and buttons, which start at [textTop] (0 to 1). */
    private fun fade(height: Float, textTop: Float): Shader {
        val top = textTop.coerceIn(0.02f, 0.9f)
        return LinearGradient(
            0f, 0f, 0f, height,
            intArrayOf(shadeAt(0f), shadeAt(0.1f), shadeAt(0.72f), shadeAt(0.88f), shadeAt(0.96f)),
            floatArrayOf(0f, top * 0.45f, top, top + (1 - top) * 0.35f, 1f),
            Shader.TileMode.CLAMP,
        )
    }
}
