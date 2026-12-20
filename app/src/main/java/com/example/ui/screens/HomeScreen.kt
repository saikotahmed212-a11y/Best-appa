package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import com.example.automation.SessionRuntimeState
import com.example.data.ScheduleEntity
import com.example.data.SessionEntity
import com.example.data.UserPrefs
import com.example.privilege.PrivilegeMode
import com.example.privilege.PrivilegeState
import com.example.ui.components.AddScheduleDialog
import com.example.ui.components.AvatarBadge
import com.example.ui.components.GlassCard
import com.example.ui.components.TelegramBanner
import com.example.ui.components.VpnStatusPill
import com.example.ui.components.WebViewOutdatedBanner
import com.example.ui.theme.ActionBlue
import com.example.ui.theme.Crimson
import com.example.ui.theme.Emerald
import com.example.ui.theme.SkyBlue
import com.example.ui.theme.SkyBlueSoft
import com.example.vpn.ZeroLeakState
import java.util.Locale

@Composable
fun HomeScreen(
    prefs: UserPrefs,
    runtime: SessionRuntimeState,
    zeroLeak: ZeroLeakState,
    privilege: PrivilegeState,
    schedules: List<ScheduleEntity>,
    sessions: List<SessionEntity>,
    webViewOutdated: Boolean,
    onUpdateWebView: () -> Unit,
    onOpenNewAutomation: () -> Unit,
    onOpenMonitor: () -> Unit,
    onOpenVpn: () -> Unit,
    onOpenProfile: () -> Unit,
    onOpenHistory: () -> Unit,
    onJoinTelegram: () -> Unit,
    onAddSchedule: (String, String, String, Int, Int, Int, Boolean) -> Unit,
    onToggleSchedule: (ScheduleEntity) -> Unit,
    onDeleteSchedule: (Long) -> Unit,
    onDeleteSession: (Long) -> Unit
) {
    var showAddSchedule by remember { mutableStateOf(false) }

    val totalRefreshes = sessions.sumOf { it.refreshes } + runtime.refreshes
    val totalScrolls = sessions.sumOf { it.scrolls } + runtime.scrolls

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Filled.SmartToy,
                    contentDescription = "AutoPilot",
                    tint = SkyBlue,
                    modifier = Modifier.size(28.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "AutoPilot",
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier.weight(1f)
                )
                VpnStatusPill(status = zeroLeak.tunnelStatus, onClick = onOpenVpn)
                Spacer(Modifier.width(8.dp))
                AvatarBadge(initial = prefs.ownerName.firstOrNull()?.toString() ?: "R", onClick = onOpenProfile)
            }
        }

        if (webViewOutdated) {
            item { WebViewOutdatedBanner(onUpdateClick = onUpdateWebView) }
        }

        item {
            GlassCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Hi, ${prefs.ownerName}",
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = if (runtime.isRunning) runtime.liveBanner else "Ready • Zero-Leak Vault v7.0.0",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = if (runtime.isRunning) Emerald.copy(alpha = 0.18f) else MaterialTheme.colorScheme.surface
                    ) {
                        Text(
                            text = runtime.statusBadge,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (runtime.isRunning) Emerald else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                        )
                    }
                }
                Spacer(Modifier.height(14.dp))
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surface
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 12.dp),
                        horizontalArrangement = Arrangement.SpaceEvenly
                    ) {
                        StatCell(if (runtime.isRunning) "1" else "0", "Active", MaterialTheme.colorScheme.onSurface)
                        StatCell("${schedules.count { it.enabled }}", "Schedules", MaterialTheme.colorScheme.onSurface)
                        val privColor = when (privilege.mode) {
                            PrivilegeMode.ROOT -> Emerald
                            PrivilegeMode.SHIZUKU -> SkyBlue
                            PrivilegeMode.STANDARD -> MaterialTheme.colorScheme.onSurfaceVariant
                        }
                        StatCell(privilege.mode.badge, privilege.mode.uidLabel, privColor)
                    }
                }
                Spacer(Modifier.height(14.dp))
                Button(
                    onClick = onOpenNewAutomation,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = SkyBlueSoft,
                        contentColor = Color(0xFF0A1929)
                    ),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp)
                        .testTag("home_new_automation_button")
                ) {
                    Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("New Automation", fontWeight = FontWeight.Bold)
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "All-time: ${sessions.size} sessions • $totalRefreshes refreshes • $totalScrolls scrolls",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        item { TelegramBanner(onJoinClick = onJoinTelegram) }

        item {
            Text("Active", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onBackground)
            Spacer(Modifier.height(6.dp))
            GlassCard(
                modifier = if (runtime.isRunning) Modifier.clickable { onOpenMonitor() } else Modifier
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Filled.PlayArrow,
                        contentDescription = null,
                        tint = if (runtime.isRunning) Emerald else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(22.dp)
                    )
                    Spacer(Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (runtime.isRunning) runtime.sessionTitle else "No active tasks",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        if (runtime.isRunning) {
                            Text(
                                text = "Round ${runtime.round} • ${runtime.liveTabs}/${runtime.totalTabs} live • Tap to Monitor",
                                style = MaterialTheme.typography.bodySmall,
                                color = Emerald
                            )
                        }
                    }
                }
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Schedules", style = MaterialTheme.typography.titleMedium)
                TextButton(
                    onClick = { showAddSchedule = true },
                    modifier = Modifier.testTag("home_add_schedule_button")
                ) {
                    Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Add")
                }
            }
        }

        if (schedules.isEmpty()) {
            item {
                GlassCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Schedule, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.width(10.dp))
                        Text("No schedules", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        } else {
            items(schedules, key = { "sch_${it.id}" }) { sch ->
                GlassCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(sch.label, style = MaterialTheme.typography.titleMedium)
                            Text(
                                text = String.format(Locale.US, "%02d:%02d • %d tabs • %s", sch.timeHour, sch.timeMinute, sch.tabCount, if (sch.repeatDaily) "Daily" else "Once"),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(checked = sch.enabled, onCheckedChange = { onToggleSchedule(sch) })
                        IconButton(onClick = { onDeleteSchedule(sch.id) }) {
                            Icon(Icons.Filled.DeleteOutline, contentDescription = "Delete schedule", tint = Crimson)
                        }
                    }
                }
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Recent", style = MaterialTheme.typography.titleMedium)
                TextButton(onClick = onOpenHistory) { Text("All") }
            }
        }

        if (sessions.isEmpty()) {
            item {
                GlassCard {
                    Text(
                        "No recent automation runs yet.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else {
            items(sessions.take(5), key = { "sess_${it.id}" }) { sess ->
                SessionHistoryCard(sess, onDelete = { onDeleteSession(sess.id) })
            }
        }

        item { Spacer(Modifier.height(16.dp)) }
    }

    if (showAddSchedule) {
        AddScheduleDialog(
            onDismiss = { showAddSchedule = false },
            onSave = onAddSchedule
        )
    }
}

@Composable
private fun StatCell(value: String, label: String, color: Color) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = color)
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun SessionHistoryCard(session: SessionEntity, onDelete: () -> Unit) {
    GlassCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(session.title, style = MaterialTheme.typography.titleMedium, maxLines = 1)
                Spacer(Modifier.height(4.dp))
                Surface(shape = RoundedCornerShape(6.dp), color = ActionBlue.copy(alpha = 0.25f)) {
                    Text(
                        session.mode,
                        style = MaterialTheme.typography.labelSmall,
                        color = SkyBlue,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                    )
                }
            }
            Surface(
                shape = RoundedCornerShape(50),
                color = if (session.status == "Running") Emerald.copy(alpha = 0.18f) else Crimson.copy(alpha = 0.15f)
            ) {
                Text(
                    session.status,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (session.status == "Running") Emerald else Crimson,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                )
            }
            IconButton(onClick = onDelete) {
                Icon(Icons.Filled.DeleteOutline, contentDescription = "Delete session", tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Spacer(Modifier.height(8.dp))
        HorizontalDivider(color = MaterialTheme.colorScheme.outline)
        Spacer(Modifier.height(8.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("${session.tabCount} Tabs", style = MaterialTheme.typography.bodySmall)
            Text("${session.refreshes} Refresh", style = MaterialTheme.typography.bodySmall)
            Text("${session.scrolls} Scrolls", style = MaterialTheme.typography.bodySmall)
            Text(formatDuration(session.runtimeSec), style = MaterialTheme.typography.bodySmall, color = SkyBlueSoft)
        }
    }
}

fun formatDuration(sec: Long): String {
    val h = sec / 3600
    val m = (sec % 3600) / 60
    val s = sec % 60
    return String.format(Locale.US, "%02d:%02d:%02d", h, m, s)
}
