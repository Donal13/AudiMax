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
import androidx.core.graphics.createBitmap
import androidx.core.graphics.scale
import com.donnydon.audimax.ui.components.mainColor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** A cover made ready to put white text and buttons on. */
internal class WidgetBackdrop private constructor(
    val path: String,
    private val art: Bitmap,
    /** The cover's main colour, dark enough for white text and buttons. */
    val panel: Int,
    /** A very dark tone of it, to darken the cover with. */
    val shade: Int,
    /** From 0 (black) to 1 (white), on average. */
    private val brightness: Float,
) {
    companion object {
        /** AudiMax's own colour, for books without a cover. The same as in widget_no_cover.xml. */
        private const val OWN_COLOR = 0xFF006A62.toInt()
        const val OWN_SHADE = 0xFF06302C.toInt()

        const val CORNER_DP = 24

        /** Of white on the panel. Its small text is slightly see-through and needs some to spare. */
        private const val PANEL_CONTRAST = 6.0

        /** Shortest side of the cover. */
        private const val COVER_PX = 720

        /** Android limits how much memory a widget's pictures may use, by the size of the screen. */
        private const val MAX_SCREENS = 0.5f

        /** The last one, as the widget is redrawn often and the book rarely changes. */
        @Volatile private var last: WidgetBackdrop? = null

        suspend fun load(path: String?): WidgetBackdrop? {
            if (path == null) return null
            last?.takeIf { it.path == path }?.let { return it }
            val art = WidgetArt.load(path, COVER_PX) ?: return null
            return withContext(Dispatchers.Default) {
                val main = mainColor(art) ?: Color.DKGRAY
                WidgetBackdrop(path, art, panelOf(main), darken(main), brightnessOf(art)).also { last = it }
            }
        }

        private fun panelOf(color: Int): Int {
            val hsl = FloatArray(3)
            ColorUtils.colorToHSL(color, hsl)
            hsl[1] = hsl[1].coerceAtMost(0.65f)
            hsl[2] = hsl[2].coerceIn(0.15f, 0.5f)
            while (ColorUtils.calculateContrast(Color.WHITE, ColorUtils.HSLToColor(hsl)) < PANEL_CONTRAST) hsl[2] -= 0.01f
            return ColorUtils.HSLToColor(hsl)
        }

        private fun darken(color: Int): Int {
            val hsl = FloatArray(3)
            ColorUtils.colorToHSL(color, hsl)
            hsl[1] = hsl[1].coerceAtMost(0.6f)
            hsl[2] = hsl[2].coerceAtMost(0.1f)
            return ColorUtils.HSLToColor(hsl)
        }

        private fun brightnessOf(art: Bitmap): Float {
            val side = 48
            val pixels = IntArray(side * side)
            art.scale(side, side).getPixels(pixels, 0, side, 0, 0, side, side)
            return pixels.map { Color.luminance(it) }.average().toFloat()
        }

        /**
         * The whole background of a widget of this size in dp: the cover behind the text, darkened
         * enough to read it (more for a bright one), and its main colour behind the buttons. Without
         * a cover, AudiMax's own colour; without a book ([plan] is null) all of it. It is one picture so the listener's transparency applies
         * evenly, and so it can bring its own round corners before Android 12.
         */
        fun draw(context: Context, cover: WidgetBackdrop?, plan: PlayerWidgetPlan?, width: Float, height: Float): Bitmap {
            val screen = context.resources.displayMetrics
            val most = sqrt(MAX_SCREENS * screen.widthPixels * screen.heightPixels / (width * height))
            val scale = minOf(screen.density, most)
            val w = (width * scale).roundToInt().coerceAtLeast(1)
            val h = (height * scale).roundToInt().coerceAtLeast(1)
            val bitmap = createBitmap(w, h)
            val canvas = Canvas(bitmap)
            canvas.drawColor(cover?.panel ?: OWN_COLOR)
            val right = plan?.let { (it.pictureWidth * scale).roundToInt() } ?: w
            val bottom = plan?.let { (it.pictureHeight * scale).roundToInt() } ?: h
            if (cover == null || plan == null) {
                val own = LinearGradient(0f, 0f, right.toFloat(), bottom.toFloat(), OWN_COLOR, OWN_SHADE, Shader.TileMode.CLAMP)
                canvas.drawRect(0f, 0f, right.toFloat(), bottom.toFloat(), Paint().apply { shader = own })
            } else {
                cover.drawPicture(canvas, Rect(0, 0, right, bottom), plan)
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

    private fun drawPicture(canvas: Canvas, picture: Rect, plan: PlayerWidgetPlan) {
        canvas.drawBitmap(art, middleOf(art, picture.width(), picture.height()), picture, Paint(Paint.FILTER_BITMAP_FLAG))
        val dim = when (plan.layout) {
            PlayerWidgetLayout.BUTTON -> 0.3f * brightness
            PlayerWidgetLayout.TOWER -> 0f
            PlayerWidgetLayout.CARD -> 0.15f * brightness
            // The text covers all of it.
            else -> 0.55f + 0.25f * brightness
        }
        canvas.drawRect(picture, Paint().apply { color = shadeAt(dim) })
        if (plan.layout == PlayerWidgetLayout.CARD) {
            // Clear at the top and dark behind the text.
            val text = (plan.textTop / plan.pictureHeight).coerceIn(0.02f, 0.95f)
            val fade = LinearGradient(
                0f, 0f, 0f, picture.bottom.toFloat(),
                intArrayOf(shadeAt(0f), shadeAt(0.1f), shadeAt(0.62f), shadeAt(0.82f)),
                floatArrayOf(0f, text * 0.45f, text, 1f), Shader.TileMode.CLAMP,
            )
            canvas.drawRect(picture, Paint().apply { shader = fade })
        }
    }

    private fun shadeAt(alpha: Float): Int = ColorUtils.setAlphaComponent(shade, (alpha * 255).roundToInt())
}
