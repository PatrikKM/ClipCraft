package com.clipcraft.editor.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.clipcraft.editor.data.AppLanguage
import com.clipcraft.editor.data.AppPreferences
import com.clipcraft.editor.data.RecentExport
import com.clipcraft.editor.data.RecentExportsRepository
import com.clipcraft.editor.data.ThemeMode
import com.clipcraft.editor.engine.export.ExportRepository
import com.clipcraft.editor.engine.export.ExportState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

class HomeViewModel(
    private val appPreferences: AppPreferences,
    private val recentExportsRepository: RecentExportsRepository
) : ViewModel() {

    val themeMode: StateFlow<ThemeMode> = appPreferences.themeMode
    val language: StateFlow<AppLanguage> = appPreferences.language
    val recentExports: StateFlow<List<RecentExport>> = recentExportsRepository.exports
    val exportState: StateFlow<ExportState> = ExportRepository.state

    init {
        refreshExports()
    }

    fun refreshExports() {
        viewModelScope.launch(Dispatchers.IO) {
            recentExportsRepository.loadVerified()
        }
    }

    fun cycleThemeMode() {
        appPreferences.setThemeMode(themeMode.value.next())
    }

    fun toggleLanguage(): AppLanguage {
        val next = language.value.toggled()
        appPreferences.setLanguage(next)
        return next
    }

    fun removeExport(id: String) {
        viewModelScope.launch(Dispatchers.IO) {
            recentExportsRepository.remove(id)
        }
    }
}
