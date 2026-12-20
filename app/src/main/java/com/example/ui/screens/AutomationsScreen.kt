package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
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
import com.example.automation.AutomationConfig
import com.example.automation.AutomationMode
import com.example.automation.QuickPreset
import com.example.automation.StepType
import com.example.automation.WorkflowPreset
import com.example.stealth.DevicePoolFilter
import com.example.stealth.UnlimitedDeviceProfileGenerator
import com.example.ui.components.GlassCard
import com.example.ui.components.ToggleSettingRow
import com.example.ui.theme.Crimson
import com.example.ui.theme.DeepTeal
import com.example.ui.theme.Emerald
import com.example.ui.theme.SkyBlue
import com.example.ui.theme.SkyBlueSoft
import com.example.ui.theme.TealBright

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AutomationsScreen(
    config: AutomationConfig,
    onUpdateConfig: ((AutomationConfig) -> AutomationConfig) -> Unit,
    onApplyPreset: (QuickPreset) -> Unit,
    onSelectWorkflow: (WorkflowPreset) -> Unit,
    onAddStep: (StepType) -> Unit,
    onMoveStep: (Int, Int) -> Unit,
    onDeleteStep: (Int) -> Unit,
    onStart: () -> Unit
) {
    var stepsExpanded by remember { mutableStateOf(false) }
    var advancedExpanded by remember { mutableStateOf(false) }
    var showAddStepMenu by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Spacer(Modifier.height(8.dp))
            Text("New Automation", style = MaterialTheme.typography.headlineSmall)
        }

        item {
            OutlinedTextField(
                value = config.urlsRaw,
                onValueChange = { txt -> onUpdateConfig { it.copy(urlsRaw = txt) } },
                label = { Text("Target URLs (comma or newline separated)") },
                placeholder = { Text("https://example.com, https://site2.com") },
                minLines = 2,
                maxLines = 5,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("automation_urls_input")
            )
        }

        item {
            Text("Quick Presets", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(6.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                QuickPreset.entries.forEach { p ->
                    FilterChip(
                        selected = config.quickPreset == p,
                        onClick = { onApplyPreset(p) },
                        label = { Text(p.label) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = DeepTeal,
                            selectedLabelColor = Color.White
                        )
                    )
                }
            }
        }

        item {
            Text("Mode", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(6.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                AutomationMode.entries.forEach { m ->
                    FilterChip(
                        selected = config.mode == m,
                        onClick = { onUpdateConfig { it.copy(mode = m) } },
                        label = { Text(m.label) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = DeepTeal,
                            selectedLabelColor = Color.White
                        )
                    )
                }
            }
            Text(config.mode.subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        if (config.mode == AutomationMode.CUSTOM_JS) {
            item {
                OutlinedTextField(
                    value = config.customJs,
                    onValueChange = { js -> onUpdateConfig { it.copy(customJs = js) } },
                    label = { Text("Custom JavaScript (multiline)") },
                    minLines = 4,
                    maxLines = 10,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        if (config.mode == AutomationMode.WORKFLOW) {
            item {
                GlassCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Auto Agent Flow", style = MaterialTheme.typography.titleMedium)
                        OutlinedButton(onClick = { showAddStepMenu = true }) {
                            Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Add Step")
                            DropdownMenu(expanded = showAddStepMenu, onDismissRequest = { showAddStepMenu = false }) {
                                StepType.entries.forEach { st ->
                                    DropdownMenuItem(
                                        text = { Text(st.label) },
                                        onClick = {
                                            onAddStep(st)
                                            showAddStepMenu = false
                                        }
                                    )
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        WorkflowPreset.entries.forEach { wp ->
                            FilterChip(
                                selected = config.workflowPreset == wp,
                                onClick = { onSelectWorkflow(wp) },
                                label = { Text(wp.label) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = DeepTeal,
                                    selectedLabelColor = Color.White
                                )
                            )
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        config.workflowPreset.summary,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    TextButton(onClick = { stepsExpanded = !stepsExpanded }) {
                        Text("Customize Steps (${config.steps.size})", color = SkyBlue)
                        Icon(
                            if (stepsExpanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                            contentDescription = null,
                            tint = SkyBlue
                        )
                    }
                    AnimatedVisibility(visible = stepsExpanded) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            config.steps.forEachIndexed { idx, step ->
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = MaterialTheme.colorScheme.surface
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 10.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text("${idx + 1}.", color = SkyBlue, fontWeight = FontWeight.Bold)
                                        Spacer(Modifier.width(8.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            val title = if (step.type == StepType.WAIT_SECONDS) "Wait ${step.waitSeconds}s" else step.type.label
                                            Text(title, style = MaterialTheme.typography.bodyMedium)
                                            if (step.optional) {
                                                Text("Optional", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            }
                                        }
                                        IconButton(onClick = { onMoveStep(idx, -1) }) {
                                            Icon(Icons.Filled.ArrowUpward, contentDescription = "Move up", modifier = Modifier.size(18.dp))
                                        }
                                        IconButton(onClick = { onMoveStep(idx, 1) }) {
                                            Icon(Icons.Filled.ArrowDownward, contentDescription = "Move down", modifier = Modifier.size(18.dp))
                                        }
                                        IconButton(onClick = { onDeleteStep(idx) }) {
                                            Icon(Icons.Filled.DeleteOutline, contentDescription = "Remove step", tint = Crimson, modifier = Modifier.size(18.dp))
                                        }
                                    }
                                }
                            }
                        }
                    }
                    HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.outline)
                    Text("CTA Buckets (EN + বাংলা)", style = MaterialTheme.typography.labelMedium, color = SkyBlueSoft)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        FilterChip(
                            selected = config.ctaBuckets.download,
                            onClick = { onUpdateConfig { it.copy(ctaBuckets = it.ctaBuckets.copy(download = !it.ctaBuckets.download)) } },
                            label = { Text("Download") }
                        )
                        FilterChip(
                            selected = config.ctaBuckets.getOffer,
                            onClick = { onUpdateConfig { it.copy(ctaBuckets = it.ctaBuckets.copy(getOffer = !it.ctaBuckets.getOffer)) } },
                            label = { Text("Get Offer / সংগ্রহ") }
                        )
                        FilterChip(
                            selected = config.ctaBuckets.getStarted,
                            onClick = { onUpdateConfig { it.copy(ctaBuckets = it.ctaBuckets.copy(getStarted = !it.ctaBuckets.getStarted)) } },
                            label = { Text("Get Started / দেখুন") }
                        )
                        FilterChip(
                            selected = config.ctaBuckets.buyGuarded,
                            onClick = { onUpdateConfig { it.copy(ctaBuckets = it.ctaBuckets.copy(buyGuarded = !it.ctaBuckets.buyGuarded)) } },
                            label = { Text("Buy (Guarded)") }
                        )
                    }
                }
            }
        }

        item {
            GlassCard {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Tabs (1–100)", style = MaterialTheme.typography.titleMedium)
                    Text("${config.tabCount}", color = SkyBlue, fontWeight = FontWeight.Bold)
                }
                Slider(
                    value = config.tabCount.toFloat(),
                    onValueChange = { v -> onUpdateConfig { it.copy(tabCount = v.toInt().coerceIn(1, 100)) } },
                    valueRange = 1f..100f,
                    colors = SliderDefaults.colors(thumbColor = SkyBlueSoft, activeTrackColor = TealBright)
                )
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Concurrent Pool (1–12)", style = MaterialTheme.typography.titleMedium)
                    Text("${config.concurrentPool}", color = SkyBlue, fontWeight = FontWeight.Bold)
                }
                Slider(
                    value = config.concurrentPool.toFloat(),
                    onValueChange = { v -> onUpdateConfig { it.copy(concurrentPool = v.toInt().coerceIn(1, 12)) } },
                    valueRange = 1f..12f,
                    steps = 10,
                    colors = SliderDefaults.colors(thumbColor = SkyBlueSoft, activeTrackColor = TealBright)
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    IntervalDropdownBox(
                        label = "Refresh (s)",
                        current = config.refreshIntervalSec,
                        options = listOf(15, 20, 30, 45, 60, 90, 120),
                        onSelect = { sec -> onUpdateConfig { it.copy(refreshIntervalSec = sec) } },
                        modifier = Modifier.weight(1f)
                    )
                    IntervalDropdownBox(
                        label = "Scroll (s)",
                        current = config.scrollIntervalSec,
                        options = listOf(4, 5, 8, 10, 15, 20, 30),
                        onSelect = { sec -> onUpdateConfig { it.copy(scrollIntervalSec = sec) } },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        item {
            GlassCard {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Unlimited 2026 Device Pool", style = MaterialTheme.typography.titleMedium)
                    Text("${UnlimitedDeviceProfileGenerator.totalGenerated()} gen", style = MaterialTheme.typography.bodySmall, color = SkyBlue)
                }
                Spacer(Modifier.height(6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    DevicePoolFilter.entries.forEach { pool ->
                        FilterChip(
                            selected = config.devicePool == pool,
                            onClick = { onUpdateConfig { it.copy(devicePool = pool) } },
                            label = { Text(pool.label) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = DeepTeal,
                                selectedLabelColor = Color.White
                            )
                        )
                    }
                }
                Text(
                    "Dec 2026 realistic Chrome/Edge 154–159, Firefox 158–162, Win 8.1 cap 109/115, frozen iOS 26/27 Safari 18_7 token, non-consecutive Android.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        item {
            GlassCard {
                ToggleSettingRow("Smart Auto-Click", "EN + বাংলা CTAs with Checkout Safety Guard", config.smartAutoClick, { v -> onUpdateConfig { it.copy(smartAutoClick = v) } })
                ToggleSettingRow("Human Timing", "Eased scroll & dwell jitter", config.humanTiming, { v -> onUpdateConfig { it.copy(humanTiming = v) } })
                ToggleSettingRow("Canvas / Audio Hash Isolation", "Seeded per-round micro-noise (Layer 18)", config.canvasAudioIsolation, { v -> onUpdateConfig { it.copy(canvasAudioIsolation = v) } })
                ToggleSettingRow("Block Widevine DRM Probe", "Prevents L1/L3 Android hardware ID leak", config.blockWidevineDrm, { v -> onUpdateConfig { it.copy(blockWidevineDrm = v) } })
                ToggleSettingRow("Keep Page Visible", "visibilityState=visible & hasFocus=true", config.keepPageVisible, { v -> onUpdateConfig { it.copy(keepPageVisible = v) } })
                ToggleSettingRow("Strict Full-Round Barrier Wipe", "Clear cache/cookies/SW & fresh devices per round", config.strictBarrierWipe, { v -> onUpdateConfig { it.copy(strictBarrierWipe = v) } })
                ToggleSettingRow("Auto-Rotate Proxy Per Round", "Triggers mobile proxy rotation link", config.autoRotateEachRound, { v -> onUpdateConfig { it.copy(autoRotateEachRound = v) } })
            }
        }

        item {
            GlassCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Advanced", style = MaterialTheme.typography.titleMedium)
                    IconButton(onClick = { advancedExpanded = !advancedExpanded }) {
                        Icon(if (advancedExpanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, contentDescription = "Toggle Advanced")
                    }
                }
                AnimatedVisibility(visible = advancedExpanded) {
                    Column {
                        ToggleSettingRow("Strict Kill Switch", "Fail-closed block when proxy unverified", config.killSwitchStrict, { v -> onUpdateConfig { it.copy(killSwitchStrict = v) } })
                        ToggleSettingRow("Block Home Country IP (BD)", "Reject exit IPs matching baseline country", config.blockHomeCountryIp, { v -> onUpdateConfig { it.copy(blockHomeCountryIp = v) } })
                        ToggleSettingRow("Pause on Captcha", "Clean Turnstile/reCAPTCHA/hCaptcha pause", config.pauseOnCaptcha, { v -> onUpdateConfig { it.copy(pauseOnCaptcha = v) } })
                        ToggleSettingRow("Mixed Content Block", "MIXED_CONTENT_NEVER_ALLOW", config.blockMixedContent, { v -> onUpdateConfig { it.copy(blockMixedContent = v) } })
                        ToggleSettingRow("Low-Memory Pause", "Auto-scale pool on RAM pressure", config.lowMemoryPause, { v -> onUpdateConfig { it.copy(lowMemoryPause = v) } })
                        ToggleSettingRow("Root System TZ Sync (UID 0)", "Reversible persist.sys.timezone sync", config.rootSystemTzSync, { v -> onUpdateConfig { it.copy(rootSystemTzSync = v) } })
                        ToggleSettingRow("Root Firewall Kill Switch", "UID-scoped iptables/ip6tables", config.rootFirewallKillSwitch, { v -> onUpdateConfig { it.copy(rootFirewallKillSwitch = v) } })
                        Spacer(Modifier.height(6.dp))
                        Text("Session Time Limit", style = MaterialTheme.typography.labelMedium)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf(0 to "Unlimited", 30 to "30m", 60 to "1h", 120 to "2h", 240 to "4h").forEach { (min, lbl) ->
                                FilterChip(
                                    selected = config.sessionTimeLimitMin == min,
                                    onClick = { onUpdateConfig { it.copy(sessionTimeLimitMin = min) } },
                                    label = { Text(lbl) }
                                )
                            }
                        }
                    }
                }
            }
        }

        item {
            Button(
                onClick = onStart,
                colors = ButtonDefaults.buttonColors(containerColor = Emerald, contentColor = Color(0xFF04261B)),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp)
                    .testTag("automation_start_button")
            ) {
                Icon(Icons.Filled.PlayArrow, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text("Start Automation", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.height(20.dp))
        }
    }
}

@Composable
private fun IntervalDropdownBox(
    label: String,
    current: Int,
    options: List<Int>,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    var open by remember { mutableStateOf(false) }
    Column(modifier = modifier) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(4.dp))
        OutlinedButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth()) {
            Text("${current}s", modifier = Modifier.weight(1f))
            Icon(Icons.Filled.ExpandMore, contentDescription = null, modifier = Modifier.size(18.dp))
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                options.forEach { sec ->
                    DropdownMenuItem(
                        text = { Text("${sec}s") },
                        onClick = {
                            onSelect(sec)
                            open = false
                        }
                    )
                }
            }
        }
    }
}
