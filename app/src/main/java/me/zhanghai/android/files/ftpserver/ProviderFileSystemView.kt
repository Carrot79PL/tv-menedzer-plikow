/*
 * Copyright (c) 2019 Hai Zhang <dreaming.in.code.zh@gmail.com>
 * All Rights Reserved.
 */

package me.zhanghai.android.files.ftpserver

import android.os.Environment
import java8.nio.file.Path
import java8.nio.file.Paths
import me.zhanghai.android.files.app.application
import me.zhanghai.android.files.app.storageManager
import me.zhanghai.android.files.compat.directoryCompat
import me.zhanghai.android.files.compat.getDescriptionCompat
import me.zhanghai.android.files.compat.isPrimaryCompat
import me.zhanghai.android.files.compat.stateCompat
import me.zhanghai.android.files.provider.archive.isArchivePath
import org.apache.ftpserver.ftplet.FileSystemView
import org.apache.ftpserver.ftplet.FtpFile
import org.apache.ftpserver.ftplet.User
import java.io.InputStream
import java.io.IOException
import java.io.OutputStream
import java.net.URI

/**
 * With the default home directory the top level lists the TV's own storage and every connected drive as folders.
 * The list is read on each request, so a drive plugged in later appears after a refresh.
 */
class ProviderFileSystemView(private val user: User) : FileSystemView {
    private val homePath: Path = Paths.get(URI.create(user.homeDirectory))

    @Suppress("DEPRECATION")
    private val withDrives = homePath == Paths.get(Environment.getExternalStorageDirectory().absolutePath)

    /** Names from the top level down to the current folder. */
    private var working = emptyList<String>()

    override fun getHomeDirectory(): FtpFile = file(emptyList())

    override fun getWorkingDirectory(): FtpFile = file(working)

    override fun changeWorkingDirectory(directoryString: String): Boolean {
        val parts = parse(directoryString)
        if (!file(parts).isDirectory) {
            return false
        }
        working = parts
        return true
    }

    override fun getFile(fileString: String): FtpFile = file(parse(fileString))

    /** ".." never leaves the top level. */
    private fun parse(fileString: String): List<String> {
        val parts = if (fileString.startsWith("/")) mutableListOf() else working.toMutableList()
        for (part in fileString.split('/')) {
            when (part) {
                "", "." -> {}
                ".." -> parts.removeLastOrNull()
                else -> parts += part
            }
        }
        return parts
    }

    private fun file(parts: List<String>): FtpFile {
        val virtualPath = parts.joinToString("/")
        if (!withDrives) {
            return ProviderFtpFile(resolve(homePath, parts), virtualPath, user)
        }
        if (parts.isEmpty()) {
            return DriveListFtpFile("") {
                drives().map { (name, path) -> ProviderFtpFile(path, name, user) }
            }
        }
        val drive = drives()[parts.first()] ?: return DriveListFtpFile(virtualPath, null)
        return ProviderFtpFile(resolve(drive, parts.drop(1)), virtualPath, user)
    }

    private fun resolve(base: Path, parts: List<String>): Path =
        if (parts.isEmpty()) base else base.resolve(parts.joinToString("/"))

    private fun drives(): Map<String, Path> {
        val drives = linkedMapOf("TV" to homePath)
        for (volume in storageManager.storageVolumes) {
            if (volume.isPrimaryCompat || volume.stateCompat != Environment.MEDIA_MOUNTED) {
                continue
            }
            val directory = volume.directoryCompat ?: continue
            val label = volume.getDescriptionCompat(application).replace(Regex("[/\\p{Cntrl}]"), " ").trim()
                .let { if (it.isEmpty() || it == "." || it == "..") directory.name else it }
            val name = generateSequence(1) { it + 1 }.map { if (it == 1) label else "$label $it" }
                .first { it !in drives }
            drives[name] = Paths.get(directory.absolutePath)
        }
        return drives
    }

    override fun isRandomAccessible(): Boolean =
        // TODO: Better way of determining if the provider is random accessible.
        !homePath.isArchivePath

    override fun dispose() {}
}

/** The top level, or, without [children], a path on a drive that is not connected. Cannot be changed. */
private class DriveListFtpFile(
    private val virtualPath: String,
    private val children: (() -> List<FtpFile>)?
) : FtpFile {
    override fun getAbsolutePath(): String = "/$virtualPath"
    override fun getName(): String = virtualPath.substringAfterLast('/').ifEmpty { "/" }
    override fun isHidden(): Boolean = false
    override fun isDirectory(): Boolean = children != null
    override fun isFile(): Boolean = false
    override fun doesExist(): Boolean = children != null
    override fun isReadable(): Boolean = children != null
    override fun isWritable(): Boolean = false
    override fun isRemovable(): Boolean = false
    override fun getOwnerName(): String = "user"
    override fun getGroupName(): String = "group"
    override fun getLinkCount(): Int = if (children != null) 3 else 1
    override fun getLastModified(): Long = 0
    override fun setLastModified(time: Long): Boolean = false
    override fun getSize(): Long = 0
    override fun getPhysicalFile(): Any? = null
    override fun mkdir(): Boolean = false
    override fun delete(): Boolean = false
    override fun move(destination: FtpFile): Boolean = false
    override fun listFiles(): List<FtpFile>? = children?.invoke()
    override fun createOutputStream(offset: Long): OutputStream = throw IOException("Not writable: $absolutePath")
    override fun createInputStream(offset: Long): InputStream = throw IOException("Not a file: $absolutePath")
}
