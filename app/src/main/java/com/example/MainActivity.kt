package com.example

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Public
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.privilege.RootCommandExecutor
import com.example.ui.AppScreen
import com.example.ui.AutoPilotViewModel
import com.example.ui.components.PermissionGateDialog
import com.example.ui.screens.AutomationsScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.MonitorScreen
import com.example.ui.screens.ProfileScreen
import com.example.ui.screens.SessionHistoryCard
import com.example.ui.screens.TabDetailScreen
import com.example.ui.screens.VpnScreen
import com.example.ui.theme.ActionBlue
import com.example.ui.theme.AutoPilotTheme
import rikka.shizuku.Shizuku

class MainActivity : ComponentActivity() {

    private val shizukuPermListener = Shizuku.OnRequestPermissionResultListener { _, grantResult ->
        RootCommandExecutor.refreshShizukuAvailability()
        val msg = if (grantResult == PackageManager.PERMISSION_GRANTED) {
            "Shizuku permission granted"
        } else {
            "Shizuku permission denied"
        }
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        runCatching { Shizuku.addRequestPermissionResultListener(shizukuPermListener) }
        setContent {
            val vm: AutoPilotViewModel = viewModel()
            val prefs by vm.prefs.collectAsStateWithLifecycle()

            // Layer 10: Dynamic FLAG_SECURE Privacy Mode toggle
            LaunchedEffect(prefs.flagSecureEnabled) {
                if (prefs.flagSecureEnabled) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                }
            }

            AutoPilotTheme(themeMode = prefs.themeMode) {
                AutoPilotRoot(vm)
            }
        }
    }

    override fun onDestroy() {
        runCatching { Shizuku.removeRequestPermissionResultListener(shizukuPermListener) }
        super.onDestroy()
    }
}

@Composable
private fun AutoPilotRoot(vm: AutoPilotViewModel) {
    val context = LocalContext.current
    val prefs by vm.prefs.collectAsStateWithLifecycle()
    val proxies by vm.proxies.collectAsStateWithLifecycle()
    val sessions by vm.sessions.collectAsStateWithLifecycle()
    val schedules by vm.schedules.collectAsStateWithLifecycle()
    val logs by vm.logs.collectAsStateWithLifecycle()
    val runtime by vm.runtime.collectAsStateWithLifecycle()
    val zeroLeak by vm.zeroLeak.collectAsStateWithLifecycle()
    val privilege by vm.privilege.collectAsStateWithLifecycle()
    val screen by vm.screen.collectAsStateWithLifecycle()
    val selectedTab by vm.selectedTabIndex.collectAsStateWithLifecycle()
    val draft by vm.draftConfig.collectAsStateWithLifecycle()
    val auditItems by vm.auditItems.collectAsStateWithLifecycle()
    val auditRunning by vm.auditRunning.collectAsStateWithLifecycle()
    val isTestingNodes by vm.isTestingNodes.collectAsStateWithLifecycle()
    val toastMsg by vm.toastMessage.collectAsStateWithLifecycle()
    val dbSize by vm.dbSizeKb.collectAsStateWithLifecycle()
    val cacheSize by vm.cacheSizeMb.collectAsStateWithLifecycle()
    val rootConsole by vm.rootConsoleOutput.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(toastMsg) {
        val m = toastMsg ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(m)
        vm.clearToast()
    }

    var permRefreshTick by remember { mutableIntStateOf(0) }
    var showPermGate by remember { mutableStateOf(false) }

    val notifGranted = remember(permRefreshTick) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        } else true
    }
    val vpnAuthorized = remember(permRefreshTick) {
        runCatching { VpnService.prepare(context) == null }.getOrDefault(false)
    }
    val batteryIgnored = remember(permRefreshTick) {
        val pm = context.getSystemService(PowerManager::class.java)
        pm?.isIgnoringBatteryOptimizations(context.packageName) ?: true
    }

    LaunchedEffect(prefs.permissionGateDismissed) {
        if (!prefs.permissionGateDismissed && (!notifGranted || !vpnAuthorized || !batteryIgnored)) {
            showPermGate = true
        }
    }

    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        permRefreshTick++
    }
    val vpnLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        permRefreshTick++
        if (runCatching { VpnService.prepare(context) == null }.getOrDefault(false)) {
            vm.connectSelectedOrFirstProxy { }
        }
    }
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(vm.buildExportJson(stripSecrets = true).toByteArray(Charsets.UTF_8))
                }
                vm.showToast("Exported settings JSON (secrets stripped)")
            }.onFailure {
                vm.showToast("Export failed")
            }
        }
    }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching {
                val text = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }.orEmpty()
                vm.importJson(text)
            }.onFailure {
                vm.showToast("Import failed")
            }
        }
    }

    val openUrl: (String) -> Unit = { url ->
        runCatching {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
            context.startActivity(intent)
        }.onFailure {
            vm.showToast("Could not open link")
        }
    }

    val showBottomBar = screen == AppScreen.HOME ||
        screen == AppScreen.AUTOMATIONS ||
        screen == AppScreen.VPN ||
        screen == AppScreen.PROFILE

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        bottomBar = {
            if (showBottomBar) {
                NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                    val items = listOf(
                        Triple(AppScreen.HOME, "Home", Icons.Filled.Home),
                        Triple(AppScreen.AUTOMATIONS, "Automations", Icons.Filled.PlayCircle),
                        Triple(AppScreen.VPN, "VPN", Icons.Filled.Public),
                        Triple(AppScreen.PROFILE, "Profile", Icons.Filled.Person)
                    )
                    items.forEach { (dest, label, icon) ->
                        NavigationBarItem(
                            selected = screen == dest,
                            onClick = { vm.navigate(dest) },
                            icon = { Icon(icon, contentDescription = label) },
                            label = { Text(label) },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = Color.White,
                                indicatorColor = ActionBlue
                            )
                        )
                    }
                }
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            when (screen) {
                AppScreen.HOME -> HomeScreen(
                    prefs = prefs,
                    runtime = runtime,
                    zeroLeak = zeroLeak,
                    privilege = privilege,
                    schedules = schedules,
                    sessions = sessions,
                    webViewOutdated = vm.poolManager.isWebViewOutdated(),
                    onUpdateWebView = {
                        openUrl("https://play.google.com/store/apps/details?id=com.google.android.webview")
                    },
                    onOpenNewAutomation = { vm.navigate(AppScreen.AUTOMATIONS) },
                    onOpenMonitor = { vm.navigate(AppScreen.MONITOR) },
                    onOpenVpn = { vm.navigate(AppScreen.VPN) },
                    onOpenProfile = { vm.navigate(AppScreen.PROFILE) },
                    onOpenHistory = { vm.navigate(AppScreen.HISTORY) },
                    onJoinTelegram = { openUrl(prefs.telegramUrl) },
                    onAddSchedule = vm::addSchedule,
                    onToggleSchedule = vm::toggleSchedule,
                    onDeleteSchedule = vm::deleteSchedule,
                    onDeleteSession = vm::deleteSession
                )

                AppScreen.AUTOMATIONS -> AutomationsScreen(
                    config = draft,
                    onUpdateConfig = vm::updateDraft,
                    onApplyPreset = vm::applyQuickPreset,
                    onSelectWorkflow = vm::selectWorkflowPreset,
                    onAddStep = vm::addWorkflowStep,
                    onMoveStep = vm::moveStep,
                    onDeleteStep = vm::deleteStep,
                    onStart = vm::startAutomation
                )

                AppScreen.MONITOR -> MonitorScreen(
                    runtime = runtime,
                    zeroLeak = zeroLeak,
                    privilege = privilege,
                    logs = logs,
                    onBack = { vm.navigate(AppScreen.HOME) },
                    onOpenTab = vm::openTabDetail,
                    onPauseToggle = { vm.engine.togglePause() },
                    onStop = vm::stopAutomation,
                    onRestart = vm::restartAutomation,
                    onAddTab = { vm.engine.addTab() },
                    onRemoveTab = { vm.engine.removeTab(it) },
                    onRotateNow = vm::rotateIpNow,
                    onConnectVpn = { vm.connectSelectedOrFirstProxy { vpnLauncher.launch(it) } }
                )

                AppScreen.TAB_DETAIL -> TabDetailScreen(
                    tabIndex = selectedTab,
                    runtime = runtime,
                    zeroLeak = zeroLeak,
                    poolManager = vm.poolManager,
                    onSelectTab = vm::openTabDetail,
                    onBack = { vm.navigate(AppScreen.MONITOR) },
                    onReload = { vm.engine.reloadTab(it) },
                    onSwitchDevice = { vm.engine.switchTabDevice(it) },
                    onClearCache = vm::clearWebCache
                )

                AppScreen.VPN -> VpnScreen(
                    prefs = prefs,
                    zeroLeak = zeroLeak,
                    proxies = proxies,
                    auditItems = auditItems,
                    auditRunning = auditRunning,
                    isTestingNodes = isTestingNodes,
                    onConnect = { vm.connectSelectedOrFirstProxy { vpnLauncher.launch(it) } },
                    onDisconnect = vm::disconnectProxy,
                    onSwitch = { vm.switchToNextProxy { vpnLauncher.launch(it) } },
                    onRotateNow = vm::rotateIpNow,
                    onRunAudit = vm::runLeakAudit,
                    onAddBulkProxies = vm::addBulkProxies,
                    onSelectProxy = vm::selectProxy,
                    onDeleteProxy = vm::deleteProxy,
                    onClearAllProxies = vm::clearAllProxies,
                    onTestAll = vm::testAllProxies,
                    onSaveRotation = vm::saveRotationConfig,
                    onSetKillSwitch = vm::setKillSwitch,
                    onSetBlockHome = vm::setBlockHomeCountry,
                    onSetAutoFailover = vm::setAutoFailover,
                    onSetFailoverStrategy = vm::setFailoverStrategy
                )

                AppScreen.PROFILE -> ProfileScreen(
                    prefs = prefs,
                    privilege = privilege,
                    dbSizeKb = dbSize,
                    cacheSizeMb = cacheSize,
                    rootConsoleOutput = rootConsole,
                    onUpdateProfile = vm::updateProfile,
                    onSetTheme = vm::setThemeMode,
                    onSetFlagSecure = vm::setFlagSecure,
                    onUpdateDefaults = vm::updateDefaults,
                    onSetKeepAlive = vm::setKeepAlive,
                    onSetAutoResume = vm::setAutoResume,
                    onVerifyRoot = vm::verifyRoot,
                    onVerifyShizuku = vm::verifyShizuku,
                    onRequestShizukuPerm = {
                        RootCommandExecutor.requestShizukuPermission()
                    },
                    onRestoreSystem = vm::restoreSystemSettings,
                    onRunDiagnostic = vm::runDiagnostic,
                    onClearCache = vm::clearWebCache,
                    onExportJson = { exportLauncher.launch("autopilot-v7-backup.json") },
                    onImportJson = { importLauncher.launch(arrayOf("application/json", "text/plain")) },
                    onViewCrashLog = vm::readCrashLog,
                    onResetVault = vm::resetLocalVault,
                    onJoinTelegram = { openUrl(prefs.telegramUrl) },
                    onOpenPermissions = { showPermGate = true }
                )

                AppScreen.HISTORY -> {
                    BackHandler { vm.navigate(AppScreen.HOME) }
                    Column(modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconButton(onClick = { vm.navigate(AppScreen.HOME) }) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                            }
                            Text("Session History", style = MaterialTheme.typography.headlineSmall)
                        }
                        LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            items(sessions, key = { "hist_${it.id}" }) { s ->
                                SessionHistoryCard(s, onDelete = { vm.deleteSession(s.id) })
                            }
                            item { Spacer(Modifier.padding(bottom = 16.dp)) }
                        }
                    }
                }
            }
        }
    }

    if (showPermGate) {
        PermissionGateDialog(
            notificationsGranted = notifGranted,
            vpnAuthorized = vpnAuthorized,
            batteryIgnored = batteryIgnored,
            onGrantAll = {
                if (!notifGranted && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
                if (!vpnAuthorized) {
                    runCatching { VpnService.prepare(context) }.getOrNull()?.let { vpnLauncher.launch(it) }
                }
                if (!batteryIgnored) {
                    runCatching {
                        val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                            data = Uri.parse("package:${context.packageName}")
                        }
                        context.startActivity(intent)
                    }
                }
                permRefreshTick++
            },
            onRecheck = { permRefreshTick++ },
            onContinue = {
                showPermGate = false
                vm.dismissPermissionGate()
            }
        )
    }
}
