package com.crontel.split7zstudio

import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Random
import java.util.zip.CRC32

/** Damaged archives: is the right part named, is all of the rest saved, and is damage never taken for a wrong password? */
class DamageTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var lab: Lab
    private lateinit var out: File
    @Before fun setUp() { lab = Lab(tmp.root); out = lab.folder("out") }

    private fun flip(part: File, at: Int, count: Int = 1) {
        val data = part.readBytes()
        for (i in at until minOf(at + count, data.size)) data[i] = (data[i].toInt() xor 0xFF).toByte()
        part.writeBytes(data)
    }
    private fun cut(part: File, size: Int) = RandomAccessFile(part, "rw").use { it.setLength(size.toLong()) }
    private fun part(folder: File, n: Int) = File(folder, "data.7z.00$n")
    private fun problem(folder: File) = lab.find(folder).single().problem
    private fun content(name: String = "data") = lab.tree(File(out, name)) - REPORT
    private fun extract(a: Archive, password: String = "", quick: Long = 64L shl 20, seven: SevenZip = lab.seven()) =
        lab.extract(listOf(a), password, PathFolder(out), quick = quick, seven = seven).single()

    /** Three equal parts and a last one of 16 bytes: the list of files begins in the third. */
    private fun splitLate(vararg switches: String): Pair<File, Int> {
        val data = (9000..9100).asSequence().map { size ->
            File(lab.archive(mapOf("a.bin" to lab.noise(size), "b.bin" to lab.noise(50, 2)), "whole.7z", *switches), "whole.7z").readBytes()
        }.first { (it.size - 16) % 3 == 0 }
        val each = (data.size - 16) / 3
        val d = lab.folder()
        for (n in 0..3) part(d, n + 1).writeBytes(data.copyOfRange(n * each, if (n < 3) (n + 1) * each else data.size))
        return d to each
    }

    // ---- the first of two parts
    @Test fun aFirstPartThatIsCutShortDoesNotMakeUpAMissingLastOne() {
        for (left in listOf(5000, 11000)) {         // less than the second part has, and more
            val d = lab.archive(lab.six, "data.7z", "-v12000b"); cut(part(d, 1), left)
            val a = lab.find(d).single()
            assertEquals("", a.problem); assertEquals(listOf("data.7z.001"), a.gaps.map { it.name }); assertEquals(12000, a.parts[0].size)
            val lost = (1..6).filter { 32 + 3000 * it > left && 32 + 3000 * (it - 1) < 12000 }.map { "f$it.bin" }
            extract(a).let { assertEquals(Result.PARTIAL, it.result); assertEquals(lost, it.damaged) }
        }
    }

    @Test fun lastPartsThatAreMissingAreStillNoticed() {
        val d = lab.archive(lab.six, "data.7z", "-v4k"); part(d, 4).delete(); part(d, 5).delete()
        val a = lab.find(d).single()
        assertEquals(listOf("data.7z.004", "data.7z.005"), a.gaps.map { it.name }); assertTrue(a.problem, "(data.7z.005) is missing" in a.problem)
    }

    @Test fun aUselessFirstPartDoesNotHideTheArchive() {
        val sign = byteArrayOf(0x37, 0x7A, 0xBC.toByte(), 0xAF.toByte(), 0x27, 0x1C)
        for (content in listOf(ByteArray(0), "<html>404 Not Found</html>".toByteArray(), sign + ByteArray(20))) {
            val d = lab.archive(lab.six, "data.7z", "-v4k"); part(d, 1).writeBytes(content)
            File(d, "._data.7z.001").writeText("macOS leaves such files on USB sticks")
            assertTrue(problem(d), problem(d).startsWith("The first part (data.7z.001) is damaged")); assertEquals(5, lab.find(d).single().parts.size)
        }
        val d = lab.files(mapOf("data.7z" to ByteArray(0), "._data.7z" to ByteArray(90), "photo.jpg" to ByteArray(1)))
        assertEquals("This archive is damaged. Download it again", problem(d))
    }

    @Test fun aSplitFileThatIsNoArchiveIsPutTogetherUnderItsOwnName() {
        val film = lab.noise(900); val d = lab.files(mapOf("film.mkv.001" to film.copyOf(500), "film.mkv.002" to film.copyOfRange(500, 900)))
        val r = lab.extract(lab.find(d, picked = true), to = PathFolder(out)).single()
        assertEquals(Result.OK, r.result); assertArrayEquals(film, content(r.folder!!).getValue("film.mkv"))
    }

    // ---- where the list of files lies
    @Test fun damageAtTheVeryStartNamesTheFirstPart() {
        for (at in listOf(9, 13, 21, 29)) {         // its own checksum, and where the list is
            val d = lab.archive(lab.six, "data.7z", "-v4k"); flip(part(d, 1), at)
            assertTrue(problem(d), problem(d).startsWith("The first part (data.7z.001) is damaged"))
        }
    }

    @Test fun theListOfFilesCanBeginBeforeTheLastPart() {
        for (switches in listOf(emptyArray(), arrayOf("-ppw", "-mhe=on"))) for (gone in listOf(true, false)) {      // no password helps here either
            val (d, each) = splitLate(*switches)
            if (gone) part(d, 3).delete() else cut(part(d, 3), each - 10)
            assertEquals("Part data.7z.003 is ${if (gone) "missing" else "cut short"}. It holds the list of files, so nothing can be extracted without it", problem(d))
        }
        val (d, each) = splitLate(); cut(part(d, 2), each - 10)         // a gap before it is no problem
        val a = lab.find(d).single(); assertEquals("", a.problem); assertEquals(listOf("a.bin"), extract(a).damaged)
    }

    @Test fun aDamagedListOfFilesNamesItsParts() {
        val (d, each) = splitLate(); val lead = (wholeSize(FileSource(part(d, 1))) - 2 * each).toInt()      // where part 3 ends, and 16 bytes
        flip(part(d, 3), lead - 16 - 60)
        assertEquals("The list of files is damaged. It is in data.7z.003: download that one again", problem(d))
        val (e, _) = splitLate(); flip(part(e, 4), 8)                                                       // what leads to it lies in both
        assertEquals("The list of files is damaged. It is in data.7z.003 and data.7z.004: download them again", problem(e))
        val one = lab.archive(lab.six, "data.7z"); flip(File(one, "data.7z"), File(one, "data.7z").length().toInt() - 5)
        assertEquals("The list of files in this archive is damaged. Download it again", problem(one))
    }

    // ---- damage, or a wrong password?
    private val film = mapOf("film.mp4" to lab().noise(90_000))
    private fun lab() = Lab(File("."))
    private fun locked(level: String, hurt: Boolean, more: Map<String, ByteArray> = emptyMap()) =
        lab.archive(film + more, "data.7z", "-v30000b", "-pgood", level).also { if (hurt) flip(part(it, 2), 9000, 40) }

    @Test fun aDamagedPartIsNotTakenForAWrongPassword() {
        for (quick in listOf(64L shl 20, 10L)) {        // tried beforehand, or judged by the files
            val r = extract(lab.find(locked("-mx=1", hurt = true)).single(), "good", quick)
            assertEquals(Result.PARTIAL, r.result); assertEquals(listOf("film.mp4"), r.damaged); assertEquals(listOf("good"), lab.known)
            val got = content().getValue("film.mp4"); assertTrue(got.indices.count { got[it] == film.getValue("film.mp4")[it] } > 89_000)
            wipe(File(out, "data")); lab.known.clear(); lab.unfinished.clear()
        }
    }

    @Test fun aWrongPasswordStillWritesNothing() {
        // an empty file and one without a password always come out whole: they prove nothing
        for (level in listOf("-mx=0", "-mx=1")) for (hurt in listOf(true, false)) for (quick in listOf(64L shl 20, 10L)) for (more in listOf(emptyMap(), mapOf("empty.txt" to ByteArray(0)))) {
            val r = extract(lab.find(locked(level, hurt, more)).single(), "bad", quick)
            assertEquals(Result.FAIL, r.result); assertEquals(WRONG_PASSWORD, r.message)
            assertEquals(emptyList<String>(), out.list()!!.toList()); assertEquals(emptyList<String>(), lab.known)
        }
    }

    @Test fun progressOnTheWayProvesThePasswordOnlyWhereItCan() {
        fun huge(method: String) = Archive("data.7z", listOf(Part("data.7z", 100, FileSource(File(lab.folder(), "data.7z").apply { writeBytes(ByteArray(100)) }))), "7z", locked = true,
            entries = listOf(Entry("film.mp4", 4L shl 30, locked = true, block = "0", packed = 100, telling = TELLING.containsMatchIn(method))))
        fun come(method: String, says: String) = extract(huge(method), "good", seven = lab.fake("[ \"\$1\" = x ] && { mkdir -p \"$out/data\"; echo x > \"$out/data/film.mp4\"; }; printf '$says'; exit 2"))
        val failed = "ERROR: Data Error in encrypted file. Wrong password? : film.mp4\\n"
        assertEquals(Result.PARTIAL, come("LZMA2:24 7zAES:19", "  0%% 1 Open\\b\\b 40%% 1 - film.mp4\\n$failed").result)
        for ((method, says) in listOf("Copy 7zAES:19" to " 40%% 1 - film.mp4\\n$failed", "PPMD:o6 7zAES:19" to " 40%% 1 - film.mp4\\n$failed",
                "LZMA2:24 7zAES:19" to "  0%% 1 Open\\n$failed 100%% 1\\b\\b", "LZMA2:24 7zAES:19" to "  0%% 1 Open\\n$failed 40%% 1\\b\\b"))
            assertEquals("$method $says", WRONG_PASSWORD, come(method, says).message)
    }

    // ---- how sure is it?
    private val text = (0..3).associate { "$it.txt" to "line $it of a text\n".repeat(400).toByteArray() + lab().noise(4000, it) }

    @Test fun aPartThatMustBeTheDamagedOneIsSure() {
        val d = lab.archive(lab.six, "data.7z", "-v4k"); flip(part(d, 3), 1000, 8)
        extract(lab.find(d).single()).let { assertEquals(listOf("data.7z.003"), it.suspects); assertFalse(it.unsure) }
    }

    @Test fun ifAnyPartCanBeTheDamagedOneItSaysSo() {
        val d = lab.archive(text, "data.7z", "-v4k", "-mx=5", "-ms=on"); val sums = lab.picked(d).joinToString("") { "${checksum(it, "SHA-256")}  ${it.name}\n" }
        flip(part(d, 2), 1000, 8)
        extract(lab.find(d).single()).let { assertEquals((1..4).map { n -> "data.7z.00$n" }, it.suspects); assertTrue(it.unsure) }
        assertEquals(List(4) { State.DOUBTFUL } + State.THERE, pieces(lab.find(d).single(), (1..4).map { "data.7z.00$it" }, unsure = true).map { it.state })
        File(d, "data.7z.sha256").writeText(sums)               // a checksum file makes it sure
        extract(lab.find(d).single()).let { assertEquals(listOf("data.7z.002"), it.suspects); assertFalse(it.unsure) }
    }

    // ---- damage around the files
    @Test fun aDamagedBlockIsNotCountedAsAFile() {
        val a = lab.find(lab.archive(lab.six, "data.7z", "-v4k")).single()
        val says = { text: String -> lab.fake("[ \"\$1\" = x ] || exec \"\$real\" \"\$@\"; mkdir -p \"$out/data\"; echo x > \"$out/data/f2.bin\"; printf '$text'; exit 2") }
        extract(a, seven = says("ERROR: CRC Failed : f2.bin\\nERROR: Data Error : #1\\n")).let { assertEquals(Result.PARTIAL, it.result); assertEquals(listOf("f2.bin"), it.damaged); assertEquals(5, it.saved) }
        val b = lab.find(lab.archive(mapOf("#1" to lab.noise(90), "b.bin" to lab.noise(90)), "data.7z")).single()       // here it is one
        extract(b, seven = says("ERROR: CRC Failed : #1\\n")).let { assertEquals(Result.PARTIAL, it.result); assertEquals(listOf("#1"), it.damaged) }
    }

    @Test fun damageThatCostsNoFileIsNoFailureButKeepsTheArchive() {
        val d = lab.archive(mapOf("a.txt" to "some words of a text ".repeat(300).toByteArray()), "data.7z", "-m0=lzma2", "-mx=5")
        val head = File(d, "data.7z").readBytes(); val packed = lab.find(d).single().entries.single().packed.toInt()
        flip(File(d, "data.7z"), 32 + packed - 1); assertTrue(head.size > 32 + packed)      // the last packed byte only says that nothing follows
        extract(lab.find(d).single()).let {
            assertEquals(Result.OK, it.result); assertEquals("The archive is damaged, although every file came out whole", it.message); assertEquals(6300, content().getValue("a.txt").size)
        }
        val r = lab.extract(lab.find(d), to = PathFolder(out), delete = true).single()
        assertFalse(r.deleted); assertTrue(File(d, "data.7z").exists()); assertEquals("The archive was kept: it is damaged, although every file came out whole", r.message)
    }

    @Test fun anEncryptedFileNeedsALittleMoreThanItsOwnBytes() {
        fun lies(before: Long, size: Long, locked: Boolean) = places(Archive("x", emptyList(), locked = locked, entries = listOf(
            Entry("first", before, locked = locked, block = "0", packed = 9000, stored = true), Entry("file", size, locked = locked, block = "0", stored = true)))).getValue("file").let { it.start - 32 to it.end - 32 }
        assertEquals(1000L to 1500L, lies(1000, 500, false))
        assertEquals(976L to 1504L, lies(1000, 500, true)); assertEquals(0L to 32L, lies(5, 16, true)); assertEquals(1008L to 2048L, lies(1024, 1024, true))
    }

    // ---- damage at random
    @Test fun noDamageGoesUnnoticedAndNothingWholeIsLost() {
        val from = System.getenv("RANDOM_FROM")?.toInt() ?: 0
        for (seed in from until from + (System.getenv("RANDOM_COUNT")?.toInt() ?: 60)) try { random(seed) } catch (e: Throwable) { throw AssertionError("seed $seed: ${e.message}", e) }
    }

    private fun random(seed: Int) {
        val r = Random(seed * 7919L); fun <T> pick(vararg of: T) = of[r.nextInt(of.size)]
        val files = (0..r.nextInt(8)).associate { i ->
            "${pick("", "", "sub/", "sub/ভাষা/")}$i ${pick("Lesson", "über", "ভাই", "it's", "100%", "-dash", "#1")}.bin" to
                if (r.nextInt(10) < 7) lab.noise(pick(0, 1 + r.nextInt(90), 100 + r.nextInt(9000), 3000 + r.nextInt(37_000)), seed + i)
                else "the same words again and again".repeat(1 + r.nextInt(900)).toByteArray()
        } + ("last.bin" to lab.noise(500, seed))
        val password = pick("", "", "geheim ভ")
        val size = maxOf(600, files.values.sumOf { it.size } / (2 + r.nextInt(8)))
        val switches = listOf("-v${size}b", pick("-ms=off", "-ms=on"), pick("-mx=0", "-mx=1")) +
            if (password.isEmpty()) emptyList() else listOf("-p$password", pick("-mhe=on", "-mhe=off"))
        val d = lab.archive(files, "data.7z", *switches.toTypedArray())
        val names = d.list()!!.sorted(); val hurt = hashMapOf<String, String>()
        // what leads to the list of files proves which part is the last one, if all of it lies there
        val proof = File(d, names.last()).length() >= ByteBuffer.wrap(File(d, names[0]).readBytes()).order(ByteOrder.LITTLE_ENDIAN).getLong(20)
        for (name in names.shuffled(r).take(minOf(names.size - 1, pick(0, 1, 1, 2)))) {
            val at = File(d, name); val length = at.length().toInt()
            hurt[name] = pick("missing", if (proof) "cut short" else "damaged", "damaged")
            when (hurt[name]) { "missing" -> at.delete(); "cut short" -> cut(at, r.nextInt(length)); else -> flip(at, r.nextInt(length), pick(1, 200)) }
        }
        val before = d.listFiles()!!.associate { it.name to CRC32().apply { update(it.readBytes()) }.value }
        val a = lab.find(d, password = password).single(); val all = "$switches $hurt ${a.problem}"
        if (a.problem.isNotEmpty()) {           // then the parts it names are really hurt
            assertTrue(all, Regex("data\\.7z\\.\\d+").findAll(a.problem).any { it.value in hurt } || a.problem.startsWith("Only this one part is here") && before.size == 1)
            return
        }
        val o = extract(a, password, quick = pick(64L shl 20, 10L)); val got = if (o.folder == null) emptyMap() else content(o.folder)
        val whole = files.keys.filter { got[it]?.contentEquals(files.getValue(it)) == true }.toSet()
        assertTrue(all, files.keys.containsAll(got.keys)); assertTrue(all, File(out, "").list()!!.all { it == o.folder })
        if (o.result == Result.FAIL) assertTrue("$all ${o.message} $whole", hurt.isNotEmpty() && whole.isEmpty())
        else {
            assertEquals(all, files.keys - whole, o.damaged.toSet()); assertEquals(all, if (o.damaged.isEmpty()) Result.OK else Result.PARTIAL, o.result)
            assertEquals(all, hurt.filterValues { it != "damaged" }.keys, a.gaps.map { it.name }.toSet())
            assertTrue(all, o.damaged.isEmpty() || o.unsure || hurt.keys.containsAll(o.suspects))
        }
        assertEquals(all, before, d.listFiles()!!.associate { it.name to CRC32().apply { update(it.readBytes()) }.value })
        out.listFiles()!!.forEach(::wipe); lab.known.clear(); lab.unfinished.clear()
        d.parentFile!!.listFiles()!!.filter { it != out }.forEach(::wipe)
    }
}
