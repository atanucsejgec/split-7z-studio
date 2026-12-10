package com.crontel.split7zstudio

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

private val PAGE = 22.dp

/** A draw-only fade + rise entrance (safe to chain after weight()). */
@Composable
private fun Modifier.riseIn(shown: Boolean, delay: Int = 0): Modifier {
    val a by animateFloatAsState(if (shown) 1f else 0f, tween(460, delay), label = "rise")
    return this.graphicsLayer { alpha = a; translationY = (1f - a) * 42f }
}

/* ----------------------------- Home ----------------------------- */

@Composable
fun Home(onExtract: () -> Unit, onCreate: () -> Unit, onAbout: () -> Unit) {
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }
    Column(Modifier.fillMaxSize().background(C.bg).padding(PAGE)) {
        Spacer(Modifier.height(12.dp))
        HomeHero(Modifier.riseIn(shown))
        Spacer(Modifier.height(24.dp))
        ActionPanel(R.drawable.ic_extract, "Extract",
            "Open split archives — even with a missing part",
            Modifier.weight(1f).riseIn(shown, 90), onExtract)
        Spacer(Modifier.height(14.dp))
        ActionPanel(R.drawable.ic_create, "Create",
            "Pack files into an encrypted, split archive",
            Modifier.weight(1f).riseIn(shown, 170), onCreate)
        Spacer(Modifier.height(18.dp))
        HomeFooter(Modifier.riseIn(shown, 250).clickableNoRipple(onAbout))
    }
}

@Composable
private fun HomeHero(modifier: Modifier) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(58.dp).clip(RoundedCornerShape(17.dp)).background(AccentBrush),
            contentAlignment = Alignment.Center) {
            Text("7z", color = Color.White, fontWeight = FontWeight.Black, fontSize = 21.sp)
        }
        Spacer(Modifier.width(15.dp))
        Column {
            Text("Split 7z Studio", color = C.text, fontSize = 25.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(3.dp))
            Text("Split, pack and rescue 7-Zip archives", color = C.dim, fontSize = 13.sp)
        }
    }
}

/** A large, screen-filling action card with a soft watermark. */
@Composable
private fun ActionPanel(icon: Int, title: String, sub: String, modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(C.panel)
            .border(1.dp, C.line, RoundedCornerShape(22.dp)).clickableNoRipple(onClick)
    ) {
        Icon(painterResource(icon), null, tint = C.panel2,
            modifier = Modifier.size(190.dp).align(Alignment.BottomEnd).offset(46.dp, 46.dp))
        Row(Modifier.fillMaxSize().padding(26.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(66.dp).clip(RoundedCornerShape(19.dp)).background(AccentBrush),
                contentAlignment = Alignment.Center) {
                Icon(painterResource(icon), null, tint = Color.White, modifier = Modifier.size(34.dp))
            }
            Spacer(Modifier.width(18.dp))
            Column(Modifier.weight(1f)) {
                Text(title, color = C.text, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(5.dp))
                Text(sub, color = C.dim, fontSize = 13.sp, lineHeight = 18.sp)
            }
            Spacer(Modifier.width(10.dp))
            Icon(painterResource(R.drawable.ic_chevron), null, tint = C.faint, modifier = Modifier.size(22.dp))
        }
    }
}

@Composable
private fun HomeFooter(modifier: Modifier) {
    Text("Powered by 7-Zip 26.06 · AES-256 · About & licenses", color = C.faint, fontSize = 11.sp,
        modifier = modifier.fillMaxWidth(), textAlign = TextAlign.Center)
}

@Composable
private fun BigChoice(icon: Int, title: String, sub: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(C.panel)
            .border(1.dp, C.line, RoundedCornerShape(18.dp))
            .clickableNoRipple(onClick).padding(20.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(54.dp).clip(RoundedCornerShape(14.dp)).background(AccentBrush),
            contentAlignment = Alignment.Center) {
            Icon(painterResource(icon), null, tint = Color.White, modifier = Modifier.size(28.dp))
        }
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = C.text, fontSize = 19.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(3.dp))
            Text(sub, color = C.dim, fontSize = 13.sp, lineHeight = 18.sp)
        }
        Spacer(Modifier.width(10.dp))
        Icon(painterResource(R.drawable.ic_chevron), null, tint = C.faint, modifier = Modifier.size(20.dp))
    }
}

/* ----------------------------- shared bits ----------------------------- */

@Composable
private fun PasswordField(value: String, onChange: (String) -> Unit, label: String = "Password") {
    var show by remember { mutableStateOf(false) }
    OutlinedTextField(
        value = value, onValueChange = onChange, singleLine = true,
        label = { Text(label) },
        visualTransformation = if (show) VisualTransformation.None else PasswordVisualTransformation(),
        trailingIcon = {
            Icon(painterResource(if (show) R.drawable.ic_eye_off else R.drawable.ic_eye), null,
                tint = C.dim, modifier = Modifier.size(22.dp).clickableNoRipple { show = !show })
        },
        shape = RoundedCornerShape(12.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = C.text, unfocusedTextColor = C.text,
            focusedBorderColor = C.accentFrom, unfocusedBorderColor = C.line,
            focusedLabelColor = C.accentFrom, unfocusedLabelColor = C.dim, cursorColor = C.accentFrom),
        modifier = Modifier.fillMaxWidth()
    )
}

@Composable
private fun Toggle(label: String, sub: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickableNoRipple { onChange(!checked) }.padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label, color = C.text, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(2.dp))
            Text(sub, color = C.faint, fontSize = 11.sp)
        }
        Switch(checked = checked, onCheckedChange = onChange,
            colors = SwitchDefaults.colors(checkedTrackColor = C.accentFrom, checkedThumbColor = Color.White,
                uncheckedTrackColor = C.panel2, uncheckedBorderColor = C.line))
    }
}

@Composable
private fun Progress(title: String, pct: Int, sub: String, onCancel: () -> Unit) {
    Column(Modifier.fillMaxSize().background(C.bg).padding(PAGE),
        verticalArrangement = Arrangement.Center) {
        Text(title, color = C.text, fontSize = 19.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        Text(sub, color = C.dim, fontSize = 13.sp, maxLines = 2)
        Spacer(Modifier.height(20.dp))
        val p by animateFloatAsState(pct / 100f, tween(350), label = "progress")
        LinearProgressIndicator(
            progress = { p }, color = C.accentFrom, trackColor = C.line,
            modifier = Modifier.fillMaxWidth().height(10.dp).clip(RoundedCornerShape(5.dp)))
        Spacer(Modifier.height(10.dp))
        Text("$pct%", color = C.dim, fontSize = 13.sp)
        Spacer(Modifier.height(26.dp))
        GhostButton("Cancel", onClick = onCancel)
    }
}

@Composable
private fun TopBar(step: Int, steps: List<String>, onBack: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(painterResource(R.drawable.ic_back), null, tint = C.dim,
            modifier = Modifier.size(24.dp).clickableNoRipple(onBack))
        Spacer(Modifier.width(14.dp))
        StepRail(steps, step)
    }
}

/* ----------------------------- Output folder row ----------------------------- */

@Composable
private fun OutRow(out: Out?, onChange: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(C.panel)
        .border(1.dp, C.line, RoundedCornerShape(12.dp)).clickableNoRipple(onChange)
        .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(painterResource(R.drawable.ic_folder), null, tint = C.accentFrom, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text("Save to", color = C.faint, fontSize = 11.sp)
            Text(out?.label ?: "Choose a folder", color = C.text, fontSize = 14.sp, maxLines = 1)
        }
        Text("Change", color = C.accentFrom, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    }
}

/* ----------------------------- Extract flow ----------------------------- */

private enum class XStep { CHOOSE, PREP, CHECK, WORK, DONE }

@Composable
fun ExtractFlow(zip: SevenZip, onHome: () -> Unit) {
    val ctx = LocalContext.current
    var step by remember { mutableStateOf(XStep.CHOOSE) }
    val archives = remember { mutableStateListOf<Archive>() }
    val sources = remember { mutableMapOf<String, List<Uri>>() }
    var out by remember { mutableStateOf<Out?>(null) }
    var password by remember { mutableStateOf("") }
    var rescue by remember { mutableStateOf(false) }
    var delete by remember { mutableStateOf(false) }
    var pct by remember { mutableStateOf(0) }
    var title by remember { mutableStateOf("") }
    var nowName by remember { mutableStateOf("") }
    var note by remember { mutableStateOf<String?>(null) }
    val stop = remember { AtomicBoolean(false) }
    val scope = rememberCoroutineScope()
    val steps = listOf("Choose", "Check", "Work", "Done")

    LaunchedEffect(Unit) { out = withContext(Dispatchers.IO) { Storage.initialOut(ctx) } }
    DisposableEffect(Unit) { onDispose { stop.set(true); thread { Storage.clearWork(ctx) } } }

    fun load(read: () -> List<Doc>) {
        stop.set(false); archives.clear(); sources.clear(); note = null
        title = "Reading parts…"; nowName = ""; pct = 0; step = XStep.PREP
        scope.launch {
            val r = withContext(Dispatchers.IO) {
                runCatching {
                    val stage = Storage.work(ctx, "in")
                    val map = Storage.stageArchives(ctx, read(), stage, stop) { n, p -> nowName = n; pct = p }
                    title = "Checking…"; nowName = ""
                    val found = zip.collect(stage, depth = 1)
                    found.forEach { runCatching { zip.probe(it) } }
                    map to found
                }
            }
            if (stop.get()) return@launch
            r.onSuccess { (map, found) ->
                sources.putAll(map); archives.addAll(found)
                if (found.isEmpty()) {
                    note = "No split 7z archive found. Pick every part (.001, .002, …), or the folder that holds them."
                    step = XStep.CHOOSE
                } else step = XStep.CHECK
            }.onFailure { note = it.message ?: "Could not read the files"; step = XStep.CHOOSE }
        }
    }

    val pickParts = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) load { Storage.describe(ctx, uris) }
    }
    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) load { Storage.listTree(ctx, uri) }
    }
    val pickOut = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) scope.launch { out = withContext(Dispatchers.IO) { Storage.rememberOut(ctx, uri) } }
    }

    fun extract() {
        val o = out ?: return pickOut.launch(null)
        stop.set(false); pct = 0; title = "Extracting…"; step = XStep.WORK
        scope.launch {
            withContext(Dispatchers.IO) {
                val root = if (o is Out.Dir) o.dir else Storage.work(ctx, "out")
                zip.extract(archives.toList(), password, root, false, false, rescue,
                    onArchive = { a, _, _ -> nowName = a.name; pct = 0 },
                    onPercent = { pct = it })
                for (a in archives) {
                    if (stop.get()) break
                    if (a.result != Status.OK && a.result != Status.PARTIAL) continue
                    if (o is Out.Tree) {
                        val dir = a.outDir ?: continue
                        title = "Saving to ${o.label}…"; nowName = a.name; pct = 0
                        try { Storage.export(ctx, dir, o.uri, stop) { _, p -> pct = p } }
                        catch (e: Exception) {
                            a.result = Status.FAIL; a.message = "Could not save: ${e.message}"; continue
                        }
                    }
                    if (delete && a.result == Status.OK) {
                        val uris = sources[a.first.absolutePath].orEmpty()
                        a.message = if (uris.isNotEmpty() && uris.all { Storage.delete(ctx, it) })
                            "parts deleted" else "could not delete the parts"
                    }
                }
            }
            if (!stop.get()) step = XStep.DONE
        }
    }

    BackHandler {
        when (step) {
            XStep.CHOOSE, XStep.DONE -> onHome()
            XStep.PREP -> { stop.set(true); step = XStep.CHOOSE }
            XStep.CHECK -> step = XStep.CHOOSE
            XStep.WORK -> { stop.set(true); zip.cancel(); step = XStep.CHECK }
        }
    }

    AnimatedContent(step, transitionSpec = { fadeIn(tween(260)) togetherWith fadeOut(tween(170)) },
        label = "xstep") { s ->
    when (s) {
        XStep.CHOOSE -> Column(Modifier.fillMaxSize().background(C.bg).padding(PAGE)) {
            TopBar(0, steps, onHome)
            Spacer(Modifier.height(24.dp))
            Text("What do you want to open?", color = C.text, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(16.dp))
            BigChoice(R.drawable.ic_archive, "Pick the parts", "Select every part: .001, .002, …")
            { pickParts.launch(arrayOf("*/*")) }
            Spacer(Modifier.height(14.dp))
            BigChoice(R.drawable.ic_folder, "A folder", "Scan it for every split archive inside")
            { pickFolder.launch(null) }
            Spacer(Modifier.height(12.dp))
            Text("Android doesn't let apps open the whole Download folder. For files there, use \"Pick the parts\".",
                color = C.faint, fontSize = 12.sp, lineHeight = 17.sp)
            note?.let {
                Spacer(Modifier.height(16.dp))
                Text(it, color = C.warn, fontSize = 13.sp, lineHeight = 18.sp)
            }
        }

        XStep.PREP -> Progress(title, pct, nowName) { stop.set(true); step = XStep.CHOOSE }

        XStep.CHECK -> {
            val locked = archives.any { it.locked }
            Column(Modifier.fillMaxSize().background(C.bg).padding(PAGE)) {
                TopBar(1, steps) { step = XStep.CHOOSE }
                Spacer(Modifier.height(18.dp))
                Text("Found ${archives.size} archive${if (archives.size == 1) "" else "s"}",
                    color = C.text, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(14.dp))
                LazyColumn(Modifier.weight(1f)) {
                    items(archives) { a -> ArchiveRow(a) }
                }
                Spacer(Modifier.height(10.dp))
                if (locked) { PasswordField(password, { password = it }); Spacer(Modifier.height(10.dp)) }
                val anyBroken = archives.any { it.missing.isNotEmpty() || it.problem.isNotEmpty() }
                if (anyBroken) Toggle("Rescue mode", "Save what survives a missing or damaged part", rescue) { rescue = it }
                Toggle("Delete parts after", "Remove the .001, .002 … once extracted", delete) { delete = it }
                Spacer(Modifier.height(10.dp))
                OutRow(out) { pickOut.launch(null) }
                Spacer(Modifier.height(14.dp))
                GradientButton(if (out == null) "Choose folder…" else "Extract",
                    enabled = archives.any { it.problem.isEmpty() },
                    modifier = Modifier.align(Alignment.End)) { extract() }
            }
        }

        XStep.WORK -> Progress(title, pct, nowName) {
            stop.set(true); zip.cancel(); step = XStep.CHECK
        }

        XStep.DONE -> DonePage(
            "Done", archives.map { Triple(it.name, it.result, it.message) }, out?.label, onHome)
    } }
}

@Composable
private fun ArchiveRow(a: Archive) {
    val (tint, icon, note) = when {
        a.problem.isNotEmpty() -> Triple(C.bad, R.drawable.ic_error, a.problem)
        a.missing.isNotEmpty() -> Triple(C.warn, R.drawable.ic_warning, "Missing ${a.missing.size} part(s) — rescue can still help")
        a.locked -> Triple(C.accentFrom, R.drawable.ic_lock, "${a.parts.size} parts · ${humanSize(a.size)} · locked")
        else -> Triple(C.ok, R.drawable.ic_check, "${a.parts.size} parts · ${humanSize(a.size)}" +
            if (a.files > 0) " · ${a.files} files" else "")
    }
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(C.panel)
        .border(1.dp, C.line, RoundedCornerShape(12.dp)).padding(16.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(painterResource(icon), null, tint = tint, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(13.dp))
        Column(Modifier.weight(1f)) {
            Text(a.name, color = C.text, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1)
            Spacer(Modifier.height(2.dp))
            Text(note, color = C.faint, fontSize = 11.sp)
        }
    }
    Spacer(Modifier.height(10.dp))
}

/* ----------------------------- Create flow ----------------------------- */

private enum class CStep { CHOOSE, OPTIONS, WORK, DONE }
private val LEVELS = listOf("Store (no compress)" to 0, "Fast" to 1, "Normal" to 5, "Maximum" to 9)
private val SPLITS = listOf("One file" to 0L, "100 MB" to 100L * 1024 * 1024,
    "1 GB" to 1024L * 1024 * 1024, "4 GB (FAT32)" to 4L * 1000 * 1000 * 1000)

@Composable
fun CreateFlow(zip: SevenZip, onHome: () -> Unit) {
    val ctx = LocalContext.current
    var step by remember { mutableStateOf(CStep.CHOOSE) }
    val files = remember { mutableStateListOf<Doc>() }
    var tree by remember { mutableStateOf<Uri?>(null) }
    var treeLabel by remember { mutableStateOf("") }
    var out by remember { mutableStateOf<Out?>(null) }
    var name by remember { mutableStateOf("archive") }
    var password by remember { mutableStateOf("") }
    var hideNames by remember { mutableStateOf(true) }
    var level by remember { mutableStateOf(5) }
    var split by remember { mutableStateOf(0L) }
    var pct by remember { mutableStateOf(0) }
    var title by remember { mutableStateOf("") }
    var nowName by remember { mutableStateOf("") }
    var result by remember { mutableStateOf<PackResult?>(null) }
    val stop = remember { AtomicBoolean(false) }
    val scope = rememberCoroutineScope()
    val steps = listOf("Choose", "Options", "Work", "Done")

    LaunchedEffect(Unit) { out = withContext(Dispatchers.IO) { Storage.initialOut(ctx) } }
    DisposableEffect(Unit) { onDispose { stop.set(true); thread { Storage.clearWork(ctx) } } }

    val pickFiles = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) scope.launch {
            val docs = withContext(Dispatchers.IO) { Storage.describe(ctx, uris) }
            if (docs.isEmpty()) return@launch
            files.clear(); files.addAll(docs); tree = null
            name = docs.first().name.substringBeforeLast('.').ifBlank { "archive" }
            step = CStep.OPTIONS
        }
    }
    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) scope.launch {
            val n = withContext(Dispatchers.IO) { Storage.treeName(ctx, uri) }
            files.clear(); tree = uri; treeLabel = n; name = n
            step = CStep.OPTIONS
        }
    }
    val pickOut = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) scope.launch { out = withContext(Dispatchers.IO) { Storage.rememberOut(ctx, uri) } }
    }

    fun create() {
        val o = out ?: return pickOut.launch(null)
        val base = name.trim()
        stop.set(false); pct = 0; title = "Reading files…"; nowName = ""; step = CStep.WORK
        scope.launch {
            val r = withContext(Dispatchers.IO) {
                try {
                    val inputs = Storage.stageSources(ctx, files.toList(), tree, Storage.work(ctx, "src"), stop)
                    { n, p -> nowName = n; pct = p }
                    val dir = if (o is Out.Dir) o.dir else Storage.work(ctx, "out")
                    val outFile = Storage.freshArchive(dir, base)
                    title = "Creating archive…"; nowName = outFile.name; pct = 0
                    val res = zip.pack(inputs, outFile, password, hideNames, level, split) { pct = it }
                    if (res.ok && o is Out.Tree) {
                        title = "Saving to ${o.label}…"
                        res.parts.forEach { part -> Storage.export(ctx, part, o.uri, stop) { n, p -> nowName = n; pct = p } }
                    }
                    res
                } catch (e: Exception) {
                    PackResult(File("$base.7z"), message = e.message ?: "Failed")
                } finally { Storage.clearWork(ctx) }
            }
            result = r
            if (!stop.get()) step = CStep.DONE
        }
    }

    BackHandler {
        when (step) {
            CStep.CHOOSE, CStep.DONE -> onHome()
            CStep.OPTIONS -> step = CStep.CHOOSE
            CStep.WORK -> { stop.set(true); zip.cancel(); step = CStep.OPTIONS }
        }
    }

    AnimatedContent(step, transitionSpec = { fadeIn(tween(260)) togetherWith fadeOut(tween(170)) },
        label = "cstep") { s ->
    when (s) {
        CStep.CHOOSE -> Column(Modifier.fillMaxSize().background(C.bg).padding(PAGE)) {
            TopBar(0, steps, onHome)
            Spacer(Modifier.height(24.dp))
            Text("What do you want to pack?", color = C.text, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(16.dp))
            BigChoice(R.drawable.ic_file, "Pick files", "Choose one or more files")
            { pickFiles.launch(arrayOf("*/*")) }
            Spacer(Modifier.height(14.dp))
            BigChoice(R.drawable.ic_folder, "Pick a folder", "Pack a whole folder with everything in it")
            { pickFolder.launch(null) }
        }

        CStep.OPTIONS -> Column(Modifier.fillMaxSize().background(C.bg).padding(PAGE)
            .verticalScroll(rememberScrollState())) {
            TopBar(1, steps) { step = CStep.CHOOSE }
            Spacer(Modifier.height(18.dp))
            Text(if (tree != null) "Folder: $treeLabel" else "${files.size} file(s) selected",
                color = C.dim, fontSize = 13.sp)
            Spacer(Modifier.height(14.dp))
            OutlinedTextField(name, { name = it.replace(Regex("[\\\\/:*?\"<>|]"), "") }, singleLine = true,
                label = { Text("Archive name") }, modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = C.text, unfocusedTextColor = C.text,
                    focusedBorderColor = C.accentFrom, unfocusedBorderColor = C.line,
                    focusedLabelColor = C.accentFrom, unfocusedLabelColor = C.dim, cursorColor = C.accentFrom))
            Spacer(Modifier.height(14.dp))
            PasswordField(password, { password = it }, "Password (optional)")
            if (password.isNotEmpty()) {
                Spacer(Modifier.height(4.dp))
                Toggle("Hide file names", "Encrypt the list of names too (AES-256)", hideNames) { hideNames = it }
            }
            Spacer(Modifier.height(18.dp))
            Text("Compression", color = C.dim, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(8.dp))
            ChipRow(LEVELS.map { it.first }, LEVELS.indexOfFirst { it.second == level }) { level = LEVELS[it].second }
            Spacer(Modifier.height(18.dp))
            Text("Split into", color = C.dim, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(8.dp))
            ChipRow(SPLITS.map { it.first }, SPLITS.indexOfFirst { it.second == split }) { split = SPLITS[it].second }
            Spacer(Modifier.height(18.dp))
            OutRow(out) { pickOut.launch(null) }
            Spacer(Modifier.height(22.dp))
            GradientButton(if (out == null) "Choose folder…" else "Create archive",
                enabled = (files.isNotEmpty() || tree != null) && name.isNotBlank(),
                modifier = Modifier.align(Alignment.End)) { create() }
        }

        CStep.WORK -> Progress(title, pct, nowName) { stop.set(true); zip.cancel(); step = CStep.OPTIONS }

        CStep.DONE -> {
            val r = result
            val nm = r?.outFile?.name ?: "${name.trim()}.7z"
            val rows = if (r != null && r.ok)
                listOf(Triple(nm, Status.OK,
                    "${r.parts.size} part(s) · ${humanSize(r.size)}" + if (r.locked) " · encrypted" else ""))
            else listOf(Triple(nm, Status.FAIL, r?.message?.ifEmpty { null } ?: "Failed"))
            DonePage("Done", rows, if (r?.ok == true) out?.label else null, onHome)
        }
    } }
}

/* ----------------------------- About & licenses ----------------------------- */

@Composable
fun AboutScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    BackHandler(onBack = onBack)
    val version = remember {
        runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: ""
    }
    fun asset(path: String) =
        runCatching { ctx.assets.open(path).bufferedReader().use { it.readText() } }.getOrDefault("")
    val sevenZip = remember { asset("licenses/7-zip-license.txt") }
    val lgpl = remember { asset("licenses/lgpl-2.1.txt") }
    var showLgpl by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().background(C.bg).padding(PAGE).verticalScroll(rememberScrollState())) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(R.drawable.ic_back), null, tint = C.dim,
                modifier = Modifier.size(24.dp).clickableNoRipple(onBack))
            Spacer(Modifier.width(14.dp))
            Text("About & licenses", color = C.text, fontSize = 19.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(20.dp))
        Text("Split 7z Studio $version", color = C.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(6.dp))
        Text("Everything happens on your phone. The app has no internet access, collects no data " +
            "and only sees the files and folders you pick.", color = C.dim, fontSize = 13.sp, lineHeight = 19.sp)
        Spacer(Modifier.height(6.dp))
        Text("Copyright © 2026 Atanu Biswas. Released under the MIT License.",
            color = C.faint, fontSize = 12.sp, lineHeight = 17.sp)

        Spacer(Modifier.height(24.dp))
        Text("7-Zip 26.06", color = C.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(6.dp))
        Text("This app runs the 7-Zip command-line program (7zz) by Igor Pavlov, built for Android " +
            "from the original, unmodified source code. Its source code is available at www.7-zip.org.",
            color = C.dim, fontSize = 13.sp, lineHeight = 19.sp)
        Spacer(Modifier.height(12.dp))
        Text(sevenZip, color = C.faint, fontSize = 11.sp, lineHeight = 15.sp,
            fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace)
        Spacer(Modifier.height(16.dp))
        GhostButton(if (showLgpl) "Hide the GNU LGPL text" else "Show the GNU LGPL 2.1 text") { showLgpl = !showLgpl }
        if (showLgpl) {
            Spacer(Modifier.height(12.dp))
            Text(lgpl, color = C.faint, fontSize = 11.sp, lineHeight = 15.sp,
                fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace)
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun ChipRow(labels: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
        labels.forEachIndexed { i, s ->
            val on = i == selected
            Box(Modifier.clip(RoundedCornerShape(20.dp))
                .background(if (on) AccentBrush else androidx.compose.ui.graphics.SolidColor(C.panel))
                .then(if (on) Modifier else Modifier.border(1.dp, C.line, RoundedCornerShape(20.dp)))
                .clickableNoRipple { onSelect(i) }.padding(horizontal = 15.dp, vertical = 9.dp)) {
                Text(s, color = if (on) Color.White else C.dim, fontSize = 13.sp,
                    fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal)
            }
            Spacer(Modifier.width(8.dp))
        }
    }
}

/* ----------------------------- shared done page ----------------------------- */

@Composable
private fun DonePage(title: String, rows: List<Triple<String, Status, String>>, folder: String?, onHome: () -> Unit) {
    Column(Modifier.fillMaxSize().background(C.bg).padding(PAGE)) {
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)).background(AccentBrush),
                contentAlignment = Alignment.Center) {
                Icon(painterResource(R.drawable.ic_check), null, tint = Color.White, modifier = Modifier.size(24.dp))
            }
            Spacer(Modifier.width(13.dp))
            Text(title, color = C.text, fontSize = 21.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(18.dp))
        LazyColumn(Modifier.weight(1f)) {
            items(rows) { (nm, res, msg) ->
                val tint = when (res) {
                    Status.OK -> C.ok; Status.PARTIAL -> C.warn; Status.SKIP -> C.faint; else -> C.bad
                }
                val icon = when (res) {
                    Status.OK -> R.drawable.ic_check; Status.PARTIAL -> R.drawable.ic_warning
                    Status.SKIP -> R.drawable.ic_close; else -> R.drawable.ic_error
                }
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(C.panel)
                    .border(1.dp, C.line, RoundedCornerShape(12.dp)).padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Icon(painterResource(icon), null, tint = tint, modifier = Modifier.size(22.dp))
                    Spacer(Modifier.width(13.dp))
                    Column(Modifier.weight(1f)) {
                        Text(nm, color = C.text, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                        if (msg.isNotEmpty()) { Spacer(Modifier.height(2.dp)); Text(msg, color = C.faint, fontSize = 11.sp) }
                    }
                }
                Spacer(Modifier.height(10.dp))
            }
        }
        if (folder != null) {
            Text("Saved in: $folder",
                color = C.faint, fontSize = 11.sp)
            Spacer(Modifier.height(12.dp))
        }
        GradientButton("Done", modifier = Modifier.align(Alignment.End), onClick = onHome)
    }
}
