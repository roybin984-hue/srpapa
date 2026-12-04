package com.example.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DataObject
import androidx.compose.material.icons.filled.Http
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.data.model.ProbeResult
import com.example.data.model.SandboxInventory
import com.example.ui.theme.AmberContainer
import com.example.ui.theme.AmberMaint
import com.example.ui.theme.CrimsonContainer
import com.example.ui.theme.CrimsonLock
import com.example.ui.theme.CyanContainer
import com.example.ui.theme.CyanSecondary
import com.example.ui.theme.EmeraldContainer
import com.example.ui.theme.EmeraldPrimary
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.SlateBorder
import com.example.ui.theme.SlateSurface
import com.example.ui.theme.TerminalBg
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary

/**
 * Interactive Workspace & JSON Hosting Viewer showing all isolated files,
 * live JSON formatting/content, copyable localhost URLs, and HTTP probing.
 */
@Composable
fun HostedFilesDialog(
    inventory: SandboxInventory?,
    serverActive: Boolean,
    boundPort: Int,
    probeResult: ProbeResult?,
    onReadFileFull: (String) -> String,
    onProbePath: (String) -> Unit,
    onRunCurlCommand: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val allFiles = remember(inventory) {
        inventory?.files?.filter { !it.isDirectory }.orEmpty()
    }
    val jsonFiles = remember(allFiles) {
        allFiles.filter { it.relativePath.endsWith(".json", ignoreCase = true) }
    }
    val scriptFiles = remember(allFiles) {
        allFiles.filter { !it.relativePath.endsWith(".json", ignoreCase = true) }
    }

    var filterTab by remember { mutableIntStateOf(if (jsonFiles.isNotEmpty()) 1 else 0) } // 0=All, 1=JSON, 2=Scripts
    val visibleFiles = when (filterTab) {
        1 -> jsonFiles
        2 -> scriptFiles
        else -> allFiles
    }

    var selectedPath by remember(inventory?.fileId, filterTab) {
        mutableStateOf(visibleFiles.firstOrNull()?.relativePath ?: allFiles.firstOrNull()?.relativePath)
    }

    val filePreviewText = remember(selectedPath, inventory?.fileId) {
        selectedPath?.let { onReadFileFull(it) } ?: "(select a file to inspect)"
    }

    val baseUrl = if (serverActive && boundPort > 0) "http://127.0.0.1:$boundPort" else "http://127.0.0.1:8090"
    val selectedEndpointUrl = selectedPath?.let { "$baseUrl/files/$it" } ?: "$baseUrl/api/files"

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 20.dp)
                .heightIn(max = 700.dp),
            shape = MaterialTheme.shapes.extraLarge,
            color = SlateSurface,
            border = BorderStroke(1.5.dp, CyanSecondary.copy(alpha = 0.85f))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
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
                            imageVector = Icons.Filled.DataObject,
                            contentDescription = null,
                            tint = CyanSecondary
                        )
                        Column {
                            Text(
                                text = "Hosted Workspace & JSON",
                                style = MaterialTheme.typography.titleMedium,
                                color = TextPrimary
                            )
                            Text(
                                text = if (serverActive && boundPort > 0) {
                                    "LIVE: $baseUrl/api/files"
                                } else {
                                    "IDLE — tap START to serve HTTP/JSON"
                                },
                                fontFamily = JetBrainsMonoFontFamily,
                                fontSize = 11.sp,
                                color = if (serverActive) EmeraldPrimary else AmberMaint,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("close_hosted_files_button")
                    ) {
                        Icon(Icons.Filled.Close, contentDescription = "Close Hosted Files")
                    }
                }

                // Filter chips: All / JSON / Scripts
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf(
                        "All (${allFiles.size})",
                        "JSON (${jsonFiles.size})",
                        "Scripts (${scriptFiles.size})"
                    ).forEachIndexed { idx, label ->
                        FilterChip(
                            selected = filterTab == idx,
                            onClick = { filterTab = idx },
                            label = { Text(label, style = MaterialTheme.typography.labelSmall) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = CyanContainer,
                                selectedLabelColor = CyanSecondary
                            )
                        )
                    }
                }

                if (visibleFiles.isEmpty()) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.medium,
                        color = TerminalBg,
                        border = BorderStroke(1.dp, SlateBorder)
                    ) {
                        Text(
                            text = "No files in this view yet. Sync an encrypted Admin cloud ZIP/file to host JSON and scripts.",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary,
                            modifier = Modifier.padding(14.dp)
                        )
                    }
                } else {
                    // Horizontal selectable file strip
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        visibleFiles.forEach { entry ->
                            val isSelected = selectedPath == entry.relativePath
                            val shortName = entry.relativePath.substringAfterLast('/')
                            val isJson = shortName.endsWith(".json", ignoreCase = true)
                            Surface(
                                onClick = { selectedPath = entry.relativePath },
                                shape = MaterialTheme.shapes.small,
                                color = if (isSelected) {
                                    if (isJson) EmeraldContainer else CyanContainer
                                } else {
                                    TerminalBg
                                },
                                border = BorderStroke(
                                    1.dp,
                                    when {
                                        isSelected && isJson -> EmeraldPrimary
                                        isSelected -> CyanSecondary
                                        else -> SlateBorder
                                    }
                                )
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    if (isJson) {
                                        Text(
                                            text = "JSON",
                                            fontFamily = JetBrainsMonoFontFamily,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 10.sp,
                                            color = EmeraldPrimary
                                        )
                                    }
                                    Text(
                                        text = "$shortName (${entry.sizeBytes}B)",
                                        fontFamily = JetBrainsMonoFontFamily,
                                        fontSize = 11.sp,
                                        color = TextPrimary,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }

                    // Endpoint URL & HTTP actions
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.medium,
                        color = TerminalBg,
                        border = BorderStroke(1.dp, SlateBorder)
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
                                    text = selectedEndpointUrl,
                                    fontFamily = JetBrainsMonoFontFamily,
                                    fontSize = 11.sp,
                                    color = CyanSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                IconButton(
                                    onClick = {
                                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                        cm.setPrimaryClip(ClipData.newPlainText("Hosted URL", selectedEndpointUrl))
                                    },
                                    modifier = Modifier.size(40.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.ContentCopy,
                                        contentDescription = "Copy Endpoint URL",
                                        tint = CyanSecondary,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Button(
                                    onClick = {
                                        val p = selectedPath?.let { "/files/$it" } ?: "/api/files"
                                        onProbePath(p)
                                    },
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                        .testTag("hosted_files_probe_button"),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = EmeraldPrimary,
                                        contentColor = TerminalBg
                                    )
                                ) {
                                    Icon(Icons.Filled.Http, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("Probe HTTP", maxLines = 1, fontSize = 12.sp)
                                }

                                OutlinedButton(
                                    onClick = { onProbePath("/api/files") },
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                        .testTag("hosted_files_manifest_button"),
                                    border = BorderStroke(1.dp, CyanSecondary)
                                ) {
                                    Text("/api/files", color = CyanSecondary, maxLines = 1, fontSize = 12.sp)
                                }

                                OutlinedButton(
                                    onClick = {
                                        val p = selectedPath?.let { "/files/$it" } ?: "/api/files"
                                        onRunCurlCommand("curl $p")
                                        onDismiss()
                                    },
                                    modifier = Modifier.height(48.dp),
                                    border = BorderStroke(1.dp, AmberMaint)
                                ) {
                                    Text("curl", color = AmberMaint, fontSize = 12.sp)
                                }
                            }
                        }
                    }

                    if (probeResult != null) {
                        val isOk = probeResult.httpStatus in 200..299
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = MaterialTheme.shapes.small,
                            color = if (isOk) EmeraldContainer.copy(alpha = 0.5f) else CrimsonContainer.copy(alpha = 0.5f),
                            border = BorderStroke(1.dp, if (isOk) EmeraldPrimary else CrimsonLock)
                        ) {
                            Text(
                                text = "${probeResult.statusLine} • ${probeResult.latencyMs}ms • sha:${probeResult.verifiedSha256.take(10)}",
                                fontFamily = JetBrainsMonoFontFamily,
                                fontSize = 11.sp,
                                color = if (isOk) EmeraldPrimary else CrimsonLock,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                            )
                        }
                    }

                    // Monospace live content viewer
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false)
                            .heightIn(min = 160.dp, max = 300.dp),
                        shape = MaterialTheme.shapes.medium,
                        color = TerminalBg,
                        border = BorderStroke(1.dp, SlateBorder)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .verticalScroll(rememberScrollState())
                                .padding(10.dp)
                        ) {
                            Text(
                                text = selectedPath ?: "preview",
                                fontFamily = JetBrainsMonoFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 11.sp,
                                color = AmberMaint
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = filePreviewText.ifBlank { "(empty file)" },
                                fontFamily = JetBrainsMonoFontFamily,
                                fontSize = 11.sp,
                                lineHeight = 15.sp,
                                color = TextPrimary.takeIf { filePreviewText.isNotBlank() } ?: TextMuted
                            )
                        }
                    }
                }
            }
        }
    }
}
