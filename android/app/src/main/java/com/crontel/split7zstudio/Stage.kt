package com.crontel.split7zstudio

import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * The parts of an archive, laid out in [folder] so that 7-Zip can open them.
 *
 * 7-Zip needs files with a path, but a picked document has none. A part that this app may read by
 * itself gets a link. For any other part there is an empty file of the right size at first, which
 * takes no space, and its content is copied when it is needed: a few kilobytes to list the files,
 * and later only the bytes that 7-Zip is going to read.
 *
 * Where a part is missing or cut short, the empty file stays empty. 7-Zip can then open the
 * archive all the same: files outside the gap come out whole, files inside it broken.
 */
class Stage(private val a: Archive, private val folder: File, link: (File, File) -> Boolean) : Closeable {
    private class Piece(val file: File, val start: Long, val size: Long, val source: Source?)

    private val pieces = mutableListOf<Piece>()
    private val there = Ranges()
    private val total = a.parts.sumOf { it.size }
    val first: File get() = pieces[0].file

    init {
        wipe(folder)
        if (!folder.mkdirs() && !folder.isDirectory) throw IOException("No folder could be made for the parts")
        var at = 0L
        for (part in a.parts) {
            if (part.there > 0) {
                val file = next()
                val linked = part.source!!.file?.let { link(it, file) && file.length() == part.source.size } == true
                if (linked) there.add(at, at + part.there) else blank(file, part.there)
                pieces += Piece(file, at, part.there, part.source.takeUnless { linked })
            }
            if (part.there < part.size) {
                pieces += Piece(next().also { blank(it, part.size - part.there) }, at + part.there, part.size - part.there, null)
                there.add(at + part.there, at + part.size)      // nothing to copy here
            }
            at += part.size
        }
        if (pieces.isEmpty()) throw Failed("The file is empty")
    }

    private fun next(): File {
        // 7-Zip goes by the ending, and names what is inside of a .gz file or a split film after the file
        val name = a.base.replace('/', '_').takeIf { it.toByteArray().size < 200 && !(a.split && a.kind.isNotEmpty()) } ?: "archive.${a.kind}"
        return File(folder, if (a.split) "%s.%03d".format(java.util.Locale.ROOT, name, pieces.size + 1) else name)
    }

    private fun blank(file: File, size: Long) {
        file.delete()       // whatever a link that did not work left behind
        RandomAccessFile(file, "rw").use { it.setLength(size) }
    }

    /** How many bytes of these places still have to be copied. */
    fun toCopy(spans: List<Span> = listOf(Span(0, total))): Long =
        spans.sumOf { s -> there.gaps(s.start.coerceIn(0, total), s.end.coerceIn(0, total)).sumOf { it.end - it.start } }

    /** Copies these places of the archive, as far as they are not here yet. */
    fun load(spans: List<Span> = listOf(Span(0, total)), stop: () -> Boolean = { false }, onBytes: (String, Long) -> Unit = { _, _ -> }) {
        val needed = toCopy(spans)
        if (needed > freeOn(folder)) throw Failed("Not enough free storage: ${humanSize(needed)} needed, ${humanSize(freeOn(folder))} free")
        val buf = ByteArray(1 shl 18)
        for (span in spans) for (gap in there.gaps(span.start.coerceIn(0, total), span.end.coerceIn(0, total)))
            for (piece in pieces) {
                val source = piece.source ?: continue
                var at = maxOf(gap.start, piece.start)
                val end = minOf(gap.end, piece.start + piece.size)
                if (at >= end) continue
                val input = try { source.open(at - piece.start) } catch (e: Exception) {
                    throw Failed("${source.name} could not be read. Is it still there?")
                }
                input.use { i -> RandomAccessFile(piece.file, "rw").use { o ->
                    o.seek(at - piece.start)
                    while (at < end) {
                        if (stop()) throw Stopped()
                        val n = i.read(buf, 0, minOf(buf.size.toLong(), end - at).toInt())
                        if (n < 0) throw Failed("${source.name} got shorter while it was read")
                        o.write(buf, 0, n)
                        there.add(at, at + n)
                        at += n
                        onBytes(source.name, n.toLong())
                    }
                } }
            }
    }

    /** Copies only what 7-Zip needs to list the files. That is at the start and at the end. */
    fun loadList(stop: () -> Boolean = { false }) {
        when (a.kind) {
            "7z" -> {
                load(listOf(Span(0, 32)), stop)
                val head = ByteBuffer.wrap(read(0, 32)).order(ByteOrder.LITTLE_ENDIAN)
                val list = if (head.limit() < 32) null else Span(32 + head.getLong(12), 32 + head.getLong(12) + head.getLong(20))
                if (list == null || list.start < 32 || list.end <= list.start || list.end > total) return load(stop = stop)
                load(listOf(list), stop)
                // the list itself is packed most of the time: then this only says where it is
                packedList(read(list.start, minOf(list.end - list.start, 1024L).toInt()))?.let { load(listOf(it), stop) }
            }
            "zip" -> {
                val end = maxOf(total - 66_000, 0)
                load(listOf(Span(0, 1024), Span(end, total)), stop)
                val tail = read(end, (total - end).toInt())
                val at = (tail.size - 22 downTo 0).firstOrNull { tail[it] == 0x50.toByte() && tail[it + 1] == 0x4B.toByte() && tail[it + 2] == 5.toByte() && tail[it + 3] == 6.toByte() }
                val size = at?.let { ByteBuffer.wrap(tail, it + 12, 4).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xFFFFFFFF }
                if (size == null || size == 0xFFFFFFFF) return load(stop = stop)
                load(listOf(Span(end + at - size, end + at)), stop)
            }
            else -> load(stop = stop)
        }
    }

    private fun read(from: Long, count: Int): ByteArray {
        val out = ByteArray(count)
        var got = 0
        for (piece in pieces) {
            val at = from + got - piece.start
            if (got == count || at < 0 || at >= piece.size) continue
            RandomAccessFile(piece.file, "r").use { f ->
                f.seek(at)
                val n = minOf(count - got.toLong(), piece.size - at).toInt()
                f.readFully(out, got, n)
                got += n
            }
        }
        return out.copyOf(got)
    }

    override fun close() = wipe(folder)

    companion object {
        /** Where the packed list of files lies, from the first bytes of what leads to it. */
        fun packedList(lead: ByteArray): Span? {
            var i = 0
            fun byte() = lead[i++].toInt() and 0xFF
            fun number(): Long {            // 7z writes small numbers in few bytes
                val first = byte()
                var mask = 0x80
                var value = 0L
                for (n in 0 until 8) {
                    if (first and mask == 0) return value or ((first and (mask - 1)).toLong() shl (8 * n))
                    value = value or (byte().toLong() shl (8 * n))
                    mask = mask shr 1
                }
                return value
            }
            return try {
                if (byte() != 0x17 || byte() != 0x06) return null
                val at = 32 + number()
                val count = number()
                if (count !in 1..32 || byte() != 0x09) return null
                Span(at, at + (1..count).sumOf { number() })
            } catch (_: IndexOutOfBoundsException) { null }
        }
    }
}

/** Which bytes are there already. */
class Ranges {
    private val have = java.util.TreeMap<Long, Long>()      // start -> end

    fun add(start: Long, end: Long) {
        if (start >= end) return
        var (from, to) = start to end
        while (true) {      // join it with the ones it touches
            val near = have.floorEntry(to) ?: break
            if (near.value < from) break
            from = minOf(from, near.key)
            to = maxOf(to, near.value)
            have.remove(near.key)
        }
        have[from] = to
    }

    fun gaps(start: Long, end: Long): List<Span> {
        val found = mutableListOf<Span>()
        var at = maxOf(start, have.floorEntry(start)?.value ?: start)
        while (at < end) {
            val next = have.higherEntry(at)
            if (next == null || next.key >= end) { found += Span(at, end); break }
            if (next.key > at) found += Span(at, next.key)
            at = next.value
        }
        return found
    }
}

/** Is this a link, not the thing itself? */
fun isLink(file: File): Boolean {
    val seen = File(file.absoluteFile.parentFile?.canonicalFile ?: return false, file.name)
    return seen.canonicalFile != seen.absoluteFile
}

/** Deletes a file or a folder with everything in it. A link is deleted, not what it leads to. */
fun wipe(file: File) {
    if (file.isDirectory && !isLink(file)) file.listFiles()?.forEach(::wipe)
    file.delete()
}
