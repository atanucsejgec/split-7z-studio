package com.crontel.split7zstudio

import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Which files belong to which archive, and what is missing, cut short or damaged. */
class ArchivesTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var lab: Lab
    @Before fun setUp() { lab = Lab(tmp.root) }

    private fun parts(size: String = "-v5k", name: String = "data.7z") = lab.archive(lab.six, name, size)
    private fun List<Part>.names() = map { it.name }

    @Test fun partsFormOneArchive() {
        val a = lab.find(parts()).single()
        assertEquals("data", a.name)
        assertEquals(listOf("data.7z.001", "data.7z.002", "data.7z.003", "data.7z.004"), a.parts.names())
        assertEquals("", a.problem)
        assertEquals(6, a.files)
        assertEquals(18000, a.unpacked)
        assertTrue(a.gaps.isEmpty())
        assertFalse(a.locked)
    }

    @Test fun moreFilesThanFitOnAScreenAreAllCounted() {
        val d = lab.archive((1..500).associate { "file number $it.bin" to lab.noise(50, it) }, "many.7z", "-v9k")
        assertEquals(500, lab.find(d).single().files)
    }

    @Test fun aMissingPartInTheMiddle() {
        val d = parts(); File(d, "data.7z.002").delete()
        val a = lab.find(d).single()
        assertEquals("", a.problem)
        assertEquals(listOf("data.7z.002"), a.gaps.names())
        assertTrue(a.gaps.single().missing)
        assertEquals(5120, a.gaps.single().size)
        assertEquals(6, a.files)
    }

    @Test fun aPartThatIsCutShort() {
        val d = parts(); File(d, "data.7z.002").apply { writeBytes(readBytes().copyOf(1000)) }
        val gap = lab.find(d).single().gaps.single()
        assertEquals("data.7z.002", gap.name)
        assertTrue(gap.short)
        assertEquals(1000, gap.there)
        assertEquals(5120, gap.size)
    }

    @Test fun theLastPartIsMissing() {
        val d = parts(); File(d, "data.7z.004").delete()
        assertTrue(lab.find(d).single().problem, lab.find(d).single().problem.startsWith("The last part (data.7z.004) is missing"))
    }

    @Test fun theLastPartIsCutShort() {
        val d = parts(); File(d, "data.7z.004").apply { writeBytes(readBytes().copyOf(500)) }
        assertTrue(lab.find(d).single().problem.startsWith("The last part (data.7z.004) is cut short"))
    }

    @Test fun theFirstPartIsMissing() {
        val d = parts(); File(d, "data.7z.001").delete()
        assertTrue(lab.find(d).single().problem.startsWith("The first part (data.7z.001) is missing"))
    }

    @Test fun onlyOnePartWasPicked() {
        val a = archivesIn(lab.picked(parts()).take(1), picked = true).single()
        assertTrue(a.problem, a.problem.startsWith("Only this one part is here (5.0 KB of 17"))
    }

    @Test fun longNumbersAreOtherFiles() {
        val d = parts()
        for (n in listOf("20241208123456", "20241208", "99999999999999999999", "2024")) File(d, "data.7z.$n").writeText("other")
        assertEquals(4, lab.find(d).single().parts.size)
    }

    @Test fun aDateBehindAnIncompleteArchiveIsNoPartEither() {
        val d = parts(); File(d, "data.7z.002").delete(); File(d, "data.7z.20241208").writeText("other")
        val a = lab.find(d).single(); assertEquals(4, a.parts.size); assertEquals(listOf("data.7z.002"), a.gaps.names())
    }

    @Test fun onlyPlainDigitsNumberAPart() {
        assertEquals(emptyMap<Any, Any>(), numberedSets(listOf("data.7z.\u09E6\u09E6\u09E7", "data.7z.\u0660\u0660\u0661")))
    }

    @Test fun aNumberWrittenInAnotherWayIsAnotherFile() {
        val d = parts(); File(d, "data.7z.3").writeText("other"); File(d, "data.7z.0005").writeText("other")
        assertEquals(4, lab.find(d).single().parts.size)
    }

    @Test fun partsLeftFromAnOlderArchiveAreLeftOut() {
        val d = parts(); File(d, "data.7z.005").writeBytes(lab.noise(5120)); File(d, "data.7z.006").writeBytes(lab.noise(77))
        val a = lab.find(d).single()
        assertEquals(4, a.parts.size); assertTrue(a.gaps.isEmpty())
    }

    @Test fun archivesInOnePiece() {
        val d = lab.archive(lab.six, "one.7z"); lab.archive(lab.six, "two.7z", folder = d)
        File(d, "fake.7z").writeText("this is no archive")
        assertEquals(listOf("fake", "one", "two"), lab.find(d).map { it.name })
        assertEquals(6, lab.find(d)[1].files); assertEquals("This archive is damaged. Download it again", lab.find(d)[0].problem)
    }

    @Test fun anArchiveInOnePieceThatIsNotFullyDownloaded() {
        val d = lab.archive(lab.six, "one.7z"); File(d, "one.7z").apply { writeBytes(readBytes().copyOf(9000)) }
        assertTrue(lab.find(d).single().problem.startsWith("Not fully downloaded: only 8.8 KB of 1"))
    }

    @Test fun otherNumberedFilesInAFolderAreNoArchives() {
        val d = lab.folder(); File(d, "video.001").writeBytes(lab.noise(300)); File(d, "log.1").writeText("x")
        assertTrue(lab.find(d).isEmpty())
    }

    @Test fun aPickedFileAlwaysGetsAnAnswer() {
        val d = lab.folder(); File(d, "notes.txt").writeText("no archive")
        assertEquals("This is not an archive that 7-Zip can open", lab.find(d, picked = true).single().problem)
    }

    @Test fun zipFilesCanBePickedToo() {
        val d = lab.archive(lab.six, "old.zip", "-tzip")
        assertEquals(6, lab.find(d, picked = true).single().files)
        val s = lab.archive(lab.six, "old.zip", "-tzip", "-v5k")
        assertEquals("old" to 6, lab.find(s).single().let { it.name to it.files })
    }

    @Test fun checksumFilesAreNoArchives() {
        val d = parts(); File(d, "data.7z.sha256").writeText("x"); File(d, "data.sfv").writeText("x")
        assertEquals(1, lab.find(d, picked = true).size)
        assertEquals(2, lab.find(d, picked = true).single().notes.size)
    }

    @Test fun lockedArchives() {
        assertTrue(lab.find(lab.archive(lab.six, "data.7z", "-psecret", "-v5k")).single().let { it.locked && !it.hidden && it.files == 6 })
        val d = lab.archive(lab.six, "data.7z", "-psecret", "-mhe=on", "-v5k")
        lab.find(d).single().let { assertTrue(it.locked && it.hidden); assertEquals(0, it.files); assertEquals("", it.problem) }
        assertEquals(6, lab.find(d, password = "secret").single().files)
    }

    @Test fun aDamagedListOfFiles() {
        val d = parts(); File(d, "data.7z.004").apply { writeBytes(readBytes().also { it[it.size - 9] = (it[it.size - 9] + 1).toByte() }) }
        val problem = lab.find(d).single().problem
        assertTrue(problem, problem.startsWith("The list of files is damaged. It is in the last part (data.7z.004)"))
    }

    @Test fun lookingInsideReadsOnlyTheListOfFiles() {
        for (switches in listOf(arrayOf("-v400k"), arrayOf("-v400k", "-mhe=on", "-psecret"), arrayOf("-v400k", "-mhc=off"), arrayOf("-tzip", "-v400k"))) {
            val d = lab.archive((1..30).associate { "f$it.bin" to lab.noise(100_000, it) }, "data.7z", *switches)
            val files = lab.picked(d); val a = lab.look(archivesIn(files).single(), "secret")
            assertEquals(switches.joinToString(), 30, a.files)
            assertTrue("${switches.joinToString()} read ${files.sumOf { it.read }}", files.sumOf { it.read } < 150_000)
        }
    }

    @Test fun whichFilesLieInAMissingPart() {
        val d = parts(); File(d, "data.7z.002").delete()
        val (lost, certain) = atRisk(lab.find(d).single())
        assertEquals(setOf("f2.bin", "f3.bin", "f4.bin"), lost)
        assertTrue(certain)          // stored files: only what lies there is lost
    }

    @Test fun storedFilesInOneBlockHaveTheirOwnPlaces() {
        // 7-Zip gives each of them a block, other programs do not
        val files = (1..4).map { Entry("f$it.bin", 3000, block = "0", packed = if (it == 1) 12_000 else 0, stored = true) }
        fun part(size: Int) = FileSource(File(lab.folder(), "part").apply { writeBytes(ByteArray(size)) })
        val parts = listOf(Part("data.7z.001", 5000, part(5000)), Part("data.7z.002", 5000, null), Part("data.7z.003", 2100, part(2100)))
        assertEquals(setOf("f2.bin", "f3.bin", "f4.bin") to true, atRisk(Archive("data.7z", parts, entries = files)))
    }

    @Test fun compressedFilesInOneBlockAreAllAtRisk() {
        val d = lab.folder(); lab.program(lab.files(lab.six), "a", File(d, "data.7z").path, ".", "-mx=1", "-ms=on", "-v5k"); File(d, "data.7z.002").delete()
        assertEquals(lab.six.keys to false, atRisk(lab.find(d).single()))
    }

    @Test fun whichPartHoldsTheDamage() {
        val a = lab.find(parts()).single()
        assertEquals(listOf("data.7z.002"), suspects(a, listOf("f2.bin", "f3.bin")))
        assertEquals(listOf("data.7z.003"), suspects(a, listOf("f5.bin")))
    }

    @Test fun manyPartsWithoutSlowdown() {
        val files = (1..3000).map { object : Source {
            override val name = "big.7z.%03d".format(it); override val size = 1L shl 30
            override fun open(at: Long) = throw java.io.IOException("not needed"); override fun delete() = false
        } }
        val start = System.nanoTime(); assertEquals(3000, archivesIn(files, picked = true).single().parts.size)
        assertTrue((System.nanoTime() - start) / 1_000_000 < 1500)
    }

    @Test fun checksumFilesInAllTheirForms() {
        val d = parts()
        File(d, "a.sfv").writeText("; made by someone\r\ndata.7z.001 0A1B2C3D\r\n")
        File(d, "b.md5").writeText("0123456789abcdef0123456789abcdef *data.7z.002\n")
        File(d, "c.sha256").writeText("${"ab".repeat(32)}  folder\\data.7z.003\n${"cd".repeat(32)}  other.bin\n")
        val sums = checksums(lab.find(d).single())
        assertEquals(setOf("data.7z.001", "data.7z.002", "data.7z.003"), sums.keys)
        assertEquals("0a1b2c3d", sums["data.7z.001"]!!.value)
        assertEquals("ab".repeat(32), sums["data.7z.003"]!!.value)
    }

    @Test fun theNameOfTheFolderForTheFiles() {
        assertEquals(listOf("movie", "movie", "movie", "plain", "v1.2"),
            listOf("movie.7z", "movie_7z", "movie.ZIP", "plain", "v1.2").map(::outputName))
    }

    @Test fun wordsForSizesAndTimes() {
        assertEquals(listOf("0 B", "1023 B", "1.0 KB", "1.5 MB", "4.0 GB"),
            listOf(0L, 1023L, 1024L, 1572864L, 4L shl 30).map(::humanSize))
        assertEquals("less than a minute left", timeLeft(12.0)); assertEquals("about 3 min left", timeLeft(170.0))
        assertEquals("about 2 h left", timeLeft(7200.0)); assertEquals("about 1 h 5 min left", timeLeft(3900.0))
        val pace = Pace(1000L shl 20)
        assertEquals("", pace.at(0f, 0)); assertEquals("", pace.at(0.05f, 1000))
        assertEquals("50.0 MB/s, less than a minute left", pace.at(0.2f, 4000))
    }

    @Test fun aFolderHoldsWhatIsInItsFoldersToo() {
        val f = Folders(listOf("b/x.txt", "a b/y.txt", "a/z.txt", "a/deep/er/w.txt", "top.txt", "A/v.txt", "a/deep/u.txt").map { Entry(it, 1) })
        assertEquals(listOf("", "A", "a", "a/deep", "a/deep/er", "a b", "b"), f.files.keys.toList())      // its folders follow it
        assertEquals(setOf("a/z.txt", "a/deep/er/w.txt", "a/deep/u.txt"), f.within["a"]!!.toSet())
        assertEquals(setOf("a/deep/er/w.txt", "a/deep/u.txt"), f.within["a/deep"]!!.toSet())
        assertEquals(listOf("A/v.txt"), f.within["A"]); assertEquals(null, f.within[""])
    }
}
