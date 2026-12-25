package me.zhanghai.android.files.tv

import java.io.File
import java.nio.file.Files

enum class Category(val title: String, val color: Int, val ext: Set<String>) {
    IMAGES("Obrazy", 0xFFFF9F0A.toInt(), setOf("jpg", "jpeg", "png", "gif", "webp", "bmp", "heic", "heif", "svg", "avif", "tif", "tiff")),
    AUDIO("Muzyka", 0xFFFF375F.toInt(), setOf("mp3", "flac", "wav", "m4a", "aac", "ogg", "opus", "wma", "aiff", "mid", "ac3", "dts")),
    VIDEO("Filmy", 0xFFBF5AF2.toInt(), setOf("mp4", "mkv", "avi", "mov", "webm", "m4v", "ts", "m2ts", "mpg", "mpeg", "wmv", "flv", "3gp", "vob")),
    DOCS("Dokumenty", 0xFF0A84FF.toInt(), setOf("pdf", "txt", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "odt", "ods", "odp", "rtf", "md", "csv", "epub", "mobi", "html", "htm", "json", "xml", "log", "srt")),
    ARCHIVES("Archiwa", 0xFF30D158.toInt(), setOf("zip", "rar", "7z", "tar", "gz", "xz", "bz2", "tgz", "iso", "zst")),
    APKS("Pliki APK", 0xFF64D2FF.toInt(), setOf("apk", "apks", "xapk")),
    OTHER("Inne", 0xFF98989D.toInt(), emptySet());

    companion object {
        private val byExt = entries.flatMap { c -> c.ext.map { it to c } }.toMap()
        fun of(name: String) = byExt[name.substringAfterLast('.', "").lowercase()] ?: OTHER
    }
}

class Found(val file: File, val size: Long, val date: Long)

class ScanResult(
    val files: Map<Category, List<Found>>, val folders: List<Found>, val at: Long = System.currentTimeMillis()
) {
    fun size(c: Category) = files[c].orEmpty().sumOf { it.size }
    fun count(c: Category) = files[c].orEmpty().size
    val all get() = files.values.flatten()
}

/** One walk over the volumes gives the categories, the new files, the biggest files and folder sizes. */
object Scanner {
    fun scan(volumes: List<File>): ScanResult {
        val files = Category.entries.associateWith { ArrayList<Found>() }
        val folders = ArrayList<Found>()
        for (volume in volumes) for (top in volume.listFiles().orEmpty()) {
            if (top.name.startsWith(".")) continue
            if (!top.isDirectory) { add(top, files); continue }
            val size = walk(top, files, 0)
            if (size > 0) folders.add(Found(top, size, top.lastModified()))
        }
        return ScanResult(files, folders.sortedByDescending { it.size })
    }

    private fun add(f: File, files: Map<Category, MutableList<Found>>): Long {
        val size = f.length()
        files.getValue(Category.of(f.name)).add(Found(f, size, f.lastModified()))
        return size
    }

    private fun walk(dir: File, files: Map<Category, MutableList<Found>>, depth: Int): Long {
        if (depth > 40) return 0
        var sum = 0L
        for (f in dir.listFiles().orEmpty()) {
            if (f.name.startsWith(".")) continue
            sum += if (f.isDirectory) { if (Files.isSymbolicLink(f.toPath())) 0 else walk(f, files, depth + 1) } else add(f, files)
        }
        return sum
    }
}
