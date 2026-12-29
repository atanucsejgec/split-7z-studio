package com.crontel.split7zstudio

import java.io.File
import java.io.IOException
import java.io.InputStreamReader

/** What came out of one run of 7-Zip. */
class Run(
    val code: Int,
    val text: String = "",
    val broken: List<String> = emptyList(),     // files that came out damaged
    val skipped: List<String> = emptyList(),    // files that could not be read
    val entries: List<Entry> = emptyList(),     // for a list: what is inside
    val links: Map<String, String> = emptyMap(),    // links it made an empty file of, and where they lead
    val errors: Int = 0,                        // how many errors it named
    val reached: Int = 0,                       // how many percent it got before the first one
) {
    val fine get() = code == 0 || code == 1     // 1 = fine, but with warnings
}

/**
 * Runs the 7-Zip program (shipped as lib7zz.so in the app's folder for native code). Once it is
 * stopped it stays stopped: every job gets a SevenZip of its own.
 */
class SevenZip(private val program: File) {
    @Volatile private var process: Process? = null
    @Volatile var stopped = false
        private set

    fun stop() {
        stopped = true
        process?.destroy()
    }

    /**
     * Runs 7-Zip to its end. The password is typed in, not put on the command line, where other
     * programs could read it.
     */
    fun run(args: List<String>, password: String = "", folder: File? = null,
            onProgress: ((Int, String) -> Unit)? = null): Run {
        if (stopped) return Run(STOPPED)
        val packing = args[0] == "a"
        val command = listOf(program.path, args[0], "-y", "-spd", "-sccUTF-8", "-bso1", "-bse1",
            if (onProgress != null) "-bsp1" else "-bsp0") +
            // packing: ask for a password, if there is one. Otherwise: never ask
            (if (packing == password.isNotEmpty()) listOf("-p") else emptyList()) + args.drop(1)
        val typed = if (password.isEmpty()) "" else "$password\n".repeat(if (packing) 2 else 1)
        val p = try {
            ProcessBuilder(command).directory(folder).redirectErrorStream(true)
                .apply { environment()["LC_ALL"] = "C.UTF-8" }.start()
        } catch (e: IOException) {
            return Run(2, "ERROR: 7-Zip could not start (${e.message})")
        }
        process = p
        if (stopped) p.destroy()        // stopped in the moment before it started
        try { p.outputStream.use { it.write(typed.toByteArray()) } } catch (_: IOException) { }   // it ended before it asked
        val list = if (args[0] == "l") ListReader() else null
        val out = Output(list, onProgress)
        try {
            val reader = InputStreamReader(p.inputStream, Charsets.UTF_8)
            val buf = CharArray(1 shl 14)
            while (true) {
                val n = reader.read(buf)
                if (n < 0) break
                out.feed(buf, n)
            }
        } catch (_: IOException) { }    // it was stopped
        out.end()
        var code = p.waitFor()
        if (code == 2 && out.links.isNotEmpty() && out.errors == 0) code = if (out.lines.any { it.startsWith("WARNING") }) 1 else 0
        return Run(code, out.lines.joinToString("\n"), out.broken.toList(), out.skipped, list?.entries.orEmpty(), out.links, out.errors, out.reached)
    }

    private companion object { const val STOPPED = 255 }
}

private val PROGRESS = Regex("\\s*([0-9]{1,3})%(?:\\s+[0-9]+)?(?:\\s+[-+=.TUDRA]\\s+(.*))?\\s*")
private val BROKEN_FILE =
    Regex("ERROR: (?:CRC Failed|Data Error|Unavailable data|Unexpected end|Headers Error)[^:]*? : (.+)$")
val CRC_FAILED = Regex("^ERROR: CRC Failed", RegexOption.MULTILINE)
/** Packing methods that notice a wrong password at once. */
val TELLING = Regex("\\b(LZMA2?|BZip2)\\b", RegexOption.IGNORE_CASE)
private val REFUSED_LINK = Regex("ERROR: Dangerous (?:symbolic )?link path was ignored : (.+) : (.+)$")
private val SKIPPED_FILES = Regex("(Scan )?WARNINGS for files.*")
val NEEDS_PASSWORD = Regex("(?:^|: )Can ?not open encrypted archive", setOf(RegexOption.MULTILINE, RegexOption.IGNORE_CASE))

/** Makes sense of what 7-Zip prints, while it prints it. */
class Output(private val list: ListReader? = null, private val onProgress: ((Int, String) -> Unit)? = null) {
    val lines = mutableListOf<String>()
    val broken = linkedSetOf<String>()
    val skipped = mutableListOf<String>()
    /** Since 25.01, 7-Zip refuses every link with ".." in it. That is about this link and not about the archive. */
    val links = linkedMapOf<String, String>()
    var errors = 0
        private set
    var reached = 0
        private set
    private val rest = StringBuilder()
    private var inSkipped = false
    private var last: Pair<Int, String>? = null

    fun feed(text: CharArray, count: Int) {
        for (i in 0 until count) when (val c = text[i]) {
            '\n', '\r', '\b' -> piece(c)    // 7-Zip wipes its progress with backspaces
            else -> rest.append(c)
        }
        if (rest.isNotEmpty()) progress(rest)       // it stays on the screen until the next one comes
    }

    fun end() {
        piece('\n')
        list?.end()
    }

    private fun progress(text: CharSequence): Boolean {
        val m = PROGRESS.matchEntire(text) ?: return false      // " 12% 3 - folder/file.mp4"
        val now = m.groupValues[1].toInt().coerceAtMost(100) to m.groupValues[2].trim()
        if (errors == 0 && now.first < 100) reached = now.first        // it ends with 100%, whatever came out
        if (now != last) onProgress?.invoke(now.first, now.second)
        last = now
        return true
    }

    private fun piece(end: Char) {
        val text = rest.toString()
        rest.setLength(0)
        if (list != null && end == '\n') list.line(text)
        if (text.isBlank() || list != null && list.inside) return
        if (progress(text)) return
        val line = text.trim()
        if (lines.size < 2000) lines += line
        val damaged = BROKEN_FILE.find(line)            // "ERROR: CRC Failed : folder/file.mp4"
        val link = REFUSED_LINK.find(line)              // "ERROR: Dangerous link path was ignored : bin/tool : ../lib/tool.js"
        if (link == null && (line.startsWith("ERROR") || line.startsWith("System ERROR"))) errors++
        when {
            link != null -> links[link.groupValues[1]] = link.groupValues[2]
            damaged != null -> broken += damaged.groupValues[1]
            SKIPPED_FILES.matches(line) -> inSkipped = true
            line.startsWith("-----") -> inSkipped = false
            inSkipped && " : " in line -> {             // "file.txt : errno=13 : Permission denied"
                val name = line.substringBefore(" : ")
                if (name !in skipped) skipped += name
            }
        }
    }
}

/** Reads a detailed 7-Zip list, line by line. */
class ListReader {
    val entries = mutableListOf<Entry>()
    var inside = false
        private set
    private val info = hashMapOf<String, String>()

    fun line(text: String) {
        if (!inside) inside = text == "----------"
        else if (text.isEmpty()) end()
        else {
            val at = text.indexOf(" = ")
            if (at > 0) info[text.substring(0, at)] = text.substring(at + 3)
        }
    }

    fun end() {
        val path = info["Path"]
        if (path != null) entries += Entry(
            path, info["Size"]?.toLongOrNull() ?: 0,
            info["Folder"] == "+" || info["Attributes"].orEmpty().startsWith("D"),
            info["Encrypted"] == "+", info["Block"].orEmpty(), info["Packed Size"]?.toLongOrNull() ?: 0,
            "Copy" in info["Method"].orEmpty(), info["Modified"].orEmpty(),
            info["Attributes"].orEmpty().substringAfterLast(' ').startsWith("l") || !info["Symbolic Link"].isNullOrEmpty(),
            TELLING.containsMatchIn(info["Method"].orEmpty()))
        info.clear()
    }
}

private const val DAMAGED = "A part is damaged. Download it again"
private const val INCOMPLETE = "A part is missing or not fully downloaded"
private const val NO_ARCHIVE = "This is not an archive that 7-Zip can open"
/** Reasons that mean: the archive itself is not as it was made. */
val DAMAGE = setOf(DAMAGED, INCOMPLETE, NO_ARCHIVE)

private val REASONS = listOf(
    "errno=28|no space|disk full|not enough space" to "Not enough free storage",
    "errno=27|file too large" to "A file is too big for this storage: many SD cards and USB sticks only take files up to 4 GB",
    "errno=30|read-only file system" to "This storage can only be read, not written to",
    "errno=13|permission denied|access is denied" to "No permission to write to this folder",
    "allocate required memory|outofmemory|not enough memory" to "Not enough memory (RAM). Close some apps and try again",
    "wrong password|can ?not open encrypted" to "Wrong or missing password",
    "crc failed|data error|headers error" to DAMAGED,
    "unexpected end|missing volume|unavailable data" to INCOMPLETE,
    "is not archive|can ?not open the file as" to NO_ARCHIVE,
    "unsupported method" to "It was packed with a method this 7-Zip does not know",
).map { (pattern, words) -> Regex(pattern) to words }

/** What went wrong, in plain words. File names are left out: they must not decide. */
fun reason(text: String): String {
    val lines = text.lines().map { line -> BROKEN_FILE.find(line)?.let { line.substring(0, it.groups[1]!!.range.first) } ?: line }
    val low = lines.joinToString("\n").lowercase()
    REASONS.firstOrNull { (pattern, _) -> pattern.containsMatchIn(low) }?.let { return it.second }
    val at = lines.indexOfFirst { "error" in it.lowercase() }
    if (at < 0) return "7-Zip could not do it"
    val detail = lines[at].substringAfter(":", "").trim().ifEmpty { lines.getOrNull(at + 1).orEmpty().trim() }
    return if (detail.isEmpty()) "7-Zip could not do it" else "7-Zip stopped: $detail"
}
