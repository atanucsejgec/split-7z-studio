package com.crontel.split7zstudio

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.File

object Storage {
    fun hasAccess(ctx: Context): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) Environment.isExternalStorageManager()
        else ctx.checkSelfPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED

    fun requestIntent(ctx: Context): Intent =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)
            Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                Uri.parse("package:${ctx.packageName}"))
        else Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.parse("package:${ctx.packageName}"))

    val root: File get() = Environment.getExternalStorageDirectory()
}

enum class PickMode { FOLDER, FIRST_PART, MANY }

/** Full-screen file browser over shared storage. */
@Composable
fun FileBrowser(
    title: String, mode: PickMode, start: File = Storage.root,
    onPick: (List<File>) -> Unit, onCancel: () -> Unit,
) {
    var dir by remember { mutableStateOf(if (start.isDirectory) start else start.parentFile ?: Storage.root) }
    val selected = remember { mutableStateListOf<File>() }
    val entries by remember(dir) {
        mutableStateOf(
            (dir.listFiles()?.toList() ?: emptyList())
                .filter { !it.name.startsWith(".") }
                .sortedWith(compareBy({ !it.isDirectory }, { it.name.lowercase() }))
        )
    }
    Column(Modifier.fillMaxSize().background(C.bg).padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(R.drawable.ic_close), null, tint = C.dim, modifier = Modifier.size(26.dp).clickableNoRipple(onCancel))
            Spacer(Modifier.width(12.dp))
            Text(title, color = C.text, fontSize = 17.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(10.dp))
        // breadcrumb + up
        Row(verticalAlignment = Alignment.CenterVertically) {
            val up = dir.parentFile
            val canUp = up != null && dir.absolutePath != Storage.root.absolutePath
            Icon(painterResource(R.drawable.ic_up), null,
                tint = if (canUp) C.accentFrom else C.faint,
                modifier = Modifier.size(22.dp).let { if (canUp) it.clickableNoRipple { dir = up!! } else it })
            Spacer(Modifier.width(8.dp))
            Text(dir.absolutePath.removePrefix(Storage.root.absolutePath).ifEmpty { "Internal storage" },
                color = C.dim, fontSize = 12.sp, maxLines = 1)
        }
        Spacer(Modifier.height(8.dp))
        LazyColumn(Modifier.weight(1f)) {
            items(entries) { f ->
                val isArchivePart = f.isFile && Regex("\\.0*1$").containsMatchIn(f.name)
                val selectable = when (mode) {
                    PickMode.FOLDER -> false
                    PickMode.FIRST_PART -> isArchivePart
                    PickMode.MANY -> true
                }
                val checked = f in selected
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                        .background(if (checked) C.panel2 else Color.Transparent)
                        .clickable {
                            when {
                                f.isDirectory && mode != PickMode.MANY -> dir = f
                                mode == PickMode.MANY -> if (checked) selected.remove(f) else selected.add(f)
                                mode == PickMode.FIRST_PART && isArchivePart -> onPick(listOf(f))
                                f.isDirectory -> dir = f
                            }
                        }
                        .padding(vertical = 11.dp, horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        if (f.isDirectory) painterResource(R.drawable.ic_folder) else painterResource(R.drawable.ic_file),
                        null, tint = if (f.isDirectory) C.accentFrom else C.dim, modifier = Modifier.size(22.dp)
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(f.name, color = C.text, fontSize = 14.sp, maxLines = 1)
                        if (f.isFile) Text(humanSize(f.length()), color = C.faint, fontSize = 11.sp)
                    }
                    if (mode == PickMode.MANY && f.isDirectory) {
                        Icon(painterResource(R.drawable.ic_chevron), null, tint = C.faint,
                            modifier = Modifier.size(20.dp).clickableNoRipple { dir = f })
                        Spacer(Modifier.width(8.dp))
                    }
                    if (selectable && checked)
                        Icon(painterResource(R.drawable.ic_check), null, tint = C.accentFrom, modifier = Modifier.size(20.dp))
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically) {
            if (mode == PickMode.MANY) {
                Text("${selected.size} selected", color = C.dim, fontSize = 13.sp)
                Spacer(Modifier.weight(1f))
                GradientButton("Use these", enabled = selected.isNotEmpty()) { onPick(selected.toList()) }
            } else if (mode == PickMode.FOLDER) {
                GradientButton("Use this folder") { onPick(listOf(dir)) }
            }
        }
    }
}
