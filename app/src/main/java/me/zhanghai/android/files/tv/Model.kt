package me.zhanghai.android.files.tv

import android.content.pm.ApplicationInfo
import android.graphics.drawable.Drawable
import java8.nio.file.Path
import me.zhanghai.android.files.file.FileItem
import me.zhanghai.android.files.storage.Storage
import java.io.File

/** A place the window can show. */
sealed class Loc(val id: String) {
    object Start : Loc("start")
    class Folder(val path: Path) : Loc("dir:" + path.toUri())
    class Cat(val category: Category) : Loc("cat:" + category.name)
    object Recent : Loc("recent")
    object Apps : Loc("apps")
    object Analysis : Loc("analysis")
    object Bin : Loc("bin")
    object History : Loc("history")
    object Network : Loc("network")
    object Share : Loc("share")
    class Search(val base: Path, val query: String) : Loc("search:$query:" + base.toUri())
}

/** One icon or row. */
class Entry(
    val key: String, val name: String, val kind: String, val icon: () -> Drawable,
    val sub: String = "", val size: Long = -1, val date: Long = 0,
    val file: FileItem? = null, val app: ApplicationInfo? = null, val trash: Trash.Item? = null,
    val storage: Storage? = null, val open: (() -> Unit)? = null
) {
    val isFolder get() = file?.attributes?.isDirectory == true
}

class Volume(val dir: File, val name: String, val primary: Boolean)

enum class Sort(val label: String) { NAME("Nazwa"), DATE("Data zmiany"), SIZE("Rozmiar"), KIND("Rodzaj") }

class SideItem(val title: String, val icon: (() -> Drawable)?, val loc: Loc? = null, val menu: (() -> Unit)? = null, val action: (() -> Unit)? = null) {
    val isHeader get() = icon == null
}
