package com.crontel.split7zstudio

import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** The whole job of making an archive. */
class PackTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var lab: Lab
    private lateinit var out: File
    @Before fun setUp() { lab = Lab(tmp.root); out = lab.folder("out") }

    private fun photos(name: String = "photos", content: Map<String, ByteArray> = lab.six) = lab.item(lab.files(content, lab.folder(name)))
    private fun left() = out.list()!!.sorted()

    @Test fun aFolderInParts() {
        for (to in listOf(PathFolder(out), HandedFolder(out))) {
            out.listFiles()!!.forEach { it.delete() }
            val r = lab.pack(listOf(photos()), "trip", partSize = 5000, to = to)
            assertTrue(r.message, r.ok); assertEquals(listOf("trip.7z.001", "trip.7z.002", "trip.7z.003", "trip.7z.004"), r.parts); assertEquals(r.parts, left())
            assertEquals(r.sizes.sum(), out.listFiles()!!.sumOf { it.length() })
            assertEquals(lab.six.keys.map { "photos/$it" }.toSet() + "photos", lab.names(File(out, "trip.7z.001")))
            assertEquals(emptyList<String>(), lab.work.list().orEmpty().toList()); assertEquals(1f, lab.steps.last().share)
        }
    }

    @Test fun aTargetThatIsNotThereYetIsMade() {
        val r = lab.pack(listOf(photos()), "trip", to = PathFolder(File(out, "new/results")))
        assertTrue(r.message, r.ok); assertEquals(listOf("trip.7z"), File(out, "new/results").list()!!.toList())
    }

    @Test fun whatWasPackedComesOutTheSame() {
        val odd = mapOf("a/b/deep.txt" to "1".toByteArray(), "ছবি/über 🎉.jpg" to lab.noise(9000), "a?.txt" to "2".toByteArray(), "ab.txt" to "3".toByteArray(), "-x" to "4".toByteArray(), "@y" to "5".toByteArray())
        val at = lab.files(odd, lab.folder("odd")); File(at, "empty").mkdir()
        assertTrue(lab.pack(listOf(lab.item(at)), "x", "pässwörd ৳", partSize = 4000, level = 5).ok)
        val r = lab.extract(lab.find(out, password = "pässwörd ৳"), "pässwörd ৳", PathFolder(lab.folder("back"))).single()
        assertEquals(Result.OK, r.result)
        assertEquals(odd.mapValues { it.value.toList() }, lab.tree(File(tmp.root, "back/x/odd")).mapValues { it.value.toList() })
        assertTrue(File(tmp.root, "back/x/odd/empty").isDirectory)
    }

    @Test fun theDatesOfTheFilesAreKept() {
        val at = lab.files(mapOf("old.txt" to "x".toByteArray())); File(at, "old.txt").setLastModified(1_000_000_000_000)
        assertTrue(lab.pack(listOf(lab.item(File(at, "old.txt")))).ok)
        assertTrue("Modified = 2001-09-0" in lab.program(out, "l", "-slt", "new.7z"))
    }

    @Test fun namesWithWildcardsMeanOnlyThemselves() {
        val d = lab.files(mapOf("a?.txt" to "1".toByteArray(), "ab.txt" to "2".toByteArray()))
        assertTrue(lab.pack(listOf(lab.item(File(d, "a?.txt")))).ok); assertEquals(setOf("a?.txt"), lab.names(File(out, "new.7z")))
    }

    @Test fun twoFilesWithTheSameNameBothGetIn() {
        val a = lab.files(mapOf("photo.jpg" to "1".toByteArray(), "x/y.txt" to "1".toByteArray())); val b = lab.files(mapOf("Photo.jpg" to "2".toByteArray(), "x/y.txt" to "2".toByteArray()))
        assertTrue(lab.pack(listOf(lab.item(File(a, "photo.jpg")), lab.item(File(b, "Photo.jpg")), lab.item(File(a, "x")), lab.item(File(b, "x")))).ok)
        assertEquals(setOf("photo.jpg", "Photo (2).jpg", "x", "x/y.txt", "x (2)", "x (2)/y.txt"), lab.names(File(out, "new.7z")))
    }

    @Test fun filesThatCanBeReadInPlaceAreNotCopied() {
        val d = lab.files(mapOf("big.bin" to lab.noise(500_000))); val s = Picked(File(d, "big.bin"), direct = true)
        assertTrue(lab.pack(listOf(Item("big.bin", false, listOf("big.bin" to s)))).ok); assertEquals(0L, s.read)
        assertEquals(500_000L, lab.find(out).single().unpacked)       // the file itself, not a link to it
    }

    @Test fun oneThatCannotBeReadIsLeftOutAndNamed() {
        val d = lab.files(mapOf("ok.txt" to "1".toByteArray(), "no.txt" to "2".toByteArray())); val item = lab.item(d); File(d, "no.txt").delete()
        val r = lab.pack(listOf(item)); assertTrue(r.message, r.ok); assertEquals(listOf("${d.name}/no.txt"), r.skipped)
        assertEquals(setOf(d.name, "${d.name}/ok.txt"), lab.names(File(out, "new.7z")))
    }

    @Test fun nothingCanBeRead() {
        val d = lab.files(mapOf("no.txt" to "2".toByteArray())); val item = lab.item(File(d, "no.txt")); File(d, "no.txt").delete()
        val r = lab.pack(listOf(item)); assertFalse(r.ok); assertEquals("None of the files could be read", r.message); assertEquals(emptyList<String>(), left())
    }

    @Test fun passwords() {
        val seven = lab.fake("echo \"\$@\" >> \"\$root/args\"; exec \"\$real\" \"\$@\"")
        assertTrue(lab.pack(listOf(photos()), "hidden", "se cret", hideNames = true, seven = seven).locked)
        assertTrue(lab.pack(listOf(photos()), "shown", "se cret", hideNames = false, seven = seven).ok)
        assertFalse("cret" in File(tmp.root, "args").readText())
        val (hidden, shown) = lab.find(out); assertTrue(hidden.hidden); assertTrue(shown.locked && !shown.hidden)
        assertEquals(7, lab.names(File(out, "hidden.7z"), "se cret").size)
        assertFalse(lab.pack(listOf(photos()), "open").locked); assertFalse(lab.find(out).first { it.name == "open" }.locked)
    }

    @Test fun aSmallArchiveIsNotCalledPartOne() {
        assertEquals(listOf("new.7z"), lab.pack(listOf(photos()), partSize = 1_000_000).parts); assertEquals(listOf("new.7z"), left())
    }

    @Test fun aFileThatTheListDoesNotShowIsNotReplacedEither() {
        // on Android the files of other apps are there, but no list shows them
        File(out, "new.7z").writeText("other"); val blind = object : Folder by PathFolder(out) { override fun names() = emptySet<String>() }
        val r = lab.pack(listOf(photos()), to = blind); assertEquals("new (2).7z" to true, r.name to r.ok); assertEquals("other", File(out, "new.7z").readText())
        File(out, "parts.7z.001").writeText("other"); assertEquals("parts (2).7z", lab.pack(listOf(photos()), name = "parts", to = blind).name)
    }

    @Test fun anOlderArchiveIsNeverReplaced() {
        File(out, "new.7z").writeText("old"); File(out, "New (2).7z.001").writeText("old")
        assertEquals("new (3).7z", lab.pack(listOf(photos())).name); assertEquals("old", File(out, "new.7z").readText())
    }

    @Test fun theNewArchiveIsReadBack() {
        assertTrue(lab.pack(listOf(photos()), "good", check = true, partSize = 5000).checked)
        val seven = lab.fake("[ \"\$1\" = t ] && { echo 'ERROR: CRC Failed : a'; exit 2; }; exec \"\$real\" \"\$@\"")
        val r = lab.pack(listOf(photos()), "bad", check = true, seven = seven)
        assertFalse(r.ok); assertTrue(r.message, "did not pass the check" in r.message); assertFalse(left().any { "bad" in it })
    }

    @Test fun aChecksumFile() {
        assertTrue(lab.pack(listOf(photos()), "s", sums = true, partSize = 5000).ok)
        assertEquals(4, File(out, "s.7z.sha256").readLines().size)
        val sums = checksums(lab.find(out).single()); assertEquals(4, sums.size)
        for (p in lab.picked(out).filter { it.name in sums }) assertEquals(sums[p.name]!!.value, checksum(p, "SHA-256"))
    }

    @Test(timeout = 20_000) fun stoppingLeavesNothing() {
        val slow = """if [ "${'$'}1" = a ]; then printf ' 20%% 1 + now.bin'; exec sleep 30; fi; exec "${'$'}real" "${'$'}@""""
        for (to in listOf(PathFolder(out), HandedFolder(out))) {
            val seven = lab.fake(slow); val r = lab.pack(listOf(photos()), to = to, seven = seven) { if (it.doing == "now.bin") seven.stop() }
            assertTrue(r.stopped); assertFalse(r.ok); assertEquals(emptyList<String>(), left())
        }
    }

    @Test(timeout = 20_000) fun stoppingWhileThePartsAreSaved() {
        val seven = lab.seven(); val item = photos("big", mapOf("a.bin" to lab.noise(30_000_000)))
        val r = lab.pack(listOf(item), partSize = 6_000_000, to = HandedFolder(out), seven = seven) { if (it.saving && left().size > 2) seven.stop() }
        assertTrue(r.stopped); assertEquals(emptyList<String>(), left())
    }

    @Test(timeout = 20_000) fun stoppingDuringTheCheckKeepsTheFinishedArchive() {
        val seven = lab.fake("""if [ "${'$'}1" = t ]; then printf ' 20%% 1 - now.bin'; exec sleep 30; fi; exec "${'$'}real" "${'$'}@"""")
        val r = lab.pack(listOf(photos()), check = true, sums = true, seven = seven) { if (it.doing == "now.bin") seven.stop() }
        assertTrue(r.ok); assertFalse(r.checked); assertEquals("The archive is complete. You stopped before the check and the checksum file", r.message)
        assertEquals(listOf("new.7z"), left())
    }

    @Test fun tooLittleSpaceForTheCopy() {
        val d = lab.files(mapOf("a.bin" to lab.noise(10))); val huge = object : Source by Picked(File(d, "a.bin")) { override val size = 1L shl 60 }
        val r = lab.pack(listOf(Item("a.bin", false, listOf("a.bin" to huge))))
        assertFalse(r.ok); assertTrue(r.message, r.message.startsWith("Not enough free storage"))
    }

    @Test fun memoryStaysWithinWhatThePhoneCanGive() {
        assertEquals(emptyList<String>(), memoryArgs(0, 1L shl 30))
        assertEquals(listOf("-md=16m", "-mmemuse=256m"), memoryArgs(9, 100L shl 20))
        assertEquals(listOf("-md=64m", "-mmemuse=2048m"), memoryArgs(9, 4L shl 30))
        assertEquals(listOf("-md=32m", "-mmemuse=1024m"), memoryArgs(5, 2L shl 30)); assertEquals(listOf("-mmemuse=1024m"), memoryArgs(1, 2L shl 30))
    }

    @Test fun howManyPartsItTakes() {
        assertEquals(4, partsNeeded(18000, 6, 5000)); assertEquals(1, partsNeeded(100, 1, 5000)); assertEquals(5000, partsNeeded(5000L shl 20, 10, 1L shl 20) - 1)
    }

    @Test fun namesThatCannotBeUsed() {
        for (n in listOf("", "  ", ".", "..", "a/b", "a:b", "what?", "x".repeat(300))) assertNotEquals(n, "", badName(n))
        for (n in listOf("photos", "ছবি 2026", "a.b", "v1 (2)")) assertEquals(n, "", badName(n))
    }
}
