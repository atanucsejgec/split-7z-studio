package com.crontel.split7zstudio

import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** The whole job of extracting, with real archives. */
class ExtractTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var lab: Lab
    private lateinit var out: File
    @Before fun setUp() { lab = Lab(tmp.root); out = lab.folder("out") }

    private fun parts(vararg more: String, files: Map<String, ByteArray> = lab.six) =
        lab.archive(files, "data.7z", "-v5k", *more)
    private fun content(folder: String? = "data") = lab.tree(File(out, folder!!)).mapValues { it.value.toList() }
    private fun same(files: Map<String, ByteArray>, folder: String = "data") =
        assertEquals(files.mapValues { it.value.toList() }, content(folder))
    private fun nothingLeft() = assertEquals(emptyList<String>(), lab.work.list().orEmpty().toList())

    @Test fun everyFileComesOut() {
        val r = lab.extract(lab.find(parts())).single()
        assertEquals(Result.OK, r.result); assertEquals("data", r.folder); same(lab.six); nothingLeft()
        assertEquals(1f, lab.steps.last().share); assertTrue(lab.steps.zipWithNext().all { (a, b) -> a.share <= b.share })
    }

    @Test fun partsThatCanBeReadInPlaceAreNotCopied() {
        val files = parts().listFiles()!!.sortedBy { it.name }.map { Picked(it, direct = true) }
        val r = lab.extract(archivesIn(files).map { lab.look(it) }).single()
        assertEquals(Result.OK, r.result); same(lab.six)
        assertTrue(files.sumOf { it.read }.toString(), files.sumOf { it.read } < 200)
    }

    @Test fun aFolderThatOnlyAndroidCanWriteTo() {
        val r = lab.extract(lab.find(parts()), to = HandedFolder(out)).single()
        assertEquals(Result.OK, r.result); same(lab.six); nothingLeft()
    }

    @Test fun foldersEmptyOnesTooAndOddNames() {
        val odd = mapOf("a/b/deep.txt" to "1".toByteArray(), "100% cotton.txt" to "2".toByteArray(), "-x.txt" to "3".toByteArray(),
            "@list.txt" to "4".toByteArray(), "ছবি/über 🎉.jpg" to "5".toByteArray(), "a [1].txt" to "6".toByteArray(), "q?.txt" to "7".toByteArray())
        val src = lab.files(odd); File(src, "empty").mkdir()
        val d = lab.folder(); lab.program(src, "a", File(d, "data.7z").path, ".", "-v100b")
        for ((i, to) in listOf(PathFolder(out), HandedFolder(out)).withIndex()) {
            assertEquals(Result.OK, lab.extract(lab.find(d), to = to).single().result)
            val name = if (i == 0) "data" else "data (2)"
            same(odd, name); assertTrue(File(out, "$name/empty").isDirectory)
        }
    }

    // ---- passwords
    @Test fun theRightPassword() {
        for (hide in listOf("-mhe=off", "-mhe=on")) {
            assertEquals(hide, Result.OK, lab.extract(lab.find(parts("-ppässwörd ৳", hide)), "pässwörd ৳").single().result)
            lab.known.clear()
        }
        same(lab.six); same(lab.six, "data (2)")
    }

    @Test fun aWrongPasswordIsNoticedBeforeAnythingIsCopiedOrWritten() {
        val big = (1..20).associate { "f$it.bin" to lab.noise(200_000, it) }
        for (hide in listOf("-mhe=off", "-mhe=on")) for (password in listOf("wrong", "")) {
            val files = lab.picked(lab.archive(big, "data.7z", "-v500k", "-psecret", "-ms=off", hide))
            val r = lab.extract(archivesIn(files).map { lab.look(it) }, password).single()
            assertEquals(if (password.isEmpty()) "It needs a password" else WRONG_PASSWORD, r.message); assertEquals(Result.FAIL, r.result)
            assertEquals(emptyList<String>(), out.list()!!.toList()); nothingLeft()
            assertTrue("read ${files.sumOf { it.read }}", files.sumOf { it.read } < 900_000)
        }
    }

    @Test fun aPasswordThatWasRightIsTriedOnTheNextArchive() {
        val a = lab.find(lab.archive(lab.six, "one.7z", "-v5k", "-pfirst")) + lab.find(lab.archive(lab.six, "two.7z", "-v5k", "-psecond", "-mhe=on"))
        assertEquals(listOf(Result.OK, Result.FAIL), lab.extract(a, "first").map { it.result })
        assertEquals(listOf(Result.OK, Result.OK), lab.extract(a, "second").map { it.result })
    }

    @Test fun aPasswordThatTakesTooLongToCheckIsJudgedByTheFiles() {
        for (to in listOf(PathFolder(out), HandedFolder(out))) {
            val a = lab.find(parts("-psecret", files = mapOf("a/film.mp4" to lab.noise(20_000), "b.bin" to lab.noise(9000, 2))))
            val wrong = lab.extract(a, "wrong", to, quick = 10).single()
            assertEquals(Result.FAIL, wrong.result); assertEquals(WRONG_PASSWORD, wrong.message)
            assertEquals(emptyList<String>(), out.list()!!.toList()); assertEquals(emptyList<String>(), lab.known); nothingLeft()
            assertEquals(Result.OK, lab.extract(a, "secret", to, quick = 10).single().result); assertEquals(listOf("secret"), lab.known)
            assertEquals(setOf("a/film.mp4", "b.bin"), content().keys)
            wipe(File(out, "data")); lab.known.clear(); lab.unfinished.clear()
        }
    }

    @Test fun thePasswordIsNotOnTheCommandLine() {
        val seven = lab.fake("echo \"\$@\" >> \"\$root/args\"; exec \"\$real\" \"\$@\"")
        assertEquals(Result.OK, lab.extract(lab.find(parts("-psecret")), "secret", seven = seven).single().result)
        val args = File(tmp.root, "args").readText()
        assertTrue(args.isNotEmpty()); assertFalse(args, "secret" in args)
    }

    // ---- rescue
    @Test fun aMissingPartCostsOnlyItsOwnFiles() {
        for (to in listOf(PathFolder(out), HandedFolder(out))) {
            val d = parts(); File(d, "data.7z.002").delete()
            val r = lab.extract(lab.find(d), to = to).single()
            assertEquals(Result.PARTIAL, r.result); assertEquals("3 of 6 files saved, 3 damaged", r.message)
            assertEquals(listOf("f2.bin", "f3.bin", "f4.bin"), r.damaged)
            val got = content(r.folder)
            for (n in listOf(1, 5, 6)) assertEquals(lab.six["f$n.bin"]!!.toList(), got["f$n.bin"])
            assertTrue("f2.bin" in File(out, "${r.folder}/$REPORT").readText())
            assertEquals(listOf("data.7z.001", "data.7z.003", "data.7z.004"), d.list()!!.sorted())
            assertEquals(emptyList<String>(), r.suspects)      // the missing part explains it all
        }
    }

    @Test fun aPartThatIsCutShortCostsOnlyWhatIsGone() {
        for (direct in listOf(false, true)) {
            val d = parts(); File(d, "data.7z.002").apply { writeBytes(readBytes().copyOf(4000)) }
            val files = d.listFiles()!!.sortedBy { it.name }.map { Picked(it, direct) }
            val r = lab.extract(archivesIn(files).map { lab.look(it) }).single()
            assertEquals("direct=$direct", listOf("f4.bin"), r.damaged); assertEquals(5, r.saved)
        }
    }

    @Test fun aRescueOfManyFiles() {
        val many = (1..300).associate { "file number $it.bin" to lab.noise(1000, it) }
        val d = lab.archive(many, "data.7z", "-ms=off", "-v30k"); for (n in listOf(4, 5, 7)) File(d, "data.7z.00$n").delete()
        val r = lab.extract(lab.find(d)).single()
        assertEquals(Result.PARTIAL, r.result); assertTrue(r.saved in 205..212); assertEquals(300, r.saved + r.damaged.size)
        val got = content(); for (n in many.keys - r.damaged.toSet()) assertEquals(many[n]!!.toList(), got[n])
    }

    @Test fun aDamagedPartIsNamed() {
        val d = parts(); File(d, "data.7z.003").apply { writeBytes(readBytes().also { it[2500] = (it[2500] + 1).toByte() }) }
        val r = lab.extract(lab.find(d)).single()
        assertEquals(Result.PARTIAL, r.result); assertEquals(listOf("f5.bin"), r.damaged); assertEquals(listOf("data.7z.003"), r.suspects)
    }

    @Test fun aChecksumFileKnowsTheDamagedPartExactly() {
        val d = lab.archive(mapOf("one big file.bin" to lab.noise(18000)), "data.7z", "-v5k")
        File(d, "data.7z.sha256").writeText(lab.picked(d).joinToString("") { "${checksum(it, "SHA-256")}  ${it.name}\n" })
        File(d, "data.7z.003").apply { writeBytes(readBytes().also { it[9] = (it[9] + 1).toByte() }) }
        val r = lab.extract(lab.find(d)).single()
        assertEquals(listOf("data.7z.003"), r.suspects)
        assertEquals(Result.PARTIAL, r.result); assertEquals("0 of 1 files saved, 1 damaged", r.message)
    }

    @Test fun whatCannotBeExtractedIsSkippedWithTheReason() {
        val d = parts(); File(d, "data.7z.004").delete()
        val r = lab.extract(lab.find(d) + lab.find(lab.archive(lab.six, "good.7z", "-v5k")))
        assertEquals(listOf(Result.SKIP, Result.OK), r.map { it.result }); assertTrue(r[0].message.startsWith("The last part"))
    }

    // ---- other kinds
    @Test fun zipArchivesWholeAndInParts() {
        for (more in listOf(emptyArray(), arrayOf("-v5k"))) {
            val r = lab.extract(lab.find(lab.archive(lab.six, "data.zip", "-tzip", *more), picked = true)).single()
            assertEquals(Result.OK, r.result); same(lab.six, r.folder!!)
        }
        val d = lab.folder(); lab.program(lab.files(mapOf("notes.txt" to "hello".toByteArray())), "a", "-tgzip", File(d, "notes.txt.gz").path, "notes.txt")
        assertEquals(setOf("notes.txt"), lab.extract(lab.find(d, picked = true)).single().folder.let { content(it).keys })
    }

    @Test fun linksInAnArchiveLeadNowhereElse() {
        val secret = lab.files(mapOf("secret.txt" to "private".toByteArray())); val src = lab.files(mapOf("real.txt" to "real".toByteArray(), "sub/x.txt" to "x".toByteArray()))
        lab.link(File("real.txt"), File(src, "inside.txt")); lab.link(File("sub"), File(src, "folder link"))
        val d = lab.folder(); lab.program(src, "a", "-snl", File(d, "data.7z").path, ".")
        val r = lab.extract(lab.find(d), to = HandedFolder(out)).single()
        assertEquals(Result.OK, r.result); assertEquals(mapOf("real.txt" to "real", "inside.txt" to "real", "sub/x.txt" to "x"), lab.tree(File(out, "data")).mapValues { String(it.value) })
        // a link that leads out of the folder is neither followed nor saved, and wiping leaves its target alone
        val from = lab.files(mapOf("a.txt" to "a".toByteArray())); lab.link(secret, File(from, "out")); lab.link(File(secret, "secret.txt"), File(from, "out.txt"))
        moveInto(from, HandedFolder(lab.folder("into")), Existing.NEW, { false }) { _, _ -> }
        assertEquals(listOf("a.txt"), File(tmp.root, "into").list()!!.toList()); assertEquals("private", File(secret, "secret.txt").readText())
        lab.link(secret, File(from, "again")); wipe(from); assertTrue(File(secret, "secret.txt").exists()); assertFalse(from.exists())
    }

    // ---- an archive that holds one folder with its own name
    private val wrapped = mapOf("data/a.txt" to "a".toByteArray(), "data/sub/b.txt" to "b".toByteArray(), "data/data/c.txt" to "c".toByteArray())
    private val flat = wrapped.mapKeys { it.key.removePrefix("data/") }
    private fun kinds() = listOf(PathFolder(out), PathFolder(out, shared = true), HandedFolder(out))

    @Test fun aFolderIsNotPutIntoAnotherOneOfTheSameName() {
        val d = lab.archive(wrapped)
        for (to in kinds()) {
            for (name in listOf("data", "data (2)", "data (3)")) {
                val r = lab.extract(lab.find(d), to = to).single()
                assertEquals(Result.OK, r.result); assertEquals(name, r.folder); same(flat, name); nothingLeft()
            }
            assertEquals(setOf("data", "data (2)", "data (3)"), out.list()!!.toSet()); out.listFiles()!!.forEach(::wipe)
        }
        // straight to its place: so 7-Zip itself sees which files are there already
        lab.extract(lab.find(d), to = PathFolder(out), seven = lab.fake("echo \"\$@\" >> \"\$root/args\"; exec \"\$real\" \"\$@\""))
        assertTrue("-o$out " in File(lab.root, "args").readLines().last { it.startsWith("x ") })
    }

    @Test fun replaceAndSkipFindTheFilesOfSuchAFolder() {
        val d = lab.archive(wrapped)
        for (to in kinds()) for ((existing, a) in listOf(Existing.REPLACE to "a", Existing.SKIP to "old")) {
            lab.files(mapOf("data/a.txt" to "old".toByteArray(), "data/mine.txt" to "mine".toByteArray()), out)
            assertEquals(Result.OK, lab.extract(lab.find(d), to = to, existing = existing).single().result)
            same(flat + mapOf("a.txt" to a.toByteArray(), "mine.txt" to "mine".toByteArray())); wipe(File(out, "data"))
        }
    }

    @Test fun replaceAndSkipInTheNextFolderIfAFileIsInTheWay() {
        val d = lab.archive(wrapped)
        for (to in kinds()) for ((existing, a) in listOf(Existing.REPLACE to "a", Existing.SKIP to "old")) {
            lab.files(mapOf("data" to "a file".toByteArray(), "data (2)/a.txt" to "old".toByteArray()), out)
            assertEquals("data (2)", lab.extract(lab.find(d), to = to, existing = existing).single().folder)
            same(flat + ("a.txt" to a.toByteArray()), "data (2)"); assertEquals("a file", File(out, "data").readText()); wipe(File(out, "data (2)"))
        }
    }

    @Test fun theNameOfTheFolderCountsAndNotHowItIsWritten() {
        val d = lab.archive(mapOf("Data/a.txt" to "a".toByteArray()))
        for (to in kinds()) { assertEquals("Data", lab.extract(lab.find(d), to = to).single().folder); assertEquals(setOf("a.txt"), content("Data").keys); wipe(File(out, "Data")) }
    }

    @Test fun aFolderThatIsNotAloneStaysAsItIs() {
        for (more in listOf("readme.txt", "database/x.txt", "data.txt")) {
            val d = lab.archive(wrapped + (more to "r".toByteArray()))
            for (to in kinds()) { lab.extract(lab.find(d), to = to); same(wrapped + (more to "r".toByteArray())); wipe(File(out, "data")) }
        }
    }

    @Test fun theReportLiesInSuchAFolderAndNamesTheFilesAsTheyAreThere() {
        val d = parts(files = lab.six.mapKeys { "data/${it.key}" }); File(d, "data.7z.002").delete()
        for (to in kinds()) for (name in listOf("data", "data (2)")) {
            File(out, "data").takeIf { name != "data" }?.let { lab.unfinished.clear() }
            assertEquals(name, lab.extract(lab.find(d), to = to).single().folder)
            assertEquals(lab.six.keys + REPORT, content(name).keys); assertTrue(File(out, "$name/$REPORT").readText().contains("\n\nf2.bin\nf3.bin\nf4.bin\n"))
            if (name != "data") { out.listFiles()!!.forEach(::wipe); lab.unfinished.clear() }
        }
    }

    @Test(timeout = 20_000) fun stoppingRemovesNothingNextToSuchAFolder() {
        val files = lab.six.mapKeys { "data/${it.key}" }; val d = parts(files = files)
        lab.files(mapOf("other/x.txt" to "x".toByteArray()), out); File(out, "empty").mkdir(); File(out, "other/empty").mkdir()
        val seven = lab.fake("""
            if [ "${'$'}1" = x ]; then for a in "${'$'}@"; do case "${'$'}a" in -o*) o="${'$'}{a#-o}/data";; esac; done
              mkdir -p "${'$'}o"; head -c 100 /dev/zero > "${'$'}o/f2.bin"; printf ' 20%% 1 - now.bin'; exec sleep 30; fi; exec "${'$'}real" "${'$'}@"""")
        val r = lab.extract(lab.find(d), seven = seven) { if (it.doing == "now.bin") seven.stop() }.single()
        assertEquals(Result.STOPPED, r.result); assertEquals(setOf("empty", "other"), out.list()!!.toSet()); assertTrue(File(out, "other/empty").isDirectory)
        for (hide in listOf("-mhe=off", "-mhe=on")) {       // nor does a wrong password
            lab.extract(lab.find(lab.archive(files, "data.7z", "-psecret", hide)), "wrong", quick = 10)
            assertEquals(setOf("empty", "other"), out.list()!!.toSet()); assertTrue(File(out, "other/empty").isDirectory)
        }
    }

    // ---- what a folder can hold
    @Test fun aTargetThatIsNotThereYetIsMade() {
        assertEquals(Result.OK, lab.extract(lab.find(parts()), to = PathFolder(File(out, "new/results"))).single().result); same(lab.six, "new/results/data")
    }

    @Test fun namesThatThePhonesStorageRefusesAreChanged() {
        val text = { t: String -> t.toByteArray() }
        val src = lab.files(mapOf("what? yes: 10.txt" to text("1"), "a:b.txt" to text("2"), "a?b.txt" to text("3"), "README" to text("4"), "readme" to text("5"),
            "d:1/x|y.txt" to text("6"), "plain.txt" to text("7")))
        lab.link(File("plain.txt"), File(src, "link.txt")); val d = lab.folder(); lab.program(src, "a", "-snl", File(d, "data.7z").path, ".")
        val r = lab.extract(lab.find(d), to = PathFolder(out, shared = true)).single(); assertEquals(Result.OK, r.result); nothingLeft()
        assertEquals(setOf("what_ yes_ 10.txt", "a_b.txt", "a_b (2).txt", "README", "readme (2)", "d_1/x_y.txt", "plain.txt", "link.txt"), content().keys)
        assertEquals(setOf("2", "3"), listOf("a_b.txt", "a_b (2).txt").map { String(lab.tree(File(out, "data")).getValue(it)) }.toSet())
    }

    @Test fun oneSuchFileIsEnough() {
        val text = "x".toByteArray()
        val cases = listOf(lab.files(mapOf("a?.txt" to text)) to setOf("a_.txt"), lab.files(mapOf("A.txt" to text, "a.txt" to text)) to setOf("A.txt", "a (2).txt"),
            lab.files(mapOf("a.txt" to text)).also { lab.link(File("a.txt"), File(it, "b.txt")) } to setOf("a.txt", "b.txt"))
        for ((src, names) in cases) {
            val d = lab.folder(); lab.program(src, "a", "-snl", File(d, "data.7z").path, ".")
            assertEquals(Result.OK, lab.extract(lab.find(d), to = PathFolder(out, shared = true)).single().result)
            assertEquals(names, content().keys); assertTrue(names.none { isLink(File(out, "data/$it")) }); wipe(File(out, "data"))
        }
    }

    @Test fun aLinkBecomesACopyOfItsFileWhereverTheTwoAre() {
        val src = lab.files(mapOf("m/middle.txt" to "m".toByteArray(), "b/other.txt" to "o".toByteArray()))
        for (n in listOf("a.txt", "z.txt")) lab.link(File("middle.txt"), File(src, "m/$n"))
        for (d in listOf("a", "z")) { File(src, d).mkdir(); lab.link(File("../m/middle.txt"), File(src, "$d/far.txt")) }
        lab.link(File("../z/far.txt"), File(src, "a/chain.txt"))       // a link to a link
        lab.link(File("m"), File(src, "folder")); lab.link(File("nowhere"), File(src, "dead"))
        val d = lab.folder(); lab.program(src, "a", "-snl", File(d, "data.7z").path, ".")
        val r = lab.extract(lab.find(d), to = HandedFolder(out)).single()
        assertEquals(r.message, Result.OK, r.result); assertEquals(2, r.lost)
        assertEquals(setOf("m/a.txt", "m/middle.txt", "m/z.txt", "a/far.txt", "a/chain.txt", "z/far.txt", "b/other.txt"), content().keys)
        for (n in listOf("m/a.txt", "m/z.txt", "a/far.txt", "a/chain.txt", "z/far.txt")) assertEquals(n, "m", File(out, "data/$n").readText())
    }

    @Test fun anArchiveWithALinkThatWasLeftOutIsKept() {
        val src = lab.files(mapOf("a.txt" to "a".toByteArray(), "b/c.txt" to "c".toByteArray()))
        for ((target, stays) in listOf("../gone.txt" to true, "../a.txt" to false)) {
            File(src, "b/link").delete(); lab.link(File(target), File(src, "b/link"))
            val d = lab.folder(); lab.program(src, "a", "-snl", File(d, "data.7z").path, ".")
            val r = lab.extract(archivesIn(listOf(FileSource(File(d, "data.7z")))).map { lab.look(it) }, to = PathFolder(out), delete = true).single()
            assertEquals(Result.OK, r.result); assertEquals(!stays, r.deleted); assertEquals(stays, File(d, "data.7z").exists())
        }
    }

    @Test fun onTheSameDiskAFileIsOnlyRenamed() {
        val from = lab.files(mapOf("big.bin" to lab.noise(1 shl 20)))
        val told = mutableListOf<Long>()
        moveInto(from, PathFolder(out), Existing.NEW, { false }) { _, n -> told += n }
        assertEquals(listOf(1L shl 20), told); assertEquals(setOf("big.bin"), lab.tree(out).keys)
    }

    @Test fun aCraftedLinkTouchesNothingOutsideTheFolder() {
        val d = lab.archive(mapOf("a.txt" to "from the archive".toByteArray()))
        for (to in kinds()) {
            // 7-Zip names these links as they are called in the archive, and not where it would have put them
            val seven = lab.fake("""if [ "${'$'}1" = x ]; then "${'$'}real" "${'$'}@"; for at in ../mine.txt x/../../mine.txt ../../out/mine.txt ../../mine.txt; do echo "ERROR: Dangerous link path was ignored : ${'$'}at : a.txt"; done; exit 2; fi; exec "${'$'}real" "${'$'}@"""")
            val others = listOf(File(out, "mine.txt"), File(lab.root, "mine.txt"), File(lab.work, "mine.txt"))
            for (f in others) { f.parentFile!!.mkdirs(); f.writeText("my own") }
            val r = lab.extract(lab.find(d), to = to, seven = seven).single()
            assertEquals(r.message, Result.OK, r.result); assertEquals("from the archive", File(out, "${r.folder}/a.txt").readText())
            for (f in others) assertEquals(f.path, "my own", if (f.exists()) f.readText() else "gone")
            assertEquals(4, r.lost)
            wipe(File(out, r.folder!!))
        }
    }

    @Test fun aRefusedLinkDoesNotHideRealDamage() {
        val src = lab.files(lab.six.mapKeys { "b/${it.key}" }); File(src, "a").mkdir(); lab.link(File("../b/f1.bin"), File(src, "a/link.bin"))
        val d = lab.folder(); lab.program(src, "a", "-snl", "-mx=0", "-v5k", File(d, "data.7z").path, "."); File(d, "data.7z.002").delete()
        val r = lab.extract(lab.find(d), to = HandedFolder(out)).single()
        assertEquals(Result.PARTIAL, r.result); assertEquals(listOf("b/f2.bin", "b/f3.bin", "b/f4.bin"), r.damaged)
        assertEquals(lab.six["f1.bin"]!!.toList(), content()["a/link.bin"])
    }

    @Test fun ordinaryNamesAreWrittenStraightToTheStorage() {
        lab.extract(lab.find(parts()), to = PathFolder(out, shared = true)); assertTrue(lab.steps.none { it.saving }); same(lab.six)
    }

    @Test fun aFolderIsNeverReplacedByAFileOrTheOtherWayRound() {
        val d = lab.archive(mapOf("notes" to "new".toByteArray(), "photos/a.jpg" to "a".toByteArray()))
        for (to in listOf(PathFolder(out), HandedFolder(out))) {
            File(out, "data/notes").mkdirs(); File(out, "data/notes/mine.txt").writeText("mine"); File(out, "data/photos").writeText("a file")
            val r = lab.extract(lab.find(d), to = to, existing = Existing.REPLACE).single()
            assertEquals("mine", File(out, "data/notes/mine.txt").readText()); assertEquals("a file", File(out, "data/photos").readText())
            if (to is HandedFolder) { assertEquals(Result.OK, r.result); assertEquals("new", File(out, "data/notes (2)").readText()); assertEquals("a", File(out, "data/photos (2)/a.jpg").readText()) }
            wipe(File(out, "data")); lab.unfinished.clear()
        }
    }

    // ---- which files
    @Test fun onlyTheChosenFilesAndOnlyTheirPartsAreRead() {
        val big = (1..20).associate { "f$it.bin" to lab.noise(200_000, it) }
        for (solid in listOf("-ms=off", "-ms=on")) {
            val files = lab.picked(lab.archive(big, "data.7z", "-v500k", solid))
            val r = lab.extract(archivesIn(files).map { lab.look(it) }, chosen = setOf("f3.bin", "f4.bin")).single()
            assertEquals(Result.OK, r.result); assertEquals(setOf("f3.bin", "f4.bin"), content(r.folder).keys)
            assertEquals(big["f4.bin"]!!.toList(), content(r.folder)["f4.bin"])
            if (solid == "-ms=off") assertTrue(files.sumOf { it.read }.toString(), files.sumOf { it.read } < 500_000)
        }
    }

    @Test fun nothingIsReadTwice() {
        val a = lab.find(parts("-psecret", "-mhe=on"), password = "secret").single(); val sources = a.parts.map { it.source as Picked }
        for (s in sources) s.read = 0
        assertEquals(Result.OK, lab.extract(listOf(a), "secret").single().result)
        assertEquals(a.size, sources.sumOf { it.read.toLong() })
    }

    @Test fun aChosenNameWithAWildcardMeansOnlyItself() {
        val a = lab.find(parts(files = mapOf("a?.txt" to "1".toByteArray(), "ab.txt" to "2".toByteArray(), "big" to lab.noise(9000))))
        assertEquals(Result.OK, lab.extract(a, chosen = setOf("a?.txt")).single().result); assertEquals(setOf("a?.txt"), content().keys)
    }

    @Test fun testingWritesNothing() {
        val r = lab.extract(lab.find(parts()), to = null).single()
        assertEquals(Result.OK, r.result); assertEquals(emptyList<String>(), out.list()!!.toList()); nothingLeft()
        val d = parts(); File(d, "data.7z.002").delete()
        assertEquals("3 of 6 files without errors, 3 damaged", lab.extract(lab.find(d), to = null).single().message)
    }

    // ---- where they go
    @Test fun nobodysFilesAreOverwritten() {
        for (to in listOf(PathFolder(out), HandedFolder(out))) {
            File(out, "data").deleteRecursively(); File(out, "data (2)").deleteRecursively()
            File(out, "data").mkdirs(); File(out, "data/f1.bin").writeText("my own work")
            assertEquals("data (2)", lab.extract(lab.find(parts()), to = to).single().folder)
            assertEquals("my own work", File(out, "data/f1.bin").readText()); same(lab.six, "data (2)")
        }
    }

    @Test fun replaceAndSkipAreAboutTheFilesInTheFolder() {
        for (to in listOf(PathFolder(out), HandedFolder(out))) for (mode in listOf(Existing.REPLACE, Existing.SKIP)) {
            File(out, "data").deleteRecursively(); File(out, "data").mkdirs()
            File(out, "data/f1.bin").writeText("old"); File(out, "data/other.txt").writeText("other")
            lab.unfinished.clear()
            assertEquals("data", lab.extract(lab.find(parts()), to = to, existing = mode).single().folder)
            assertEquals(if (mode == Existing.SKIP) "old".toByteArray().toList() else lab.six["f1.bin"]!!.toList(), content()["f1.bin"])
            assertEquals(7, content().size)
        }
    }

    @Test fun archivesWithTheSameNameGetFoldersOfTheirOwn() {
        val r = lab.extract(lab.find(parts()) + lab.find(parts(files = mapOf("x.txt" to "x".repeat(9000).toByteArray()))), existing = Existing.REPLACE)
        assertEquals(listOf("data", "data (2)"), r.map { it.folder }); same(lab.six); assertEquals(1, content("data (2)").size)
    }

    @Test fun aFileInTheWayOfTheFolder() {
        File(out, "data").writeText("I am a file")
        assertEquals("data (2)", lab.extract(lab.find(parts()), existing = Existing.REPLACE).single().folder)
    }

    @Test fun thePartsAreDeletedOnlyWhenEverythingIsSaved() {
        val good = parts(); File(good, "data.7z.sha256").writeText("x"); File(good, "mine.txt").writeText("mine")
        assertTrue(lab.extract(lab.find(good), delete = true).single().deleted); assertEquals(listOf("mine.txt"), good.list()!!.toList())
        val bad = parts(); File(bad, "data.7z.002").delete()
        assertFalse(lab.extract(lab.find(bad), delete = true).single().deleted); assertEquals(3, bad.list()!!.size)
        val some = parts(); val r = lab.extract(lab.find(some), delete = true, chosen = setOf("f1.bin")).single()
        assertFalse(r.deleted); assertEquals("The parts were kept: not every file was extracted", r.message); assertEquals(4, some.list()!!.size)
        val test = parts(); lab.extract(lab.find(test), to = null, delete = true); assertEquals(4, test.list()!!.size)
    }

    // ---- space
    @Test fun tooLittleSpaceIsNoticedBeforehand() {
        val r = lab.extract(lab.find(parts()), to = HandedFolder(out, space = 5000)).single()
        assertEquals(Result.FAIL, r.result); assertTrue(r.message, r.message.startsWith("Not enough free storage: 17.6 KB needed, 4.9 KB free"))
        assertEquals(emptyList<String>(), out.list()!!.toList())
    }

    // ---- stopping
    @Test(timeout = 20_000) fun stoppingLeavesNoHalfFile() {
        val seven = lab.fake("""
            if [ "${'$'}1" = x ]; then for a in "${'$'}@"; do case "${'$'}a" in -o*) o="${'$'}{a#-o}";; esac; done
              mkdir -p "${'$'}o"; head -c 3000 /dev/zero > "${'$'}o/f1.bin"; touch -d 2020-01-01 "${'$'}o/f1.bin"; head -c 100 /dev/zero > "${'$'}o/f2.bin"
              printf ' 20%% 1 - now.bin'; exec sleep 30; fi; exec "${'$'}real" "${'$'}@"""")
        val r = lab.extract(lab.find(parts()) + lab.find(parts()), seven = seven) { if (it.doing == "now.bin") seven.stop() }
        assertEquals(listOf(Result.STOPPED, Result.STOPPED), r.map { it.result })
        assertEquals(setOf("f1.bin"), content().keys); nothingLeft()
    }

    @Test(timeout = 20_000) fun stoppingWhileThePartsAreRead() {
        val seven = lab.seven(); val files = lab.picked(lab.archive(mapOf("a.bin" to lab.noise(30_000_000)), "data.7z", "-v9m"))
        val r = lab.extract(archivesIn(files).map { lab.look(it) }, seven = seven) { if (it.share > 0.1f) seven.stop() }.single()
        assertEquals(Result.STOPPED, r.result); assertTrue(files.sumOf { it.read } < 20_000_000)
        assertEquals(emptyList<String>(), out.list()!!.toList()); nothingLeft()
    }

    @Test(timeout = 20_000) fun stoppingWhileTheFilesAreSaved() {
        val seven = lab.seven(); val big = (1..5).associate { "f$it.bin" to lab.noise(9_000_000, it) }
        val a = lab.find(lab.archive(big, "data.7z", "-v9m"))
        val r = lab.extract(a, seven = seven, to = HandedFolder(out)) { if (it.saving && it.share > 0.8f) seven.stop() }.single()
        assertEquals(Result.STOPPED, r.result); assertEquals(emptyList<String>(), out.list()!!.toList()); nothingLeft()
    }

    @Test(timeout = 20_000) fun stoppingInAFolderThatWasThereRemovesOnlyTheHalfFile() {
        val seven = lab.seven(); val big = (1..3).associate { "f$it.bin" to lab.noise(9_000_000, it) }
        File(out, "data").mkdirs(); File(out, "data/mine.txt").writeText("mine")
        val a = lab.find(lab.archive(big, "data.7z", "-v9m"))
        val r = lab.extract(a, seven = seven, to = HandedFolder(out), existing = Existing.REPLACE) { if (it.saving && it.doing == "f2.bin") seven.stop() }.single()
        assertEquals(Result.STOPPED, r.result); assertEquals(setOf("f1.bin", "mine.txt"), content().keys)
        assertEquals(big["f1.bin"]!!.toList(), content()["f1.bin"]); nothingLeft()
    }

    @Test(timeout = 20_000) fun theSecondTryUsesTheSameFolder() {
        val d = parts(); File(d, "data.7z.002").renameTo(File(tmp.root, "later"))
        assertEquals("data", lab.extract(lab.find(d)).single().folder)
        File(tmp.root, "later").renameTo(File(d, "data.7z.002"))
        val r = lab.extract(lab.find(d)).single()
        assertEquals("data" to Result.OK, r.folder to r.result); same(lab.six)       // the old report is gone too
    }

    @Test fun oneBadArchiveDoesNotStopTheOthers() {
        val broken = parts(); val a = lab.find(broken) + lab.find(lab.archive(lab.six, "good.7z", "-v5k")); File(broken, "data.7z.002").delete()
        val r = lab.extract(a)
        assertEquals(listOf(Result.FAIL, Result.OK), r.map { it.result }); assertTrue(r[0].message, "data.7z.002" in r[0].message)
    }

    @Test fun progressMovesWhileItWorks() {
        val seven = lab.fake("""if [ "${'$'}1" = x ]; then for i in 10 30 50 70 90; do printf " ${'$'}i%% 2 - f.bin"; sleep 0.1; printf '\b\b\b\b'; done; echo; exit 0; fi; exec "${'$'}real" "${'$'}@"""")
        val at = mutableListOf<Long>(); val start = System.nanoTime()
        lab.extract(lab.find(parts()), seven = seven) { at += (System.nanoTime() - start) / 1_000_000 }
        assertTrue(at.toString(), at.map { it / 50 }.distinct().size >= 5)
        assertTrue(lab.steps.any { it.doing == "f.bin" })
    }
}
