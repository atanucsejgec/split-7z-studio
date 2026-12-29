package com.crontel.split7zstudio

import android.Manifest
import android.content.ClipData
import android.content.Intent
import android.content.res.Resources
import android.os.Build
import android.provider.DocumentsContract
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.selection.triStateToggleable
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TriStateCheckbox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/* ---------------- what was found ---------------- */

@Composable
fun CheckScreen() {
    val rows = Studio.rows
    val looking = Studio.job?.kind == Kind.LOOK
    val addFiles = filesPicker(Studio.uris.lastOrNull()) { Studio.openFiles(it, add = Studio.uris.isNotEmpty()) }
    val otherFolder = folderPicker { Studio.openFolder(it) }
    val target = folderPicker { Studio.saveTo(it) }
    val todo = rows.filter { it.on && it.ready }
    val where by whereItGoes(todo)
    val list = rememberLazyListState()
    val password = remember { FocusRequester() }
    LaunchedEffect(Studio.wrong, rows) {        // the user has to see that, and to type it again
        if (Studio.wrong && rows.isNotEmpty()) { list.animateScrollToItem(0); runCatching { password.requestFocus() } }
    }
    Page(if (rows.isEmpty()) stringResource(R.string.extract) else pluralStringResource(R.plurals.archives_found, rows.size, rows.size), Studio::home,
        bottom = if (rows.none { it.ready }) null else ({
            if (todo.isEmpty()) Soft(stringResource(R.string.nothing_chosen))
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), Arrangement.spacedBy(8.dp)) {
                val free = Studio.job == null && todo.isNotEmpty()
                SideButton(stringResource(R.string.test_only), Modifier.fillMaxHeight(), free) { Studio.extract(onlyTest = true) }
                if (Studio.to == null) MainButton(stringResource(R.string.choose_target), Modifier.weight(1f).fillMaxHeight(), free, target)
                else MainButton(stringResource(R.string.extract_files, chosenText(todo)), Modifier.weight(1f).fillMaxHeight(), free && !where.full) {
                    Studio.extract(onlyTest = false)
                }
            }
        })) { padding ->
        Middle(padding) {
            when {
                looking -> Looking(R.string.looking)
                rows.isEmpty() -> Nothing(Studio.trouble, addFiles, otherFolder)
                else -> LazyColumn(Modifier.fillMaxSize(), list, contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (rows.any { it.archive.locked }) item("password") { Unlock(password) }
                    items(rows) { row -> ArchiveCard(row, many = rows.size > 1) }
                    item("again") {
                        Links(Modifier.padding(start = 16.dp)) {
                            if (Studio.uris.isNotEmpty()) LinkButton(stringResource(R.string.add_files), icon = Icons.plus, enabled = Studio.job == null, onClick = addFiles)
                            else LinkButton(stringResource(R.string.look_again), icon = Icons.again, enabled = Studio.job == null) { Studio.look() }
                        }
                    }
                    if (rows.any { it.ready }) item("options") { Options(todo, where, target) }
                }
            }
        }
    }
}

@Composable
private fun chosenText(todo: List<Row>): String {
    val only = todo.singleOrNull()
    val files = only?.chosen?.size
    return when {
        only == null -> pluralStringResource(R.plurals.archives, todo.size, todo.size)
        files != null -> pluralStringResource(R.plurals.files, files, files)
        else -> only.archive.name
    }
}

@Composable
fun Looking(text: Int) = Column(Modifier.fillMaxSize().padding(24.dp), Arrangement.spacedBy(12.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
    val seen = Studio.job?.seen ?: 0
    CircularProgressIndicator()
    Heading(stringResource(text))
    if (seen > 0) Soft(pluralStringResource(R.plurals.files_seen, seen, seen))
    SideButton(stringResource(R.string.stop)) { Studio.job?.stop() }
}

@Composable
private fun Nothing(trouble: String, files: () -> Unit, folder: () -> Unit) =
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp), Arrangement.spacedBy(8.dp, Alignment.CenterVertically)) {
        Text(stringResource(if (trouble.isEmpty()) R.string.none_title else R.string.trouble_title), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
        Text(trouble.ifEmpty { stringResource(R.string.none_sub) }, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.height(8.dp))
        MainButton(stringResource(R.string.choose_files), Modifier.fillMaxWidth(), onClick = files)
        SideButton(stringResource(R.string.choose_folder), Modifier.fillMaxWidth(), onClick = folder)
    }

@Composable
private fun Unlock(focus: FocusRequester) = Panel {
    var shown by rememberFlag()
    val locked = Studio.rows.filter { it.archive.locked }
    val label = locked.singleOrNull()?.let { stringResource(R.string.password_for, it.archive.name) } ?: pluralStringResource(R.plurals.password_for_many, locked.size, locked.size)
    PasswordField(Studio.password, label, shown, { shown = it }, Modifier.focusRequester(focus), problem = if (Studio.wrong) stringResource(R.string.password_wrong) else "") {
        Studio.password = it; Studio.wrong = false
    }
}

/** An archive: what it is, its parts, and what is wrong with it. */
@Composable
private fun ArchiveCard(row: Row, many: Boolean) {
    val a = row.archive
    val again = if (a.split) a.gaps.map { it.name } else emptyList()
    val pick = row.ready && (a.files > 1 || a.hidden)
    Panel(below = if (pick || again.isNotEmpty()) 4.dp else 16.dp) { Facts(row, many, again, pick) }
}

@Composable
private fun Facts(row: Row, many: Boolean, again: List<String>, pick: Boolean) {
    val a = row.archive
    val tick = if (!many || !row.ready) Modifier else
        Modifier.toggleable(row.on, role = Role.Checkbox) { row.on = it }
    Row(tick.fillMaxWidth().heightIn(min = 32.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        if (many && row.ready) Checkbox(row.on, null)
        Column(Modifier.weight(1f)) {
            Text(a.name, maxLines = 3, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
            State(a)
        }
    }
    if (a.split) Strip(pieces(a), Modifier.padding(top = 12.dp))
    Soft(details(row), Modifier.padding(top = 8.dp))
    val note = if (a.problem.isEmpty()) gaps(row) else a.problem
    if (note.isNotEmpty()) SelectionContainer { Soft(note, Modifier.padding(top = 4.dp), MaterialTheme.colorScheme.onSurface) }
    if (again.isNotEmpty() || pick) Links(Modifier.padding(top = 4.dp)) {
        if (pick) LinkButton(stringResource(R.string.choose_files), enabled = Studio.job == null) {
            if (a.hidden && a.entries.isEmpty() && Studio.password.isEmpty()) Studio.wrong = true
            Studio.choose(row)
        }
        if (again.isNotEmpty()) CopyNames(again)
    }
}

@Composable
private fun State(a: Archive) {
    val scheme = MaterialTheme.colorScheme
    val missing = a.gaps.count { it.missing }
    val short = a.gaps.size - missing
    when {
        a.problem.isNotEmpty() -> Status(Icons.cross, stringResource(R.string.not_possible), scheme.error)
        a.gaps.isNotEmpty() -> Status(Icons.alert, pluralStringResource(
            if (short == 0) R.plurals.parts_missing else if (missing == 0) R.plurals.parts_short else R.plurals.parts_wrong, a.gaps.size, a.gaps.size), scheme.tertiary)
        a.locked -> Status(Icons.lock, stringResource(R.string.needs_password), scheme.onSurfaceVariant)
        else -> Status(Icons.check, stringResource(R.string.ready), scheme.extra.ok)
    }
}

@Composable
private fun details(row: Row): String {
    val a = row.archive
    val chosen = row.chosen
    val all = pluralStringResource(R.plurals.files, a.files, a.files)
    val files = if (chosen == null) all else stringResource(R.string.some_of, chosen.size, all)
    val size = if (chosen == null) a.unpacked else remember(chosen, a) { a.entries.sumOf { if (it.path in chosen) it.size else 0 } }
    return listOfNotNull(
        if (a.files == 0) null else stringResource(R.string.unpacked, files, humanSize(size)),
        if (a.split) stringResource(R.string.in_parts, pluralStringResource(R.plurals.parts, a.parts.size, a.parts.size), humanSize(a.size))
        else stringResource(R.string.packed, humanSize(a.size)),
        if (a.dir.isEmpty()) null else stringResource(R.string.in_folder, a.dir),
    ).joinToString("\u00A0· ")        // a new line does not begin with the dot
}

/** Which parts are missing, and how much can be saved all the same. */
@Composable
private fun gaps(row: Row): String {
    val a = row.archive
    if (a.gaps.isEmpty()) return ""
    val (missing, short) = a.gaps.partition { it.missing }
    val (lost, sure) = row.risk
    val files = pluralStringResource(R.plurals.files, a.files, a.files)
    return listOfNotNull(
        if (missing.isEmpty()) null else stringResource(R.string.missing_list, some(missing.map { it.number })),
        if (short.isEmpty()) null else stringResource(R.string.short_list, some(short.map { it.number })),
        if (a.files == 0) stringResource(R.string.can_save_unknown) else stringResource(if (sure) R.string.can_save else R.string.can_save_least, a.files - lost.size, files),
    ).joinToString("\n")
}

/** The first few names, and how many more there are. */
@Composable
private fun some(names: List<String>, most: Int = 8): String = names.take(most).joinToString(", ").let {
    if (names.size > most) stringResource(R.string.and_more, it, names.size - most) else it
}

@Composable
private fun CopyNames(names: List<String>) {
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    var copied by rememberFlag()
    LinkButton(stringResource(if (copied) R.string.copied else R.string.copy_names), icon = if (copied) Icons.check else Icons.copy) {
        scope.launch { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("", names.joinToString("\n")))); copied = true }
    }
}

/* ---------------- where it goes ---------------- */

/** [taken]: names of folders that are there already. [full]: there is not enough space. */
private class Where(val taken: Int = 0, val needed: Long = 0, val free: Long? = null) { val full get() = free != null && needed > free }

@Composable
private fun whereItGoes(todo: List<Row>): androidx.compose.runtime.State<Where> {
    val to = Studio.to
    val needed = todo.sumOf { row -> row.chosen?.let { some -> row.archive.entries.sumOf { if (it.path in some) it.size else 0 } } ?: row.archive.unpacked }
    val names = todo.map { it.archive.folder }
    // the user may come back from another app after making room or deleting a folder there
    val front = LocalLifecycleOwner.current.lifecycle.currentStateAsState().value == Lifecycle.State.RESUMED
    return produceState(Where(), to, names, needed, front) {
        if (front) value = withContext(Dispatchers.IO) {
            runCatching { val now = Studio.target(); Where(names.distinct().count { now != null && Studio.taken(now, now.allowed(it)) }, needed, now?.free()) }.getOrDefault(Where())
        }
    }
}

@Composable
private fun Options(todo: List<Row>, where: Where, onTarget: () -> Unit) = Panel {
    SaveTo(onTarget)
    if (where.full) Status(Icons.alert, stringResource(R.string.no_room, humanSize(where.needed), humanSize(where.free ?: 0)), MaterialTheme.colorScheme.tertiary, Modifier.padding(vertical = 8.dp))
    if (where.taken > 0) {
        HorizontalDivider(Modifier.padding(vertical = 12.dp), color = MaterialTheme.colorScheme.outlineVariant)
        Heading(stringResource(if (where.taken == 1) R.string.folder_exists else R.string.folders_exist))
        for ((mode, text) in listOf(Existing.NEW to R.string.existing_new, Existing.REPLACE to R.string.existing_replace, Existing.SKIP to R.string.existing_skip))
            Row(Modifier.fillMaxWidth().selectable(Studio.existing == mode, role = Role.RadioButton) { Studio.existing = mode }.heightIn(min = 48.dp),
                Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                RadioButton(Studio.existing == mode, null)
                Text(stringResource(text), style = MaterialTheme.typography.bodyMedium)
            }
    }
    if (todo.any { row -> row.archive.parts.all { (it.source as? DocSource)?.deletable == true } }) {
        HorizontalDivider(Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.outlineVariant)
        Toggle(if (todo.any { it.archive.split }) stringResource(R.string.delete_parts) else pluralStringResource(R.plurals.delete_archives, todo.size), stringResource(R.string.delete_parts_sub), Studio.delete) { Studio.delete = it }
    }
}

/* ---------------- choosing files ---------------- */

@Composable
fun FilesScreen() {
    val row = Studio.choosing ?: return
    val all = remember(row) { row.archive.entries.filter { !it.folder } }
    var chosen by remember(row) { mutableStateOf(row.chosen ?: all.map { it.path }.toSet()) }
    var text by rememberSaveable { mutableStateOf("") }
    // every folder with its files, or with those that are searched for
    val folders by produceState<Folders?>(null, all, text) {
        value = withContext(Dispatchers.Default) { Folders(all.filter { it.path.contains(text.trim(), ignoreCase = true) }) }
    }
    fun shown() = folders?.files.orEmpty().values.flatten().map { it.path }
    Page(row.archive.name, { Studio.page = Page.CHECK }, bottom = {
        MainButton(if (chosen.isEmpty()) stringResource(R.string.use_none) else
            stringResource(R.string.use_files, pluralStringResource(R.plurals.files, chosen.size, chosen.size), humanSize(remember(chosen) { all.sumOf { if (it.path in chosen) it.size else 0 } })),
            Modifier.fillMaxWidth(), chosen.isNotEmpty()) { Studio.chosen(chosen) }
    }) { padding ->
        Middle(padding) {
            Column(Modifier.fillMaxSize()) {
                OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth().padding(horizontal = 16.dp), placeholder = { Text(stringResource(R.string.search)) },
                    singleLine = true, shape = MaterialTheme.shapes.medium, leadingIcon = { Icon(Icons.search, null) },
                    trailingIcon = if (text.isEmpty()) null else ({ IconAction(Icons.cross, stringResource(R.string.clear)) { text = "" } }))
                Row(Modifier.padding(horizontal = 4.dp)) {
                    LinkButton(stringResource(R.string.select_all)) { chosen = chosen + shown() }
                    LinkButton(stringResource(R.string.select_none)) { chosen = chosen - shown().toSet() }
                }
                if (folders?.files?.isEmpty() == true) Soft(stringResource(R.string.no_match, text.trim()), Modifier.padding(16.dp))
                LazyColumn(Modifier.fillMaxSize()) {
                    for ((folder, files) in folders?.files.orEmpty()) {
                        if (folder.isNotEmpty()) item("$folder/") {
                            val paths = folders?.within?.get(folder).orEmpty()      // also what is in its folders
                            val on = paths.count { it in chosen }
                            FolderRow(folder, if (on == 0) ToggleableState.Off else if (on == paths.size) ToggleableState.On else ToggleableState.Indeterminate) {
                                chosen = if (on == paths.size) chosen - paths.toSet() else chosen + paths
                            }
                        }
                        items(files, key = { it.path }) { e -> FileRow(e, e.path in chosen, folder.isNotEmpty()) { chosen = if (it) chosen + e.path else chosen - e.path } }
                    }
                }
            }
        }
    }
}

@Composable
private fun FolderRow(path: String, on: ToggleableState, onClick: () -> Unit) =
    Row(Modifier.fillMaxWidth().triStateToggleable(on, role = Role.Checkbox, onClick = onClick).heightIn(min = 52.dp).padding(horizontal = 16.dp, vertical = 8.dp),
        Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
        TriStateCheckbox(on, null)
        Icon(Icons.folder, null, Modifier.size(20.dp), MaterialTheme.colorScheme.onSurfaceVariant)
        Text(path, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
    }

@Composable
private fun FileRow(e: Entry, on: Boolean, inside: Boolean, onChange: (Boolean) -> Unit) =
    Row(Modifier.fillMaxWidth().toggleable(on, role = Role.Checkbox, onValueChange = onChange).heightIn(min = 48.dp)
        .padding(start = if (inside) 40.dp else 16.dp, end = 16.dp, top = 8.dp, bottom = 8.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
        Checkbox(on, null)
        Text(e.path.substringAfterLast('/'), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Soft(humanSize(e.size))
    }

/* ---------------- working ---------------- */

@Composable
fun workTitle(job: Job) = stringResource(when (job.kind) { Kind.PACK -> R.string.packing; Kind.TEST -> R.string.testing; else -> R.string.extracting })

@Composable
fun WorkScreen() {
    val job = remember { Studio.job } ?: return     // when it is over, the next page fades in over this one
    val step = job.step
    val share = step?.share ?: 0f
    Page(workTitle(job), Studio::home, bottom = {
        SideButton(stringResource(if (job.stopping) R.string.stopping else R.string.stop), Modifier.fillMaxWidth(), !job.stopping) { job.stop() }
    }) { padding ->
        Middle(padding) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), Arrangement.spacedBy(12.dp, Alignment.CenterVertically)) {
                Panel(Modifier.semantics(mergeDescendants = true) { progressBarRangeInfo = ProgressBarRangeInfo(share, 0f..1f) }) {
                    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp)) {
                        Text(job.what, Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                        if (step != null && step.count > 1) Soft(stringResource(R.string.of, step.index, step.count))
                    }
                    Strip(workPieces(job, step), Modifier.padding(top = 16.dp), share, 32.dp)
                    Text(stringResource(R.string.percent, job.percent), Modifier.padding(top = 12.dp), style = MaterialTheme.typography.displaySmall)
                    Text(if (job.stopping) stringResource(R.string.stopping) else if (step == null) stringResource(R.string.starting) else
                        job.left.replaceFirstChar { it.uppercase() }.ifEmpty { "\u00A0" }, style = MaterialTheme.typography.bodyMedium)
                    Text(step?.doing.orEmpty(), Modifier.padding(top = 4.dp), MaterialTheme.colorScheme.extra.muted, maxLines = 1, overflow = TextOverflow.StartEllipsis,
                        style = MaterialTheme.typography.bodySmall)
                }
                Soft(stringResource(R.string.leave), Modifier.padding(horizontal = 4.dp))
                AskToNotify()
            }
        }
    }
}

/** The parts of what is worked on: all the archives, or the parts that the new one will have. */
@Composable
private fun workPieces(job: Job, step: Step?): List<Piece> = remember(job, step?.index) {
    if (job.kind == Kind.PACK) {
        val size = maxOf(Studio.items.sumOf { it.size }, 1)
        val each = Studio.partSize
        val n = if (each > 0) partsNeeded(size, Studio.items.sumOf { it.files.size }, each).coerceIn(1, 5000).toInt() else 1
        if (n == 1) listOf(Piece("", size)) else List(n) { Piece("", if (it < n - 1) each else maxOf(size - each * (n - 1), 1), number = ".%03d".format(java.util.Locale.ROOT, it + 1)) }
    } else {
        val todo = Studio.rows.filter { it.on && it.ready }
        // with one archive: its parts, with several: one piece for each of them
        todo.singleOrNull()?.let { pieces(it.archive) } ?: todo.mapIndexed { i, row -> Piece(row.archive.name, maxOf(row.archive.unpacked, row.archive.size), number = "${i + 1}") }
    }
}

@Composable
private fun AskToNotify() {
    val ctx = LocalContext.current
    var ask by rememberSaveable { mutableStateOf(!Keeper.allowed(ctx)) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ask = false }
    if (ask && Build.VERSION.SDK_INT >= 33) Row(verticalAlignment = Alignment.CenterVertically) {
        Soft(stringResource(R.string.notify_ask), Modifier.weight(1f).padding(start = 4.dp))
        LinkButton(stringResource(R.string.allow)) { launcher.launch(Manifest.permission.POST_NOTIFICATIONS) }
    }
}

/* ---------------- what came out ---------------- */

class Told(val title: String, val text: String, val stopped: Boolean = false)

/** The whole result in two lines. */
fun summary(res: Resources, rows: List<Row>, test: Boolean): Told {
    val all = rows.mapNotNull { it.outcome }
    fun count(vararg kinds: Result) = all.count { it.result in kinds }
    val good = count(Result.OK)
    val part = count(Result.PARTIAL)
    val bad = all.size - good - part
    val files = all.filter { it.result == Result.OK }.sumOf { it.wanted }
    return when {
        count(Result.STOPPED) > 0 -> Told(res.getString(R.string.stopped_title),
            res.getString(if (test) R.string.only_test else if (good + part > 0) R.string.stopped_sub else R.string.stopped_none), stopped = true)
        bad + part == 0 -> Told(res.getQuantityString(if (test) R.plurals.tested_title else R.plurals.extracted_title, good, good),
            if (test) res.getString(R.string.only_test) else res.getString(R.string.all_fine, res.getQuantityString(R.plurals.files, files, files)))
        all.size == 1 && bad == 1 -> Told(res.getString(R.string.failed_title), "")
        else -> Told(res.getString(if (part > 0) R.string.damaged_title else R.string.problems_title), listOfNotNull(
            if (good == 0) null else res.getString(if (test) R.string.sum_tested else R.string.sum_extracted, good),
            if (part == 0 || all.size == 1) null else res.getString(R.string.sum_partly, part),
            if (bad == 0) null else res.getString(R.string.sum_failed, bad),
            if (part == 0) null else res.getString(when {
                all.any { it.unsure && it.suspects.isNotEmpty() } -> R.string.download_part
                rows.any { toDownload(it).isNotEmpty() } -> R.string.download_parts
                else -> R.string.download_archive
            }),
        ).joinToString(". "))
    }
}

/** The number a part carries: ".003" */
private fun ending(name: String) = "." + name.substringAfterLast('.')

/** The parts that are not there, not whole or damaged, in their order. */
private fun toDownload(row: Row): List<String> {
    val a = row.archive
    val wrong = a.gaps.map { it.name }.toSet() + row.outcome?.suspects.orEmpty()
    return if (a.split) a.parts.map { it.name }.filter { it in wrong } else emptyList()
}

@Composable
fun ExtractedScreen() {
    val rows = remember { Studio.rows.filter { it.outcome != null } }
    val told = summary(LocalResources.current, rows, Studio.test)
    val good = rows.filter { it.outcome?.folder != null }
    val wrong = rows.any { it.outcome?.result != Result.OK }
    Page(stringResource(if (Studio.test) R.string.test_only else R.string.extract), Studio::home, bottom = {
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), Arrangement.spacedBy(8.dp)) {
            val m = Modifier.weight(1f).fillMaxHeight()
            if (wrong || Studio.test) SideButton(stringResource(if (Studio.test && !wrong) R.string.extract else R.string.try_again), m) { Studio.retry() }
            else SideButton(stringResource(R.string.done), m, onClick = Studio::home)
            if (good.isNotEmpty()) MainButton(stringResource(R.string.open_folder), m, onClick = opener(good.singleOrNull()?.outcome?.folder))
            else MainButton(stringResource(R.string.done), m, onClick = Studio::home)
        }
    }) { padding ->
        Middle(padding) {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                item("told") {
                    Column(Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }.padding(bottom = 4.dp)) {
                        Text(told.title, Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineSmall)
                        if (told.text.isNotEmpty()) Text(told.text, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                    }
                }
                items(rows) { OutcomeCard(it) }
            }
        }
    }
}

/** Opens a folder in the phone's file manager. [name]: a folder in the one for the results. */
@Composable
fun opener(name: String?): () -> Unit {
    val ctx = LocalContext.current
    val res = LocalResources.current
    return click@{
        val to = Studio.to ?: return@click
        val folder = if (name == null) to else runCatching { to.open(name) }.getOrDefault(to)
        val uri = Storage.viewable(folder)
        fun view(type: String) = runCatching {
            ctx.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, type).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
        }.isSuccess
        if (uri == null || !view(DocumentsContract.Document.MIME_TYPE_DIR))
            Toast.makeText(ctx, res.getString(R.string.no_viewer, listOfNotNull(to.label, name).joinToString("/")), Toast.LENGTH_LONG).show()
    }
}

@Composable
private fun OutcomeCard(row: Row) {
    val o = remember { row.outcome } ?: return
    val again = if (o.result == Result.PARTIAL) toDownload(row) else emptyList()
    Panel(below = if (again.isEmpty()) 16.dp else 4.dp) { Came(row, o, again) }
}

@Composable
private fun Came(row: Row, o: Outcome, again: List<String>) {
    val a = row.archive
    val scheme = MaterialTheme.colorScheme
    val test = Studio.test
    val (icon: ImageVector, words: String, colour: Color) = when (o.result) {
        Result.OK -> Triple(Icons.check, stringResource(if (test) R.string.outcome_tested else R.string.outcome_ok), scheme.extra.ok)
        Result.PARTIAL -> Triple(Icons.alert, stringResource(if (test) R.string.outcome_partly_test else R.string.outcome_partly, o.saved,
            pluralStringResource(R.plurals.files, o.wanted, o.wanted)), scheme.tertiary)
        Result.SKIP -> Triple(Icons.cross, stringResource(R.string.outcome_skipped), scheme.onSurfaceVariant)
        Result.STOPPED -> Triple(Icons.cross, stringResource(R.string.stopped_title), scheme.onSurfaceVariant)
        Result.FAIL -> Triple(Icons.cross, stringResource(R.string.outcome_failed), scheme.error)
    }
    Text(a.name, maxLines = 3, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
    Status(icon, words, colour)
    if (a.split) Strip(pieces(a, o.suspects, o.unsure), Modifier.padding(top = 12.dp), if (o.result == Result.OK || o.result == Result.PARTIAL) 1f else 0f)
    val maybe = if (o.unsure) again.filter { it in o.suspects } else emptyList()
    val certain = again - maybe.toSet()
    val lines = listOfNotNull(
        if (o.folder == null || test) null else stringResource(R.string.saved_in, "${Studio.to?.label}/${o.folder}"),
        if (o.damaged.isEmpty()) null else stringResource(R.string.damaged_list, some(o.damaged.map { it.substringAfterLast('/') }, 4)),
        if (o.damaged.size <= 4 || test) null else stringResource(R.string.damaged_report, REPORT),
        if (certain.isEmpty()) null else stringResource(R.string.download_again, some(certain.map(::ending))),
        if (maybe.isEmpty()) null else stringResource(if (maybe.size == 1) R.string.probably_damaged else R.string.one_is_damaged, some(maybe.map(::ending))),
        if (o.result == Result.PARTIAL || o.result == Result.STOPPED) null else o.message.ifEmpty { null },
        if (o.lost == 0) null else pluralStringResource(R.plurals.links_lost, o.lost, o.lost),
        if (o.deleted) stringResource(if (a.split) R.string.parts_deleted else R.string.archive_deleted) else null,
    )
    if (lines.isNotEmpty()) SelectionContainer { Soft(lines.joinToString("\n"), Modifier.padding(top = 8.dp)) }
    if (again.isNotEmpty()) Links { CopyNames(again) }
}
