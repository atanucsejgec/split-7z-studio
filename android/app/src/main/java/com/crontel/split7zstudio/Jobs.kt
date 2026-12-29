package com.crontel.split7zstudio

import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Locale

/*
 * The two jobs of the app: extracting (or only testing) archives, and making one. They need
 * nothing from Android, so the tests run them on any computer.
 */

/** A job was stopped by the user. */
class Stopped : IOException("Stopped")

/** Something went wrong, and the message says it in plain words. */
class Failed(message: String) : IOException(message)

/** How far a job is. */
class Step(
    val share: Float,               // 0 to 1, of the whole job
    val index: Int, val count: Int, // which archive, and out of how many
    val name: String,               // the name of that archive
    val doing: String,              // the file, or what is done to the archive
    val saving: Boolean,            // is it handing over finished files?
)

/** One bar for all the steps of a job. It never goes back. */
private class Bar(private val total: Long, private val count: Int, private val tell: (Step) -> Unit) {
    private var index = 1
    private var name = ""
    private var doing = ""
    private var before = 0L         // what earlier steps count
    private var length = 0L         // what this one counts
    private var share = 0f
    private var saving = false

    fun archive(index: Int, name: String) { this.index = index; this.name = name; doing = ""; saving = false; show(0f) }

    fun step(length: Long, doing: String = this.doing, saving: Boolean = false) {
        before += this.length
        this.length = length; this.doing = doing; this.saving = saving
        show(0f)
    }

    fun say(text: String) { doing = text; show(0f) }

    /** [part]: how much of this step is done, 0 to 1. */
    fun show(part: Float, doing: String = this.doing) {
        this.doing = doing
        share = maxOf(share, ((before + length * part.coerceIn(0f, 1f).toDouble()) / total).toFloat().coerceAtMost(1f))
        tell(Step(share, index, count, name, doing, saving))
    }

    fun seven(percent: Int, file: String) = show(percent / 100f, file.ifEmpty { doing })

    fun bytes(): (String, Long) -> Unit {
        var done = 0L
        return { file, n -> done += n; show(if (length == 0L) 1f else done.toFloat() / length, file) }
    }

    /** Whatever was planned for this archive counts as done now. */
    fun finish(upTo: Long) { before = upTo; length = 0; show(0f, "") }
}

/** An exception in words a user can act on. */
fun plain(e: Throwable): String = when (e) {
    is Failed, is Stopped -> e.message.orEmpty()
    else -> reason("ERROR: ${e.message ?: e.javaClass.simpleName}")
}

/** Stops with a clear message, before anything is copied, if the space does not reach. */
private fun checkSpace(work: File, copy: Long, to: Folder?, result: Long) {
    val same = to != null && to.disk == diskOf(work)
    val here = copy + if (same) result else 0
    fun check(needed: Long, free: Long) {
        if (needed > free) throw Failed("Not enough free storage: ${humanSize(needed)} needed, ${humanSize(free)} free")
    }
    check(here, freeOn(work))
    if (!same) to?.free()?.let { check(result, it) }
}

/* ---------------- extracting ---------------- */

enum class Result { OK, PARTIAL, FAIL, SKIP, STOPPED }

/** An archive to extract. [chosen]: only these files, null = all of them. */
class Order(val archive: Archive, val chosen: Set<String>? = null)

/** What came of it. */
class Outcome(
    val result: Result,
    val message: String = "",
    val folder: String? = null,                 // the name of the folder with the files
    val wanted: Int = 0,
    val damaged: List<String> = emptyList(),    // files that came out broken
    val suspects: List<String> = emptyList(),   // parts that should be downloaded again ...
    val unsure: Boolean = false,                // ... but it need not be one of them, or not all of them
    val deleted: Boolean = false,               // the parts were deleted afterwards
    val lost: Int = 0,                          // links with no file behind them, which were left out
) {
    val saved = maxOf(wanted - damaged.size, 0)
}

const val REPORT = "DAMAGED FILES.txt"
const val WRONG_PASSWORD = "Wrong password, or the archive is damaged"
private val BLOCK = Regex("#[0-9]+")

/** Reads what is inside an archive. A new one comes back that knows it, or says why not. */
fun lookInside(seven: SevenZip, a: Archive, stage: Stage, password: String = ""): Archive {
    stage.loadList { seven.stopped }
    val r = seven.run(listOf("l", "-slt", stage.first.path), password)
    return when {
        r.fine -> a.copy(entries = r.entries, locked = a.hidden || r.entries.any { it.locked })
        NEEDS_PASSWORD.containsMatchIn(r.text) -> a.copy(locked = true, hidden = true)
        else -> a.copy(problem = reason(r.text).let { if (it in DAMAGE) damagedList(a) ?: it else it })
    }
}

/** What [Extraction] knows a folder by. */
fun keyOf(parent: Folder, name: String) = "${parent.id}/$name".lowercase()

/** An encrypted file that shows whether a password is right. [cost]: how much must be read for it. */
class Trial(val entry: Entry, val cost: Long)

/**
 * Up to three small encrypted files that show quickly whether a password is right. They lie in
 * different places, because one of them may be in a damaged part.
 */
fun trials(a: Archive): List<Trial> {
    val lost = atRisk(a).first
    val cost = hashMapOf<String, Long>()
    val best = linkedMapOf<String, Trial>()
    a.entries.forEachIndexed { i, e ->
        if (e.folder || e.size == 0L) return@forEachIndexed
        val block = e.block.ifEmpty { "file $i" }
        cost[block] = (cost[block] ?: 0) + e.size       // what lies before it must be read too
        if (e.locked && block !in best && e.path !in lost) best[block] = Trial(e, cost.getValue(block))
    }
    return best.values.sortedBy { it.cost }.take(3)
}

/**
 * Extracts archives one after the other, or only tests them.
 * [known]: passwords that were right before, for the next archive. They are never saved.
 * [unfinished]: folders of extractions that did not end well, which may be used again.
 */
class Extraction(
    private val seven: SevenZip,
    private val work: File,
    private val known: MutableList<String>,
    private val unfinished: MutableSet<String>,
    private val link: (File, File) -> Boolean,
    private val quick: Long = 64L shl 20,       // a password check may read this much
    private val tell: (Step) -> Unit,
) {
    private lateinit var bar: Bar
    private val used = mutableSetOf<String>()       // folders that this job has filled
    private val stop = { seven.stopped }

    /** [to]: null = only test. [done] hears about every archive as soon as it is finished. */
    fun run(orders: List<Order>, password: String, to: Folder?, existing: Existing = Existing.NEW,
            delete: Boolean = false, done: (Int, Outcome) -> Unit = { _, _ -> }): List<Outcome> {
        val weights = orders.map { if (it.archive.problem.isEmpty()) weight(it, to) else 0 }
        bar = Bar(maxOf(weights.sum(), 1), orders.size, tell)
        var before = 0L
        return orders.mapIndexed { i, order ->
            bar.archive(i + 1, order.archive.name)
            val outcome = when {
                order.archive.problem.isNotEmpty() -> Outcome(Result.SKIP, order.archive.problem)
                else -> try { if (stop()) throw Stopped(); one(order, password, to, existing, delete) } catch (e: Exception) {
                    // one bad archive must not stop the others
                    if (stop()) Outcome(Result.STOPPED, "Stopped") else Outcome(Result.FAIL, plain(e))
                }
            }
            before += weights[i]
            if (!stop()) bar.finish(before)
            outcome.also { done(i, it) }
        }.also { for (name in listOf(PARTS, FILES, NAMES)) wipe(File(work, name)) }
    }

    /** About how many bytes have to be moved for this archive: copied, unpacked and handed over. */
    private fun weight(order: Order, to: Folder?): Long {
        val copy = order.archive.parts.sumOf { if (it.source?.file == null) it.there else 0 }
        val unpack = wanted(order.archive, order.chosen).sumOf { it.size }.takeIf { it > 0 } ?: order.archive.size
        return copy + unpack * if (to != null && !direct(to, order.archive, order.chosen)) 2 else 1
    }

    /** Can 7-Zip write these files to the folder by itself? Otherwise they are unpacked in [work] first. */
    private fun direct(to: Folder, a: Archive, chosen: Set<String>?): Boolean {
        if (to.path == null || !to.shared) return to.path != null
        val seen = hashSetOf<String>()      // that storage does not tell "a" from "A" either
        return a.entries.all { e -> chosen != null && e.path !in chosen || !e.link && seen.add(e.path.lowercase()) && e.path.split('/').all { to.allowed(it) == it } }
    }

    private fun wanted(a: Archive, chosen: Set<String>?) = a.entries.filter { !it.folder && (chosen == null || it.path in chosen) }

    private fun one(order: Order, typed: String, to: Folder?, existing: Existing, delete: Boolean): Outcome =
        Stage(order.archive, File(work, PARTS), link).use { stage ->
            val started = System.currentTimeMillis()
            var a = order.archive
            var password = ""
            var sure = true
            stage.loadList(stop)
            if (a.locked) {
                bar.say("Checking the password")
                val tried = (listOf(typed) + known).filter { it.isNotEmpty() }.distinct()
                password = tried.firstOrNull { p -> open(a, stage, p)?.also { a = it.first; sure = it.second } != null } ?: ""
                if (stop()) throw Stopped()
                if (password.isEmpty()) return Outcome(Result.FAIL, if (tried.isEmpty()) "It needs a password" else WRONG_PASSWORD)
                if (sure) remember(password)
            }
            val wanted = wanted(a, order.chosen)
            val spans = needed(a, order.chosen)
            val size = wanted.sumOf { it.size }
            val copy = stage.toCopy(spans)
            val handed = to != null && !direct(to, a, order.chosen)
            // files that are handed over exist twice, but only one at a time
            checkSpace(work, copy + if (handed) (if (to!!.disk == diskOf(work)) wanted.maxOfOrNull { it.size } ?: 0 else size) else 0, to, size)
            bar.step(copy, "Reading the parts")
            stage.load(spans, stop, bar.bytes())
            extract(a, stage, password, sure, wanted, order.chosen != null, size, to, handed, existing, delete, started)
        }

    private fun remember(password: String) { known.remove(password); known.add(0, password) }

    /**
     * Is this the right password? Found out before anything big is copied or written to the disk.
     * The second value is false if that would take too long: then the files themselves will tell.
     */
    private fun open(a: Archive, stage: Stage, password: String): Pair<Archive, Boolean>? {
        if (a.hidden) return lookInside(seven, a, stage, password).takeIf { it.entries.isNotEmpty() || !it.hidden && it.problem.isEmpty() }?.let { it to true }
        val trials = trials(a)
        val small = trials.filter { it.cost <= quick }
        if (small.isEmpty()) return a to trials.isEmpty()
        return if (small.any { t ->
                stage.load(needed(a, setOf(t.entry.path)), stop)
                val r = seven.run(listOf("t", stage.first.path, "-i!" + t.entry.path), password)
                r.code == 0 || proven(listOf(t.entry), r)
            }) a to true else null
    }

    /**
     * None of these files came out whole. Was the password right all the same, and the archive is
     * damaged? With a wrong one the unpacking stops at once: whatever gets further needs no other proof.
     */
    private fun proven(files: List<Entry>, r: Run): Boolean = files.isNotEmpty() && files.all { it.telling } &&
        (r.reached * files.sumOf { it.size } / 100 > 4 shl 20 || CRC_FAILED.containsMatchIn(r.text))

    /** The bytes of the archive that 7-Zip reads to get these files. */
    private fun needed(a: Archive, chosen: Set<String>?): List<Span> {
        val whole = listOf(Span(0, a.parts.sumOf { it.size }))
        if (a.kind != "7z" || chosen == null) return whole
        val blocks = blocks(a)
        return a.entries.filter { it.path in chosen }.mapNotNull { blocks[it.block] }.distinct()
    }

    private fun extract(a: Archive, stage: Stage, password: String, sure: Boolean, wanted: List<Entry>, some: Boolean, size: Long,
                        to: Folder?, handed: Boolean, existing: Existing, delete: Boolean, started: Long): Outcome {
        val name = to?.let { freshFolder(it, it.allowed(a.folder), existing) }
        val isNew = name != null && !to.inUse(name)
        val key = name?.let { keyOf(to, it) }
        val out = when {
            name == null -> null
            handed -> File(work, FILES).also { wipe(it); it.mkdirs() }
            else -> File(to.path, name).also { File(it, REPORT).delete() }      // the report of the last try
        }
        // the folder that 7-Zip starts from: the archive may bring this one itself
        val base = if (out != null && !handed && name == a.top) out.absoluteFile.parentFile else out
        val args = mutableListOf(if (out == null) "t" else "x", stage.first.path)
        if (base != null) args += listOf("-o${base.path}", if (existing == Existing.SKIP && !handed) "-aos" else "-aoa")
        if (some) args += nameList(File(work, NAMES), wanted.map { it.path })
        if (key != null) unfinished += key
        bar.step(size, if (out == null) "Testing" else "Extracting")
        val r = seven.run(args, password) { percent, file -> bar.seven(percent, file) }

        // it also names the blocks that files were packed in, such as "#6": they are no files
        val blocks = r.broken.filter { BLOCK.matches(it) }.let { if (it.isEmpty()) emptySet() else it.toSet() - a.entries.map { e -> e.path }.toSet() }
        val flaw = blocks.isNotEmpty() && blocks.size == r.errors       // nothing else: every file came out whole
        val damaged = r.broken.filter { it !in blocks }.sorted()
        val result = if (r.fine || flaw) Result.OK else if (damaged.isNotEmpty()) Result.PARTIAL else Result.FAIL
        if (!sure) {        // was it the password, or the parts?
            val secret = wanted.filter { it.locked && it.size > 0 }
            val broken = damaged.toSet()
            if (result == Result.OK || secret.any { it.path !in broken } && result == Result.PARTIAL || proven(secret, r)) remember(password)
            else if (!stop() && result == Result.PARTIAL) {
                if (base != null) for (e in wanted) File(base, e.path).delete()
                if (out != null) clearEmpty(out)
                return Outcome(Result.FAIL, WRONG_PASSWORD)
            }
        }
        var lost = 0        // links with nothing behind them
        if (out != null && base != null) {
            if (result != Result.OK) removeHalfWritten(a, base, damaged, started)
            lost += follow(r.links, base, out)
            if (result != Result.OK) clearEmpty(out)
            if (a.top != null && base == out) lost += lift(out, a.top!!, existing)
        }
        if (stop()) throw Stopped()
        val (suspects, unsure) = if (damaged.isEmpty()) emptyList<String>() to false else findDamage(a, damaged)
        if (stop()) throw Stopped()
        var message = when (result) {
            Result.PARTIAL -> "${wanted.size - damaged.size} of ${wanted.size} files ${if (out == null) "without errors" else "saved"}, ${damaged.size} damaged"
            Result.FAIL -> reason(r.text)
            else -> ""
        }
        if (out != null && result == Result.PARTIAL) writeReport(out, damaged.map { it.removePrefix("${a.top}/") })
        if (handed && result != Result.FAIL) {
            bar.step(size, "Saving", saving = true)
            try {
                val into = to!!.open(name!!)
                if (REPORT in into.names() && !into.isFolder(REPORT)) into.delete(REPORT)       // from the last try
                lost += moveInto(out!!, into, existing, stop, bar.bytes())
            } catch (e: IOException) {
                if (isNew) runCatching { to.delete(name!!) }        // half of it helps nobody
                throw e
            }
        }
        if (result == Result.OK && key != null) unfinished -= key
        var deleted = false
        val (kept, they) = if (a.split) "The parts were kept" to "the parts" else "The archive was kept" to "the archive"
        val whole = "damaged, although every file came out whole"
        if (flaw) message = if (a.split) "One of the parts is $whole" else "The archive is $whole"
        if (delete && to != null && result == Result.OK && lost == 0) when {
            flaw -> message = "$kept: ${if (a.split) "one of them" else "it"} is $whole"
            r.code == 1 -> message = "$kept: 7-Zip gave a warning"
            wanted.size < a.files -> message = "$kept: not every file was extracted"
            else -> { deleted = deleteParts(a); if (!deleted) message = "Extracted, but $they could not be deleted" }
        }
        return Outcome(result, message, name.takeIf { result != Result.FAIL }, wanted.size, damaged, suspects, unsure, deleted, lost)
    }

    /** Puts the files in the place of the links that 7-Zip refused. Returns how many had none in [root]. */
    private fun follow(links: Map<String, String>, base: File, root: File): Int {
        val left = links.entries.associateTo(linkedMapOf()) { File(base, it.key).canonicalFile to File(File(base, it.key).parentFile, it.value) }
        // an archive can give a link any place it likes, such as "../../somebody's/file"
        left.keys.retainAll { it.path.startsWith(root.canonicalPath + File.separator) }
        var lost = links.size - left.size
        while (left.isNotEmpty()) {     // a link to a link has to wait for the other one
            val at = left.keys.firstOrNull { left.getValue(it).canonicalFile !in left } ?: left.keys.first()
            val target = left.remove(at)!!
            if (!settle(at, target, root)) lost++
        }
        return lost
    }

    /** Puts what is in the folder [top] into the folder around it. */
    private fun lift(out: File, top: String, existing: Existing): Int {
        val from = File(out, UNFINISHED + top)      // the folder may have another one with its own name in it
        if (!File(out, top).renameTo(from)) return 0
        return moveInto(from, PathFolder(out), existing, { false }) { _, _ -> }.also { from.delete() }
    }

    /** A name for the folder that has nobody else's files in it. */
    private fun freshFolder(to: Folder, want: String, existing: Existing): String {
        var name = want
        var n = 2
        fun key() = keyOf(to, name)
        while (key() in used || to.inUse(name) && (!to.isFolder(name) || existing == Existing.NEW && key() !in unfinished))
            name = "$want (${n++})"
        used += key()
        return name
    }

    /** Which parts should be downloaded again, and is there any doubt? A checksum file next to them knows it exactly. */
    private fun findDamage(a: Archive, broken: List<String>): Pair<List<String>, Boolean> {
        val sums = checksums(a)
        val maybe = partsOf(a, broken).ifEmpty { sums.keys }
        if (maybe.any { it in sums }) {
            bar.say("Checking the parts")
            val wrong = a.parts.filter { it.source != null && it.name in maybe && it.name in sums }.filter {
                val sum = sums.getValue(it.name)
                runCatching { checksum(it.source!!, sum.method, stop) }.getOrNull() != sum.value
            }
            if (wrong.isNotEmpty()) return wrong.map { it.name } to false
        }
        return suspects(a, broken) to unsure(a, broken)
    }

    private fun deleteParts(a: Archive): Boolean {
        val names = setOf(a.base, a.parts[0].name).flatMap { listOf("$it.sfv", "$it.md5", "$it.sha1", "$it.sha256") }.map { it.lowercase() }
        a.notes.filter { it.name.lowercase() in names }.forEach { it.delete() }
        return a.parts.mapNotNull { it.source }.map { it.delete() }.all { it }
    }

    private fun writeReport(out: File, damaged: List<String>) {
        runCatching {
            File(out, REPORT).writeText("These files came from a missing or damaged part of the archive and are broken.\n" +
                "They may not open. Download the missing or damaged part again and extract again to get them back.\n\n" +
                damaged.joinToString("\n") + "\n")
        }
    }

    /**
     * A stopped job leaves one file that is cut short but looks fine: remove that one. 7-Zip gives
     * finished files their old date back, so only the last one is new.
     */
    private fun removeHalfWritten(a: Archive, base: File, damaged: List<String>, started: Long) {
        val broken = damaged.toSet()
        for (e in a.entries) {
            val file = File(base, e.path)
            if (e.folder || e.path in broken || !file.isFile || file.lastModified() < started - 2000) continue
            if (file.length() != e.size || time(e.changed) in 1 until started - 2000) file.delete()
        }
    }

    /** Removes folders that nothing was saved in. */
    private fun clearEmpty(folder: File) {
        folder.listFiles()?.forEach { if (it.isDirectory && !isLink(it)) clearEmpty(it) }
        folder.delete()     // only works if it is empty
    }

    private fun time(text: String): Long =
        runCatching { SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT).parse(text.take(19))!!.time }.getOrDefault(0)

    private companion object {
        const val PARTS = "parts"
        const val FILES = "files"
        const val NAMES = "names.txt"
    }
}

/** A file that tells 7-Zip which files to take: a command line has room for only so many. */
private fun nameList(file: File, names: List<String>): String {
    file.writeText(names.joinToString("") { "\"$it\"\n" })
    return "-i@${file.path}"
}

/* ---------------- packing ---------------- */

/** A file or a folder to pack. [files]: every file with its path, seen from inside the folder. */
class Item(val name: String, val folder: Boolean, val files: List<Pair<String, Source>>, val folders: List<String> = emptyList()) {
    val size = files.sumOf { it.second.size }
}

class PackOrder(
    val items: List<Item>, val name: String, val password: String = "", val hideNames: Boolean = true,
    val level: Int = 5, val partSize: Long = 0,         // 0 = in one piece
    val check: Boolean = true, val checksums: Boolean = false,
)

class PackResult(
    val name: String,
    val ok: Boolean,
    val message: String = "",
    val parts: List<String> = emptyList(),
    val sizes: List<Long> = emptyList(),
    val locked: Boolean = false,
    val skipped: List<String> = emptyList(),    // files that could not be read
    val checked: Boolean = false,               // read back and compared
    val stopped: Boolean = false,
) {
    val size = sizes.sum()
}

/** How a folder with an archive that is not finished is called. Any that is found later is left over from a crash. */
const val UNFINISHED = ".split7z-unfinished-"

/**
 * Makes an archive. It grows in a folder of its own and is moved into place when it is complete:
 * a stopped job leaves nothing behind.
 */
class Packing(
    private val seven: SevenZip,
    private val work: File,
    private val freeMemory: Long,
    private val link: (File, File) -> Boolean,
    private val tell: (Step) -> Unit,
) {
    private lateinit var bar: Bar
    private val stop = { seven.stopped }
    private val skipped = mutableListOf<String>()

    fun run(order: PackOrder, to: Folder): PackResult {
        val size = maxOf(order.items.sumOf { it.size }, 1)
        val copy = order.items.sumOf { i -> i.files.sumOf { (_, s) -> if (s.file == null) s.size else 0 } }
        val pack = size * when (order.level) { 0 -> 1; 1 -> 2; 5 -> 8; else -> 12 }
        val check = if (order.check) size else 0
        val sums = if (order.checksums) size / 2 else 0
        val hand = if (to.path == null) size else 0
        bar = Bar(copy + pack + check + sums + hand, 1, tell)
        var name = "${order.name}.7z"
        var making: File? = null
        val saved = mutableListOf<String>()
        try {
            name = freshArchive(to, order.name)
            bar.archive(1, name)
            checkSpace(work, copy + if (to.path == null && order.level == 0) size else 0, to, if (order.level == 0) size else 0)
            bar.step(copy, "Reading the files")
            val sources = File(work, "sources")
            gather(order.items, sources)

            making = if (to.path != null) File(to.path, UNFINISHED + name) else File(work, "made")
            wipe(making)
            if (!making.mkdirs()) throw Failed("No permission to write to this folder")
            val new = File(making, name)
            bar.step(pack, "Packing")
            val args = mutableListOf("a", new.path, "-t7z", "-mx=${order.level}") + memoryArgs(order.level, freeMemory) + listOf("-ssw", "-scsUTF-8", ".") +
                (if (order.password.isEmpty()) emptyList() else listOf(if (order.hideNames) "-mhe=on" else "-mhe=off")) +
                (if (order.partSize > 0) listOf("-v${order.partSize}b") else emptyList())
            val r = seven.run(args, order.password, sources) { percent, file -> bar.seven(percent, file) }
            if (stop()) throw Stopped()
            var made = volumes(new)
            if (!r.fine || made.isEmpty()) throw Failed(reason(r.text))
            skipped += r.skipped
            wipe(sources)
            if (made.size == 1 && made[0] != new) {         // one part is no split archive
                if (!made[0].renameTo(new)) throw Failed("The archive could not be renamed")
                made = listOf(new)
            }

            var checked = false
            if (order.check) {
                bar.step(check, "Checking the new archive")
                val t = seven.run(listOf("t", made[0].path), order.password) { percent, file -> bar.seven(percent, file) }
                if (!stop() && !t.fine) throw Failed("The new archive did not pass the check, so it was not kept. The storage or memory may be failing")
                checked = !stop()
            }
            var list: File? = null
            if (order.checksums && !stop()) {
                bar.step(sums, "Writing the checksum file")
                var done = 0L
                val total = made.sumOf { it.length() }
                val lines = made.map { p -> checksum(FileSource(p), "SHA-256", stop) { done += it; bar.show(done.toFloat() / total) } + "  ${p.name}\n" }
                if (!stop()) list = File(making, "$name.sha256").apply { writeText(lines.joinToString("")) }      // half a list would be a trap
            }
            // a finished archive is kept, even if the rest was stopped
            val early = stop()
            val left = listOfNotNull("the check".takeIf { order.check && !checked }, "the checksum file".takeIf { order.checksums && list == null })
            val sizes = made.map { it.length() }
            bar.step(hand, "Saving", saving = true)
            val move = bar.bytes()
            for (file in made + listOfNotNull(list)) {
                saved += file.name
                if (to.path == null) hand(file, to, file.name, { !early && stop() }) { move(file.name, it) }
                else if (!file.renameTo(File(to.path, file.name))) throw Failed("${file.name} could not be moved into the folder")
            }
            bar.finish(Long.MAX_VALUE / 2)
            return PackResult(name, true, if (left.isEmpty()) "" else "The archive is complete. You stopped before ${left.joinToString(" and ")}",
                made.map { it.name }, sizes, order.password.isNotEmpty(), skipped, checked)
        } catch (e: Exception) {
            for (file in saved) runCatching { to.delete(file) }
            return PackResult(name, false, if (stop()) "Stopped" else plain(e), locked = order.password.isNotEmpty(), skipped = skipped, stopped = stop())
        } finally {
            making?.let(::wipe)
            wipe(File(work, "sources"))
        }
    }

    /** "name.7z", or "name (2).7z" and so on if that one or a part of it is there already. */
    private fun freshArchive(to: Folder, want: String): String {
        val there = to.names().map { it.lowercase() }
        var name = "$want.7z"
        var n = 2
        while (there.any { it == name.lowercase() || it.startsWith(name.lowercase() + ".") } || to.inUse(name) || to.inUse("$name.001"))
            name = "$want (${n++}).7z"
        return name
    }

    /** Lays out everything that goes into the archive in one folder: links if possible, copies if not. */
    private fun gather(items: List<Item>, into: File) {
        wipe(into)
        into.mkdirs()
        val names = mutableSetOf<String>()
        val bytes = bar.bytes()
        var read = 0
        for (item in items) {
            var name = item.name
            var n = 2
            while (!names.add(name.lowercase())) name = numbered(item.name, n++, item.folder)
            val top = File(into, name)
            if (item.folder) { top.mkdirs(); item.folders.forEach { File(top, it).mkdirs() } }
            for ((path, source) in item.files) {
                if (stop()) throw Stopped()
                val at = if (item.folder) File(top, path) else top
                at.parentFile!!.mkdirs()
                val direct = source.file
                if (direct != null && link(direct, at) && at.canRead()) { read++; continue }
                at.delete()
                if (copy(source, at) { bytes(source.name, it) }) read++
                else { at.delete(); skipped += if (item.folder) "${item.name}/$path" else item.name }
            }
        }
        if (read == 0 && skipped.isNotEmpty()) throw Failed("None of the files could be read")
    }

    /** False if the file can't be read. Then the others are packed all the same. */
    private fun copy(source: Source, at: File, onBytes: (Long) -> Unit): Boolean {
        val input = try { source.open() } catch (e: Exception) { return false }
        val buf = ByteArray(1 shl 18)
        input.use { i -> at.outputStream().use { o ->
            while (true) {
                if (stop()) throw Stopped()
                val n = try { i.read(buf) } catch (e: IOException) { return false }
                if (n < 0) break
                o.write(buf, 0, n)
                onBytes(n.toLong())
            }
        } }
        if (source.modified > 0) at.setLastModified(source.modified)
        return true
    }

    /** The archive that was made: one file, or its parts in their order. */
    private fun volumes(new: File): List<File> {
        if (new.exists()) return listOf(new)
        val names = new.parentFile!!.list().orEmpty().toList()
        return numberedSets(names)[new.name to 3].orEmpty().map { File(new.parentFile, partName(new.name, 3, it)) }
    }
}

/**
 * Left alone, 7-Zip takes up to 80% of the memory, and Android ends apps that do that. The
 * "dictionary" (-md) is what decides: packing takes about 12 times as much memory.
 */
fun memoryArgs(level: Int, free: Long): List<String> {
    if (level == 0) return emptyList()
    val limit = maxOf(free / 2 shr 20, 256)
    val most = when (level) { 9 -> 64; 5 -> 32; else -> 0 }
    val book = listOf(64, 32, 16).firstOrNull { it <= most && it * 12 <= limit } ?: 16
    return (if (most > 0) listOf("-md=${book}m") else emptyList()) + "-mmemuse=${limit}m"
}

/** How many parts it takes without compression. The list of files needs some room too. */
fun partsNeeded(size: Long, files: Int, partSize: Long): Long = (size + 150 + 60L * files + partSize - 1) / partSize

/** Why this can't be the name of an archive, or "" if it can. */
fun badName(name: String): String = when {
    name.isBlank() || name.trim('.').isBlank() -> "Type a name"
    else -> name.firstOrNull { it in "\\/:*?\"<>|" || it < ' ' }?.let { "The name can't contain $it" }
        ?: if (name.toByteArray().size > 200) "The name is too long" else ""
}
