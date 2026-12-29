package com.crontel.split7zstudio

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.core.content.IntentCompat
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        Studio.start(this)
        // after turning the phone it is still the same intent, which was dealt with already
        if (savedInstanceState == null) receive(intent)
        setContent {
            StudioTheme {
                Surface(color = MaterialTheme.colorScheme.surface) {
                    AnimatedContent(Studio.page, transitionSpec = { fadeIn(tween(200, 60)) togetherWith fadeOut(tween(90)) }, label = "page") { page ->
                        when (page) {
                            Page.HOME -> HomeScreen()
                            Page.CHECK -> CheckScreen()
                            Page.FILES -> FilesScreen()
                            Page.NEW -> NewScreen()
                            Page.WORK -> WorkScreen()
                            Page.EXTRACTED -> ExtractedScreen()
                            Page.MADE -> MadeScreen()
                            Page.ABOUT -> AboutScreen()
                        }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        receive(intent)
    }

    override fun onStart() {
        super.onStart()
        Studio.visible = true
        Keeper.seen(this)
    }

    override fun onStop() {
        super.onStop()
        Studio.visible = false
    }

    /** Files that were opened with this app, or shared with it. */
    private fun receive(intent: Intent) {
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return     // opened from the list of recent apps
        when (intent.action) {
            SHOW -> Studio.showResult()
            Intent.ACTION_VIEW -> Studio.receive(listOfNotNull(intent.data))
            Intent.ACTION_SEND -> Studio.receive(listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)))
            Intent.ACTION_SEND_MULTIPLE -> Studio.receive(IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty())
        }
    }

    companion object { const val SHOW = "com.crontel.split7zstudio.SHOW" }
}
