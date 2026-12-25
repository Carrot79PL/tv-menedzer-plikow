package me.zhanghai.android.files.tv

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.KeyEvent
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.view.WindowManager
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import me.zhanghai.android.files.app.AppActivity
import me.zhanghai.android.files.file.FileItem
import me.zhanghai.android.files.filelist.name
import me.zhanghai.android.files.provider.common.newInputStream
import java.io.IOException

/**
 * Word, Excel, PowerPoint, OpenDocument, RTF and EPUB. The page and its scripts come from the app's assets
 * (see viewer-src); every other address is refused, so a document can neither load nor send anything.
 */
class DocActivity : AppActivity() {
    companion object {
        val EXTENSIONS = setOf("doc", "docx", "docm", "dot", "dotx", "rtf", "odt", "ott", "xls", "xlsx", "xlsm", "xlsb", "ods", "csv",
            "ppt", "pptx", "pptm", "pps", "ppsx", "odp", "epub")
        private const val HOST = "doc.local"
        private const val LIMIT = 80L * 1024 * 1024
        /** Set right before the activity starts. */
        var file: FileItem? = null
        fun handles(name: String) = name.substringAfterLast('.', "").lowercase() in EXTENSIONS
    }

    private var web: WebView? = null
    private lateinit var bar: TextView
    private lateinit var item: FileItem
    private var position = ""

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(null)
        item = file ?: run { finish(); return }
        if (item.attributes.size() > LIMIT) { Toast.makeText(this, "Ten dokument jest zbyt duży dla podglądu na TV", Toast.LENGTH_LONG).show(); finish(); return }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val ui = Ui(this, true)
        val root = FrameLayout(this).apply { setBackgroundColor(0xFF2A2A2E.toInt()) }
        val view = try { WebView(this) } catch (e: Exception) { Toast.makeText(this, "Brak składnika WebView na telewizorze", Toast.LENGTH_LONG).show(); finish(); return }
        web = view
        view.setBackgroundColor(Color.TRANSPARENT)
        view.isFocusable = false
        view.settings.apply {
            javaScriptEnabled = true
            allowFileAccess = false; allowContentAccess = false; domStorageEnabled = false
            useWideViewPort = true; textZoom = 100
        }
        view.addJavascriptInterface(object {
            @JavascriptInterface fun status(text: String) { runOnUiThread { position = text.take(80); showBar() } }
        }, "TV")
        view.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest) = true
            override fun shouldInterceptRequest(v: WebView, r: WebResourceRequest): WebResourceResponse? =
                if (r.url.scheme == "blob" || r.url.scheme == "data") null else answer(r)
            override fun onRenderProcessGone(v: WebView, d: RenderProcessGoneDetail): Boolean {
                root.removeView(v); v.destroy(); web = null
                Toast.makeText(this@DocActivity, "Zabrakło pamięci na ten dokument", Toast.LENGTH_LONG).show(); finish()
                return true
            }
        }
        root.addView(view, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        bar = ui.text(12.5f, Color.WHITE, ui.medium).apply {
            background = ui.round(0xD92A2A2E.toInt(), 10f, 0x33FFFFFF); setPadding(ui.dp(14), ui.dp(8), ui.dp(14), ui.dp(8)); maxLines = 1
        }
        root.addView(bar, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.TOP or Gravity.END).apply { setMargins(0, ui.dp(16), ui.dp(16), 0) })
        root.isFocusable = true
        setContentView(root); root.requestFocus()
        if (android.os.Build.VERSION.SDK_INT >= 30) window.insetsController?.hide(WindowInsets.Type.systemBars())
        showBar()
        view.loadUrl("https://$HOST/index.html")
    }

    private val hide = Runnable { bar.animate().alpha(0f).setDuration(300).start() }
    private fun showBar() {
        bar.text = if (position.isEmpty()) item.name else "${item.name}   ·   $position"
        bar.animate().cancel(); bar.alpha = 1f
        bar.removeCallbacks(hide); bar.postDelayed(hide, 3000)
    }

    private fun answer(r: WebResourceRequest): WebResourceResponse {
        val path = r.url.path.orEmpty().removePrefix("/")
        val none = WebResourceResponse("text/plain", "utf-8", 404, "Not found", emptyMap(), "".byteInputStream())
        if (r.url.host != HOST || ".." in path) return none
        return try {
            when {
                path == "file" -> WebResourceResponse("application/octet-stream", null, item.path.newInputStream())
                path == "fonts/Inter.ttf" -> WebResourceResponse("font/ttf", null, assets.open(path))
                else -> WebResourceResponse(when (path.substringAfterLast('.')) { "html" -> "text/html"; "js" -> "text/javascript"; "css" -> "text/css"; "ttf" -> "font/ttf"; else -> return none },
                    if (path.endsWith("ttf")) null else "utf-8", assets.open("doc/$path"))
            }
        } catch (e: IOException) { e.printStackTrace(); none }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val key = when (keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> "up"; KeyEvent.KEYCODE_DPAD_DOWN -> "down"; KeyEvent.KEYCODE_DPAD_LEFT -> "left"; KeyEvent.KEYCODE_DPAD_RIGHT -> "right"
            KeyEvent.KEYCODE_PAGE_UP, KeyEvent.KEYCODE_CHANNEL_UP -> "left"; KeyEvent.KEYCODE_PAGE_DOWN, KeyEvent.KEYCODE_CHANNEL_DOWN -> "right"
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> "ok"
            else -> return super.onKeyDown(keyCode, event)
        }
        if (key != "ok" || event.repeatCount == 0) web?.evaluateJavascript("window.nav && nav('$key', ${event.repeatCount > 0})", null)
        return true
    }

    override fun onDestroy() {
        if (this::bar.isInitialized) bar.removeCallbacks(hide)
        web?.let { (it.parent as? FrameLayout)?.removeView(it); it.destroy() }
        super.onDestroy()
    }
}
