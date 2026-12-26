package com.clipcraft.editor

import android.graphics.Color
import android.os.Bundle
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.core.os.LocaleListCompat
import com.clipcraft.editor.data.AppLanguage
import com.clipcraft.editor.data.ThemeMode
import com.clipcraft.editor.ui.navigation.ClipCraftNavHost
import com.clipcraft.editor.ui.theme.ClipCraftTheme
import java.util.Locale

class MainActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val app = application as ClipCraftApp
        val systemLocales = AppCompatDelegate.getApplicationLocales()
        when {
            !systemLocales.isEmpty -> {
                app.appPreferences.syncFromSystemIfPresent(systemLocales[0]?.language)
            }
            app.appPreferences.hasStoredLanguage() -> {
                applyLocaleIfNeeded(app.appPreferences.language.value)
            }
            else -> {
                app.appPreferences.syncFromSystemIfPresent(Locale.getDefault().language)
            }
        }

        setContent {
            val themeMode by app.appPreferences.themeMode.collectAsState()
            val darkTheme = when (themeMode) {
                ThemeMode.DARK -> true
                ThemeMode.LIGHT -> false
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
            }

            DisposableEffect(darkTheme) {
                enableEdgeToEdge(
                    statusBarStyle = if (darkTheme) {
                        SystemBarStyle.dark(Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                    },
                    navigationBarStyle = if (darkTheme) {
                        SystemBarStyle.dark(Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                    }
                )
                onDispose {}
            }

            ClipCraftTheme(themeMode = themeMode) {
                ClipCraftNavHost(
                    appPreferences = app.appPreferences,
                    recentExportsRepository = app.recentExportsRepository,
                    onLanguageChanged = { lang -> applyLocaleIfNeeded(lang) }
                )
            }
        }
    }

    private fun applyLocaleIfNeeded(language: AppLanguage) {
        val currentLang = AppCompatDelegate.getApplicationLocales()[0]?.language
        if (!currentLang.equals(language.tag, ignoreCase = true)) {
            AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(language.tag))
        }
    }
}
