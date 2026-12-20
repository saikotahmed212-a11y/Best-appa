package com.example.ui

import android.app.Application
import android.net.VpnService
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.AutoPilotApp
import com.example.automation.AutomationConfig
import com.example.automation.AutomationForegroundService
import com.example.automation.AutomationMode
import com.example.automation.QuickPreset
import com.example.automation.SessionRuntimeState
import com.example.automation.StepType
import com.example.automation.WorkflowPreset
import com.example.automation.WorkflowStep
import com.example.automation.defaultStepsFor
import com.example.data.ActivityLogEntity
import com.example.data.ScheduleEntity
import com.example.data.SessionEntity
import com.example.data.ThemeMode
import com.example.data.UserPrefs
import com.example.privilege.PrivilegeState
import com.example.privilege.RootCommandExecutor
import com.example.security.LeakAuditItem
import com.example.security.LeakSelfTestRunner
import com.example.security.LogSanitizer
import com.example.vpn.AutoPilotVpnService
import com.example.vpn.BulkProxyParser
import com.example.vpn.FailoverStrategy
import com.example.vpn.ProxyNode
import com.example.vpn.ProxyProtocol
import com.example.vpn.ZeroLeakGuard
import com.example.vpn.ZeroLeakState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale

enum class AppScreen {
    HOME,
    AUTOMATIONS,
    VPN,
    PROFILE,
    MONITOR,
    TAB_DETAIL,
    HISTORY
}

class AutoPilotViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as AutoPilotApp
    private val repo = app.repository
    private val prefsStore = app.preferences
    val engine = app.engine
    val poolManager = app.poolManager

    val prefs: StateFlow<UserPrefs> = prefsStore.prefsFlow.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000),
        UserPrefs()
    )

    val proxies: StateFlow<List<ProxyNode>> = repo.proxies.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000),
        emptyList()
    )

    val sessions: StateFlow<List<SessionEntity>> = repo.sessions.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000),
        emptyList()
    )

    val schedules: StateFlow<List<ScheduleEntity>> = repo.schedules.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000),
        emptyList()
    )

    val logs: StateFlow<List<ActivityLogEntity>> = repo.logs.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000),
        emptyList()
    )

    val runtime: StateFlow<SessionRuntimeState> = engine.state
    val zeroLeak: StateFlow<ZeroLeakState> = ZeroLeakGuard.state
    val privilege: StateFlow<PrivilegeState> = RootCommandExecutor.state

    private val _screen = MutableStateFlow(AppScreen.HOME)
    val screen: StateFlow<AppScreen> = _screen.asStateFlow()

    private val _selectedTabIndex = MutableStateFlow(1)
    val selectedTabIndex: StateFlow<Int> = _selectedTabIndex.asStateFlow()

    private val _draftConfig = MutableStateFlow(AutomationConfig())
    val draftConfig: StateFlow<AutomationConfig> = _draftConfig.asStateFlow()

    private val _auditItems = MutableStateFlow<List<LeakAuditItem>>(emptyList())
    val auditItems: StateFlow<List<LeakAuditItem>> = _auditItems.asStateFlow()

    private val _auditRunning = MutableStateFlow(false)
    val auditRunning: StateFlow<Boolean> = _auditRunning.asStateFlow()

    private val _toastMessage = MutableStateFlow<String?>(null)
    val toastMessage: StateFlow<String?> = _toastMessage.asStateFlow()

    private val _isTestingNodes = MutableStateFlow(false)
    val isTestingNodes: StateFlow<Boolean> = _isTestingNodes.asStateFlow()

    private val _rootConsoleOutput = MutableStateFlow("")
    val rootConsoleOutput: StateFlow<String> = _rootConsoleOutput.asStateFlow()

    private val _cacheSizeMb = MutableStateFlow("0.0 MB")
    val cacheSizeMb: StateFlow<String> = _cacheSizeMb.asStateFlow()

    private val _dbSizeKb = MutableStateFlow("0 KB")
    val dbSizeKb: StateFlow<String> = _dbSizeKb.asStateFlow()

    private var activeSessionDbId: Long = 0L

    init {
        refreshStorageSizes()
        viewModelScope.launch {
            val initial = prefsStore.prefsFlow.first()
            ZeroLeakGuard.update {
                it.copy(
                    killSwitchEnabled = initial.killSwitchEnabled,
                    blockHomeCountryIp = initial.blockHomeCountryIp
                )
            }
            _draftConfig.value = _draftConfig.value.copy(
                tabCount = initial.defaultTabs,
                concurrentPool = initial.defaultConcurrent,
                refreshIntervalSec = initial.defaultRefreshSec,
                scrollIntervalSec = initial.defaultScrollSec,
                killSwitchStrict = initial.killSwitchEnabled,
                blockHomeCountryIp = initial.blockHomeCountryIp
            )
        }
    }

    fun navigate(target: AppScreen) {
        _screen.value = target
    }

    fun openTabDetail(tabIndex: Int) {
        _selectedTabIndex.value = tabIndex
        _screen.value = AppScreen.TAB_DETAIL
    }

    fun clearToast() {
        _toastMessage.value = null
    }

    fun showToast(msg: String) {
        _toastMessage.value = LogSanitizer.sanitize(msg)
    }

    fun updateDraft(transform: (AutomationConfig) -> AutomationConfig) {
        _draftConfig.value = transform(_draftConfig.value)
    }

    fun applyQuickPreset(preset: QuickPreset) {
        updateDraft {
            it.copy(
                quickPreset = preset,
                tabCount = preset.tabs,
                refreshIntervalSec = preset.refreshSec,
                scrollIntervalSec = preset.scrollSec,
                strictBarrierWipe = preset == QuickPreset.STEALTH_MAX || it.strictBarrierWipe,
                canvasAudioIsolation = preset != QuickPreset.LIGHT
            )
        }
    }

    fun selectWorkflowPreset(preset: WorkflowPreset) {
        updateDraft {
            it.copy(
                mode = AutomationMode.WORKFLOW,
                workflowPreset = preset,
                steps = defaultStepsFor(preset)
            )
        }
    }

    fun addWorkflowStep(type: StepType) {
        updateDraft { cfg ->
            val nextId = (cfg.steps.maxOfOrNull { it.id } ?: 0L) + 1L
            cfg.copy(steps = cfg.steps + WorkflowStep(nextId, type, waitSeconds = 4, optional = false))
        }
    }

    fun moveStep(index: Int, delta: Int) {
        updateDraft { cfg ->
            val target = index + delta
            if (target !in cfg.steps.indices || index !in cfg.steps.indices) return@updateDraft cfg
            val list = cfg.steps.toMutableList()
            val item = list.removeAt(index)
            list.add(target, item)
            cfg.copy(steps = list)
        }
    }

    fun deleteStep(index: Int) {
        updateDraft { cfg ->
            if (index !in cfg.steps.indices) return@updateDraft cfg
            cfg.copy(steps = cfg.steps.filterIndexed { i, _ -> i != index })
        }
    }

    fun startAutomation() {
        val cfg = _draftConfig.value
        val urls = cfg.parsedUrls()
        if (urls.isEmpty()) {
            showToast("Enter at least one valid URL first")
            return
        }
        viewModelScope.launch {
            val id = repo.insertSession(
                SessionEntity(
                    title = urls.first().removePrefix("https://").removePrefix("http://").substringBefore('/'),
                    urlsCsv = cfg.urlsRaw,
                    mode = cfg.mode.label,
                    tabCount = cfg.tabCount,
                    concurrentPool = cfg.concurrentPool,
                    refreshIntervalSec = cfg.refreshIntervalSec,
                    scrollIntervalSec = cfg.scrollIntervalSec,
                    status = "Running",
                    devicePool = cfg.devicePool.label
                )
            )
            activeSessionDbId = id
        }
        AutomationForegroundService.start(app)
        engine.startSession(cfg)
        _screen.value = AppScreen.MONITOR
    }

    fun stopAutomation() {
        engine.stopSession()
        AutomationForegroundService.stop(app)
        val snap = runtime.value
        if (activeSessionDbId > 0L) {
            viewModelScope.launch {
                val existing = sessions.value.firstOrNull { it.id == activeSessionDbId }
                if (existing != null) {
                    repo.updateSession(
                        existing.copy(
                            status = "Stopped",
                            refreshes = snap.refreshes,
                            scrolls = snap.scrolls,
                            roundsCompleted = snap.round,
                            runtimeSec = snap.runtimeSec
                        )
                    )
                }
            }
        }
    }

    fun restartAutomation() {
        val cfg = runtime.value.activeConfig ?: _draftConfig.value
        engine.startSession(cfg)
        AutomationForegroundService.start(app)
    }

    fun addSchedule(label: String, urls: String, mode: String, tabCount: Int, hour: Int, minute: Int, repeat: Boolean) {
        viewModelScope.launch {
            repo.insertSchedule(
                ScheduleEntity(
                    label = label.trim().ifBlank { "Scheduled Run" },
                    urlsCsv = urls.trim(),
                    mode = mode,
                    tabCount = tabCount.coerceIn(1, 100),
                    timeHour = hour.coerceIn(0, 23),
                    timeMinute = minute.coerceIn(0, 59),
                    repeatDaily = repeat,
                    enabled = true
                )
            )
            showToast("Schedule saved")
        }
    }

    fun toggleSchedule(schedule: ScheduleEntity) {
        viewModelScope.launch {
            repo.updateSchedule(schedule.copy(enabled = !schedule.enabled))
        }
    }

    fun deleteSchedule(id: Long) {
        viewModelScope.launch { repo.deleteSchedule(id) }
    }

    fun deleteSession(id: Long) {
        viewModelScope.launch { repo.deleteSession(id) }
    }

    // ---- Proxy Management (Residential / Mobile ONLY, starts empty!) ----
    fun addBulkProxies(
        raw: String,
        protocol: ProxyProtocol,
        groupLabel: String,
        udpOverSocks5: Boolean,
        rotationUrlPlain: String
    ): Int {
        val nodes = BulkProxyParser.parseLines(raw, protocol, groupLabel, udpOverSocks5, rotationUrlPlain)
        if (nodes.isEmpty()) {
            showToast("No valid proxies detected")
            return 0
        }
        viewModelScope.launch {
            repo.addProxies(nodes)
            if (rotationUrlPlain.isNotBlank()) {
                val cur = prefs.value.rotationConfig
                prefsStore.updateRotationConfig(
                    rawUrl = rotationUrlPlain,
                    method = cur.method,
                    intervalSec = cur.minIntervalSec,
                    waitSec = cur.reconnectWaitSec,
                    autoRotate = cur.autoRotateEnabled,
                    triggerDirectly = cur.triggerDirectly
                )
            }
            repo.log("VPN", "Added ${nodes.size} private ${protocol.label} proxy node(s)")
            showToast("Added ${nodes.size} proxy node(s)")
        }
        return nodes.size
    }

    fun selectProxy(node: ProxyNode) {
        viewModelScope.launch { repo.selectProxy(node.id) }
    }

    fun deleteProxy(id: Long) {
        viewModelScope.launch { repo.deleteProxy(id) }
    }

    fun clearAllProxies() {
        viewModelScope.launch {
            repo.clearAllProxies()
            showToast("All saved proxies cleared")
        }
    }

    fun testAllProxies() {
        val list = proxies.value
        if (list.isEmpty()) {
            showToast("Add a private residential/mobile proxy first")
            return
        }
        _isTestingNodes.value = true
        viewModelScope.launch {
            var healthyCount = 0
            for (node in list) {
                val res = app.healthChecker.testNode(node)
                val updated = if (res != null) {
                    healthyCount++
                    node.copy(
                        lastExitIp = res.ip,
                        lastCountryCode = res.countryCode,
                        lastCountryName = res.countryName,
                        lastPingMs = res.pingMs,
                        isHealthy = true,
                        lastCheckedMs = System.currentTimeMillis()
                    )
                } else {
                    node.copy(
                        lastPingMs = -1,
                        isHealthy = false,
                        lastCheckedMs = System.currentTimeMillis()
                    )
                }
                repo.updateProxy(updated)
            }
            _isTestingNodes.value = false
            showToast("Tested ${list.size} node(s) — $healthyCount healthy")
        }
    }

    fun connectSelectedOrFirstProxy(onNeedVpnPermission: (android.content.Intent) -> Unit) {
        val list = proxies.value
        val node = list.firstOrNull { it.isSelected } ?: list.firstOrNull()
        if (node == null) {
            showToast("No residential/mobile proxy saved. Tap + Add first.")
            return
        }
        val prep = runCatching { VpnService.prepare(app) }.getOrNull()
        if (prep != null) {
            onNeedVpnPermission(prep)
            return
        }
        AutoPilotVpnService.startConnect(app, node, prefs.value.rotationConfig)
        showToast("Connecting to ${node.displayName()}…")
    }

    fun disconnectProxy() {
        AutoPilotVpnService.sendAction(app, AutoPilotVpnService.ACTION_DISCONNECT)
        showToast("Disconnecting tunnel")
    }

    fun rotateIpNow() {
        val cfg = prefs.value.rotationConfig
        if (!cfg.isConfigured()) {
            showToast("Configure a Mobile Rotation Link URL first")
            return
        }
        AutoPilotVpnService.pendingRotationConfig = cfg
        if (AutoPilotVpnService.instance != null) {
            AutoPilotVpnService.sendAction(app, AutoPilotVpnService.ACTION_ROTATE_NOW)
            showToast("Triggering mobile IP rotation…")
        } else {
            showToast("Connect proxy tunnel first to verify rotated Exit IP")
        }
    }

    fun switchToNextProxy(onNeedVpnPermission: (android.content.Intent) -> Unit) {
        val list = proxies.value
        if (list.size < 2) {
            showToast("Add multiple proxies to switch nodes")
            return
        }
        val curIdx = list.indexOfFirst { it.isSelected }.takeIf { it >= 0 } ?: 0
        val next = list[(curIdx + 1) % list.size]
        viewModelScope.launch {
            repo.selectProxy(next.id)
            connectSelectedOrFirstProxy(onNeedVpnPermission)
        }
    }

    fun saveRotationConfig(
        rawUrl: String?,
        method: String,
        intervalSec: Int,
        waitSec: Int,
        autoRotate: Boolean,
        triggerDirectly: Boolean
    ) {
        viewModelScope.launch {
            prefsStore.updateRotationConfig(rawUrl, method, intervalSec, waitSec, autoRotate, triggerDirectly)
            val updated = prefsStore.prefsFlow.first().rotationConfig
            AutoPilotVpnService.pendingRotationConfig = updated
            showToast("Rotation link config saved (AES-256-GCM)")
        }
    }

    fun runLeakAudit() {
        _auditRunning.value = true
        viewModelScope.launch {
            _auditItems.value = LeakSelfTestRunner.runAudit(app, prefs.value.flagSecureEnabled)
            _auditRunning.value = false
        }
    }

    // ---- Privilege Engine ----
    fun verifyRoot() {
        viewModelScope.launch {
            val res = RootCommandExecutor.verifyRoot()
            showToast(if (res.isSuccess) "Root (UID 0) verified" else "Root unavailable or denied")
        }
    }

    fun verifyShizuku() {
        viewModelScope.launch {
            val res = RootCommandExecutor.verifyShizuku(app)
            showToast(if (res.isSuccess) "Shizuku (UID 2000) verified" else res.exceptionOrNull()?.message ?: "Shizuku failed")
        }
    }

    fun restoreSystemSettings() {
        viewModelScope.launch {
            showToast(RootCommandExecutor.restoreOriginalSystemSettings(app))
        }
    }

    fun runDiagnostic(cmd: String) {
        viewModelScope.launch {
            _rootConsoleOutput.value = RootCommandExecutor.runDiagnosticCommand(cmd)
        }
    }

    // ---- Profile & Preferences ----
    fun updateProfile(name: String, email: String, telegram: String) {
        viewModelScope.launch {
            prefsStore.updateProfile(name, email, telegram)
            showToast("Profile updated")
        }
    }

    fun setThemeMode(mode: ThemeMode) {
        viewModelScope.launch { prefsStore.setThemeMode(mode) }
    }

    fun setFlagSecure(enabled: Boolean) {
        viewModelScope.launch { prefsStore.setFlagSecure(enabled) }
    }

    fun updateDefaults(tabs: Int, concurrent: Int, refreshSec: Int, scrollSec: Int) {
        viewModelScope.launch {
            prefsStore.updateDefaults(tabs, concurrent, refreshSec, scrollSec)
            _draftConfig.value = _draftConfig.value.copy(
                tabCount = tabs,
                concurrentPool = concurrent,
                refreshIntervalSec = refreshSec,
                scrollIntervalSec = scrollSec
            )
        }
    }

    fun setKeepAlive(enabled: Boolean) = viewModelScope.launch { prefsStore.setKeepAlive(enabled) }
    fun setAutoResume(enabled: Boolean) = viewModelScope.launch { prefsStore.setAutoResume(enabled) }
    fun setKillSwitch(enabled: Boolean) {
        ZeroLeakGuard.update { it.copy(killSwitchEnabled = enabled) }
        viewModelScope.launch { prefsStore.setKillSwitch(enabled) }
    }
    fun setBlockHomeCountry(enabled: Boolean) {
        ZeroLeakGuard.update { it.copy(blockHomeCountryIp = enabled) }
        viewModelScope.launch { prefsStore.setBlockHomeCountry(enabled) }
    }
    fun setAutoFailover(enabled: Boolean) = viewModelScope.launch { prefsStore.setAutoFailover(enabled) }
    fun setFailoverStrategy(s: FailoverStrategy) = viewModelScope.launch { prefsStore.setFailoverStrategy(s) }
    fun dismissPermissionGate() = viewModelScope.launch { prefsStore.setPermissionGateDismissed(true) }

    fun clearWebCache() {
        viewModelScope.launch {
            val mb = poolManager.performDeepBarrierWipe()
            refreshStorageSizes()
            showToast(String.format(Locale.US, "Cleared %.2f MB web cache", mb))
        }
    }

    fun refreshStorageSizes() {
        viewModelScope.launch {
            val webBytes = poolManager.calculateWebCacheSizeBytes()
            _cacheSizeMb.value = String.format(Locale.US, "%.1f MB", webBytes / (1024.0 * 1024.0))
            val dbFile = app.getDatabasePath("autopilot_v7_vault.db")
            val dbBytes = if (dbFile.exists()) dbFile.length() else 0L
            _dbSizeKb.value = "${dbBytes / 1024} KB"
        }
    }

    fun readCrashLog(): String {
        val f = File(app.filesDir, "last_crash.txt")
        return if (f.exists()) LogSanitizer.sanitize(f.readText().take(4000)) else "No crash logs recorded."
    }

    fun buildExportJson(stripSecrets: Boolean): String {
        val root = JSONObject()
        val p = prefs.value
        root.put("version", "7.0.0")
        root.put("ownerName", p.ownerName)
        root.put("defaultTabs", p.defaultTabs)
        root.put("defaultConcurrent", p.defaultConcurrent)
        root.put("defaultRefreshSec", p.defaultRefreshSec)
        root.put("defaultScrollSec", p.defaultScrollSec)
        val arr = JSONArray()
        proxies.value.forEach { n ->
            val o = JSONObject()
            o.put("label", n.label)
            o.put("host", n.host)
            o.put("port", n.port)
            o.put("protocol", n.protocol.name)
            if (!stripSecrets) {
                o.put("username", n.username)
                o.put("passwordEncrypted", n.passwordEncrypted)
            }
            arr.put(o)
        }
        root.put("proxies", arr)
        return root.toString(2)
    }

    fun importJson(raw: String) {
        viewModelScope.launch {
            runCatching {
                val obj = JSONObject(raw)
                val arr = obj.optJSONArray("proxies") ?: JSONArray()
                val imported = mutableListOf<ProxyNode>()
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val host = o.optString("host", "").trim()
                    val port = o.optInt("port", 0)
                    if (host.isBlank() || port !in 1..65535) continue
                    val proto = runCatching { ProxyProtocol.valueOf(o.optString("protocol", "SOCKS5")) }
                        .getOrDefault(ProxyProtocol.SOCKS5)
                    imported.add(
                        ProxyNode(
                            label = o.optString("label", ""),
                            host = host,
                            port = port,
                            protocol = proto,
                            username = o.optString("username", ""),
                            passwordEncrypted = o.optString("passwordEncrypted", "")
                        )
                    )
                }
                repo.addProxies(imported)
                showToast("Imported ${imported.size} proxy node(s)")
            }.onFailure {
                showToast("Invalid backup JSON file")
            }
        }
    }

    fun resetLocalVault() {
        viewModelScope.launch {
            engine.stopSession()
            disconnectProxy()
            repo.resetVault()
            prefsStore.resetAll()
            poolManager.performDeepBarrierWipe()
            refreshStorageSizes()
            showToast("Local vault completely wiped")
        }
    }
}
