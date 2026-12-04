package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.AllInclusive
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Security
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.data.model.AccessKeySession
import com.example.data.model.BootstrapPackage
import com.example.data.model.HostConfig
import com.example.ui.HostViewModel
import com.example.ui.theme.AmberContainer
import com.example.ui.theme.AmberOnContainer
import com.example.ui.theme.CrimsonLock
import com.example.ui.theme.CyanContainer
import com.example.ui.theme.CyanOnContainer
import com.example.ui.theme.CyanSecondary
import com.example.ui.theme.EmeraldContainer
import com.example.ui.theme.EmeraldOnContainer
import com.example.ui.theme.EmeraldPrimary
import com.example.ui.theme.SlateBorder
import com.example.ui.theme.SlateSurface
import com.example.ui.theme.TerminalBg

@Composable
fun NodeSettingsDialog(
    config: HostConfig,
    packages: List<BootstrapPackage>,
    hasCustomPin: Boolean,
    keepAlive24x7: Boolean,
    overlayEnabled: Boolean,
    isCloudSynced: Boolean,
    googleAccountEmail: String = "",
    privateVaultPath: String,
    sealedCount: Int,
    accessSession: AccessKeySession?,
    remainingSeconds: Long,
    deviceId: String,
    onOpenAccessKey: () -> Unit,
    onLogoutAccessKey: () -> Unit,
    onSignOutGoogle: () -> Unit = {},
    onToggle24x7: (Boolean) -> Unit,
    onToggleOverlay: (Boolean) -> Unit,
    onEnterMiniOverlay: () -> Unit,
    onSaveSettings: (nodeName: String, maintMessage: String, portText: String) -> Unit,
    onSetPin: (String) -> Unit,
    onResetPin: () -> Unit,
    onReinstallPackages: () -> Unit,
    onDismiss: () -> Unit
) {
    var nodeName by remember(config.nodeName) {
        mutableStateOf(config.nodeName.ifBlank { "SR-NODE-01" })
    }
    var maintMessage by remember(config.maintenanceMessage) {
        mutableStateOf(config.maintenanceMessage.ifBlank { "System under scheduled maintenance by SR" })
    }
    var portText by remember(config.hostPort) {
        mutableStateOf(config.hostPort.toString())
    }
    var newPinInput by remember { mutableStateOf("") }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 24.dp)
                .heightIn(max = 680.dp),
            shape = MaterialTheme.shapes.extraLarge,
            color = SlateSurface,
            border = BorderStroke(1.dp, SlateBorder)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.Filled.Security, contentDescription = null, tint = EmeraldPrimary)
                        Text("Node & Security", style = MaterialTheme.typography.titleMedium)
                    }
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("close_settings_button")
                    ) {
                        Icon(Icons.Filled.Close, contentDescription = "Close Settings")
                    }
                }

                Column(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // Access Key & Per-Device Isolated Session Card
                    val hasValidSession = accessSession != null && remainingSeconds > 0L
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.medium,
                        color = TerminalBg,
                        border = BorderStroke(1.dp, CyanSecondary.copy(alpha = 0.55f))
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Access Key Session", style = MaterialTheme.typography.labelLarge)
                                    val activeCode = accessSession?.code
                                    Text(
                                        text = if (hasValidSession && activeCode != null) {
                                            "Key: $activeCode • ${HostViewModel.formatCountdown(remainingSeconds)} left"
                                        } else {
                                            "Device ${deviceId.take(12)} • Requires active key"
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                StatusPill(
                                    label = if (hasValidSession) "ACTIVE" else "LOCKED",
                                    containerColor = if (hasValidSession) EmeraldContainer else AmberContainer,
                                    contentColor = if (hasValidSession) EmeraldOnContainer else AmberOnContainer
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Button(
                                    onClick = {
                                        onDismiss()
                                        onOpenAccessKey()
                                    },
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                        .testTag("settings_access_key_button"),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = CyanSecondary,
                                        contentColor = TerminalBg
                                    )
                                ) {
                                    Icon(Icons.Filled.Key, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(if (hasValidSession) "Switch / View Key" else "Enter Access Key", maxLines = 1)
                                }
                                if (hasValidSession) {
                                    OutlinedButton(
                                        onClick = {
                                            onDismiss()
                                            onLogoutAccessKey()
                                        },
                                        modifier = Modifier
                                            .height(48.dp)
                                            .testTag("settings_logout_key_button"),
                                        border = BorderStroke(1.dp, CrimsonLock)
                                    ) {
                                        Icon(Icons.AutoMirrored.Filled.Logout, contentDescription = "Log Out Key", tint = CrimsonLock, modifier = Modifier.size(18.dp))
                                    }
                                }
                            }
                        }
                    }

                    // Online Sync & Google Account Status
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.medium,
                        color = TerminalBg,
                        border = BorderStroke(1.dp, SlateBorder)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Firebase Online Sync", style = MaterialTheme.typography.labelLarge)
                                    Text(
                                        text = if (isCloudSynced) {
                                            googleAccountEmail.ifBlank { "Live cloud sync active (keys & files)" }
                                        } else {
                                            "Private sandbox active"
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                StatusPill(
                                    label = if (isCloudSynced) "FIREBASE" else "LOCAL",
                                    containerColor = if (isCloudSynced) EmeraldContainer else CyanContainer,
                                    contentColor = if (isCloudSynced) EmeraldOnContainer else CyanOnContainer
                                )
                            }
                            if (isCloudSynced) {
                                OutlinedButton(
                                    onClick = {
                                        onDismiss()
                                        onSignOutGoogle()
                                    },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(48.dp)
                                        .testTag("settings_sign_out_google_button"),
                                    border = BorderStroke(1.dp, SlateBorder)
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.Logout,
                                        contentDescription = null,
                                        tint = CrimsonLock,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Switch / Sign Out Google Account", color = CrimsonLock)
                                }
                            }
                        }
                    }

                    // 24/7 Background Mode Switch
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.medium,
                        color = TerminalBg,
                        border = BorderStroke(1.dp, EmeraldPrimary.copy(alpha = 0.45f))
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Filled.AllInclusive, contentDescription = null, tint = EmeraldPrimary)
                                Column {
                                    Text("24/7 AI Auto-Guard", style = MaterialTheme.typography.labelLarge)
                                    Text(
                                        text = "Auto-restarts on unexpected stop unless stopped manually",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            Switch(
                                checked = keepAlive24x7,
                                onCheckedChange = onToggle24x7,
                                modifier = Modifier.testTag("keep_alive_24x7_switch"),
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = TerminalBg,
                                    checkedTrackColor = EmeraldPrimary
                                )
                            )
                        }
                    }

                    // Floating Mini-Overlay (Zero Permission Picture-in-Picture)
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.medium,
                        color = TerminalBg,
                        border = BorderStroke(1.dp, CyanSecondary.copy(alpha = 0.55f))
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(
                                        Icons.Filled.PictureInPictureAlt,
                                        contentDescription = null,
                                        tint = CyanSecondary
                                    )
                                    Column {
                                        Text(
                                            "Floating Mini-Overlay",
                                            style = MaterialTheme.typography.labelLarge
                                        )
                                        Text(
                                            text = "Auto-docks mini console on minimize (Zero overlay permission needed)",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                                Switch(
                                    checked = overlayEnabled,
                                    onCheckedChange = onToggleOverlay,
                                    modifier = Modifier.testTag("floating_overlay_switch"),
                                    colors = SwitchDefaults.colors(
                                        checkedThumbColor = TerminalBg,
                                        checkedTrackColor = CyanSecondary
                                    )
                                )
                            }

                            OutlinedButton(
                                onClick = {
                                    onDismiss()
                                    onEnterMiniOverlay()
                                },
                                border = BorderStroke(1.dp, CyanSecondary.copy(alpha = 0.75f)),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("launch_mini_overlay_button")
                            ) {
                                Icon(
                                    Icons.Filled.PictureInPictureAlt,
                                    contentDescription = null,
                                    tint = CyanSecondary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Launch Mini-Overlay Window", color = CyanSecondary)
                            }
                        }
                    }

                    // Locked Operator Identity (SR) + Node Fields
                    OutlinedTextField(
                        value = "SR",
                        onValueChange = {},
                        readOnly = true,
                        enabled = false,
                        label = { Text("Operator Name (Locked — Cannot Be Removed)") },
                        leadingIcon = {
                            Icon(Icons.Filled.Lock, contentDescription = "Locked", tint = EmeraldPrimary)
                        },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("operator_name_locked_input")
                    )

                    OutlinedTextField(
                        value = nodeName,
                        onValueChange = { nodeName = it },
                        label = { Text("Node Identifier") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    OutlinedTextField(
                        value = portText,
                        onValueChange = { portText = it.filter { ch -> ch.isDigit() }.take(5) },
                        label = { Text("Localhost Port (1024-65535)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth()
                    )

                    OutlinedTextField(
                        value = maintMessage,
                        onValueChange = { maintMessage = it },
                        label = { Text("Maintenance Mode Message") },
                        maxLines = 2,
                        modifier = Modifier.fillMaxWidth()
                    )

                    Button(
                        onClick = { onSaveSettings(nodeName, maintMessage, portText) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("save_node_settings_button"),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = EmeraldPrimary,
                            contentColor = MaterialTheme.colorScheme.onPrimary
                        )
                    ) {
                        Text("Save Node Settings")
                    }

                    HorizontalDivider(color = SlateBorder)

                    // Vault Lock PIN
                    Text("Vault Lock PIN", style = MaterialTheme.typography.titleMedium)
                    Text(
                        text = if (hasCustomPin) {
                            "Custom Lock PIN active (SHA-256)."
                        } else {
                            "Quick-unlock active. Optionally set a 4-12 digit PIN."
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = newPinInput,
                        onValueChange = { newPinInput = it.take(12) },
                        label = { Text("New Vault PIN (4-12 chars)") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = {
                                if (newPinInput.length >= 4) {
                                    onSetPin(newPinInput)
                                    newPinInput = ""
                                }
                            },
                            enabled = newPinInput.length >= 4,
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                        ) {
                            Text("Set PIN")
                        }
                        if (hasCustomPin) {
                            OutlinedButton(
                                onClick = onResetPin,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                            ) {
                                Text("Reset PIN")
                            }
                        }
                    }

                    HorizontalDivider(color = SlateBorder)

                    Text("APK & Private Storage Encryption", style = MaterialTheme.typography.titleMedium)
                    SpecLine("Cipher", "AES-256-GCM (AndroidKeyStore)")
                    SpecLine("Python", "3.8, 3.9, 3.10, 3.11, 3.12, 3.13 Ready")
                    SpecLine("Storage", "Private filesDir only ($sealedCount blobs, 0 external)")
                    SpecLine("Path", privateVaultPath)

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Sandbox Modules", style = MaterialTheme.typography.titleMedium)
                        OutlinedButton(
                            onClick = onReinstallPackages,
                            modifier = Modifier.height(48.dp)
                        ) {
                            Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Re-verify", style = MaterialTheme.typography.labelSmall)
                        }
                    }

                    packages.forEach { pkg ->
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = MaterialTheme.shapes.small,
                            color = TerminalBg,
                            border = BorderStroke(1.dp, SlateBorder)
                        ) {
                            Row(
                                modifier = Modifier.padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.CheckCircle,
                                    contentDescription = null,
                                    tint = if (pkg.installed) EmeraldPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(16.dp)
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("${pkg.name} (${pkg.version})", style = MaterialTheme.typography.labelMedium)
                                    Text(
                                        text = "${pkg.description} • [${pkg.integrityHex}]",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SpecLine(label: String, value: String) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.small,
        color = TerminalBg
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = CyanSecondary,
                modifier = Modifier.width(84.dp)
            )
            Text(
                text = value,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f)
            )
        }
    }
}
