package me.zhanghai.android.files.tv

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.view.View
import android.widget.TextView

/** Colours of the macOS look, in a light and a dark variant. */
class Palette(
    val window: Int, val sidebar: Int, val toolbar: Int, val text: Int, val dim: Int,
    val line: Int, val hover: Int, val stripe: Int, val menu: Int, val field: Int, val accent: Int
) {
    companion object {
        val LIGHT = Palette(
            0xFFFFFFFF.toInt(), 0xFFE9EAEE.toInt(), 0xFFF8F8F9.toInt(), 0xFF1D1D1F.toInt(), 0xFF7A7A80.toInt(),
            0x1F000000, 0x17000000, 0xFFF4F5F5.toInt(), 0xFFF3F3F5.toInt(), 0xFFFFFFFF.toInt(), 0xFF0A6CFF.toInt()
        )
        val DARK = Palette(
            0xFF1E1E20.toInt(), 0xFF2A2A2E.toInt(), 0xFF29292C.toInt(), 0xFFF2F2F4.toInt(), 0xFF9A9AA0.toInt(),
            0x26FFFFFF, 0x24FFFFFF, 0xFF252527.toInt(), 0xFF323236.toInt(), 0xFF1C1C1E.toInt(), 0xFF0A84FF.toInt()
        )
    }
}

class Ui(val context: Context, dark: Boolean) {
    val c = if (dark) Palette.DARK else Palette.LIGHT
    private val density = context.resources.displayMetrics.density
    fun dp(v: Float) = Math.round(v * density)
    fun dp(v: Int) = dp(v.toFloat())

    val regular = font(400)
    val medium = font(500)
    val bold = font(650)
    private fun font(weight: Int): Typeface =
        Typeface.Builder(context.assets, "fonts/Inter.ttf").setFontVariationSettings("'wght' $weight").build()
            ?: Typeface.DEFAULT

    fun text(size: Float, color: Int = c.text, face: Typeface = regular) = TextView(context).apply {
        textSize = size; setTextColor(color); typeface = face; includeFontPadding = false
    }

    fun round(color: Int, radius: Float, stroke: Int = 0) = GradientDrawable().apply {
        setColor(color); cornerRadius = radius * density
        if (stroke != 0) setStroke(dp(1), stroke)
    }

    /** Background that turns [on] while the view (or its parent, for duplicated state) is focused. */
    fun focusable(on: Int, radius: Float, off: Int = Color.TRANSPARENT) = StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_focused), round(on, radius))
        addState(intArrayOf(), round(off, radius))
    }

    fun focusText(normal: Int, focused: Int = Color.WHITE) = ColorStateList(
        arrayOf(intArrayOf(android.R.attr.state_focused), intArrayOf()), intArrayOf(focused, normal)
    )
}

/** Abstract blue-violet hills behind the window, like a desktop picture. */
class Wallpaper(private val dark: Boolean) : Drawable() {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    override fun draw(canvas: Canvas) {
        val w = bounds.width().toFloat(); val h = bounds.height().toFloat()
        val k = if (dark) intArrayOf(0xFF0B1030.toInt(), 0xFF2B1B57.toInt(), 0xFF6A2A6E.toInt())
        else intArrayOf(0xFF2F6BDB.toInt(), 0xFF7C6BE6.toInt(), 0xFFF29BB0.toInt())
        p.shader = LinearGradient(0f, 0f, w, h, k, null, Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, w, h, p)
        val blobs = if (dark) intArrayOf(0x553B6BFF, 0x55C04BD0, 0x3337B7D8) else intArrayOf(0x8859C8FF.toInt(), 0x88FFC08A.toInt(), 0x66B18CFF)
        val at = arrayOf(floatArrayOf(.1f, .95f, .55f), floatArrayOf(.95f, .9f, .5f), floatArrayOf(.7f, 0f, .45f))
        for (i in blobs.indices) {
            p.shader = RadialGradient(at[i][0] * w, at[i][1] * h, at[i][2] * w, blobs[i], blobs[i] and 0xFFFFFF, Shader.TileMode.CLAMP)
            canvas.drawRect(0f, 0f, w, h, p)
        }
    }
    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(colorFilter: ColorFilter?) {}
    @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.OPAQUE
}

fun View.visible(v: Boolean) { visibility = if (v) View.VISIBLE else View.GONE }
