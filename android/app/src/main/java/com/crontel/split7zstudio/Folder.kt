package com.crontel.split7zstudio

import java.io.File
import java.io.IOException
import java.io.OutputStream

/** A folder that finished files go to. */
interface Folder {
    val label: String
    /** Tells it apart from every other folder. */
    val id: String
    /** Its path, if 7-Zip may write there by itself. Otherwise files are handed over one by one. */
    val path: File?
    /** Does it refuse links and some characters in names? */
    val shared: Boolean get() = false
    /** Free space in bytes, null = not known. */
    fun free(): Long?
    /** The size of the disk it is on, 0 = not known. */
    val disk: Long
    fun names(): Set<String>
    /** Is there something at this name that files could end up on top of? */
    fun inUse(name: String): Boolean
    fun isFolder(name: String): Boolean
    /** A folder in it, made if it is not there yet. */
    fun open(name: String): Folder
    /** A new file in it. */
    fun create(name: String): OutputStream
    fun delete(name: String)
}

/** A folder with a path. */
class PathFolder(private val at: File, override val label: String = at.name, override val shared: Boolean = false) : Folder {
    override val id: String get() = at.path
    override val path: File? get() = at
    override val disk: Long get() = diskOf(at)
    override fun free() = freeOn(at)
    override fun names() = at.list()?.toSet().orEmpty()
    override fun inUse(name: String): Boolean {
        val it = File(at, name)
        // a list shows no files of other apps, but only a folder that is really empty can be deleted
        return it.exists() && !(it.isDirectory && !isLink(it) && it.delete() && it.mkdir())
    }
    override fun isFolder(name: String) = File(at, name).isDirectory
    override fun open(name: String) = PathFolder(File(at, name).also {
        if (!it.mkdirs() && !it.isDirectory) throw Failed("The folder $name could not be made")
    }, shared = shared)
    override fun create(name: String): OutputStream = File(at, name).outputStream()
    override fun delete(name: String) = wipe(File(at, name))
}

/** A name as the folder can hold it. The storage that all apps share takes none of these characters. */
fun Folder.allowed(name: String) = if (!shared) name else name.map { if (it in "\"*:<>?\\|" || it < ' ' || it == '\u007F') '_' else it }.joinToString("")

/** "photo.jpg" -> "photo (2).jpg" */
fun numbered(name: String, n: Int, folder: Boolean = false): String {
    val end = if (folder) name.length else name.lastIndexOf('.').takeIf { it > 0 } ?: name.length
    return name.take(end) + " ($n)" + name.drop(end)
}

private const val SPARE = 64L shl 20        // a phone without any space left stops working well

/** A folder that is not there yet says that its disk has 0 bytes. So the nearest one above it that is there is asked. */
private fun there(file: File): File = generateSequence(file.absoluteFile) { it.parentFile }.firstOrNull { it.exists() } ?: file

/** The space that can be used on the disk of this file. */
fun freeOn(file: File): Long = maxOf(there(file).usableSpace - SPARE, 0)

/** The size of its disk. Two folders with the same one are on the same disk. */
fun diskOf(file: File): Long = there(file).totalSpace

/** What to do when the folder for the files is there already. */
enum class Existing { NEW, REPLACE, SKIP }

/** Puts a copy of the file behind it in the place of a link. False: there is none in [root], and the link is gone. */
fun settle(link: File, target: File, root: File): Boolean {
    val file = target.canonicalFile
    val copy = if (!file.isFile || !file.path.startsWith(root.canonicalPath + File.separator)) null
        else File(root.absoluteFile.parentFile, "$UNFINISHED${link.name}").also { file.copyTo(it, overwrite = true) }
    link.delete()
    return copy?.renameTo(link) == true
}

/** The links in a folder. One that leads nowhere is in the list of files, but does not exist. */
private fun links(dir: File): List<File> =
    dir.listFiles().orEmpty().flatMap { if (isLink(it) || !it.exists()) listOf(it) else if (it.isDirectory) links(it) else emptyList() }


/**
 * Moves what is in [from] to [to], file by file: the space is needed only once. Returns how many
 * links were left out, because there is no file in [from] behind them.
 */
fun moveInto(from: File, to: Folder, existing: Existing, stop: () -> Boolean, onBytes: (String, Long) -> Unit): Int {
    val lost = links(from).count { !settle(it, it, from) }     // the storage of a phone holds no links
    fun move(dir: File, into: Folder) {
        val there = into.names().associateBy { it.lowercase() }
        val taken = hashMapOf<String, Boolean>()        // the names this archive has used, true = by a folder
        /** The name to save it as. Two files never share one, and neither do a file and a folder. */
        fun name(want: String, folder: Boolean): String {
            var name = want
            var n = 2
            while (name.lowercase().let { key -> taken[key]?.let { !(it && folder) } ?: there[key]?.let { into.isFolder(it) != folder } ?: false })
                name = numbered(want, n++, folder)
            taken[name.lowercase()] = folder
            return name
        }
        for (f in dir.listFiles().orEmpty().sortedBy { it.name }) {
            if (stop()) throw Stopped()
            val folder = f.isDirectory
            val name = name(into.allowed(f.name), folder)
            val old = there[name.lowercase()]
            when {
                folder -> move(f, into.open(old ?: name))
                existing == Existing.SKIP && old != null -> onBytes(f.name, f.length())
                else -> {
                    if (old != null) into.delete(old)
                    hand(f, into, name, stop) { onBytes(f.name, it) }
                }
            }
        }
        dir.listFiles()?.forEach(::wipe)
    }
    move(from, to)
    return lost
}

/** Moves a file into a folder. If that does not work, no half file is left there. */
fun hand(file: File, to: Folder, name: String, stop: () -> Boolean, onBytes: (Long) -> Unit) {
    val size = file.length()
    if (to.path?.let { file.renameTo(File(it, name)) } == true) return onBytes(size)       // on the same disk that is all
    val buf = ByteArray(1 shl 18)
    try {
        file.inputStream().use { input -> to.create(name).use { out ->
            while (true) {
                if (stop()) throw Stopped()
                val n = input.read(buf)
                if (n < 0) break
                out.write(buf, 0, n)
                onBytes(n.toLong())
            }
        } }
    } catch (e: IOException) {
        runCatching { to.delete(name) }
        throw e
    }
    file.delete()       // it makes room for the next one
}
