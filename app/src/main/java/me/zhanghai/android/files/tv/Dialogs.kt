package me.zhanghai.android.files.tv

import android.app.Dialog
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

class Cmd(val label: String, val checked: Boolean = false, val action: () -> Unit)

/** Context menus, alerts and text prompts in the macOS manner, all usable with arrows and OK. */
class Dialogs(private val ui: Ui) {
    /** When a text prompt was last confirmed: the same key press must not also click what is behind it. */
    var submittedAt = 0L
        private set

    private fun dialog(content: View, width: Int, dim: Float): Dialog = Dialog(ui.context).apply {
        requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
        setContentView(content)
        window!!.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setDimAmount(dim)
            setLayout(width, WRAP_CONTENT)
        }
    }

    /** null entries draw a separator. */
    fun menu(anchor: View?, title: String?, items: List<Cmd?>) {
        val box = LinearLayout(ui.context).apply {
            orientation = LinearLayout.VERTICAL
            background = ui.round(ui.c.menu, 9f, ui.c.line)
            setPadding(ui.dp(5), ui.dp(5), ui.dp(5), ui.dp(5))
        }
        val scroll = ScrollView(ui.context).apply { addView(box); isVerticalScrollBarEnabled = false }
        val d = dialog(scroll, ui.dp(WIDTH), .12f)
        title?.let {
            box.addView(ui.text(11f, ui.c.dim, ui.medium).apply {
                text = it; isSingleLine = true; ellipsize = TextUtils.TruncateAt.MIDDLE; setPadding(ui.dp(9), ui.dp(5), ui.dp(9), ui.dp(5))
            })
        }
        var first: View? = null
        var height = ui.dp(10) + if (title != null) ui.dp(24) else 0
        for (item in items) {
            if (item == null) {
                box.addView(View(ui.context).apply { setBackgroundColor(ui.c.line) },
                    LinearLayout.LayoutParams(MATCH_PARENT, ui.dp(1)).apply { setMargins(ui.dp(9), ui.dp(4), ui.dp(9), ui.dp(4)) })
                height += ui.dp(9)
                continue
            }
            val row = ui.text(14f).apply {
                text = (if (item.checked) "✓  " else "") + item.label
                setTextColor(ui.focusText(ui.c.text))
                background = ui.focusable(ui.c.accent, 6f)
                gravity = Gravity.CENTER_VERTICAL
                setPadding(ui.dp(9), 0, ui.dp(9), 0)
                isFocusable = true; isClickable = true
                setOnClickListener { d.dismiss(); item.action() }
            }
            box.addView(row, LinearLayout.LayoutParams(MATCH_PARENT, ui.dp(ROW)))
            height += ui.dp(ROW)
            if (first == null) first = row
        }
        if (anchor != null) {
            val at = IntArray(2); anchor.getLocationOnScreen(at)
            val m = ui.context.resources.displayMetrics
            d.window!!.attributes = d.window!!.attributes.apply {
                gravity = Gravity.TOP or Gravity.START
                x = (at[0] + minOf(anchor.width / 2, ui.dp(180))).coerceIn(0, maxOf(0, m.widthPixels - ui.dp(WIDTH + 20)))
                y = (at[1] + minOf(anchor.height / 2, ui.dp(40))).coerceIn(ui.dp(12), maxOf(ui.dp(12), m.heightPixels - height - ui.dp(20)))
            }
        }
        d.show(); first?.requestFocus()
    }

    private fun card(icon: Drawable?, title: String, message: String?): LinearLayout = LinearLayout(ui.context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        background = ui.round(ui.c.menu, 16f, ui.c.line)
        setPadding(ui.dp(22), ui.dp(20), ui.dp(22), ui.dp(18))
        icon?.let {
            addView(ImageView(context).apply { setImageDrawable(it) }, LinearLayout.LayoutParams(ui.dp(58), ui.dp(58)).apply { bottomMargin = ui.dp(10) })
        }
        addView(ui.text(15f, face = ui.bold).apply { text = title; gravity = Gravity.CENTER })
        message?.let {
            addView(ui.text(12.5f, ui.c.dim).apply { text = it; gravity = Gravity.CENTER; setLineSpacing(0f, 1.15f) },
                LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = ui.dp(8) })
        }
    }

    private fun buttons(box: LinearLayout, d: () -> Dialog, list: List<Pair<String, () -> Unit>>, focus: Int): View? {
        val bar = LinearLayout(ui.context)
        var target: View? = null
        list.forEachIndexed { i, (label, action) ->
            val b = ui.text(13.5f, face = ui.medium).apply {
                text = label; gravity = Gravity.CENTER
                setTextColor(ui.focusText(ui.c.text))
                background = ui.focusable(ui.c.accent, 8f, ui.c.hover)
                isFocusable = true; isClickable = true
                setOnClickListener { d().dismiss(); action() }
            }
            bar.addView(b, LinearLayout.LayoutParams(0, ui.dp(34), 1f).apply { if (i > 0) marginStart = ui.dp(8) })
            if (i == focus) target = b
        }
        box.addView(bar, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = ui.dp(18) })
        return target
    }

    /** The first button is the safe one and has the focus. */
    fun alert(icon: Drawable?, title: String, message: String?, vararg list: Pair<String, () -> Unit>) {
        val box = card(icon, title, message)
        lateinit var d: Dialog
        val f = buttons(box, { d }, list.toList(), 0)
        d = dialog(box, ui.dp(340), .35f)
        d.show(); f?.requestFocus()
    }

    fun info(icon: Drawable?, title: String, rows: List<Pair<String, String>>): (String, String) -> Unit {
        val box = card(icon, title, null)
        val values = HashMap<String, TextView>()
        for ((k, v) in rows) {
            val row = LinearLayout(ui.context)
            row.addView(ui.text(12.5f, ui.c.dim).apply { text = k; gravity = Gravity.END }, LinearLayout.LayoutParams(ui.dp(92), WRAP_CONTENT))
            val value = ui.text(12.5f).apply { text = v }
            values[k] = value
            row.addView(value, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginStart = ui.dp(10) })
            box.addView(row, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = ui.dp(8) })
        }
        lateinit var d: Dialog
        val f = buttons(box, { d }, listOf("OK" to {}), 0)
        d = dialog(box, ui.dp(420), .35f)
        d.show(); f?.requestFocus()
        return { k, v -> values[k]?.text = v }
    }

    fun input(title: String, initial: String, ok: String, message: String? = null, done: (String) -> Unit) {
        val box = card(null, title, message)
        val edit = EditText(ui.context).apply {
            setText(initial); textSize = 14f; typeface = ui.regular; setTextColor(ui.c.text)
            background = ui.round(ui.c.field, 7f, ui.c.accent)
            setPadding(ui.dp(10), ui.dp(8), ui.dp(10), ui.dp(8))
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            imeOptions = EditorInfo.IME_ACTION_DONE
            val dot = initial.lastIndexOf('.')
            setSelection(0, if (dot > 0) dot else initial.length)
        }
        box.addView(edit, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = ui.dp(14) })
        lateinit var d: Dialog
        val submit = { submittedAt = System.currentTimeMillis(); done(edit.text.toString().trim()) }
        buttons(box, { d }, listOf("Anuluj" to {}, ok to submit), 1)
        edit.setOnEditorActionListener { _, id, _ ->
            if (id == EditorInfo.IME_ACTION_DONE) { d.dismiss(); submit(); true } else false
        }
        d = dialog(box, ui.dp(360), .35f)
        d.window!!.attributes = d.window!!.attributes.apply { gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; y = ui.dp(50) }
        d.window!!.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        d.show(); edit.requestFocus()
    }

    private companion object { const val WIDTH = 250; const val ROW = 29 }
}
