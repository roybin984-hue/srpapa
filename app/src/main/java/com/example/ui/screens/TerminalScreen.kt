package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.model.AdminPayloadPolicy
import com.example.data.model.BootstrapPackage
import com.example.data.model.ConsoleLine
import com.example.data.model.HostConfig
import com.example.data.model.HostedFile
import com.example.data.model.LogLevel
import com.example.data.model.SandboxInventory
import com.example.server.ParsedRunnerPlan
import com.example.ui.components.MaintenanceBanner
import com.example.ui.components.StatusPill
import com.example.ui.theme.AmberContainer
import com.example.ui.theme.AmberMaint
import com.example.ui.theme.AmberOnContainer
import com.example.ui.theme.CrimsonContainer
import com.example.ui.theme.CrimsonLock
import com.example.ui.theme.CyanContainer
import com.example.ui.theme.CyanOnContainer
import com.example.ui.theme.CyanSecondary
import com.example.ui.theme.EmeraldContainer
import com.example.ui.theme.EmeraldPrimary
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.NeonViolet
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.SlateBorder
import com.example.ui.theme.SlateSurface
import com.example.ui.theme.SpaceGroteskFontFamily
import com.example.ui.theme.TerminalBg
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary

@Composable
fun TerminalScreen(
    config: HostConfig,
    adminPolicy: AdminPayloadPolicy,
    activeFile: HostedFile?,
    sandboxInventory: SandboxInventory?,
    consoleLines: List<ConsoleLine>,
    packages: List<BootstrapPackage>,
    bootstrapping: Boolean,
    serverActive: Boolean,
    boundPort: Int,
    keepAlive24x7: Boolean,
    overlayEnabled: Boolean,
    isCloudSynced: Boolean,
    pendingRunnerPlan: ParsedRunnerPlan?,
    onSelectRunnerOption: (String) -> Unit,
    onRunActiveFile: () -> Unit,
    onExecuteCommand: (String) -> Unit,
    onStartHost: () -> Unit,
    onStopHost: () -> Unit,
    onRestartHost: () -> Unit,
    onLockVault: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenRedeem: () -> Unit,
    onOpenMiniOverlay: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isLockedByMaint = config.maintenanceMode
    var commandText by remember { mutableStateOf("") }
    val listState = rememberLazyListState()

    LaunchedEffect(consoleLines.size) {
        if (consoleLines.isNotEmpty()) {
            listState.animateScrollToItem(consoleLines.lastIndex)
        }
    }

    val consoleGradientBorder = remember {
        Brush.verticalGradient(
            colors = listOf(CyanSecondary, CyanSecondary.copy(alpha = 0.7f), NeonViolet)
        )
    }

    Box(modifier = modifier.fillMaxSize()) {
        CyberCircuitBackground(modifier = Modifier.fillMaxSize())

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            MaintenanceBanner(
                visible = config.maintenanceMode,
                message = config.maintenanceMessage
            )

            // 1. Top Cyber Header Pill Card (Matching Screenshot Layout)
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                color = SlateSurface.copy(alpha = 0.94f),
                border = BorderStroke(1.5.dp, CyanSecondary.copy(alpha = 0.85f))
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(42.dp)
                                .clip(CircleShape)
                                .border(1.5.dp, CyanSecondary, CircleShape)
                                .background(TerminalBg),
                            contentAlignment = Alignment.Center
                        ) {
                            Image(
                                painter = painterResource(id = R.drawable.ic_sr_termhost_fg_1796022465403),
                                contentDescription = "SR TermHost Badge",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        }

                        Text(
                            text = "SR TERMHOST",
                            fontFamily = SpaceGroteskFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 17.sp,
                            letterSpacing = 0.8.sp,
                            color = TextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )

                        // Glowing Status Pill ("● Ready" / "● Active" / "● Maint")
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = CyanContainer.copy(alpha = 0.8f),
                            border = BorderStroke(1.dp, CyanSecondary.copy(alpha = 0.75f))
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(7.dp)
                                        .clip(CircleShape)
                                        .background(
                                            when {
                                                config.maintenanceMode -> AmberMaint
                                                serverActive -> EmeraldPrimary
                                                else -> CyanSecondary
                                            }
                                        )
                                )
                                Text(
                                    text = when {
                                        config.maintenanceMode -> "Maint"
                                        serverActive -> "Active"
                                        else -> "Ready"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = CyanOnContainer
                                )
                            }
                        }
                    }

                    // Gold/Amber Node & Security Settings Button (Disabled in Admin Maintenance Mode)
                    IconButton(
                        onClick = onOpenSettings,
                        enabled = !isLockedByMaint,
                        modifier = Modifier
                            .size(48.dp)
                            .alpha(if (isLockedByMaint) 0.35f else 1f)
                            .testTag("term_settings_button")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Settings,
                            contentDescription = "Node & Security Settings",
                            tint = AmberMaint,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }
            }

            // 2. Main Center LIVE CONSOLE Card with Cyan-to-Magenta Gradient Border
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                shape = RoundedCornerShape(22.dp),
                color = TerminalBg.copy(alpha = 0.96f),
                border = BorderStroke(1.8.dp, consoleGradientBorder)
            ) {
                Column(modifier = Modifier.fillMaxSize()) {
                    // Console Top Window Bar (Red/Yellow/Green dots + LIVE CONSOLE + IDLE/LIVE + Maint & Lock icons)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(7.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Box(Modifier.size(10.dp).clip(CircleShape).background(Color(0xFFFF5F56)))
                            Box(Modifier.size(10.dp).clip(CircleShape).background(Color(0xFFFFBD2E)))
                            Box(Modifier.size(10.dp).clip(CircleShape).background(Color(0xFF27C93F)))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "LIVE CONSOLE",
                                fontFamily = JetBrainsMonoFontFamily,
                                fontWeight = FontWeight.Medium,
                                fontSize = 12.sp,
                                letterSpacing = 1.sp,
                                color = TextSecondary,
                                maxLines = 1
                            )
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                text = when {
                                    config.maintenanceMode -> "MAINT LOCK"
                                    serverActive && boundPort > 0 -> "LIVE :$boundPort"
                                    serverActive -> "LIVE"
                                    else -> "IDLE"
                                },
                                fontFamily = JetBrainsMonoFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp,
                                color = when {
                                    config.maintenanceMode -> AmberMaint
                                    serverActive -> EmeraldPrimary
                                    else -> CyanSecondary
                                },
                                modifier = Modifier.padding(end = 4.dp)
                            )

                            IconButton(
                                onClick = onLockVault,
                                enabled = !isLockedByMaint,
                                modifier = Modifier
                                    .size(48.dp)
                                    .alpha(if (isLockedByMaint) 0.35f else 1f)
                                    .testTag("term_lock_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Lock,
                                    contentDescription = "Lock Vault",
                                    tint = CrimsonLock,
                                    modifier = Modifier.size(19.dp)
                                )
                            }
                        }
                    }

                    HorizontalDivider(
                        thickness = 1.dp,
                        color = CyanSecondary.copy(alpha = 0.45f)
                    )

                    AnimatedVisibility(visible = bootstrapping) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = "Auto-installing sandbox requirements for SR...",
                                style = MaterialTheme.typography.labelSmall,
                                color = CyanSecondary
                            )
                            LinearProgressIndicator(
                                modifier = Modifier.fillMaxWidth(),
                                color = EmeraldPrimary,
                                trackColor = SlateSurface
                            )
                        }
                    }

                    // Live Console Output Stream (clean until START is pressed)
                    if (consoleLines.isEmpty()) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f)
                                .padding(horizontal = 16.dp, vertical = 14.dp)
                                .testTag("terminal_log_list"),
                            contentAlignment = Alignment.TopStart
                        ) {
                            Text(
                                text = if (config.maintenanceMode) {
                                    "$ maintenance_lock — admin command only"
                                } else {
                                    "$ ready — tap START"
                                },
                                fontFamily = JetBrainsMonoFontFamily,
                                style = MaterialTheme.typography.labelSmall,
                                color = TextMuted
                            )
                        }
                    } else {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f)
                                .testTag("terminal_log_list"),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            items(consoleLines, key = { it.id }) { line ->
                                TerminalConsoleRow(line = line)
                            }
                        }
                    }

                    // Interactive Numbered Selection Card (when waiting for user choice + auto SR)
                    AnimatedVisibility(visible = pendingRunnerPlan != null) {
                        pendingRunnerPlan?.let { plan ->
                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                shape = RoundedCornerShape(14.dp),
                                color = SlateSurface,
                                border = BorderStroke(1.dp, CyanSecondary.copy(alpha = 0.65f))
                            ) {
                                Column(
                                    modifier = Modifier.padding(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = plan.promptTitle,
                                            style = MaterialTheme.typography.labelMedium,
                                            color = CyanOnContainer,
                                            modifier = Modifier.weight(1f)
                                        )
                                        StatusPill("NAME: SR (AUTO)", EmeraldContainer, EmeraldPrimary)
                                    }
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .horizontalScroll(rememberScrollState()),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        plan.menuOptions.forEach { opt ->
                                            Button(
                                                onClick = { onSelectRunnerOption(opt.number) },
                                                modifier = Modifier
                                                    .height(48.dp)
                                                    .testTag("runner_option_${opt.number}"),
                                                colors = ButtonDefaults.buttonColors(
                                                    containerColor = AmberContainer,
                                                    contentColor = AmberOnContainer
                                                ),
                                                border = BorderStroke(1.dp, AmberMaint)
                                            ) {
                                                Text(
                                                    text = "[${opt.number}] ${opt.label}",
                                                    style = MaterialTheme.typography.labelSmall
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Subtle bottom status bar inside console showing active payload / extracted count, clickable credits pill & HUD
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(SlateSurface.copy(alpha = 0.55f))
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = buildString {
                                append(if (isCloudSynced) "CLOUD: " else "SANDBOX: ")
                                append(activeFile?.fileName ?: "waiting online")
                                if (sandboxInventory != null && sandboxInventory.isZip) {
                                    append(" (${sandboxInventory.extractedCount}f)")
                                }
                            },
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 11.sp,
                            color = TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )

                        val canRedeem = !isLockedByMaint && adminPolicy.allowUserRedeem
                        Surface(
                            onClick = onOpenRedeem,
                            enabled = canRedeem,
                            shape = RoundedCornerShape(50),
                            color = if (config.credits > 0) EmeraldContainer.copy(alpha = 0.75f) else CrimsonContainer.copy(alpha = 0.85f),
                            border = BorderStroke(
                                1.dp,
                                if (config.credits > 0) EmeraldPrimary.copy(alpha = 0.85f) else CrimsonLock
                            ),
                            modifier = Modifier
                                .alpha(if (canRedeem) 1f else 0.4f)
                                .testTag("redeem_credits_pill")
                        ) {
                            Text(
                                text = "${config.credits} CR +",
                                fontFamily = JetBrainsMonoFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 11.sp,
                                color = if (config.credits > 0) EmeraldPrimary else CrimsonLock,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp)
                            )
                        }

                        val canOverlay = !isLockedByMaint && adminPolicy.allowUserOverlay
                        Surface(
                            onClick = onOpenMiniOverlay,
                            enabled = canOverlay,
                            shape = RoundedCornerShape(50),
                            color = if (overlayEnabled && canOverlay) CyanContainer.copy(alpha = 0.85f) else SlateSurface,
                            border = BorderStroke(
                                1.dp,
                                if (overlayEnabled && canOverlay) CyanSecondary else SlateBorder
                            ),
                            modifier = Modifier
                                .alpha(if (canOverlay) 1f else 0.4f)
                                .testTag("overlay_pip_button")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.PictureInPictureAlt,
                                    contentDescription = "Launch Floating Mini-Overlay",
                                    tint = if (overlayEnabled && canOverlay) CyanSecondary else TextSecondary,
                                    modifier = Modifier.size(12.dp)
                                )
                                Text(
                                    text = if (canOverlay) "HUD" else "LOCK",
                                    fontFamily = JetBrainsMonoFontFamily,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 10.sp,
                                    color = if (overlayEnabled && canOverlay) CyanSecondary else TextSecondary
                                )
                            }
                        }

                        Text(
                            text = if (keepAlive24x7) "SR • AI-24/7" else "SR",
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 11.sp,
                            color = EmeraldPrimary
                        )
                    }
                }
            }

            // 3. Three Neon Pill Action Buttons Row: START (or RUNNING) | STOP | RESTART
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                val canStart = !isLockedByMaint && adminPolicy.allowUserStart
                Button(
                    onClick = onStartHost,
                    enabled = canStart,
                    shape = RoundedCornerShape(50),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (serverActive) EmeraldPrimary else EmeraldContainer.copy(alpha = 0.85f),
                        contentColor = if (serverActive) TerminalBg else EmeraldPrimary,
                        disabledContainerColor = SlateSurface,
                        disabledContentColor = TextMuted
                    ),
                    border = BorderStroke(
                        if (serverActive) 2.dp else 1.5.dp,
                        if (canStart) EmeraldPrimary else SlateBorder
                    ),
                    contentPadding = PaddingValues(horizontal = 8.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(50.dp)
                        .testTag("term_start_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.PlayArrow,
                        contentDescription = if (serverActive) "Running" else "Start",
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = when {
                            isLockedByMaint -> "LOCKED"
                            !adminPolicy.allowUserStart -> "LOCKED"
                            serverActive -> "RUNNING"
                            else -> "START"
                        },
                        fontFamily = SpaceGroteskFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp,
                        maxLines = 1
                    )
                }

                val canStop = !isLockedByMaint && adminPolicy.allowUserStop
                Button(
                    onClick = onStopHost,
                    enabled = canStop,
                    shape = RoundedCornerShape(50),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = CrimsonContainer.copy(alpha = 0.85f),
                        contentColor = CrimsonLock,
                        disabledContainerColor = SlateSurface,
                        disabledContentColor = TextMuted
                    ),
                    border = BorderStroke(
                        1.5.dp,
                        if (canStop) CrimsonLock.copy(alpha = if (serverActive) 1f else 0.55f) else SlateBorder
                    ),
                    contentPadding = PaddingValues(horizontal = 8.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(50.dp)
                        .testTag("term_stop_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.Stop,
                        contentDescription = "Stop",
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = if (canStop) "STOP" else "LOCKED",
                        fontFamily = SpaceGroteskFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp,
                        maxLines = 1
                    )
                }

                val canRestart = !isLockedByMaint && adminPolicy.allowUserRestart
                Button(
                    onClick = onRestartHost,
                    enabled = canRestart,
                    shape = RoundedCornerShape(50),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = CyanContainer.copy(alpha = 0.85f),
                        contentColor = CyanSecondary,
                        disabledContainerColor = SlateSurface,
                        disabledContentColor = TextMuted
                    ),
                    border = BorderStroke(1.5.dp, if (canRestart) CyanSecondary else SlateBorder),
                    contentPadding = PaddingValues(horizontal = 8.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(50.dp)
                        .testTag("term_restart_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.Refresh,
                        contentDescription = "Restart",
                        modifier = Modifier.size(17.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = if (canRestart) "RESTART" else "LOCKED",
                        fontFamily = SpaceGroteskFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp,
                        maxLines = 1
                    )
                }
            }

            // 4. Bottom "$ Enter command..." Pill Input + Circular Neon Cyan Send Button
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(30.dp),
                color = TerminalBg.copy(alpha = 0.94f),
                border = BorderStroke(1.dp, SlateBorder)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "$",
                        fontFamily = JetBrainsMonoFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 18.sp,
                        color = EmeraldPrimary
                    )

                    OutlinedTextField(
                        value = commandText,
                        onValueChange = { commandText = it },
                        placeholder = {
                            Text(
                                text = when {
                                    isLockedByMaint -> "Maintenance active — admin cmd only..."
                                    pendingRunnerPlan != null -> "Enter option [1-${pendingRunnerPlan.menuOptions.size}]..."
                                    else -> "Enter Termux command..."
                                },
                                fontFamily = JetBrainsMonoFontFamily,
                                fontSize = 14.sp,
                                color = TextMuted
                            )
                        },
                        textStyle = MaterialTheme.typography.labelMedium.copy(
                            color = TextPrimary,
                            fontSize = 14.sp
                        ),
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(
                            onSend = {
                                if (commandText.isNotBlank()) {
                                    onExecuteCommand(commandText)
                                    commandText = ""
                                }
                            }
                        ),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = Color.Transparent,
                            unfocusedContainerColor = Color.Transparent,
                            focusedBorderColor = Color.Transparent,
                            unfocusedBorderColor = Color.Transparent
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("terminal_command_input")
                    )

                    FilledIconButton(
                        onClick = {
                            if (commandText.isNotBlank()) {
                                onExecuteCommand(commandText)
                                commandText = ""
                            }
                        },
                        shape = CircleShape,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("terminal_send_button"),
                        colors = IconButtonDefaults.filledIconButtonColors(
                            containerColor = CyanSecondary,
                            contentColor = ObsidianBg
                        )
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.Send,
                            contentDescription = "Send Command"
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CyberCircuitBackground(modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.background(ObsidianBg)) {
        val w = size.width
        val h = size.height
        val cyanLine = Color(0xFF00E5FF).copy(alpha = 0.08f)
        val violetLine = Color(0xFFD946EF).copy(alpha = 0.06f)

        // Subtle geometric cyber circuit traces
        drawLine(cyanLine, Offset(0f, h * 0.12f), Offset(w * 0.35f, h * 0.12f), strokeWidth = 2f)
        drawLine(cyanLine, Offset(w * 0.35f, h * 0.12f), Offset(w * 0.45f, h * 0.04f), strokeWidth = 2f)
        drawLine(cyanLine, Offset(w * 0.65f, h * 0.06f), Offset(w, h * 0.14f), strokeWidth = 2f)

        drawLine(violetLine, Offset(0f, h * 0.82f), Offset(w * 0.25f, h * 0.90f), strokeWidth = 2f)
        drawLine(cyanLine, Offset(w * 0.72f, h * 0.88f), Offset(w, h * 0.78f), strokeWidth = 2f)

        // Vertical circuit rails along outer margins
        drawLine(cyanLine, Offset(w * 0.04f, 0f), Offset(w * 0.04f, h), strokeWidth = 1.5f)
        drawLine(violetLine, Offset(w * 0.96f, 0f), Offset(w * 0.96f, h), strokeWidth = 1.5f)
    }
}

@Composable
private fun TerminalConsoleRow(line: ConsoleLine) {
    val levelColor = when (line.level) {
        LogLevel.INFO -> CyanSecondary
        LogLevel.SUCCESS -> EmeraldPrimary
        LogLevel.WARN -> AmberMaint
        LogLevel.ERROR -> CrimsonLock
        LogLevel.SEC -> CrimsonLock
    }

    val formatted = buildAnnotatedString {
        if (line.isCommandPrompt) {
            withStyle(SpanStyle(color = EmeraldPrimary, fontWeight = FontWeight.Bold)) {
                append(line.message)
            }
        } else {
            withStyle(SpanStyle(color = TextMuted)) {
                append("[${line.timestampText}] ")
            }
            withStyle(SpanStyle(color = levelColor, fontWeight = FontWeight.Bold)) {
                append("[${line.source.name}] ")
            }
            withStyle(SpanStyle(color = TextPrimary)) {
                append(line.message)
            }
        }
    }

    Box(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = formatted,
            fontFamily = JetBrainsMonoFontFamily,
            style = MaterialTheme.typography.labelSmall
        )
    }
}

@Composable
fun PipMiniConsoleScreen(
    config: HostConfig,
    activeFile: HostedFile?,
    serverActive: Boolean,
    boundPort: Int,
    recentLines: List<ConsoleLine>,
    modifier: Modifier = Modifier
) {
    val borderBrush = remember {
        Brush.verticalGradient(
            colors = listOf(CyanSecondary, NeonViolet)
        )
    }
    Surface(
        modifier = modifier.fillMaxSize(),
        color = TerminalBg,
        border = BorderStroke(1.5.dp, borderBrush)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(
                                when {
                                    config.maintenanceMode -> AmberMaint
                                    serverActive -> EmeraldPrimary
                                    else -> CyanSecondary
                                }
                            )
                    )
                    Text(
                        text = "SR TERMHOST",
                        fontFamily = SpaceGroteskFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 11.sp,
                        color = TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text(
                    text = when {
                        config.maintenanceMode -> "MAINT"
                        serverActive && boundPort > 0 -> "LIVE :$boundPort"
                        else -> "READY"
                    },
                    fontFamily = JetBrainsMonoFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 10.sp,
                    color = when {
                        config.maintenanceMode -> AmberMaint
                        serverActive -> EmeraldPrimary
                        else -> CyanSecondary
                    }
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(SlateSurface, RoundedCornerShape(6.dp))
                    .padding(horizontal = 6.dp, vertical = 3.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = activeFile?.fileName ?: "waiting online",
                    fontFamily = JetBrainsMonoFontFamily,
                    fontSize = 9.sp,
                    color = CyanSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = "${config.credits} CR • AI-24/7",
                    fontFamily = JetBrainsMonoFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 9.sp,
                    color = EmeraldPrimary
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                val tail = recentLines.takeLast(3)
                if (tail.isEmpty()) {
                    Text(
                        text = "SR Encrypted Console Active...",
                        fontFamily = JetBrainsMonoFontFamily,
                        fontSize = 9.sp,
                        color = TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                } else {
                    tail.forEach { line ->
                        val color = when (line.level) {
                            LogLevel.INFO -> CyanSecondary
                            LogLevel.SUCCESS -> EmeraldPrimary
                            LogLevel.WARN -> AmberMaint
                            LogLevel.ERROR, LogLevel.SEC -> CrimsonLock
                        }
                        Text(
                            text = "[${line.source.name}] ${line.message}",
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 9.sp,
                            color = color,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}
