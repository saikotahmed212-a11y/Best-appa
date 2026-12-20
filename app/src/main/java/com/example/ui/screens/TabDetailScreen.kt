package com.example.ui.screens

import android.view.ViewGroup
import android.webkit.WebView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.automation.SessionRuntimeState
import com.example.automation.TabState
import com.example.automation.WebViewPoolManager
import com.example.ui.components.GlassCard
import com.example.ui.theme.Amber
import com.example.ui.theme.Crimson
import com.example.ui.theme.Emerald
import com.example.ui.theme.SkyBlue
import com.example.vpn.ZeroLeakGuard
import com.example.vpn.ZeroLeakState

@Composable
fun TabDetailScreen(
    tabIndex: Int,
    runtime: SessionRuntimeState,
    zeroLeak: ZeroLeakState,
    poolManager: WebViewPoolManager,
    onSelectTab: (Int) -> Unit,
    onBack: () -> Unit,
    onReload: (Int) -> Unit,
    onSwitchDevice: (Int) -> Unit,
    onClearCache: () -> Unit
) {
    var fullscreen by remember { mutableStateOf(false) }
    BackHandler {
        if (fullscreen) fullscreen = false else onBack()
    }

    val tab = runtime.tabs.firstOrNull { it.tabIndex == tabIndex } ?: runtime.tabs.firstOrNull()
    val activeIdx = tab?.tabIndex ?: tabIndex
    val webViewRef = remember(activeIdx) { poolManager.getExisting(activeIdx) }

    Column(modifier = Modifier.fillMaxSize()) {
        if (!fullscreen) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back to monitor")
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text("Tab $activeIdx", style = MaterialTheme.typography.titleLarge)
                    Text(
                        tab?.stepProgress?.ifBlank { tab.statusText } ?: "Idle",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                val col = when (tab?.state) {
                    TabState.LIVE -> Emerald
                    TabState.CHALLENGE -> Amber
                    TabState.STOPPED -> Crimson
                    else -> SkyBlue
                }
                Surface(shape = RoundedCornerShape(50), color = col.copy(alpha = 0.2f)) {
                    Text(
                        tab?.state?.label ?: "Idle",
                        color = col,
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
            }

            // Tab Pills (1..100 scrollable)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                runtime.tabs.forEach { t ->
                    FilterChip(
                        selected = t.tabIndex == activeIdx,
                        onClick = { onSelectTab(t.tabIndex) },
                        label = { Text("Tab ${t.tabIndex}") }
                    )
                }
            }
        }

        // URL & Toolbar
        Surface(color = MaterialTheme.colorScheme.surfaceVariant, modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Lock, contentDescription = "TLS", tint = Emerald, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        tab?.url ?: "about:blank",
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                    Row {
                        IconButton(onClick = { if (webViewRef?.canGoBack() == true) webViewRef.goBack() }) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Page back")
                        }
                        IconButton(onClick = { if (webViewRef?.canGoForward() == true) webViewRef.goForward() }) {
                            Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = "Page forward")
                        }
                        IconButton(onClick = { onReload(activeIdx) }, modifier = Modifier.testTag("tab_reload_button")) {
                            Icon(Icons.Filled.Refresh, contentDescription = "Reload page")
                        }
                    }
                    Row {
                        IconButton(onClick = { onSwitchDevice(activeIdx) }) {
                            Icon(Icons.Filled.PhoneAndroid, contentDescription = "Switch spoofed device")
                        }
                        IconButton(onClick = onClearCache) {
                            Icon(Icons.Filled.CleaningServices, contentDescription = "Clear cache")
                        }
                        IconButton(onClick = { fullscreen = !fullscreen }) {
                            Icon(
                                if (fullscreen) Icons.Filled.FullscreenExit else Icons.Filled.Fullscreen,
                                contentDescription = "Toggle fullscreen"
                            )
                        }
                    }
                }
            }
        }

        // WebView area — strictly guarded by ZeroLeakGuard!
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            if (!ZeroLeakGuard.canLoadWebView() || webViewRef == null) {
                Column(
                    modifier = Modifier.align(Alignment.Center).padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Icon(Icons.Filled.Shield, contentDescription = null, tint = Amber, modifier = Modifier.size(48.dp))
                    Spacer(Modifier.height(10.dp))
                    Text(
                        if (!zeroLeak.isVerifiedConnected) "ZeroLeakGuard Hold Active" else "Tab WebView Loading…",
                        style = MaterialTheme.typography.titleMedium
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        if (!zeroLeak.isVerifiedConnected) {
                            "Direct network loads are strictly blocked (HTTP 403) until a Residential/Mobile proxy is verified."
                        } else {
                            "Start or resume this tab from Monitor to attach its live WebView session."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                AndroidView(
                    factory = {
                        (webViewRef.parent as? ViewGroup)?.removeView(webViewRef)
                        webViewRef
                    },
                    modifier = Modifier.fillMaxSize()
                )
            }
        }

        if (!fullscreen && tab != null) {
            GlassCard(modifier = Modifier.padding(12.dp)) {
                Text("Tab Telemetry", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(6.dp))
                TelemetryRow("Device Profile", tab.deviceProfile?.label ?: "Pending")
                TelemetryRow("OS / Browser", "${tab.deviceProfile?.osVersionLabel ?: "-"} / ${tab.deviceProfile?.browserVersion ?: "-"}")
                TelemetryRow("Exit IP / TZ", if (zeroLeak.isVerifiedConnected) "${zeroLeak.verifiedExitIp} (${zeroLeak.verifiedTimezone})" else "Fail-closed")
                TelemetryRow("Refreshes / Scrolls", "${tab.refreshes} / ${tab.scrolls}")
                TelemetryRow("Last Action / Started", "${tab.lastActionTime} / ${tab.startedTime}")
                if (tab.lastTitle.isNotBlank()) TelemetryRow("Page Title", tab.lastTitle)
            }
        }
    }
}

@Composable
private fun TelemetryRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(12.dp))
        Text(value, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
