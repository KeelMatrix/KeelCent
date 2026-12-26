package io.github.keelmatrix.keelcent

import android.content.Context
import android.content.res.Configuration
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.LaunchedEffect
import io.github.keelmatrix.keelcent.ui.IndigoTheme
import io.github.keelmatrix.keelcent.ui.KeelApp
import java.util.Locale
import androidx.lifecycle.repeatOnLifecycle

class MainActivity : ComponentActivity() {
    private val model by viewModels<KeelViewModel>()
    private lateinit var appliedLanguage: Language

    override fun attachBaseContext(newBase: Context) {
        // Dialogs and popups create separate composition roots from the activity context.
        val uid = newBase.interfacePreferences.getString("activeIdentity", null)
        appliedLanguage = newBase.personalPreferences(uid).savedLanguage
        val locale = when (appliedLanguage) {
            Language.SYSTEM -> newBase.resources.configuration.locales[0]
                .takeIf { it.language == "ru" } ?: Locale.US
            Language.ENGLISH -> Locale.US
            Language.RUSSIAN -> Locale.forLanguageTag("ru-RU")
        }
        super.attachBaseContext(newBase.createConfigurationContext(Configuration().apply { setLocale(locale) }))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (android.os.Build.VERSION.SDK_INT >= 33) setRecentsScreenshotEnabled(false)
        enableEdgeToEdge()
        setContent {
            val options = model.preferences
            LaunchedEffect(Unit) {
                lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.RESUMED) {
                    while (true) {
                        kotlinx.coroutines.delay(60_000)
                        model.refreshDate()
                    }
                }
            }
            val dark = when (options.appearance) {
                Appearance.SYSTEM -> isSystemInDarkTheme()
                Appearance.LIGHT -> false
                Appearance.DARK -> true
            }
            LaunchedEffect(dark) {
                val bars = if (dark) SystemBarStyle.dark(0) else SystemBarStyle.light(0, 0)
                enableEdgeToEdge(bars, bars)
            }
            LaunchedEffect(options.language) {
                if (options.language != appliedLanguage) recreate()
            }
            androidx.compose.runtime.key(model.sessionKey, model.cloud.email) { IndigoTheme(dark) { KeelApp(model) } }
        }
    }

    override fun onResume() {
        super.onResume()
        model.refreshDate()
    }
}
