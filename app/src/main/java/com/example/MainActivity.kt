package com.example

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuOpen
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.Router
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FabPosition
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.rememberCoroutineScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.core.auth.authStateFlow
import com.example.core.firebase.configureAppCheck
import com.example.core.preferences.AppPreferencesRepository
import com.example.core.preferences.UserUiPreferences
import com.example.core.utils.tr
import com.example.data.model.TeamRole
import com.example.data.repository.ErpRepository
import com.example.data.repository.FinanceAndInventoryRepository
import com.example.noc.data.local.NocDatabase
import com.example.noc.engine.LanReachabilityMonitor
import com.example.noc.repository.PersistentNocRepository
import com.example.ui.components.ErrorBannerWithExplain
import com.example.ui.components.FeatureStoriesDialog
import com.example.ui.components.GlobalSearchDialog
import com.example.ui.navigation.AppRoutes
import com.example.ui.screens.AccountAndCompaniesScreen
import com.example.ui.screens.ActivationRequestsScreen
import com.example.ui.screens.DeviceLoginCredentialsScreen
import com.example.ui.screens.AiAssistantScreen
import com.example.ui.screens.AuthScreen
import com.example.ui.screens.DashboardScreen
import com.example.ui.screens.DevicesScreen
import com.example.ui.screens.FiberManagementScreen
import com.example.ui.screens.FinanceScreen
import com.example.ui.screens.FreeUsersScreen
import com.example.ui.screens.MoreHubScreen
import com.example.ui.screens.NocIntelligenceScreen
import com.example.ui.screens.NocScreen
import com.example.ui.screens.NotificationsScreen
import com.example.ui.screens.PackagesAndCardsScreen
import com.example.ui.screens.PortalAndMessagingScreen
import com.example.ui.screens.QuickActionsModalSheet
import com.example.ui.screens.ReceiptArchiveScreen
import com.example.ui.screens.RemoteDeviceMappingsScreen
import com.example.ui.screens.ReportsAndPrintScreen
import com.example.ui.screens.SalesAndInventoryScreen
import androidx.navigation.NavType
import androidx.navigation.navArgument
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.SubscriberWorkspaceScreen
import com.example.ui.screens.SubscribersScreen
import com.example.ui.screens.TeamAndFieldScreen
import com.example.ui.screens.TowerBuilderScreen
import com.example.ui.theme.MyServicesProTheme
import com.example.viewmodel.AiAssistantViewModel
import com.example.viewmodel.MainErpViewModel
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        configureAppCheck(this, intent)

        val prefsRepo = AppPreferencesRepository(applicationContext)
        val erpRepo = ErpRepository(applicationContext)
        val finRepo = FinanceAndInventoryRepository(applicationContext)
        val nocDb = NocDatabase.getInstance(applicationContext)
        val nocRepo = PersistentNocRepository(nocDb.nocDao(), nocDb)
        val lanMonitor = LanReachabilityMonitor(applicationContext)

        setContent {
            val prefs by prefsRepo.preferencesFlow.collectAsStateWithLifecycle(initialValue = UserUiPreferences())
            // Phase 7C.1 session fix: FirebaseAuth restores the persisted user
            // asynchronously on cold start. Previously the UI used
            // `currentUser` (null until restore finishes) as the initial value,
            // so a signed-in owner briefly saw the login screen after
            // force-stop/relaunch. `authResolved` flips only on the first real
            // auth-state emission; until then we show a neutral loading state
            // instead of the AuthScreen. Guest entry is unaffected.
            var authResolved by remember { mutableStateOf(Firebase.auth.currentUser != null) }
            val authUser by produceState(initialValue = Firebase.auth.currentUser) {
                Firebase.auth.authStateFlow().collect { emitted ->
                    value = emitted
                    authResolved = true
                }
            }
            var guestModeActive by rememberSaveable { mutableStateOf(false) }
            val appScope = rememberCoroutineScope()

            LaunchedEffect(authUser) {
                if (authUser != null) guestModeActive = false
            }

            MyServicesProTheme(prefs = prefs) {
                val user = authUser
                if (!authResolved && user == null && !guestModeActive) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            CircularProgressIndicator()
                            Spacer(modifier = Modifier.height(12.dp))
                            Text(text = "جارٍ استعادة الجلسة…")
                        }
                    }
                } else if (user == null && !guestModeActive) {
                    AuthScreen(
                        currentThemeMode = prefs.themeMode,
                        onChangeThemeMode = { mode -> appScope.launch { prefsRepo.updateThemeMode(mode) } },
                        onAuthenticated = {},
                        onEnterGuestMode = {
                            appScope.launch {
                                prefsRepo.updateActivePageRole(TeamRole.OWNER.name)
                                prefsRepo.updateCustomActorName("")
                            }
                            guestModeActive = true
                        },
                        onEnterEmployeeMode = { role, staffName ->
                            appScope.launch {
                                prefsRepo.updateActivePageRole(role)
                                prefsRepo.updateCustomActorName(staffName)
                            }
                            guestModeActive = true
                        }
                    )
                } else {
                    val effectiveUid = user?.uid ?: "guest_developer"
                    val isGuest = (user == null && guestModeActive)
                    key(effectiveUid, isGuest) {
                        val mainVm: MainErpViewModel = viewModel(
                            key = "${effectiveUid}_$isGuest",
                            factory = MainErpViewModel.factory(
                                userId = effectiveUid,
                                isGuestMode = isGuest,
                                erpRepo = erpRepo,
                                finRepo = finRepo,
                                prefsRepo = prefsRepo,
                                persistentNocRepo = nocRepo,
                                lanMonitor = lanMonitor,
                                appContext = applicationContext
                            )
                        )
                        val aiVm: AiAssistantViewModel = viewModel(
                            key = "${effectiveUid}_${isGuest}_ai",
                            factory = AiAssistantViewModel.factory(erpRepo, mainVm.guestStore)
                        )
                        AuthenticatedErpShell(
                            mainVm = mainVm,
                            aiVm = aiVm,
                            onExitGuestMode = { guestModeActive = false }
                        )
                    }
                }
            }
        }
    }
}

private data class NavTabItem(
    val route: String,
    val labelAr: String,
    val labelEn: String,
    val icon: ImageVector,
    val testTag: String
)

@Composable
private fun AuthenticatedErpShell(
    mainVm: MainErpViewModel,
    aiVm: AiAssistantViewModel,
    onExitGuestMode: () -> Unit
) {
    val context = LocalContext.current
    val state by mainVm.uiState.collectAsStateWithLifecycle()
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route ?: AppRoutes.DASHBOARD
    val snackbarHostState = remember { SnackbarHostState() }

    var showQuickActions by remember { mutableStateOf(false) }
    var showGlobalSearch by remember { mutableStateOf(false) }
    var globalSearchInitialQuery by remember { mutableStateOf("") }
    var showFeatureStories by remember { mutableStateOf(false) }
    var addSubscriberTrigger by remember { mutableIntStateOf(0) }
    // Phase 7D.2: direct prefilled-editor requests from detail surfaces.
    var editSubscriberId by remember { mutableStateOf<String?>(null) }
    var editSubscriberRequestKey by remember { mutableIntStateOf(0) }
    var pendingAiError by remember { mutableStateOf<String?>(null) }

    // Optional Biometric / Device Lock gate
    val keyguard = remember { context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager }
    var unlocked by remember { mutableStateOf(!state.prefs.biometricLockEnabled) }
    val unlockLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        if (res.resultCode == Activity.RESULT_OK) unlocked = true
    }

    LaunchedEffect(state.prefs.biometricLockEnabled) {
        if (!state.prefs.biometricLockEnabled) {
            unlocked = true
        }
    }

    if (state.prefs.biometricLockEnabled && !unlocked && keyguard?.isDeviceSecure == true) {
        Box(
            modifier = Modifier.fillMaxSize().safeDrawingPadding(),
            contentAlignment = Alignment.Center
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(Icons.Filled.Lock, contentDescription = null, modifier = Modifier.size(48.dp), tint = MaterialTheme.colorScheme.primary)
                Text(tr("التطبيق مقفل للحماية", "App Locked"), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                Button(onClick = {
                    @Suppress("DEPRECATION")
                    val intent = keyguard.createConfirmDeviceCredentialIntent(
                        "MyServices Pro",
                        "تحقق من هويتك لفتح منظومة إدارة الشبكة"
                    )
                    if (intent != null) unlockLauncher.launch(intent) else unlocked = true
                }) {
                    Text(tr("فتح القفل", "Unlock"))
                }
            }
        }
        return
    }

    LaunchedEffect(state.snackbarMessage) {
        val msg = state.snackbarMessage
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            mainVm.clearMessages()
        }
    }

    val primaryTabs = listOf(
        NavTabItem(AppRoutes.DASHBOARD, "الرئيسية", "Home", Icons.Filled.Dashboard, "nav_dashboard"),
        NavTabItem(AppRoutes.SUBSCRIBERS, "المشتركين", "Subscribers", Icons.Filled.People, "nav_subscribers"),
        NavTabItem(AppRoutes.DEVICES, "الأجهزة", "Devices", Icons.Filled.Router, "nav_devices"),
        NavTabItem(AppRoutes.MORE, "المزيد", "More", Icons.Filled.Apps, "nav_more")
    )
    val isTopLevelRoute = primaryTabs.any { it.route == currentRoute }

    fun navigateToTab(route: String) {
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 600.dp

        Scaffold(
            snackbarHost = { SnackbarHost(snackbarHostState) },
            floatingActionButton = {
                // Phase 7C.2-E.3-C.1: center FAB suppressed on Devices — that screen
                // already has a header add-device button, and the centered FAB
                // overlapped the empty-state add button (short-content geometry).
                // Quick actions remain one tap away on the other three tabs.
                if (!useRail && isTopLevelRoute && currentRoute != AppRoutes.DEVICES) {
                    FloatingActionButton(
                        onClick = { showQuickActions = true },
                        shape = CircleShape,
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                        elevation = FloatingActionButtonDefaults.elevation(defaultElevation = 6.dp),
                        modifier = Modifier
                            .offset(y = 26.dp)
                            .size(56.dp)
                            .testTag("quick_actions_fab")
                    ) {
                        Icon(Icons.Filled.Add, contentDescription = tr("إجراءات سريعة", "Quick Actions"))
                    }
                }
            },
            floatingActionButtonPosition = FabPosition.Center,
            bottomBar = {
                if (!useRail && isTopLevelRoute) {
                    NavigationBar(windowInsets = WindowInsets.navigationBars) {
                        primaryTabs.take(2).forEach { tab ->
                            NavigationBarItem(
                                selected = currentRoute == tab.route,
                                onClick = { navigateToTab(tab.route) },
                                icon = { Icon(tab.icon, contentDescription = tr(tab.labelAr, tab.labelEn), modifier = Modifier.size(22.dp)) },
                                label = {
                                    Text(
                                        tr(tab.labelAr, tab.labelEn),
                                        style = MaterialTheme.typography.labelSmall,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                },
                                modifier = Modifier.testTag(tab.testTag)
                            )
                        }
                        Spacer(modifier = Modifier.size(40.dp))
                        primaryTabs.drop(2).forEach { tab ->
                            NavigationBarItem(
                                selected = currentRoute == tab.route,
                                onClick = { navigateToTab(tab.route) },
                                icon = { Icon(tab.icon, contentDescription = tr(tab.labelAr, tab.labelEn), modifier = Modifier.size(22.dp)) },
                                label = {
                                    Text(
                                        tr(tab.labelAr, tab.labelEn),
                                        style = MaterialTheme.typography.labelSmall,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                },
                                modifier = Modifier.testTag(tab.testTag)
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (useRail) {
                    val collapsed = state.prefs.desktopSidebarCollapsed
                    NavigationRail(
                        modifier = Modifier.fillMaxHeight(),
                        header = {
                            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                IconButton(onClick = { mainVm.toggleDesktopSidebar() }) {
                                    Icon(Icons.AutoMirrored.Filled.MenuOpen, contentDescription = tr("طي الشريط", "Toggle Rail"))
                                }
                                FloatingActionButton(
                                    onClick = { showQuickActions = true },
                                    modifier = Modifier.testTag("quick_actions_rail_fab")
                                ) {
                                    Icon(Icons.Filled.Add, contentDescription = tr("إجراءات سريعة", "Quick Actions"))
                                }
                            }
                        }
                    ) {
                        primaryTabs.forEach { tab ->
                            NavigationRailItem(
                                selected = currentRoute == tab.route,
                                onClick = { navigateToTab(tab.route) },
                                icon = { Icon(tab.icon, contentDescription = tr(tab.labelAr, tab.labelEn)) },
                                label = if (!collapsed) {
                                    { Text(tr(tab.labelAr, tab.labelEn)) }
                                } else null,
                                modifier = Modifier.testTag("${tab.testTag}_rail")
                            )
                        }
                    }
                }

                Column(modifier = Modifier.weight(1f).fillMaxHeight()) {
                    if (!state.errorMessage.isNullOrBlank()) {
                        Box(modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                            ErrorBannerWithExplain(
                                errorText = state.errorMessage.orEmpty(),
                                onDismiss = { mainVm.clearMessages() },
                                onExplainWithAi = { errText ->
                                    pendingAiError = errText
                                    mainVm.clearMessages()
                                    navController.navigate(AppRoutes.AI_ASSISTANT)
                                }
                            )
                        }
                    }

                    NavHost(
                        navController = navController,
                        startDestination = AppRoutes.DASHBOARD,
                        modifier = Modifier.weight(1f)
                    ) {
                        composable(AppRoutes.DASHBOARD) {
                            DashboardScreen(
                                state = state,
                                viewModel = mainVm,
                                onNavigate = { route -> navController.navigate(route) },
                                onJumpToSubscribersFilter = { filter ->
                                    mainVm.jumpToSubscribersFilter(filter)
                                    navigateToTab(AppRoutes.SUBSCRIBERS)
                                },
                                onOpenGlobalSearch = { initial ->
                                    globalSearchInitialQuery = initial
                                    showGlobalSearch = true
                                },
                                onOpenFeatureStories = { showFeatureStories = true },
                                onExitGuestMode = onExitGuestMode
                            )
                        }
                        composable(AppRoutes.SUBSCRIBERS) {
                            SubscribersScreen(
                                state = state,
                                viewModel = mainVm,
                                openAddDialogTrigger = addSubscriberTrigger,
                                onOpenSubscriberWorkspace = { subId -> navController.navigate(AppRoutes.subscriberWorkspace(subId)) },
                                editSubscriberId = editSubscriberId,
                                editRequestKey = editSubscriberRequestKey
                            )
                        }
                        composable(AppRoutes.DEVICES) {
                            DevicesScreen(
                                state = state,
                                viewModel = mainVm,
                                onOpenNoc = { navController.navigate(AppRoutes.NOC) },
                                onOpenFiber = { navController.navigate(AppRoutes.FIBER_MANAGEMENT) },
                                onOpenCpeCredentials = { navController.navigate(AppRoutes.CPE_CREDENTIALS) }
                            )
                        }
                        composable(AppRoutes.MORE) {
                            MoreHubScreen(
                                state = state,
                                onNavigate = { route -> navController.navigate(route) },
                                onJumpToSubscribersFilter = { filter ->
                                    mainVm.jumpToSubscribersFilter(filter)
                                    navigateToTab(AppRoutes.SUBSCRIBERS)
                                },
                                onOpenVoiceGlobalSearch = { spoken ->
                                    globalSearchInitialQuery = spoken
                                    showGlobalSearch = true
                                }
                            )
                        }
                        composable(AppRoutes.PACKAGES_CARDS) {
                            PackagesAndCardsScreen(state = state, viewModel = mainVm, onBack = { navController.popBackStack() })
                        }
                        composable(AppRoutes.FINANCE) {
                            FinanceScreen(state = state, viewModel = mainVm, onBack = { navController.popBackStack() })
                        }
                        composable(AppRoutes.SALES_INVENTORY) {
                            SalesAndInventoryScreen(state = state, viewModel = mainVm, onBack = { navController.popBackStack() })
                        }
                        composable(AppRoutes.TEAM_FIELD) {
                            TeamAndFieldScreen(
                                state = state,
                                viewModel = mainVm,
                                onBack = { navController.popBackStack() },
                                onOpenSubscriberWorkspace = { subId -> navController.navigate(AppRoutes.subscriberWorkspace(subId)) }
                            )
                        }
                        composable(AppRoutes.REPORTS) {
                            ReportsAndPrintScreen(state = state, onBack = { navController.popBackStack() })
                        }
                        composable(AppRoutes.PORTAL_MESSAGING) {
                            PortalAndMessagingScreen(state = state, viewModel = mainVm, onBack = { navController.popBackStack() })
                        }
                        composable(AppRoutes.NOTIFICATIONS) {
                            NotificationsScreen(state = state, viewModel = mainVm, onBack = { navController.popBackStack() })
                        }
                        composable(AppRoutes.AI_ASSISTANT) {
                            AiAssistantScreen(
                                state = state,
                                aiViewModel = aiVm,
                                pendingErrorToExplain = pendingAiError,
                                onClearPendingError = { pendingAiError = null },
                                onNavigate = { route -> navController.navigate(route) },
                                onBack = { navController.popBackStack() }
                            )
                        }
                        composable(AppRoutes.COMPANIES_ACCOUNT) {
                            AccountAndCompaniesScreen(
                                state = state,
                                viewModel = mainVm,
                                onBack = { navController.popBackStack() },
                                onExitGuestMode = onExitGuestMode
                            )
                        }
                        composable(AppRoutes.SETTINGS) {
                            SettingsScreen(
                                state = state,
                                viewModel = mainVm,
                                onOpenFeatureStories = { showFeatureStories = true },
                                onExitGuestMode = onExitGuestMode,
                                onOpenCpeCredentials = { navController.navigate(AppRoutes.CPE_CREDENTIALS) },
                                onOpenRemoteMappings = { navController.navigate(AppRoutes.REMOTE_MAPPINGS) },
                                onOpenPortalMessaging = { navController.navigate(AppRoutes.PORTAL_MESSAGING) },
                                onOpenNotifications = { navController.navigate(AppRoutes.NOTIFICATIONS) },
                                onBack = { navController.popBackStack() }
                            )
                        }
                        composable(AppRoutes.CPE_CREDENTIALS) {
                            DeviceLoginCredentialsScreen(state = state, viewModel = mainVm, onBack = { navController.popBackStack() })
                        }
                        composable(AppRoutes.REMOTE_MAPPINGS) {
                            RemoteDeviceMappingsScreen(state = state, viewModel = mainVm, onBack = { navController.popBackStack() })
                        }
                        composable(AppRoutes.ACTIVATION_REQUESTS) {
                            ActivationRequestsScreen(state = state, viewModel = mainVm, onBack = { navController.popBackStack() })
                        }
                        composable(AppRoutes.RECEIPT_ARCHIVE) {
                            ReceiptArchiveScreen(state = state, onBack = { navController.popBackStack() })
                        }
                        composable(AppRoutes.FREE_USERS) {
                            FreeUsersScreen(
                                state = state,
                                viewModel = mainVm,
                                onJumpToSubscribers = { filter ->
                                    mainVm.jumpToSubscribersFilter(filter)
                                    navigateToTab(AppRoutes.SUBSCRIBERS)
                                },
                                onBack = { navController.popBackStack() }
                            )
                        }
                        composable(AppRoutes.NOC) {
                            NocScreen(
                                state = state,
                                viewModel = mainVm,
                                onBack = { navController.popBackStack() },
                                onOpenFiber = { navController.navigate(AppRoutes.FIBER_MANAGEMENT) },
                                onOpenTowerBuilder = { navController.navigate(AppRoutes.TOWER_BUILDER) },
                                onOpenIntelligence = { navController.navigate(AppRoutes.NOC_INTELLIGENCE) }
                            )
                        }
                        composable(AppRoutes.FIBER_MANAGEMENT) {
                            FiberManagementScreen(
                                state = state,
                                viewModel = mainVm,
                                onBack = { navController.popBackStack() },
                                onOpenSubscriberWorkspace = { subId -> navController.navigate(AppRoutes.subscriberWorkspace(subId)) }
                            )
                        }
                        composable(AppRoutes.TOWER_BUILDER) {
                            TowerBuilderScreen(
                                state = state,
                                viewModel = mainVm,
                                onBack = { navController.popBackStack() }
                            )
                        }
                        composable(AppRoutes.NOC_INTELLIGENCE) {
                            NocIntelligenceScreen(
                                state = state,
                                viewModel = mainVm,
                                onBack = { navController.popBackStack() }
                            )
                        }
                        composable(
                            route = AppRoutes.SUBSCRIBER_WORKSPACE,
                            arguments = listOf(navArgument("subscriberId") { type = NavType.StringType })
                        ) { entry ->
                            val subId = entry.arguments?.getString("subscriberId").orEmpty()
                            SubscriberWorkspaceScreen(
                                subscriberId = subId,
                                state = state,
                                viewModel = mainVm,
                                onNavigate = { route -> navController.navigate(route) },
                                onBack = { navController.popBackStack() },
                                onEditSubscriber = { targetId ->
                                    editSubscriberId = targetId
                                    editSubscriberRequestKey++
                                    navigateToTab(AppRoutes.SUBSCRIBERS)
                                }
                            )
                        }
                    }
                }
            }
        }
    }

    if (showQuickActions) {
        QuickActionsModalSheet(
            state = state,
            viewModel = mainVm,
            onDismiss = { showQuickActions = false },
            onOpenAddSubscriber = {
                addSubscriberTrigger++
                navigateToTab(AppRoutes.SUBSCRIBERS)
            }
        )
    }

    if (showGlobalSearch) {
        GlobalSearchDialog(
            state = state,
            initialQuery = globalSearchInitialQuery,
            onDismiss = { showGlobalSearch = false },
            onNavigate = { route -> navController.navigate(route) },
            onOpenSubscriberFilter = { filter ->
                mainVm.jumpToSubscribersFilter(filter)
                navigateToTab(AppRoutes.SUBSCRIBERS)
            }
        )
    }

    if (showFeatureStories) {
        FeatureStoriesDialog(
            onDismiss = { showFeatureStories = false },
            onNavigate = { route -> navController.navigate(route) }
        )
    }
}
