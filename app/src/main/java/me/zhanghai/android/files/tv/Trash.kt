package me.zhanghai.android.files.tv

import java.io.File
import java.io.IOException
import java.nio.file.Files

/**
 * Trash kept on the same volume as the deleted file: `<volume>/.Kosz/<id>/<file>` with the original path in
 * `<id>/.kosz-info`. Each item is self-contained, and putting a file in or taking it out is only a rename.
 */
object Trash {
    const val DIR = ".Kosz"
    private const val INFO = ".kosz-info"

    class Item(val holder: File, val file: File, val original: File?, val deletedAt: Long)

    private fun dir(volume: File) = File(volume, DIR)

    fun volumeOf(file: File, volumes: List<File>): File? =
        volumes.filter { file.path.startsWith(it.path + "/") }.maxByOrNull { it.path.length }

    fun canTrash(file: File, volumes: List<File>): Boolean {
        val volume = volumeOf(file, volumes) ?: return false
        val trash = dir(volume).path
        return file.name != INFO && file.path != trash && !file.path.startsWith("$trash/")
    }

    /** @return false when the file could not be moved; it is then still where it was. */
    @Synchronized
    fun put(file: File, volumes: List<File>): Boolean {
        if (!canTrash(file, volumes)) return false
        val trash = dir(volumeOf(file, volumes)!!)
        if (!trash.isDirectory && !trash.mkdirs()) return false
        File(trash, ".nomedia").let { if (!it.exists()) try { it.createNewFile() } catch (_: IOException) {} }
        var id = System.currentTimeMillis()
        var holder = File(trash, "$id")
        while (holder.exists()) holder = File(trash, "${++id}")
        if (!holder.mkdir()) return false
        val info = File(holder, INFO)
        val ok = try { info.writeText(file.path); file.renameTo(File(holder, file.name)) } catch (_: IOException) { false }
        if (!ok) { info.delete(); holder.delete() }  // delete() only removes an empty folder
        return ok
    }

    fun list(volumes: List<File>): List<Item> = volumes.flatMap { v ->
        dir(v).listFiles().orEmpty().filter { it.isDirectory }.mapNotNull { h ->
            val file = h.listFiles().orEmpty().firstOrNull { it.name != INFO } ?: return@mapNotNull null
            val original = try { File(h, INFO).readText().takeIf { it.startsWith("/") }?.let(::File) } catch (_: IOException) { null }
            Item(h, file, original, h.name.toLongOrNull() ?: h.lastModified())
        }
    }.sortedByDescending { it.deletedAt }

    /** Puts the item back, never over an existing file. @return where it went, or null on failure. */
    @Synchronized
    fun restore(item: Item): File? {
        val volume = item.holder.parentFile?.parentFile ?: return null
        val wanted = item.original ?: File(volume, item.file.name)
        val parent = wanted.parentFile ?: return null
        if (!parent.isDirectory && !parent.mkdirs()) return null
        val target = free(wanted)
        if (!item.file.renameTo(target)) return null
        File(item.holder, INFO).delete(); item.holder.delete()
        return target
    }

    fun erase(item: Item): Boolean {
        if (item.holder.parentFile?.name != DIR) return false
        return wipe(item.holder)
    }

    fun free(wanted: File): File {
        if (!wanted.exists()) return wanted
        val dot = wanted.name.lastIndexOf('.').takeIf { it > 0 && !wanted.isDirectory } ?: wanted.name.length
        var n = 2
        while (true) {
            val f = File(wanted.parentFile, wanted.name.substring(0, dot) + " " + n++ + wanted.name.substring(dot))
            if (!f.exists()) return f
        }
    }

    private fun wipe(f: File): Boolean {
        // Never follow a link out of the trash.
        if (f.isDirectory && !Files.isSymbolicLink(f.toPath())) f.listFiles()?.forEach { wipe(it) }
        return f.delete()
    }
}
