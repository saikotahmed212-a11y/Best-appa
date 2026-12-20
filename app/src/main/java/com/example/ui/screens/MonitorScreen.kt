package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.automation.SessionRuntimeState
import com.example.automation.TabSnapshot
import com.example.automation.TabState
import com.example.data.ActivityLogEntity
import com.example.privilege.PrivilegeState
import com.example.ui.components.GlassCard
import com.example.ui.theme.ActionBlue
import com.example.ui.theme.Amber
import com.example.ui.theme.Crimson
import com.example.ui.theme.Emerald
import com.example.ui.theme.SkyBlue
import com.example.vpn.ZeroLeakState

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MonitorScreen(
    runtime: SessionRuntimeState,
    zeroLeak: ZeroLeakState,
    privilege: PrivilegeState,
    logs: List<ActivityLogEntity>,
    onBack: () -> Unit,
    onOpenTab: (Int) -> Unit,
    onPauseToggle: () -> Unit,
    onStop: () -> Unit,
    onRestart: () -> Unit,
    onAddTab: () -> Unit,
    onRemoveTab: (Int) -> Unit,
    onRotateNow: () -> Unit,
    onConnectVpn: () -> Unit
) {
    BackHandler { onBack() }
    var filter by remember { mutableStateOf("All") }

    val filteredTabs = remember(runtime.tabs, filter) {
        when (filter) {
            "Live" -> runtime.tabs.filter { it.state == TabState.LIVE }
            "Queued" -> runtime.tabs.filter { it.state == TabState.QUEUED || it.state == TabState.WAITING }
            "Challenge" -> runtime.tabs.filter { it.state == TabState.CHALLENGE }
            "Stopped" -> runtime.tabs.filter { it.state == TabState.STOPPED }
            else -> runtime.tabs
        }
    }
    val tabRows = remember(filteredTabs) { filteredTabs.chunked(2) }

    Column(modifier = Modifier.fillMaxSize()) {
        // Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    runtime.sessionTitle.ifBlank { "Monitor" },
                    style = MaterialTheme.typography.titleLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    runtime.modeLabel.ifBlank { "No active session" },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            val badgeColor = when {
                runtime.isPaused -> Amber
                runtime.isRunning -> Emerald
                else -> Crimson
            }
            Surface(shape = RoundedCornerShape(50), color = badgeColor.copy(alpha = 0.2f)) {
                Text(
                    runtime.statusBadge,
                    color = badgeColor,
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                )
            }
        }

        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                GlassCard {
                    Text(
                        runtime.liveBanner,
                        style = MaterialTheme.typography.bodySmall,
                        color = SkyBlue
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        MetricBox("${runtime.totalTabs}", "Tabs")
                        MetricBox("${runtime.liveTabs}", "Live")
                        MetricBox("${runtime.round}", "Round")
                        MetricBox("${runtime.refreshes}", "Refreshes")
                        MetricBox("${runtime.scrolls}", "Scrolls")
                        MetricBox(formatDuration(runtime.runtimeSec), "Time")
                    }
                }
            }

            item {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("All", "Live", "Queued", "Challenge", "Stopped").forEach { f ->
                        FilterChip(
                            selected = filter == f,
                            onClick = { filter = f },
                            label = { Text(if (f == "All") "All (${runtime.tabs.size})" else f) }
                        )
                    }
                }
            }

            items(tabRows, key = { row -> row.joinToString("_") { "t${it.tabIndex}" } }) { row ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    row.forEach { tab ->
                        TabGridCard(
                            tab = tab,
                            onOpen = { onOpenTab(tab.tabIndex) },
                            onClose = { onRemoveTab(tab.tabIndex) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                    if (row.size == 1) Spacer(Modifier.weight(1f))
                }
            }

            item {
                GlassCard {
                    Text("Environment & Network", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(8.dp))
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Privilege", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("${privilege.mode.badge} (${privilege.mode.uidLabel})", style = MaterialTheme.typography.bodySmall, color = SkyBlue)
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Exit IP", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(
                            if (zeroLeak.isVerifiedConnected) "${zeroLeak.verifiedExitIp} (${zeroLeak.verifiedCountryCode})" else "Blocked (No Verified Proxy)",
                            style = MaterialTheme.typography.bodySmall,
                            color = if (zeroLeak.isVerifiedConnected) Emerald else Crimson
                        )
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Timezone", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(zeroLeak.verifiedTimezone, style = MaterialTheme.typography.bodySmall)
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Kill Switch", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(if (zeroLeak.killSwitchEnabled) "Armed" else "Off", style = MaterialTheme.typography.bodySmall, color = if (zeroLeak.killSwitchEnabled) Emerald else Amber)
                    }
                    if (zeroLeak.rotationCountdownSec > 0) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Rotation Countdown", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("${zeroLeak.rotationCountdownSec}s", style = MaterialTheme.typography.bodySmall, color = Amber)
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = onConnectVpn, modifier = Modifier.weight(1f)) {
                            Text(if (zeroLeak.isVerifiedConnected) "VPN Active" else "Connect VPN")
                        }
                        OutlinedButton(onClick = onRotateNow, modifier = Modifier.weight(1f)) {
                            Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Rotate Now")
                        }
                    }
                }
            }

            item {
                Text("Live Activity (${logs.size})", style = MaterialTheme.typography.titleMedium)
            }

            items(logs.take(15), key = { "log_${it.id}" }) { entry ->
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = when (entry.tag) {
                                "Stealth" -> ActionBlue.copy(alpha = 0.28f)
                                "Challenge" -> Amber.copy(alpha = 0.25f)
                                "Guard", "Error" -> Crimson.copy(alpha = 0.25f)
                                else -> Emerald.copy(alpha = 0.2f)
                            }
                        ) {
                            Text(entry.tag, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
                        }
                        Spacer(Modifier.width(8.dp))
                        Text(entry.message, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            item { Spacer(Modifier.height(16.dp)) }
        }

        // Bottom control bar matching PDF pages 10, 11, 14
        Surface(color = MaterialTheme.colorScheme.surface, tonalElevation = 4.dp) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (runtime.isRunning) {
                    Button(
                        onClick = onPauseToggle,
                        colors = ButtonDefaults.buttonColors(containerColor = Amber, contentColor = Color(0xFF231700)),
                        modifier = Modifier.weight(1f).testTag("monitor_pause_button")
                    ) {
                        Icon(if (runtime.isPaused) Icons.Filled.PlayArrow else Icons.Filled.Pause, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(if (runtime.isPaused) "Resume" else "Pause")
                    }
                    Button(
                        onClick = onStop,
                        colors = ButtonDefaults.buttonColors(containerColor = Crimson, contentColor = Color.White),
                        modifier = Modifier.weight(1f).testTag("monitor_stop_button")
                    ) {
                        Icon(Icons.Filled.Stop, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Stop")
                    }
                } else {
                    Button(
                        onClick = onRestart,
                        colors = ButtonDefaults.buttonColors(containerColor = Emerald, contentColor = Color(0xFF04261B)),
                        modifier = Modifier.weight(1f).testTag("monitor_restart_button")
                    ) {
                        Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Restart")
                    }
                }
                Button(
                    onClick = onAddTab,
                    colors = ButtonDefaults.buttonColors(containerColor = ActionBlue, contentColor = Color.White),
                    modifier = Modifier.weight(1f).testTag("monitor_add_tab_button")
                ) {
                    Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Add Tab")
                }
            }
        }
    }
}

@Composable
private fun MetricBox(value: String, label: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun TabGridCard(
    tab: TabSnapshot,
    onOpen: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    val color = when (tab.state) {
        TabState.LIVE -> Emerald
        TabState.CHALLENGE -> Amber
        TabState.STOPPED -> Crimson
        TabState.PAUSED -> Amber
        else -> SkyBlue
    }
    Surface(
        modifier = modifier.clickable(onClick = onOpen),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        border = BorderStroke(1.dp, color.copy(alpha = 0.4f))
    ) {
        Column(modifier = Modifier.padding(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Tab ${tab.tabIndex}", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                Surface(shape = RoundedCornerShape(50), color = color.copy(alpha = 0.18f)) {
                    Text(
                        tab.state.label,
                        color = color,
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                    )
                }
                IconButton(onClick = onClose, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.Filled.Close, contentDescription = "Close tab", modifier = Modifier.size(15.dp))
                }
            }
            Text(
                tab.url.removePrefix("https://").removePrefix("http://"),
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(4.dp))
            Text(
                tab.statusText,
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = color
            )
        }
    }
}
