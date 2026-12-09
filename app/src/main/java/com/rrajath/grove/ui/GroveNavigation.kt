package com.rrajath.grove.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.rrajath.grove.GroveApplication
import com.rrajath.grove.R
import com.rrajath.grove.capture.ShortcutSyncer
import com.rrajath.grove.coremodel.settings.GroveSettings
import com.rrajath.grove.coreui.ui.components.FlareInsBackController
import com.rrajath.grove.coreui.ui.components.FlareInsTopBar
import com.rrajath.grove.coreui.ui.components.GroveActionSnackbar
import com.rrajath.grove.coreui.ui.components.GroveUndoSnackbar
import com.rrajath.grove.coreui.ui.components.LocalFlareInsBackController
import com.rrajath.grove.coreui.ui.components.LocalFlareInsTopBarVisible
import com.rrajath.grove.taskeditor.ui.editor.EditRegion
import com.rrajath.grove.ui.nav.DeepLinks
import com.rrajath.grove.ui.nav.Routes
import com.rrajath.grove.ui.nav.navEnterTransition
import com.rrajath.grove.ui.nav.navExitTransition
import com.rrajath.grove.ui.nav.navPopEnterTransition
import com.rrajath.grove.ui.nav.navPopExitTransition
import com.rrajath.grove.ui.nav.screen
import com.rrajath.grove.coreui.ui.newbadge.LocalNewBadges
import com.rrajath.grove.coreui.ui.newbadge.NewBadges
import com.rrajath.grove.ui.reminders.ExactAlarmPromptDialog
import com.rrajath.grove.ui.reminders.ReminderAccessIntents
import com.rrajath.grove.ui.settings.FlareInsOnboardingScreen
import com.rrajath.grove.coreui.ui.theme.grove
import com.rrajath.grove.coreui.ui.theme.groveColorsFor
import kotlinx.coroutines.launch

/**
 * A projection of [com.rrajath.grove.taskeditor.ui.editor.EditorUiState] carrying only what
 * the NOTE route needs to decide *whether* a pending (unsaved) edit exists —
 * deliberately without [com.rrajath.grove.taskeditor.ui.editor.EditorUiState.buffer], so
 * collecting it doesn't recompose the whole route on every keystroke.
 */
internal data class PendingEditKey(
    val dirty: Boolean,
    val region: EditRegion?,
    val fileName: String,
    val lineIndex: Int,
)

@Composable
internal fun GroveNavigation(
    settings: GroveSettings,
    viewModel: AppViewModel,
    deepLinkIntent: android.content.Intent? = null,
    onDeepLinkConsumed: (android.content.Intent) -> Unit = {},
) {
    val navController = rememberNavController()
    val activity = androidx.activity.compose.LocalActivity.current
    // Set when a bloom://capture or bloom://note deep link (widget, notification,
    // shortcut) arrives with no real prior navigation on the back stack. The
    // target screens read this to close by finishing the Activity instead of
    // popping onto HOME, which the user never chose to visit.
    var closeActivityOnExit by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route
    // The module switch lives above the NavHost so it survives every route.
    var moduleTab by rememberSaveable { mutableIntStateOf(0) }
    val backController = remember { FlareInsBackController() }
    val notesRoute = currentRoute == Routes.MD_NOTE || currentRoute == Routes.NOTES_SEARCH
    val checkinRoute = currentRoute == Routes.CHECKIN
    val accountStatsRoute = currentRoute == Routes.ACCOUNT_STATS
    val effectiveTab = when {
        notesRoute -> 1
        checkinRoute -> 2
        accountStatsRoute -> 3
        else -> moduleTab
    }
    val onboarding = currentRoute == Routes.ONBOARDING
    val flareInsRoute = currentRoute == Routes.HOME || onboarding || notesRoute ||
        checkinRoute || accountStatsRoute || currentRoute == Routes.SEARCH ||
        currentRoute?.startsWith("settings") == true
    val showModuleBar = flareInsRoute
    val showBarBack = showModuleBar && !onboarding && currentRoute != Routes.HOME
    val app = androidx.compose.ui.platform.LocalContext.current.applicationContext
            as com.rrajath.grove.GroveApplication

    // Shared-into-Grove content is appended to the configured file directly
    // (PRD §10); observed so it works even when the app was already running.
    val pendingShare by app.pendingShare.collectAsStateWithLifecycle()
    LaunchedEffect(pendingShare) {
        if (pendingShare != null) viewModel.consumeSharedContent()
    }

    // Quick-add writes the task first, then lands on its raw org editor so dates,
    // body text and repeaters can be filled in immediately.
    val quickAddCreated by viewModel.quickAddCreated.collectAsStateWithLifecycle()
    LaunchedEffect(quickAddCreated) {
        val created = quickAddCreated ?: return@LaunchedEffect
        viewModel.consumeQuickAddCreated()
        navController.navigate(
            Routes.note(
                created.ref.encode(),
                "edit",
                isNew = created.isNew,
                focus = true,
                titleFirst = created.titleFirst,
            ),
        )
    }

    // Launcher shortcuts, the capture widget, and the persistent capture
    // notification all launch bloom:// VIEW intents; NavHost doesn't consume
    // the hosting Activity's intent on its own, so route it through here on
    // both cold start and a warm-start onNewIntent (see MainActivity).
    val consumeDeepLink by rememberUpdatedState(onDeepLinkConsumed)
    LaunchedEffect(deepLinkIntent) {
        val intent = deepLinkIntent ?: return@LaunchedEffect
        val uri = intent.data
        try {
            val action = intent.action
            if (uri == null) return@LaunchedEffect
            if (action == android.content.Intent.ACTION_VIEW && DeepLinks.isAppScheme(uri.scheme)) {
                val hasNoRealBackStack = navController.previousBackStackEntry == null
                if (hasNoRealBackStack && (uri.host == "capture" || uri.host == "note")) {
                    closeActivityOnExit = true
                }
                // A bloom://capture/{templateId} arrival is a launcher shortcut
                // tap; tell the system so it can rank that shortcut by usage.
                if (uri.host == "capture") {
                    uri.pathSegments.firstOrNull()?.let { ShortcutSyncer.reportShortcutUsed(app, it) }
                }
                navController.handleDeepLink(intent)
                return@LaunchedEffect
            }
        } finally {
            // Navigated (or found nothing to do): the Intent is spent. Clearing
            // it here is what stops a cancelled capture from returning after a
            // process-death recreation or an uncovered configuration change.
            consumeDeepLink(intent)
        }
    }

    // Read the destination at call time: the top bar's callbacks outlive the
    // composition that created them, so a captured `currentRoute` goes stale
    // after the first navigation.
    fun routeNow(): String? = navController.currentDestination?.route

    /** Flush/save the active screen first, then run [after]. */
    fun leaveCurrentScreen(after: () -> Unit) {
        if (routeNow() == Routes.ONBOARDING) return
        val handler = if (routeNow() == Routes.MD_NOTE) backController.handler else null
        if (handler != null) handler(after) else after()
    }

    fun switchModule(tab: Int) {
        if (routeNow() == Routes.ONBOARDING) return
        leaveCurrentScreen {
            moduleTab = tab
            if (routeNow() != Routes.HOME) {
                navController.navigate(Routes.HOME) {
                    popUpTo(Routes.HOME) { inclusive = false }
                    launchSingleTop = true
                }
            }
        }
    }

    fun openSearchForModule() {
        val route = routeNow()
        if (route == Routes.ONBOARDING) return
        val tab = when (route) {
            Routes.MD_NOTE, Routes.NOTES_SEARCH -> 1
            Routes.CHECKIN -> 2
            Routes.ACCOUNT_STATS -> 3
            else -> moduleTab
        }
        leaveCurrentScreen {
            when (tab) {
                0 -> navController.navigate(Routes.search())
                1 -> navController.navigate(Routes.notesSearch())
                // Check-ins and accounting have no search surface.
            }
        }
    }

    fun openSettingsFromBar() {
        if (routeNow() == Routes.ONBOARDING) return
        leaveCurrentScreen { navController.navigate(Routes.SETTINGS) }
    }

    val newBadgeState by viewModel.newBadgeState.collectAsStateWithLifecycle()
    // Memoized on newBadgeState alone: an unrelated settings write must not hand
    // every NewDot/NewDotBadge consumer a fresh NewBadges instance.
    val onFeaturesSeen by rememberUpdatedState(viewModel::markNewFeaturesSeen)
    val newBadges = remember(newBadgeState) { NewBadges(newBadgeState) { ids -> onFeaturesSeen(ids) } }

    val liveClock by viewModel.liveClock.collectAsStateWithLifecycle()
    val clockStarts by app.clockService.startSeconds.exact.collectAsStateWithLifecycle()

    CompositionLocalProvider(
        LocalNewBadges provides newBadges,
        com.rrajath.grove.coreui.ui.components.clock.LocalClockStarts provides clockStarts,
    ) {
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            if (showModuleBar) {
                FlareInsTopBar(
                    selectedTab = effectiveTab,
                    onSelectTab = ::switchModule,
                    showBack = showBarBack,
                    onBack = {
                        leaveCurrentScreen {
                            if (!navController.popBackStack()) {
                                navController.navigate(Routes.HOME) { launchSingleTop = true }
                            }
                        }
                    },
                    onSearch = ::openSearchForModule,
                    onSettings = ::openSettingsFromBar,
                    enabled = !onboarding,
                )
            }
            CompositionLocalProvider(
                LocalFlareInsTopBarVisible provides showModuleBar,
                LocalFlareInsBackController provides backController,
            ) {
                NavHost(
                    navController = navController,
            startDestination = if (settings.onboardingDone || com.rrajath.grove.vault.TestVaultHook.skipOnboarding) {
                Routes.HOME
            } else {
                Routes.ONBOARDING
            },
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(MaterialTheme.grove.bg),
            enterTransition = navEnterTransition,
            exitTransition = navExitTransition,
            popEnterTransition = navPopEnterTransition,
            popExitTransition = navPopExitTransition,
        ) {
            groveNotesGraph(
                navController = navController,
                app = app,
                viewModel = viewModel,
                moduleTab = { moduleTab },
                scope = scope,
            )
            groveCheckinsGraph(app = app)
            groveAccountGraph(app = app)
            screen(Routes.ONBOARDING) {
                FlareInsOnboardingScreen(
                    onDone = {
                        viewModel.completeOnboarding()
                        navController.navigate(Routes.HOME) {
                            popUpTo(Routes.ONBOARDING) { inclusive = true }
                        }
                    },
                )
            }
            groveLegacyGraph(
                GroveLegacyGraphDeps(
                    navController = navController,
                    settings = settings,
                    closeActivityOnExit = { closeActivityOnExit },
                    setCloseActivityOnExit = { closeActivityOnExit = it },
                    finishActivity = { activity?.finish() },
                ),
            )
            groveMiscGraph(
                navController = navController,
                runningClock = liveClock?.clock,
                attachmentColors = groveColorsFor(settings.themeSelection.sanitized().dark),
            )
            groveCaptureGraph(
                navController = navController,
                viewModel = viewModel,
                settings = settings,
                closeActivityOnExit = { closeActivityOnExit },
                setCloseActivityOnExit = { closeActivityOnExit = it },
                finishActivity = { activity?.finish() },
            )
            groveSettingsGraph(
                navController = navController,
                settings = settings,
                viewModel = viewModel,
                notesSyncSettings = app.notesSyncSettings,
            )
                }
            }
        }
        // Clock out / Cancel from the agenda's clock surfaces (AppViewModel.clockSnack).
        val clockSnack by viewModel.clockSnack.collectAsStateWithLifecycle()
        GroveUndoSnackbar(
            snack = clockSnack,
            onUndo = viewModel::undoClock,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 14.dp),
        )
        // The one-time "Clock notifications are off" hint (ClockPermissionPrompt).
        val clockNotificationsOff by viewModel.clockNotificationsOff.collectAsStateWithLifecycle()
        val notificationsContext = androidx.compose.ui.platform.LocalContext.current
        GroveActionSnackbar(
            visible = clockNotificationsOff,
            message = stringResource(R.string.clock_snack_notifications_off),
            actionLabel = stringResource(R.string.clock_snack_notifications_settings),
            onAction = {
                viewModel.dismissClockNotificationsOff()
                com.rrajath.grove.ui.reminders.ReminderAccessIntents.openNotificationSettings(notificationsContext)
            },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 14.dp),
        )
    }
    }

    LaunchedEffect(settings.onboardingDone) {
        if (settings.onboardingDone) {
            viewModel.ensureNewBadgeBaseline()
        }
    }

    // One-time exact-alarm prompt: checked on every resume, and again once onboarding
    // finishes, so it queues behind that instead of stacking.
    androidx.lifecycle.compose.LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        viewModel.checkExactAlarmPrompt()
    }
    LaunchedEffect(settings.onboardingDone) {
        viewModel.checkExactAlarmPrompt()
    }
    val exactAlarmPrompt by viewModel.exactAlarmPrompt.collectAsStateWithLifecycle()
    if (exactAlarmPrompt) {
        val context = androidx.compose.ui.platform.LocalContext.current
        ExactAlarmPromptDialog(
            onAllow = {
                viewModel.onExactAlarmPromptAllow()
                ReminderAccessIntents.openExactAlarmSettings(context)
            },
            onNotNow = viewModel::onExactAlarmPromptNotNow,
        )
    }

    // One-time notification access ask on the first clock-in, queued behind the above.
    com.rrajath.grove.ui.clock.ClockPermissionPrompt(
        settings = settings,
        enabled = settings.onboardingDone && !exactAlarmPrompt,
        onNotificationsOff = viewModel::showClockNotificationsOff,
    )

    // One-time warning for a vault folder served by another app (Seafile, Nextcloud...),
    // once per folder; queued behind the exact-alarm prompt. Hidden while the picker it
    // opens is up, and back again if the user cancels it.
    var pickingVaultFolder by remember { mutableStateOf(false) }
    val providerPickerContext = androidx.compose.ui.platform.LocalContext.current
    val providerFolderPicker = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        pickingVaultFolder = false
        if (uri != null) {
            providerPickerContext.contentResolver.takePersistableUriPermission(
                uri,
                android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
            viewModel.setVaultTreeUri(uri.toString())
        }
    }
    val warnUri = settings.vaultTreeUri
    if (warnUri != null && !pickingVaultFolder && !exactAlarmPrompt &&
        com.rrajath.grove.vault.VaultProvider.shouldShowWarningDialog(settings)
    ) {
        com.rrajath.grove.ui.vault.ProviderWarningDialog(
            treeUri = warnUri,
            onChooseAnother = {
                pickingVaultFolder = true
                providerFolderPicker.launch(null)
            },
            onUseAnyway = { viewModel.ackProviderWarning(warnUri) },
        )
    }
}
