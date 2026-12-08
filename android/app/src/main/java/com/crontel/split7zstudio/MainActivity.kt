package com.crontel.split7zstudio

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.io.File

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val zip = SevenZip(File(applicationInfo.nativeLibraryDir, "lib7zz.so"))
        setContent { StudioTheme { App(zip) } }
    }
}

private enum class Screen { HOME, EXTRACT, CREATE }

@Composable
fun App(zip: SevenZip) {
    val context = LocalContext.current
    var granted by remember { mutableStateOf(Storage.hasAccess(context)) }
    var screen by remember { mutableStateOf(Screen.HOME) }

    // re-check the permission whenever the app comes back to the foreground
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val obs = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_RESUME) granted = Storage.hasAccess(context)
        }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }

    if (!granted) {
        PermissionGate(onRequest = { context.startActivity(Storage.requestIntent(context)) })
        return
    }

    when (screen) {
        Screen.HOME -> Home(onExtract = { screen = Screen.EXTRACT }, onCreate = { screen = Screen.CREATE })
        Screen.EXTRACT -> ExtractFlow(zip) { screen = Screen.HOME }
        Screen.CREATE -> CreateFlow(zip) { screen = Screen.HOME }
    }
}
