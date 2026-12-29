package com.crontel.split7zstudio

import org.junit.Assert.*
import org.junit.Test

/** Making sense of what 7-Zip prints. */
class OutputTest {
    private val seen = mutableListOf<Pair<Int, String>>()
    private fun read(vararg pieces: String) = Output { pct, file -> seen += pct to file }.apply {
        for (p in pieces) feed(p.toCharArray(), p.length)
        end()
    }

    @Test fun progressBetweenBackspaces() {
        read("  0%\b\b\b\b    \b\b\b\b 12% 3 - folder/a.mp4", "\b\b\b\b 57%", " 4 - b.mp4\b\b\b100% 5\n")
        assertEquals(listOf(0 to "", 12 to "folder/a.mp4", 57 to "", 57 to "b.mp4", 100 to ""), seen)
    }

    @Test fun progressIsShownBeforeTheNextOneComes() {
        val out = Output { pct, file -> seen += pct to file }
        for (text in listOf(" 20% 1 - fo", "lder/a.mp4", "\b\b\b 21")) out.feed(text.toCharArray(), text.length)
        assertEquals(listOf(20 to "fo", 20 to "folder/a.mp4"), seen)
    }

    @Test fun aPercentSignInAFileNameIsNoProgress() {
        read("- 99% done.txt\n", "ERROR: CRC Failed : 100% cotton.txt\n", " 10% 1 - 100% cotton.txt\b")
        assertEquals(listOf(10 to "100% cotton.txt"), seen)
    }

    @Test fun everyDamagedFileIsNoted() {
        val out = read((1..9000).joinToString("") { "ERROR: Data Error : folder/file $it.bin\n" })
        assertEquals(9000, out.broken.size); assertEquals("folder/file 1.bin", out.broken.first())
    }

    @Test fun aNameCutInTwoByTheBuffer() {
        assertEquals(listOf("fotos/über.jpg"), read("ERROR: CRC Fai", "led : fotos/üb", "er.jpg\n").broken.toList())
    }

    @Test fun filesThatCouldNotBeRead() {
        val out = read("Scan WARNINGS for files and folders:\n\nold : errno=13 : Permission denied\n----------------\nScan WARNINGS: 1\n",
            "WARNINGS for files:\n\nno.txt : errno=13 : Permission denied\n----------------\nWarnings: 1 : x\n")
        assertEquals(listOf("old", "no.txt"), out.skipped)
    }

    @Test fun aRefusedLinkIsNotAnErrorOfTheArchive() {
        val out = read("ERROR: Dangerous link path was ignored : bin/tool : ../lib/tool.js\n", "Sub items Errors: 1\n", "Archives with Errors: 1\n")
        assertEquals(mapOf("bin/tool" to "../lib/tool.js"), out.links); assertEquals(0, out.errors); assertEquals(0, out.broken.size)
        for (bad in listOf("ERROR: CRC Failed : a.txt", "ERRORS:", "System ERROR:", "ERROR: data.7z : Can not open the file as archive")) assertEquals(bad, 1, read("$bad\n").errors)
    }

    @Test fun reasonsInPlainWords() {
        assertEquals("Wrong or missing password", reason("ERROR: x.7z : Cannot open encrypted archive. Wrong password?"))
        assertEquals("A part is damaged. Download it again", reason("ERROR: CRC Failed : a.bin"))
        assertEquals("Not enough free storage", reason("ERROR: Can not open output file : errno=28 : No space left on device"))
        assertEquals("7-Zip could not do it", reason(""))
        assertEquals("7-Zip stopped: something new", reason("ERROR: something new"))
    }

    @Test fun aFileNameDoesNotDecideTheReason() {
        assertEquals("A part is damaged. Download it again", reason("ERROR: CRC Failed : wrong password list.txt"))
        assertEquals("A part is damaged. Download it again", reason("ERROR: Data Error : no space.txt"))
    }

    @Test fun theListOfFiles() {
        val reader = ListReader()
        """7-Zip 26.06

Path = data.7z
Type = 7z

----------
Path = photos
Size = 0
Attributes = D drwxrwxr-x
Folder = +

Path = photos/a = b.jpg
Size = 120
Packed Size = 300
Modified = 2026-01-02 03:04:05.1234567
Encrypted = +
Method = LZMA2:12 7zAES:19
Block = 0

Path =  spaces around.txt 
Size = 180
Packed Size = 
Encrypted = -
Method = Copy
Block = 1
""".lines().forEach(reader::line)
        reader.end()
        val (folder, a, b) = reader.entries
        assertTrue(folder.folder)
        assertEquals("photos/a = b.jpg", a.path); assertTrue(a.locked); assertFalse(a.stored); assertEquals(300, a.packed)
        assertEquals(" spaces around.txt ", b.path); assertTrue(b.stored); assertEquals(0, b.packed); assertEquals("1", b.block)
    }
}
