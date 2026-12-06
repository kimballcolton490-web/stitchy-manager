package com.stitchy.manager

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.webkit.MimeTypeMap
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** One entry in either a plain filesystem path or a Storage Access Framework tree. */
interface FsNode {
    val name: String
    val isDir: Boolean
    val size: Long
    val modified: Long
    val path: String
    val rawFile: File?
    fun list(): List<FsNode>?
    fun openIn(): InputStream
    fun openOut(): OutputStream
    fun createFile(name: String): FsNode?
    fun createDir(name: String): FsNode?
    fun delete(): Boolean
    fun rename(newName: String): FsNode?
}

class RawNode(val file: File) : FsNode {
    override val name: String = if (file.name.isEmpty()) file.path else file.name
    override val isDir: Boolean by lazy { file.isDirectory }
    override val size: Long by lazy { if (file.isFile) file.length() else 0L }
    override val modified: Long by lazy { file.lastModified() }
    override val path: String = file.absolutePath
    override val rawFile: File? = file

    override fun list(): List<FsNode>? = file.listFiles()?.map { RawNode(it) }
    override fun openIn(): InputStream = FileInputStream(file)
    override fun openOut(): OutputStream = FileOutputStream(file)

    override fun createFile(name: String): FsNode? {
        val f = File(file, name)
        return try {
            if (f.createNewFile() || f.exists()) RawNode(f) else null
        } catch (e: IOException) {
            null
        }
    }

    override fun createDir(name: String): FsNode? {
        val f = File(file, name)
        return if (f.mkdir() || f.isDirectory) RawNode(f) else null
    }

    override fun delete(): Boolean = file.delete()

    override fun rename(newName: String): FsNode? {
        val parent = file.parentFile ?: return null
        val t = File(parent, newName)
        return if (file.renameTo(t)) RawNode(t) else null
    }
}

/** A document inside a tree granted through ACTION_OPEN_DOCUMENT_TREE. */
class SafNode(
    private val resolver: ContentResolver,
    private val tree: Uri,
    private val docId: String,
    override val name: String,
    override val isDir: Boolean,
    override val size: Long,
    override val modified: Long
) : FsNode {

    companion object {
        private val COLS = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED
        )

        fun forDoc(resolver: ContentResolver, tree: Uri, docId: String): SafNode {
            val n = docId.substringAfterLast('/').substringAfterLast(':').ifEmpty { docId }
            return SafNode(resolver, tree, docId, n, true, 0L, 0L)
        }
    }

    private val uri: Uri get() = DocumentsContract.buildDocumentUriUsingTree(tree, docId)
    override val path: String get() = "saf:$docId"
    override val rawFile: File? = null

    override fun list(): List<FsNode>? {
        val childUri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId)
        val out = ArrayList<FsNode>()
        try {
            val c = resolver.query(childUri, COLS, null, null, null) ?: return null
            c.use {
                while (it.moveToNext()) {
                    val id = it.getString(0) ?: continue
                    val n = it.getString(1) ?: continue
                    val m = it.getString(2) ?: ""
                    val sz = if (it.isNull(3)) 0L else it.getLong(3)
                    val mod = if (it.isNull(4)) 0L else it.getLong(4)
                    out.add(SafNode(resolver, tree, id, n, m == DocumentsContract.Document.MIME_TYPE_DIR, sz, mod))
                }
            }
        } catch (e: Exception) {
            return null
        }
        return out
    }

    override fun openIn(): InputStream =
        resolver.openInputStream(uri) ?: throw IOException("Cannot open $name")

    override fun openOut(): OutputStream =
        resolver.openOutputStream(uri, "wt") ?: throw IOException("Cannot write $name")

    override fun createFile(name: String): FsNode? {
        val ext = name.substringAfterLast('.', "").lowercase()
        val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
        return try {
            val u = DocumentsContract.createDocument(resolver, uri, mime, name) ?: return null
            SafNode(resolver, tree, DocumentsContract.getDocumentId(u), name, false, 0L, 0L)
        } catch (e: Exception) {
            null
        }
    }

    override fun createDir(name: String): FsNode? {
        return try {
            val u = DocumentsContract.createDocument(
                resolver, uri, DocumentsContract.Document.MIME_TYPE_DIR, name
            ) ?: return null
            SafNode(resolver, tree, DocumentsContract.getDocumentId(u), name, true, 0L, 0L)
        } catch (e: Exception) {
            null
        }
    }

    override fun delete(): Boolean = try {
        DocumentsContract.deleteDocument(resolver, uri)
    } catch (e: Exception) {
        false
    }

    override fun rename(newName: String): FsNode? {
        return try {
            val u = DocumentsContract.renameDocument(resolver, uri, newName) ?: return null
            SafNode(resolver, tree, DocumentsContract.getDocumentId(u), newName, isDir, size, modified)
        } catch (e: Exception) {
            null
        }
    }
}

/** A clickable row on the roots screen. Not a real file. */
class LinkNode(
    override val name: String,
    val sub: String,
    val onOpen: () -> Unit
) : FsNode {
    override val isDir: Boolean = true
    override val size: Long = 0L
    override val modified: Long = 0L
    override val path: String = "link:$name"
    override val rawFile: File? = null
    override fun list(): List<FsNode>? = null
    override fun openIn(): InputStream = throw UnsupportedOperationException()
    override fun openOut(): OutputStream = throw UnsupportedOperationException()
    override fun createFile(name: String): FsNode? = null
    override fun createDir(name: String): FsNode? = null
    override fun delete(): Boolean = false
    override fun rename(newName: String): FsNode? = null
}

/** Persisted SAF grants and bookmarks. */
class SafStore(private val ctx: Context) {
    private val prefs = ctx.getSharedPreferences("stitchy", Context.MODE_PRIVATE)

    fun trees(): List<Uri> =
        (prefs.getStringSet("trees", emptySet()) ?: emptySet()).map { Uri.parse(it) }.sortedBy { it.toString() }

    fun addTree(uri: Uri) {
        val s = HashSet(prefs.getStringSet("trees", emptySet()) ?: emptySet())
        s.add(uri.toString())
        prefs.edit().putStringSet("trees", s).apply()
    }

    fun removeTree(uri: Uri) {
        val s = HashSet(prefs.getStringSet("trees", emptySet()) ?: emptySet())
        s.remove(uri.toString())
        prefs.edit().putStringSet("trees", s).apply()
    }

    fun hasPersisted(uri: Uri): Boolean =
        ctx.contentResolver.persistedUriPermissions.any { it.uri == uri && it.isWritePermission }

    /** A granted tree that is [docId] itself or an ancestor of it. */
    fun findFor(docId: String): Uri? = trees().firstOrNull {
        val t = DocumentsContract.getTreeDocumentId(it)
        docId == t || docId.startsWith("$t/")
    }

    fun bookmarks(): List<String> =
        (prefs.getStringSet("bookmarks", emptySet()) ?: emptySet()).sorted()

    fun addBookmark(path: String) {
        val s = HashSet(prefs.getStringSet("bookmarks", emptySet()) ?: emptySet())
        s.add(path)
        prefs.edit().putStringSet("bookmarks", s).apply()
    }

    fun removeBookmark(path: String) {
        val s = HashSet(prefs.getStringSet("bookmarks", emptySet()) ?: emptySet())
        s.remove(path)
        prefs.edit().putStringSet("bookmarks", s).apply()
    }
}
