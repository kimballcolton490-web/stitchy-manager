package com.stitchy.manager

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

class Progress {
    @Volatile var cancel = false
    @Volatile var current = ""
    @Volatile var done = 0L
    @Volatile var total = 0L
    @Volatile var errors = 0
    @Volatile var lastError = ""
}

/** Pure helpers, no Android types, checkable off-device. */
object Names {
    fun batch(pattern: String, original: String, index: Int): String {
        val dot = original.lastIndexOf('.')
        val base = if (dot > 0) original.substring(0, dot) else original
        val ext = if (dot > 0) original.substring(dot) else ""
        return pattern
            .replace("{name}", base)
            .replace("{n3}", String.format("%03d", index))
            .replace("{n}", index.toString()) + ext
    }

    fun unique(wanted: String, existing: Set<String>): String {
        if (wanted !in existing) return wanted
        val dot = wanted.lastIndexOf('.')
        val base = if (dot > 0) wanted.substring(0, dot) else wanted
        val ext = if (dot > 0) wanted.substring(dot) else ""
        var i = 1
        while (true) {
            val c = "$base ($i)$ext"
            if (c !in existing) return c
            i++
        }
    }
}

object Hex {
    fun dump(bytes: ByteArray, len: Int, base: Long): String {
        val sb = StringBuilder()
        var i = 0
        while (i < len) {
            sb.append(String.format("%08X  ", base + i))
            val n = minOf(16, len - i)
            for (j in 0 until 16) {
                if (j < n) sb.append(String.format("%02X ", bytes[i + j].toInt() and 0xFF)) else sb.append("   ")
                if (j == 7) sb.append(' ')
            }
            sb.append(' ')
            for (j in 0 until n) {
                val c = bytes[i + j].toInt() and 0xFF
                sb.append(if (c in 32..126) c.toChar() else '.')
            }
            sb.append('\n')
            i += 16
        }
        return sb.toString()
    }

    fun toHex(b: ByteArray): String {
        val sb = StringBuilder()
        for (x in b) sb.append(String.format("%02x", x.toInt() and 0xFF))
        return sb.toString()
    }

    /** Reads up to [max] bytes starting at [offset]. Returns the bytes actually read. */
    fun readRange(n: FsNode, offset: Long, max: Int): ByteArray {
        n.openIn().use { i ->
            var skipped = 0L
            while (skipped < offset) {
                val s = i.skip(offset - skipped)
                if (s <= 0) {
                    if (i.read() < 0) return ByteArray(0)
                    skipped++
                } else {
                    skipped += s
                }
            }
            val buf = ByteArray(max)
            var got = 0
            while (got < max) {
                val r = i.read(buf, got, max - got)
                if (r < 0) break
                got += r
            }
            return buf.copyOf(got)
        }
    }
}

object Ops {
    fun pump(i: InputStream, o: OutputStream, p: Progress) {
        val buf = ByteArray(256 * 1024)
        while (!p.cancel) {
            val r = i.read(buf)
            if (r < 0) break
            o.write(buf, 0, r)
            p.done += r
        }
    }

    fun totalSize(n: FsNode, p: Progress? = null): Long {
        if (p?.cancel == true) return 0L
        if (!n.isDir) return n.size
        var t = 0L
        n.list()?.forEach { t += totalSize(it, p) }
        return t
    }

    private fun isInside(src: FsNode, dest: FsNode): Boolean {
        if (src.rawFile == null || dest.rawFile == null) return false
        return dest.path == src.path || dest.path.startsWith(src.path + "/")
    }

    fun copy(src: FsNode, destDir: FsNode, p: Progress): FsNode? {
        if (p.cancel) return null
        if (src.isDir && isInside(src, destDir)) {
            p.errors++
            p.lastError = "Cannot copy a folder into itself: ${src.name}"
            return null
        }
        val existing = destDir.list()?.map { it.name }?.toSet() ?: emptySet()
        val target = Names.unique(src.name, existing)
        p.current = src.name
        try {
            if (src.isDir) {
                val kids = src.list()
                if (kids == null) {
                    p.errors++
                    p.lastError = "Cannot read ${src.name}"
                    return null
                }
                val d = destDir.createDir(target)
                if (d == null) {
                    p.errors++
                    p.lastError = "Cannot create folder $target"
                    return null
                }
                for (k in kids) {
                    if (p.cancel) break
                    copy(k, d, p)
                }
                return d
            }
            val d = destDir.createFile(target)
            if (d == null) {
                p.errors++
                p.lastError = "Cannot create $target"
                return null
            }
            src.openIn().use { i -> d.openOut().use { o -> pump(i, o, p) } }
            return d
        } catch (e: Exception) {
            p.errors++
            p.lastError = "${src.name}: ${e.message}"
            return null
        }
    }

    fun deleteTree(n: FsNode, p: Progress): Boolean {
        if (p.cancel) return false
        p.current = n.name
        if (n.isDir && n.rawFile != null) {
            n.list()?.forEach { deleteTree(it, p) }
        }
        val ok = n.delete()
        if (!ok) {
            p.errors++
            p.lastError = "Could not delete ${n.name}"
        }
        return ok
    }

    fun move(src: FsNode, destDir: FsNode, p: Progress): Boolean {
        val rs = src.rawFile
        val rd = destDir.rawFile
        if (rs != null && rd != null) {
            val existing = destDir.list()?.map { it.name }?.toSet() ?: emptySet()
            val t = java.io.File(rd, Names.unique(src.name, existing))
            if (!isInside(src, destDir) && rs.renameTo(t)) {
                p.done += if (src.isDir) 0L else src.size
                return true
            }
        }
        val before = p.errors
        copy(src, destDir, p) ?: return false
        if (p.errors != before || p.cancel) return false
        return deleteTree(src, p)
    }

    fun search(root: FsNode, q: String, out: MutableList<FsNode>, p: Progress, cap: Int) {
        if (p.cancel || out.size >= cap) return
        val kids = root.list() ?: return
        for (k in kids) {
            if (p.cancel || out.size >= cap) return
            p.current = k.name
            if (k.name.contains(q, ignoreCase = true)) out.add(k)
            if (k.isDir) search(k, q, out, p, cap)
        }
    }

    fun hashAll(n: FsNode, p: Progress): Map<String, String> {
        val md5 = MessageDigest.getInstance("MD5")
        val sha1 = MessageDigest.getInstance("SHA-1")
        val sha256 = MessageDigest.getInstance("SHA-256")
        val crc = CRC32()
        n.openIn().use { i ->
            val buf = ByteArray(256 * 1024)
            while (!p.cancel) {
                val r = i.read(buf)
                if (r < 0) break
                md5.update(buf, 0, r)
                sha1.update(buf, 0, r)
                sha256.update(buf, 0, r)
                crc.update(buf, 0, r)
                p.done += r
            }
        }
        if (p.cancel) return emptyMap()
        return linkedMapOf(
            "MD5" to Hex.toHex(md5.digest()),
            "SHA-1" to Hex.toHex(sha1.digest()),
            "SHA-256" to Hex.toHex(sha256.digest()),
            "CRC32" to String.format("%08x", crc.value)
        )
    }
}

object Archive {
    fun zip(srcs: List<FsNode>, destDir: FsNode, zipName: String, p: Progress): FsNode? {
        val out = destDir.createFile(zipName) ?: return null
        ZipOutputStream(BufferedOutputStream(out.openOut())).use { zos ->
            for (s in srcs) add(zos, s, s.name, p)
        }
        return out
    }

    private fun add(zos: ZipOutputStream, n: FsNode, entry: String, p: Progress) {
        if (p.cancel) return
        if (n.isDir) {
            zos.putNextEntry(ZipEntry("$entry/"))
            zos.closeEntry()
            n.list()?.forEach { add(zos, it, "$entry/${it.name}", p) }
        } else {
            p.current = n.name
            val ze = ZipEntry(entry)
            if (n.modified > 0) ze.time = n.modified
            zos.putNextEntry(ze)
            n.openIn().use { Ops.pump(it, zos, p) }
            zos.closeEntry()
        }
    }

    fun listEntries(src: FsNode, cap: Int = 5000): List<String> {
        val out = ArrayList<String>()
        ZipInputStream(BufferedInputStream(src.openIn())).use { z ->
            var e: ZipEntry? = z.nextEntry
            while (e != null && out.size < cap) {
                out.add(e.name)
                e = z.nextEntry
            }
        }
        return out
    }

    /** Extracts into [destDir]. Entries with ".." segments are skipped. Returns files written. */
    fun unzip(src: FsNode, destDir: FsNode, p: Progress): Int {
        var count = 0
        val dirs = HashMap<String, FsNode>()

        fun ensure(path: String): FsNode? {
            if (path.isEmpty()) return destDir
            val cached = dirs[path]
            if (cached != null) return cached
            val parent = ensure(path.substringBeforeLast('/', "")) ?: return null
            val name = path.substringAfterLast('/')
            val existing = parent.list()?.firstOrNull { it.name == name && it.isDir }
            val d = existing ?: parent.createDir(name) ?: return null
            dirs[path] = d
            return d
        }

        ZipInputStream(BufferedInputStream(src.openIn())).use { zin ->
            var e: ZipEntry? = zin.nextEntry
            while (e != null) {
                if (p.cancel) break
                val segs = e.name.replace('\\', '/').split('/').filter { it.isNotEmpty() }
                if (segs.any { it == ".." || it == "." }) {
                    p.errors++
                    p.lastError = "Skipped unsafe entry: ${e.name}"
                } else if (segs.isNotEmpty()) {
                    if (e.isDirectory) {
                        ensure(segs.joinToString("/"))
                    } else {
                        val parent = ensure(segs.dropLast(1).joinToString("/"))
                        val fname = segs.last()
                        if (parent == null) {
                            p.errors++
                        } else {
                            p.current = fname
                            val existing = parent.list()?.firstOrNull { it.name == fname && !it.isDir }
                            val f = existing ?: parent.createFile(fname)
                            if (f == null) {
                                p.errors++
                            } else {
                                f.openOut().use { o -> Ops.pump(zin, o, p) }
                                count++
                            }
                        }
                    }
                }
                e = zin.nextEntry
            }
        }
        return count
    }
}
