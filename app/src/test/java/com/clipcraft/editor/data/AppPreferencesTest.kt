package com.clipcraft.editor.data

import org.junit.Assert.assertEquals
import org.junit.Test

private class InMemoryKeyValueStorage : KeyValueStorage {
    private val map = mutableMapOf<String, String>()
    override fun getString(key: String): String? = map[key]
    override fun putString(key: String, value: String) {
        map[key] = value
    }
}

class AppPreferencesTest {
    @Test
    fun defaults_to_system_theme_and_cs_language() {
        val prefs = AppPreferences(InMemoryKeyValueStorage())
        assertEquals(ThemeMode.SYSTEM, prefs.themeMode.value)
        assertEquals(AppLanguage.CS, prefs.language.value)
    }

    @Test
    fun persists_theme_and_language_changes() {
        val store = InMemoryKeyValueStorage()
        val prefs = AppPreferences(store)
        prefs.setThemeMode(ThemeMode.LIGHT)
        prefs.setLanguage(AppLanguage.EN)

        val reloaded = AppPreferences(store)
        assertEquals(ThemeMode.LIGHT, reloaded.themeMode.value)
        assertEquals(AppLanguage.EN, reloaded.language.value)
    }

    @Test
    fun cycles_theme_and_toggles_language() {
        assertEquals(ThemeMode.DARK, ThemeMode.SYSTEM.next())
        assertEquals(ThemeMode.LIGHT, ThemeMode.DARK.next())
        assertEquals(ThemeMode.SYSTEM, ThemeMode.LIGHT.next())
        assertEquals(AppLanguage.EN, AppLanguage.CS.toggled())
        assertEquals(AppLanguage.CS, AppLanguage.EN.toggled())
    }

    @Test
    fun syncFromSystemIfPresent_maps_language_tags_case_insensitively() {
        val prefs = AppPreferences(InMemoryKeyValueStorage())
        prefs.syncFromSystemIfPresent("en-US")
        assertEquals(AppLanguage.EN, prefs.language.value)
        prefs.syncFromSystemIfPresent("CS-cz")
        assertEquals(AppLanguage.CS, prefs.language.value)
    }
}
