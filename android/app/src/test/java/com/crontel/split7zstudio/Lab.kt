package com.crontel.split7zstudio

import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import java.io.File
import java.io.FilterInputStream
import java.io.InputStream
import java.nio.file.Files
import java.util.Random

/**
 * Makes real archives in a temporary folder and runs the app's engine on them, with the
 * 7-Zip of this computer: the one SEVENZIP names, or 7zz, 7z or 7za on the PATH.
 */
class Lab(val root: File) {
    val program: File = find()

    fun seven() = SevenZip(program)

    /** The same incompressible bytes every time. */
    fun noise(size: Int, seed: Int = 1) = ByteArray(size).also { Random(seed.toLong()).nextBytes(it) }

    val six = (1..6).associate { "f$it.bin" to noise(3000, it) }

    private var made = 0
    fun folder(name: String = "folder ${++made}") = File(root, name).apply { mkdirs() }

    fun files(content: Map<String, ByteArray>, folder: File = folder()): File {
        for ((name, bytes) in content)
            File(folder, name).apply { parentFile!!.mkdirs(); writeBytes(bytes) }
        return folder
    }

    /** Packs [content] into folder/[name] (stored, not compressed) and returns that folder. */
    fun archive(content: Map<String, ByteArray>, name: String = "data.7z", vararg switches: String,
                folder: File = folder()): File {
        val out = program(files(content), "a", File(folder, name).path, ".", "-mx=0", *switches)
        assertEquals(out, 0, code)
        return folder
    }

    private var code = 0
    fun program(at: File, vararg args: String): String {
        val p = ProcessBuilder(listOf(program.path) + args).directory(at).redirectErrorStream(true).start()
        p.outputStream.close()
        return p.inputStream.bufferedReader().readText().also { code = p.waitFor() }
    }

    /** The names inside an archive, as 7-Zip itself lists them. */
    fun names(first: File, password: String = ""): Set<String> =
        program(root, "l", "-slt", "-spd", "-p$password", first.path).substringAfter("\n----------\n")
            .lines().filter { it.startsWith("Path = ") }.map { it.drop(7) }.toSet()

    /** The files of a folder, as the app gets them from Android: they can be read, but have no path. */
    fun picked(folder: File) = folder.listFiles()!!.filter { it.isFile }.sortedBy { it.name }.map { Picked(it) }

    fun find(folder: File, picked: Boolean = false, password: String = ""): List<Archive> =
        archivesIn(picked(folder), picked = picked).map { look(it, password) }

    fun look(a: Archive, password: String = ""): Archive = if (a.problem.isNotEmpty()) a else
        Stage(a, folder("look"), ::link).use { lookInside(seven(), a, it, password) }

    fun link(target: File, at: File): Boolean =
        runCatching { Files.createSymbolicLink(at.toPath(), target.toPath()) }.isSuccess

    /** Not there yet, as in the app when it has just been started. */
    val work = File(root, "work")
    val known = mutableListOf<String>()
    val unfinished = mutableSetOf<String>()
    val steps = mutableListOf<Step>()

    fun extract(archives: List<Archive>, password: String = "", to: Folder? = PathFolder(folder("out")),
                existing: Existing = Existing.NEW, delete: Boolean = false, chosen: Set<String>? = null,
                seven: SevenZip = seven(), quick: Long = 64L shl 20, onStep: (Step) -> Unit = {}): List<Outcome> {
        steps.clear()
        val job = Extraction(seven, work, known, unfinished, ::link, quick) { steps += it; onStep(it) }
        return job.run(archives.map { Order(it, chosen) }, password, to, existing, delete)
    }

    fun pack(items: List<Item>, name: String = "new", password: String = "", hideNames: Boolean = true,
             level: Int = 0, partSize: Long = 0, check: Boolean = false, sums: Boolean = false,
             to: Folder = PathFolder(folder("out")), seven: SevenZip = seven(),
             onStep: (Step) -> Unit = {}): PackResult {
        steps.clear()
        val job = Packing(seven, work, 2L shl 30, ::link) { steps += it; onStep(it) }
        return job.run(PackOrder(items, name, password, hideNames, level, partSize, check, sums), to)
    }

    /** A folder with everything in it, as the app gets it from Android. */
    fun item(at: File): Item = if (at.isFile) Item(at.name, false, listOf(at.name to Picked(at))) else {
        val inside = at.walkTopDown().drop(1).toList()
        Item(at.name, true, inside.filter { it.isFile }.map { it.relativeTo(at).path to Picked(it) },
            inside.filter { it.isDirectory }.map { it.relativeTo(at).path })
    }

    fun tree(folder: File): Map<String, ByteArray> =
        folder.walkTopDown().filter { it.isFile }.associate { it.relativeTo(folder).path to it.readBytes() }

    /** A stand-in for 7-Zip that does what [body], a shell script, says. */
    fun fake(body: String) = SevenZip(File(root, "fake${++made}.sh").apply {
        writeText("#!/bin/sh\nroot='$root'\nreal='${program.path}'\n$body\n"); setExecutable(true)
    })

    companion object {
        private fun find(): File {
            System.getenv("SEVENZIP")?.let { return File(it).also { f -> check(f.canExecute()) { "SEVENZIP: no program at $f" } } }
            val found = System.getenv("PATH").orEmpty().split(File.pathSeparator)
                .flatMap { dir -> listOf("7zz", "7z", "7za").map { File(dir, it) } }.firstOrNull { it.canExecute() }
            assumeTrue("7-Zip is not installed", found != null)
            return found!!
        }
    }
}

/** A file as Android hands it out: it can be read, but not through a path. */
class Picked(private val at: File, private val direct: Boolean = false) : Source {
    override val name: String = at.name
    override val size: Long = at.length()
    override val modified: Long = at.lastModified()
    override val file: File? get() = at.takeIf { direct }
    var read = 0L

    override fun open(at: Long): InputStream = object : FilterInputStream(FileSource(this.at).open(at)) {
        override fun read(b: ByteArray, off: Int, len: Int) = super.read(b, off, len).also { if (it > 0) read += it }
    }

    override fun delete() = at.delete()
}

/** A folder that 7-Zip can't write to by itself, like one picked with Android's picker. */
class HandedFolder(private val at: File, private val space: Long? = null) : Folder by PathFolder(at) {
    override val path: File? get() = null
    override fun free() = space
    override val disk: Long get() = if (space == null) at.totalSpace else 0     // with its own free space: another disk
    override fun open(name: String): Folder = HandedFolder(File(at, name).apply { mkdirs() }, space)
}
