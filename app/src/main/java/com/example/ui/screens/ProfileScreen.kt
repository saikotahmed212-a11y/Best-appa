package com.example.ui.screens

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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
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
import com.example.data.ThemeMode
import com.example.data.UserPrefs
import com.example.privilege.PrivilegeState
import com.example.privilege.RootCommandExecutor
import com.example.ui.components.AvatarBadge
import com.example.ui.components.GlassCard
import com.example.ui.components.TelegramBanner
import com.example.ui.components.ToggleSettingRow
import com.example.ui.theme.ActionBlue
import com.example.ui.theme.Amber
import com.example.ui.theme.Crimson
import com.example.ui.theme.Emerald
import com.example.ui.theme.SkyBlue

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ProfileScreen(
    prefs: UserPrefs,
    privilege: PrivilegeState,
    dbSizeKb: String,
    cacheSizeMb: String,
    rootConsoleOutput: String,
    onUpdateProfile: (String, String, String) -> Unit,
    onSetTheme: (ThemeMode) -> Unit,
    onSetFlagSecure: (Boolean) -> Unit,
    onUpdateDefaults: (Int, Int, Int, Int) -> Unit,
    onSetKeepAlive: (Boolean) -> Unit,
    onSetAutoResume: (Boolean) -> Unit,
    onVerifyRoot: () -> Unit,
    onVerifyShizuku: () -> Unit,
    onRequestShizukuPerm: () -> Unit,
    onRestoreSystem: () -> Unit,
    onRunDiagnostic: (String) -> Unit,
    onClearCache: () -> Unit,
    onExportJson: (Boolean) -> Unit,
    onImportJson: () -> Unit,
    onViewCrashLog: () -> String,
    onResetVault: () -> Unit,
    onJoinTelegram: () -> Unit,
    onOpenPermissions: () -> Unit
) {
    var showEditProfile by remember { mutableStateOf(false) }
    var showCrashDialog by remember { mutableStateOf(false) }
    var showResetConfirm by remember { mutableStateOf(false) }
    var diagCmd by remember { mutableStateOf("id") }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Spacer(Modifier.height(8.dp))
            Text("Profile & Security Center", style = MaterialTheme.typography.headlineSmall)
        }

        // Identity Card (Rajuyan Ahmed Saikot — Local Vault)
        item {
            GlassCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AvatarBadge(initial = prefs.ownerName.firstOrNull()?.toString() ?: "R", size = 54.dp)
                    Spacer(Modifier.width(14.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(prefs.ownerName, style = MaterialTheme.typography.titleLarge)
                        Text(prefs.ownerEmail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.height(4.dp))
                        Surface(shape = RoundedCornerShape(6.dp), color = ActionBlue.copy(alpha = 0.25f)) {
                            Text("Local Vault", style = MaterialTheme.typography.labelSmall, color = SkyBlue, modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp))
                        }
                    }
                    TextButton(onClick = { showEditProfile = true }) { Text("Edit") }
                }
            }
        }

        item { TelegramBanner(onJoinClick = onJoinTelegram) }

        // Preferences
        item {
            GlassCard {
                Text("Preferences", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ThemeMode.entries.forEach { m ->
                        FilterChip(selected = prefs.themeMode == m, onClick = { onSetTheme(m) }, label = { Text(m.label) })
                    }
                }
                ToggleSettingRow("FLAG_SECURE Privacy Mode", "Hide app content from Recents & screenshots", prefs.flagSecureEnabled, onSetFlagSecure)
                Spacer(Modifier.height(6.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Default Tabs", style = MaterialTheme.typography.bodyMedium)
                    Text("${prefs.defaultTabs}", color = SkyBlue, fontWeight = FontWeight.Bold)
                }
                Slider(
                    value = prefs.defaultTabs.toFloat(),
                    onValueChange = { onUpdateDefaults(it.toInt().coerceIn(1, 100), prefs.defaultConcurrent, prefs.defaultRefreshSec, prefs.defaultScrollSec) },
                    valueRange = 1f..100f
                )
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Refresh / Scroll Interval", style = MaterialTheme.typography.bodyMedium)
                    Text("${prefs.defaultRefreshSec}s / ${prefs.defaultScrollSec}s", color = SkyBlue)
                }
                HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.outline)
                ToggleSettingRow("Keep Alive", "WakeLock & persistent foreground service", prefs.keepAlive, onSetKeepAlive)
                ToggleSettingRow("Auto-Resume", "Restore active tasks after restart", prefs.autoResume, onSetAutoResume)
            }
        }

        // Dual Privilege Engine Card
        item {
            GlassCard {
                Text("Dual Privilege Engine", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Active: ${privilege.mode.badge} (${privilege.mode.uidLabel})",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (privilege.rootVerified || privilege.shizukuVerified) Emerald else SkyBlue
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = onVerifyRoot, modifier = Modifier.weight(1f)) {
                        Text(if (privilege.rootVerified) "Root OK" else "Verify Root")
                    }
                    OutlinedButton(onClick = onVerifyShizuku, modifier = Modifier.weight(1f)) {
                        Text(if (privilege.shizukuVerified) "Shizuku OK" else "Verify Shizuku")
                    }
                }
                if (!privilege.shizukuPermissionGranted && privilege.shizukuAvailable) {
                    TextButton(onClick = onRequestShizukuPerm) { Text("Grant Shizuku Permission") }
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    RootCommandExecutor.getShizukuStarterGuide(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (privilege.rootProof.isNotBlank()) {
                    Text("Root Proof:\n${privilege.rootProof}", style = MaterialTheme.typography.labelSmall, color = Emerald)
                }
                if (privilege.shizukuProof.isNotBlank()) {
                    Text("Shizuku Proof:\n${privilege.shizukuProof}", style = MaterialTheme.typography.labelSmall, color = SkyBlue)
                }
                if (privilege.shizukuError.isNotBlank()) {
                    Text(privilege.shizukuError, style = MaterialTheme.typography.labelSmall, color = Amber)
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = diagCmd,
                        onValueChange = { diagCmd = it },
                        label = { Text("Diagnostic cmd") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedButton(onClick = { onRunDiagnostic(diagCmd) }) { Text("Run") }
                }
                if (rootConsoleOutput.isNotBlank()) {
                    Text(rootConsoleOutput, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                TextButton(onClick = onRestoreSystem) {
                    Text("Restore Original System Settings", color = Amber)
                }
            }
        }

        // Mandatory 2026 Honesty & Limits Card
        item {
            GlassCard(borderColor = Amber.copy(alpha = 0.5f)) {
                Text("2026 Honesty & Platform Limits", style = MaterialTheme.typography.titleMedium, color = Amber)
                Spacer(Modifier.height(6.dp))
                Text(
                    "• Phone Data Leak Isolation (Achievable): Real IP, DNS, DoT/DoQ 853, IPv6, WebRTC, QUIC, X-Requested-With, Safe Browsing, DownloadManager, external intents, file://, Cam/Mic/GPS/DRM/Clipboard/Sensors/Battery/Storage/TTS voices, backups & logs are locked or isolated.\n" +
                        "• Enterprise WAF Undetectability (Not Guaranteed): Standard Android WebView cannot guarantee 100% undetectability against Cloudflare Enterprise, Akamai, DataDome, or Arkose (TLS JA4/HTTP2 frames, ARM rasterizer math, OS font glyphs & IP reputation). Chromium BoringSSL runs end-to-end inside raw tunnels.\n" +
                        "• System-wide VPN for OTHER apps: Pure Kotlin VpnService scopes strictly via .addAllowedApplication(packageName) so WhatsApp/Chrome/YouTube are never trapped.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        // Storage, Backup & Diagnostics
        item {
            GlassCard {
                Text("Storage & Diagnostics", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(8.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Database: $dbSizeKb", style = MaterialTheme.typography.bodyMedium)
                    Text("Web Cache: $cacheSizeMb", style = MaterialTheme.typography.bodyMedium)
                }
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(onClick = { onExportJson(true) }, modifier = Modifier.weight(1f)) { Text("Export") }
                    OutlinedButton(onClick = onImportJson, modifier = Modifier.weight(1f)) { Text("Import") }
                    OutlinedButton(onClick = onClearCache, modifier = Modifier.weight(1f)) { Text("Clear") }
                }
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    TextButton(onClick = onOpenPermissions, modifier = Modifier.weight(1f)) { Text("Permissions") }
                    TextButton(onClick = { showCrashDialog = true }, modifier = Modifier.weight(1f)) { Text("Crash Logs") }
                }
            }
        }

        item {
            Button(
                onClick = { showResetConfirm = true },
                colors = ButtonDefaults.buttonColors(containerColor = Crimson, contentColor = Color.White),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .testTag("profile_reset_vault_button")
            ) { Text("Reset Local Vault", fontWeight = FontWeight.Bold) }
            Spacer(Modifier.height(20.dp))
        }
    }

    if (showEditProfile) {
        var name by remember { mutableStateOf(prefs.ownerName) }
        var email by remember { mutableStateOf(prefs.ownerEmail) }
        var tg by remember { mutableStateOf(prefs.telegramUrl) }
        AlertDialog(
            onDismissRequest = { showEditProfile = false },
            title = { Text("Edit Local Profile") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Name") }, singleLine = true)
                    OutlinedTextField(value = email, onValueChange = { email = it }, label = { Text("Local Email") }, singleLine = true)
                    OutlinedTextField(value = tg, onValueChange = { tg = it }, label = { Text("Telegram URL") }, singleLine = true)
                }
            },
            confirmButton = {
                Button(onClick = {
                    onUpdateProfile(name, email, tg)
                    showEditProfile = false
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { showEditProfile = false }) { Text("Cancel") } }
        )
    }

    if (showCrashDialog) {
        AlertDialog(
            onDismissRequest = { showCrashDialog = false },
            title = { Text("Sanitized Crash Log") },
            text = { Text(onViewCrashLog(), style = MaterialTheme.typography.bodySmall) },
            confirmButton = { TextButton(onClick = { showCrashDialog = false }) { Text("Close") } }
        )
    }

    if (showResetConfirm) {
        AlertDialog(
            onDismissRequest = { showResetConfirm = false },
            title = { Text("Reset Local Vault?") },
            text = { Text("This permanently deletes all saved proxies, rotation tokens, schedules, history, and WebView cache.") },
            confirmButton = {
                Button(
                    colors = ButtonDefaults.buttonColors(containerColor = Crimson),
                    onClick = {
                        onResetVault()
                        showResetConfirm = false
                    }
                ) { Text("Wipe All") }
            },
            dismissButton = { TextButton(onClick = { showResetConfirm = false }) { Text("Cancel") } }
        )
    }
}
