package com.example.automation

import android.content.Context
import android.webkit.WebView
import com.example.privilege.RootCommandExecutor
import com.example.security.LogSanitizer
import com.example.stealth.AgentScriptBuilder
import com.example.stealth.DeviceProfile
import com.example.stealth.StealthOptions
import com.example.stealth.UnlimitedDeviceProfileGenerator
import com.example.vpn.AutoPilotVpnService
import com.example.vpn.ZeroLeakGuard
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import org.json.JSONTokener
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Semaphore
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.resume
import kotlin.random.Random

data class SessionRuntimeState(
    val isRunning: Boolean = false,
    val isPaused: Boolean = false,
    val statusBadge: String = "Idle",
    val sessionTitle: String = "",
    val modeLabel: String = "",
    val round: Int = 1,
    val totalTabs: Int = 0,
    val liveTabs: Int = 0,
    val refreshes: Int = 0,
    val scrolls: Int = 0,
    val runtimeSec: Long = 0L,
    val lastCacheClearedMb: Double = 0.0,
    val lastUpdatedText: String = "--:--:--",
    val tabs: List<TabSnapshot> = emptyList(),
    val activeConfig: AutomationConfig? = null,
    val liveBanner: String = "Ready"
)

/**
 * Bug Fix #5:
 * - Awaits real onPageFinished (CompletableDeferred, 20s timeout + retry) — ZERO blind delay(2_800L)!
 * - Parses ALL evaluateJavascript results via org.json.JSONTokener (preserves Bengali & quotes!).
 * - Stop instantly flips session AND all 1..100 tabs to Stopped (fixes PDF Page 14 v5 bug!).
 * - Per-round Strict Full-Round Barrier Wipe & Auto-Restart with fresh SecureRandom profile.
 */
class AutomationEngine(
    private val context: Context,
    val poolManager: WebViewPoolManager,
    private val onLog: (String, String) -> Unit
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var runnerJob: Job? = null
    private var clockJob: Job? = null

    private val _state = MutableStateFlow(SessionRuntimeState())
    val state: StateFlow<SessionRuntimeState> = _state.asStateFlow()

    private val refreshesCounter = AtomicInteger(0)
    private val scrollsCounter = AtomicInteger(0)

    fun startSession(config: AutomationConfig) {
        stopSession()
        val urls = config.parsedUrls().ifEmpty {
            onLog("Error", "No valid target URLs supplied")
            return
        }
        val tabCount = config.tabCount.coerceIn(1, 100)
        val now = nowTime()
        refreshesCounter.set(0)
        scrollsCounter.set(0)

        val initialTabs = (1..tabCount).map { idx ->
            val targetUrl = urls[(idx - 1) % urls.size]
            val prof = UnlimitedDeviceProfileGenerator.generate(config.devicePool)
            TabSnapshot(
                tabIndex = idx,
                url = targetUrl,
                state = TabState.QUEUED,
                statusText = "Queued…",
                startedTime = now,
                lastActionTime = now,
                deviceProfile = prof,
                isDesktop = prof.isDesktop
            )
        }

        _state.value = SessionRuntimeState(
            isRunning = true,
            isPaused = false,
            statusBadge = "Running",
            sessionTitle = urls.first().removePrefix("https://").removePrefix("http://").substringBefore('/'),
            modeLabel = "${config.mode.label} • ${config.devicePool.label}",
            round = 1,
            totalTabs = tabCount,
            liveTabs = 0,
            tabs = initialTabs,
            activeConfig = config,
            lastUpdatedText = now,
            liveBanner = "Launching ${initialTabs.size} tabs (pool ${config.concurrentPool})"
        )

        onLog("Info", "Session started: $tabCount tabs (pool ${config.concurrentPool}), refresh ${config.refreshIntervalSec}s, scroll ${config.scrollIntervalSec}s")

        clockJob = scope.launch {
            while (isActive && _state.value.isRunning) {
                delay(1_000L)
                if (!_state.value.isPaused) {
                    val s = _state.value
                    val nextSec = s.runtimeSec + 1L
                    _state.value = s.copy(runtimeSec = nextSec)
                    if (config.sessionTimeLimitMin > 0 && nextSec >= config.sessionTimeLimitMin * 60L) {
                        onLog("Info", "Session time limit reached (${config.sessionTimeLimitMin}m)")
                        stopSession()
                        break
                    }
                }
            }
        }

        runnerJob = scope.launch {
            var currentRound = 1
            while (isActive && _state.value.isRunning) {
                if (config.killSwitchStrict && !ZeroLeakGuard.canLoadWebView()) {
                    _state.value = _state.value.copy(
                        statusBadge = "Hold (No Proxy)",
                        liveBanner = "Fail-closed: connect a verified Residential/Mobile proxy to load tabs"
                    )
                    poolManager.applyKillSwitchToAll()
                    delay(2_000L)
                    continue
                }

                // Sync TZ via Root if opted in
                if (config.rootSystemTzSync && RootCommandExecutor.state.value.rootVerified) {
                    RootCommandExecutor.syncRootTimezone(ZeroLeakGuard.state.value.verifiedTimezone)
                }

                val semaphore = Semaphore(config.concurrentPool.coerceIn(1, 12))
                val jobs = _state.value.tabs.map { tab ->
                    launch {
                        semaphore.acquire()
                        try {
                            if (isActive && _state.value.isRunning) {
                                runSingleTab(tab.tabIndex, config)
                            }
                        } finally {
                            semaphore.release()
                        }
                    }
                }
                jobs.forEach { it.join() }

                if (!isActive || !_state.value.isRunning) break

                // Check round limit
                if (config.roundLimit > 0 && currentRound >= config.roundLimit) {
                    onLog("Info", "Reached round limit (${config.roundLimit})")
                    stopSession()
                    break
                }

                // Strict Full-Round Barrier Wipe & Auto-Restart
                if (config.strictBarrierWipe) {
                    _state.value = _state.value.copy(
                        statusBadge = "Clearing Cache",
                        liveBanner = "Round $currentRound complete — Barrier Wipe in progress…"
                    )
                    val clearedMb = poolManager.performDeepBarrierWipe()
                    if (RootCommandExecutor.state.value.rootVerified) {
                        RootCommandExecutor.deepCleanWebCacheViaRoot(context.packageName)
                    }
                    onLog("Stealth", String.format(Locale.US, "Barrier Wipe cleared %.2f MB (Round %d)", clearedMb, currentRound))

                    // Rotate mobile proxy IP between rounds if enabled
                    if (config.autoRotateEachRound) {
                        AutoPilotVpnService.sendAction(context, AutoPilotVpnService.ACTION_ROTATE_NOW)
                    }

                    // Fresh SecureRandom devices for Round R+1
                    val jitterMs = Random.nextLong(1_500L, 3_000L)
                    delay(jitterMs)
                    currentRound++
                    val refreshedTabs = _state.value.tabs.map { t ->
                        val nextProf = UnlimitedDeviceProfileGenerator.generate(config.devicePool)
                        t.copy(
                            state = TabState.QUEUED,
                            statusText = "Round $currentRound queued…",
                            stepProgress = "",
                            deviceProfile = nextProf,
                            isDesktop = nextProf.isDesktop
                        )
                    }
                    _state.value = _state.value.copy(
                        round = currentRound,
                        statusBadge = "Running",
                        lastCacheClearedMb = clearedMb,
                        tabs = refreshedTabs,
                        liveBanner = "Round $currentRound started with fresh device fingerprints"
                    )
                } else {
                    currentRound++
                    _state.value = _state.value.copy(round = currentRound)
                    delay(config.refreshIntervalSec.coerceAtLeast(10) * 1_000L)
                }
            }
        }
    }

    private suspend fun runSingleTab(tabIndex: Int, config: AutomationConfig) {
        val snap = _state.value.tabs.firstOrNull { it.tabIndex == tabIndex } ?: return
        val profile = snap.deviceProfile ?: UnlimitedDeviceProfileGenerator.generate(config.devicePool)
        val z = ZeroLeakGuard.state.value
        val options = StealthOptions(
            timezoneId = z.verifiedTimezone,
            locale = Locale.US.toLanguageTag(),
            keepPageVisible = config.keepPageVisible,
            canvasAudioNoise = config.canvasAudioIsolation,
            blockWidevineDrm = config.blockWidevineDrm,
            spoofGeolocation = z.verifiedLat != 0.0 || z.verifiedLon != 0.0,
            geoLat = z.verifiedLat,
            geoLon = z.verifiedLon,
            proxyProtocol = z.activeProxyProtocol
        )

        updateTab(tabIndex) {
            it.copy(state = TabState.LIVE, statusText = "Loading…", lastActionTime = nowTime())
        }

        val wv = poolManager.getOrCreateWebView(
            tabIndex = tabIndex,
            profile = profile,
            options = options,
            blockMixedContent = config.blockMixedContent,
            onPageStarted = { idx, _ ->
                updateTab(idx) { it.copy(statusText = "Waiting for DOM…", lastActionTime = nowTime()) }
            },
            onPageFinished = { idx, _ ->
                updateTab(idx) { it.copy(statusText = "DOM Ready", lastActionTime = nowTime()) }
            }
        )

        onLog("Stealth", "Tab $tabIndex document_start fortress injected (${profile.label})")

        val loaded = loadUrlAndAwait(tabIndex, wv, snap.url, timeoutMs = 20_000L)
        if (!loaded) {
            updateTab(tabIndex) {
                it.copy(state = TabState.WAITING, statusText = "Load timeout — retrying", lastActionTime = nowTime())
            }
            if (!loadUrlAndAwait(tabIndex, wv, snap.url, timeoutMs = 20_000L)) {
                updateTab(tabIndex) {
                    it.copy(state = TabState.STOPPED, statusText = "Timed out over proxy", lastActionTime = nowTime())
                }
                return
            }
        }

        // Check for Turnstile / reCAPTCHA / hCaptcha
        if (config.pauseOnCaptcha) {
            val chJson = evalJsJson(wv, AgentScriptBuilder.buildChallengeDetector())
            if (chJson?.optBoolean("challenge", false) == true) {
                val kind = chJson.optString("kind", "captcha")
                updateTab(tabIndex) {
                    it.copy(
                        state = TabState.CHALLENGE,
                        statusText = "Challenge — Tap to Solve",
                        challengeKind = kind,
                        lastActionTime = nowTime()
                    )
                }
                onLog("Challenge", "Tab $tabIndex paused for human verification ($kind)")
                return
            }
        }

        // Execute workflow steps matching PDF timings (4s/5s waits, 10s scroll, 30s refresh)
        val steps = if (config.mode == AutomationMode.WORKFLOW) config.steps else listOf(
            WorkflowStep(1, StepType.SCROLL_35, config.scrollIntervalSec.coerceAtMost(10)),
            WorkflowStep(2, StepType.WAIT_SECONDS, config.refreshIntervalSec.coerceAtMost(30) / 2),
            WorkflowStep(3, StepType.SCROLL_65, config.scrollIntervalSec.coerceAtMost(10)),
            WorkflowStep(4, StepType.WAIT_SECONDS, config.refreshIntervalSec.coerceAtMost(30) / 2)
        )

        for ((pos, step) in steps.withIndex()) {
            while (_state.value.isPaused && _state.value.isRunning) {
                delay(500L)
            }
            if (!_state.value.isRunning) return

            updateTab(tabIndex) {
                it.copy(
                    state = TabState.LIVE,
                    stepProgress = "Step ${pos + 1}/${steps.size}: ${step.type.label}",
                    statusText = step.type.label,
                    lastActionTime = nowTime()
                )
            }

            when (step.type) {
                StepType.DISMISS_BANNERS -> {
                    evalJsJson(wv, AgentScriptBuilder.buildDismissBanners())
                }
                StepType.SCROLL_35 -> {
                    evalJsJson(wv, AgentScriptBuilder.buildSmoothScroll(35))
                    val total = scrollsCounter.incrementAndGet()
                    updateTab(tabIndex) { it.copy(scrolls = it.scrolls + 1) }
                    _state.value = _state.value.copy(scrolls = total)
                }
                StepType.SCROLL_65 -> {
                    evalJsJson(wv, AgentScriptBuilder.buildSmoothScroll(65))
                    val total = scrollsCounter.incrementAndGet()
                    updateTab(tabIndex) { it.copy(scrolls = it.scrolls + 1) }
                    _state.value = _state.value.copy(scrolls = total)
                }
                StepType.SMART_CLICK -> {
                    if (config.smartAutoClick) {
                        val res = evalJsJson(wv, AgentScriptBuilder.buildSmartClick(config.ctaBuckets))
                        if (res?.optBoolean("clicked", false) == true) {
                            val lbl = res.optString("label", "")
                            onLog("Agent", "Tab $tabIndex clicked: $lbl")
                            delay(if (config.humanTiming) Random.nextLong(3_000L, 6_000L) else 3_000L)
                        }
                    }
                }
                StepType.SEARCH_FILL -> {
                    evalJsJson(wv, AgentScriptBuilder.buildSafeSearchFill("AutoPilot"))
                }
                StepType.EXTRACT_SUMMARY -> {
                    val sum = evalJsJson(wv, AgentScriptBuilder.buildExtractSummary())
                    if (sum != null) {
                        val title = sum.optString("title", "")
                        val h1 = sum.optString("h1", "")
                        updateTab(tabIndex) {
                            it.copy(lastTitle = title, lastExtracted = h1)
                        }
                    }
                }
                StepType.WAIT_SECONDS -> {
                    val baseMs = step.waitSeconds.coerceIn(1, 120) * 1_000L
                    val actualMs = if (config.humanTiming) {
                        (baseMs + Random.nextLong(-400L, 900L)).coerceAtLeast(800L)
                    } else baseMs
                    delay(actualMs)
                }
            }
        }

        if (config.mode == AutomationMode.CUSTOM_JS && config.customJs.isNotBlank()) {
            withContext(Dispatchers.Main.immediate) {
                runCatching { wv.evaluateJavascript(config.customJs, null) }
            }
        }

        val totalRef = refreshesCounter.incrementAndGet()
        updateTab(tabIndex) {
            it.copy(
                state = TabState.WAITING,
                statusText = "Round complete",
                refreshes = it.refreshes + 1,
                lastActionTime = nowTime()
            )
        }
        _state.value = _state.value.copy(refreshes = totalRef, lastUpdatedText = nowTime())
    }

    private suspend fun loadUrlAndAwait(
        tabIndex: Int,
        webView: WebView,
        url: String,
        timeoutMs: Long
    ): Boolean {
        if (!ZeroLeakGuard.canLoadWebView()) {
            poolManager.applyRuntimeKillSwitchState(webView)
            return false
        }
        val def = poolManager.preparePageLoadAwait(tabIndex)
        withContext(Dispatchers.Main.immediate) {
            poolManager.applyRuntimeKillSwitchState(webView)
            webView.loadUrl(url)
        }
        return withTimeoutOrNull(timeoutMs) { def.await() } ?: false
    }

    /**
     * Bug Fix #5: JSON-safe evaluateJavascript parsing via org.json.JSONTokener
     * so Bengali UTF-8 text and nested quotes are NEVER corrupted by .trim('"')!
     */
    private suspend fun evalJsJson(webView: WebView, script: String): JSONObject? {
        val raw = withContext(Dispatchers.Main.immediate) {
            suspendCancellableCoroutine<String?> { cont ->
                runCatching {
                    webView.evaluateJavascript(script) { value ->
                        if (cont.isActive) cont.resume(value)
                    }
                }.onFailure {
                    if (cont.isActive) cont.resume(null)
                }
            }
        } ?: return null

        return runCatching {
            val tok = JSONTokener(raw).nextValue()
            when (tok) {
                is JSONObject -> tok
                is String -> {
                    val inner = tok.trim()
                    if (inner.startsWith("{")) JSONObject(inner) else null
                }
                else -> null
            }
        }.getOrNull()
    }

    fun togglePause() {
        val s = _state.value
        if (!s.isRunning) return
        val next = !s.isPaused
        val updatedTabs = s.tabs.map { t ->
            if (t.state == TabState.LIVE || t.state == TabState.PAUSED) {
                t.copy(state = if (next) TabState.PAUSED else TabState.LIVE)
            } else t
        }
        _state.value = s.copy(
            isPaused = next,
            statusBadge = if (next) "Paused" else "Running",
            tabs = updatedTabs
        )
        onLog("Info", if (next) "Session paused" else "Session resumed")
    }

    /**
     * Fixes PDF Page 14 v5 Bug: Stop flips session AND EVERY tab (1..100) to Stopped instantly!
     */
    fun stopSession() {
        runnerJob?.cancel()
        clockJob?.cancel()
        runnerJob = null
        clockJob = null
        val s = _state.value
        val stoppedTabs = s.tabs.map { t ->
            t.copy(state = TabState.STOPPED, statusText = "Stopped", lastActionTime = nowTime())
        }
        _state.value = s.copy(
            isRunning = false,
            isPaused = false,
            statusBadge = "Stopped",
            liveTabs = 0,
            lastUpdatedText = nowTime(),
            tabs = stoppedTabs,
            liveBanner = "Stopped — all tabs halted"
        )
        scope.launch {
            poolManager.applyKillSwitchToAll()
        }
        onLog("Info", "Session stopped — all ${stoppedTabs.size} tabs marked Stopped")
    }

    fun addTab() {
        val s = _state.value
        if (s.tabs.size >= 100) return
        val cfg = s.activeConfig ?: return
        val urls = cfg.parsedUrls()
        val nextIdx = (s.tabs.maxOfOrNull { it.tabIndex } ?: 0) + 1
        val prof = UnlimitedDeviceProfileGenerator.generate(cfg.devicePool)
        val newTab = TabSnapshot(
            tabIndex = nextIdx,
            url = urls.firstOrNull() ?: "https://example.com",
            state = if (s.isRunning) TabState.QUEUED else TabState.STOPPED,
            statusText = if (s.isRunning) "Queued…" else "Stopped",
            startedTime = nowTime(),
            lastActionTime = nowTime(),
            deviceProfile = prof,
            isDesktop = prof.isDesktop
        )
        _state.value = s.copy(tabs = s.tabs + newTab, totalTabs = s.tabs.size + 1)
    }

    fun removeTab(tabIndex: Int) {
        val s = _state.value
        val next = s.tabs.filterNot { it.tabIndex == tabIndex }
        _state.value = s.copy(tabs = next, totalTabs = next.size)
        scope.launch { poolManager.destroyTab(tabIndex) }
    }

    fun reloadTab(tabIndex: Int) {
        val wv = poolManager.getExisting(tabIndex) ?: return
        scope.launch(Dispatchers.Main.immediate) {
            if (!ZeroLeakGuard.canLoadWebView()) {
                poolManager.applyRuntimeKillSwitchState(wv)
                onLog("Guard", "Reload blocked by ZeroLeakGuard — connect verified proxy")
                return@launch
            }
            wv.reload()
            val ref = refreshesCounter.incrementAndGet()
            updateTab(tabIndex) { it.copy(refreshes = it.refreshes + 1, statusText = "Reloading…", lastActionTime = nowTime()) }
            _state.value = _state.value.copy(refreshes = ref)
        }
    }

    fun switchTabDevice(tabIndex: Int) {
        val s = _state.value
        val cfg = s.activeConfig
        val pool = cfg?.devicePool ?: com.example.stealth.DevicePoolFilter.MIXED_AUTO
        val newProf = UnlimitedDeviceProfileGenerator.generate(pool)
        updateTab(tabIndex) {
            it.copy(deviceProfile = newProf, isDesktop = newProf.isDesktop, statusText = "Switched: ${newProf.osVersionLabel}")
        }
        scope.launch {
            poolManager.destroyTab(tabIndex)
            onLog("Stealth", LogSanitizer.sanitize("Tab $tabIndex switched to ${newProf.label}"))
        }
    }

    private fun updateTab(tabIndex: Int, transform: (TabSnapshot) -> TabSnapshot) {
        val s = _state.value
        val updated = s.tabs.map { if (it.tabIndex == tabIndex) transform(it) else it }
        val liveCount = updated.count { it.state == TabState.LIVE }
        _state.value = s.copy(tabs = updated, liveTabs = liveCount, lastUpdatedText = nowTime())
    }

    private fun nowTime(): String = SimpleDateFormat("hh:mm:ss a", Locale.US).format(Date())
}
