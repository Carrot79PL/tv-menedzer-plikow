package me.zhanghai.android.files.ftpserver

import android.net.Uri
import java8.nio.file.Path
import java8.nio.file.StandardCopyOption
import me.zhanghai.android.files.provider.common.moveTo
import org.apache.ftpserver.ftplet.FtpFile
import org.apache.ftpserver.usermanager.impl.BaseUser
import org.apache.ftpserver.usermanager.impl.WritePermission
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.ServerSocket
import java.net.Socket
import java.net.URLConnection
import java.security.MessageDigest
import java.security.SecureRandom
import java.text.Normalizer
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.concurrent.thread

/**
 * WebDAV (class 1 and 2), so that Finder and Explorer mount the TV's drives as network disks. It shows the same tree
 * as the FTP server. Digest authentication only: the password itself never travels over the network.
 * Locks are always granted: programs require them before writing, but this server does not enforce them.
 */
class DavServer(private val username: String, private val password: String, private val port: Int, homeDirectory: Path, writable: Boolean) {
    companion object {
        const val PORT = 8088
        private const val REALM = "Pliki TV"
        private const val TEMP = ".~dav-"
        private const val NONCE_LIFE = 12 * 3600_000L
        private val DATE = DateTimeFormatter.ofPattern("EEE, dd MMM yyyy HH:mm:ss 'GMT'", Locale.US).withZone(ZoneOffset.UTC)
    }

    private class Status(val code: Int, message: String = "") : IOException(message)

    private val user = BaseUser().apply {
        name = username
        this.homeDirectory = homeDirectory.toUri().toString()
        authorities = if (writable) listOf(WritePermission()) else emptyList()
    }
    private val key = ByteArray(32).also { SecureRandom().nextBytes(it) }
    private val open = ConcurrentHashMap.newKeySet<Socket>()
    private val pool = ThreadPoolExecutor(0, 32, 30, TimeUnit.SECONDS, SynchronousQueue())
    private var socket: ServerSocket? = null

    @Throws(IOException::class)
    fun start() {
        val server = ServerSocket(port)
        socket = server
        thread(name = "DavServer", isDaemon = true) {
            while (true) {
                val client = try { server.accept() } catch (e: IOException) { if (server.isClosed) break else continue }
                open += client
                try {
                    pool.execute { try { serve(client) } catch (e: IOException) { /* the client went away */ } finally { open -= client; client.closeQuietly() } }
                } catch (e: RejectedExecutionException) { open -= client; client.closeQuietly() }
            }
        }
    }

    fun stop() {
        socket?.closeQuietly()
        open.forEach { it.closeQuietly() }
        pool.shutdown()
    }

    private fun java.io.Closeable.closeQuietly() { try { close() } catch (e: IOException) {} }

    // ---------------------------------------------------------------- HTTP

    private class Request(val method: String, val target: String, val headers: Map<String, String>, val body: InputStream, val out: OutputStream) {
        val path = target.substringBefore('?').let { if (it.startsWith("http://", true)) "/" + it.substring(7).substringAfter('/', "") else it }
        operator fun get(name: String) = headers[name]
        var answered = false
    }

    private fun serve(client: Socket) {
        client.tcpNoDelay = true
        client.soTimeout = 60_000
        val input = BufferedInputStream(client.getInputStream(), 1 shl 16)
        val out = BufferedOutputStream(client.getOutputStream(), 1 shl 16)
        while (true) {
            val first = line(input) ?: return
            if (first.isEmpty()) continue
            val words = first.split(' ')
            if (words.size != 3 || !words[2].startsWith("HTTP/1.")) return
            val headers = HashMap<String, String>()
            var total = 0
            while (true) {
                val l = line(input) ?: return
                if (l.isEmpty()) break
                total += l.length
                if (total > 65536) return
                val i = l.indexOf(':')
                if (i > 0) headers[l.substring(0, i).trim().lowercase(Locale.ROOT)] = l.substring(i + 1).trim()
            }
            val chunked = headers["transfer-encoding"]?.contains("chunked", true) == true
            val length = headers["content-length"]?.let { it.toLongOrNull()?.takeIf { n -> n >= 0 } ?: return } ?: 0L
            val body: InputStream = if (chunked) Chunked(input) else Fixed(input, length)
            val request = Request(words[0].uppercase(Locale.ROOT), words[1], headers, body, out)
            val keep = words[2] == "HTTP/1.1" && !headers["connection"].orEmpty().contains("close", true)
            val waits = headers["expect"].equals("100-continue", true)
            val allowed = authorize(request)
            if (!allowed) {
                // The body is not wanted. Reading a little of it lets the client see the answer before the connection closes.
                if (!waits) drain(body, 4L shl 20)
                val clean = !waits && ended(body)
                challenge(request, stale(headers["authorization"]), !(keep && clean))
                if (keep && clean) continue else return
            }
            if (waits) { out.write("HTTP/1.1 100 Continue\r\n\r\n".toByteArray()); out.flush() }
            try {
                handle(request)
            } catch (e: Status) {
                if (request.answered) return
                drain(body, 4L shl 20)
                reply(request, e.code)
            } catch (e: EOFException) {
                return
            } catch (e: IOException) {
                if (request.answered) return
                e.printStackTrace()
                drain(body, 4L shl 20)
                reply(request, if (e.message.orEmpty().contains("ENOSPC")) 507 else 500)
            } catch (e: RuntimeException) {
                e.printStackTrace()
                if (request.answered) return
                reply(request, 500)
                return
            }
            drain(body, 4L shl 20)
            if (!keep || !ended(body)) return
        }
    }

    private fun line(input: InputStream): String? {
        val b = StringBuilder()
        while (true) {
            val c = input.read()
            if (c < 0) return null
            if (c == '\n'.code) return b.removeSuffix("\r").toString()
            if (b.length > 16384) return null
            b.append(c.toChar())
        }
    }

    private fun drain(body: InputStream, limit: Long) {
        val b = ByteArray(16384)
        var left = limit
        while (left > 0) { val n = body.read(b); if (n < 0) return; left -= n }
    }
    private fun ended(body: InputStream) = if (body is Fixed) body.left == 0L else (body as Chunked).done

    /** Exactly [left] bytes; a connection cut short is an error and never looks like a complete file. */
    private class Fixed(val from: InputStream, var left: Long) : InputStream() {
        override fun read(): Int { val b = ByteArray(1); return if (read(b, 0, 1) < 0) -1 else b[0].toInt() and 255 }
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (left == 0L) return -1
            val n = from.read(b, off, minOf(len.toLong(), left).toInt())
            if (n < 0) throw EOFException()
            left -= n
            return n
        }
    }

    private inner class Chunked(val from: InputStream) : InputStream() {
        var done = false
        private var left = 0L
        private var first = true
        override fun read(): Int { val b = ByteArray(1); return if (read(b, 0, 1) < 0) -1 else b[0].toInt() and 255 }
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (done) return -1
            if (left == 0L) {
                if (!first && line(from) == null) throw EOFException()
                first = false
                left = (line(from) ?: throw EOFException()).substringBefore(';').trim().toLongOrNull(16)?.takeIf { it >= 0 } ?: throw EOFException()
                if (left == 0L) {
                    while (true) { if ((line(from) ?: throw EOFException()).isEmpty()) break }
                    done = true
                    return -1
                }
            }
            val n = from.read(b, off, minOf(len.toLong(), left).toInt())
            if (n < 0) throw EOFException()
            left -= n
            return n
        }
    }

    private fun head(r: Request, code: Int, length: Long, vararg headers: Pair<String, String>) {
        r.answered = true
        val reason = when (code) { 200 -> "OK"; 201 -> "Created"; 204 -> "No Content"; 206 -> "Partial Content"; 207 -> "Multi-Status"; 401 -> "Unauthorized"; 403 -> "Forbidden"
            404 -> "Not Found"; 405 -> "Method Not Allowed"; 409 -> "Conflict"; 412 -> "Precondition Failed"; 416 -> "Range Not Satisfiable"; 507 -> "Insufficient Storage"; else -> "Error" }
        val b = StringBuilder("HTTP/1.1 $code $reason\r\nDate: ${DATE.format(Instant.now())}\r\nServer: PlikiTV\r\n")
        if (code != 204) b.append("Content-Length: $length\r\n")
        for ((k, v) in headers) b.append("$k: $v\r\n")
        r.out.write(b.append("\r\n").toString().toByteArray(Charsets.ISO_8859_1))
    }
    private fun reply(r: Request, code: Int, vararg headers: Pair<String, String>) { head(r, code, 0, *headers); r.out.flush() }
    private fun xml(r: Request, code: Int, text: String, vararg headers: Pair<String, String>) {
        val b = ("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n$text").toByteArray()
        head(r, code, b.size.toLong(), "Content-Type" to "application/xml; charset=utf-8", *headers)
        r.out.write(b); r.out.flush()
    }

    // ---------------------------------------------------------------- password (RFC 7616, MD5: the only variant macOS supports)

    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
    private fun md5(s: String) = hex(MessageDigest.getInstance("MD5").digest(s.toByteArray()))
    private fun sign(time: String) = hex(Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key, "HmacSHA256")) }.doFinal(time.toByteArray()))
    private fun nonce() = java.lang.Long.toHexString(System.currentTimeMillis()).let { "$it-${sign(it)}" }
    private fun ours(nonce: String) = MessageDigest.isEqual(sign(nonce.substringBefore('-')).toByteArray(), nonce.substringAfter('-', "").toByteArray())
    private fun fresh(nonce: String) = ours(nonce) && System.currentTimeMillis() - (nonce.substringBefore('-').toLongOrNull(16) ?: 0) in 0..NONCE_LIFE
    private fun fields(header: String?): Map<String, String> =
        if (header == null || !header.startsWith("Digest ", true)) emptyMap()
        else Regex("(\\w+)=(?:\"([^\"]*)\"|([^\\s,]+))").findAll(header.substring(7)).associate { it.groupValues[1].lowercase(Locale.ROOT) to it.groupValues[2].ifEmpty { it.groupValues[3] } }
    private fun stale(header: String?) = fields(header)["nonce"]?.let { ours(it) && !fresh(it) } ?: false

    private fun authorize(r: Request): Boolean {
        val f = fields(r["authorization"])
        val nonce = f["nonce"] ?: return false
        val expected = md5(listOf(md5("$username:$REALM:$password"), nonce, f["nc"].orEmpty(), f["cnonce"].orEmpty(), "auth", md5("${r.method}:${f["uri"].orEmpty()}")).joinToString(":"))
        val right = f["username"] == username && f["qop"] == "auth" && f["uri"] == r.target && MessageDigest.isEqual(expected.toByteArray(), f["response"].orEmpty().toByteArray())
        if (!right) Thread.sleep(400)   // slows down guessing
        return right && fresh(nonce)
    }
    private fun challenge(r: Request, stale: Boolean, close: Boolean) {
        val digest = "WWW-Authenticate" to "Digest realm=\"$REALM\", qop=\"auth\", algorithm=MD5, nonce=\"${nonce()}\"" + if (stale) ", stale=true" else ""
        if (close) reply(r, 401, digest, "Connection" to "close") else reply(r, 401, digest)
    }

    // ---------------------------------------------------------------- files

    /** Names below the top level. Finder may send letters like "ż" in two parts; existing names win, new ones are stored whole. */
    private fun names(view: ProviderFileSystemView, rawPath: String): List<String> {
        val parts = rawPath.split('/').filter { it.isNotEmpty() && it != "." }.map { Uri.decode(it) }
        if (parts.any { it == ".." || '/' in it || '\u0000' in it }) throw Status(403)
        var at = ""
        return parts.map { p ->
            val whole = Normalizer.normalize(p, Normalizer.Form.NFC)
            val name = if (whole == p || view.getFile("$at/$p").doesExist()) p else whole
            at += "/$name"
            name
        }
    }
    private fun ProviderFileSystemView.at(names: List<String>): FtpFile = getFile("/" + names.joinToString("/"))
    private fun FtpFile.local() = physicalFile as? Path ?: throw Status(403)
    /** The top level and the drives themselves must never be removed, replaced or created. */
    private fun changeable(names: List<String>) { if (names.size < 2) throw Status(403) }

    private fun handle(r: Request) {
        val view = ProviderFileSystemView(user)
        val names = names(view, r.path)
        val file = view.at(names)
        when (r.method) {
            "OPTIONS" -> reply(r, 200, "DAV" to "1, 2", "MS-Author-Via" to "DAV", "Allow" to "OPTIONS, GET, HEAD, PUT, DELETE, MKCOL, COPY, MOVE, PROPFIND, PROPPATCH, LOCK, UNLOCK")
            "PROPFIND" -> {
                drain(r.body, 1L shl 20)
                if (!file.doesExist()) throw Status(404)
                val b = StringBuilder("<D:multistatus xmlns:D=\"DAV:\">")
                describe(b, names, file, true)
                if (file.isDirectory && r["depth"] != "0") for (f in file.listFiles() ?: throw Status(403)) if (!f.name.startsWith(TEMP)) describe(b, names + f.name, f, false)
                xml(r, 207, b.append("</D:multistatus>").toString())
            }
            "GET", "HEAD" -> send(r, file)
            "PUT" -> {
                changeable(names)
                if (file.isDirectory || r["content-range"] != null) throw Status(405)
                val parent = view.at(names.dropLast(1))
                if (!parent.isDirectory) throw Status(409)
                if (!file.isWritable) throw Status(403)
                val size = (r["content-length"] ?: r["x-expected-entity-length"])?.toLongOrNull() ?: 0
                if (size > File(parent.local().toString()).usableSpace) throw Status(507)
                val existed = file.doesExist()
                // Written aside first: a broken connection leaves the previous file untouched.
                val temp = view.at(names.dropLast(1) + (TEMP + UUID.randomUUID()))
                var done = false
                try {
                    temp.createOutputStream(0).use { r.body.copyTo(it, 1 shl 18) }
                    temp.local().moveTo(file.local(), StandardCopyOption.REPLACE_EXISTING)
                    done = true
                } finally { if (!done) temp.delete() }
                reply(r, if (existed) 204 else 201)
            }
            "MKCOL" -> {
                changeable(names)
                if (file.doesExist()) throw Status(405)
                if (!view.at(names.dropLast(1)).isDirectory) throw Status(409)
                if (!file.mkdir()) throw Status(403)
                reply(r, 201)
            }
            "DELETE" -> {
                changeable(names)
                if (!file.doesExist()) throw Status(404)
                remove(file)
                reply(r, 204)
            }
            "MOVE", "COPY" -> transfer(r, view, names, file)
            "LOCK" -> {
                val token = Regex("<(opaquelocktoken:[^>]+)>").find(r["if"].orEmpty())?.groupValues?.get(1) ?: "opaquelocktoken:${UUID.randomUUID()}"
                drain(r.body, 1L shl 20)
                val existed = file.doesExist()
                if (!existed) {
                    changeable(names)
                    if (!view.at(names.dropLast(1)).isDirectory) throw Status(409)
                    if (!file.isWritable) throw Status(403)
                    file.createOutputStream(0).close()
                }
                xml(r, if (existed) 200 else 201, "<D:prop xmlns:D=\"DAV:\"><D:lockdiscovery><D:activelock><D:locktype><D:write/></D:locktype><D:lockscope><D:exclusive/></D:lockscope>" +
                    "<D:depth>infinity</D:depth><D:timeout>Second-3600</D:timeout><D:locktoken><D:href>${escape(token)}</D:href></D:locktoken><D:lockroot><D:href>${href(names, file)}</D:href></D:lockroot>" +
                    "</D:activelock></D:lockdiscovery></D:prop>", "Lock-Token" to "<$token>")
            }
            "UNLOCK" -> reply(r, 204)
            "PROPPATCH" -> {
                // Extra properties are not kept; programs only need to hear that nothing went wrong.
                drain(r.body, 1L shl 20)
                if (!file.doesExist()) throw Status(404)
                xml(r, 207, "<D:multistatus xmlns:D=\"DAV:\"><D:response><D:href>${href(names, file)}</D:href><D:propstat><D:prop/><D:status>HTTP/1.1 200 OK</D:status></D:propstat></D:response></D:multistatus>")
            }
            else -> throw Status(405)
        }
    }

    private fun transfer(r: Request, view: ProviderFileSystemView, names: List<String>, file: FtpFile) {
        if (!file.doesExist()) throw Status(404)
        val raw = r["destination"] ?: throw Status(400)
        val target = names(view, if (raw.startsWith("/")) raw else "/" + raw.substringAfter("://").substringAfter('/', ""))
        val move = r.method == "MOVE"
        changeable(target)
        if (move) changeable(names)
        if (target == names) throw Status(403)
        if (target.size > names.size && target.subList(0, names.size) == names) throw Status(409)   // into itself
        if (names.size > target.size && names.subList(0, target.size) == target) throw Status(409)  // over its own parent
        val to = view.at(target)
        if (!view.at(target.dropLast(1)).isDirectory) throw Status(409)
        if (!to.isWritable) throw Status(403)
        // On a USB drive "a.txt" and "A.txt" are one file, so changing only the case must not delete it.
        val same = move && names.dropLast(1) == target.dropLast(1) && names.last().equals(target.last(), true)
        val existed = to.doesExist() && !same
        if (existed && r["overwrite"].equals("F", true)) throw Status(412)
        // Whatever is replaced steps aside until the new one is in place.
        val aside = if (existed) view.at(target.dropLast(1) + (TEMP + UUID.randomUUID())) else null
        if (aside != null) to.local().moveTo(aside.local())
        var done = false
        try {
            if (same) {
                // The drive ignores a rename that changes only the case, so it goes through another name.
                val step = view.at(target.dropLast(1) + (TEMP + UUID.randomUUID()))
                file.local().moveTo(step.local())
                try { step.local().moveTo(to.local()) } catch (e: IOException) { step.local().moveTo(file.local()); throw e }
            } else if (move && names.first() == target.first()) file.local().moveTo(to.local())
            else {
                copy(file, to, r["depth"] == "0" && !move)
                if (move) { done = true; remove(file) }
            }
            done = true
        } finally {
            if (!done) {
                if (to.doesExist() && file.doesExist() && !same) try { remove(to) } catch (e: IOException) { e.printStackTrace() }
                if (aside != null && !to.doesExist()) aside.local().moveTo(to.local())
            }
        }
        if (aside != null) remove(aside)
        reply(r, if (existed) 204 else 201)
    }

    private fun copy(from: FtpFile, to: FtpFile, shallow: Boolean) {
        if (from.isDirectory) {
            if (!to.mkdir()) throw IOException("Cannot create ${to.absolutePath}")
            if (shallow) return
            val view = ProviderFileSystemView(user)
            for (f in from.listFiles() ?: throw IOException("Cannot list ${from.absolutePath}")) copy(f, view.getFile("${to.absolutePath}/${f.name}"), false)
        } else {
            from.createInputStream(0).use { i -> to.createOutputStream(0).use { i.copyTo(it, 1 shl 18) } }
            to.setLastModified(from.lastModified)
        }
    }

    private fun remove(f: FtpFile) {
        if (f.isDirectory) for (c in f.listFiles() ?: throw Status(403)) remove(c)
        if (!f.delete()) throw Status(403, "Cannot delete ${f.absolutePath}")
    }

    private fun send(r: Request, file: FtpFile) {
        if (!file.doesExist()) throw Status(404)
        if (file.isDirectory) {
            val b = "Pliki TV. W Finderze wybierz Idź > Połącz z serwerem i wpisz ten adres.".toByteArray()
            head(r, 200, b.size.toLong(), "Content-Type" to "text/plain; charset=utf-8")
            if (r.method == "GET") r.out.write(b)
            r.out.flush(); return
        }
        val size = file.size
        var from = 0L; var to = size - 1
        val range = r["range"]?.let { Regex("bytes=(\\d*)-(\\d*)").matchEntire(it.trim()) }?.takeIf { it.groupValues[1] + it.groupValues[2] != "" }
            ?.takeIf { r["if-range"].let { c -> c == null || c == tag(file) } }
        if (range != null) {
            val (a, b) = range.destructured
            if (a.isEmpty()) from = maxOf(0, size - (b.toLongOrNull() ?: 0)) else { from = a.toLongOrNull() ?: size; if (b.isNotEmpty()) to = minOf(to, b.toLongOrNull() ?: to) }
            if (from >= size || to < from) { reply(r, 416, "Content-Range" to "bytes */$size"); return }
        }
        val headers = mutableListOf("Content-Type" to type(file.name), "Last-Modified" to date(file), "ETag" to tag(file), "Accept-Ranges" to "bytes")
        if (range != null) headers += "Content-Range" to "bytes $from-$to/$size"
        val length = to - from + 1
        if (r.method == "HEAD" || length <= 0) { head(r, if (range != null) 206 else 200, maxOf(0, length), *headers.toTypedArray()); r.out.flush(); return }
        file.createInputStream(from).use { i ->
            head(r, if (range != null) 206 else 200, length, *headers.toTypedArray())
            val b = ByteArray(1 shl 18)
            var left = length
            while (left > 0) {
                val n = i.read(b, 0, minOf(left, b.size.toLong()).toInt())
                if (n < 0) throw EOFException()
                r.out.write(b, 0, n)
                left -= n
            }
        }
        r.out.flush()
    }

    private fun type(name: String) = URLConnection.guessContentTypeFromName(name.replace('#', '_')) ?: "application/octet-stream"
    private fun date(f: FtpFile) = DATE.format(Instant.ofEpochMilli(f.lastModified))
    private fun tag(f: FtpFile) = "\"${java.lang.Long.toHexString(f.size)}-${java.lang.Long.toHexString(f.lastModified)}\""
    private fun escape(s: String) = s.replace(Regex("[\\x00-\\x08\\x0B\\x0C\\x0E-\\x1F\\uFFFE\\uFFFF]"), "?").replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
    private fun href(names: List<String>, f: FtpFile) = names.joinToString("") { "/" + Uri.encode(it).replace("'", "%27") } + if (f.isDirectory || names.isEmpty()) "/" else ""

    private fun describe(b: StringBuilder, names: List<String>, f: FtpFile, space: Boolean) {
        val dir = f.isDirectory
        b.append("<D:response><D:href>").append(href(names, f)).append("</D:href><D:propstat><D:prop><D:displayname>").append(escape(names.lastOrNull() ?: REALM)).append("</D:displayname>")
        b.append("<D:getlastmodified>").append(date(f)).append("</D:getlastmodified><D:creationdate>").append(Instant.ofEpochMilli(f.lastModified / 1000 * 1000)).append("</D:creationdate>")
        if (dir) b.append("<D:resourcetype><D:collection/></D:resourcetype>")
        else b.append("<D:resourcetype/><D:getcontentlength>").append(f.size).append("</D:getcontentlength><D:getcontenttype>").append(type(f.name)).append("</D:getcontenttype><D:getetag>").append(escape(tag(f))).append("</D:getetag>")
        b.append("<D:supportedlock><D:lockentry><D:lockscope><D:exclusive/></D:lockscope><D:locktype><D:write/></D:locktype></D:lockentry></D:supportedlock>")
        if (dir && space) (f.physicalFile as? Path)?.let {
            val d = File(it.toString())
            b.append("<D:quota-available-bytes>").append(d.usableSpace).append("</D:quota-available-bytes><D:quota-used-bytes>").append(d.totalSpace - d.usableSpace).append("</D:quota-used-bytes>")
        }
        b.append("</D:prop><D:status>HTTP/1.1 200 OK</D:status></D:propstat></D:response>")
    }
}
