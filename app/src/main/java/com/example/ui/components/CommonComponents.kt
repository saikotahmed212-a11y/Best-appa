package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.ui.theme.ActionBlue
import com.example.ui.theme.Amber
import com.example.ui.theme.AmberDim
import com.example.ui.theme.Crimson
import com.example.ui.theme.Emerald
import com.example.ui.theme.MagentaAvatar
import com.example.ui.theme.SkyBlue
import com.example.ui.theme.SkyBlueSoft
import com.example.vpn.TunnelStatus

@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    borderColor: Color = MaterialTheme.colorScheme.outline,
    backgroundColor: Color = MaterialTheme.colorScheme.surfaceVariant,
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = backgroundColor,
        border = BorderStroke(1.dp, borderColor)
    ) {
        Column(modifier = Modifier.padding(16.dp), content = content)
    }
}

@Composable
fun AvatarBadge(
    initial: String,
    size: Dp = 40.dp,
    onClick: (() -> Unit)? = null
) {
    val mod = Modifier
        .size(size)
        .clip(CircleShape)
        .background(MagentaAvatar)
        .let { if (onClick != null) it.clickable(onClick = onClick) else it }
    Box(contentAlignment = Alignment.Center, modifier = mod) {
        Text(
            text = initial.take(1).uppercase().ifBlank { "R" },
            color = Color.White,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold
        )
    }
}

@Composable
fun VpnStatusPill(
    status: TunnelStatus,
    onClick: () -> Unit
) {
    val (dotColor, label) = when (status) {
        TunnelStatus.CONNECTED_VERIFIED -> Emerald to "Verified"
        TunnelStatus.VERIFYING, TunnelStatus.CONNECTING -> Amber to "Verifying"
        TunnelStatus.RECONNECTING_ROTATION -> Amber to "Rotating"
        TunnelStatus.ERROR_BLOCKED -> Crimson to "Blocked"
        TunnelStatus.DISCONNECTED -> Crimson to "VPN Off"
    }
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(50),
        color = MaterialTheme.colorScheme.surfaceVariant,
        border = BorderStroke(1.dp, dotColor.copy(alpha = 0.45f)),
        modifier = Modifier.testTag("top_vpn_pill")
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(dotColor)
            )
            Icon(
                imageVector = Icons.Filled.Shield,
                contentDescription = "VPN status",
                tint = SkyBlueSoft,
                modifier = Modifier.size(14.dp)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

@Composable
fun TelegramBanner(
    onJoinClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = Color.Transparent,
        border = BorderStroke(1.dp, SkyBlue.copy(alpha = 0.35f))
    ) {
        Row(
            modifier = Modifier
                .background(
                    Brush.horizontalGradient(
                        listOf(Color(0xFF10243E), Color(0xFF112F47))
                    )
                )
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(CircleShape)
                    .background(ActionBlue),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Filled.Send,
                    contentDescription = "Telegram channel",
                    tint = Color.White,
                    modifier = Modifier.size(20.dp)
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Autopilot App",
                    style = MaterialTheme.typography.titleMedium,
                    color = Color.White
                )
                Text(
                    text = "Official Telegram Community • Updates",
                    style = MaterialTheme.typography.bodySmall,
                    color = SkyBlueSoft.copy(alpha = 0.8f)
                )
            }
            Button(
                onClick = onJoinClick,
                colors = ButtonDefaults.buttonColors(containerColor = SkyBlue, contentColor = Color(0xFF062033)),
                shape = RoundedCornerShape(50),
                modifier = Modifier.testTag("telegram_join_button")
            ) {
                Text("Join", fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
fun ToggleSettingRow(
    title: String,
    subtitle: String? = null,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String = ""
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color(0xFF072136),
                checkedTrackColor = SkyBlueSoft
            ),
            modifier = if (testTag.isNotEmpty()) Modifier.testTag(testTag) else Modifier
        )
    }
}

@Composable
fun WebViewOutdatedBanner(onUpdateClick: () -> Unit) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 12.dp),
        shape = RoundedCornerShape(14.dp),
        color = AmberDim,
        border = BorderStroke(1.dp, Amber)
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Icons.Filled.Warning, contentDescription = "Warning", tint = Amber, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(10.dp))
            Text(
                text = "System WebView outdated — update for full proxy & script isolation.",
                style = MaterialTheme.typography.bodySmall,
                color = Color(0xFFFEF3C7),
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = onUpdateClick) {
                Text("Update", color = Amber, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
fun AddScheduleDialog(
    onDismiss: () -> Unit,
    onSave: (label: String, urls: String, mode: String, tabs: Int, hour: Int, minute: Int, repeat: Boolean) -> Unit
) {
    var label by remember { mutableStateOf("Daily Run") }
    var urls by remember { mutableStateOf("") }
    var tabs by remember { mutableStateOf("5") }
    var hour by remember { mutableStateOf("09") }
    var minute by remember { mutableStateOf("00") }
    var repeat by remember { mutableStateOf(true) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add Schedule") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(value = label, onValueChange = { label = it }, label = { Text("Label") }, singleLine = true)
                OutlinedTextField(value = urls, onValueChange = { urls = it }, label = { Text("Target URLs (comma/newline)") }, maxLines = 3)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = tabs, onValueChange = { tabs = it.filter(Char::isDigit) }, label = { Text("Tabs") }, modifier = Modifier.weight(1f), singleLine = true)
                    OutlinedTextField(value = hour, onValueChange = { hour = it.filter(Char::isDigit).take(2) }, label = { Text("Hr") }, modifier = Modifier.weight(1f), singleLine = true)
                    OutlinedTextField(value = minute, onValueChange = { minute = it.filter(Char::isDigit).take(2) }, label = { Text("Min") }, modifier = Modifier.weight(1f), singleLine = true)
                }
                ToggleSettingRow("Repeat Daily", null, repeat, { repeat = it })
            }
        },
        confirmButton = {
            Button(onClick = {
                onSave(
                    label,
                    urls,
                    "Workflow",
                    tabs.toIntOrNull() ?: 5,
                    hour.toIntOrNull() ?: 9,
                    minute.toIntOrNull() ?: 0,
                    repeat
                )
                onDismiss()
            }) { Text("Save") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
fun PermissionGateDialog(
    notificationsGranted: Boolean,
    vpnAuthorized: Boolean,
    batteryIgnored: Boolean,
    onGrantAll: () -> Unit,
    onRecheck: () -> Unit,
    onContinue: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onContinue,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Filled.Shield, contentDescription = null, tint = SkyBlue)
                Text("Zero-Leak Permissions")
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                PermRow("Notifications", notificationsGranted)
                PermRow("Scoped VPN Permission", vpnAuthorized)
                PermRow("Battery Unrestricted", batteryIgnored)
                Spacer(Modifier.height(4.dp))
                Text(
                    "AutoPilot scopes VPN strictly to itself — WhatsApp, Chrome, and YouTube are never trapped.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            Button(onClick = onGrantAll) { Text("Grant Missing") }
        },
        dismissButton = {
            Row {
                OutlinedButton(onClick = onRecheck) { Text("Recheck") }
                Spacer(Modifier.width(6.dp))
                TextButton(onClick = onContinue) { Text("Continue") }
            }
        }
    )
}

@Composable
private fun PermRow(name: String, granted: Boolean) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(name, style = MaterialTheme.typography.bodyMedium)
        Surface(
            shape = RoundedCornerShape(50),
            color = if (granted) Emerald.copy(alpha = 0.2f) else Amber.copy(alpha = 0.2f)
        ) {
            Text(
                text = if (granted) "Allowed" else "Needed",
                color = if (granted) Emerald else Amber,
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
            )
        }
    }
}
