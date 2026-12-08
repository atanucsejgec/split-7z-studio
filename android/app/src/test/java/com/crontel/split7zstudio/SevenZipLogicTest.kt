package com.crontel.split7zstudio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * Unit tests for the pure, device-free logic of the 7-Zip engine: split-part
 * detection and grouping, missing-part detection, the error-to-reason mapping,
 * and the output-name / saved-count / status helpers. These run on the JVM with
 * no emulator, because [SevenZip] never touches the binary for any of this.
 */
class SevenZipLogicTest {
    @get:Rule val tmp = TemporaryFolder()

    private val zip = SevenZip(File("/nonexistent/lib7zz.so"))

    private val SIG = byteArrayOf(0x37, 0x7A, 0xBC.toByte(), 0xAF.toByte(), 0x27, 0x1C)
    private fun part(dir: File, name: String, sevenZ: Boolean = true): File =
        File(dir, name).apply { writeBytes((if (sevenZ) SIG else ByteArray(6)) + ByteArray(10)) }

    @Test fun groupsPartsAndDetectsMissingMiddle() {
        val d = tmp.newFolder("missing")
        part(d, "data.7z.001"); part(d, "data.7z.002"); part(d, "data.7z.004")
        val a = zip.collect(d).single()
        assertEquals("data", a.name)                 // the ".7z" tail is stripped from the name
        assertEquals(3, a.parts.size)                // 001, 002, 004 present
        assertEquals(listOf("data.7z.003"), a.missing)
    }

    @Test fun completeSetHasNoMissing() {
        val d = tmp.newFolder("complete")
        part(d, "ok.7z.001"); part(d, "ok.7z.002"); part(d, "ok.7z.003")
        val a = zip.collect(d).single()
        assertTrue(a.missing.isEmpty())
        assertEquals(3, a.parts.size)
    }

    @Test fun ignoresNonSevenZFirstParts() {
        val d = tmp.newFolder("bogus")
        part(d, "notzip.001", sevenZ = false)        // right name, wrong signature
        assertTrue(zip.collect(d).isEmpty())
    }

    @Test fun reasonMapsCommonErrors() {
        assertEquals("Wrong or missing password", zip.reason("ERROR: Wrong password?"))
        assertEquals("A part is damaged. Download it again.", zip.reason("ERROR: CRC Failed"))
        assertEquals("A part is missing or not fully downloaded", zip.reason("Unexpected end of data"))
        assertEquals("Not enough free storage", zip.reason("E_FAIL: no space left on device"))
    }

    @Test fun outputNameStripsSevenZSuffix() {
        assertEquals("movie", SevenZip.outputName("movie.7z"))
        assertEquals("movie", SevenZip.outputName("movie_7z"))
        assertEquals("plain", SevenZip.outputName("plain"))
    }

    @Test fun savedCountNeverGoesNegative() {
        val a = Archive(File("x"), "x", emptyList(), emptyList(),
            files = 2, damaged = listOf("a", "b", "c"))
        assertEquals(0, a.saved)
    }

    @Test fun statusDefaultsToPending() {
        val a = Archive(File("x"), "x", emptyList(), emptyList())
        assertEquals(Status.PENDING, a.result)
    }
}
