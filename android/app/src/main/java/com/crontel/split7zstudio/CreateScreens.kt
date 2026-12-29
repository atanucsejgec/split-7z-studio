package com.crontel.split7zstudio

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.util.Locale

private const val MANY_PARTS = 999L
private const val MOST_ROWS = 6

/** What the archive will be like, as far as that can be said beforehand. */
private class Plan(val text: String, val fits: Boolean, val parts: List<Piece> = emptyList())

@Composable
private fun plan(): Plan {
    val files = Studio.items.sumOf { it.files.size }
    val size = Studio.items.sumOf { it.size }
    val each = Studio.partSize
    val stored = LEVELS[Studio.level] == 0
    if (Studio.split != 0 && each <= 0) return Plan(stringResource(R.string.type_size), false)
    val n = if (each > 0) partsNeeded(size, files, each) else 1
    val count = pluralStringResource(R.plurals.parts, n.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(), n)
    val pieces = remember(n, each, size) {
        if (n !in 2..5000) emptyList() else List(n.toInt()) {
            Piece("", if (it < n - 1) each else maxOf(size - each * (n - 1), 1), number = ".%03d".format(Locale.ROOT, it + 1))
        }
    }
    return when {
        n > MANY_PARTS -> Plan(stringResource(R.string.too_many_parts, count), false)
        n == 1L -> Plan(stringResource(if (stored) R.string.about_size else R.string.most_size, humanSize(size)), true)
        else -> Plan(stringResource(if (stored) R.string.about_parts else R.string.most_parts, count, humanSize(size)), true, pieces)
    }
}

@Composable
fun NewScreen() {
    val counting = Studio.job?.kind == Kind.COUNT
    val files = filesPicker((Studio.items.lastOrNull()?.files?.lastOrNull()?.second as? DocSource)?.uri) { Studio.packFiles(it, add = true) }
    val folder = folderPicker { Studio.packFolder(it, add = true) }
    val target = folderPicker { Studio.saveTo(it) }
    val plan = plan()
    val bad = badName(Studio.name.trim())
    val passwordShown = rememberSaveable { mutableStateOf(false) }
    val differs = Studio.secret.isNotEmpty() && !passwordShown.value && Studio.repeated != Studio.secret
    Page(stringResource(R.string.new_archive), Studio::home, bottom = if (counting) null else ({
        val ok = Studio.items.isNotEmpty() && bad.isEmpty() && plan.fits && !differs && Studio.job == null
        if (Studio.items.isNotEmpty()) Soft(if (differs) stringResource(if (Studio.repeated.isEmpty()) R.string.password_repeat else R.string.password_differs) else bad.ifEmpty { plan.text },
            colour = if (differs || bad.isNotEmpty() || !plan.fits) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant)
        if (Studio.to == null) MainButton(stringResource(R.string.choose_target), Modifier.fillMaxWidth(), Studio.items.isNotEmpty(), target)
        else MainButton(stringResource(R.string.create_archive), Modifier.fillMaxWidth(), ok) { Studio.pack() }
    })) { padding ->
        Middle(padding) {
            if (counting) Looking(R.string.counting)
            else Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), Arrangement.spacedBy(12.dp)) {
                Contents(files, folder)
                Panel {
                    Field(Studio.name, stringResource(R.string.name), suffix = ".7z", problem = if (Studio.items.isEmpty()) "" else bad) { Studio.type(it) }
                    Spacer(Modifier.height(12.dp))
                    SaveTo(target)
                }
                Parts(plan)
                Secret(passwordShown.value, differs) { passwordShown.value = it }
                More()
            }
        }
    }
}

@Composable
private fun Contents(files: () -> Unit, folder: () -> Unit) = Panel(below = 4.dp) {
    var all by rememberFlag()
    val items = Studio.items
    Heading(stringResource(R.string.contents))
    if (Studio.trouble.isNotEmpty()) Status(Icons.alert, Studio.trouble, MaterialTheme.colorScheme.tertiary, Modifier.padding(top = 8.dp))
    if (items.isEmpty()) Soft(stringResource(R.string.empty_contents), Modifier.padding(top = 4.dp))
    for (item in if (all) items else items.take(MOST_ROWS)) ItemRow(item)
    if (!all && items.size > MOST_ROWS) Links { LinkButton(stringResource(R.string.show_all, items.size)) { all = true } }
    Links {
        LinkButton(stringResource(R.string.add_files), icon = Icons.plus, onClick = files)
        LinkButton(stringResource(R.string.add_folder), icon = Icons.plus, onClick = folder)
    }
}

@Composable
private fun ItemRow(item: Item) = Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
    Icon(if (item.folder) Icons.folder else Icons.file, null, Modifier.size(24.dp), MaterialTheme.colorScheme.onSurfaceVariant)
    Column(Modifier.weight(1f)) {
        Text(item.name, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
        Soft((if (item.folder) pluralStringResource(R.plurals.files, item.files.size, item.files.size) + " · " else "") + humanSize(item.size))
    }
    IconAction(Icons.cross, stringResource(R.string.remove, item.name)) { Studio.remove(item) }
}

@Composable
private fun SizeField(modifier: Modifier) =
    Field(Studio.customSize, stringResource(R.string.each_part), modifier, number = true) { text -> Studio.customSize = text.filter { it in '0'..'9' }.take(6) }

@Composable
private fun UnitChoice() = Choice(listOf(stringResource(R.string.mb), stringResource(R.string.gb)), if (Studio.customGb) 1 else 0) { Studio.customGb = it == 1 }

@Composable
private fun Parts(plan: Plan) = Panel {
    Heading(stringResource(R.string.split_into))
    FlowRow(Modifier.padding(top = 4.dp), Arrangement.spacedBy(8.dp)) {
        SPLITS.forEachIndexed { i, size ->
            val text = when (size) { 0L -> stringResource(R.string.one_piece); -1L -> stringResource(R.string.other_size); else -> sizeName(size) }
            FilterChip(Studio.split == i, { Studio.split = i }, { Text(text) }, shape = MaterialTheme.shapes.small)
        }
    }
    when (SPLITS[Studio.split]) {
        700L shl 20 -> Soft(stringResource(R.string.for_cd))
        2L shl 30 -> Soft(stringResource(R.string.for_two))
        4000L shl 20 -> Soft(stringResource(R.string.for_fat))
        -1L -> if (bigLetters) { SizeField(Modifier.padding(top = 4.dp)); UnitChoice() }
            else Row(Modifier.padding(top = 4.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) { SizeField(Modifier.weight(1f)); UnitChoice() }
    }
    if (plan.parts.isNotEmpty() && plan.fits) Strip(plan.parts, Modifier.padding(top = 16.dp), tall = 16.dp)
}

/** "500 MB", without the ".0" that measured sizes have. */
private fun sizeName(size: Long) = if (size % (1L shl 30) == 0L) "${size shr 30} GB" else if (size == 4000L shl 20) "4 GB" else "${size shr 20} MB"

@Composable
private fun Secret(shown: Boolean, differs: Boolean, onShown: (Boolean) -> Unit) = Panel {
    val secret = Studio.secret
    val note = if (secret.isEmpty()) "" else stringResource(if (secret.length < 8) R.string.password_short else R.string.password_warning)
    PasswordField(secret, stringResource(R.string.password_optional), shown, onShown, note = note, last = secret.isEmpty() || shown) { Studio.secret = it }
    if (secret.isEmpty()) return@Panel
    // what can be read on the screen need not be typed twice
    if (!shown) PasswordField(Studio.repeated, stringResource(R.string.password_repeat), false, onShown, Modifier.padding(top = 8.dp),
        problem = if (differs && Studio.repeated.length >= secret.length) stringResource(R.string.password_differs) else "") { Studio.repeated = it }
    Toggle(stringResource(R.string.hide_names), "", Studio.hideNames, Modifier.padding(top = 4.dp)) { Studio.hideNames = it }
}

@Composable
private fun More() = Panel {
    Heading(stringResource(R.string.compression))
    Choice(listOf(R.string.level_none, R.string.level_normal, R.string.level_small).map { stringResource(it) }, Studio.level, Modifier.fillMaxWidth().padding(top = 8.dp)) { Studio.level = it }
    Soft(stringResource(listOf(R.string.level_none_sub, R.string.level_normal_sub, R.string.level_small_sub)[Studio.level]), Modifier.padding(top = 8.dp))
    HorizontalDivider(Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.outlineVariant)
    Toggle(stringResource(R.string.check_after), stringResource(R.string.check_after_sub), Studio.check) { Studio.check = it }
    Toggle(stringResource(R.string.checksum_file), stringResource(R.string.checksum_file_sub), Studio.sums) { Studio.sums = it }
}

/* ---------------- what came out ---------------- */

@Composable
fun MadeScreen() {
    val r = Studio.made ?: return
    val scheme = MaterialTheme.colorScheme
    Page(stringResource(R.string.create), Studio::home, bottom = {
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), Arrangement.spacedBy(8.dp)) {
            val m = Modifier.weight(1f).fillMaxHeight()
            if (r.ok) {
                SideButton(stringResource(R.string.done), m, onClick = Studio::home)
                MainButton(stringResource(R.string.open_folder), m, onClick = opener(null))
            } else {
                SideButton(stringResource(R.string.done), m, onClick = Studio::home)
                MainButton(stringResource(R.string.change_settings), m) { Studio.page = Page.NEW }
            }
        }
    }) { padding ->
        Middle(padding) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), Arrangement.spacedBy(12.dp)) {
                Text(stringResource(if (r.ok) R.string.made_title else if (r.stopped) R.string.stopped_title else R.string.made_failed),
                    Modifier.semantics { heading(); liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.headlineSmall)
                Panel {
                    Text(r.name, style = MaterialTheme.typography.titleMedium)
                    if (r.ok) {
                        Soft(listOfNotNull(if (r.parts.size > 1) pluralStringResource(R.plurals.parts, r.parts.size, r.parts.size) else null, humanSize(r.size)).joinToString(" · "))
                        if (r.parts.size > 1) Strip(r.parts.mapIndexed { i, name -> Piece(name, r.sizes[i], number = "." + name.substringAfterLast('.')) }, Modifier.padding(top = 12.dp), 1f)
                        Column(Modifier.padding(top = 12.dp), Arrangement.spacedBy(8.dp)) {
                            if (r.checked) Status(Icons.check, stringResource(R.string.made_checked), scheme.extra.ok)
                            if (r.locked) Status(Icons.lock, stringResource(R.string.made_locked), scheme.onSurfaceVariant)
                            Status(Icons.folder, stringResource(R.string.saved_in, Studio.to?.label.orEmpty()), scheme.onSurfaceVariant)
                        }
                    }
                    if (r.skipped.isNotEmpty()) Status(Icons.alert, pluralStringResource(R.plurals.made_skipped, r.skipped.size, r.skipped.size, r.skipped.take(5).joinToString(", ")),
                        scheme.tertiary, Modifier.padding(top = 8.dp))
                    val text = if (r.stopped) stringResource(R.string.stopped_none) else r.message
                    if (text.isNotEmpty()) SelectionContainer { Text(text, Modifier.padding(top = 8.dp), scheme.onSurface, style = MaterialTheme.typography.bodyMedium) }
                }
            }
        }
    }
}
