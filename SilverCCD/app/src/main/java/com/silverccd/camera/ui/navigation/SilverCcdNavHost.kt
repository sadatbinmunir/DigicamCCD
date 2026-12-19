package com.silverccd.camera.ui.navigation

import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.silverccd.camera.di.AppContainer
import com.silverccd.camera.ui.develop.ReDevelopScreen
import com.silverccd.camera.ui.develop.ReDevelopViewModel
import com.silverccd.camera.ui.gallery.GalleryViewModel
import com.silverccd.camera.ui.gallery.MemoryStickGalleryScreen
import com.silverccd.camera.ui.studio.ContactSheetScreen
import com.silverccd.camera.ui.studio.RecipeQrScreen
import com.silverccd.camera.ui.viewfinder.ViewfinderScreen
import com.silverccd.camera.ui.viewfinder.ViewfinderViewModel

object Routes {
    const val VIEWFINDER = "viewfinder"
    const val GALLERY = "gallery"
    const val REDEVELOP = "redevelop/{negativeId}"
    const val CONTACT_SHEET = "contact_sheet/{ids}"
    const val RECIPES = "recipes"
}

@Composable
fun SilverCcdNavHost(
    container: AppContainer,
    viewfinderViewModel: ViewfinderViewModel,
    galleryViewModel: GalleryViewModel,
    reDevelopViewModel: ReDevelopViewModel,
    hasAudioPermission: Boolean,
    onRequestAudioPermission: () -> Unit,
    onRouteChanged: (String) -> Unit
) {
    val navController = rememberNavController()
    val vfState by viewfinderViewModel.uiState.collectAsStateWithLifecycle()

    LaunchedEffect(navController) {
        navController.currentBackStackEntryFlow.collect { entry ->
            onRouteChanged(entry.destination.route ?: Routes.VIEWFINDER)
        }
    }

    NavHost(
        navController = navController,
        startDestination = Routes.VIEWFINDER
    ) {
        composable(Routes.VIEWFINDER) {
            ViewfinderScreen(
                viewModel = viewfinderViewModel,
                hasAudioPermission = hasAudioPermission,
                onRequestAudioPermission = onRequestAudioPermission,
                onOpenGallery = { navController.navigate(Routes.GALLERY) },
                onOpenRecipes = { navController.navigate(Routes.RECIPES) }
            )
        }

        composable(Routes.GALLERY) {
            MemoryStickGalleryScreen(
                viewModel = galleryViewModel,
                activeCameraParams = vfState.params,
                onBack = { navController.popBackStack() },
                onReDevelop = { id -> navController.navigate("redevelop/${Uri.encode(id)}") },
                onOpenContactSheet = { ids ->
                    val encoded = Uri.encode(ids.joinToString(","))
                    navController.navigate("contact_sheet/$encoded")
                }
            )
        }

        composable(
            route = Routes.REDEVELOP,
            arguments = listOf(navArgument("negativeId") { type = NavType.StringType })
        ) { backStackEntry ->
            val id = backStackEntry.arguments?.getString("negativeId") ?: return@composable
            ReDevelopScreen(
                negativeId = id,
                viewModel = reDevelopViewModel,
                onBack = { navController.popBackStack() }
            )
        }

        composable(
            route = Routes.CONTACT_SHEET,
            arguments = listOf(navArgument("ids") { type = NavType.StringType })
        ) { backStackEntry ->
            val raw = backStackEntry.arguments?.getString("ids").orEmpty()
            val ids = raw.split(",").filter { it.isNotBlank() }
            ContactSheetScreen(
                negativeIds = ids,
                repository = container.galleryDevelopRepository,
                onBack = { navController.popBackStack() }
            )
        }

        composable(Routes.RECIPES) {
            RecipeQrScreen(
                currentCameraParams = vfState.params,
                repository = container.galleryDevelopRepository,
                onApplyRecipe = { params -> viewfinderViewModel.applyRecipe(params) },
                onBack = { navController.popBackStack() }
            )
        }
    }
}
