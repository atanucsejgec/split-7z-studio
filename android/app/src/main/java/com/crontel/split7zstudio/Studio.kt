package com.crontel.split7zstudio

import android.app.ActivityManager
import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import java.io.File
import java.util.Collections
import java.util.concurrent.Executors

enum class Page { HOME, CHECK, FILES, NEW, WORK, EXTRACTED, MADE, ABOUT }
enum class Kind { LOOK, UNLOCK, COUNT, EXTRACT, TEST, PACK }

/** Something that takes a while. There is never more than one. */
class Job(val kind: Kind, val title: String, program: File) {
    val seven = SevenZip(program)
    @Volatile var latest: Step? = null          // from the thread that does the work ...
    var step by mutableStateOf<Step?>(null)     // ... and what the screen shows of it
        private set
    var left by mutableStateOf("")              // how long it will still take
        private set
    var seen by mutableIntStateOf(0)            // files found so far
    var stopping by mutableStateOf(false)
        private set
    private val clock = Pace()

    /** The archive it is working on. A new one may have to take another name than the one that was typed. */
    val what get() = step?.name?.ifEmpty { null } ?: title
    /** 100 % is for the end only. */
    val percent get() = ((step?.share ?: 0f) * 100).toInt().coerceAtMost(99)

    fun refresh() {
        val now = latest ?: return
        if (now === step) return
        step = now
        clock.at(now.share, SystemClock.elapsedRealtime()).let { if (it.isNotEmpty()) left = it }
    }

    fun stop() { stopping = true; seven.stop() }
}

/** An archive on the screen, and what the user chose for it. */
class Row(archive: Archive) {
    var archive by mutableStateOf(archive)
    var risk = atRisk(archive)
        private set
    var on by mutableStateOf(archive.problem.isEmpty())
    var chosen by mutableStateOf<Set<String>?>(null)        // null = every file
    var outcome by mutableStateOf<Outcome?>(null)

    val ready get() = archive.problem.isEmpty()
    fun opened(a: Archive) { risk = atRisk(a); archive = a }

    /** The same archive was looked at again: what the user had set stays, and what is done need not be done again. */
    fun keep(old: Row, test: Boolean) {
        if (!ready || !old.ready) return
        on = old.on && (test || old.outcome?.result != Result.OK)
        fun layout(a: Archive) = a.parts.map { it.name to it.size }
        val known = old.archive.entries
        if (archive.hidden && archive.entries.isEmpty() && layout(archive) == layout(old.archive)) opened(archive.copy(entries = known))
        if (archive.entries.map { it.path } == known.map { it.path }) chosen = old.chosen
    }
}

/** How big the parts can be. 0 = in one piece, -1 = another size. */
val SPLITS = listOf(0L, 100L shl 20, 500L shl 20, 700L shl 20, 1L shl 30, 2L shl 30, 4000L shl 20, -1L)
val LEVELS = listOf(0, 5, 9)

/**
 * What the app is doing and what the user has chosen. It belongs to the process and not to a
 * screen: turning the phone, another language or leaving the app changes nothing about it.
 */
@SuppressLint("StaticFieldLeak")      // it is the context of the whole app, which lives as long as this does
object Studio {
    private lateinit var app: Context
    private lateinit var program: File
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()    // one after the other: they share a work folder

    var page by mutableStateOf(Page.HOME)
    var job by mutableStateOf<Job?>(null)
        private set
    /** The page with the result of a job that ended while the user was somewhere else. */
    var result by mutableStateOf<Page?>(null)
        private set
    var visible = false

    /** Where results go. null = still to be chosen. */
    var to by mutableStateOf<Folder?>(null)
        private set

    fun start(ctx: Context) {
        if (::app.isInitialized) return
        app = ctx.applicationContext
        program = File(app.applicationInfo.nativeLibraryDir, "lib7zz.so")
        val saved = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        split = saved.getInt("split", 0).coerceIn(SPLITS.indices)
        level = saved.getInt("level", 1).coerceIn(LEVELS.indices)
        customSize = saved.getString("size", null) ?: customSize
        customGb = saved.getBoolean("gb", false)
        hideNames = saved.getBoolean("hide", true)
        check = saved.getBoolean("check", true)
        sums = saved.getBoolean("sums", false)
        worker.execute {
            val out = Storage.out(app)
            runCatching { Storage.clean(app, out); Storage.forget(app) }
            main.post { if (to == null) to = out }
        }
    }

    /** The folder for results as it is now. It may have changed since it was picked, or be gone: then it is another one. */
    fun target(): Folder? = Storage.out(app).also { now -> main.post { if (now?.id != to?.id) to = now } }

    fun saveTo(tree: Uri) = worker.execute {
        val folder = Storage.keep(app, tree)
        main.post { to = folder ?: to }
    }

    /**
     * Starts something, unless something else is running. [work] is done on another thread, and
     * what it returns is done on the main thread at the end.
     */
    private fun begin(kind: Kind, title: String = "", failed: (String) -> Unit, work: (Job) -> () -> Unit): Boolean {
        if (job != null) return false
        val new = Job(kind, title, program)
        job = new
        val long = kind == Kind.EXTRACT || kind == Kind.TEST || kind == Kind.PACK
        if (long) { result = null; Keeper.start(app, uris) }
        fun tick() {
            if (job !== new) return
            new.refresh()
            main.postDelayed(::tick, 100)
        }
        tick()
        worker.execute {
            val then = try { work(new) } catch (e: Throwable) { { failed(if (new.seven.stopped) "" else plain(e)) } }
            main.post {
                job = null
                then()
                if (long) Keeper.stop(app)
            }
        }
        return true
    }

    /** Shows what came out, or only says so if the user is somewhere else. */
    private fun show(done: Page) { if (page == Page.WORK) page = done else result = done }

    fun showResult() {
        when {
            job?.kind in listOf(Kind.EXTRACT, Kind.TEST, Kind.PACK) -> page = Page.WORK
            result != null -> { page = result!!; result = null }
        }
    }

    fun home() {
        if (job?.kind in listOf(Kind.LOOK, Kind.UNLOCK, Kind.COUNT)) job?.stop()
        if (page == Page.EXTRACTED || page == Page.MADE) { password = ""; secret = ""; repeated = "" }
        page = Page.HOME
    }

    /** Files that another app shared: archives are opened, anything else is packed. */
    fun receive(new: List<Uri>) {
        if (new.isEmpty()) return
        if (job != null) return Toast.makeText(app, R.string.wait, Toast.LENGTH_LONG).show()
        worker.execute {
            val names = Storage.files(app, new).map { it.name.lowercase() }
            val archives = names.any { it.endsWith(".7z") || it.endsWith(".zip") } || numberedSets(names).isNotEmpty()
            main.post { if (archives) openFiles(new) else packFiles(new) }
        }
    }

    /* ---------------- extracting ---------------- */

    var rows by mutableStateOf<List<Row>>(emptyList())
        private set
    var trouble by mutableStateOf("")           // why nothing could be found or counted
        private set
    var password by mutableStateOf("")
    var wrong by mutableStateOf(false)          // the password was tried and is wrong
    var existing by mutableStateOf(Existing.NEW)
    var delete by mutableStateOf(false)
    var test by mutableStateOf(false)           // was it only a test?
        private set
    var choosing by mutableStateOf<Row?>(null)  // the archive whose files are on the screen
        private set
    /** Files that were picked one by one. Empty if it was a folder. */
    var uris by mutableStateOf<List<Uri>>(emptyList())
        private set
    private var tree: Uri? = null
    private val known = Collections.synchronizedList(mutableListOf<String>())
    private val unfinished = Collections.synchronizedSet(mutableSetOf<String>())

    /** Is there a folder with this name that must be asked about? One that was left unfinished is simply used again. */
    fun taken(parent: Folder, name: String) = keyOf(parent, name) !in unfinished && parent.inUse(name)

    fun openFiles(new: List<Uri>, add: Boolean = false) {
        if (new.isEmpty() || job != null) return
        uris = if (add) (uris + new).distinct() else new
        tree = null
        if (!add) password = ""     // it was for something else
        look(again = add)
    }

    fun openFolder(new: Uri) {
        if (job != null) return
        tree = new
        uris = emptyList()
        password = ""
        look(again = false)
    }

    /** After a job that did not go well: looks again, because the parts may have been replaced. */
    fun retry() {
        if (test && rows.all { it.outcome == null || it.outcome?.result == Result.OK }) { page = Page.CHECK; return }
        val asked = password.isNotEmpty() && rows.any { it.outcome?.message == WRONG_PASSWORD }
        look()
        wrong = asked
    }

    /** Looks for archives in what was picked. [again]: what the user had set for them stays. */
    fun look(again: Boolean = true) {
        fun key(a: Archive) = a.dir + "/" + a.base
        val before = if (again) rows.associateBy { key(it.archive) } else emptyMap()
        val tested = test
        val folder = tree
        val files = uris
        val began = begin(Kind.LOOK, failed = { trouble = it; if (it.isEmpty()) page = Page.HOME }) { job ->
            val stop = { job.seven.stopped }
            val found = if (folder == null) archivesIn(Storage.files(app, files), picked = true) else {
                Storage.hold(app, folder)
                Storage.walk(app, folder, 3, stop) { n -> main.post { job.seen = n } }.first
                    .groupBy({ it.first.substringBeforeLast('/', "") }, { it.second })
                    .flatMap { (dir, list) -> archivesIn(list, dir) }
            }
            val new = found.map { a -> Row(inside(job, a)).also { row -> before[key(a)]?.let { row.keep(it, tested) } } }
            if (stop()) throw Stopped()
            val end = { rows = new }
            end
        }
        if (!began) return
        rows = emptyList(); trouble = ""; wrong = false
        if (!again) { delete = false; existing = Existing.NEW }
        page = Page.CHECK
    }

    private fun inside(job: Job, a: Archive, password: String = ""): Archive = if (a.problem.isNotEmpty()) a else try {
        if (job.seven.stopped) throw Stopped()
        Stage(a, File(Storage.work(app), "look"), Storage::link).use { lookInside(job.seven, a, it, password) }
    } catch (e: Exception) {
        if (job.seven.stopped) throw Stopped() else a.copy(problem = plain(e))
    }

    /** Opens the list of files. If even the names are locked, the password is needed for that. */
    fun choose(row: Row) {
        if (row.archive.entries.isNotEmpty()) { choosing = row; page = Page.FILES; return }
        val tries = (listOf(password) + known).filter { it.isNotEmpty() }.distinct()
        begin(Kind.UNLOCK, failed = { }) { job ->
            var opened: Archive? = null
            for (p in tries) {
                opened = inside(job, row.archive, p).takeIf { it.entries.isNotEmpty() } ?: continue
                known.remove(p); known.add(0, p)
                break
            }
            val end = {
                wrong = opened == null
                if (opened != null) { row.opened(opened); choosing = row; page = Page.FILES }
            }
            end
        }
    }

    fun chosen(files: Set<String>) {
        choosing?.let { row -> row.chosen = files.takeIf { it.size < row.archive.files }; row.on = files.isNotEmpty() }
        page = Page.CHECK
    }

    fun extract(onlyTest: Boolean) {
        val todo = rows.filter { it.on && it.ready }
        if (todo.isEmpty()) return
        val orders = todo.map { Order(it.archive, it.chosen) }
        val (typed, mode, remove) = Triple(password, existing, delete)
        val title = todo.singleOrNull()?.archive?.name ?: app.resources.getQuantityString(R.plurals.archives, todo.size, todo.size)
        val fail = { why: String -> for (row in todo) row.outcome = Outcome(Result.FAIL, why); show(Page.EXTRACTED) }
        val began = begin(if (onlyTest) Kind.TEST else Kind.EXTRACT, title, fail) { job ->
            val folder = if (onlyTest) null else target() ?: throw Failed(app.getString(R.string.folder_gone))
            val outcomes = Extraction(job.seven, Storage.work(app), known, unfinished, Storage::link) { job.latest = it }
                .run(orders, typed, folder, mode, remove)
            val end = { todo.forEachIndexed { i, row -> row.outcome = outcomes[i] }; show(Page.EXTRACTED) }
            end
        }
        if (!began) return
        for (row in rows) row.outcome = null
        test = onlyTest
        page = Page.WORK
    }

    /* ---------------- packing ---------------- */

    var items by mutableStateOf<List<Item>>(emptyList())
        private set
    var name by mutableStateOf("")
    private var named = false                   // typed by the user
    var secret by mutableStateOf("")
    var repeated by mutableStateOf("")
    var hideNames by mutableStateOf(true)
    var split by mutableIntStateOf(0)
    var customSize by mutableStateOf("500")
    var customGb by mutableStateOf(false)
    var level by mutableIntStateOf(1)
    var check by mutableStateOf(true)
    var sums by mutableStateOf(false)
    var made by mutableStateOf<PackResult?>(null)
        private set

    val partSize: Long get() = SPLITS[split].let { if (it >= 0) it else (customSize.toLongOrNull() ?: 0) shl (if (customGb) 30 else 20) }

    fun type(text: String) { name = text; named = true }

    fun packFiles(new: List<Uri>, add: Boolean = false) = count(add) {
        Storage.files(app, new).map { Item(it.name, false, listOf(it.name to it)) }
    }

    fun packFolder(new: Uri, add: Boolean = false) = count(add) { job ->
        Storage.hold(app, new)
        val name = Storage.treeName(app, new) ?: throw Failed(app.getString(R.string.folder_gone))
        val (files, folders) = Storage.walk(app, new, stop = { job.seven.stopped }) { n -> main.post { job.seen = n } }
        listOf(Item(name, true, files, folders))
    }

    private fun count(add: Boolean, find: (Job) -> List<Item>) {
        val began = begin(Kind.COUNT, failed = { trouble = it; if (it.isEmpty() && items.isEmpty()) page = Page.HOME }) { job ->
            val new = find(job)
            val end = { items = items + new; suggest() }
            end
        }
        if (!began) return
        if (!add) { items = emptyList(); named = false; name = "" }
        trouble = ""
        page = Page.NEW
    }

    fun remove(item: Item) { items = items - item; suggest() }

    private fun suggest() {
        if (named) return
        val only = items.singleOrNull()
        val new = when {
            only == null -> app.getString(R.string.archive_name)
            only.folder || '.' !in only.name.drop(1) -> only.name
            else -> only.name.substringBeforeLast('.')
        }
        name = new.map { if (it in "\\/:*?\"<>|" || it < ' ') '_' else it }.joinToString("").take(60).trim()
    }

    fun pack() {
        val order = PackOrder(items, name.trim(), secret, hideNames, LEVELS[level], partSize, check, sums)
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit {
            putInt("split", split); putInt("level", level); putString("size", customSize); putBoolean("gb", customGb)
            putBoolean("hide", hideNames); putBoolean("check", check); putBoolean("sums", sums)
        }
        val began = begin(Kind.PACK, "${order.name}.7z", { made = PackResult("${order.name}.7z", false, it, stopped = it.isEmpty()); show(Page.MADE) }) { job ->
            val folder = target() ?: throw Failed(app.getString(R.string.folder_gone))
            val memory = ActivityManager.MemoryInfo().also { app.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }.availMem
            val r = Packing(job.seven, Storage.work(app), memory, Storage::link) { job.latest = it }.run(order, folder)
            val end = { made = r; show(Page.MADE) }
            end
        }
        if (!began) return
        made = null
        page = Page.WORK
    }

    private const val PREFS = "studio"
}
