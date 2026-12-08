package com.crontel.split7zstudio

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/* ----------------------------- Home ----------------------------- */

@Composable
fun Home(onExtract: () -> Unit, onCreate: () -> Unit) {
    Column(Modifier.fillMaxSize().background(C.bg).padding(20.dp)) {
        Brand("Split, pack and rescue 7-Zip archives")
        Spacer(Modifier.height(28.dp))
        BigChoice(Icons.Default.Unarchive, "Extract", "Open split archives — even with a missing part", onExtract)
        Spacer(Modifier.height(16.dp))
        BigChoice(Icons.Default.Inventory2, "Create", "Pack files into an encrypted, split archive", onCreate)
        Spacer(Modifier.weight(1f))
        Text("Powered by 7-Zip 23.01 · AES-256", color = C.faint, fontSize = 11.sp,
            modifier = Modifier.align(Alignment.CenterHorizontally))
    }
}

@Composable
private fun BigChoice(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, sub: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(C.panel)
            .clickableNoRipple(onClick).padding(20.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(52.dp).clip(RoundedCornerShape(13.dp)).background(AccentBrush),
            contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = Color.White, modifier = Modifier.size(28.dp))
        }
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = C.text, fontSize = 19.sp, fontWeight = FontWeight.Bold)
            Text(sub, color = C.dim, fontSize = 13.sp)
        }
        Icon(Icons.Default.ChevronRight, null, tint = C.faint, modifier = Modifier.size(24.dp))
    }
}

/* ----------------------------- Permission gate ----------------------------- */

@Composable
fun PermissionGate(onRequest: () -> Unit) {
    Column(Modifier.fillMaxSize().background(C.bg).padding(28.dp),
        verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(64.dp).clip(RoundedCornerShape(16.dp)).background(AccentBrush),
            contentAlignment = Alignment.Center) {
            Icon(Icons.Default.Folder, null, tint = Color.White, modifier = Modifier.size(34.dp))
        }
        Spacer(Modifier.height(20.dp))
        Text("Allow access to your files", color = C.text, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(10.dp))
        Text("Split 7z Studio works directly on your archives in Downloads and other folders, " +
            "so it needs permission to read and write your files. Nothing leaves your phone.",
            color = C.dim, fontSize = 14.sp,
            modifier = Modifier.fillMaxWidth(), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        Spacer(Modifier.height(24.dp))
        GradientButton("Grant access", onClick = onRequest)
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
            Icon(if (show) Icons.Default.VisibilityOff else Icons.Default.Visibility, null,
                tint = C.dim, modifier = Modifier.clickableNoRipple { show = !show })
        },
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = C.text, unfocusedTextColor = C.text,
            focusedBorderColor = C.accentFrom, unfocusedBorderColor = C.line,
            focusedLabelColor = C.accentFrom, unfocusedLabelColor = C.dim, cursorColor = C.accentFrom),
        modifier = Modifier.fillMaxWidth()
    )
}

@Composable
private fun Toggle(label: String, sub: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickableNoRipple { onChange(!checked) }.padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label, color = C.text, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Text(sub, color = C.faint, fontSize = 11.sp)
        }
        Switch(checked = checked, onCheckedChange = onChange,
            colors = SwitchDefaults.colors(checkedTrackColor = C.accentFrom, checkedThumbColor = Color.White))
    }
}

@Composable
private fun Progress(title: String, pct: Int, sub: String, onCancel: () -> Unit) {
    Column(Modifier.fillMaxSize().background(C.bg).padding(24.dp),
        verticalArrangement = Arrangement.Center) {
        Text(title, color = C.text, fontSize = 18.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(6.dp))
        Text(sub, color = C.dim, fontSize = 13.sp, maxLines = 2)
        Spacer(Modifier.height(18.dp))
        LinearProgressIndicator(
            progress = { pct / 100f }, color = C.accentFrom, trackColor = C.line,
            modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)))
        Spacer(Modifier.height(8.dp))
        Text("$pct%", color = C.dim, fontSize = 13.sp)
        Spacer(Modifier.height(24.dp))
        GhostButton("Cancel", onClick = onCancel)
    }
}

@Composable
private fun TopBar(step: Int, steps: List<String>, onBack: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Default.ArrowBack, null, tint = C.dim,
            modifier = Modifier.size(24.dp).clickableNoRipple(onBack))
        Spacer(Modifier.width(14.dp))
        StepRail(steps, step)
    }
}

/* ----------------------------- Extract flow ----------------------------- */

private enum class XStep { CHOOSE, CHECK, WORK, DONE }

@Composable
fun ExtractFlow(zip: SevenZip, onHome: () -> Unit) {
    var step by remember { mutableStateOf(XStep.CHOOSE) }
    var picker by remember { mutableStateOf<PickMode?>(null) }
    val archives = remember { mutableStateListOf<Archive>() }
    var source by remember { mutableStateOf<File?>(null) }
    var outDir by remember { mutableStateOf<File?>(null) }
    var password by remember { mutableStateOf("") }
    var rescue by remember { mutableStateOf(false) }
    var delete by remember { mutableStateOf(false) }
    var pct by remember { mutableStateOf(0) }
    var nowName by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val steps = listOf("Choose", "Check", "Work", "Done")

    if (picker != null) {
        FileBrowser(
            if (picker == PickMode.FIRST_PART) "Pick a .001 part" else "Pick a folder",
            picker!!,
            onPick = { files ->
                val m = picker!!; picker = null
                if (m == PickMode.FOLDER && step == XStep.CHECK) { outDir = files.first() }
                else {
                    source = files.first()
                    archives.clear()
                    scope.launch {
                        val found = withContext(Dispatchers.IO) {
                            val list = zip.collect(files.first())
                            list.forEach { runCatching { zip.probe(it) } }
                            list
                        }
                        archives.addAll(found)
                        outDir = files.first().let { if (it.isDirectory) it else it.parentFile }
                        step = XStep.CHECK
                    }
                }
            },
            onCancel = { picker = null }
        )
        return
    }

    when (step) {
        XStep.CHOOSE -> Column(Modifier.fillMaxSize().background(C.bg).padding(20.dp)) {
            TopBar(0, steps, onHome)
            Spacer(Modifier.height(22.dp))
            Text("What do you want to open?", color = C.text, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(16.dp))
            BigChoice(Icons.Default.Folder, "A folder", "Scan it for every split archive inside")
            { picker = PickMode.FOLDER }
            Spacer(Modifier.height(12.dp))
            BigChoice(Icons.Default.Topic, "A single archive", "Pick the .001 part directly")
            { picker = PickMode.FIRST_PART }
        }

        XStep.CHECK -> {
            val locked = archives.any { it.locked }
            Column(Modifier.fillMaxSize().background(C.bg).padding(20.dp)) {
                TopBar(1, steps) { step = XStep.CHOOSE }
                Spacer(Modifier.height(16.dp))
                Text("Found ${archives.size} archive${if (archives.size == 1) "" else "s"}",
                    color = C.text, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(12.dp))
                LazyColumn(Modifier.weight(1f)) {
                    items(archives) { a -> ArchiveRow(a) }
                }
                Spacer(Modifier.height(8.dp))
                if (locked) { PasswordField(password, { password = it }); Spacer(Modifier.height(10.dp)) }
                val anyBroken = archives.any { it.missing.isNotEmpty() || it.problem.isNotEmpty() }
                if (anyBroken) Toggle("Rescue mode", "Save what survives a missing or damaged part", rescue) { rescue = it }
                Toggle("Delete parts after", "Remove the .001, .002 … once extracted", delete) { delete = it }
                Spacer(Modifier.height(12.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    GhostButton("Output…") { picker = PickMode.FOLDER }
                    Spacer(Modifier.width(10.dp))
                    GradientButton("Extract", enabled = archives.any { it.problem.isEmpty() }) {
                        pct = 0; step = XStep.WORK
                        scope.launch {
                            withContext(Dispatchers.IO) {
                                zip.extract(archives.toList(), password, outDir, delete, false, rescue,
                                    onArchive = { a, _, _ -> nowName = a.name; pct = 0 },
                                    onPercent = { pct = it })
                            }
                            step = XStep.DONE
                        }
                    }
                }
            }
        }

        XStep.WORK -> Progress("Extracting…", pct, nowName) {
            zip.cancel(); step = XStep.CHECK
        }

        XStep.DONE -> DonePage(
            "Done", archives.map { Triple(it.name, it.result, it.message) },
            outDir?.absolutePath, onHome)
    }
}

@Composable
private fun ArchiveRow(a: Archive) {
    val (tint, icon, note) = when {
        a.problem.isNotEmpty() -> Triple(C.bad, Icons.Default.Error, a.problem)
        a.missing.isNotEmpty() -> Triple(C.warn, Icons.Default.Warning, "Missing ${a.missing.size} part(s) — rescue can still help")
        a.locked -> Triple(C.accentFrom, Icons.Default.Lock, "${a.parts.size} parts · ${humanSize(a.size)} · locked")
        else -> Triple(C.ok, Icons.Default.CheckCircle, "${a.parts.size} parts · ${humanSize(a.size)}" +
            if (a.files > 0) " · ${a.files} files" else "")
    }
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(C.panel)
        .padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(a.name, color = C.text, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1)
            Text(note, color = C.faint, fontSize = 11.sp)
        }
    }
    Spacer(Modifier.height(8.dp))
}

/* ----------------------------- Create flow ----------------------------- */

private enum class CStep { CHOOSE, OPTIONS, WORK, DONE }
private val LEVELS = listOf("Store (no compress)" to 0, "Fast" to 1, "Normal" to 5, "Maximum" to 9)
private val SPLITS = listOf("One file" to 0L, "100 MB" to 100L * 1024 * 1024,
    "1 GB" to 1024L * 1024 * 1024, "4 GB (FAT32)" to 4L * 1000 * 1000 * 1000)

@Composable
fun CreateFlow(zip: SevenZip, onHome: () -> Unit) {
    var step by remember { mutableStateOf(CStep.CHOOSE) }
    var pickMany by remember { mutableStateOf(false) }
    val sources = remember { mutableStateListOf<File>() }
    var name by remember { mutableStateOf("archive") }
    var password by remember { mutableStateOf("") }
    var hideNames by remember { mutableStateOf(true) }
    var level by remember { mutableStateOf(5) }
    var split by remember { mutableStateOf(0L) }
    var pct by remember { mutableStateOf(0) }
    var result by remember { mutableStateOf<PackResult?>(null) }
    val scope = rememberCoroutineScope()
    val steps = listOf("Choose", "Options", "Work", "Done")

    if (pickMany) {
        FileBrowser("Pick files & folders", PickMode.MANY,
            onPick = { sources.clear(); sources.addAll(it); pickMany = false
                if (name == "archive") name = it.first().nameWithoutExtension.ifEmpty { "archive" }
                step = CStep.OPTIONS },
            onCancel = { pickMany = false })
        return
    }

    when (step) {
        CStep.CHOOSE -> Column(Modifier.fillMaxSize().background(C.bg).padding(20.dp)) {
            TopBar(0, steps, onHome)
            Spacer(Modifier.height(22.dp))
            Text("What do you want to pack?", color = C.text, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(16.dp))
            BigChoice(Icons.Default.AddToPhotos, "Pick files & folders", "Choose what goes into the archive")
            { pickMany = true }
        }

        CStep.OPTIONS -> Column(Modifier.fillMaxSize().background(C.bg).padding(20.dp)
            .verticalScroll(rememberScrollState())) {
            TopBar(1, steps) { step = CStep.CHOOSE }
            Spacer(Modifier.height(16.dp))
            Text("${sources.size} item(s) selected", color = C.dim, fontSize = 13.sp)
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(name, { name = it.replace(Regex("[\\\\/]"), "") }, singleLine = true,
                label = { Text("Archive name") }, modifier = Modifier.fillMaxWidth(),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = C.text, unfocusedTextColor = C.text,
                    focusedBorderColor = C.accentFrom, unfocusedBorderColor = C.line,
                    focusedLabelColor = C.accentFrom, unfocusedLabelColor = C.dim, cursorColor = C.accentFrom))
            Spacer(Modifier.height(12.dp))
            PasswordField(password, { password = it }, "Password (optional)")
            if (password.isNotEmpty()) {
                Spacer(Modifier.height(4.dp))
                Toggle("Hide file names", "Encrypt the list of names too (AES-256)", hideNames) { hideNames = it }
            }
            Spacer(Modifier.height(14.dp))
            Text("Compression", color = C.dim, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(6.dp))
            ChipRow(LEVELS.map { it.first }, LEVELS.indexOfFirst { it.second == level }) { level = LEVELS[it].second }
            Spacer(Modifier.height(14.dp))
            Text("Split into", color = C.dim, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(6.dp))
            ChipRow(SPLITS.map { it.first }, SPLITS.indexOfFirst { it.second == split }) { split = SPLITS[it].second }
            Spacer(Modifier.height(22.dp))
            GradientButton("Create archive", enabled = sources.isNotEmpty() && name.isNotBlank(),
                modifier = Modifier.align(Alignment.End)) {
                pct = 0; step = CStep.WORK
                val out = File(sources.first().parentFile, "$name.7z")
                scope.launch {
                    val r = withContext(Dispatchers.IO) {
                        zip.pack(sources.toList(), out, password, hideNames, level, split) { pct = it }
                    }
                    result = r; step = CStep.DONE
                }
            }
        }

        CStep.WORK -> Progress("Creating archive…", pct, "$name.7z") { zip.cancel(); step = CStep.OPTIONS }

        CStep.DONE -> {
            val r = result
            val rows = if (r != null && r.ok)
                listOf(Triple("$name.7z", "ok",
                    "${r.parts.size} part(s) · ${humanSize(r.size)}" + if (r.locked) " · encrypted" else ""))
            else listOf(Triple("$name.7z", "fail", r?.message ?: "Failed"))
            DonePage("Done", rows, result?.outFile?.parentFile?.absolutePath, onHome)
        }
    }
}

@Composable
private fun ChipRow(labels: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
        labels.forEachIndexed { i, s ->
            val on = i == selected
            Box(Modifier.clip(RoundedCornerShape(20.dp))
                .background(if (on) AccentBrush else androidx.compose.ui.graphics.SolidColor(C.panel))
                .clickableNoRipple { onSelect(i) }.padding(horizontal = 14.dp, vertical = 8.dp)) {
                Text(s, color = if (on) Color.White else C.dim, fontSize = 13.sp,
                    fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal)
            }
            Spacer(Modifier.width(8.dp))
        }
    }
}

/* ----------------------------- shared done page ----------------------------- */

@Composable
private fun DonePage(title: String, rows: List<Triple<String, String, String>>, folder: String?, onHome: () -> Unit) {
    Column(Modifier.fillMaxSize().background(C.bg).padding(20.dp)) {
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(40.dp).clip(RoundedCornerShape(10.dp)).background(AccentBrush),
                contentAlignment = Alignment.Center) {
                Icon(Icons.Default.Check, null, tint = Color.White, modifier = Modifier.size(22.dp))
            }
            Spacer(Modifier.width(12.dp))
            Text(title, color = C.text, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(16.dp))
        LazyColumn(Modifier.weight(1f)) {
            items(rows) { (nm, res, msg) ->
                val tint = when (res) { "ok" -> C.ok; "partial" -> C.warn; "skip" -> C.faint; else -> C.bad }
                val icon = when (res) {
                    "ok" -> Icons.Default.CheckCircle; "partial" -> Icons.Default.Warning
                    "skip" -> Icons.Default.RemoveCircleOutline; else -> Icons.Default.Error
                }
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(C.panel).padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Icon(icon, null, tint = tint, modifier = Modifier.size(22.dp))
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(nm, color = C.text, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                        if (msg.isNotEmpty()) Text(msg, color = C.faint, fontSize = 11.sp)
                    }
                }
                Spacer(Modifier.height(8.dp))
            }
        }
        if (folder != null) {
            Text("Saved in: ${folder.removePrefix(Storage.root.absolutePath).ifEmpty { "/" }}",
                color = C.faint, fontSize = 11.sp)
            Spacer(Modifier.height(10.dp))
        }
        GradientButton("Done", modifier = Modifier.align(Alignment.End), onClick = onHome)
    }
}
