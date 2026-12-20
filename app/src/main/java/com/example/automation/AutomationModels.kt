package com.example.automation

import com.example.stealth.CtaBuckets
import com.example.stealth.DevicePoolFilter
import com.example.stealth.DeviceProfile

enum class QuickPreset(val label: String, val tabs: Int, val refreshSec: Int, val scrollSec: Int) {
    LIGHT("Light", 2, 45, 12),
    BALANCED("Balanced", 5, 30, 10),
    STEALTH_MAX("Stealth Max", 8, 35, 10)
}

enum class AutomationMode(val label: String, val subtitle: String) {
    SCROLL_REFRESH("Scroll + Refresh", "Scroll & reload"),
    DEEP_READER("Deep Reader", "Slow human reading"),
    TAB_SWITCH("Tab Switch", "Cycle across tabs"),
    SMART_BROWSE("Smart Browse", "Context-aware browsing"),
    WORKFLOW("Workflow", "Click, fill & extract"),
    CUSTOM_JS("Custom JS", "Execute multiline JS")
}

enum class WorkflowPreset(val label: String, val summary: String) {
    FULL_AUTO_AGENT("Full Auto Agent", "Dismiss popups → Scroll & Read → Smart Auto-Click → Extract"),
    AUTO_CLICK_FLOW("Auto-Click Flow", "Dismiss overlays → Read page → Smart Auto-Click → Human dwell"),
    DEEP_READ_FLOW("Deep Read Flow", "Dismiss popups → Walk page → Expand/Next → Dwell"),
    SEARCH_EXPLORE("Search & Explore", "Auto-fill search bar → Submit → Scroll & Auto-Click"),
    MONITOR_EXTRACT("Monitor & Extract", "Extract headings & body summary → Scroll → Wait")
}

enum class StepType(val label: String) {
    DISMISS_BANNERS("Dismiss banners"),
    SCROLL_35("Scroll 35%"),
    SCROLL_65("Scroll 65%"),
    WAIT_SECONDS("Wait"),
    SMART_CLICK("Smart Auto-Click safe CTA/link"),
    SEARCH_FILL("Auto-fill search bar"),
    EXTRACT_SUMMARY("Extract headings & summary")
}

data class WorkflowStep(
    val id: Long,
    val type: StepType,
    val waitSeconds: Int = 4,
    val optional: Boolean = false
)

enum class TabState(val label: String) {
    QUEUED("Queued"),
    LIVE("Live"),
    WAITING("Waiting"),
    CHALLENGE("Challenge"),
    PAUSED("Paused"),
    STOPPED("Stopped")
}

data class TabSnapshot(
    val tabIndex: Int,
    val url: String,
    val state: TabState = TabState.QUEUED,
    val statusText: String = "Queued…",
    val stepProgress: String = "",
    val refreshes: Int = 0,
    val scrolls: Int = 0,
    val lastActionTime: String = "--:--:--",
    val startedTime: String = "--:--:--",
    val deviceProfile: DeviceProfile? = null,
    val isDesktop: Boolean = false,
    val lastTitle: String = "",
    val lastExtracted: String = "",
    val challengeKind: String = ""
)

data class AutomationConfig(
    val urlsRaw: String = "",
    val quickPreset: QuickPreset = QuickPreset.BALANCED,
    val mode: AutomationMode = AutomationMode.WORKFLOW,
    val workflowPreset: WorkflowPreset = WorkflowPreset.AUTO_CLICK_FLOW,
    val steps: List<WorkflowStep> = defaultStepsFor(WorkflowPreset.AUTO_CLICK_FLOW),
    val customJs: String = "",
    val tabCount: Int = 5,
    val concurrentPool: Int = 4,
    val refreshIntervalSec: Int = 30,
    val scrollIntervalSec: Int = 10,
    val devicePool: DevicePoolFilter = DevicePoolFilter.MIXED_AUTO,
    val proxyRequired: Boolean = true,
    val autoRotateEachRound: Boolean = false,
    val smartAutoClick: Boolean = true,
    val humanTiming: Boolean = true,
    val ctaBuckets: CtaBuckets = CtaBuckets(),
    val canvasAudioIsolation: Boolean = true,
    val blockWidevineDrm: Boolean = true,
    val keepPageVisible: Boolean = true,
    val strictBarrierWipe: Boolean = true,
    val roundLimit: Int = 0,
    val sessionTimeLimitMin: Int = 0,
    val lowMemoryPause: Boolean = true,
    val killSwitchStrict: Boolean = true,
    val blockHomeCountryIp: Boolean = true,
    val pauseOnCaptcha: Boolean = true,
    val blockMixedContent: Boolean = true,
    val rootSystemTzSync: Boolean = false,
    val rootFirewallKillSwitch: Boolean = false
) {
    fun parsedUrls(): List<String> = urlsRaw
        .split(',', '\n', ';')
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .map { u ->
            if (u.startsWith("http://", true) || u.startsWith("https://", true)) u else "https://$u"
        }
}

fun defaultStepsFor(preset: WorkflowPreset): List<WorkflowStep> {
    var id = 1L
    fun s(t: StepType, wait: Int = 4, opt: Boolean = false) = WorkflowStep(id++, t, wait, opt)
    return when (preset) {
        WorkflowPreset.FULL_AUTO_AGENT -> listOf(
            s(StepType.DISMISS_BANNERS, 2, true),
            s(StepType.SCROLL_35, 4),
            s(StepType.WAIT_SECONDS, 4),
            s(StepType.SMART_CLICK, 5, true),
            s(StepType.SCROLL_65, 4),
            s(StepType.EXTRACT_SUMMARY, 2),
            s(StepType.WAIT_SECONDS, 5)
        )
        WorkflowPreset.AUTO_CLICK_FLOW -> listOf(
            // Matches PDF Page 8 exact step cadence (4s / 5s waits!)
            s(StepType.DISMISS_BANNERS, 2, true),
            s(StepType.SCROLL_35, 4),
            s(StepType.WAIT_SECONDS, 4),
            s(StepType.SMART_CLICK, 5, true),
            s(StepType.SCROLL_65, 4),
            s(StepType.WAIT_SECONDS, 5)
        )
        WorkflowPreset.DEEP_READ_FLOW -> listOf(
            s(StepType.DISMISS_BANNERS, 2, true),
            s(StepType.SCROLL_35, 5),
            s(StepType.WAIT_SECONDS, 6),
            s(StepType.SCROLL_65, 5),
            s(StepType.WAIT_SECONDS, 6),
            s(StepType.EXTRACT_SUMMARY, 2)
        )
        WorkflowPreset.SEARCH_EXPLORE -> listOf(
            s(StepType.DISMISS_BANNERS, 2, true),
            s(StepType.SEARCH_FILL, 3, true),
            s(StepType.WAIT_SECONDS, 4),
            s(StepType.SCROLL_35, 4),
            s(StepType.SMART_CLICK, 5, true),
            s(StepType.SCROLL_65, 4),
            s(StepType.WAIT_SECONDS, 5)
        )
        WorkflowPreset.MONITOR_EXTRACT -> listOf(
            s(StepType.EXTRACT_SUMMARY, 2),
            s(StepType.SCROLL_35, 4),
            s(StepType.WAIT_SECONDS, 5),
            s(StepType.EXTRACT_SUMMARY, 2)
        )
    }
}
