package com.crontel.split7zstudio

import android.content.ActivityNotFoundException
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** The widest a page gets on a tablet. */
val WIDEST = 640.dp

/** A page: its title, what can be done on it at the bottom, and the rest between them. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Page(
    title: String, onBack: (() -> Unit)?,
    actions: @Composable RowScope.() -> Unit = {},
    bottom: (@Composable ColumnScope.() -> Unit)? = null,
    content: @Composable (PaddingValues) -> Unit,
) {
    if (onBack != null) BackHandler(onBack = onBack)
    Scaffold(
        Modifier.imePadding(),
        topBar = {
            TopAppBar(
                title = { Text(title, Modifier.semantics { heading() }, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { if (onBack != null) IconAction(Icons.back, stringResource(R.string.back), onBack) },
                actions = actions,
                colors = TopAppBarDefaults.topAppBarColors(scrolledContainerColor = MaterialTheme.colorScheme.surface),
            )
        },
        bottomBar = {
            if (bottom != null) Surface(color = MaterialTheme.colorScheme.surface) {
                // the same edges as the page above it, also beside a camera
                Column(Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Column(Modifier.widthIn(max = WIDEST).fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp), content = bottom)
                }
            }
        },
        content = content,
    )
}

/** A group of things that belong together. */
@Composable
fun Panel(modifier: Modifier = Modifier, arrangement: Arrangement.Vertical = Arrangement.Top, below: Dp = 16.dp, content: @Composable ColumnScope.() -> Unit) = Surface(
    modifier.fillMaxWidth(), MaterialTheme.shapes.large, MaterialTheme.colorScheme.surfaceContainerLow,
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
) { Column(Modifier.padding(16.dp, 16.dp, 16.dp, below), arrangement, content = content) }

/** The one thing to do on a page. */
@Composable
fun MainButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) = Button(
    onClick, modifier.heightIn(min = 52.dp), enabled, MaterialTheme.shapes.medium,
    ButtonDefaults.buttonColors(MaterialTheme.colorScheme.inverseSurface, MaterialTheme.colorScheme.inverseOnSurface),
    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
) { Text(text, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis) }

@Composable
fun SideButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) = OutlinedButton(
    onClick, modifier.heightIn(min = 52.dp), enabled, MaterialTheme.shapes.medium,
    ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.onSurface),
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = if (enabled) 1f else 0.4f)),
    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
) { Text(text, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis) }

@Composable
fun LinkButton(text: String, modifier: Modifier = Modifier, icon: ImageVector? = null, enabled: Boolean = true, onClick: () -> Unit) =
    TextButton(onClick, modifier.heightIn(min = 48.dp), enabled, contentPadding = PaddingValues(horizontal = 12.dp)) {
        if (icon != null) { Icon(icon, null, Modifier.size(20.dp)); Spacer(Modifier.width(8.dp)) }
        Text(text)
    }

/** Links in a row, whose text starts where the text above them does. */
@Composable
fun Links(modifier: Modifier = Modifier, content: @Composable () -> Unit) = FlowRow(modifier.offset(x = (-12).dp)) { content() }

@Composable
fun IconAction(icon: ImageVector, label: String, onClick: () -> Unit) =
    IconButton(onClick) { Icon(icon, label, Modifier.size(24.dp)) }

/** A short line with an icon in front, like "Ready". */
@Composable
fun Status(icon: ImageVector, text: String, colour: Color, modifier: Modifier = Modifier) =
    Row(modifier, Arrangement.spacedBy(6.dp), Alignment.CenterVertically) { // ux-keep: 6dp between a small icon and its own word
        Icon(icon, null, Modifier.size(18.dp), colour)
        Text(text, color = colour, style = MaterialTheme.typography.labelMedium)
    }

@Composable
fun Heading(text: String, modifier: Modifier = Modifier) =
    Text(text, modifier.semantics { heading() }, style = MaterialTheme.typography.titleSmall)

@Composable
fun Soft(text: String, modifier: Modifier = Modifier, colour: Color = MaterialTheme.colorScheme.onSurfaceVariant) =
    Text(text, modifier, colour, style = MaterialTheme.typography.bodySmall)

/** One text field, with what is wrong with it under it. */
@Composable
fun Field(value: String, label: String, modifier: Modifier = Modifier, problem: String = "", note: String = "", suffix: String = "",
          number: Boolean = false, last: Boolean = true, onChange: (String) -> Unit) {
    val focus = LocalFocusManager.current
    OutlinedTextField(value, onChange, modifier.fillMaxWidth(), label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) }, singleLine = true, isError = problem.isNotEmpty(),
        suffix = if (suffix.isEmpty()) null else ({ Text(suffix) }), shape = MaterialTheme.shapes.medium,
        supportingText = if (problem.isEmpty() && note.isEmpty()) null else ({ Text(problem.ifEmpty { note }) }),
        keyboardOptions = KeyboardOptions(keyboardType = if (number) KeyboardType.Number else KeyboardType.Text, imeAction = if (last) ImeAction.Done else ImeAction.Next),
        keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }, onNext = { focus.moveFocus(FocusDirection.Down) }))
}

@Composable
fun PasswordField(value: String, label: String, shown: Boolean, onShown: (Boolean) -> Unit, modifier: Modifier = Modifier,
                  problem: String = "", note: String = "", last: Boolean = true, onChange: (String) -> Unit) {
    val focus = LocalFocusManager.current
    var typed by remember { mutableStateOf(TextFieldValue(value, TextRange(value.length))) }
    // when a page goes back to a password, the cursor stands behind it and not in front of it
    val field = if (typed.text == value) typed else TextFieldValue(value, TextRange(value.length))
    OutlinedTextField(field, { typed = it; if (it.text != value) onChange(it.text) }, modifier.fillMaxWidth(),
        label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) }, singleLine = true, isError = problem.isNotEmpty(),
        shape = MaterialTheme.shapes.medium,
        supportingText = if (problem.isEmpty() && note.isEmpty()) null else ({ Text(problem.ifEmpty { note }) }),
        visualTransformation = if (shown) VisualTransformation.None else PasswordVisualTransformation(),
        trailingIcon = { IconAction(if (shown) Icons.hide else Icons.show, stringResource(if (shown) R.string.hide_password else R.string.show_password)) { onShown(!shown) } },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = if (last) ImeAction.Done else ImeAction.Next),
        keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }, onNext = { focus.moveFocus(FocusDirection.Down) }))
}

/** Something to switch on or off. The whole row can be tapped. */
@Composable
fun Toggle(title: String, note: String, on: Boolean, modifier: Modifier = Modifier, onChange: (Boolean) -> Unit) =
    Row(modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).toggleable(on, role = Role.Switch, onValueChange = onChange).defaultMinSize(minHeight = 56.dp),
        Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            if (note.isNotEmpty()) Soft(note)
        }
        Switch(on, null)
    }

/** Where the results go, and a way to change that. */
@Composable
fun SaveTo(onChange: () -> Unit) = Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
    Icon(Icons.folder, null, Modifier.size(24.dp), MaterialTheme.colorScheme.onSurfaceVariant)
    val to = Studio.to
    Column(Modifier.weight(1f)) {
        Soft(stringResource(R.string.save_to))
        Text(to?.label ?: stringResource(R.string.save_to_none), style = MaterialTheme.typography.bodyMedium)
    }
    LinkButton(stringResource(if (to == null) R.string.choose else R.string.change), onClick = onChange)
}

/** Are the letters so big that things beside each other have to go below each other? */
val bigLetters @Composable get() = LocalDensity.current.fontScale > 1.3f

/** One out of two or three. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Choice(names: List<String>, chosen: Int, modifier: Modifier = Modifier, onChoose: (Int) -> Unit) {
    if (bigLetters) FlowRow(modifier, Arrangement.spacedBy(8.dp)) {
        names.forEachIndexed { i, name -> FilterChip(i == chosen, { onChoose(i) }, { Text(name) }, shape = MaterialTheme.shapes.small) }
    } else SingleChoiceSegmentedButtonRow(modifier) {
        names.forEachIndexed { i, name -> SegmentedButton(i == chosen, { onChoose(i) }, SegmentedButtonDefaults.itemShape(i, names.size), icon = {}) { Text(name) } }
    }
}

/** Keeps a page readable on a wide screen. */
@Composable
fun Middle(padding: PaddingValues, content: @Composable () -> Unit) =
    Box(Modifier.fillMaxSize().padding(padding), Alignment.TopCenter) { Box(Modifier.widthIn(max = WIDEST).fillMaxSize()) { content() } }

/* ---------------- the system's file picker ---------------- */

@Composable
private fun <T> open(launcher: ActivityResultLauncher<T>, input: T): () -> Unit {
    val ctx = LocalContext.current
    return {
        try { launcher.launch(input) } catch (_: ActivityNotFoundException) { Toast.makeText(ctx, R.string.no_picker, Toast.LENGTH_LONG).show() }
    }
}

/** [near]: a file that was picked before. The picker opens where it is, because the other parts are there too. */
@Composable
fun filesPicker(near: Uri? = null, onPicked: (List<Uri>) -> Unit): () -> Unit {
    val start by rememberUpdatedState(near)
    val contract = remember {
        object : ActivityResultContracts.OpenMultipleDocuments() {
            override fun createIntent(context: Context, input: Array<String>) = super.createIntent(context, input).also {
                if (Build.VERSION.SDK_INT >= 26 && start != null && DocumentsContract.isDocumentUri(context, start)) it.putExtra(DocumentsContract.EXTRA_INITIAL_URI, start)
            }
        }
    }
    return open(rememberLauncherForActivityResult(contract) { if (it.isNotEmpty()) onPicked(it) }, arrayOf("*/*"))
}

@Composable
fun folderPicker(onPicked: (Uri) -> Unit): () -> Unit =
    open(rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { if (it != null) onPicked(it) }, null)

@Composable
fun rememberFlag(start: Boolean = false) = remember { mutableStateOf(start) }
