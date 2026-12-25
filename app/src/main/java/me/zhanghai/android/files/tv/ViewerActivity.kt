package me.zhanghai.android.files.tv

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.media.MediaPlayer
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.VideoView
import me.zhanghai.android.files.app.AppActivity
import androidx.lifecycle.lifecycleScope
import coil.load
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.zhanghai.android.files.file.FileItem
import me.zhanghai.android.files.file.fileProviderUri
import me.zhanghai.android.files.file.isAudio
import me.zhanghai.android.files.file.isImage
import me.zhanghai.android.files.file.isPdf
import me.zhanghai.android.files.filelist.name

/** Pictures, films, music and PDF with the remote: left/right moves, OK pauses. */
class ViewerActivity : AppActivity() {
    companion object {
        /** Set right before the activity starts; too long for an Intent. */
        var files: List<FileItem> = emptyList()
        var index = 0
    }

    private lateinit var ui: Ui
    private lateinit var image: ImageView
    private lateinit var bar: LinearLayout
    private lateinit var title: TextView
    private lateinit var time: TextView
    private lateinit var progress: ProgressBar
    private var video: VideoView? = null
    private var pdf: PdfRenderer? = null
    private var pdfFile: ParcelFileDescriptor? = null
    private var page = 0
    private var shownAt = 0L
    private var seekTo = -1
    private var resumeAt = 0
    private val item get() = files[index]

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(null)
        if (files.isEmpty()) { finish(); return }
        ui = Ui(this, true)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        image = ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
        root.addView(image, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        if (!item.mimeType.isImage && !item.mimeType.isPdf) {
            video = VideoView(this).apply { isFocusable = false }
            root.addView(video, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT, Gravity.CENTER))
        }
        title = ui.text(14f, Color.WHITE, ui.medium)
        time = ui.text(12f, 0xCCFFFFFF.toInt())
        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 1000; progressTintList = android.content.res.ColorStateList.valueOf(Color.WHITE)
        }
        bar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = ui.round(0xD92A2A2E.toInt(), 14f, 0x26FFFFFF)
            setPadding(ui.dp(18), ui.dp(12), ui.dp(18), ui.dp(12))
            addView(title); addView(progress, LinearLayout.LayoutParams(MATCH_PARENT, ui.dp(10)).apply { topMargin = ui.dp(6) })
            addView(time, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { topMargin = ui.dp(4) })
        }
        root.addView(bar, FrameLayout.LayoutParams(ui.dp(520), WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = ui.dp(28) })
        root.isFocusable = true
        setContentView(root); root.requestFocus()
        if (android.os.Build.VERSION.SDK_INT >= 30) window.insetsController?.hide(WindowInsets.Type.systemBars())
        open()
        lifecycleScope.launch { while (true) { tick(); delay(400) } }
    }

    private fun showBar() { shownAt = System.currentTimeMillis(); bar.visible(true) }

    private fun open() {
        title.text = item.name
        seekTo = -1
        showBar()
        when {
            item.mimeType.isImage -> {
                progress.visible(false)
                time.text = "${index + 1} z ${files.size}"
                image.load(item.path.fileProviderUri) { crossfade(true); listener(onError = { _, _ -> fail("Nie udało się otworzyć obrazu") }) }
            }
            item.mimeType.isPdf -> openPdf()
            else -> play(item.path.fileProviderUri)
        }
    }

    private fun fail(text: String) { time.text = text; shownAt = Long.MAX_VALUE / 2; bar.visible(true) }

    private fun openPdf() {
        progress.visible(false)
        lifecycleScope.launch {
            val ok = withContext(Dispatchers.IO) {
                try {
                    pdfFile = contentResolver.openFileDescriptor(item.path.fileProviderUri, "r")
                    pdf = PdfRenderer(pdfFile!!); true
                } catch (e: Exception) { e.printStackTrace(); false }
            }
            if (ok) drawPage() else fail("Nie udało się otworzyć tego PDF-a")
        }
    }

    /** Three sizes: whole page, comfortable reading width, full width. */
    private var pdfZoom = -1
    private var pdfTop = 0
    private var pdfHeight = 0

    private fun drawPage(atEnd: Boolean = false) {
        val pdf = pdf ?: return
        val m = resources.displayMetrics
        pdf.openPage(page).use { p ->
            if (pdfZoom < 0) pdfZoom = if (p.height > p.width) 1 else 0
            val fit = minOf(m.widthPixels / p.width.toFloat(), m.heightPixels / p.height.toFloat())
            // At most 16 million pixels, so that an unusual page cannot exhaust the memory.
            val s = minOf(when (pdfZoom) { 0 -> fit; 1 -> maxOf(fit, m.widthPixels * .7f / p.width); else -> m.widthPixels * .97f / p.width },
                kotlin.math.sqrt(16e6f / (p.width.toFloat() * p.height)))
            val b = Bitmap.createBitmap((p.width * s).toInt().coerceAtLeast(1), (p.height * s).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
            b.eraseColor(Color.WHITE)
            p.render(b, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            pdfHeight = b.height
            image.scaleType = ImageView.ScaleType.MATRIX
            image.setImageBitmap(b)
            pdfTop = if (atEnd) maxOf(0, pdfHeight - m.heightPixels) else 0
            placePage(b.width)
        }
        time.text = "Strona ${page + 1} z ${pdf.pageCount}   ·   OK: powiększenie"
        showBar()
    }

    private fun placePage(width: Int) {
        val m = resources.displayMetrics
        val y = if (pdfHeight <= m.heightPixels) (m.heightPixels - pdfHeight) / 2f else -pdfTop.toFloat()
        image.imageMatrix = android.graphics.Matrix().apply { setTranslate((m.widthPixels - width) / 2f, y) }
    }

    /** Scrolls within the page and goes on to the next one at its edge. */
    private fun scrollPdf(step: Int) {
        val pdf = pdf ?: return
        val max = maxOf(0, pdfHeight - resources.displayMetrics.heightPixels)
        if (step > 0 && pdfTop >= max) { if (page < pdf.pageCount - 1) { page++; drawPage() } else showBar(); return }
        if (step < 0 && pdfTop <= 0) { if (page > 0) { page--; drawPage(true) } else showBar(); return }
        pdfTop = (pdfTop + step * resources.displayMetrics.heightPixels / 4).coerceIn(0, max)
        placePage(image.drawable?.intrinsicWidth ?: 0)
    }

    private fun play(uri: Uri) {
        val v = video ?: return
        progress.visible(true)
        if (item.mimeType.isAudio) {
            image.scaleType = ImageView.ScaleType.CENTER
            image.setImageResource(me.zhanghai.android.files.R.drawable.mac_music)
        } else image.setImageDrawable(null)
        v.setOnErrorListener { _, _, _ -> fail("TV nie odtworzy tego formatu. Spróbuj „Otwórz za pomocą…”, np. w Kodi."); true }
        v.setOnPreparedListener { p: MediaPlayer ->
            if (resumeAt > 0) { p.seekTo(resumeAt); resumeAt = 0 }
            v.start()
        }
        v.setOnCompletionListener { if (index < files.size - 1) { index++; open() } else finish() }
        v.setVideoURI(uri)
    }

    private fun clock(ms: Int): String {
        val s = ms / 1000
        return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
    }

    private fun tick() {
        val v = video
        if (v != null && v.duration > 0) {
            if (seekTo >= 0 && System.currentTimeMillis() - shownAt > 350) { v.seekTo(seekTo); seekTo = -1 }
            val at = if (seekTo >= 0) seekTo else v.currentPosition
            progress.progress = (at * 1000L / v.duration).toInt()
            time.text = "${clock(at)} / ${clock(v.duration)}" + if (v.isPlaying) "" else "  ·  Pauza"
        }
        val stay = v != null && (item.mimeType.isAudio || (v.duration > 0 && !v.isPlaying))
        if (!stay && System.currentTimeMillis() - shownAt > 3500) bar.visible(false)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val v = video
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MEDIA_REWIND, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
                val step = if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT || keyCode == KeyEvent.KEYCODE_MEDIA_REWIND) -1 else 1
                when {
                    v != null -> if (v.duration > 0) {
                        val by = if (event.repeatCount > 10) 60_000 else 10_000
                        seekTo = ((if (seekTo >= 0) seekTo else v.currentPosition) + step * by).coerceIn(0, v.duration - 500)
                        showBar(); progress.progress = (seekTo * 1000L / v.duration).toInt()
                    }
                    pdf != null -> { val n = (page + step).coerceIn(0, pdf!!.pageCount - 1); if (n != page) { page = n; drawPage() } }
                    item.mimeType.isImage -> { val n = index + step; if (n in files.indices) { index = n; open() } else showBar() }
                }
                return true
            }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE -> {
                if (event.repeatCount == 0 && pdf != null) { pdfZoom = (pdfZoom + 1) % 3; drawPage() }
                else if (event.repeatCount == 0) { v?.let { if (it.isPlaying) it.pause() else it.start() }; showBar(); tick() }
                return true
            }
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> { if (pdf != null) scrollPdf(if (keyCode == KeyEvent.KEYCODE_DPAD_UP) -1 else 1) else showBar(); return true }
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onPause() { video?.let { resumeAt = it.currentPosition; it.pause() }; super.onPause() }
    override fun onDestroy() {
        video?.stopPlayback()
        try { pdf?.close() } catch (_: Exception) {}
        try { pdfFile?.close() } catch (_: Exception) {}
        super.onDestroy()
    }
}
