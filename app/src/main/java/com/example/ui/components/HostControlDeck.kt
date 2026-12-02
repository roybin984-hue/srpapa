package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.model.HostConfig
import com.example.ui.theme.AmberContainer
import com.example.ui.theme.AmberMaint
import com.example.ui.theme.AmberOnContainer
import com.example.ui.theme.CrimsonContainer
import com.example.ui.theme.CrimsonLock
import com.example.ui.theme.CrimsonOnContainer
import com.example.ui.theme.CyanSecondary
import com.example.ui.theme.EmeraldContainer
import com.example.ui.theme.EmeraldOnContainer
import com.example.ui.theme.EmeraldPrimary
import com.example.ui.theme.SlateBorder
import com.example.ui.theme.SlateSurface
import com.example.ui.theme.TerminalBg

import android.content.Intent
import android.net.Uri
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material.icons.automirrored.filled.OpenInNew

@Composable
fun MaintenanceBanner(
    visible: Boolean,
    message: String,
    telegramChannelUrl: String = "",
    telegramPromptEnabled: Boolean = false,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val normalizedTg = normalizeTelegramUrl(telegramChannelUrl)
    AnimatedVisibility(visible = visible, modifier = modifier) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.medium,
            color = AmberContainer,
            border = BorderStroke(1.dp, AmberMaint.copy(alpha = 0.7f))
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.Warning,
                    contentDescription = "Maintenance Active",
                    tint = AmberMaint,
                    modifier = Modifier.size(20.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "MAINTENANCE MODE ACTIVE (HTTP 503)",
                        style = MaterialTheme.typography.labelMedium,
                        color = AmberOnContainer
                    )
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodyMedium,
                        color = AmberOnContainer.copy(alpha = 0.85f),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (telegramPromptEnabled && normalizedTg.isNotBlank()) {
                    FilledTonalButton(
                        onClick = {
                            runCatching {
                                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(normalizedTg)).apply {
                                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                }
                                context.startActivity(intent)
                            }
                        },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("banner_join_telegram_button"),
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = CyanSecondary,
                            contentColor = TerminalBg
                        )
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                            contentDescription = "Join Telegram",
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Telegram", style = MaterialTheme.typography.labelSmall, maxLines = 1)
                    }
                }
            }
        }
    }
}

@Composable
fun HostControlDeck(
    config: HostConfig,
    serverActive: Boolean,
    boundPort: Int,
    onConnectOnline: () -> Unit,
    onDisconnectOnline: () -> Unit,
    onStartHost: () -> Unit,
    onStopHost: () -> Unit,
    onRestartHost: () -> Unit,
    onLockVault: () -> Unit,
    onToggleMaintenance: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = SlateSurface),
        border = BorderStroke(1.dp, SlateBorder)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Online Control Plane",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = if (serverActive && boundPort > 0) {
                            "Serving sole payload on 127.0.0.1:$boundPort"
                        } else {
                            "Daemon stopped • Lock & Restart ready"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = if (serverActive) EmeraldPrimary else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                StatusPill(
                    label = when {
                        config.vaultLocked -> "LOCKED"
                        config.maintenanceMode -> "MAINT"
                        serverActive -> "ONLINE"
                        else -> "STOPPED"
                    },
                    containerColor = when {
                        config.vaultLocked -> CrimsonContainer
                        config.maintenanceMode -> AmberContainer
                        serverActive -> EmeraldContainer
                        else -> TerminalBg
                    },
                    contentColor = when {
                        config.vaultLocked -> CrimsonOnContainer
                        config.maintenanceMode -> AmberOnContainer
                        serverActive -> EmeraldOnContainer
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )
            }

            // Firebase Online Connect / Disconnect
            Button(
                onClick = if (config.onlineConnected && serverActive) onDisconnectOnline else onConnectOnline,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("online_connect_button"),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (config.onlineConnected && serverActive) TerminalBg else EmeraldPrimary,
                    contentColor = if (config.onlineConnected && serverActive) EmeraldPrimary else MaterialTheme.colorScheme.onPrimary
                ),
                border = if (config.onlineConnected && serverActive) BorderStroke(1.dp, EmeraldPrimary) else null
            ) {
                Icon(
                    imageVector = if (config.onlineConnected && serverActive) Icons.Filled.CloudDone else Icons.Filled.CloudOff,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = if (config.onlineConnected && serverActive) {
                        "Online Connected & Payload Fitted (Tap to Disconnect)"
                    } else {
                        "Connect Online & Fit Hosted File"
                    },
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            // Primary action deck: Start/Stop, Restart, and Lock Button
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (serverActive) {
                    FilledTonalButton(
                        onClick = onStopHost,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("stop_host_button"),
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = CrimsonContainer,
                            contentColor = CrimsonOnContainer
                        )
                    ) {
                        Icon(Icons.Filled.Stop, contentDescription = "Stop Host", modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Stop", maxLines = 1)
                    }
                } else {
                    Button(
                        onClick = onStartHost,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("start_host_button"),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = EmeraldPrimary,
                            contentColor = MaterialTheme.colorScheme.onPrimary
                        )
                    ) {
                        Icon(Icons.Filled.PlayArrow, contentDescription = "Start Host", modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Start", maxLines = 1)
                    }
                }

                OutlinedButton(
                    onClick = onRestartHost,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("restart_host_button"),
                    border = BorderStroke(1.dp, CyanSecondary.copy(alpha = 0.6f))
                ) {
                    Icon(
                        Icons.Filled.Refresh,
                        contentDescription = "Restart Host",
                        tint = CyanSecondary,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Restart", color = CyanSecondary, maxLines = 1)
                }

                Button(
                    onClick = onLockVault,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("lock_vault_button"),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = CrimsonLock,
                        contentColor = Color.White
                    )
                ) {
                    Icon(Icons.Filled.Lock, contentDescription = "Lock Vault", modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Lock", maxLines = 1)
                }
            }

            // Maintenance Mode Row
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.medium,
                color = TerminalBg,
                border = BorderStroke(
                    1.dp,
                    if (config.maintenanceMode) AmberMaint.copy(alpha = 0.6f) else SlateBorder
                )
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Build,
                            contentDescription = "Maintenance Mode",
                            tint = if (config.maintenanceMode) AmberMaint else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                        Column {
                            Text(
                                text = "Maintenance Mode",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = if (config.maintenanceMode) "HTTP 503 active across node" else "Normal payload serving",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Switch(
                        checked = config.maintenanceMode,
                        onCheckedChange = onToggleMaintenance,
                        modifier = Modifier.testTag("maintenance_mode_switch"),
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = TerminalBg,
                            checkedTrackColor = AmberMaint
                        )
                    )
                }
            }
        }
    }
}

@Composable
fun StatusPill(
    label: String,
    containerColor: Color,
    contentColor: Color
) {
    Surface(
        shape = RoundedCornerShape(50),
        color = containerColor,
        border = BorderStroke(1.dp, contentColor.copy(alpha = 0.4f))
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = contentColor,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
        )
    }
}
