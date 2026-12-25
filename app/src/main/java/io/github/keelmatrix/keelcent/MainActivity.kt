package io.github.keelmatrix.keelcent

import android.content.res.Configuration
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import io.github.keelmatrix.keelcent.ui.IndigoTheme
import io.github.keelmatrix.keelcent.ui.KeelApp
import java.util.Locale

class MainActivity : ComponentActivity() {
    private val model by viewModels<KeelViewModel>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val options = model.preferences
            val dark = when (options.appearance) {
                Appearance.SYSTEM -> isSystemInDarkTheme()
                Appearance.LIGHT -> false
                Appearance.DARK -> true
            }
            LaunchedEffect(dark) {
                val bars = if (dark) SystemBarStyle.dark(0) else SystemBarStyle.light(0, 0)
                enableEdgeToEdge(bars, bars)
            }
            val base = LocalConfiguration.current
            val locale = when (options.language) {
                Language.SYSTEM -> if (base.locales[0].language == "ru") base.locales[0] else Locale.US
                Language.ENGLISH -> Locale.US
                Language.RUSSIAN -> Locale.forLanguageTag("ru-RU")
            }
            val localized = remember(locale, base) {
                createConfigurationContext(Configuration(base).apply { setLocale(locale) })
            }
            CompositionLocalProvider(
                LocalConfiguration provides localized.resources.configuration,
                LocalContext provides localized
            ) {
                IndigoTheme(dark) { KeelApp(model) }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        model.refreshDate()
    }
}
