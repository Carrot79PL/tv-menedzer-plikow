package me.zhanghai.android.files.tv

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.Drawable

/** Folder, drive, document, trash… drawn on a 100x100 grid. The app-like icons are the mac_* pictures. */
class MacIcon(private val shape: Shape, private val label: String = "", private val tint: Int = 0) : Drawable() {
    enum class Shape { FOLDER, DRIVE, USB, SERVER, ADD, DOC, TRASH, TRASH_FULL, STAR }

    private val p = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun draw(canvas: Canvas) {
        val b = bounds
        val s = minOf(b.width(), b.height()) / 100f
        canvas.save()
        canvas.translate(b.left + (b.width() - 100 * s) / 2, b.top + (b.height() - 100 * s) / 2)
        canvas.scale(s, s)
        when (shape) {
            Shape.FOLDER -> folder(canvas)
            Shape.DRIVE -> drive(canvas, 0xFFD9DCE1.toInt(), 0xFFA3A8B0.toInt())
            Shape.USB -> drive(canvas, 0xFFFFC46B.toInt(), 0xFFE98A1F.toInt())
            Shape.SERVER -> server(canvas)
            Shape.ADD -> add(canvas)
            Shape.DOC -> doc(canvas)
            Shape.TRASH -> trash(canvas, false)
            Shape.TRASH_FULL -> trash(canvas, true)
            Shape.STAR -> star(canvas)
        }
        canvas.restore()
    }

    private fun fill(top: Float, bottom: Float, a: Int, z: Int): Paint {
        p.reset(); p.isAntiAlias = true
        p.shader = LinearGradient(0f, top, 0f, bottom, a, z, Shader.TileMode.CLAMP)
        return p
    }
    private fun flat(color: Int): Paint { p.reset(); p.isAntiAlias = true; p.color = color; return p }
    private fun line(color: Int, w: Float): Paint {
        flat(color); p.style = Paint.Style.STROKE; p.strokeWidth = w; p.strokeCap = Paint.Cap.ROUND; p.strokeJoin = Paint.Join.ROUND
        return p
    }

    private fun folder(c: Canvas) {
        val back = Path().apply {
            moveTo(6f, 26f); quadTo(6f, 18f, 14f, 18f); lineTo(36f, 18f); quadTo(40f, 18f, 43f, 21f)
            lineTo(48f, 26f); lineTo(86f, 26f); quadTo(94f, 26f, 94f, 34f); lineTo(94f, 74f); lineTo(6f, 74f); close()
        }
        c.drawPath(back, fill(18f, 60f, 0xFF3FA9E8.toInt(), 0xFF2E93D6.toInt()))
        c.drawRoundRect(RectF(6f, 33f, 94f, 84f), 8f, 8f, fill(33f, 84f, 0xFF86D3FA.toInt(), 0xFF4CB1EE.toInt()))
        c.drawRoundRect(RectF(6f, 33f, 94f, 42f), 8f, 8f, flat(0x33FFFFFF))
        if (label.isNotEmpty()) {
            flat(0x99176FAE.toInt()); p.textSize = 26f; p.textAlign = Paint.Align.CENTER; p.typeface = Typeface.DEFAULT_BOLD
            c.drawText(label, 50f, 68f, p)
        }
    }

    private fun drive(c: Canvas, a: Int, z: Int) {
        val top = Path().apply { moveTo(22f, 22f); lineTo(78f, 22f); lineTo(92f, 62f); lineTo(8f, 62f); close() }
        c.drawPath(top, fill(22f, 62f, a, z))
        c.drawPath(top, line(0x33FFFFFF, 1.5f))
        c.drawRoundRect(RectF(8f, 58f, 92f, 80f), 6f, 6f, fill(58f, 80f, 0xFF70757D.toInt(), 0xFF44484F.toInt()))
        c.drawCircle(80f, 69f, 3f, flat(0xFF54E07A.toInt()))
        c.drawRoundRect(RectF(16f, 67f, 48f, 71f), 2f, 2f, flat(0x55000000))
    }

    private fun server(c: Canvas) {
        c.drawRoundRect(RectF(10f, 16f, 90f, 68f), 7f, 7f, fill(16f, 68f, 0xFFE4E7EB.toInt(), 0xFFB4BAC3.toInt()))
        c.drawRoundRect(RectF(15f, 21f, 85f, 63f), 3f, 3f, fill(21f, 63f, 0xFF4F8BFF.toInt(), 0xFF7A4FE0.toInt()))
        c.drawRect(43f, 68f, 57f, 80f, flat(0xFF9AA0A9.toInt()))
        c.drawRoundRect(RectF(30f, 78f, 70f, 84f), 3f, 3f, flat(0xFFB4BAC3.toInt()))
    }

    private fun add(c: Canvas) {
        c.drawRoundRect(RectF(12f, 12f, 88f, 88f), 18f, 18f, fill(12f, 88f, 0xFF5AB0FF.toInt(), 0xFF0A6CFF.toInt()))
        line(0xFFFFFFFF.toInt(), 8f)
        c.drawLine(50f, 32f, 50f, 68f, p); c.drawLine(32f, 50f, 68f, 50f, p)
    }

    private fun doc(c: Canvas) {
        val page = Path().apply {
            moveTo(24f, 8f); lineTo(60f, 8f); lineTo(80f, 28f); lineTo(80f, 88f); quadTo(80f, 92f, 76f, 92f)
            lineTo(24f, 92f); quadTo(20f, 92f, 20f, 88f); lineTo(20f, 12f); quadTo(20f, 8f, 24f, 8f); close()
        }
        c.drawPath(page, fill(8f, 92f, 0xFFFFFFFF.toInt(), 0xFFF0F1F3.toInt()))
        c.drawPath(page, line(0x33000000, 1.2f))
        c.drawPath(Path().apply { moveTo(60f, 8f); lineTo(60f, 28f); lineTo(80f, 28f); close() }, flat(0xFFD5D8DD.toInt()))
        flat(if (tint != 0) tint else 0xFF8E939B.toInt()); p.textAlign = Paint.Align.CENTER; p.typeface = Typeface.DEFAULT_BOLD
        val t = label.uppercase().take(5)
        p.textSize = if (t.length > 4) 14f else 17f
        c.drawText(t, 50f, 80f, p)
        val l = flat(0xFFDADDE2.toInt())
        for (i in 0..2) c.drawRoundRect(RectF(30f, 38f + i * 9, if (i == 2) 56f else 70f, 41f + i * 9), 1.5f, 1.5f, l)
    }

    private fun trash(c: Canvas, full: Boolean) {
        if (full) {
            c.drawCircle(40f, 24f, 12f, flat(0xFFF5F5F7.toInt())); c.drawCircle(58f, 22f, 13f, flat(0xFFE3E6EA.toInt()))
            c.drawCircle(50f, 18f, 9f, flat(0xFFFFFFFF.toInt()))
        }
        val can = Path().apply { moveTo(20f, 26f); lineTo(80f, 26f); lineTo(72f, 88f); quadTo(71f, 92f, 67f, 92f); lineTo(33f, 92f); quadTo(29f, 92f, 28f, 88f); close() }
        c.drawPath(can, fill(26f, 92f, 0xF0E6EAEF.toInt(), 0xF0B2B9C3.toInt()))
        line(0x40596273, 2.5f)
        for (i in 0..4) c.drawLine(32f + i * 9, 36f, 35f + i * 7.5f, 84f, p)
        c.drawRoundRect(RectF(16f, 22f, 84f, 29f), 3.5f, 3.5f, fill(22f, 29f, 0xFFFFFFFF.toInt(), 0xFFC2C8D0.toInt()))
    }

    private fun star(c: Canvas) {
        val s = Path()
        for (i in 0..9) {
            val r = if (i % 2 == 0) 40.0 else 17.0
            val a = Math.PI * i / 5 - Math.PI / 2
            val x = (50 + r * Math.cos(a)).toFloat(); val y = (52 + r * Math.sin(a)).toFloat()
            if (i == 0) s.moveTo(x, y) else s.lineTo(x, y)
        }
        s.close()
        c.drawPath(s, fill(12f, 90f, 0xFFFFDE59.toInt(), 0xFFFFA51F.toInt()))
    }

    override fun getIntrinsicWidth() = 200
    override fun getIntrinsicHeight() = 200
    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(colorFilter: ColorFilter?) {}
    @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT
}

/** Thin line symbols for the toolbar, in the manner of SF Symbols. */
class Glyph(private val name: String, private val color: () -> Int) : Drawable() {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 7.5f; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    override fun isStateful() = true
    override fun onStateChange(state: IntArray): Boolean { invalidateSelf(); return true }
    override fun draw(canvas: Canvas) {
        val b = bounds; val s = b.width() / 100f
        p.color = if (state.contains(android.R.attr.state_focused)) 0xFFFFFFFF.toInt() else color()
        canvas.save(); canvas.translate(b.left.toFloat(), b.top.toFloat()); canvas.scale(s, s)
        fun l(vararg f: Float) { for (i in 0 until f.size - 3 step 2) canvas.drawLine(f[i], f[i + 1], f[i + 2], f[i + 3], p) }
        when (name) {
            "back" -> l(60f, 22f, 34f, 50f, 60f, 78f)
            "forward" -> l(40f, 22f, 66f, 50f, 40f, 78f)
            "icons" -> for (x in 0..1) for (y in 0..1) canvas.drawRoundRect(20f + x * 34, 20f + y * 34, 46f + x * 34, 46f + y * 34, 5f, 5f, p)
            "list" -> for (y in 0..2) { l(20f, 28f + y * 22, 22f, 28f + y * 22); l(38f, 28f + y * 22, 82f, 28f + y * 22) }
            "sort" -> { l(32f, 22f, 32f, 78f); l(20f, 66f, 32f, 78f, 44f, 66f); l(68f, 78f, 68f, 22f); l(56f, 34f, 68f, 22f, 80f, 34f) }
            "search" -> { canvas.drawCircle(44f, 44f, 24f, p); l(62f, 62f, 82f, 82f) }
            "newfolder" -> { l(16f, 76f, 16f, 28f, 40f, 28f, 48f, 36f, 84f, 36f, 84f, 76f, 16f, 76f); l(50f, 46f, 50f, 66f); l(40f, 56f, 60f, 56f) }
            "more" -> for (x in 0..2) l(24f + x * 26, 50f, 24.5f + x * 26, 50f)
        }
        canvas.restore()
    }
    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(colorFilter: ColorFilter?) {}
    @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT
}
