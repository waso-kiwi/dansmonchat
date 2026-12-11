package fr.dansmonchat

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.CompositionLocalProvider
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.core.view.WindowCompat
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import fr.dansmonchat.ui.LocalQuoteImageLoader
import fr.dansmonchat.ui.ReaderApp
import fr.dansmonchat.ui.ReaderViewModel

class MainActivity : ComponentActivity() {
    private val reader: ReaderViewModel by viewModels {
        viewModelFactory {
            initializer {
                val readerApplication = application as ReaderApplication
                ReaderViewModel(
                    readerApplication.readerRepository,
                    readerApplication.readingPositionWriter,
                    readerApplication.quoteImageCache,
                    readerApplication.offlineDownloads,
                    readerApplication::isOnline,
                )
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        val splash = installSplashScreen()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.isNavigationBarContrastEnforced = false
        val bars = WindowCompat.getInsetsController(window, window.decorView)
        splash.setKeepOnScreenCondition { !reader.state.value.localReady }
        setContent {
            val readerApplication = application as ReaderApplication
            CompositionLocalProvider(LocalQuoteImageLoader provides readerApplication.quoteImageLoader) {
                ReaderApp(reader) { dark ->
                    bars.isAppearanceLightStatusBars = !dark
                    bars.isAppearanceLightNavigationBars = !dark
                }
            }
        }
    }
}
