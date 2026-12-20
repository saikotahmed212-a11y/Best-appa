package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.unit.dp
import com.example.data.UserPrefs
import com.example.security.AuditStatus
import com.example.security.LeakAuditItem
import com.example.security.SecureCredentialVault
import com.example.ui.components.GlassCard
import com.example.ui.components.ToggleSettingRow
import com.example.ui.theme.Amber
import com.example.ui.theme.Crimson
import com.example.ui.theme.DeepTeal
import com.example.ui.theme.Emerald
import com.example.ui.theme.SkyBlue
import com.example.ui.theme.SkyBlueSoft
import com.example.vpn.BulkProxyParser
import com.example.vpn.FailoverStrategy
import com.example.vpn.ProxyNode
import com.example.vpn.ProxyProtocol
import com.example.vpn.TunnelStatus
import com.example.vpn.ZeroLeakState

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun VpnScreen(
    prefs: UserPrefs,
    zeroLeak: ZeroLeakState,
    proxies: List<ProxyNode>,
    auditItems: List<LeakAuditItem>,
    auditRunning: Boolean,
    isTestingNodes: Boolean,
    onConnect: () -> Unit,
    onDisconnect: () -> Unit,
    onSwitch: () -> Unit,
    onRotateNow: () -> Unit,
    onRunAudit: () -> Unit,
    onAddBulkProxies: (String, ProxyProtocol, String, Boolean, String) -> Int,
    onSelectProxy: (ProxyNode) -> Unit,
    onDeleteProxy: (Long) -> Unit,
    onClearAllProxies: () -> Unit,
    onTestAll: () -> Unit,
    onSaveRotation: (String?, String, Int, Int, Boolean, Boolean) -> Unit,
    onSetKillSwitch: (Boolean) -> Unit,
    onSetBlockHome: (Boolean) -> Unit,
    onSetAutoFailover: (Boolean) -> Unit,
    onSetFailoverStrategy: (FailoverStrategy) -> Unit
) {
    var showAddDialog by remember { mutableStateOf(false) }
    var rotUrlInput by remember { mutableStateOf("") }
    var rotMethod by remember(prefs.rotationConfig.method) { mutableStateOf(prefs.rotationConfig.method) }
    var rotInterval by remember(prefs.rotationConfig.minIntervalSec) { mutableStateOf(prefs.rotationConfig.minIntervalSec) }
    var rotWait by remember(prefs.rotationConfig.reconnectWaitSec) { mutableStateOf(prefs.rotationConfig.reconnectWaitSec.toString()) }
    var rotAuto by remember(prefs.rotationConfig.autoRotateEnabled) { mutableStateOf(prefs.rotationConfig.autoRotateEnabled) }

    val statusColor = when (zeroLeak.tunnelStatus) {
        TunnelStatus.CONNECTED_VERIFIED -> Emerald
        TunnelStatus.VERIFYING, TunnelStatus.CONNECTING, TunnelStatus.RECONNECTING_ROTATION -> Amber
        else -> Crimson
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text("VPN Protection", style = MaterialTheme.typography.headlineSmall)
                    Text("Residential / Mobile Proxies ONLY • Zero Free Nodes", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Button(
                    onClick = { showAddDialog = true },
                    colors = ButtonDefaults.buttonColors(containerColor = SkyBlueSoft, contentColor = Color(0xFF0A1929)),
                    modifier = Modifier.testTag("vpn_add_proxy_button")
                ) {
                    Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Add")
                }
            }
        }

        // 3-State Main Tunnel Card
        item {
            GlassCard(borderColor = statusColor.copy(alpha = 0.55f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Shield, contentDescription = null, tint = statusColor, modifier = Modifier.size(34.dp))
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            when (zeroLeak.tunnelStatus) {
                                TunnelStatus.CONNECTED_VERIFIED -> "${zeroLeak.verifiedCountryName.ifBlank { zeroLeak.verifiedCountryCode }} • Verified"
                                TunnelStatus.VERIFYING -> "Verifying Exit IP…"
                                TunnelStatus.CONNECTING -> "Connecting…"
                                TunnelStatus.RECONNECTING_ROTATION -> "Rotating IP (Fail-Closed)"
                                TunnelStatus.ERROR_BLOCKED -> "Connection Blocked"
                                TunnelStatus.DISCONNECTED -> "Disconnected (Fail-Closed)"
                            },
                            style = MaterialTheme.typography.titleLarge,
                            color = statusColor
                        )
                        Text(zeroLeak.statusMessage, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Spacer(Modifier.height(10.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("DNS: DoH", "DoT: Drop", "WebRTC: Off", "IPv6: Guard", "QUIC: Drop", "X-RW: Off", "WebGPU: Guard", "DRM/Cam: Off").forEach { chip ->
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = Emerald.copy(alpha = 0.14f),
                            border = BorderStroke(1.dp, Emerald.copy(alpha = 0.35f))
                        ) {
                            Text(chip, style = MaterialTheme.typography.labelSmall, color = Emerald, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    if (zeroLeak.isVerifiedConnected || zeroLeak.tunnelStatus == TunnelStatus.CONNECTING || zeroLeak.tunnelStatus == TunnelStatus.VERIFYING) {
                        Button(
                            onClick = onDisconnect,
                            colors = ButtonDefaults.buttonColors(containerColor = Crimson, contentColor = Color.White),
                            modifier = Modifier.weight(1f).testTag("vpn_disconnect_button")
                        ) { Text("Disconnect") }
                        OutlinedButton(onClick = onSwitch, modifier = Modifier.weight(1f)) {
                            Icon(Icons.Filled.SwapHoriz, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Switch")
                        }
                    } else {
                        Button(
                            onClick = onConnect,
                            colors = ButtonDefaults.buttonColors(containerColor = SkyBlueSoft, contentColor = Color(0xFF0A1929)),
                            modifier = Modifier.weight(1f).testTag("vpn_connect_button")
                        ) { Text("Connect Proxy", fontWeight = FontWeight.Bold) }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = onRotateNow, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(if (zeroLeak.rotationCountdownSec > 0) "Rotate (${zeroLeak.rotationCountdownSec}s)" else "Rotate Now")
                    }
                    Button(
                        onClick = onRunAudit,
                        colors = ButtonDefaults.buttonColors(containerColor = DeepTeal, contentColor = Color.White),
                        modifier = Modifier.weight(1f).testTag("vpn_run_audit_button")
                    ) {
                        Icon(Icons.Filled.Security, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(if (auditRunning) "Auditing…" else "12-Point Audit")
                    }
                }
            }
        }

        // 12-Point Live Leak Audit Panel
        if (auditItems.isNotEmpty()) {
            item {
                GlassCard {
                    Text("Live 12-Point Leak Audit", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(8.dp))
                    auditItems.forEach { item ->
                        val (icon, tint) = when (item.status) {
                            AuditStatus.PASS -> Icons.Filled.CheckCircle to Emerald
                            AuditStatus.WARN -> Icons.Filled.Warning to Amber
                            AuditStatus.FAIL -> Icons.Filled.ErrorOutline to Crimson
                        }
                        Row(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.Top) {
                            Icon(icon, contentDescription = item.status.name, tint = tint, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Column {
                                Text("${item.number}. ${item.title}", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                                Text(item.detail, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }

        // Mobile Proxy Rotation Link Card (ProxyStream)
        item {
            GlassCard {
                Text("Mobile Proxy IP Rotation Link", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Stored encrypted (AES-256-GCM): ${SecureCredentialVault.maskUrl(prefs.rotationConfig.urlEncrypted)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = SkyBlue
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = rotUrlInput,
                    onValueChange = { rotUrlInput = it },
                    label = { Text("Rotation Link URL (leave blank to keep saved)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (rotUrlInput.lowercase().startsWith("http://") || prefs.rotationConfig.isCleartextHttp()) {
                    Text(
                        "Amber notice: HTTP rotation URL uses cleartext — prefer HTTPS when your provider supports it.",
                        style = MaterialTheme.typography.labelSmall,
                        color = Amber
                    )
                }
                Spacer(Modifier.height(8.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("POST", "GET").forEach { m ->
                        FilterChip(selected = rotMethod == m, onClick = { rotMethod = m }, label = { Text(m) })
                    }
                    FilterChip(selected = rotInterval == 60, onClick = { rotInterval = 60 }, label = { Text("1m (429 note)") })
                    FilterChip(selected = rotInterval == 185, onClick = { rotInterval = 185 }, label = { Text("3m+ Safe (185s)") })
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = rotWait,
                        onValueChange = { rotWait = it.filter(Char::isDigit).take(2) },
                        label = { Text("Wait (s)") },
                        singleLine = true,
                        modifier = Modifier.width(100.dp)
                    )
                    ToggleSettingRow("Auto-Rotate", null, rotAuto, { rotAuto = it })
                }
                Spacer(Modifier.height(6.dp))
                Button(
                    onClick = {
                        onSaveRotation(
                            rotUrlInput.takeIf { it.isNotBlank() },
                            rotMethod,
                            rotInterval,
                            rotWait.toIntOrNull() ?: 10,
                            rotAuto,
                            true
                        )
                        rotUrlInput = ""
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Save Rotation Settings") }
            }
        }

        // Smart Management
        item {
            GlassCard {
                Text("Kill Switch & Failover", style = MaterialTheme.typography.titleMedium)
                ToggleSettingRow("Strict Kill Switch", "Block WebView & SW loads unless Exit IP verified", prefs.killSwitchEnabled, onSetKillSwitch)
                ToggleSettingRow("Block Home Country IP (BD)", "Reject matching baseline country", prefs.blockHomeCountryIp, onSetBlockHome)
                ToggleSettingRow("Auto-Failover", "Rotate to healthy saved node on drop", prefs.autoFailover, onSetAutoFailover)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FailoverStrategy.entries.forEach { st ->
                        FilterChip(selected = prefs.failoverStrategy == st, onClick = { onSetFailoverStrategy(st) }, label = { Text(st.label) })
                    }
                }
            }
        }

        // Saved Nodes Header
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Saved Nodes (${proxies.size})", style = MaterialTheme.typography.titleMedium)
                Row {
                    TextButton(onClick = onTestAll, enabled = !isTestingNodes) {
                        Text(if (isTestingNodes) "Testing…" else "Test All")
                    }
                    TextButton(onClick = onClearAllProxies) {
                        Text("Clear All", color = Crimson)
                    }
                }
            }
        }

        if (proxies.isEmpty()) {
            item {
                GlassCard {
                    Text("Database starts empty (0 proxies).", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Zero hardcoded or free ISP nodes are bundled. Tap + Add to paste your private Residential or Mobile SOCKS5/HTTP/HTTPS proxies.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else {
            items(proxies, key = { "px_${it.id}" }) { node ->
                GlassCard(
                    borderColor = if (node.isSelected) SkyBlue else MaterialTheme.colorScheme.outline
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(node.displayName(), style = MaterialTheme.typography.titleMedium)
                            Text(
                                "${node.protocol.label} • ${node.host}:${node.port}" +
                                    if (node.lastCountryCode.isNotBlank()) " • ${node.lastCountryCode}" else "",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            if (node.lastPingMs > 0) {
                                Text("${node.lastPingMs}ms • Exit ${node.lastExitIp}", style = MaterialTheme.typography.labelSmall, color = Emerald)
                            }
                        }
                        TextButton(onClick = { onSelectProxy(node) }) {
                            Text(if (node.isSelected) "Selected" else "Use", color = if (node.isSelected) Emerald else SkyBlue)
                        }
                        IconButton(onClick = { onDeleteProxy(node.id) }) {
                            Icon(Icons.Filled.DeleteOutline, contentDescription = "Delete proxy", tint = Crimson)
                        }
                    }
                }
            }
        }

        item { Spacer(Modifier.height(16.dp)) }
    }

    if (showAddDialog) {
        AddProxyBulkDialog(
            onDismiss = { showAddDialog = false },
            onAdd = { raw, proto, label, udp, rotUrl ->
                onAddBulkProxies(raw, proto, label, udp, rotUrl)
                showAddDialog = false
            }
        )
    }
}

@Composable
private fun AddProxyBulkDialog(
    onDismiss: () -> Unit,
    onAdd: (String, ProxyProtocol, String, Boolean, String) -> Unit
) {
    var raw by remember { mutableStateOf("") }
    var proto by remember { mutableStateOf(ProxyProtocol.SOCKS5) }
    var label by remember { mutableStateOf("") }
    var udp by remember { mutableStateOf(false) }
    var rotUrl by remember { mutableStateOf("") }
    val detectedCount = remember(raw, proto) { BulkProxyParser.parseLines(raw, proto, label, udp, rotUrl).size }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add Private Residential Proxy") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ProxyProtocol.entries.forEach { p ->
                        FilterChip(selected = proto == p, onClick = { proto = p }, label = { Text(p.label) })
                    }
                }
                Text("Detected: $detectedCount valid proxies", style = MaterialTheme.typography.labelSmall, color = Emerald)
                OutlinedTextField(
                    value = raw,
                    onValueChange = { raw = it },
                    placeholder = { Text("host:port\nhost:port:user:pass\nuser:pass@host:port") },
                    minLines = 4,
                    maxLines = 6,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(value = label, onValueChange = { label = it }, label = { Text("Group Label (Optional)") }, singleLine = true)
                OutlinedTextField(value = rotUrl, onValueChange = { rotUrl = it }, label = { Text("Rotation Link URL (Optional)") }, singleLine = true)
                if (proto == ProxyProtocol.SOCKS5) {
                    ToggleSettingRow("UDP over SOCKS5 flag", null, udp, { udp = it })
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onAdd(raw, proto, label, udp, rotUrl) },
                enabled = detectedCount > 0
            ) { Text("Add All ($detectedCount)") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}
