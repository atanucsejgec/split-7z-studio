package com.crontel.split7zstudio

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.OpenableColumns
import android.system.Os
import androidx.core.content.edit
import androidx.core.net.toUri
import java.io.EOFException
import java.io.File
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.io.InputStream
import java.io.OutputStream

/*
 * The app needs no storage permission. Files and folders are picked with the system file picker,
 * which hands over addresses (content URIs) in place of paths.
 */

/** A document that was picked or shared. */
class DocSource(
    private val cr: ContentResolver,
    val uri: Uri,
    override val name: String,
    known: Long?,
    override val modified: Long = 0,
    /** Can it be deleted afterwards? */
    val deletable: Boolean = false,
) : Source {
    override val size: Long by lazy { known ?: measure() }

    override val file: File? by lazy {
        // the length must be right: some phones show an empty file where this app may not look
        runCatching { pathOf(uri)?.takeIf { it.isFile && it.length() == size && readable(it) } }.getOrNull()
    }

    private fun readable(file: File) = runCatching { FileInputStream(file).close() }.isSuccess

    override fun open(at: Long): InputStream {
        val input = runCatching { cr.openFileDescriptor(uri, "r") }.getOrNull()?.let { ParcelFileDescriptor.AutoCloseInputStream(it) }
        if (input != null && (at == 0L || runCatching { input.channel.position(at) }.isSuccess)) return input
        input?.close()
        // what comes from the internet can only be read from its start
        return (cr.openInputStream(uri) ?: throw FileNotFoundException(name)).apply { pass(at) }
    }

    private fun InputStream.pass(count: Long) {
        val buf = ByteArray(1 shl 16)
        var left = count
        while (left > 0) left -= read(buf, 0, minOf(left, buf.size.toLong()).toInt()).also { if (it < 0) throw EOFException(name) }
    }

    /** Few apps leave the size out. Then the file has to be read once to know it. */
    private fun measure(): Long {
        runCatching { cr.openFileDescriptor(uri, "r")?.use { it.statSize } }.getOrNull()?.let { if (it >= 0) return it }
        val buf = ByteArray(1 shl 18)
        return runCatching { cr.openInputStream(uri)!!.use { i -> generateSequence { i.read(buf).takeIf { it >= 0 } }.sumOf { it.toLong() } } }.getOrDefault(0)
    }

    override fun delete() = runCatching { DocumentsContract.deleteDocument(cr, uri) }.getOrDefault(false)
}

/** The path behind a document, if its address says it. */
private fun pathOf(uri: Uri): File? {
    val id = runCatching { DocumentsContract.getDocumentId(uri) }.getOrNull() ?: return null
    return pathOf(uri.authority, id)
}

private const val EXTERNAL = "com.android.externalstorage.documents"

private fun pathOf(authority: String?, id: String): File? = when {
    id.startsWith("raw:") -> File(id.removePrefix("raw:"))
    authority != EXTERNAL || ':' !in id -> null
    id.startsWith("primary:") -> File(Environment.getExternalStorageDirectory(), id.substringAfter(':'))
    id.startsWith("home:") -> File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS), id.substringAfter(':'))
    else -> File("/storage/" + id.replaceFirst(':', '/'))
}

/** A folder that was picked with the system picker. */
class TreeFolder(private val cr: ContentResolver, private val tree: Uri, private val doc: Uri, override val label: String) : Folder {
    private class Child(val name: String, val uri: Uri, val folder: Boolean)

    // asking for the list of files takes long: it is read once and then kept up to date
    private var children: MutableList<Child>? = null

    override val id: String get() = doc.toString()
    override val path: File? get() = null
    override val shared get() = true
    private val stat by lazy {      // opened for reading, a folder tells how full its disk is
        runCatching { cr.openFileDescriptor(doc, "r")!!.use { Os.fstatvfs(it.fileDescriptor) } }.getOrNull()
    }
    override val disk: Long get() = stat?.let { it.f_blocks * it.f_frsize } ?: 0
    override fun free(): Long? = stat?.let { it.f_bavail * it.f_frsize }

    private fun children(): MutableList<Child> = children ?: mutableListOf<Child>().also { list ->
        cr.list(tree, DocumentsContract.getDocumentId(doc)) { id, name, folder, _, _, _ ->
            list += Child(name, DocumentsContract.buildDocumentUriUsingTree(tree, id), folder)
        }
        children = list
    }

    private fun find(name: String) = children().firstOrNull { it.name == name } ?: children().firstOrNull { it.name.equals(name, ignoreCase = true) }

    override fun names() = children().map { it.name }.toSet()
    override fun isFolder(name: String) = find(name)?.folder == true
    override fun inUse(name: String): Boolean {
        val child = find(name) ?: return false
        return !child.folder || TreeFolder(cr, tree, child.uri, name).names().isNotEmpty()
    }

    override fun open(name: String): Folder {
        find(name)?.let { if (it.folder) return TreeFolder(cr, tree, it.uri, it.name) }
        return TreeFolder(cr, tree, make(name, Document.MIME_TYPE_DIR), name).also { it.children = mutableListOf() }
    }

    private fun make(name: String, type: String): Uri {
        val list = children()
        val uri = try { DocumentsContract.createDocument(cr, doc, type, name) } catch (e: Exception) {
            throw Failed("$name could not be saved: ${reason(e.message.orEmpty()).replaceFirstChar { it.lowercase() }}")
        } ?: throw Failed("$name could not be saved")
        list += Child(name, uri, type == Document.MIME_TYPE_DIR)
        return uri
    }

    // this type is the only one that never adds an ending to the name
    override fun create(name: String): OutputStream =
        cr.openOutputStream(make(name, "application/octet-stream")) ?: throw Failed("$name could not be saved")

    override fun delete(name: String) {
        val child = children().firstOrNull { it.name == name } ?: return
        if (runCatching { DocumentsContract.deleteDocument(cr, child.uri) }.getOrDefault(false)) children() -= child
    }
}

/** Lists what is in one folder of a picked tree. */
private fun ContentResolver.list(tree: Uri, folder: String, each: (id: String, name: String, isFolder: Boolean, size: Long?, changed: Long, flags: Int) -> Unit) {
    val columns = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE, Document.COLUMN_SIZE,
        Document.COLUMN_LAST_MODIFIED, Document.COLUMN_FLAGS)
    query(DocumentsContract.buildChildDocumentsUriUsingTree(tree, folder), columns, null, null, null)?.use { c ->
        while (c.moveToNext())
            each(c.getString(0), c.getString(1) ?: continue, c.getString(2) == Document.MIME_TYPE_DIR, if (c.isNull(3)) null else c.getLong(3), c.getLong(4), c.getInt(5))
    } ?: throw Failed("This folder could not be opened")
}

object Storage {
    private const val PREFS = "storage"
    private const val TREE = "out_tree"
    private const val READ_WRITE = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION

    /** The app's own folder for work in progress. Unlike the shared storage it can hold links, and no backup takes it along. */
    fun work(ctx: Context) = File(ctx.noBackupFilesDir, "work")

    fun link(target: File, at: File): Boolean =
        runCatching { Os.symlink(target.absolutePath, at.absolutePath); at.canRead() }.getOrDefault(false)

    /* ---------------- where results go ---------------- */

    /** The folder that was picked last, else Download/Split7zStudio. null = it has to be picked (up to Android 10). */
    fun out(ctx: Context): Folder? {
        val tree = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(TREE, null)?.let(Uri::parse)
        val ours = tree != null && ctx.contentResolver.persistedUriPermissions.any { it.uri == tree && it.isWritePermission }
        if (ours) picked(ctx, tree)?.let { return it }
        val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "Split7zStudio")
        return if (writable(dir)) PathFolder(dir, "Download/Split7zStudio", shared = true) else null
    }

    /** Uses a picked folder from now on, also after a restart. */
    fun keep(ctx: Context, tree: Uri): Folder? {
        runCatching { ctx.contentResolver.takePersistableUriPermission(tree, READ_WRITE) }
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { putString(TREE, tree.toString()) }
        return picked(ctx, tree)
    }

    /** Lets go of the folders that were picked before, but not of the one for results. */
    fun forget(ctx: Context) {
        val keep = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(TREE, null)
        for (p in ctx.contentResolver.persistedUriPermissions) if (p.uri.toString() != keep)
            runCatching {
                ctx.contentResolver.releasePersistableUriPermission(p.uri,
                    (if (p.isReadPermission) Intent.FLAG_GRANT_READ_URI_PERMISSION else 0) or (if (p.isWritePermission) Intent.FLAG_GRANT_WRITE_URI_PERMISSION else 0))
            }
    }

    /** null = the folder is gone. */
    private fun picked(ctx: Context, tree: Uri): Folder? {
        val cr = ctx.contentResolver
        val id = DocumentsContract.getTreeDocumentId(tree)
        val doc = DocumentsContract.buildDocumentUriUsingTree(tree, id)
        val name = treeName(ctx, tree) ?: return null
        val path = pathOf(tree.authority, id)
        val label = if (tree.authority == EXTERNAL) id.substringAfter(':').ifEmpty { name } else name
        return if (path != null && path.isDirectory && writable(path)) PathFolder(path, label, shared = true) else TreeFolder(cr, tree, doc, label)
    }

    /** May 7-Zip write here by itself? Only trying it out tells. */
    private fun writable(dir: File): Boolean = runCatching {
        dir.mkdirs()
        val probe = File(dir, ".write-test-${System.nanoTime()}")
        probe.createNewFile().also { probe.delete() }
    }.getOrDefault(false)

    /** Clears what a job that was cut off left behind. */
    fun clean(ctx: Context, out: Folder?) {
        wipe(work(ctx))
        out?.path?.listFiles()?.filter { it.name.startsWith(UNFINISHED) }?.forEach(::wipe)
    }

    /* ---------------- what was picked ---------------- */

    fun treeName(ctx: Context, tree: Uri): String? = runCatching {
        val doc = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        ctx.contentResolver.query(doc, arrayOf(Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
    }.getOrNull()

    /** Holds on to a folder that was picked to read from, until [forget]. */
    fun hold(ctx: Context, tree: Uri) {
        runCatching { ctx.contentResolver.takePersistableUriPermission(tree, READ_WRITE) }
            .recoverCatching { ctx.contentResolver.takePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
    }

    /** Files that were picked one by one, or shared by another app. */
    fun files(ctx: Context, uris: List<Uri>): List<DocSource> = uris.distinct().map { uri ->
        val cr = ctx.contentResolver
        val isDoc = runCatching { DocumentsContract.isDocumentUri(ctx, uri) }.getOrDefault(false)
        fun look(vararg columns: String): DocSource? = runCatching {
            cr.query(uri, columns, null, null, null)?.use { c ->
                if (!c.moveToFirst()) null else DocSource(cr, uri, c.getString(0) ?: return@use null, if (c.isNull(1)) null else c.getLong(1),
                    if (c.columnCount > 2) c.getLong(2) else 0, c.columnCount > 3 && c.getInt(3) and Document.FLAG_SUPPORTS_DELETE != 0)
            }
        }.getOrNull()
        val found = if (isDoc) look(Document.COLUMN_DISPLAY_NAME, Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED, Document.COLUMN_FLAGS) else null
        found ?: look(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
            ?: DocSource(cr, uri, uri.lastPathSegment?.substringAfterLast('/')?.ifEmpty { null } ?: "file", null)
    }

    /** What is in a picked folder: every file with its path in there, and every sub-folder. Hidden folders are left out if [depth] is given. */
    fun walk(ctx: Context, tree: Uri, depth: Int = Int.MAX_VALUE, stop: () -> Boolean, onFile: (Int) -> Unit = {}): Pair<List<Pair<String, DocSource>>, List<String>> {
        val files = mutableListOf<Pair<String, DocSource>>()
        val folders = mutableListOf<String>()
        fun visit(folder: String, path: String, level: Int) {
            val below = mutableListOf<Pair<String, String>>()
            if (stop()) throw Stopped()
            ctx.contentResolver.list(tree, folder) { id, name, isFolder, size, changed, flags ->
                val at = if (path.isEmpty()) name else "$path/$name"
                if (!isFolder) files += at to DocSource(ctx.contentResolver, DocumentsContract.buildDocumentUriUsingTree(tree, id), name, size, changed,
                    flags and Document.FLAG_SUPPORTS_DELETE != 0)
                else if (level < depth && (depth == Int.MAX_VALUE || !name.startsWith("."))) { folders += at; below += id to at }
            }
            onFile(files.size)
            for ((id, at) in below) visit(id, at, level + 1)
        }
        visit(DocumentsContract.getTreeDocumentId(tree), "", 0)
        return files to folders
    }

    /** An address that a file manager can open: it shows this folder. */
    fun viewable(folder: Folder): Uri? {
        val root = Environment.getExternalStorageDirectory().path + "/"
        val path = folder.path?.path
        return when {
            path == null -> folder.id.toUri()
            path.startsWith(root) -> DocumentsContract.buildDocumentUri(EXTERNAL, "primary:" + path.removePrefix(root))
            path.startsWith("/storage/") -> DocumentsContract.buildDocumentUri(EXTERNAL, path.removePrefix("/storage/").replaceFirst('/', ':'))
            else -> null
        }
    }
}
