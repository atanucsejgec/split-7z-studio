package com.crontel.split7zstudio

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.Locale
import java.util.zip.CRC32

/*
 * Which files belong to which archive, and what is missing, cut short or damaged.
 * Nothing in this file needs Android, so the tests run it on any computer.
 */

/** A file that can be read from any place in it: one on the disk, or a document that was picked. */
interface Source {
    val name: String
    val size: Long
    /** When it was last changed, in milliseconds. 0 = not known. */
    val modified: Long get() = 0
    /** Its path, if this app may read it there by itself. */
    val file: File? get() = null
    /** Its content, from byte [at] on. */
    fun open(at: Long = 0): InputStream
    fun delete(): Boolean
}

class FileSource(override val file: File) : Source {
    override val name: String get() = file.name
    override val size: Long get() = file.length()
    override val modified: Long get() = file.lastModified()
    override fun open(at: Long): InputStream = FileInputStream(file).apply { channel.position(at) }
    override fun delete() = file.delete()
}

/** [count] bytes from byte [at] on, or fewer where the file ends. */
fun Source.bytes(at: Long, count: Int): ByteArray = open(at).use { input ->
    val out = ByteArrayOutputStream(count)
    val buf = ByteArray(minOf(count, 1 shl 16))
    while (out.size() < count) {
        val n = input.read(buf, 0, minOf(buf.size, count - out.size()))
        if (n < 0) break
        out.write(buf, 0, n)
    }
    out.toByteArray()
}

/** One file or folder inside an archive. */
class Entry(
    val path: String,
    val size: Long = 0,
    val folder: Boolean = false,
    val locked: Boolean = false,
    val block: String = "",         // files packed together share a block ...
    val packed: Long = 0,           // ... whose size in the archive is given with its first file
    val stored: Boolean = false,    // packed without compression
    val changed: String = "",       // when the file was last changed, as 7-Zip writes it
    val link: Boolean = false,      // only a link to another file
    val telling: Boolean = false,   // packed in a way that can't be unpacked with a wrong password
)

/** A part as the archive needs it: its name, its right size, and the file that is there for it. */
class Part(val name: String, val size: Long, val source: Source?) {
    val there = minOf(source?.size ?: 0, size)
    val missing = source == null
    val short = source != null && there < size
    /** The number it carries: ".003" */
    val number = "." + name.substringAfterLast('.')
}

/** An archive that was found, and what is known about it. */
data class Archive(
    val base: String,                           // "data.7z"
    val parts: List<Part>,                      // all the parts it should have, in order
    val kind: String = "",                      // "7z", "zip" or "" (something else)
    val dir: String = "",                       // the folder it is in, seen from the picked one
    val notes: List<Source> = emptyList(),      // the checksum files next to it
    val problem: String = "",                   // why nothing can be extracted
    val entries: List<Entry> = emptyList(),
    val locked: Boolean = false,                // it needs a password ...
    val hidden: Boolean = false,                // ... already to see which files are inside
) {
    val name = outputName(base).trim().trimEnd('.').ifEmpty { "Archive" }
    val split = parts.size > 1
    val size = parts.sumOf { it.there }
    val gaps = parts.filter { it.missing || it.short }
    val files = entries.count { !it.folder }
    val unpacked = entries.sumOf { if (it.folder) 0 else it.size }
    /** Most archives hold one folder with their own name. Then it is this one, and it needs no other one around it. */
    val top: String? by lazy {
        entries.firstOrNull()?.path?.substringBefore('/')?.takeIf { top ->
            top.equals(name, ignoreCase = true) && entries.all { it.path.startsWith("$top/") || it.path == top && it.folder }
        }
    }
    /** The name of the folder for its files. */
    val folder get() = top ?: name

    // two archives are never "the same", and comparing thousands of entries would take long
    override fun equals(other: Any?) = this === other
    override fun hashCode() = System.identityHashCode(this)
}

private val SEVEN_Z = byteArrayOf(0x37, 0x7A, 0xBC.toByte(), 0xAF.toByte(), 0x27, 0x1C)
private val ZIP = listOf(byteArrayOf(0x50, 0x4B, 3, 4), byteArrayOf(0x50, 0x4B, 5, 6), byteArrayOf(0x50, 0x4B, 7, 8))
private val NUMBERED = Regex("^(.+)\\.([0-9]+)$")
private val ARCHIVE_NAME = Regex("[._](7z|zip)$", RegexOption.IGNORE_CASE)
private const val MAX_GAP = 1000        // a bigger jump in the numbers is another file (data.7z.20241208)
private const val MAX_HEADER = 16L shl 20       // more is not read just to compare its checksum

/** Is it an archive, judged by its name? macOS leaves files like ._data.7z on USB sticks. */
private fun calledArchive(name: String) = ARCHIVE_NAME.containsMatchIn(name) && !name.startsWith("._")

fun outputName(base: String) = base.replace(ARCHIVE_NAME, "")

fun partName(base: String, width: Int, number: Int) = "$base.${number.toString().padStart(width, '0')}"

/** "7z", "zip" or "", judged by the first bytes of a file, not by its name. */
fun kindOf(file: Source): String {
    val head = runCatching { file.bytes(0, 6) }.getOrDefault(ByteArray(0))
    return when {
        head.contentEquals(SEVEN_Z) -> "7z"
        head.size >= 4 && ZIP.any { it.contentEquals(head.copyOf(4)) } -> "zip"
        else -> ""
    }
}

/** Where the header at the very end of a 7z archive begins, its size and its checksum. */
private class Signpost(val at: Long, val size: Long, val check: Int)

/** The first 32 bytes of a 7z archive say it. null: they are damaged, or it is no 7z archive. */
private fun signpost(first: Source): Signpost? {
    val head = runCatching { first.bytes(0, 32) }.getOrDefault(ByteArray(0))
    if (head.size < 32 || !head.copyOf(6).contentEquals(SEVEN_Z)) return null
    val numbers = ByteBuffer.wrap(head).order(ByteOrder.LITTLE_ENDIAN)
    val offset = numbers.getLong(12)
    val size = numbers.getLong(20)
    if (crc(head.copyOfRange(12, 32)) != numbers.getInt(8) || size <= 0 || offset < 0) return null
    return Signpost(32 + offset, size, numbers.getInt(28))
}

private fun crc(bytes: ByteArray) = CRC32().apply { update(bytes) }.value.toInt()

/** How big the complete 7z archive is. 0 = not known. */
fun wholeSize(first: Source): Long = signpost(first)?.run { at + size } ?: 0

/** Does the 7z archive end with this part? The checksum of its last bytes proves it. */
private fun isEnd(post: Signpost, part: Source): Boolean = post.size <= minOf(part.size, MAX_HEADER) &&
    runCatching { crc(part.bytes(part.size - post.size, post.size.toInt())) == post.check }.getOrDefault(false)

/** Bytes of an archive, from all the parts they lie in. Fewer if some of them are not there. */
private fun bytes(parts: List<Part>, from: Long, count: Int): ByteArray {
    val out = ByteArrayOutputStream(count)
    var at = 0L
    for (p in parts) {
        val skip = from + out.size() - at
        if (out.size() < count && skip in 0 until p.there)
            out.write(runCatching { p.source!!.bytes(skip, minOf(count - out.size().toLong(), p.there - skip).toInt()) }.getOrDefault(ByteArray(0)))
        at += p.size
    }
    return out.toByteArray()
}

/**
 * Where the list of files begins in a 7z archive, and where the damage ends if it can't be read.
 * Usually the list is packed, and the header after it only leads to it.
 */
private fun listPlace(post: Signpost, parts: List<Part>): Span {
    val lead = if (post.size > MAX_HEADER) ByteArray(0) else bytes(parts, post.at, post.size.toInt())
    val packed = if (crc(lead) == post.check) Stage.packedList(lead) else null
    return if (packed != null) Span(packed.start, post.at) else Span(post.at, post.at + post.size)
}

/** Which part keeps 7-Zip from reading the list of files? null for other kinds of archives. */
fun damagedList(a: Archive): String? {
    if (a.kind != "7z" && (a.kind.isNotEmpty() || !calledArchive(a.base))) return null
    val post = a.parts[0].source?.let(::signpost) ?: return if (!a.split) "This archive is damaged. Download it again" else
        "The first part (${a.parts[0].name}) is damaged. Nothing can be extracted until you download it again"
    if (!a.split) return "The list of files in this archive is damaged. Download it again"
    val parts = partsAt(a.parts, listPlace(post, a.parts))
    val what = if (parts == listOf(a.parts.last())) "the last part (${parts[0].name})" else parts.joinToString(" and ") { it.name }
    return "The list of files is damaged. It is in $what: download ${if (parts.size == 1) "that one" else "them"} again"
}

/**
 * The split archives among file names: (base, digits) and the numbers of the parts. All parts
 * are written like the first one: next to data.7z.001, data.7z.5 is not a part.
 */
fun numberedSets(names: Collection<String>): Map<Pair<String, Int>, List<Int>> {
    val numbers = linkedMapOf<String, MutableList<String>>()
    for (name in names) {
        val (base, digits) = NUMBERED.matchEntire(name)?.destructured ?: continue
        if (digits.trimStart('0').length in 1..9) numbers.getOrPut(base) { mutableListOf() } += digits
    }
    val sets = linkedMapOf<Pair<String, Int>, List<Int>>()
    for ((base, texts) in numbers) {
        val widths = texts.filter { it.toInt() == 1 }.map { it.length }.toSet()
        for (width in widths.ifEmpty { setOf(texts.minOf { it.length }) }) {
            val parts = mutableListOf<Int>()
            for (n in texts.filter { it == it.toInt().toString().padStart(width, '0') }.map { it.toInt() }.sorted()) {
                if (n - (parts.lastOrNull() ?: 0) > MAX_GAP) break
                parts += n
            }
            if (parts.isNotEmpty()) sets[base to width] = parts
        }
    }
    return sets
}

/** A split archive from the parts that are there: which ones are missing or cut short? */
private fun splitArchive(base: String, width: Int, found: Map<Int, Source>): Archive {
    var have = found
    val post = have[1]?.let(::signpost)
    val total = post?.run { at + size } ?: 0
    var run = 0L
    for (n in 1..have.size) {               // parts that go on after the end of the archive are
        run += have[n]?.size ?: 0           // left over from an older one
        if (total > 0 && n in have && run == total) {
            have = have.filterKeys { it <= n }
            break
        }
    }
    val got = have.values.sumOf { it.size }
    val sizes: List<Long>
    if (got == total) sizes = (1..have.size).map { have.getValue(it).size }     // complete, whatever the sizes
    else {                                  // every part is as big as the biggest, but the last
        var count = have.keys.max()
        var full = have.values.maxOf { it.size }
        if (total > got && have.size > 1) {
            val last = have.getValue(count)
            if (isEnd(post!!, last)) full = maxOf(full, (total - last.size + count - 2) / (count - 1))      // none is missing after it
            else count = maxOf(count.toLong(), (total + full - 1) / full).toInt()
        }
        val last = total - full * (count - 1)
        sizes = List(count) { if (it < count - 1) full else if (last in 1..full) last else have[count]?.size ?: full }
    }
    val parts = sizes.mapIndexed { i, size -> Part(partName(base, width, i + 1), size, have[i + 1]) }
    val lost = post?.let { partsAt(parts, Span(listPlace(it, parts).start, total)).lastOrNull { p -> p.missing || p.short } }
    val problem = when {
        1 !in have -> "The first part (${parts[0].name}) is missing. Nothing can be extracted without it"
        total > got && have.size == 1 -> "Only this one part is here (${humanSize(got)} of ${humanSize(total)}). " +
            "Pick all the parts together, or the folder they are in"
        lost != null -> (if (lost == parts.last()) "The last part (${lost.name})" else "Part ${lost.name}") +
            " is ${if (lost.missing) "missing" else "cut short"}. It holds the list of files, so nothing can be extracted without it"
        else -> ""
    }
    return Archive(base, parts, problem = problem)
}

private fun singleArchive(file: Source): Archive {
    val total = wholeSize(file)
    return Archive(file.name, listOf(Part(file.name, file.size, file)), problem = when {
        total > file.size -> "Not fully downloaded: only ${humanSize(file.size)} of ${humanSize(total)}. Download it again"
        file.size == 0L && calledArchive(file.name) -> "This archive is damaged. Download it again"
        else -> ""
    })
}

/**
 * The archives among the files of one folder. [picked]: these files were picked one by one, so
 * every one of them counts, whatever its name is.
 */
fun archivesIn(files: List<Source>, dir: String = "", picked: Boolean = false): List<Archive> {
    val byName = files.reversed().associateBy { it.name }
    val notes = files.filter { checksumKind(it.name) != null }
    val sets = numberedSets(byName.keys)
    val found = sets.mapNotNull { (key, numbers) ->
        val (base, width) = key
        val first = byName[partName(base, width, 1)]
        val wanted = picked || calledArchive(base) || first != null && kindOf(first).isNotEmpty()
        if (wanted) splitArchive(base, width, numbers.associateWith { byName.getValue(partName(base, width, it)) }) else null
    }.toMutableList()
    val bases = sets.keys.map { it.first }.toSet()
    for (file in byName.values) {
        if (NUMBERED.matchEntire(file.name)?.groupValues?.get(1) in bases || file in notes) continue
        if (picked || file.name.endsWith(".7z", ignoreCase = true) && (calledArchive(file.name) || kindOf(file) == "7z")) found += singleArchive(file)
    }
    return found.sortedBy { it.base.lowercase() }
        .map { a -> a.copy(dir = dir, notes = notes, kind = a.parts[0].source?.let(::kindOf).orEmpty()) }
}

/* ---------------- which part is damaged? ---------------- */

/** Bytes from [start] until [end] of an archive. */
data class Span(val start: Long, val end: Long)

/** Where the files that were packed together lie in a 7z archive. */
fun blocks(a: Archive): Map<String, Span> {
    val found = linkedMapOf<String, Span>()
    var at = 32L
    for (e in a.entries) if (e.block.isNotEmpty() && e.size > 0 && e.block !in found) {
        found[e.block] = Span(at, at + e.packed)
        at += e.packed
    }
    return found
}

/** Where each file lies in a 7z archive. */
fun places(a: Archive): Map<String, Span> {
    val blocks = blocks(a)
    val before = hashMapOf<String, Long>()
    val found = hashMapOf<String, Span>()
    for (e in a.entries) {
        if (e.folder || e.size == 0L) continue
        val block = blocks[e.block] ?: continue
        val start = before[e.block] ?: 0
        val end = start + e.size
        found[e.path] = when {
            !e.stored -> block
            // encrypted in steps of 16 bytes, which also need the step before
            e.locked -> Span(block.start + maxOf(start / 16 * 16 - 16, 0), block.start + (end + 15) / 16 * 16)
            else -> Span(block.start + start, block.start + end)
        }
        before[e.block] = end
    }
    return found
}

/** The parts that these bytes of the archive lie in. */
private fun partsAt(parts: List<Part>, span: Span?): List<Part> {
    var at = 0L
    return parts.filter { p -> (span != null && at < span.end && span.start < at + p.size).also { at += p.size } }
}

private fun partsWith(a: Archive, span: Span?): Set<String> = partsAt(a.parts, span).map { it.name }.toSet()

/**
 * The files that lie in a missing or cut-short part, and whether that is certain. In a compressed
 * archive it is an upper limit: some of them may still come out whole.
 */
fun atRisk(a: Archive): Pair<Set<String>, Boolean> {
    val gaps = mutableListOf<Span>()
    var at = 0L
    for (p in a.parts) {
        if (p.there < p.size) gaps += Span(at + p.there, at + p.size)
        at += p.size
    }
    if (gaps.isEmpty()) return emptySet<String>() to true
    val lost = places(a).filterValues { f -> gaps.any { f.start < it.end && it.start < f.end } }.keys
    return lost to a.entries.all { it.stored || it.path !in lost }
}

/**
 * The parts that most likely hold the damage: the fewest that explain every [broken] file. Files
 * in a part that is missing or cut short are explained already.
 */
fun suspects(a: Archive, broken: Collection<String>): List<String> {
    var left = possible(a, broken)
    val found = mutableSetOf<String>()
    while (left.isNotEmpty()) {
        val score = left.flatten().groupingBy { it }.eachCount()
        val top = score.filterValues { it == score.values.max() }.keys
        found += top
        left = left.filter { parts -> parts.none { it in top } }
    }
    return a.parts.map { it.name }.filter { it in found }
}

/** Could it be another part than one of the [suspects], or not all of them? */
fun unsure(a: Archive, broken: Collection<String>): Boolean = possible(a, broken).any { it.size > 1 }

/** For each broken file that no gap explains: the parts that can be to blame. */
private fun possible(a: Archive, broken: Collection<String>): List<Set<String>> {
    val where = places(a)
    val gaps = a.gaps.map { it.name }.toSet()
    return broken.map { partsWith(a, where[it]) }.filter { parts -> parts.isNotEmpty() && parts.none { it in gaps } }
}

/** The parts that any of these files lies in. */
fun partsOf(a: Archive, files: Collection<String>): Set<String> {
    val where = places(a)
    return files.flatMap { partsWith(a, where[it]) }.toSet()
}

/* ---------------- checksum files ---------------- */

/** A checksum that a file says a part should have. */
class Sum(val method: String, val value: String)

private class SumKind(val method: String, line: String, val name: Int, val value: Int) {
    val line = Regex(line, RegexOption.MULTILINE)
}

private val SUM_KINDS = mapOf(
    "sfv" to SumKind("CRC32", "^([^;\\n].*?)[ \\t]+([0-9a-fA-F]{8})[ \\t]*$", 1, 2),
    "md5" to SumKind("MD5", "^([0-9a-fA-F]{32}) [ *]?(.+)$", 2, 1),
    "sha1" to SumKind("SHA-1", "^([0-9a-fA-F]{40}) [ *]?(.+)$", 2, 1),
    "sha256" to SumKind("SHA-256", "^([0-9a-fA-F]{64}) [ *]?(.+)$", 2, 1),
)

private fun checksumKind(name: String) = SUM_KINDS[name.substringAfterLast('.', "").lowercase()]

/** What the checksum files next to an archive say about its parts. */
fun checksums(a: Archive): Map<String, Sum> {
    val names = a.parts.map { it.name }.toSet()
    val sums = hashMapOf<String, Sum>()
    for (note in a.notes) {
        val kind = checksumKind(note.name) ?: continue
        if (note.size > 1 shl 20) continue
        val text = runCatching { note.bytes(0, note.size.toInt()).toString(Charsets.UTF_8) }.getOrNull() ?: continue
        for (m in kind.line.findAll(text)) {
            val name = m.groupValues[kind.name].trim().split('/', '\\').last()
            if (name in names) sums[name] = Sum(kind.method, m.groupValues[kind.value].lowercase())
        }
    }
    return sums
}

fun checksum(file: Source, method: String, stop: () -> Boolean = { false }, onBytes: (Long) -> Unit = {}): String {
    val crc = CRC32()
    val digest = if (method == "CRC32") null else MessageDigest.getInstance(method)
    val buf = ByteArray(1 shl 18)
    file.open().use { input ->
        while (!stop()) {
            val n = input.read(buf)
            if (n < 0) break
            digest?.update(buf, 0, n) ?: crc.update(buf, 0, n)
            onBytes(n.toLong())
        }
    }
    return digest?.digest()?.joinToString("") { "%02x".format(Locale.ROOT, it) } ?: "%08x".format(Locale.ROOT, crc.value)
}

/* ---------------- words ---------------- */

fun humanSize(bytes: Long): String {
    if (bytes < 1024) return "$bytes B"
    var size = bytes / 1024.0
    var unit = 0
    while (size >= 1024 && unit < 3) { size /= 1024; unit++ }
    return "%.1f %s".format(Locale.ROOT, size, listOf("KB", "MB", "GB", "TB")[unit])
}

fun timeLeft(seconds: Double): String {
    val minutes = Math.round(seconds / 60)
    return when {
        seconds < 60 -> "less than a minute left"
        minutes < 60 -> "about $minutes min left"
        minutes % 60 == 0L -> "about ${minutes / 60} h left"
        else -> "about ${minutes / 60} h ${minutes % 60} min left"
    }
}

/** Speed and time left, judged by the last 20 seconds. [total]: how many bytes the job has, 0 = not said. */
class Pace(private val total: Long = 0) {
    private val seen = ArrayDeque<Pair<Long, Float>>()

    fun at(share: Float, now: Long): String {
        seen += now to share
        while (seen.size > 4 && now - seen[1].first > 20_000) seen.removeFirst()
        val (then, before) = seen.first()
        if (now - then < 3000 || share <= before) return ""
        val speed = (share - before) / ((now - then) / 1000.0)
        val left = timeLeft((1 - share) / speed)
        return if (total > 0) "${humanSize((total * speed).toLong())}/s, $left" else left
    }
}

/** The files of an archive as a list of folders. [files]: what lies in each folder, [within]: also what lies in its folders. */
class Folders(entries: List<Entry>) {
    // "/" comes before everything else: the folders in a folder follow it
    val files: Map<String, List<Entry>> = entries.sortedBy { it.path.lowercase() }.groupBy { it.path.substringBeforeLast('/', "") }
        .toSortedMap(compareBy({ it.lowercase().replace('/', '\u0001') }, { it }))
    val within: Map<String, List<String>> = hashMapOf<String, MutableList<String>>().also {
        for (e in entries) {
            var end = e.path.lastIndexOf('/')
            while (end > 0) { it.getOrPut(e.path.substring(0, end)) { mutableListOf() } += e.path; end = e.path.lastIndexOf('/', end - 1) }
        }
    }
}
