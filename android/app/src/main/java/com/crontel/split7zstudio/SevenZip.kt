package com.crontel.split7zstudio

import java.io.File

/** Outcome of extracting or testing one archive. PENDING = not processed yet. */
enum class Status { PENDING, OK, PARTIAL, FAIL, SKIP }

/** One split 7z archive found on disk, and what we know about it. */
data class Archive(
    val first: File,
    val base: String,
    val parts: List<File>,
    val missing: List<String>,
    var size: Long = 0,
    var files: Int = 0,
    var locked: Boolean = false,
    var problem: String = "",
    var result: Status = Status.PENDING,
    var message: String = "",
    var damaged: List<String> = emptyList(),
    var outDir: File? = null,
) {
    val name: String get() = base.replace(Regex("[._]7z$", RegexOption.IGNORE_CASE), "")
    val saved: Int get() = (files - damaged.size).coerceAtLeast(0)
}

/** Result of packing. */
data class PackResult(
    val outFile: File,
    var ok: Boolean = false,
    var message: String = "",
    var parts: List<File> = emptyList(),
    var size: Long = 0,
    var locked: Boolean = false,
)

private val FIRST_PART = Regex("^(.+?)\\.0*1$")
private val BROKEN_FILE =
    Regex("ERROR: (?:CRC Failed|Data Error|Unavailable data|Unexpected end)[^:]*? : (.+)$")

/**
 * Wraps the bundled 7-Zip binary (shipped as lib7zz.so in the APK's native dir).
 * Mirrors the desktop app: list, extract (with rescue), pack, test.
 */
class SevenZip(private val binary: File) {

    @Volatile private var current: Process? = null
    @Volatile var cancelled = false; private set

    fun cancel() {
        cancelled = true
        current?.destroy()
    }

    /** Result of one 7-Zip invocation: exit code, captured output tail, and damaged-file names. */
    private data class RunOut(val code: Int, val text: String, val broken: List<String>)

    private fun run(args: List<String>, onPercent: (Int) -> Unit = {}): RunOut {
        val tail = StringBuilder()
        val broken = linkedSetOf<String>()
        val p = try {
            ProcessBuilder(listOf(binary.absolutePath) + args).redirectErrorStream(true).start()
        } catch (e: Exception) {
            return RunOut(255, "ERROR: the 7-Zip engine could not start (${e.message})", emptyList())
        }
        current = p
        var best = 0
        p.inputStream.bufferedReader().forEachLine { line ->
            tail.append(line).append('\n')
            if (tail.length > 8000) tail.delete(0, tail.length - 8000)
            BROKEN_FILE.find(line.substringAfterLast('\b'))?.let { broken.add(it.groupValues[1].trim()) }
            Regex("(\\d{1,3})%").findAll(line).forEach {
                val v = it.groupValues[1].toInt()
                if (v in 0..100 && v > best) { best = v; onPercent(v) }
            }
        }
        val code = p.waitFor()
        return RunOut(code, tail.toString(), broken.toList())
    }

    fun reason(text: String): String {
        val low = text.lowercase()
        return when {
            "wrong password" in low || "cannot open encrypted" in low ||
                "can not open encrypted" in low -> "Wrong or missing password"
            "crc failed" in low || "data error" in low -> "A part is damaged. Download it again."
            "unexpected end" in low || "missing volume" in low || "is not archive" in low ->
                "A part is missing or not fully downloaded"
            "no space" in low || "disk full" in low -> "Not enough free storage"
            "cancel" in low -> "Cancelled"
            else -> text.lines().lastOrNull { "ERROR" in it.uppercase() }?.trim()
                ?: "7-Zip could not do it"
        }
    }

    /** List every split archive in [folder] (and subfolders up to [depth]). */
    fun collect(target: File, depth: Int = 3): List<Archive> {
        val firsts = mutableListOf<File>()
        if (target.isFile) {
            if (FIRST_PART.matches(target.name)) firsts.add(target)
        } else if (target.isDirectory) {
            fun walk(dir: File, level: Int) {
                val entries = dir.listFiles() ?: return
                entries.filter { it.isFile && FIRST_PART.matches(it.name) && isSevenZ(it) }
                    .sortedBy { it.name }.forEach { firsts.add(it) }
                if (level < depth) entries.filter { it.isDirectory && !it.name.startsWith(".") }
                    .sortedBy { it.name }.forEach { walk(it, level + 1) }
            }
            walk(target, 0)
        }
        return firsts.map { first ->
            val base = FIRST_PART.find(first.name)!!.groupValues[1]
            val width = first.name.length - base.length - 1
            val pat = Regex(Regex.escape(base) + "\\.(\\d+)$")
            val nums = (first.parentFile?.listFiles() ?: arrayOf())
                .mapNotNull { pat.find(it.name)?.groupValues?.get(1)?.toInt() }
            val parts = mutableListOf<File>(); val missing = mutableListOf<String>()
            for (n in 1..(nums.maxOrNull() ?: 1)) {
                val f = File(first.parentFile, "$base.${n.toString().padStart(width, '0')}")
                if (f.exists()) parts.add(f) else missing.add(f.name)
            }
            Archive(first, base, parts, missing, size = parts.sumOf { it.length() })
        }
    }

    fun probe(a: Archive, password: String = "") {
        withStandIns(a) {
            val (code, out) = run(listOf("l", "-slt", "-p$password", a.first.absolutePath))
            if (code != 0) {
                val low = out.lowercase()
                if ("password" in low || "encrypted" in low) a.locked = true
                else if (("unexpected end" in low || "cannot open" in low || "can not open" in low)
                    && a.parts.last().length() == a.parts.first().length())
                    a.problem = "The last part is missing. It holds the list of files, " +
                        "so nothing can be extracted without it."
                else a.problem = reason(out)
                return@withStandIns
            }
            a.locked = "Encrypted = +" in out
            a.files = 0
            val entries = out.substringAfter("\n----------\n", out)
            for (block in entries.split("\n\n"))
                if ("Path = " in block && !Regex("^Attributes = D", RegexOption.MULTILINE)
                        .containsMatchIn(block)) a.files++
        }
    }

    /** Fill a missing middle part with a zero stand-in so 7-Zip can open the archive. */
    private inline fun withStandIns(a: Archive, body: () -> Unit) {
        if (a.missing.isEmpty()) { body(); return }
        val made = mutableListOf<File>()
        try {
            val size = a.parts.first().length()
            for (name in a.missing) {
                val f = File(a.first.parentFile, name)
                if (!f.exists()) {
                    java.io.RandomAccessFile(f, "rw").use { it.setLength(size) }
                    made.add(f)
                }
            }
            body()
        } finally { made.forEach { it.delete() } }
    }

    fun extract(
        archives: List<Archive>, password: String, outRoot: File?, delete: Boolean,
        test: Boolean, rescue: Boolean, onArchive: (Archive, Int, Int) -> Unit,
        onPercent: (Int) -> Unit,
    ) {
        cancelled = false
        val todo = archives.filter { it.problem.isEmpty() && (rescue || it.missing.isEmpty()) }
        archives.filter { it !in todo }.forEach {
            it.result = Status.SKIP
            it.message = it.problem.ifEmpty { "Skipped: missing " + it.missing.joinToString(", ") }
        }
        todo.forEachIndexed { i, a ->
            if (cancelled) { a.result = Status.SKIP; a.message = "Cancelled"; return@forEachIndexed }
            onArchive(a, i + 1, todo.size)
            if (a.locked && a.files == 0) probe(a, password)
            a.outDir = (outRoot ?: a.first.parentFile)!!.resolve(a.name)
            val cmd = mutableListOf(if (test) "t" else "x", a.first.absolutePath,
                "-p$password", "-y", "-bsp1", "-bso1", "-bse1")
            if (!test) { cmd.add("-o${a.outDir!!.absolutePath}"); cmd.add("-aoa") }
            val out = withStandInsReturning(a) { run(cmd, onPercent) }
            judge(a, out.code, out.text, out.broken, test, delete)
        }
    }

    private inline fun withStandInsReturning(a: Archive, body: () -> RunOut): RunOut {
        var r = RunOut(1, "", emptyList())
        withStandIns(a) { r = body() }
        return r
    }

    private fun judge(a: Archive, code: Int, tail: String, broken: List<String>,
                      test: Boolean, delete: Boolean) {
        when {
            cancelled -> { a.result = Status.FAIL; a.message = "Cancelled" }
            code == 0 -> {
                a.result = Status.OK; a.message = if (test) "tested" else ""
                if (delete && !test) {
                    a.parts.forEach { it.delete() }
                    a.message = "deleted"
                }
            }
            broken.isNotEmpty() && a.files > 0 && broken.size < a.files -> {
                a.result = Status.PARTIAL; a.damaged = broken.sorted()
                a.message = "${a.saved} of ${a.files} files saved, ${broken.size} damaged"
                if (!test) runCatching {
                    File(a.outDir, "DAMAGED FILES.txt").writeText(
                        "These files came from a missing or damaged part and are broken.\n" +
                            "Get the missing/damaged part again and extract again.\n\n" +
                            a.damaged.joinToString("\n") + "\n")
                }
            }
            else -> { a.result = Status.FAIL; a.message = reason(tail) }
        }
    }

    fun pack(
        sources: List<File>, outFile: File, password: String, hideNames: Boolean,
        level: Int, volumeBytes: Long, onPercent: (Int) -> Unit,
    ): PackResult {
        cancelled = false
        val res = PackResult(outFile, locked = password.isNotEmpty())
        val cmd = mutableListOf("a", "-t7z", outFile.absolutePath,
            "-bsp1", "-bso1", "-bse1", "-y", "-mx=$level", "-ssw", "-scsUTF-8")
        if (password.isNotEmpty()) { cmd.add("-p$password"); cmd.add(if (hideNames) "-mhe=on" else "-mhe=off") }
        if (volumeBytes > 0) cmd.add("-v${volumeBytes}b")
        sources.forEach { cmd.add(it.absolutePath) }
        val (code, tail) = run(cmd, onPercent)
        if (cancelled) res.message = "Cancelled"
        else if (code == 0) {
            res.ok = true
            res.parts = if (volumeBytes > 0)
                (outFile.parentFile?.listFiles { f -> f.name.startsWith(outFile.name + ".") }
                    ?.sortedBy { it.name } ?: listOf())
            else listOf(outFile)
            res.size = res.parts.filter { it.exists() }.sumOf { it.length() }
        } else res.message = reason(tail)
        return res
    }

    private fun isSevenZ(f: File): Boolean = try {
        f.inputStream().use { s ->
            val sig = byteArrayOf(0x37, 0x7A, 0xBC.toByte(), 0xAF.toByte(), 0x27, 0x1C)
            val b = ByteArray(6); s.read(b) == 6 && b.contentEquals(sig)
        }
    } catch (e: Exception) { false }

    companion object {
        fun from(nativeLibDir: String): SevenZip = SevenZip(File(nativeLibDir, "lib7zz.so"))
        fun outputName(base: String) = base.replace(Regex("[._]7z$", RegexOption.IGNORE_CASE), "")
    }
}
