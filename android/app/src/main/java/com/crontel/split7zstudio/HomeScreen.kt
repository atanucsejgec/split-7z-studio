package com.crontel.split7zstudio

import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri

@Composable
fun HomeScreen() = Page(stringResource(R.string.app_name), onBack = null,
    actions = { IconAction(Icons.info, stringResource(R.string.about)) { Studio.page = Page.ABOUT } }) { padding ->
    BoxWithConstraints(Modifier.fillMaxSize().padding(padding)) {
        val wide = maxWidth >= 600.dp
        val tall = maxHeight
        val busy = Studio.job != null || Studio.result != null
        // together the two fill the screen, but with big letters each of them gets the room it needs
        val least = if (busy) 0.dp else if (wide) tall - 16.dp else (tall - 28.dp) / 2
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp), Arrangement.spacedBy(12.dp)) {
            Running()
            val free = Studio.job == null
            // the crates close up here ...
            val extract: @Composable (Modifier) -> Unit = {
                Choice(R.string.extract, R.string.extract_sub, from = 1f, to = 0f, it) { m ->
                    MainButton(stringResource(R.string.choose_files), m, free, filesPicker { uris -> Studio.openFiles(uris) })
                    SideButton(stringResource(R.string.choose_folder), m, free, folderPicker { uri -> Studio.openFolder(uri) })
                }
            }
            // ... and come apart there: that is what the two jobs do
            val create: @Composable (Modifier) -> Unit = {
                Choice(R.string.create, R.string.create_sub, from = 0f, to = 1f, it) { m ->
                    SideButton(stringResource(R.string.choose_files), m, free, filesPicker { uris -> Studio.packFiles(uris) })
                    SideButton(stringResource(R.string.choose_folder), m, free, folderPicker { uri -> Studio.packFolder(uri) })
                }
            }
            if (wide) Row(Modifier.fillMaxWidth().heightIn(min = least).height(IntrinsicSize.Min), Arrangement.spacedBy(12.dp)) {
                extract(Modifier.weight(1f).fillMaxHeight()); create(Modifier.weight(1f).fillMaxHeight())
            } else { extract(Modifier.heightIn(min = least)); create(Modifier.heightIn(min = least)) }
        }
    }
}

@Composable
private fun Choice(title: Int, text: Int, from: Float, to: Float, modifier: Modifier, buttons: @Composable (Modifier) -> Unit) = Panel(modifier, Arrangement.SpaceBetween) {
    var seen by rememberSaveable { mutableStateOf(false) }
    val apart = remember { Animatable(if (seen) to else from) }
    LaunchedEffect(Unit) { if (!seen) { seen = true; apart.animateTo(to, tween(700, 250, FastOutSlowInEasing)) } }
    val big = LocalConfiguration.current.let { it.screenHeightDp >= 760 && it.fontScale < 1.2f }
    Row(Modifier.fillMaxWidth().padding(top = if (big) 8.dp else 0.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(title), Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineSmall)
            Spacer(Modifier.height(4.dp))
            Text(stringResource(text), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        }
        Crates(apart.value, if (big) Modifier.width(144.dp).height(200.dp) else Modifier.width(112.dp).height(156.dp))
    }
    Row(Modifier.fillMaxWidth().padding(top = 16.dp).height(IntrinsicSize.Min), Arrangement.spacedBy(8.dp)) { buttons(Modifier.weight(1f).fillMaxHeight()) }
}

/** The job that is running, or what came out of the last one. */
@Composable
private fun Running() {
    val job = Studio.job
    val res = LocalResources.current
    if (job != null) Panel {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Heading(workTitle(job) + " " + if (job.kind == Kind.PACK) job.what else job.title)
                Soft(listOf(stringResource(R.string.percent, job.percent), job.left).filter { it.isNotEmpty() }.joinToString(" · "))
                Soft(stringResource(R.string.wait))
            }
            LinkButton(stringResource(R.string.show)) { Studio.showResult() }
        }
    } else Studio.result?.let { page ->
        Panel {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Heading(if (page == Page.EXTRACTED) summary(res, Studio.rows, Studio.test).title else
                    stringResource(if (Studio.made?.ok == true) R.string.made_title else R.string.made_failed), Modifier.weight(1f))
                LinkButton(stringResource(R.string.show)) { Studio.showResult() }
            }
        }
    }
}

/* ---------------- about ---------------- */

@Composable
fun AboutScreen() = Page(stringResource(R.string.about), Studio::home) { padding ->
    val ctx = LocalContext.current
    val version = remember { runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull().orEmpty() }
    val open = { url: String -> try { ctx.startActivity(Intent(Intent.ACTION_VIEW, url.toUri())) } catch (_: ActivityNotFoundException) { } }
    Middle(padding) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), Arrangement.spacedBy(12.dp)) {
            Panel(below = 4.dp) {
                Text(stringResource(R.string.app_name), style = MaterialTheme.typography.titleLarge)
                Soft(stringResource(R.string.version, version))
                Spacer(Modifier.height(16.dp))
                Heading(stringResource(R.string.privacy_title))
                Soft(stringResource(R.string.privacy))
                Spacer(Modifier.height(16.dp))
                Soft(stringResource(R.string.mit))
                Links {
                    LinkButton(stringResource(R.string.source_code)) { open("https://github.com/atanucsejgec/split-7z-studio") }
                    LinkButton(stringResource(R.string.report)) { open("https://github.com/atanucsejgec/split-7z-studio/issues") }
                }
            }
            Panel {
                Heading(stringResource(R.string.engine_title))
                Soft(stringResource(R.string.engine))
                License(R.string.engine_license, "licenses/7-zip-license.txt")
                License(R.string.lgpl_license, "licenses/lgpl-2.1.txt")
            }
        }
    }
}

@Composable
private fun License(name: Int, asset: String) {
    val ctx = LocalContext.current
    var open by rememberSaveable { mutableStateOf(false) }
    Links { LinkButton(stringResource(name)) { open = !open } }
    // the texts are broken into lines of 78 characters, which is too wide for a phone
    if (open) Soft(remember {
        runCatching { ctx.assets.open(asset).bufferedReader().use { it.readText() } }.getOrDefault("").trim()
            .split(Regex("\\r?\\n[ \\t]*\\r?\\n")).joinToString("\n\n") { it.trim().replace(Regex("[ \\t]*\\r?\\n[ \\t]*"), " ") }
    })
}
