package com.rrajath.grove.ui

import androidx.compose.runtime.DisposableEffect
import androidx.lifecycle.Lifecycle
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavGraphBuilder
import androidx.lifecycle.viewmodel.compose.viewModel
import com.rrajath.grove.coremodel.settings.GroveSettings
import com.rrajath.grove.ui.AppViewModel
import com.rrajath.grove.capturefeature.ui.capture.CaptureEditorScreen
import com.rrajath.grove.capturefeature.ui.capture.CapturePickerSheet
import com.rrajath.grove.capturefeature.ui.capture.TemplateEditScreen
import com.rrajath.grove.ui.nav.DeepLinks
import com.rrajath.grove.ui.nav.Routes
import com.rrajath.grove.ui.nav.screen

internal fun NavGraphBuilder.groveCaptureGraph(
    navController: androidx.navigation.NavHostController,
    viewModel: AppViewModel,
    settings: GroveSettings,
    closeActivityOnExit: () -> Boolean,
    setCloseActivityOnExit: (Boolean) -> Unit,
    finishActivity: () -> Unit,
) {
            screen(
                Routes.CAPTURE,
                deepLinks = DeepLinks.navDeepLinks(Routes.CAPTURE),
            ) { entry ->
                CapturePickerSheet(
                    // A quick double back-press used to pop twice: once from the
                    // sheet's own onDismissRequest and once from the system back
                    // dispatcher. On the widget's shallow deep-link back stack
                    // that popped past the start destination and left the NavHost
                    // empty (a blank white screen). Ignore the second callback:
                    // the entry is no longer RESUMED once it has been popped.
                    onDismiss = {
                        if (entry.isResumed()) {
                            if (closeActivityOnExit()) finishActivity() else navController.popBackStack()
                        }
                    },
                    onPickTemplate = { template ->
                        navController.navigate(Routes.capture(template.id)) {
                            popUpTo(Routes.CAPTURE) { inclusive = true }
                        }
                    },
                    onManage = {
                        // Deliberately going deeper into the app rather than
                        // closing out of the capture flow -- this must not
                        // finish the Activity once Settings is reached.
                        setCloseActivityOnExit(false)
                        navController.navigate(Routes.SETTINGS_CAPTURE_TEMPLATES) {
                            popUpTo(Routes.CAPTURE) { inclusive = true }
                        }
                    },
                    viewModel = viewModel(factory = CaptureViewModelFactory),
                )
            }
            screen(
                Routes.CAPTURE_TEMPLATE,
                // Launcher shortcuts (and any caller) can jump straight into a
                // specific template's editor: bloom://capture/builtin-journal etc.
                deepLinks = DeepLinks.navDeepLinks(Routes.CAPTURE_TEMPLATE),
            ) { entry ->
                // Any way of leaving this screen consumes the flag, so it never
                // survives to affect an unrelated, later capture.
                androidx.compose.runtime.DisposableEffect(Unit) {
                    onDispose { setCloseActivityOnExit(false) }
                }
                val closeCapture: () -> Unit = {
                    if (closeActivityOnExit()) finishActivity() else navController.popBackStack()
                }
                CaptureEditorScreen(
                    templateId = entry.arguments?.getString("templateId").orEmpty(),
                    onClose = closeCapture,
                    onSaved = { closeCapture() },
                    editModeFontSize = settings.editModeFontSize,
                    capitalizeHeadings = settings.capitalizeHeadings,
                    highlightCurrentLine = settings.highlightCurrentLine,
                    onOpenImage = { path, name -> navController.navigate(Routes.attachmentViewer(path, name)) },
                    viewModel = viewModel(factory = CaptureViewModelFactory),
                )
            }
            screen(Routes.TEMPLATE_EDIT) { entry ->
                TemplateEditScreen(
                    templateId = entry.arguments?.getString("templateId").orEmpty(),
                    onBack = { navController.popBackStack() },
                    viewModel = viewModel(factory = TemplatesViewModelFactory),
                )
            }

}

/**
 * True while this entry is the one on screen. Guards a dismiss/navigation
 * callback that can fire a second time after the entry is already popped.
 */
private fun androidx.navigation.NavBackStackEntry.isResumed() =
    lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)
