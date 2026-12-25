package me.zhanghai.android.files.tv

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.View

/** The coloured bar of macOS storage settings, with its legend. */
class StorageBar(private val ui: Ui) : View(ui.context) {
    class Part(val name: String, val size: Long, val color: Int, val label: String)
    private var title = ""
    private var info = ""
    private var total = 1L
    private var parts = emptyList<Part>()
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)

    fun set(title: String, info: String, total: Long, parts: List<Part>) {
        this.title = title; this.info = info; this.total = maxOf(1, total); this.parts = parts.filter { it.size > 0 }
        invalidate()
    }

    override fun onDraw(c: Canvas) {
        val d = ui.dp(1).toFloat(); val w = width.toFloat()
        p.typeface = ui.bold; p.textSize = 14 * d; p.color = ui.c.text; p.textAlign = Paint.Align.LEFT
        c.drawText(title, 0f, 15 * d, p)
        p.typeface = ui.regular; p.textSize = 12 * d; p.color = ui.c.dim; p.textAlign = Paint.Align.RIGHT
        c.drawText(info, w, 15 * d, p)
        val r = RectF(0f, 24 * d, w, 44 * d)
        c.save(); c.clipPath(Path().apply { addRoundRect(r, 6 * d, 6 * d, Path.Direction.CW) })
        p.color = ui.c.hover; c.drawRect(r, p)
        var x = 0f
        for (part in parts) {
            val pw = maxOf(3 * d, w * part.size / total)
            p.color = part.color; c.drawRect(x, r.top, x + pw - d, r.bottom, p); x += pw
        }
        c.restore()
        p.textAlign = Paint.Align.LEFT; p.textSize = 11 * d
        x = 0f
        for (part in parts) {
            val text = "${part.name}  ${part.label}"
            val tw = p.measureText(text)
            if (x + 14 * d + tw > w) break
            p.color = part.color; c.drawCircle(x + 4 * d, 57 * d, 4 * d, p)
            p.color = ui.c.dim; c.drawText(text, x + 12 * d, 61 * d, p)
            x += tw + 26 * d
        }
    }
}
