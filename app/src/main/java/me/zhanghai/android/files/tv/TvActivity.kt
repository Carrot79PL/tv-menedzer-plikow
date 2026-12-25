package me.zhanghai.android.files.tv

import android.app.Notification
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.os.StatFs
import android.provider.Settings as SystemSettings
import android.text.TextUtils
import android.text.format.Formatter
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import coil.dispose
import coil.load
import java8.nio.file.Path
import java8.nio.file.Paths
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import me.zhanghai.android.files.R
import me.zhanghai.android.files.app.AppActivity
import me.zhanghai.android.files.coil.AppIconPackageName
import me.zhanghai.android.files.compat.directoryCompat
import me.zhanghai.android.files.compat.isPrimaryCompat
import me.zhanghai.android.files.file.FileItem
import me.zhanghai.android.files.file.MimeType
import me.zhanghai.android.files.file.fileProviderUri
import me.zhanghai.android.files.file.isApk
import me.zhanghai.android.files.file.isAudio
import me.zhanghai.android.files.file.isImage
import me.zhanghai.android.files.file.isMedia
import me.zhanghai.android.files.file.isPdf
import me.zhanghai.android.files.file.isVideo
import me.zhanghai.android.files.file.loadFileItem
import me.zhanghai.android.files.filejob.FileJobService
import me.zhanghai.android.files.filelist.PathObserver
import me.zhanghai.android.files.filelist.isArchiveFile
import me.zhanghai.android.files.filelist.listablePath
import me.zhanghai.android.files.filelist.name
import me.zhanghai.android.files.filelist.supportsThumbnail
import me.zhanghai.android.files.ftpserver.DavServer
import me.zhanghai.android.files.ftpserver.FtpServerService
import me.zhanghai.android.files.ftpserver.FtpServerUrl
import me.zhanghai.android.files.navigation.BookmarkDirectories
import me.zhanghai.android.files.navigation.BookmarkDirectory
import me.zhanghai.android.files.provider.archive.archiveFile
import me.zhanghai.android.files.provider.archive.isArchivePath
import me.zhanghai.android.files.provider.common.newDirectoryStream
import me.zhanghai.android.files.provider.linux.isLinuxPath
import me.zhanghai.android.files.settings.Settings
import me.zhanghai.android.files.storage.AddStorageDialogActivity
import me.zhanghai.android.files.storage.DeviceStorage
import me.zhanghai.android.files.storage.StorageVolumeListLiveData
import me.zhanghai.android.files.storage.Storages
import me.zhanghai.android.files.util.ForegroundNotificationManager
import me.zhanghai.android.files.util.createInstallPackageIntent
import me.zhanghai.android.files.util.createViewIntent
import me.zhanghai.android.files.util.extraPath
import me.zhanghai.android.files.util.valueCompat
import me.zhanghai.android.files.viewer.text.TextEditorActivity
import me.zhanghai.android.libarchive.Archive
import java.io.File
import java.security.SecureRandom
import java.text.Collator
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.coroutines.coroutineContext

/** The Finder-like window: sidebar, toolbar, icons or list, all driven by the TV remote. */
class TvActivity : AppActivity() {
    private val prefs by lazy { getSharedPreferences("tv", MODE_PRIVATE) }
    private lateinit var ui: Ui
    private lateinit var dialogs: Dialogs

    private lateinit var side: RecyclerView
    private lateinit var grid: RecyclerView
    private lateinit var layout: GridLayoutManager
    private lateinit var empty: TextView
    private lateinit var heading: TextView
    private lateinit var tools: LinearLayout
    private lateinit var viewGlyph: ImageView
    private lateinit var header: LinearLayout
    private lateinit var columns: LinearLayout
    private lateinit var crumbs: TextView
    private lateinit var status: TextView
    private lateinit var share: LinearLayout
    private lateinit var jobCard: LinearLayout
    private lateinit var jobTitle: TextView
    private lateinit var jobText: TextView
    private lateinit var jobBar: ProgressBar
    private lateinit var spinner: ProgressBar

    private var loc: Loc = Loc.Start
    private val back = ArrayList<Loc>()
    private val ahead = ArrayList<Loc>()
    private val focusKeys = HashMap<String, String>()
    private var entries: List<Entry> = emptyList()
    private var sides: List<SideItem> = emptyList()
    private val chosen = LinkedHashSet<String>()
    private var clip: List<Path> = emptyList()
    private var clipCut = false
    private var volumes: List<Volume> = emptyList()
    private var loading: Job? = null
    private var observer: PathObserver? = null
    private var scan: ScanResult? = null
    private val scanLock = Mutex()
    private var jobs: Map<Int, Notification> = emptyMap()
    private var shown = false
    /** True while the list on screen still belongs to the previous place; OK must not act on it. */
    private var stale = false
    /** A file being created or renamed; gets the focus as soon as it appears. */
    private var want: String? = null
    private val dates = SimpleDateFormat("d MMM yyyy, HH:mm", Locale("pl"))

    private var dark get() = prefs.getBoolean("dark", false); set(v) = prefs.edit().putBoolean("dark", v).apply()
    private var icons get() = prefs.getBoolean("icons", true); set(v) = prefs.edit().putBoolean("icons", v).apply()
    private var hidden get() = prefs.getBoolean("hidden", false); set(v) = prefs.edit().putBoolean("hidden", v).apply()
    private var sort get() = Sort.entries[prefs.getInt("sort", 0).coerceIn(0, 3)]; set(v) = prefs.edit().putInt("sort", v.ordinal).apply()
    private var down get() = prefs.getBoolean("down", false); set(v) = prefs.edit().putBoolean("down", v).apply()

    private val roots get() = volumes.map { it.dir }
    private val asList get() = !icons || loc == Loc.Analysis

    // ---------------------------------------------------------------- window

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(null)
        build()
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    chosen.isNotEmpty() -> { chosen.clear(); repaint(); updateStatus() }
                    back.isNotEmpty() -> goBack()
                    loc != Loc.Start -> { loc = Loc.Start; reload(true) }
                    else -> finish()
                }
            }
        })
        StorageVolumeListLiveData.observe(this) { list ->
            volumes = list.mapNotNull { v ->
                val dir = v.directoryCompat ?: return@mapNotNull null
                if (!dir.isDirectory) return@mapNotNull null
                Volume(dir, if (v.isPrimaryCompat) "Pamięć TV" else v.getDescription(this) ?: "Dysk USB", v.isPrimaryCompat)
            }.sortedBy { !it.primary }
            scan = null
            buildSide()
            val here = (loc as? Loc.Folder)?.path
            if (here != null && here.isLinuxPath && here.toString().startsWith("/storage/") && volumes.none { here.toString().startsWith(it.dir.path) }) {
                back.clear(); ahead.clear(); loc = Loc.Start
                toast("Dysk został odłączony")
            }
            reload(shown.not())
        }
        Settings.STORAGES.observe(this) { buildSide(); if (loc == Loc.Network) reload(false) }
        Settings.BOOKMARK_DIRECTORIES.observe(this) { buildSide() }
        FtpServerService.stateLiveData.observe(this) { if (loc == Loc.Share) showShare() }
        ForegroundNotificationManager.live.observe(this) { onJobs(it) }
        askAccess()
    }

    override fun onResume() {
        super.onResume()
        if (android.os.Build.VERSION.SDK_INT >= 30) window.insetsController?.hide(WindowInsets.Type.systemBars())
        if (shown) { scan = null; reload(false) }
    }

    override fun onDestroy() { observer?.close(); super.onDestroy() }

    private fun askAccess() {
        if (android.os.Build.VERSION.SDK_INT < 30) { // Android 9/10 (Sony): the classic storage permission is enough
            val p = android.Manifest.permission.WRITE_EXTERNAL_STORAGE
            if (checkSelfPermission(p) != android.content.pm.PackageManager.PERMISSION_GRANTED) requestPermissions(arrayOf(p), 1)
            return
        }
        if (Environment.isExternalStorageManager()) return
        dialogs.alert(pic(R.drawable.mac_finder), "Potrzebny dostęp do plików",
            "Na następnym ekranie włącz tej aplikacji dostęp do wszystkich plików.",
            "Otwórz ustawienia" to {
                val uri = Uri.parse("package:$packageName")
                if (!start(Intent(SystemSettings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, uri), quiet = true) &&
                    !start(Intent(SystemSettings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION), quiet = true))
                    start(Intent(SystemSettings.ACTION_APPLICATION_DETAILS_SETTINGS, uri))
            }, "Później" to {})
    }

    private fun build() {
        ui = Ui(this, dark); dialogs = Dialogs(ui)
        val root = FrameLayout(this).apply { background = Wallpaper(dark) }
        val win = LinearLayout(this).apply {
            background = ui.round(ui.c.window, 13f); clipToOutline = true; elevation = ui.dp(18).toFloat()
        }
        root.addView(win, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT).apply { setMargins(ui.dp(22), ui.dp(16), ui.dp(22), ui.dp(20)) })

        val left = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(ui.c.sidebar) }
        val lights = LinearLayout(this).apply { setPadding(ui.dp(16), ui.dp(16), 0, ui.dp(8)) }
        for (c in intArrayOf(0xFFFF5F57.toInt(), 0xFFFEBC2E.toInt(), 0xFF28C840.toInt()))
            lights.addView(View(this).apply { background = ui.round(c, 6f, 0x22000000) }, LinearLayout.LayoutParams(ui.dp(12), ui.dp(12)).apply { marginEnd = ui.dp(8) })
        left.addView(lights)
        side = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(context); adapter = sideAdapter; itemAnimator = null
            setPadding(ui.dp(8), 0, ui.dp(8), ui.dp(10)); clipToPadding = false
        }
        left.addView(side, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        win.addView(left, LinearLayout.LayoutParams(ui.dp(204), MATCH_PARENT))
        win.addView(View(this).apply { setBackgroundColor(ui.c.line) }, LinearLayout.LayoutParams(ui.dp(1), MATCH_PARENT))

        val main = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        win.addView(main, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f))
        tools = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setBackgroundColor(ui.c.toolbar); setPadding(ui.dp(10), 0, ui.dp(12), 0) }
        tools.addView(tool("back", "Wstecz") { if (back.isNotEmpty()) goBack() else if (loc != Loc.Start) { loc = Loc.Start; reload(true) } })
        tools.addView(tool("forward", "Dalej") { if (ahead.isNotEmpty()) { back.add(loc); loc = ahead.removeAt(ahead.size - 1); reload(true) } })
        heading = ui.text(16f, face = ui.bold).apply { isSingleLine = true; ellipsize = TextUtils.TruncateAt.MIDDLE }
        tools.addView(heading, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginStart = ui.dp(8) })
        spinner = ProgressBar(this).apply { visibility = View.GONE }
        tools.addView(spinner, LinearLayout.LayoutParams(ui.dp(18), ui.dp(18)).apply { marginEnd = ui.dp(8) })
        viewGlyph = tool(if (icons) "list" else "icons", "Widok") { icons = !icons; viewGlyph.setImageDrawable(glyph(if (icons) "list" else "icons")); render(focusKeys[loc.id], false) }
        tools.addView(viewGlyph)
        tools.addView(tool("sort", "Sortuj") { sortMenu(it) })
        tools.addView(tool("newfolder", "Nowy folder") { newFolder() })
        tools.addView(tool("search", "Szukaj") { search() })
        tools.addView(tool("more", "Więcej") { folderMenu(it) })
        main.addView(tools, LinearLayout.LayoutParams(MATCH_PARENT, ui.dp(48)))
        main.addView(View(this).apply { setBackgroundColor(ui.c.line) }, LinearLayout.LayoutParams(MATCH_PARENT, ui.dp(1)))

        header = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(ui.dp(20), ui.dp(14), ui.dp(20), ui.dp(2)) }
        main.addView(header, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        columns = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(ui.dp(46), 0, ui.dp(20), 0) }
        for ((t, w) in listOf("Nazwa" to 0, "Data zmiany" to DATE_W, "Rozmiar" to SIZE_W, "Rodzaj" to KIND_W))
            columns.addView(ui.text(11f, ui.c.dim, ui.medium).apply { text = t }, LinearLayout.LayoutParams(ui.dp(w), WRAP_CONTENT, if (w == 0) 1f else 0f))
        main.addView(columns, LinearLayout.LayoutParams(MATCH_PARENT, ui.dp(24)))

        val body = FrameLayout(this)
        layout = GridLayoutManager(this, 1)
        grid = RecyclerView(this).apply { layoutManager = layout; adapter = entryAdapter; itemAnimator = null; clipToPadding = false }
        body.addView(grid, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        empty = ui.text(14f, ui.c.dim).apply {
            gravity = Gravity.CENTER; isFocusable = true; isClickable = true; visibility = View.GONE
            background = ui.focusable(ui.c.hover, 10f)
            setPadding(ui.dp(24), ui.dp(16), ui.dp(24), ui.dp(16))
            setOnClickListener { folderMenu(it) }
        }
        body.addView(empty, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.CENTER))
        share = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; visibility = View.GONE }
        body.addView(share, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        main.addView(body, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))

        main.addView(View(this).apply { setBackgroundColor(ui.c.line) }, LinearLayout.LayoutParams(MATCH_PARENT, ui.dp(1)))
        val foot = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setBackgroundColor(ui.c.toolbar); setPadding(ui.dp(14), 0, ui.dp(14), 0) }
        crumbs = ui.text(11f, ui.c.dim).apply { isSingleLine = true; ellipsize = TextUtils.TruncateAt.START }
        status = ui.text(11f, ui.c.dim).apply { isSingleLine = true }
        foot.addView(crumbs, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)); foot.addView(status)
        main.addView(foot, LinearLayout.LayoutParams(MATCH_PARENT, ui.dp(24)))

        jobCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; background = ui.round(ui.c.menu, 12f, ui.c.line); elevation = ui.dp(24).toFloat()
            setPadding(ui.dp(14), ui.dp(11), ui.dp(14), ui.dp(11)); visibility = View.GONE
        }
        jobTitle = ui.text(12.5f, face = ui.medium).apply { maxLines = 2 }
        jobText = ui.text(11f, ui.c.dim).apply { isSingleLine = true }
        jobBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { progressTintList = android.content.res.ColorStateList.valueOf(ui.c.accent) }
        jobCard.addView(jobTitle); jobCard.addView(jobBar, LinearLayout.LayoutParams(MATCH_PARENT, ui.dp(12))); jobCard.addView(jobText)
        root.addView(jobCard, FrameLayout.LayoutParams(ui.dp(300), WRAP_CONTENT, Gravity.BOTTOM or Gravity.END).apply { setMargins(0, 0, ui.dp(36), ui.dp(56)) })
        setContentView(root)
    }

    private fun glyph(name: String) = Glyph(name) { ui.c.dim }

    private fun tool(name: String, label: String, action: (View) -> Unit) = ImageView(this).apply {
        setImageDrawable(glyph(name)); contentDescription = label
        background = ui.focusable(ui.c.accent, 7f)
        setPadding(ui.dp(6), ui.dp(6), ui.dp(6), ui.dp(6))
        isFocusable = true; isClickable = true
        setOnClickListener { action(it) }
        layoutParams = LinearLayout.LayoutParams(ui.dp(32), ui.dp(32)).apply { marginStart = ui.dp(3) }
    }

    private fun pic(res: Int): Drawable = getDrawable(res)!!
    private fun toast(t: String) = Toast.makeText(this, t, Toast.LENGTH_LONG).show()
    private fun size(b: Long): String = Formatter.formatShortFileSize(this, b)
    private fun plural(n: Int, one: String, few: String, many: String) =
        "$n " + if (n == 1) one else if (n % 10 in 2..4 && n % 100 !in 12..14) few else many
    private fun items(n: Int) = plural(n, "element", "elementy", "elementów")

    private fun start(i: Intent, quiet: Boolean = false): Boolean = try { startActivity(i); true }
    catch (e: ActivityNotFoundException) { if (!quiet) toast("Na telewizorze nie ma aplikacji, która to otworzy"); false }
    catch (e: SecurityException) { if (!quiet) toast("System nie pozwolił tego otworzyć"); false }

    // ---------------------------------------------------------------- sidebar

    private fun buildSide() {
        fun cat(c: Category, res: Int) = SideItem(c.title, { pic(res) }, Loc.Cat(c))
        val list = ArrayList<SideItem>()
        list += SideItem("Start", { pic(R.drawable.mac_finder) }, Loc.Start)
        list += SideItem("Miejsca", null)
        for (v in volumes) list += SideItem(v.name, { MacIcon(if (v.primary) MacIcon.Shape.DRIVE else MacIcon.Shape.USB) }, folder(v.dir))
        for (s in networkStorages()) s.path?.let { p -> list += SideItem(s.getName(this), { MacIcon(MacIcon.Shape.SERVER) }, Loc.Folder(p)) }
        list += SideItem("Sieć", { pic(R.drawable.mac_airport_utility) }, Loc.Network)
        list += SideItem("Ulubione", null)
        downloads()?.let { d -> list += SideItem("Pobrane", { MacIcon(MacIcon.Shape.FOLDER, "↓") }, folder(d)) }
        list += cat(Category.IMAGES, R.drawable.mac_photos)
        list += cat(Category.AUDIO, R.drawable.mac_music)
        list += cat(Category.VIDEO, R.drawable.mac_tv)
        list += cat(Category.DOCS, R.drawable.mac_notes)
        list += SideItem("Nowe pliki", { pic(R.drawable.mac_clock) }, Loc.Recent)
        val marks = Settings.BOOKMARK_DIRECTORIES.valueCompat.filter { !it.path.isLinuxPath || it.path.toFile().exists() }
        if (marks.isNotEmpty()) {
            list += SideItem("Zakładki", null)
            for (b in marks) list += SideItem(b.name, { MacIcon(MacIcon.Shape.STAR) }, Loc.Folder(b.path), menu = {
                dialogs.menu(side.focusedChild, b.name, listOf(Cmd("Usuń zakładkę") { BookmarkDirectories.remove(b); side.post { side.getChildAt(0)?.requestFocus() } }))
            })
        }
        list += SideItem("Narzędzia", null)
        list += SideItem("Aplikacje", { pic(R.drawable.mac_app_store) }, Loc.Apps)
        list += SideItem("Analiza pamięci", { pic(R.drawable.mac_disk_utility) }, Loc.Analysis)
        list += SideItem("Dostęp z sieci", { pic(R.drawable.mac_screen_sharing) }, Loc.Share)
        list += SideItem("Historia", { pic(R.drawable.mac_time_machine) }, Loc.History)
        list += SideItem("Kosz", { pic(R.drawable.mac_trash) }, Loc.Bin)
        list += SideItem("Ustawienia", { pic(R.drawable.mac_system_settings) }, action = { settingsMenu(side.focusedChild) })
        val focused = side.focusedChild?.let { side.getChildAdapterPosition(it) } ?: -1
        val name = sides.getOrNull(focused)?.title
        sides = list
        sideAdapter.notifyDataSetChanged()
        if (focused >= 0) side.post { focusSide(sides.indexOfFirst { it.title == name }) }
    }

    /** The sidebar item to highlight: this place, or the nearest one it was reached from. */
    private fun currentSide(): String? = (listOf(loc) + back.reversed()).firstOrNull { l -> sides.any { it.loc?.id == l.id } }?.id

    private fun focusSide(position: Int) {
        val p = if (position in sides.indices && !sides[position].isHeader) position else 0
        side.scrollToPosition(p)
        side.post { side.findViewHolderForAdapterPosition(p)?.itemView?.requestFocus() }
    }

    private val sideAdapter = object : RecyclerView.Adapter<Holder>() {
        override fun getItemCount() = sides.size
        override fun getItemViewType(position: Int) = if (sides[position].isHeader) 0 else 1
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            if (viewType == 0) return Holder(ui.text(10.5f, ui.c.dim, ui.bold).apply {
                setPadding(ui.dp(9), ui.dp(12), 0, ui.dp(4)); layoutParams = RecyclerView.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
            })
            val row = LinearLayout(parent.context).apply {
                gravity = Gravity.CENTER_VERTICAL; isFocusable = true; isClickable = true
                setPadding(ui.dp(8), 0, ui.dp(8), 0)
                layoutParams = RecyclerView.LayoutParams(MATCH_PARENT, ui.dp(28))
                addView(ImageView(context), LinearLayout.LayoutParams(ui.dp(20), ui.dp(20)))
                addView(ui.text(13f, face = ui.medium).apply {
                    isDuplicateParentStateEnabled = true; setTextColor(ui.focusText(ui.c.text)); isSingleLine = true; ellipsize = TextUtils.TruncateAt.END
                }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginStart = ui.dp(8) })
            }
            return Holder(row)
        }
        override fun onBindViewHolder(h: Holder, position: Int) {
            val item = sides[position]
            if (item.isHeader) { (h.itemView as TextView).text = item.title; return }
            val row = h.itemView as LinearLayout
            (row.getChildAt(0) as ImageView).setImageDrawable(item.icon!!())
            (row.getChildAt(1) as TextView).text = item.title
            row.background = ui.focusable(ui.c.accent, 7f, if (item.loc != null && item.loc.id == currentSide()) ui.c.hover else 0)
            row.setOnClickListener { item.action?.invoke() ?: item.loc?.let { jump(it) } }
            row.setOnLongClickListener { item.menu?.invoke(); item.menu != null }
        }
    }

    // ---------------------------------------------------------------- going places

    private fun folder(f: File) = Loc.Folder(Paths.get(f.path))
    private fun downloads() = volumes.firstOrNull { it.primary }?.let { File(it.dir, Environment.DIRECTORY_DOWNLOADS) }?.takeIf { it.isDirectory }
    private fun networkStorages() = Settings.STORAGES.valueCompat.filter { it !is DeviceStorage }

    /** From the sidebar: a fresh start, so Back does not wander through old places. */
    private fun jump(to: Loc) {
        rememberFocus(); back.clear(); ahead.clear()
        if (loc != Loc.Start && to != Loc.Start) back.add(Loc.Start)
        loc = to; reload(true); sideAdapter.notifyDataSetChanged()
    }

    private fun go(to: Loc) { rememberFocus(); back.add(loc); ahead.clear(); loc = to; reload(true) }
    private fun goBack() { rememberFocus(); ahead.add(loc); loc = back.removeAt(back.size - 1); reload(true) }

    private fun focusedEntry(): Entry? = grid.focusedChild?.let { entries.getOrNull(grid.getChildAdapterPosition(it)) }
    private fun rememberFocus() { if (!stale) focusedEntry()?.let { focusKeys[loc.id] = it.key } }

    /** Reads the current place; the old content stays until the new one is ready so that focus never gets lost. */
    private fun reload(focus: Boolean) {
        loading?.cancel(); observer?.close(); observer = null
        if (focus) { chosen.clear(); stale = true; want = null } else if (!stale) rememberFocus()
        val at = loc
        val moved = stale
        spinner.visible(true)
        loading = lifecycleScope.launch {
            var error: String? = null
            val list = try { withContext(Dispatchers.IO) { load(at) } }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { e.printStackTrace(); error = "Nie udało się otworzyć tego miejsca.\n${e.localizedMessage ?: e.javaClass.simpleName}"; emptyList() }
            ensureActive()
            spinner.visible(false)
            entries = list
            chosen.retainAll(list.mapTo(HashSet()) { it.key })
            shown = true; stale = false
            render(focusKeys[at.id], focus || moved, error)
            if (at is Loc.Folder && !at.path.isArchivePath) observer = PathObserver(at.path) { if (loc === at) reload(false) }
        }
    }

    private suspend fun scanned(): ScanResult = scanLock.withLock { scan ?: Scanner.scan(roots).also { scan = it } }

    private fun visibleName(n: String) = hidden || !n.startsWith(".")

    private suspend fun load(at: Loc): List<Entry> = when (at) {
        Loc.Start -> startEntries()
        is Loc.Folder -> {
            val out = ArrayList<Entry>()
            at.path.newDirectoryStream().use { s ->
                for (p in s) {
                    coroutineContext.ensureActive()
                    if (!visibleName(p.name)) continue
                    try { out += entry(p.loadFileItem()) } catch (e: java.io.IOException) { e.printStackTrace() }
                }
            }
            note(at.path)
            sorted(out)
        }
        is Loc.Cat -> sorted(fromFound(scanned().files[at.category].orEmpty().sortedByDescending { it.date }.take(3000)))
        Loc.Recent -> fromFound(scanned().all.filter { it.date > System.currentTimeMillis() - 14 * DAY }.sortedByDescending { it.date }.take(500))
        Loc.Analysis -> { val s = scanned(); fromFound((s.folders.take(12) + s.all.sortedByDescending { it.size }.take(100)), true) }
        Loc.Apps -> sorted(apps())
        Loc.Bin -> Trash.list(roots).map { t ->
            val dir = t.file.isDirectory
            Entry(t.holder.path, t.file.name, if (dir) "Folder" else "Plik ${t.file.extension.uppercase()}", { iconFor(t.file.name, dir) },
                "Usunięto " + dates.format(Date(t.deletedAt)), if (dir) -1 else t.file.length(), t.deletedAt, trash = t)
        }
        Loc.History -> prefs.getString("history", "")!!.split("\n").filter { it.isNotEmpty() }.map(::File).filter { it.exists() }.mapNotNull(::fromFile)
        Loc.Network -> networkStorages().map { s ->
            Entry("s${s.id}", s.getName(this), "Serwer", { MacIcon(MacIcon.Shape.SERVER) }, s.description, storage = s, open = { s.path?.let { go(Loc.Folder(it)) } })
        } + Entry("add", "Połącz z serwerem…", "", { MacIcon(MacIcon.Shape.ADD) }, "SMB, FTP, SFTP, WebDAV", open = { start(Intent(this, AddStorageDialogActivity::class.java)) })
        Loc.Share -> emptyList()
        is Loc.Search -> { val out = ArrayList<Entry>(); find(at.base, at.query.lowercase(), out, 0); sorted(out) }
    }

    private suspend fun find(dir: Path, q: String, out: MutableList<Entry>, depth: Int) {
        if (depth > 30 || out.size >= 500) return
        val sub = ArrayList<Path>()
        try {
            dir.newDirectoryStream().use { s ->
                for (p in s) {
                    coroutineContext.ensureActive()
                    if (!visibleName(p.name)) continue
                    val f = try { p.loadFileItem() } catch (e: java.io.IOException) { continue }
                    if (p.name.lowercase().contains(q)) out += entry(f, p.parent?.toString().orEmpty())
                    if (f.attributesNoFollowLinks.isDirectory) sub.add(p)
                    if (out.size >= 500) return
                }
            }
        } catch (e: java.io.IOException) { return }  // a folder without access is skipped
        for (p in sub) find(p, q, out, depth + 1)
    }

    private suspend fun startEntries(): List<Entry> {
        val s = scanned()
        val out = ArrayList<Entry>()
        for (v in volumes) {
            val f = StatFs(v.dir.path)
            out += Entry(v.dir.path, v.name, "Dysk", { MacIcon(if (v.primary) MacIcon.Shape.DRIVE else MacIcon.Shape.USB) },
                "${size(f.availableBytes)} wolne", open = { go(folder(v.dir)) })
        }
        fun tile(name: String, sub: String, to: Loc, icon: () -> Drawable) { out += Entry("t:$name", name, "", icon, sub, open = { go(to) }) }
        downloads()?.let { d -> tile("Pobrane", items(d.list()?.count { !it.startsWith(".") } ?: 0), folder(d)) { MacIcon(MacIcon.Shape.FOLDER, "↓") } }
        fun cat(c: Category, res: Int) = tile(c.title, "${size(s.size(c))} · ${s.count(c)}", Loc.Cat(c)) { pic(res) }
        cat(Category.IMAGES, R.drawable.mac_photos); cat(Category.AUDIO, R.drawable.mac_music); cat(Category.VIDEO, R.drawable.mac_tv)
        cat(Category.DOCS, R.drawable.mac_notes); cat(Category.ARCHIVES, R.drawable.mac_archive_utility)
        tile("Aplikacje", plural(userApps().size, "aplikacja", "aplikacje", "aplikacji"), Loc.Apps) { pic(R.drawable.mac_app_store) }
        tile("Nowe pliki", "Ostatnie 14 dni", Loc.Recent) { pic(R.drawable.mac_clock) }
        volumes.firstOrNull { it.primary }?.let { v ->
            val f = StatFs(v.dir.path)
            tile("Analiza pamięci", "Zajęte ${100 - f.availableBytes * 100 / maxOf(1, f.totalBytes)}%", Loc.Analysis) { pic(R.drawable.mac_disk_utility) }
        }
        tile("Sieć", "SMB, FTP, WebDAV", Loc.Network) { pic(R.drawable.mac_airport_utility) }
        tile("Dostęp z sieci", "Pliki TV na komputerze", Loc.Share) { pic(R.drawable.mac_screen_sharing) }
        val bin = Trash.list(roots).size
        tile("Kosz", if (bin == 0) "Pusty" else items(bin), Loc.Bin) { pic(R.drawable.mac_trash) }
        return out
    }

    private fun userApps() = packageManager.getInstalledApplications(0).filter { it.flags and ApplicationInfo.FLAG_SYSTEM == 0 }

    private fun apps(): List<Entry> = userApps().map { a ->
        val bytes = File(a.sourceDir).length() + a.splitSourceDirs.orEmpty().sumOf { File(it).length() }
        val p = try { packageManager.getPackageInfo(a.packageName, 0) } catch (e: PackageManager.NameNotFoundException) { null }
        Entry(a.packageName, a.loadLabel(packageManager).toString(), "Aplikacja", { pic(R.drawable.mac_app_store) },
            "${size(bytes)} · ${p?.versionName.orEmpty()}", bytes, p?.lastUpdateTime ?: 0, app = a)
    }

    private fun fromFile(f: File): Entry? = try { entry(Paths.get(f.path).loadFileItem(), f.parent.orEmpty()) } catch (e: java.io.IOException) { null }
    private fun fromFound(list: List<Found>, folderSize: Boolean = false) = list.mapNotNull { x ->
        val e = fromFile(x.file) ?: return@mapNotNull null
        if (folderSize && e.isFolder) Entry(e.key, e.name, e.kind, e.icon, e.sub, x.size, e.date, e.file) else e
    }

    private fun entry(f: FileItem, sub: String? = null): Entry {
        val a = f.attributes; val dir = a.isDirectory
        val date = a.lastModifiedTime().toMillis()
        val ext = f.name.substringAfterLast('.', "")
        return Entry(f.path.toUri().toString(), f.name, if (dir) "Folder" else if (ext.isEmpty()) "Plik" else "Plik ${ext.uppercase()}",
            { iconFor(f.name, dir) }, sub ?: if (dir) "" else size(a.size()), if (dir) -1 else a.size(), date, f)
    }

    private fun iconFor(name: String, dir: Boolean): Drawable =
        if (dir) MacIcon(MacIcon.Shape.FOLDER) else MacIcon(MacIcon.Shape.DOC, name.substringAfterLast('.', ""), Category.of(name).color)

    private fun sorted(list: List<Entry>): List<Entry> {
        val names = Collator.getInstance(Locale("pl"))
        val by: Comparator<Entry> = when (sort) {
            Sort.NAME -> Comparator { a, b -> names.compare(a.name, b.name) }
            Sort.DATE -> compareBy { it.date }
            Sort.SIZE -> compareBy { it.size }
            Sort.KIND -> Comparator<Entry> { a, b -> names.compare(a.kind, b.kind) }.thenComparator { a, b -> names.compare(a.name, b.name) }
        }
        return list.sortedWith(compareByDescending<Entry> { it.isFolder }.then(if (down) by.reversed() else by))
    }

    /** Remembers local files and folders for the History place. */
    private fun note(p: Path) {
        if (!p.isLinuxPath || volumes.any { it.dir.path == p.toString() } || p.toString().contains('\n')) return
        val old = prefs.getString("history", "")!!.split("\n").filter { it.isNotEmpty() && it != p.toString() }
        prefs.edit().putString("history", (listOf(p.toString()) + old).take(60).joinToString("\n")).apply()
    }

    // ---------------------------------------------------------------- content

    private fun title(l: Loc): String = when (l) {
        Loc.Start -> "Start"
        is Loc.Folder -> volumes.firstOrNull { it.dir.path == l.path.toString() }?.name
            ?: networkStorages().firstOrNull { it.path == l.path }?.getName(this) ?: l.path.name.ifEmpty { if (l.path.isArchivePath) l.path.archiveFile.name else "/" }
        is Loc.Cat -> l.category.title
        Loc.Recent -> "Nowe pliki"; Loc.Apps -> "Aplikacje"; Loc.Analysis -> "Analiza pamięci"; Loc.Bin -> "Kosz"
        Loc.History -> "Historia"; Loc.Network -> "Sieć"; Loc.Share -> "Dostęp z sieci"
        is Loc.Search -> "Szukaj: „${l.query}”"
    }

    private fun render(key: String?, focus: Boolean, error: String? = null) {
        val hadFocus = grid.hasFocus() || empty.hasFocus() || share.hasFocus()
        val oldPos = grid.focusedChild?.let { grid.getChildAdapterPosition(it) } ?: 0
        heading.text = title(loc)
        if (!side.hasFocus()) sideAdapter.notifyDataSetChanged()
        val list = asList
        columns.visible(list && entries.isNotEmpty() && loc != Loc.Share)
        val pad = if (list) ui.dp(10) else ui.dp(14)
        grid.setPadding(pad, if (list) 0 else ui.dp(10), pad, ui.dp(14))
        layout.spanCount = if (list) 1 else COLUMNS
        if (loc == Loc.Analysis) showBars() else header.visible(false)
        entryAdapter.notifyDataSetChanged()
        share.visible(loc == Loc.Share)
        grid.visible(entries.isNotEmpty())
        empty.visible(entries.isEmpty() && loc != Loc.Share)
        empty.text = error ?: when (loc) {
            Loc.Bin -> "Kosz jest pusty"; Loc.History -> "Historia jest pusta"; is Loc.Search -> "Nic nie znaleziono"
            is Loc.Folder -> "Folder jest pusty\nOK: wklej lub utwórz folder"; else -> "Nic tu nie ma"
        }
        updateStatus()
        if (loc == Loc.Share) showShare()
        val made = entries.indexOfFirst { it.key == want }
        if (made >= 0) { want = null; focusContent(made); return }
        if (focus || hadFocus) {
            val p = entries.indexOfFirst { it.key == key }.let { if (it >= 0) it else if (focus) 0 else oldPos.coerceIn(0, maxOf(0, entries.size - 1)) }
            focusContent(p)
        }
    }

    private fun focusContent(position: Int) {
        if (loc == Loc.Share) { share.findViewWithTag<View>("go")?.requestFocus(); return }
        if (entries.isEmpty()) { empty.requestFocus(); return }
        layout.scrollToPositionWithOffset(position, if (position < layout.spanCount) 0 else ui.dp(90))
        grid.post { grid.findViewHolderForAdapterPosition(position)?.itemView?.requestFocus() }
    }

    private fun updateStatus() {
        val at = loc
        crumbs.text = when (at) {
            is Loc.Folder -> {
                val outer = if (at.path.isArchivePath) at.path.archiveFile else at.path
                val v = volumes.firstOrNull { outer.toString() == it.dir.path || outer.toString().startsWith(it.dir.path + "/") }
                val full = outer.toString() + if (at.path.isArchivePath) "/" + at.path.toString() else ""
                if (outer.isLinuxPath && v != null) (listOf(v.name) + full.removePrefix(v.dir.path).split("/").filter { it.isNotEmpty() }).joinToString("  ›  ")
                else Uri.decode(at.path.toUri().toString())
            }
            is Loc.Search -> "Wyniki w: " + at.base.name
            else -> "OK: otwórz   ·   przytrzymaj OK: menu"
        }
        val parts = ArrayList<String>()
        if (clip.isNotEmpty()) parts += (if (clipCut) "Do przeniesienia: " else "Do skopiowania: ") + clip.size
        if (chosen.isNotEmpty()) parts += "Zaznaczono ${chosen.size} z ${entries.size}" else if (entries.isNotEmpty()) parts += items(entries.size)
        val dir = (at as? Loc.Folder)?.path
        if (dir != null && dir.isLinuxPath) try { parts += "${size(StatFs(dir.toString()).availableBytes)} dostępne" } catch (_: IllegalArgumentException) {}
        status.text = parts.joinToString("  ·  ")
    }

    private fun showBars() {
        val s = scan ?: return
        header.removeAllViews()
        for (v in volumes) {
            val f = StatFs(v.dir.path)
            val used = f.totalBytes - f.availableBytes
            val mine = s.all.filter { it.file.path.startsWith(v.dir.path + "/") }
            val parts = Category.entries.map { c -> val n = mine.filter { Category.of(it.file.name) == c }.sumOf { it.size }; StorageBar.Part(c.title, n, c.color, size(n)) }.sortedByDescending { it.size }
            val rest = used - parts.sumOf { it.size }
            header.addView(StorageBar(ui).apply {
                set(v.name, "Zajęte ${size(used)} z ${size(f.totalBytes)}, wolne ${size(f.availableBytes)}", f.totalBytes,
                    listOf(StorageBar.Part(if (v.primary) "System i aplikacje" else "Pozostałe", rest, 0xFF8E8E93.toInt(), size(rest))) + parts)
            }, LinearLayout.LayoutParams(MATCH_PARENT, ui.dp(72)))
        }
        header.visible(true)
    }

    private class Holder(view: View) : RecyclerView.ViewHolder(view)

    private class Cell(view: View, val icon: ImageView, val name: TextView, val sub: TextView?, val date: TextView?, val size: TextView?, val kind: TextView?, val mark: TextView) : RecyclerView.ViewHolder(view)

    private fun repaint() = entryAdapter.notifyItemRangeChanged(0, entries.size, "mark")

    private val entryAdapter = object : RecyclerView.Adapter<Cell>() {
        override fun getItemCount() = entries.size
        override fun getItemViewType(position: Int) = if (asList) 1 else 0
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = if (viewType == 1) row() else tile()

        private fun mark() = ui.text(11f, 0xFFFFFFFF.toInt(), ui.bold).apply { text = "✓"; gravity = Gravity.CENTER; background = ui.round(ui.c.accent, 9f, 0xFFFFFFFF.toInt()) }

        private fun tile(): Cell {
            val icon = ImageView(this@TvActivity)
            val box = FrameLayout(this@TvActivity).apply {
                isDuplicateParentStateEnabled = true; background = ui.focusable(ui.c.hover, 10f)
                addView(icon, FrameLayout.LayoutParams(ui.dp(62), ui.dp(62), Gravity.CENTER))
            }
            val mark = mark(); box.addView(mark, FrameLayout.LayoutParams(ui.dp(18), ui.dp(18), Gravity.TOP or Gravity.END))
            val name = ui.text(12.5f, face = ui.medium).apply {
                isDuplicateParentStateEnabled = true; setTextColor(ui.focusText(ui.c.text)); background = ui.focusable(ui.c.accent, 5f)
                gravity = Gravity.CENTER; maxLines = 2; ellipsize = TextUtils.TruncateAt.MIDDLE; setPadding(ui.dp(6), ui.dp(2), ui.dp(6), ui.dp(3))
            }
            val sub = ui.text(10.5f, ui.c.dim).apply { gravity = Gravity.CENTER; isSingleLine = true; ellipsize = TextUtils.TruncateAt.START }
            val v = LinearLayout(this@TvActivity).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; isFocusable = true; isClickable = true
                setPadding(ui.dp(4), ui.dp(5), ui.dp(4), ui.dp(5))
                addView(box, LinearLayout.LayoutParams(ui.dp(76), ui.dp(74)))
                addView(name, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { topMargin = ui.dp(4) })
                addView(sub, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { topMargin = ui.dp(2) })
                layoutParams = RecyclerView.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
            }
            return Cell(v, icon, name, sub, null, null, null, mark)
        }

        private fun row(): Cell {
            fun col(dim: Boolean) = ui.text(12.5f).apply {
                isDuplicateParentStateEnabled = true; setTextColor(ui.focusText(if (dim) ui.c.dim else ui.c.text)); isSingleLine = true; ellipsize = TextUtils.TruncateAt.MIDDLE
            }
            val icon = ImageView(this@TvActivity); val mark = mark(); val name = col(false); val date = col(true); val size = col(true); val kind = col(true)
            val box = FrameLayout(this@TvActivity).apply {
                addView(icon, FrameLayout.LayoutParams(ui.dp(22), ui.dp(22), Gravity.CENTER)); addView(mark, FrameLayout.LayoutParams(ui.dp(18), ui.dp(18), Gravity.CENTER))
            }
            val v = LinearLayout(this@TvActivity).apply {
                gravity = Gravity.CENTER_VERTICAL; isFocusable = true; isClickable = true; setPadding(ui.dp(6), 0, ui.dp(10), 0)
                addView(box, LinearLayout.LayoutParams(ui.dp(24), ui.dp(24)))
                addView(name, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginStart = ui.dp(6); marginEnd = ui.dp(10) })
                addView(date, LinearLayout.LayoutParams(ui.dp(DATE_W), WRAP_CONTENT)); addView(size, LinearLayout.LayoutParams(ui.dp(SIZE_W), WRAP_CONTENT))
                addView(kind, LinearLayout.LayoutParams(ui.dp(KIND_W), WRAP_CONTENT))
                layoutParams = RecyclerView.LayoutParams(MATCH_PARENT, ui.dp(30))
            }
            return Cell(v, icon, name, null, date, size, kind, mark)
        }

        override fun onBindViewHolder(h: Cell, position: Int, payloads: List<Any>) {
            if (payloads.isEmpty()) onBindViewHolder(h, position) else h.mark.visible(entries[position].key in chosen)
        }

        override fun onBindViewHolder(h: Cell, position: Int) {
            val e = entries[position]
            h.name.text = e.name
            h.sub?.apply { text = e.sub; visible(e.sub.isNotEmpty()) }
            h.date?.text = if (e.date > 0) dates.format(Date(e.date)) else ""
            h.size?.text = if (e.size >= 0) size(e.size) else "—"
            h.kind?.text = e.kind
            h.mark.visible(e.key in chosen)
            if (asList) h.itemView.background = ui.focusable(ui.c.accent, 6f, if (position % 2 == 1) ui.c.stripe else 0)
            h.icon.dispose()
            val icon = e.icon()
            h.icon.setImageDrawable(icon)
            val f = e.file
            if (e.app != null) h.icon.load(AppIconPackageName(e.app.packageName)) { placeholder(icon) }
            else if (f != null && !e.isFolder && !f.mimeType.isAudio && f.supportsThumbnail) h.icon.load(f.path to f.attributes) { placeholder(icon); error(icon) }
            h.itemView.setOnClickListener { if (chosen.isNotEmpty()) toggle(e) else open(e) }
            h.itemView.setOnLongClickListener { itemMenu(e, it); true }
        }
    }

    private fun toggle(e: Entry) {
        if (e.file == null && e.trash == null) return
        if (!chosen.remove(e.key)) chosen.add(e.key)
        repaint(); updateStatus()
    }

    // ---------------------------------------------------------------- keys

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val k = event.keyCode
        if ((k == KeyEvent.KEYCODE_ENTER || k == KeyEvent.KEYCODE_DPAD_CENTER || k == KeyEvent.KEYCODE_NUMPAD_ENTER) && System.currentTimeMillis() - dialogs.submittedAt < 700) return true
        if (k == KeyEvent.KEYCODE_MENU) {
            if (event.action == KeyEvent.ACTION_UP) focusedEntry()?.let { itemMenu(it, grid.focusedChild) } ?: folderMenu(tools.getChildAt(tools.childCount - 1))
            return true
        }
        if (event.action != KeyEvent.ACTION_DOWN) return super.dispatchKeyEvent(event)
        val content = grid.hasFocus() || empty.hasFocus() || share.hasFocus()
        if (content) {
            val pos = grid.focusedChild?.let { grid.getChildAdapterPosition(it) } ?: 0
            val span = layout.spanCount
            if (share.hasFocus() && (k == KeyEvent.KEYCODE_DPAD_LEFT || k == KeyEvent.KEYCODE_DPAD_RIGHT)) {
                val v = share.findFocus(); val row = v.parent as? LinearLayout
                val next = row?.getChildAt(row.indexOfChild(v) + if (k == KeyEvent.KEYCODE_DPAD_LEFT) -1 else 1)
                if (next != null) { next.requestFocus(); return true }
            }
            when (k) {
                KeyEvent.KEYCODE_DPAD_LEFT -> if (pos % span == 0) {
                    rememberFocus(); focusSide(sides.indexOfFirst { it.loc?.id == loc.id }.let { if (it < 0) sides.indexOfFirst { s -> s.loc?.id == back.firstOrNull { b -> b != Loc.Start }?.id } else it }); return true
                }
                KeyEvent.KEYCODE_DPAD_RIGHT -> if (pos % span == span - 1 || pos >= entries.size - 1) return true
                KeyEvent.KEYCODE_DPAD_UP -> if (pos < span) { rememberFocus(); tools.getChildAt(0).requestFocus(); return true }
                KeyEvent.KEYCODE_DPAD_DOWN -> if (grid.hasFocus()) {
                    if (pos / span >= (entries.size - 1) / span) return true
                    if (pos + span >= entries.size) { focusContent(entries.size - 1); return true }  // a shorter last row
                } else return true
            }
        } else if (tools.hasFocus()) {
            when (k) {
                KeyEvent.KEYCODE_DPAD_DOWN -> { focusContent(entries.indexOfFirst { it.key == focusKeys[loc.id] }.coerceAtLeast(0)); return true }
                KeyEvent.KEYCODE_DPAD_UP -> return true
                KeyEvent.KEYCODE_DPAD_LEFT -> if (tools.focusedChild === tools.getChildAt(0)) { focusSide(0); return true }
            }
        } else if (side.hasFocus()) {
            when (k) {
                KeyEvent.KEYCODE_DPAD_RIGHT -> { focusContent(entries.indexOfFirst { it.key == focusKeys[loc.id] }.coerceAtLeast(0)); return true }
                KeyEvent.KEYCODE_DPAD_LEFT -> return true
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> {
                    val step = if (k == KeyEvent.KEYCODE_DPAD_UP) -1 else 1
                    var p = side.getChildAdapterPosition(side.focusedChild ?: return true) + step
                    if (p in sides.indices && sides[p].isHeader) p += step
                    if (p in sides.indices) {
                        if (p <= 1) side.scrollToPosition(0)
                        val v = side.findViewHolderForAdapterPosition(p)?.itemView
                        if (v != null) v.requestFocus() else focusSide(p)
                    }
                    return true
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    // ---------------------------------------------------------------- opening

    private fun open(e: Entry) {
        if (stale) return
        e.open?.let { it(); return }
        e.app?.let { a -> launchApp(a); return }
        e.trash?.let { itemMenu(e, grid.focusedChild); return }
        val f = e.file ?: return
        val t = f.mimeType
        when {
            e.isFolder -> go(Loc.Folder(f.path))
            t.isApk && !f.path.isArchivePath -> dialogs.alert(MacIcon(MacIcon.Shape.DOC, "APK", Category.APKS.color), "Zainstalować „${f.name}”?",
                "Instaluj tylko pliki z zaufanych źródeł.", "Anuluj" to {}, "Zainstaluj" to { start(f.path.fileProviderUri.createInstallPackageIntent()) })
            DocActivity.handles(f.name) -> { note(f.path); DocActivity.file = f; start(Intent(this, DocActivity::class.java)) }
            f.isArchiveFile -> go(Loc.Folder(f.listablePath))
            f.path.isArchivePath -> FileJobService.open(f.path, t, false, this)
            t.isImage || t.isPdf || t.isMedia -> {
                note(f.path)
                val all = if (t.isPdf || t.isVideo) listOf(f) else entries.mapNotNull { it.file }.filter { if (t.isImage) it.mimeType.isImage else it.mimeType.isAudio }
                ViewerActivity.files = all; ViewerActivity.index = all.indexOf(f).coerceAtLeast(0)
                start(Intent(this, ViewerActivity::class.java))
            }
            t.value.startsWith("text/") || t.value in TEXT -> {
                note(f.path)
                start(f.path.fileProviderUri.createViewIntent(t).setClass(this, TextEditorActivity::class.java).addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION).apply { extraPath = f.path })
            }
            else -> openWith(f, false)
        }
    }

    private fun openWith(f: FileItem, choose: Boolean) {
        if (f.path.isArchivePath) { FileJobService.open(f.path, f.mimeType, choose, this); return }
        note(f.path)
        val i = f.path.fileProviderUri.createViewIntent(f.mimeType).addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION).apply { extraPath = f.path }
        start(if (choose) Intent.createChooser(i, "Otwórz za pomocą") else i)
    }

    private fun launchApp(a: ApplicationInfo) {
        val i = packageManager.getLeanbackLaunchIntentForPackage(a.packageName) ?: packageManager.getLaunchIntentForPackage(a.packageName)
        if (i != null) start(i) else toast("Tej aplikacji nie da się uruchomić")
    }

    // ---------------------------------------------------------------- menus

    private fun itemMenu(e: Entry, anchor: View?) {
        if (stale) return
        val picked = entries.filter { it.key in chosen }.ifEmpty { listOf(e) }
        when {
            e.app != null -> dialogs.menu(anchor, e.name, listOf(
                Cmd("Otwórz") { launchApp(e.app) },
                Cmd("Informacje systemowe") { start(Intent(SystemSettings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${e.app.packageName}"))) },
                if (e.app.splitSourceDirs.isNullOrEmpty()) Cmd("Zapisz plik APK w Pobranych") { saveApk(e) } else null,
                Cmd("Odinstaluj…") { start(Intent(Intent.ACTION_DELETE, Uri.parse("package:${e.app.packageName}"))) }))
            e.trash != null -> {
                val list = picked.mapNotNull { it.trash }
                dialogs.menu(anchor, if (list.size > 1) items(list.size) else e.name, listOf(
                    Cmd("Przywróć") { restore(list) },
                    Cmd(if (e.key in chosen) "Odznacz" else "Zaznacz") { toggle(e) }, null,
                    Cmd("Usuń trwale…") { erase(list) }, Cmd("Opróżnij Kosz…") { erase(entries.mapNotNull { it.trash }) }))
            }
            e.storage != null -> dialogs.menu(anchor, e.name, listOf(
                Cmd("Otwórz") { open(e) }, Cmd("Edytuj połączenie…") { start(e.storage.createEditIntent()) },
                Cmd("Usuń połączenie") { Storages.remove(e.storage) }))
            e.file == null -> open(e)
            else -> fileMenu(e, picked.mapNotNull { it.file }, anchor)
        }
    }

    private fun fileMenu(e: Entry, files: List<FileItem>, anchor: View?) {
        val f = e.file!!; val one = files.size == 1
        val fixed = f.path.fileSystem.isReadOnly
        val here = (loc as? Loc.Folder)?.path
        val m = ArrayList<Cmd?>()
        if (one) {
            m += Cmd("Otwórz") { open(e) }
            if (!e.isFolder) m += Cmd("Otwórz za pomocą…") { openWith(f, true) }
            m += Cmd("Informacje") { info(e) }
            if (here == null) f.path.parent?.let { p -> m += Cmd("Pokaż w folderze") { focusKeys[Loc.Folder(p).id] = e.key; go(Loc.Folder(p)) } }
        }
        m += Cmd(if (e.key in chosen) "Odznacz" else "Zaznacz") { toggle(e) }
        m += null
        m += Cmd("Kopiuj") { hold(files, false) }
        if (!fixed) m += Cmd("Wytnij") { hold(files, true) }
        if (clip.isNotEmpty() && here != null && !fixed) m += Cmd("Wklej tutaj (${clip.size})") { paste(here) }
        if (one && !fixed) m += Cmd("Zmień nazwę…") { rename(f) }
        if (one && f.isArchiveFile && here != null) m += Cmd("Rozpakuj tutaj") { FileJobService.copy(listOf(f.listablePath), here, this) }
        if (here != null && !fixed) m += Cmd("Kompresuj do ZIP…") { zip(files, here) }
        if (one && e.isFolder) m += Cmd("Dodaj do zakładek") { BookmarkDirectories.add(BookmarkDirectory(null, f.path)); toast("Dodano zakładkę") }
        if (!fixed) {
            m += null
            if (files.all { it.path.isLinuxPath && Trash.canTrash(it.path.toFile(), roots) }) m += Cmd("Przenieś do Kosza") { trash(files) }
            m += Cmd("Usuń trwale…") { delete(files) }
        }
        dialogs.menu(anchor, if (one) f.name else items(files.size), m)
    }

    private fun folderMenu(anchor: View?) {
        val here = (loc as? Loc.Folder)?.path?.takeIf { !it.fileSystem.isReadOnly }
        val m = ArrayList<Cmd?>()
        jobs.keys.firstOrNull()?.let { id -> m += Cmd("Zatrzymaj trwającą operację") { FileJobService.cancelJob(id) }; m += null }
        if (here != null) {
            if (clip.isNotEmpty()) m += Cmd("Wklej (${clip.size})") { paste(here) }
            m += Cmd("Nowy folder…") { newFolder() }
            m += Cmd("Nowy plik tekstowy…") { dialogs.input("Nowy plik", "Notatka.txt", "Utwórz") { n -> if (goodName(n)) FileJobService.create(here.resolve(n), false, this) } }
        }
        if (clip.isNotEmpty()) m += Cmd("Wyczyść schowek") { clip = emptyList(); updateStatus() }
        if (entries.any { it.file != null || it.trash != null }) m += Cmd("Zaznacz wszystko") { entries.filter { it.file != null || it.trash != null }.forEach { chosen.add(it.key) }; repaint(); updateStatus() }
        if (loc == Loc.Bin && entries.isNotEmpty()) m += Cmd("Opróżnij Kosz…") { erase(entries.mapNotNull { it.trash }) }
        if (loc == Loc.History) m += Cmd("Wyczyść historię") { prefs.edit().remove("history").apply(); reload(true) }
        if (m.isNotEmpty() && m.last() != null) m += null
        m += Cmd("Odśwież") { scan = null; reload(false) }
        m += Cmd("Pokaż ukryte pliki", hidden) { hidden = !hidden; reload(false) }
        dialogs.menu(anchor, title(loc), m)
    }

    private fun sortMenu(anchor: View) = dialogs.menu(anchor, "Sortuj według", Sort.entries.map { s ->
        Cmd(s.label + if (s == sort) (if (down) "  ↓" else "  ↑") else "", s == sort) { if (s == sort) down = !down else { sort = s; down = s == Sort.DATE || s == Sort.SIZE }; reload(false) }
    })

    private fun settingsMenu(anchor: View?) = dialogs.menu(anchor, "Ustawienia", listOf(
        Cmd("Jasny wygląd", !dark) { theme(false) }, Cmd("Ciemny wygląd", dark) { theme(true) }, null,
        Cmd("Pokaż ukryte pliki", hidden) { hidden = !hidden; reload(false) },
        Cmd("Opróżnij Kosz…") { lifecycleScope.launch { val l = withContext(Dispatchers.IO) { Trash.list(roots) }; if (l.isEmpty()) toast("Kosz jest pusty") else erase(l) } }, null,
        Cmd("O aplikacji") { about() }))

    private fun theme(d: Boolean) { if (d != dark) { dark = d; recreate() } }

    private fun about() = dialogs.alert(pic(R.drawable.mac_finder), getString(R.string.app_name),
        "W pełni darmowy menedżer plików na TV, bez reklam i telemetrii.\n\nSilnik: Material Files 1.7.5, Hai Zhang, licencja GPL-3.0 " +
            "(github.com/zhanghai/MaterialFiles). Ta aplikacja jest na tej samej licencji.\nIkona kosza: DesignContest, CC BY 4.0. Podgląd dokumentów: docx-preview, SheetJS i pptx-renderer (Apache 2.0), JSZip (MIT). Czcionki: Inter, Carlito, Tinos, Arimo (OFL/Apache).\n" +
            "Ikony: WhiteSur, vinceliuice, GPL-3.0.", "OK" to {})

    // ---------------------------------------------------------------- file operations

    private fun goodName(n: String): Boolean {
        val ok = n.isNotEmpty() && n != "." && n != ".." && '/' !in n && '\u0000' !in n
        if (!ok) toast("Taka nazwa jest niedozwolona")
        return ok
    }

    private fun hold(files: List<FileItem>, cut: Boolean) {
        clip = files.map { it.path }; clipCut = cut; chosen.clear(); repaint(); updateStatus()
        toast("Przejdź do folderu docelowego i wybierz „Wklej” z menu")
    }

    private fun paste(to: Path) {
        if (clipCut) { FileJobService.move(clip, to, this); clip = emptyList() } else FileJobService.copy(clip, to, this)
        updateStatus()
    }

    private fun newFolder() {
        val here = (loc as? Loc.Folder)?.path
        if (here == null || here.fileSystem.isReadOnly) { toast("Najpierw otwórz folder, w którym chcesz go utworzyć"); return }
        dialogs.input("Nowy folder", "Nowy folder", "Utwórz") { n -> if (goodName(n)) { want = here.resolve(n).toUri().toString(); FileJobService.create(here.resolve(n), true, this) } }
    }

    private fun rename(f: FileItem) = dialogs.input("Zmień nazwę", f.name, "Zmień") { n ->
        if (n != f.name && goodName(n)) {
            if (entries.any { it.file != null && it.name == n }) toast("Plik o tej nazwie już tu jest")
            else { want = f.path.resolveSibling(n).toUri().toString(); FileJobService.rename(f.path, n, this) }
        }
    }

    private fun zip(files: List<FileItem>, to: Path) {
        val base = if (files.size == 1) files[0].name.substringBeforeLast('.').ifEmpty { files[0].name } else "Archiwum"
        dialogs.input("Kompresuj", "$base.zip", "Kompresuj") { n ->
            val name = if (n.endsWith(".zip", true)) n else "$n.zip"
            if (goodName(name)) {
                if (entries.any { it.name == name }) toast("Plik o tej nazwie już tu jest")
                else { chosen.clear(); want = to.resolve(name).toUri().toString(); FileJobService.archive(files.map { it.path }, to.resolve(name), Archive.FORMAT_ZIP, Archive.FILTER_NONE, null, this) }
            }
        }
    }

    private fun search() {
        val base = when (val l = loc) { is Loc.Folder -> l.path; is Loc.Search -> l.base; else -> volumes.firstOrNull()?.let { Paths.get(it.dir.path) } } ?: return
        dialogs.input("Szukaj", "", "Szukaj", "W: " + title(Loc.Folder(base))) { q -> if (q.isNotEmpty()) go(Loc.Search(base, q)) }
    }

    private fun trash(files: List<FileItem>) = lifecycleScope.launch {
        chosen.clear()
        val left = withContext(Dispatchers.IO) { files.filter { !Trash.put(it.path.toFile(), roots) } }
        scan = null; reload(false)
        if (left.isEmpty()) toast("Przeniesiono do Kosza: " + items(files.size))
        else dialogs.alert(pic(R.drawable.mac_trash), "Nie udało się przenieść do Kosza", "Usunąć trwale ${items(left.size)}? Tego nie da się cofnąć.",
            "Anuluj" to {}, "Usuń trwale" to { FileJobService.delete(left.map { it.path }, this@TvActivity) })
    }

    private fun delete(files: List<FileItem>) = dialogs.alert(pic(R.drawable.mac_trash),
        if (files.size == 1) "Usunąć trwale „${files[0].name}”?" else "Usunąć trwale ${items(files.size)}?", "Tego nie da się cofnąć.",
        "Anuluj" to {}, "Usuń" to { chosen.clear(); FileJobService.delete(files.map { it.path }, this) })

    private fun restore(list: List<Trash.Item>) = lifecycleScope.launch {
        chosen.clear()
        val done = withContext(Dispatchers.IO) { list.mapNotNull { Trash.restore(it) } }
        scan = null; reload(false)
        toast(if (done.size < list.size) "Nie udało się przywrócić ${list.size - done.size} z ${list.size}" else if (done.size == 1) "Przywrócono do: ${done[0].parent}" else "Przywrócono " + items(done.size))
    }

    private fun erase(list: List<Trash.Item>) = dialogs.alert(pic(R.drawable.mac_trash), "Usunąć trwale ${items(list.size)}?", "Tego nie da się cofnąć.",
        "Anuluj" to {}, "Usuń" to {
            lifecycleScope.launch {
                chosen.clear()
                val bad = withContext(Dispatchers.IO) { list.count { !Trash.erase(it) } }
                reload(false); if (bad > 0) toast("Nie udało się usunąć: $bad")
            }
        })

    private fun saveApk(e: Entry) {
        val dir = downloads() ?: return
        lifecycleScope.launch {
            val out = withContext(Dispatchers.IO) {
                val to = Trash.free(File(dir, e.name.replace('/', '-') + ".apk"))
                try { File(e.app!!.sourceDir).copyTo(to) } catch (x: java.io.IOException) { x.printStackTrace(); to.delete(); null }
            }
            toast(if (out != null) "Zapisano: Pobrane/${out.name}" else "Nie udało się zapisać pliku APK")
        }
    }

    private fun info(e: Entry) {
        val f = e.file!!
        val local = if (f.path.isLinuxPath) f.path.toFile() else null
        val set = dialogs.info(e.icon(), e.name, listOf(
            "Rodzaj" to e.kind, "Rozmiar" to if (e.isFolder) "Liczę…" else "${size(e.size)} (${e.size} B)",
            "Położenie" to (f.path.parent?.let { if (it.isLinuxPath) it.toString() else Uri.decode(it.toUri().toString()) } ?: "—"),
            "Zmieniono" to dates.format(Date(e.date))))
        if (e.isFolder) lifecycleScope.launch {
            val text = withContext(Dispatchers.IO) {
                if (local == null) "—" else {
                    var n = 0; var sum = 0L
                    local.walkTopDown().onEnter { !java.nio.file.Files.isSymbolicLink(it.toPath()) }.forEach { if (it.isFile) { n++; sum += it.length() } }
                    "${size(sum)}, " + plural(n, "plik", "pliki", "plików")
                }
            }
            set("Rozmiar", text)
        }
    }

    // ---------------------------------------------------------------- running jobs

    private fun onJobs(now: Map<Int, Notification>) {
        val finished = jobs.keys.any { it !in now }
        jobs = now
        val n = now.values.firstOrNull()
        jobCard.visible(n != null)
        if (n != null) {
            val x = n.extras
            jobTitle.text = x.getCharSequence(Notification.EXTRA_TITLE)
            jobText.text = x.getCharSequence(Notification.EXTRA_TEXT); jobText.visible(!jobText.text.isNullOrEmpty())
            jobBar.isIndeterminate = x.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE) || x.getInt(Notification.EXTRA_PROGRESS_MAX) == 0
            jobBar.max = x.getInt(Notification.EXTRA_PROGRESS_MAX); jobBar.progress = x.getInt(Notification.EXTRA_PROGRESS)
        }
        if (finished && shown) { scan = null; reload(false) }
    }

    // ---------------------------------------------------------------- access from the network

    private fun showShare() {
        val had = share.hasFocus()
        val focused = share.findFocus()?.tag as? String
        share.removeAllViews()
        val on = FtpServerService.stateLiveData.valueCompat.let { it == FtpServerService.State.RUNNING || it == FtpServerService.State.STARTING }
        share.addView(ImageView(this).apply { setImageDrawable(pic(R.drawable.mac_screen_sharing)) }, LinearLayout.LayoutParams(ui.dp(84), ui.dp(84)))
        fun line(t: String, s: Float, dim: Boolean, top: Int) = share.addView(ui.text(s, if (dim) ui.c.dim else ui.c.text, if (dim) ui.regular else ui.bold).apply { text = t; gravity = Gravity.CENTER },
            LinearLayout.LayoutParams(ui.dp(460), WRAP_CONTENT).apply { topMargin = ui.dp(top) })
        val host = FtpServerUrl.getUrl()?.substringAfterLast("//")?.substringAfter('@')?.substringBeforeLast(':')
        val boot = prefs.getBoolean("share_boot", true)
        if (on && host == null) line("TV nie jest połączony z siecią", 20f, false, 12)
        else if (on) {
            line("Dysk w Finderze i Windows", 12.5f, true, 8)
            val usb = volumes.firstOrNull { !it.primary }?.name ?: "TV"
            line("http://$host:${DavServer.PORT}/$usb", 18f, false, 1)
            line("Program FTP, np. FileZilla", 12.5f, true, 8)
            line("ftp://$host:${Settings.FTP_SERVER_PORT.valueCompat}", 18f, false, 1)
            line("Użytkownik: ${Settings.FTP_SERVER_USERNAME.valueCompat}     Hasło: ${Settings.FTP_SERVER_PASSWORD.valueCompat}", 15f, false, 10)
            line("Na Macu: Finder, Idź, Połącz z serwerem. Bez nazwy na końcu adresu zobaczysz folder „TV” i wszystkie pendrive’y.", 12.5f, true, 8)
        } else {
            line("Pliki TV na komputerze i telefonie", 18f, false, 12)
            line("Włącz dostęp, a TV pokaże adres i hasło. Pamięć TV i pendrive będą widoczne na komputerze jak dysk.", 12.5f, true, 8)
        }
        val row = LinearLayout(this)
        fun button(id: String, label: String, wide: Int, act: () -> Unit) = row.addView(ui.text(13.5f, face = ui.medium).apply {
            tag = id; text = label; gravity = Gravity.CENTER
            setTextColor(ui.focusText(ui.c.text)); background = ui.focusable(ui.c.accent, 9f, ui.c.hover); isFocusable = true; isClickable = true
            setOnClickListener { act() }
        }, LinearLayout.LayoutParams(ui.dp(wide), ui.dp(38)).apply { setMargins(ui.dp(5), 0, ui.dp(5), 0) })
        button("go", if (on) "Wyłącz dostęp" else "Włącz dostęp", 140) {
            prefs.edit().putBoolean("share_on", !on).apply()
            if (on) FtpServerService.stop(this) else {
                Settings.FTP_SERVER_ANONYMOUS_LOGIN.putValue(false)
                Settings.FTP_SERVER_USERNAME.putValue("tv")
                // The password stays the same, so a computer can remember it.
                if (!prefs.getBoolean("share_password", false)) newPassword()
                FtpServerService.start(this)
            }
        }
        button("boot", if (boot) "Start z TV: tak" else "Start z TV: nie", 140) { prefs.edit().putBoolean("share_boot", !boot).apply(); showShare() }
        if (!on) button("pass", "Nowe hasło", 110) { newPassword(); toast("Nowe hasło zobaczysz po włączeniu dostępu") }
        share.addView(row, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { topMargin = ui.dp(16) })
        if (had) share.findViewWithTag<View>(focused ?: "go")?.requestFocus() ?: share.findViewWithTag<View>("go")?.requestFocus()
    }

    private fun newPassword() {
        val r = SecureRandom()
        Settings.FTP_SERVER_PASSWORD.putValue(String(CharArray(10) { "abcdefghjkmnpqrstuvwxyz23456789"[r.nextInt(31)] }))
        prefs.edit().putBoolean("share_password", true).apply()
    }

    private companion object {
        const val COLUMNS = 6
        const val DATE_W = 142
        const val SIZE_W = 78
        const val KIND_W = 92
        const val DAY = 86_400_000L
        val TEXT = setOf("application/json", "application/xml", "application/javascript", "application/x-subrip", "application/x-sh")
    }
}
