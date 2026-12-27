package com.clipcraft.editor.ui.navigation

import androidx.compose.runtime.Composable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.clipcraft.editor.data.AppLanguage
import com.clipcraft.editor.data.AppPreferences
import com.clipcraft.editor.data.RecentExportsRepository
import com.clipcraft.editor.domain.model.EditorMode
import com.clipcraft.editor.ui.ai.AiEditScreen
import com.clipcraft.editor.ui.ai.AiEditViewModel
import com.clipcraft.editor.ui.editor.EditorViewModel
import com.clipcraft.editor.ui.editor.Mp3EditorScreen
import com.clipcraft.editor.ui.editor.VideoEditorScreen
import com.clipcraft.editor.ui.home.HomeScreen
import com.clipcraft.editor.ui.home.HomeViewModel
import com.clipcraft.editor.ui.home.ReadmeScreen

@Composable
fun ClipCraftNavHost(
    appPreferences: AppPreferences,
    recentExportsRepository: RecentExportsRepository,
    onLanguageChanged: (AppLanguage) -> Unit
) {
    val navController = rememberNavController()

    NavHost(
        navController = navController,
        startDestination = "home"
    ) {
        composable("home") {
            val homeVm: HomeViewModel = viewModel(
                factory = object : ViewModelProvider.Factory {
                    @Suppress("UNCHECKED_CAST")
                    override fun <T : ViewModel> create(modelClass: Class<T>): T =
                        HomeViewModel(appPreferences, recentExportsRepository) as T
                }
            )
            HomeScreen(
                viewModel = homeVm,
                onOpenMode = { mode ->
                    navController.navigate("editor/${mode.name}") {
                        launchSingleTop = true
                    }
                },
                onOpenReadme = {
                    navController.navigate("readme") {
                        launchSingleTop = true
                    }
                },
                onLanguageChanged = onLanguageChanged
            )
        }

        composable("readme") {
            ReadmeScreen(onNavigateBack = { navController.popBackStack() })
        }

        composable(
            route = "editor/{mode}",
            arguments = listOf(navArgument("mode") { type = NavType.StringType })
        ) { backStackEntry ->
            val modeName = backStackEntry.arguments?.getString("mode") ?: EditorMode.VIDEO.name
            val mode = EditorMode.entries.firstOrNull { it.name == modeName } ?: EditorMode.VIDEO
            when (mode) {
                EditorMode.AI_EDIT -> {
                    val aiVm: AiEditViewModel = viewModel(
                        key = "editor_AI_EDIT",
                        factory = object : ViewModelProvider.Factory {
                            @Suppress("UNCHECKED_CAST")
                            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                                AiEditViewModel(recentExportsRepository) as T
                        }
                    )
                    AiEditScreen(
                        viewModel = aiVm,
                        onNavigateBack = { navController.popBackStack() }
                    )
                }
                EditorMode.MP3 -> {
                    val editorVm: EditorViewModel = viewModel(
                        key = "editor_${mode.name}",
                        factory = object : ViewModelProvider.Factory {
                            @Suppress("UNCHECKED_CAST")
                            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                                EditorViewModel(mode, recentExportsRepository) as T
                        }
                    )
                    Mp3EditorScreen(
                        viewModel = editorVm,
                        onNavigateBack = { navController.popBackStack() }
                    )
                }
                else -> {
                    val editorVm: EditorViewModel = viewModel(
                        key = "editor_${mode.name}",
                        factory = object : ViewModelProvider.Factory {
                            @Suppress("UNCHECKED_CAST")
                            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                                EditorViewModel(mode, recentExportsRepository) as T
                        }
                    )
                    VideoEditorScreen(
                        viewModel = editorVm,
                        onNavigateBack = { navController.popBackStack() }
                    )
                }
            }
        }
    }
}
