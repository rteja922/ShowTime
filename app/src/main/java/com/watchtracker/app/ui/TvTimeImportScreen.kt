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
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FileUpload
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

@Composable
fun TvTimeImportDialog(vm: AppViewModel) {
    val running by vm.importRunning.collectAsState()
    val progress by vm.importProgress.collectAsState()
    val result by vm.importResult.collectAsState()
    val error by vm.importError.collectAsState()

    val pickFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) vm.importTvTimeFile(uri)
    }
    var pickerUnavailableError by remember { mutableStateOf<String?>(null) }

    fun launchFilePicker() {
        try {
            pickerUnavailableError = null
            pickFile.launch(arrayOf("*/*"))
        } catch (_: android.content.ActivityNotFoundException) {
            pickerUnavailableError = "No file picker available on this device"
        }
    }

    Dialog(
        onDismissRequest = { if (!running) vm.closeTvTimeImport() },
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
                        "Import from TV Time", color = TextPrimary, fontSize = 20.sp,
                        fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = { if (!running) vm.closeTvTimeImport() }) {
                        Icon(Icons.Filled.Close, contentDescription = "Close", tint = TextSecondary)
                    }
                }

                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    if (result == null && !running) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(RadiusMd))
                                .background(Panel)
                                .border(1.dp, Line, RoundedCornerShape(RadiusMd))
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            Text(
                                "IMPORT WATCH HISTORY",
                                color = TextTertiary,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 0.8.sp
                            )
                            Text(
                                text = "Bring in your watch history from TV Time. Request an official export archive in TV Time (Settings → Export Data), then select the resulting .zip file below. Media titles are resolved directly against TheTVDB.",
                                color = TextSecondary, fontSize = 13.sp, lineHeight = 19.sp
                            )
                            Button(
                                onClick = { launchFilePicker() },
                                modifier = Modifier.fillMaxWidth().height(46.dp),
                                shape = RoundedCornerShape(RadiusFull),
                                colors = ButtonDefaults.buttonColors(containerColor = AccentPrimary, contentColor = Background)
                            ) {
                                Icon(Icons.Filled.FileUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("Select TV Time Export (.zip)", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                            }
                        }
                    }

                    if (running) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(RadiusMd))
                                .background(Panel)
                                .border(1.dp, Line, RoundedCornerShape(RadiusMd))
                                .padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            CircularProgressIndicator(color = AccentPrimary, strokeWidth = 3.dp)
                            Spacer(Modifier.height(16.dp))
                            Text(
                                progress.ifBlank { "Importing records…" }, color = TextPrimary, fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                "Matching titles and importing episode checkpoints. Please keep this screen open.",
                                color = TextTertiary, fontSize = 12.sp, textAlign = TextAlign.Center
                            )
                        }
                    }

                    val activeError = error ?: pickerUnavailableError
                    activeError?.let { err ->
                        Text(err, color = ErrorRed, fontSize = 13.sp)
                        OutlinedButton(
                            onClick = { launchFilePicker() },
                            shape = RoundedCornerShape(RadiusFull)
                        ) {
                            Text("Try another file")
                        }
                    }

                    val r = result
                    if (r != null) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(RadiusMd))
                                .background(Panel)
                                .border(1.dp, Line, RoundedCornerShape(RadiusMd))
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = Completed, modifier = Modifier.size(18.dp))
                                Text("Import Finished Successfully", color = Completed, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                            }
                            Spacer(Modifier.height(2.dp))
                            ImportStatRow("Shows added", r.showsAdded.toString())
                            ImportStatRow("Episodes marked watched", r.episodesMarkedWatched.toString())
                            ImportStatRow("Movies added & marked watched", r.moviesAdded.toString())
                            if (r.episodesSkipped > 0) ImportStatRow("Episodes unmatched", r.episodesSkipped.toString())
                            if (r.moviesSkipped > 0) ImportStatRow("Movies unmatched", r.moviesSkipped.toString())
                            if (r.rowsUnrecognized > 0) ImportStatRow("Rows unrecognized", r.rowsUnrecognized.toString())

                            if (r.warnings.isNotEmpty()) {
                                Spacer(Modifier.height(4.dp))
                                Text("Details & Warnings", color = TextTertiary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(RadiusSm))
                                        .background(PanelRaised)
                                        .padding(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    r.warnings.forEach { w -> Text(w, color = TextTertiary, fontSize = 11.sp) }
                                }
                            }

                            Spacer(Modifier.height(10.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                OutlinedButton(
                                    onClick = { launchFilePicker() },
                                    modifier = Modifier.weight(1f),
                                    shape = RoundedCornerShape(RadiusFull),
                                    border = BorderStroke(1.dp, Line)
                                ) {
                                    Text("Import Another", color = TextSecondary)
                                }
                                Button(
                                    onClick = { vm.closeTvTimeImport() },
                                    modifier = Modifier.weight(1f),
                                    shape = RoundedCornerShape(RadiusFull),
                                    colors = ButtonDefaults.buttonColors(containerColor = AccentPrimary, contentColor = Background)
                                ) {
                                    Text("Done", fontWeight = FontWeight.Bold)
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
private fun ImportStatRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(RadiusSm))
            .background(PanelRaised)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, color = TextSecondary, fontSize = 12.sp)
        Text(value, color = TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
    }
}
