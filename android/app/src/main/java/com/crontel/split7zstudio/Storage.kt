package com.crontel.split7zstudio

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.os.StatFs
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.OpenableColumns
import android.system.Os
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The app needs no storage permission. The user picks files and folders with the
 * system file picker (Storage Access Framework), which hands us content URIs.
 *
 * The 7-Zip engine is a separate program that works on real file paths, so:
 *  - inputs are "staged" into the app's private work folder: a symlink when the
 *    picked file is directly readable (e.g. an archive this app created), else a copy;
 *  - outputs go straight to a real folder when we may write there (Download/Split7zStudio
 *    on Android 11+), else they are made in the work folder and then saved into the
 *    folder the user picked.
 */

/** One file picked with the system picker. [dir] = its sub-folder inside a picked folder. */
data class Doc(val uri: Uri, val name: String, val size: Long, val dir: String = "")

/** Where finished files go. */
sealed class Out {
    abstract val label: String
    /** A real folder the engine can write into directly. */
    data class Dir(val dir: File, override val label: String) : Out()
    /** A folder picked with the system picker; files are saved into it after the engine runs. */
    data class Tree(val uri: Uri, override val label: String) : Out()
}

class CancelledException : IOException("Cancelled")

private val NUMBERED = Regex("^(.+?)\\.(\\d+)$")
private val SEVEN_Z_SIG = byteArrayOf(0x37, 0x7A, 0xBC.toByte(), 0xAF.toByte(), 0x27, 0x1C)
private const val SPARE_BYTES = 64L * 1024 * 1024

object Storage {
    private const val PREFS = "storage"
    private const val KEY_TREE = "out_tree"

    /* ---------------- work folder ---------------- */

    // Internal app storage: unlike shared storage it allows symlinks, and it is not backed up.
    private fun workRoot(ctx: Context): File = File(ctx.noBackupFilesDir, "work")

    /** A fresh, empty sub-folder of the work folder. */
    fun work(ctx: Context, sub: String): File =
        File(workRoot(ctx), sub).apply { deleteRecursively(); mkdirs() }

    fun clearWork(ctx: Context) { workRoot(ctx).deleteRecursively() }

    private fun freeBytes(dir: File): Long =
        runCatching { StatFs(dir.absolutePath).availableBytes }.getOrDefault(Long.MAX_VALUE)

    private fun needSpace(dir: File, bytes: Long) {
        val free = freeBytes(dir)
        if (bytes + SPARE_BYTES > free)
            throw IOException("Not enough free storage: needs ${humanSize(bytes)}, ${humanSize(free)} free")
    }

    /* ---------------- output folder ---------------- */

    /** The output folder: the one the user picked last, else Download/Split7zStudio if writable. */
    fun initialOut(ctx: Context): Out? = savedOut(ctx) ?: defaultOut()

    private fun defaultOut(): Out? {
        val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
            "Split7zStudio")
        return if (writable(dir)) Out.Dir(dir, "Download/Split7zStudio") else null
    }

    private fun savedOut(ctx: Context): Out? {
        val s = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_TREE, null) ?: return null
        val uri = Uri.parse(s)
        val granted = ctx.contentResolver.persistedUriPermissions.any { it.uri == uri && it.isWritePermission }
        return if (granted) treeOut(uri) else null
    }

    /** Keep access to a folder the user picked, and make it the output folder from now on. */
    fun rememberOut(ctx: Context, tree: Uri): Out {
        val cr = ctx.contentResolver
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        runCatching { cr.takePersistableUriPermission(tree, flags) }
        cr.persistedUriPermissions.filter { it.uri != tree }
            .forEach { runCatching { cr.releasePersistableUriPermission(it.uri, flags) } }
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_TREE, tree.toString()).apply()
        return treeOut(tree)
    }

    private fun treeOut(tree: Uri): Out {
        val id = DocumentsContract.getTreeDocumentId(tree)
        val label = id.substringAfter(':').ifEmpty { "Internal storage" }
        val raw = rawFile(tree.authority, id)
        return if (raw != null && writable(raw)) Out.Dir(raw, label) else Out.Tree(tree, label)
    }

    private fun writable(dir: File): Boolean = runCatching {
        dir.mkdirs()
        val probe = File(dir, ".write-test-${System.nanoTime()}")
        probe.createNewFile().also { probe.delete() }
    }.getOrDefault(false)

    /** "<name>.7z" in [dir], or "<name> (2).7z" … if that (or its split parts) already exists. */
    fun freshArchive(dir: File, name: String): File {
        fun taken(f: File) = f.exists() || File(f.path + ".001").exists()
        var f = File(dir, "$name.7z"); var n = 2
        while (taken(f)) f = File(dir, "$name (${n++}).7z")
        return f
    }

    /* ---------------- reading picked documents ---------------- */

    /** The real file behind a document, if this app may read it directly. */
    private fun rawFile(authority: String?, docId: String): File? {
        val path = when {
            docId.startsWith("raw:") -> docId.removePrefix("raw:")
            authority != "com.android.externalstorage.documents" -> return null
            docId.startsWith("primary:") ->
                Environment.getExternalStorageDirectory().path + "/" + docId.removePrefix("primary:")
            ':' in docId -> "/storage/" + docId.substringBefore(':') + "/" + docId.substringAfter(':')
            else -> return null
        }
        return File(path.trimEnd('/'))
    }

    private fun readable(doc: Doc): File? = runCatching {
        rawFile(doc.uri.authority, DocumentsContract.getDocumentId(doc.uri))
            ?.takeIf { it.isFile && it.canRead() && it.length() == doc.size }
    }.getOrNull()

    /** Name and size of documents picked with ACTION_OPEN_DOCUMENT. */
    fun describe(ctx: Context, uris: List<Uri>): List<Doc> = uris.mapNotNull { uri ->
        ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
            null, null, null)?.use { c ->
            if (!c.moveToFirst()) null
            else Doc(uri, c.getString(0) ?: uri.lastPathSegment ?: "file",
                if (c.isNull(1)) 0L else c.getLong(1))
        }
    }

    fun treeName(ctx: Context, tree: Uri): String {
        val doc = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        return runCatching {
            ctx.contentResolver.query(doc, arrayOf(Document.COLUMN_DISPLAY_NAME), null, null, null)
                ?.use { if (it.moveToFirst()) it.getString(0) else null }
        }.getOrNull() ?: "folder"
    }

    /** Walk a picked folder: [onDir] for each sub-folder (relative path), [onFile] for each file. */
    private fun walk(ctx: Context, tree: Uri, depth: Int, onDir: (String) -> Unit, onFile: (Doc) -> Unit) {
        val cols = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME,
            Document.COLUMN_MIME_TYPE, Document.COLUMN_SIZE)
        fun visit(parentId: String, rel: String, level: Int) {
            val kids = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parentId)
            ctx.contentResolver.query(kids, cols, null, null, null)?.use { c ->
                while (c.moveToNext()) {
                    val id = c.getString(0); val name = c.getString(1) ?: continue
                    val path = if (rel.isEmpty()) name else "$rel/$name"
                    if (c.getString(2) == Document.MIME_TYPE_DIR) {
                        if (name.startsWith(".") || level >= depth) continue
                        onDir(path); visit(id, path, level + 1)
                    } else onFile(Doc(DocumentsContract.buildDocumentUriUsingTree(tree, id), name,
                        if (c.isNull(3)) 0L else c.getLong(3), rel))
                }
            }
        }
        visit(DocumentsContract.getTreeDocumentId(tree), "", 0)
    }

    fun listTree(ctx: Context, tree: Uri, depth: Int = 3): List<Doc> =
        mutableListOf<Doc>().also { list -> walk(ctx, tree, depth, {}, { list.add(it) }) }

    private fun isSevenZ(ctx: Context, uri: Uri): Boolean = runCatching {
        ctx.contentResolver.openInputStream(uri)!!.use { s ->
            val b = ByteArray(6); s.readNBytesCompat(b) == 6 && b.contentEquals(SEVEN_Z_SIG)
        }
    }.getOrDefault(false)

    /**
     * Stage every split 7z archive among [docs] into [stage] (one sub-folder per source
     * folder) so the engine can open it. Returns staged first-part path → source URIs,
     * so the parts can be deleted after a successful extract.
     */
    fun stageArchives(
        ctx: Context, docs: List<Doc>, stage: File, stop: AtomicBoolean,
        onProgress: (String, Int) -> Unit,
    ): Map<String, List<Uri>> {
        val groups = docs.distinctBy { it.dir + "/" + it.name }
            .mapNotNull { d -> NUMBERED.find(d.name)?.let { Triple(d, it.groupValues[1], it.groupValues[2].toInt()) } }
            .groupBy { (d, base, _) -> d.dir + "/" + base }
            .values.filter { parts -> parts.any { it.third == 1 && isSevenZ(ctx, it.first.uri) } }
        if (groups.isEmpty()) return emptyMap()

        val plan = groups.mapIndexed { i, parts ->
            File(stage, "g$i").also { it.mkdirs() } to parts.map { it.first to readable(it.first) }
        }
        // link what is readable in place; anything that cannot be linked is copied
        for ((dir, parts) in plan) for ((doc, raw) in parts)
            if (raw != null && !link(raw, File(dir, doc.name))) File(dir, doc.name).delete()
        val toCopy = plan.flatMap { (dir, parts) ->
            parts.map { it.first to File(dir, it.first.name) }.filter { !it.second.exists() }
        }
        val total = toCopy.sumOf { it.first.size }
        needSpace(stage, total)

        var done = 0L
        for ((doc, dest) in toCopy) {
            if (stop.get()) throw CancelledException()
            copyIn(ctx, doc.uri, dest, stop) { n -> done += n; onProgress(doc.name, pct(done, total)) }
        }
        val map = mutableMapOf<String, List<Uri>>()
        for ((dir, parts) in plan) {
            val first = parts.first { NUMBERED.find(it.first.name)!!.groupValues[2].toInt() == 1 }.first
            map[File(dir, first.name).absolutePath] = parts.map { it.first.uri }
        }
        return map
    }

    /**
     * Make picked files and/or a picked folder available to the engine as real paths.
     * Files readable in place are used as they are; the rest are copied into [stage].
     */
    fun stageSources(
        ctx: Context, files: List<Doc>, tree: Uri?, stage: File, stop: AtomicBoolean,
        onProgress: (String, Int) -> Unit,
    ): List<File> {
        val out = mutableListOf<File>()
        val toCopy = mutableListOf<Pair<Doc, File>>()
        val names = mutableSetOf<String>()
        fun unique(name: String): String {
            val stem = name.substringBeforeLast('.')
            val ext = if ('.' in name) "." + name.substringAfterLast('.') else ""
            var n = name; var i = 2
            while (!names.add(n.lowercase())) n = "$stem (${i++})$ext"
            return n
        }
        for (d in files) {
            val raw = readable(d)
            if (raw != null && names.add(raw.name.lowercase())) out.add(raw)
            else File(stage, unique(d.name)).also { out.add(it); toCopy.add(d to it) }
        }
        if (tree != null) {
            val root = File(stage, unique(treeName(ctx, tree))).also { it.mkdirs(); out.add(it) }
            walk(ctx, tree, Int.MAX_VALUE, { File(root, it).mkdirs() },
                { d -> toCopy.add(d to File(root, if (d.dir.isEmpty()) d.name else d.dir + "/" + d.name)) })
        }
        val total = toCopy.sumOf { it.first.size }
        needSpace(stage, total)
        var done = 0L
        for ((d, dest) in toCopy) {
            if (stop.get()) throw CancelledException()
            dest.parentFile?.mkdirs()
            copyIn(ctx, d.uri, dest, stop) { n -> done += n; onProgress(d.name, pct(done, total)) }
        }
        return out
    }

    private fun link(target: File, at: File): Boolean =
        runCatching { Os.symlink(target.absolutePath, at.absolutePath); at.canRead() }.getOrDefault(false)

    private fun copyIn(ctx: Context, uri: Uri, dest: File, stop: AtomicBoolean, onBytes: (Long) -> Unit) {
        val input = ctx.contentResolver.openInputStream(uri) ?: throw IOException("Cannot read ${dest.name}")
        input.use { i -> dest.outputStream().use { o -> pump(i, o, stop, onBytes) } }
    }

    /* ---------------- saving into a picked folder ---------------- */

    /** Move [src] (a file or a whole folder) into the picked folder [tree]. */
    fun export(ctx: Context, src: File, tree: Uri, stop: AtomicBoolean, onProgress: (String, Int) -> Unit) {
        val total = src.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        var done = 0L
        val root = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        fun put(f: File, parent: Uri) {
            if (stop.get()) throw CancelledException()
            val cr = ctx.contentResolver
            if (f.isDirectory) {
                val dir = childDir(ctx, tree, parent, f.name)
                    ?: DocumentsContract.createDocument(cr, parent, Document.MIME_TYPE_DIR, f.name)
                    ?: throw IOException("Cannot make folder ${f.name}")
                f.listFiles()?.sortedBy { it.name }?.forEach { put(it, dir) }
                f.delete()
            } else {
                val doc = DocumentsContract.createDocument(cr, parent, "application/octet-stream", f.name)
                    ?: throw IOException("Cannot save ${f.name}")
                val o = cr.openOutputStream(doc) ?: throw IOException("Cannot save ${f.name}")
                f.inputStream().use { i -> o.use { pump(i, it, stop) { n -> done += n; onProgress(f.name, pct(done, total)) } } }
                f.delete()
            }
        }
        put(src, root)
    }

    private fun childDir(ctx: Context, tree: Uri, parent: Uri, name: String): Uri? {
        val kids = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getDocumentId(parent))
        return ctx.contentResolver.query(kids, arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME,
            Document.COLUMN_MIME_TYPE), null, null, null)?.use { c ->
            while (c.moveToNext())
                if (c.getString(1) == name && c.getString(2) == Document.MIME_TYPE_DIR)
                    return@use DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(0))
            null
        }
    }

    fun delete(ctx: Context, uri: Uri): Boolean =
        runCatching { DocumentsContract.deleteDocument(ctx.contentResolver, uri) }.getOrDefault(false)

    /* ---------------- helpers ---------------- */

    private fun pct(done: Long, total: Long) = if (total <= 0) 100 else (done * 100 / total).toInt().coerceIn(0, 100)

    private fun pump(i: InputStream, o: OutputStream, stop: AtomicBoolean, onBytes: (Long) -> Unit) {
        val buf = ByteArray(1 shl 20)
        while (true) {
            if (stop.get()) throw CancelledException()
            val n = i.read(buf); if (n < 0) break
            o.write(buf, 0, n); onBytes(n.toLong())
        }
    }

    private fun InputStream.readNBytesCompat(b: ByteArray): Int {
        var got = 0
        while (got < b.size) { val n = read(b, got, b.size - got); if (n < 0) break; got += n }
        return got
    }
}
