package com.watchtracker.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.watchtracker.app.ui.components.AmbientGlow
import com.watchtracker.app.ui.theme.*

@Composable
fun ApiKeySetupScreen(onSave: (String, String?) -> Unit) {
    var key by remember { mutableStateOf("") }
    var tmdbKey by remember { mutableStateOf("") }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Background)
    ) {
        AmbientGlow()

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp)
                .verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            // Emblem Badge
            Box(
                modifier = Modifier
                    .size(60.dp)
                    .clip(CircleShape)
                    .background(AccentGradientSubtle)
                    .border(1.dp, AccentPrimary.copy(alpha = 0.4f), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Text("🎬", fontSize = 28.sp)
            }

            Spacer(Modifier.height(14.dp))

            Text("Show Time", color = TextPrimary, fontSize = 28.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.5).sp)

            Spacer(Modifier.height(6.dp))

            Text(
                text = "Connect to TheTVDB to search, track, and sync your favorite shows and films entirely on-device.",
                color = TextSecondary,
                fontSize = 13.sp,
                textAlign = TextAlign.Center,
                lineHeight = 19.sp,
                modifier = Modifier.padding(horizontal = 16.dp)
            )

            Spacer(Modifier.height(24.dp))

            // Form Card
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(RadiusLg))
                    .background(Panel)
                    .border(1.dp, Line, RoundedCornerShape(RadiusLg))
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("TVDB API KEY (REQUIRED)", color = TextTertiary, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.8.sp)
                    Text(
                        "Free API key from thetvdb.com/api-information",
                        color = AccentPrimary,
                        fontSize = 12.sp
                    )
                }

                OutlinedTextField(
                    value = key,
                    onValueChange = { key = it },
                    placeholder = { Text("Paste TVDB API key", color = TextTertiary, fontSize = 13.sp) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(RadiusSm),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary,
                        focusedBorderColor = AccentPrimary,
                        unfocusedBorderColor = Line,
                        focusedContainerColor = PanelRaised,
                        unfocusedContainerColor = PanelRaised,
                        cursorColor = AccentPrimary
                    )
                )

                HorizontalDivider(color = Line, thickness = 0.5.dp)

                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("TMDB API KEY (OPTIONAL)", color = TextTertiary, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.8.sp)
                    Text(
                        "Provides streaming provider availability and backup search from themoviedb.org",
                        color = TextSecondary,
                        fontSize = 11.sp,
                        lineHeight = 16.sp
                    )
                }

                OutlinedTextField(
                    value = tmdbKey,
                    onValueChange = { tmdbKey = it },
                    placeholder = { Text("Paste TMDB API key or Read Access Token (optional)", color = TextTertiary, fontSize = 13.sp) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(RadiusSm),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary,
                        focusedBorderColor = AccentPrimary,
                        unfocusedBorderColor = Line,
                        focusedContainerColor = PanelRaised,
                        unfocusedContainerColor = PanelRaised,
                        cursorColor = AccentPrimary
                    )
                )

                Spacer(Modifier.height(4.dp))

                Button(
                    onClick = { if (key.isNotBlank()) onSave(key.trim(), tmdbKey.trim().takeIf { it.isNotBlank() }) },
                    enabled = key.isNotBlank(),
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                    shape = RoundedCornerShape(RadiusFull),
                    colors = ButtonDefaults.buttonColors(containerColor = AccentPrimary, contentColor = Background)
                ) {
                    Text("Get Started", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                }
            }

            Spacer(Modifier.height(16.dp))

            Text(
                text = "Your API keys and library are stored exclusively on this device.",
                color = TextTertiary,
                fontSize = 11.sp,
                textAlign = TextAlign.Center
            )
        }
    }
}
