package com.rrajath.grove.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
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
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.rrajath.grove.GroveApplication
import com.rrajath.grove.R
import com.rrajath.grove.capture.ShortcutSyncer
import com.rrajath.grove.org.LocalDates
import com.rrajath.grove.settings.GroveSettings
import com.rrajath.grove.ui.components.FlareInsBackController
import com.rrajath.grove.ui.components.FlareInsTopBar
import com.rrajath.grove.ui.components.GroveActionSnackbar
import com.rrajath.grove.ui.components.GroveUndoSnackbar
import com.rrajath.grove.ui.components.LocalFlareInsBackController
import com.rrajath.grove.ui.components.LocalFlareInsTopBarVisible
import com.rrajath.grove.ui.editor.EditRegion
import com.rrajath.grove.ui.nav.DeepLinks
import com.rrajath.grove.ui.nav.Routes
import com.rrajath.grove.ui.nav.navEnterTransition
import com.rrajath.grove.ui.nav.navExitTransition
import com.rrajath.grove.ui.nav.navPopEnterTransition
import com.rrajath.grove.ui.nav.navPopExitTransition
import com.rrajath.grove.ui.nav.popToNotebooksHome
import com.rrajath.grove.ui.nav.screen
import com.rrajath.grove.ui.newbadge.LocalNewBadges
import com.rrajath.grove.ui.newbadge.NewBadges
import com.rrajath.grove.ui.reminders.ExactAlarmPromptDialog
import com.rrajath.grove.ui.reminders.ReminderAccessIntents
import com.rrajath.grove.ui.screens.GroveDrawerContent
import com.rrajath.grove.ui.settings.FlareInsOnboardingScreen
import com.rrajath.grove.ui.theme.grove
import com.rrajath.grove.ui.theme.groveColorsFor
import com.rrajath.grove.vault.Notebook
import com.rrajath.grove.vault.matchOpenedFileToNotebook
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch



/** Favorites scoped to [fileName], for resolving each row's ★ by customId rather than raw line index. */
private fun favoritesFor(
    favorites: List<com.rrajath.grove.data.FavoriteNote>,
    fileName: String,
): List<com.rrajath.grove.data.FavoriteNote> = favorites.filter { it.fileName == fileName }

/**
 * A projection of [com.rrajath.grove.ui.editor.EditorUiState] carrying only what
 * the NOTE route needs to decide *whether* a pending (unsaved) edit exists —
 * deliberately without [com.rrajath.grove.ui.editor.EditorUiState.buffer], so
 * collecting it doesn't recompose the whole route on every keystroke (see C2,
 * PERFORMANCE_AUDIT 2026-09-16). The buffer itself is read separately, only
 * inside the read-mode branch that actually needs the text.
 */
internal data class PendingEditKey(
    val dirty: Boolean,
    val region: EditRegion?,
    val fileName: String,
    val lineIndex: Int,
)

/**
 * The file name of an externally-opened .org file, e.g. from tapping one in a
 * file manager. `content://` URIs from other providers carry a display name
 * via [android.provider.OpenableColumns.DISPLAY_NAME] rather than a usable
 * path segment (the last segment is often an opaque document id); `file://`
 * URIs have no content resolver row, so the path segment is all there is.
 */
private fun externalOrgFileName(context: android.content.Context, uri: android.net.Uri): String? {
    if (uri.scheme == "file") return uri.lastPathSegment
    return runCatching {
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val nameIndex = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
            if (nameIndex >= 0 && cursor.moveToFirst()) cursor.getString(nameIndex) else null
        }
    }.getOrNull() ?: uri.lastPathSegment
}

/**
 * Human-readable form of the persisted SAF tree URI for the drawer header,
 * e.g. "primary:Documents/org" → "~/Documents/org".
 */
@Composable
private fun vaultDisplayPath(treeUri: String?): String {
    if (treeUri == null) return stringResource(R.string.nav_vault_no_folder)
    val storageRoot = stringResource(R.string.nav_vault_storage_root)
    val docId = runCatching {
        android.provider.DocumentsContract.getTreeDocumentId(treeUri.toUri())
    }.getOrNull() ?: return treeUri
    val path = docId.substringAfter(':', docId).ifEmpty { storageRoot }
    return if (docId.startsWith("primary:")) "~/$path" else path
}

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
    // shortcut) arrives with no real prior navigation on the back stack -- see
    // the "hasNoRealBackStack" check below. CAPTURE's onDismiss, CAPTURE_TEMPLATE's
    // onClose/onSaved, and NOTE's leaveNote read this to close by finishing the
    // Activity (back to wherever the user was before Grove) rather than by
    // popping the nav back stack onto Notebooks, which the user never chose to
    // visit. CAPTURE_TEMPLATE and NOTE clear it on disposal (however they're
    // left) so it can never leak into a later, ordinary in-app capture/note; the
    // "Manage templates" escape hatch off the picker clears it explicitly
    // since that's a deliberate trip further into the app, not a close.
    var closeActivityOnExit by remember { mutableStateOf(false) }
    val drawerState = rememberDrawerState(DrawerValue.Closed)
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
    // Read mode's breadcrumb "Notebooks" segment (see popToNotebooksHome).
    val openNotebooksHome: () -> Unit = { navController.popToNotebooksHome() }
    val favorites by viewModel.favorites.collectAsStateWithLifecycle()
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
                // deepLinkIsColdStart (true process cold start) turned out not to
                // track what actually matters: Grove's singleTask launchMode means
                // a widget/notification tap almost always redelivers onto an
                // *already-running* task via onNewIntent, so that flag was false in
                // the overwhelmingly common case and this never fired. What
                // determines whether "back" out of the target should exit the app
                // (rather than reveal whatever's underneath) is whether the
                // back stack, at the moment this deep link arrives, holds any
                // *real* prior navigation -- i.e. more than just the graph's own
                // mandatory start-destination entry. A size of 1 covers both a
                // genuine cold start and a warm start where the app was merely
                // sitting idle on Notebooks; either way there's nothing the user
                // actually visited to return to, so leaving should exit to
                // wherever the tap came from instead of surfacing Notebooks.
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
            // A .org file opened from outside Grove (file manager, "Open with",
            // or Grove set as its default handler; see the file-open intent-filter
            // on MainActivity in the manifest). This isn't one of the bloom://
            // NavDeepLinks above -- there's no route pattern an arbitrary
            // content:// / file:// URI could match -- so it's resolved by hand:
            // match the tapped file's name against a notebook already indexed in
            // the vault and open its outline.
            if ((action == android.content.Intent.ACTION_VIEW || action == android.content.Intent.ACTION_EDIT) &&
                (uri.scheme == "content" || uri.scheme == "file")
            ) {
                val requestedName = externalOrgFileName(app, uri)
                val match = requestedName?.let { name ->
                    // Room index, not vault.notebooks(): this only needs file
                    // names, and the index is already populated without parsing
                    // every notebook (PERFORMANCE_AUDIT_2026-09-16 F7).
                    val known = app.database.indexDao().notebooks()
                        .map { Notebook(it.fileName, it.noteCount, it.lastModified) }
                    matchOpenedFileToNotebook(name, known)
                }
                if (match != null) {
                    navController.navigate(Routes.outline(match.fileName, autoOpen = true)) { launchSingleTop = true }
                } else {
                    android.widget.Toast.makeText(
                        app,
                        if (requestedName != null) {
                            app.getString(R.string.nav_open_file_not_in_vault, requestedName, app.getString(R.string.app_name))
                        } else {
                            app.getString(R.string.nav_open_file_failed, app.getString(R.string.app_name))
                        },
                        android.widget.Toast.LENGTH_LONG,
                    ).show()
                }
            }
        } finally {
            // Navigated (or found nothing to do): the Intent is spent. Clearing
            // it here is what stops a cancelled capture from returning after a
            // process-death recreation or an uncovered configuration change.
            // Passes the exact Intent handled so a newer one that arrived
            // mid-resolve (cancelling this effect) is left untouched.
            consumeDeepLink(intent)
        }
    }

    // Read the destination at call time: the top bar's callbacks outlive the
    // composition that created them, so a captured `currentRoute` goes stale
    // after the first navigation.
    fun routeNow(): String? = navController.currentDestination?.route

    fun switchModule(tab: Int) {
        if (routeNow() == Routes.ONBOARDING) return
        moduleTab = tab
        if (routeNow() != Routes.HOME) {
            navController.navigate(Routes.HOME) {
                popUpTo(Routes.HOME) { inclusive = false }
                launchSingleTop = true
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
        when (tab) {
            0 -> navController.navigate(Routes.search())
            1 -> navController.navigate(Routes.notesSearch())
            // Check-ins and accounting have no search surface.
        }
    }

    fun openSettingsFromBar() {
        if (routeNow() == Routes.ONBOARDING) return
        navController.navigate(Routes.SETTINGS)
    }

    fun closeDrawerAnd(action: () -> Unit) {
        scope.launch { drawerState.close() }
        action()
    }

    val newBadgeState by viewModel.newBadgeState.collectAsStateWithLifecycle()
    // Memoized on newBadgeState alone: an unrelated settings write (see C1,
    // PERFORMANCE_AUDIT 2026-09-16) must not hand every NewDot/NewDotBadge
    // consumer a fresh NewBadges instance through LocalNewBadges.
    val onFeaturesSeen by rememberUpdatedState(viewModel::markNewFeaturesSeen)
    val newBadges = remember(newBadgeState) { NewBadges(newBadgeState) { ids -> onFeaturesSeen(ids) } }

    val whatsNewHistory by viewModel.whatsNewHistory.collectAsStateWithLifecycle()
    // A dot on Settings › About › What's New while the running build carries changes the user
    // hasn't opened the screen for; opening it stamps the build seen (also killing the launch modal).
    val whatsNewHasUnseen = settings.lastSeenChangelogBuild != com.rrajath.grove.BuildConfig.VERSION_CODE
    LaunchedEffect(Unit) { viewModel.loadWhatsNewHistory() }
    // Resolve today's daily note while the drawer is opening, so a tap on its Dailies
    // row finds the note already parsed (DailyNoteLookup) and renders at once.
    LaunchedEffect(drawerState.targetValue, settings.roamFeaturesEnabled) {
        if (drawerState.targetValue == DrawerValue.Open && settings.roamFeaturesEnabled) {
            app.dailyNoteLookup.warm()
        }
    }

    val liveClock by viewModel.liveClock.collectAsStateWithLifecycle()
    // ModalNavigationDrawer keeps drawerContent composed offscreen while closed;
    // don't mount SidebarClockCard's 1s ticker and pulse animation until visible.
    val drawerVisible by remember(drawerState) {
        derivedStateOf { drawerState.isOpen || drawerState.isAnimationRunning || drawerState.targetValue == DrawerValue.Open }
    }

    val clockStarts by app.clockService.startSeconds.exact.collectAsStateWithLifecycle()

    CompositionLocalProvider(
        LocalNewBadges provides newBadges,
        com.rrajath.grove.ui.components.clock.LocalClockStarts provides clockStarts,
    ) {
    ModalNavigationDrawer(
        drawerState = drawerState,
        gesturesEnabled = currentRoute == Routes.NOTEBOOKS,
        drawerContent = {
            ModalDrawerSheet(
                drawerContainerColor = MaterialTheme.grove.surface,
                modifier = Modifier.background(MaterialTheme.grove.surface),
            ) {
                GroveDrawerContent(
                    currentRoute = currentRoute,
                    vaultPath = vaultDisplayPath(settings.vaultTreeUri),
                    savedSearches = viewModel.savedSearches.collectAsStateWithLifecycle().value,
                    favorites = favorites,
                    logoFollowsTheme = settings.syncAppIconWithTheme,
                    roamFeaturesEnabled = settings.roamFeaturesEnabled,
                    todayShortLabel = remember {
                        LocalDates.format(java.time.LocalDate.now(), "EEEd", "EEE d")
                    },
                    onNavigate = { route -> closeDrawerAnd { navController.navigate(route) } },
                    onDeleteSavedSearch = { viewModel.deleteSavedSearch(it.id) },
                    onRenameSavedSearch = { id, name -> viewModel.renameSavedSearch(id, name) },
                    onMoveSavedSearch = { id, delta -> viewModel.moveSavedSearch(id, delta) },
                    onDeleteFavorite = { viewModel.removeFavorite(it.fileName, it.lineIndex, it.customId) },
                    onRenameFavorite = { fav, title -> viewModel.renameFavorite(fav.fileName, fav.lineIndex, title, fav.customId) },
                    onMoveFavorite = { fav, delta -> viewModel.moveFavorite(fav.fileName, fav.lineIndex, delta, fav.customId) },
                    clock = liveClock?.takeIf { drawerVisible && settings.clockCardPlacement.inSidebar },
                    // Close the drawer first, so its scrim doesn't cover the Undo snackbar.
                    onClockOut = { clock -> closeDrawerAnd { viewModel.clockOut(clock) } },
                    onClockCancel = { clock -> closeDrawerAnd { viewModel.cancelClock(clock) } },
                )
            }
        },
    ) {
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            if (showModuleBar) {
                FlareInsTopBar(
                    selectedTab = effectiveTab,
                    onSelectTab = ::switchModule,
                    showBack = showBarBack,
                    onBack = {
                        val handler = if (navController.currentDestination?.route == Routes.MD_NOTE) {
                            backController.handler
                        } else null
                        backController.handler = null
                        if (handler != null) {
                            handler()
                        } else if (!navController.popBackStack()) {
                            navController.navigate(Routes.HOME) { launchSingleTop = true }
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
            // Predictive-back fade-through (see ui/nav/NavTransitions.kt). NavHost
            // seeks these with the system back gesture's progress, so the previous
            // screen fades in as far as the user has dragged and rewinds on release.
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
                    viewModel = viewModel,
                    settings = settings,
                    favorites = favorites,
                    liveClock = liveClock,
                    openDrawer = { scope.launch { drawerState.open() } },
                    openNotebooksHome = openNotebooksHome,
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
                whatsNewHistory = whatsNewHistory,
            )
                }
            }
        }
        // Overlays whatever the capture route's onSaved popped back onto, since
        // AppViewModel (not a route-scoped ViewModel) owns this state -- see
        // AppViewModel.captureSavedSnack.
        // Clock out / Cancel from the sidebar card or the Notebooks banner (AppViewModel.clockSnack).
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
        val captureSavedSnack by viewModel.captureSavedSnack.collectAsStateWithLifecycle()
        GroveActionSnackbar(
            visible = captureSavedSnack != null,
            message = stringResource(
                R.string.nav_capture_saved_file,
                captureSavedSnack?.filePath?.substringAfterLast('/').orEmpty(),
            ),
            actionLabel = stringResource(R.string.nav_capture_visit_file),
            onAction = {
                val path = captureSavedSnack?.filePath ?: return@GroveActionSnackbar
                viewModel.dismissCaptureSavedSnack()
                navController.navigate(Routes.file(path, "read"))
            },
            // navigationBarsPadding, not a Scaffold's contentWindowInsets, since
            // this overlay sits above the whole NavHost rather than inside any
            // one screen's own inset-aware Scaffold (see GroveUndoSnackbar/
            // GroveToast, which rely on the latter).
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 14.dp),
        )
    }
    }
    }

    LaunchedEffect(settings.onboardingDone) {
        if (settings.onboardingDone) {
            viewModel.checkWhatsNew()
            viewModel.ensureNewBadgeBaseline()
        }
    }
    val whatsNew by viewModel.whatsNew.collectAsStateWithLifecycle()
    if (whatsNew.isNotEmpty()) {
        com.rrajath.grove.ui.screens.WhatsNewDialog(versions = whatsNew, onDismiss = viewModel::dismissWhatsNew)
    }

    // One-time exact-alarm prompt: checked on every resume, and again once onboarding
    // finishes or What's New closes, so it queues behind those instead of stacking.
    androidx.lifecycle.compose.LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        viewModel.checkExactAlarmPrompt()
    }
    LaunchedEffect(settings.onboardingDone, whatsNew.isEmpty()) {
        if (whatsNew.isEmpty()) viewModel.checkExactAlarmPrompt()
    }
    val exactAlarmPrompt by viewModel.exactAlarmPrompt.collectAsStateWithLifecycle()
    if (exactAlarmPrompt && whatsNew.isEmpty()) {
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
        enabled = settings.onboardingDone && whatsNew.isEmpty() && !exactAlarmPrompt,
        onNotificationsOff = viewModel::showClockNotificationsOff,
    )

    // One-time warning for a vault folder served by another app (Seafile, Nextcloud...),
    // once per folder; queued behind What's New and the exact-alarm prompt. Hidden while
    // the picker it opens is up, and back again if the user cancels it.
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
    if (warnUri != null && !pickingVaultFolder && whatsNew.isEmpty() && !exactAlarmPrompt &&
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
