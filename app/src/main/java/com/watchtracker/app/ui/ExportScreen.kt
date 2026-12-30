package com.watchtracker.app.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.watchtracker.app.ui.theme.*
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun ExportDialog(vm: AppViewModel) {
    val running by vm.exportRunning.collectAsState()
    val result by vm.exportResult.collectAsState()
    val error by vm.exportError.collectAsState()

    val autoEnabled by vm.autoExportEnabled.collectAsState()
    val autoFolderName by vm.autoExportFolderName.collectAsState()
    val lastAutoExportAt by vm.lastAutoExportAt.collectAsState()

    val defaultFilename = "watchtracker-export-${SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())}.zip"

    val pickSaveLocation = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip")
    ) { uri: Uri? ->
        if (uri != null) vm.exportToUri(uri)
    }
    val pickAutoFolder = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri: Uri? ->
        if (uri != null) vm.setAutoExportFolder(uri)
    }
    var pickerUnavailableError by remember { mutableStateOf<String?>(null) }

    fun launchSavePicker() {
        try {
            pickerUnavailableError = null
            pickSaveLocation.launch(defaultFilename)
        } catch (_: android.content.ActivityNotFoundException) {
            pickerUnavailableError = "No file picker available on this device"
        }
    }

    fun launchFolderPicker() {
        try {
            pickerUnavailableError = null
            pickAutoFolder.launch(null)
        } catch (_: android.content.ActivityNotFoundException) {
            pickerUnavailableError = "No folder picker available on this device"
        }
    }

    Dialog(
        onDismissRequest = { if (!running) vm.closeExportDialog() },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(modifier = Modifier.fillMaxSize(), color = Background) {
            Column(Modifier.fillMaxSize()) {
                // Header
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 8.dp, top = 14.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "Library Vault Export", color = TextPrimary, fontSize = 20.sp,
                        fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = { if (!running) vm.closeExportDialog() }) {
                        Icon(Icons.Filled.Close, contentDescription = "Close", tint = TextSecondary)
                    }
                }

                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(18.dp)
                ) {
                    // Manual Export Card
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(RadiusMd))
                            .background(Panel)
                            .border(1.dp, Line, RoundedCornerShape(RadiusMd))
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(CircleShape)
                                    .background(AccentGradientSubtle)
                                    .border(0.5.dp, AccentPrimary.copy(alpha = 0.3f), CircleShape),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(Icons.Filled.Archive, contentDescription = null, tint = AccentPrimary, modifier = Modifier.size(18.dp))
                            }
                            Column {
                                Text("FULL LIBRARY VAULT EXPORT", color = TextTertiary, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.8.sp)
                                Text("On-demand ZIP backup", color = TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }

                        Text(
                            text = "Save every show and movie in your library to an offline .zip on your device. Formatted compatible with TV Time's export for seamless restoration or migration.",
                            color = TextSecondary, fontSize = 13.sp, lineHeight = 19.sp
                        )

                        if (result == null && !running) {
                            Button(
                                onClick = { launchSavePicker() },
                                modifier = Modifier.fillMaxWidth().height(46.dp),
                                shape = RoundedCornerShape(RadiusFull),
                                colors = ButtonDefaults.buttonColors(containerColor = AccentPrimary, contentColor = Background)
                            ) {
                                Icon(Icons.Filled.FileDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("Choose Save Location (.zip)", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                            }
                        }

                        if (running) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(RadiusSm))
                                    .background(PanelRaised)
                                    .padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                CircularProgressIndicator(color = AccentPrimary, modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                                Text("Generating vault backup archive…", color = TextPrimary, fontSize = 13.sp)
                            }
                        }

                        val activeError = error ?: pickerUnavailableError
                        activeError?.let { err ->
                            Text(err, color = ErrorRed, fontSize = 13.sp)
                            OutlinedButton(
                                onClick = { launchSavePicker() },
                                shape = RoundedCornerShape(RadiusFull)
                            ) {
                                Text("Try again")
                            }
                        }

                        val r = result
                        if (r != null) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(RadiusSm))
                                    .background(PanelRaised)
                                    .padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = Completed, modifier = Modifier.size(16.dp))
                                    Text("Export Complete", color = Completed, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                                }
                                ExportStatRow("Shows exported", r.showsExported.toString())
                                ExportStatRow("Episodes exported", r.episodesExported.toString())
                                ExportStatRow("Movies exported", r.moviesExported.toString())
                                if (r.moviesSkipped > 0) {
                                    ExportStatRow("Movies skipped (dropped)", r.moviesSkipped.toString())
                                }
                            }
                            OutlinedButton(
                                onClick = { launchSavePicker() },
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(RadiusFull),
                                border = BorderStroke(1.dp, Line)
                            ) {
                                Text("Export again", color = TextSecondary)
                            }
                        }
                    }

                    // Automatic Background Export Card
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(RadiusMd))
                            .background(Panel)
                            .border(1.dp, Line, RoundedCornerShape(RadiusMd))
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(CircleShape)
                                    .background(AccentGradientSubtle)
                                    .border(0.5.dp, AccentPrimary.copy(alpha = 0.3f), CircleShape),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(Icons.Filled.Folder, contentDescription = null, tint = AccentPrimary, modifier = Modifier.size(18.dp))
                            }
                            Column {
                                Text("AUTOMATIC WEEKLY VAULT", color = TextTertiary, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.8.sp)
                                Text("Scheduled Local Backups", color = TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }

                        Text(
                            text = "Select a designated storage folder once. WatchTracker will write a fresh backup archive automatically about once a week.",
                            color = TextSecondary, fontSize = 13.sp, lineHeight = 19.sp
                        )

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(RadiusSm))
                                .background(PanelRaised)
                                .border(1.dp, Line, RoundedCornerShape(RadiusSm))
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    autoFolderName ?: "No folder selected",
                                    color = TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium
                                )
                                Text(
                                    when {
                                        autoFolderName == null -> "Choose folder to activate"
                                        lastAutoExportAt == 0L -> "Runs automatically weekly"
                                        else -> "Last backup: ${formatLastExport(lastAutoExportAt)}"
                                    },
                                    color = TextTertiary, fontSize = 12.sp
                                )
                            }
                            Switch(
                                checked = autoEnabled,
                                onCheckedChange = { checked ->
                                    if (checked && autoFolderName == null) {
                                        launchFolderPicker()
                                    } else {
                                        vm.setAutoExportEnabled(checked)
                                    }
                                },
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = AccentPrimary,
                                    checkedTrackColor = AccentPrimary.copy(alpha = 0.35f)
                                )
                            )
                        }

                        OutlinedButton(
                            onClick = { launchFolderPicker() },
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(RadiusFull),
                            border = BorderStroke(1.dp, Line)
                        ) {
                            Text(if (autoFolderName == null) "Select folder" else "Change folder", color = TextSecondary)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ExportStatRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, color = TextTertiary, fontSize = 12.sp)
        Text(value, color = TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
    }
}

private fun formatLastExport(epochMillis: Long): String =
    SimpleDateFormat("MMM d, h:mm a", Locale.getDefault()).format(Date(epochMillis))
