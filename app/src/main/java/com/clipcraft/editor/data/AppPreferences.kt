package com.clipcraft.editor.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

enum class ThemeMode {
    SYSTEM,
    LIGHT,
    DARK;

    fun next(): ThemeMode = when (this) {
        SYSTEM -> DARK
        DARK -> LIGHT
        LIGHT -> SYSTEM
    }
}

enum class AppLanguage(val tag: String, val shortLabel: String) {
    CS("cs", "CZ"),
    EN("en", "EN");

    fun toggled(): AppLanguage = when (this) {
        CS -> EN
        EN -> CS
    }

    companion object {
        fun fromTag(tag: String?): AppLanguage = when {
            tag.isNullOrBlank() -> CS
            tag.lowercase(Locale.ROOT).startsWith("en") -> EN
            else -> CS
        }
    }
}

class AppPreferences(private val storage: KeyValueStorage) {

    private val _themeMode = MutableStateFlow(loadThemeMode())
    val themeMode: StateFlow<ThemeMode> = _themeMode.asStateFlow()

    private val _language = MutableStateFlow(loadLanguage())
    val language: StateFlow<AppLanguage> = _language.asStateFlow()

    fun hasStoredLanguage(): Boolean = storage.getString(KEY_LANGUAGE) != null

    fun syncFromSystemIfPresent(tag: String?) {
        if (!tag.isNullOrBlank()) {
            val lang = AppLanguage.fromTag(tag)
            storage.putString(KEY_LANGUAGE, lang.tag)
            _language.value = lang
        }
    }

    fun setThemeMode(mode: ThemeMode) {
        storage.putString(KEY_THEME, mode.name)
        _themeMode.value = mode
    }

    fun setLanguage(lang: AppLanguage) {
        storage.putString(KEY_LANGUAGE, lang.tag)
        _language.value = lang
    }

    private fun loadThemeMode(): ThemeMode {
        val raw = storage.getString(KEY_THEME) ?: return ThemeMode.SYSTEM
        return ThemeMode.entries.firstOrNull { it.name == raw } ?: ThemeMode.SYSTEM
    }

    private fun loadLanguage(): AppLanguage {
        val raw = storage.getString(KEY_LANGUAGE) ?: return AppLanguage.CS
        return AppLanguage.fromTag(raw)
    }

    companion object {
        private const val KEY_THEME = "theme_mode"
        private const val KEY_LANGUAGE = "app_language"
    }
}
