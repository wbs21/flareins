package com.rrajath.grove.ui

import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraphBuilder
import com.rrajath.grove.agendafeature.ui.agenda.AgendaScreen
import com.rrajath.grove.ui.agenda.AgendaViewModelFactory
import com.rrajath.grove.attachui.ui.attach.AttachmentViewerScreen
import com.rrajath.grove.ui.nav.DeepLinks
import com.rrajath.grove.ui.nav.Routes
import com.rrajath.grove.ui.nav.screen
import com.rrajath.grove.ui.reminders.ReminderResolveScreen
import com.rrajath.grove.ui.search.SearchScreen

internal fun NavGraphBuilder.groveMiscGraph(
    navController: androidx.navigation.NavHostController,
    runningClock: com.rrajath.grove.coremodel.clock.RunningClock?,
    attachmentColors: com.rrajath.grove.coreui.ui.theme.GroveColors,
) {
            screen(
                Routes.REMINDER,
                deepLinks = DeepLinks.navDeepLinks(Routes.REMINDER),
            ) { entry ->
                ReminderResolveScreen(
                    fileName = entry.arguments?.getString("fileName").orEmpty(),
                    headingPath = entry.arguments?.getString("headingPath").orEmpty(),
                    level = entry.arguments?.getString("level")?.toIntOrNull() ?: 1,
                    onResolved = { ref ->
                        val clockIn = entry.arguments?.getString("clockIn") == "true"
                        navController.navigate(
                            Routes.note(ref.encode(), mode = "read", clockIn = clockIn)
                        ) { popUpTo(Routes.REMINDER) { inclusive = true } }
                    },
                    onFailed = {
                        navController.navigate(Routes.HOME) {
                            popUpTo(Routes.REMINDER) { inclusive = true }
                        }
                    },
                )
            }
            screen(
                Routes.SEARCH,
                deepLinks = DeepLinks.navDeepLinks(Routes.SEARCH),
            ) { entry ->
                SearchScreen(
                    initialQuery = entry.arguments?.getString("q"),
                    initialNotebook = entry.arguments?.getString("notebook"),
                    onBack = { navController.popBackStack() },
                    onOpenNote = { ref -> navController.navigate(Routes.note(ref.encode())) },
                    onOpenTextMatch = { ref, bodyLine ->
                        navController.navigate(Routes.note(ref.encode(), revealLine = bodyLine))
                    },
                    onShowInNotebook = { ref -> navController.navigate(Routes.note(ref.encode())) },
                    runningClock = runningClock,
                )
            }
            screen(
                Routes.AGENDA,
                deepLinks = DeepLinks.navDeepLinks(Routes.AGENDA),
            ) {
                AgendaScreen(
                    onBack = { navController.popBackStack() },
                    onOpenNote = { ref -> navController.navigate(Routes.note(ref.encode())) },
                    onShowInNotebook = { ref -> navController.navigate(Routes.note(ref.encode())) },
                    viewModel = viewModel(factory = AgendaViewModelFactory),
                )
            }

            screen(Routes.ATTACHMENT_VIEWER) { entry ->
                AttachmentViewerScreen(
                    path = entry.arguments?.getString("path").orEmpty(),
                    title = entry.arguments?.getString("title").orEmpty(),
                    colors = attachmentColors,
                    onClose = { navController.popBackStack() },
                )
            }
}
