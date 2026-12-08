package com.crontel.split7zstudio

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ObjectAnimator
import android.os.Bundle
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.core.tween
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.io.File

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        val splash = installSplashScreen()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        // show the splash briefly, then float the icon up and fade out
        var ready = false
        splash.setKeepOnScreenCondition { !ready }
        window.decorView.postDelayed({ ready = true }, 550)
        splash.setOnExitAnimationListener { vp ->
            ObjectAnimator.ofFloat(vp.iconView, View.TRANSLATION_Y, 0f, -80f).apply { duration = 420 }.start()
            ObjectAnimator.ofFloat(vp.view, View.ALPHA, 1f, 0f).apply {
                duration = 420
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(a: Animator) = vp.remove()
                })
            }.start()
        }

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

    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val obs = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_RESUME) granted = Storage.hasAccess(context)
        }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }

    Box(Modifier.fillMaxSize().background(C.bg)) {
        Box(Modifier.fillMaxSize().systemBarsPadding()) {
            if (!granted) {
                PermissionGate(onRequest = { context.startActivity(Storage.requestIntent(context)) })
            } else AnimatedContent(
                targetState = screen,
                transitionSpec = {
                    val toHome = targetState == Screen.HOME
                    val dir = if (toHome) -1 else 1
                    (fadeIn(tween(260)) + slideInHorizontally(tween(300)) { it / 8 * dir }) togetherWith
                        (fadeOut(tween(180)) + slideOutHorizontally(tween(260)) { -it / 8 * dir })
                },
                label = "screen"
            ) { s ->
                when (s) {
                    Screen.HOME -> Home(onExtract = { screen = Screen.EXTRACT }, onCreate = { screen = Screen.CREATE })
                    Screen.EXTRACT -> ExtractFlow(zip) { screen = Screen.HOME }
                    Screen.CREATE -> CreateFlow(zip) { screen = Screen.HOME }
                }
            }
        }
    }
}
