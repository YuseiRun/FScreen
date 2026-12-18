package org.fscreen.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.fscreen.cast.CastState
import org.fscreen.data.AppSettings
import org.fscreen.data.AudioSource
import org.fscreen.data.CaptureMode
import org.fscreen.data.Receiver

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    settings: AppSettings,
    discovered: List<Receiver>,
    scanning: Boolean,
    scanMessage: String?,
    onScan: () -> Unit,
    localNetworkGranted: Boolean,
    onRequestLocalNetwork: () -> Unit,
    onOpenSettings: () -> Unit,
    session: CastState.Session?,
    error: String?,
    onDismissError: () -> Unit,
    onToggleFavorite: (Receiver) -> Unit,
    onCast: (Receiver) -> Unit,
    onStop: () -> Unit,
    onCaptureModeChange: (CaptureMode) -> Unit,
    onAudioSourceChange: (AudioSource) -> Unit,
    onAddReceiver: (Receiver) -> Unit,
) {
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(error) {
        if (error != null) {
            snackbar.showSnackbar(error)
            onDismissError()
        }
    }

    val rows = remember(settings.favorites, settings.recent, discovered) {
        val favoriteIds = settings.favorites.map { it.id }.toSet()
        val merged = LinkedHashMap<String, Receiver>()
        settings.favorites.forEach { merged[it.id] = it }
        discovered.forEach { merged[it.id] = it }
        settings.recent?.let { if (!merged.containsKey(it.id)) merged[it.id] = it }
        merged.values
            .map { it to favoriteIds.contains(it.id) }
            .sortedWith(
                compareByDescending<Pair<Receiver, Boolean>> { it.second }
                    .thenBy { it.first.label.lowercase() }
            )
    }

    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    val selected = rows.firstOrNull { it.first.id == selectedId }?.first
        ?: rows.firstOrNull { it.first.id == settings.recent?.id }?.first
        ?: rows.firstOrNull()?.first

    var showAdd by remember { mutableStateOf(false) }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = { TopAppBar(title = { Text("FScreen") }) },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (!localNetworkGranted) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer
                    ),
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            "Local network access is off",
                            style = MaterialTheme.typography.titleSmall,
                        )
                        Text(
                            "FScreen needs it to find and reach FCast receivers on your Wi-Fi.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = onRequestLocalNetwork) { Text("Turn on") }
                            TextButton(onClick = onOpenSettings) { Text("Settings") }
                        }
                    }
                }
            }

            if (session != null) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer
                    ),
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(session.receiver.label, style = MaterialTheme.typography.titleMedium)
                            Text(
                                "Casting${if (session.audio) " · audio" else " · video only"}",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        OutlinedButton(onClick = onStop) { Text("Stop") }
                    }
                }
            }

            Text("Share as", style = MaterialTheme.typography.labelLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = settings.captureMode == CaptureMode.ENTIRE_SCREEN,
                    onClick = { onCaptureModeChange(CaptureMode.ENTIRE_SCREEN) },
                    label = { Text("Entire screen") },
                )
                FilterChip(
                    selected = settings.captureMode == CaptureMode.SINGLE_APP,
                    onClick = { onCaptureModeChange(CaptureMode.SINGLE_APP) },
                    label = { Text("Single app") },
                )
            }

            Text("Audio", style = MaterialTheme.typography.labelLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = settings.audioSource == AudioSource.APP_AUDIO,
                    onClick = { onAudioSourceChange(AudioSource.APP_AUDIO) },
                    label = { Text("App audio") },
                )
                FilterChip(
                    selected = settings.audioSource == AudioSource.MICROPHONE,
                    onClick = { onAudioSourceChange(AudioSource.MICROPHONE) },
                    label = { Text("Mic") },
                )
                FilterChip(
                    selected = settings.audioSource == AudioSource.OFF,
                    onClick = { onAudioSourceChange(AudioSource.OFF) },
                    label = { Text("Off") },
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "Receivers",
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onScan, enabled = !scanning) {
                    Text(if (scanning) "Scanning…" else "Scan")
                }
                TextButton(onClick = { showAdd = true }) { Text("Add") }
            }

            if (scanMessage != null) {
                Text(
                    scanMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (rows.isEmpty()) {
                    item {
                        Text(
                            "No receivers yet. Make sure the Kodi FCast add-on is running, or add its address.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                items(rows, key = { it.first.id }) { (receiver, favorite) ->
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { selectedId = receiver.id },
                        colors = CardDefaults.cardColors(
                            containerColor = if (receiver.id == selected?.id) {
                                MaterialTheme.colorScheme.primaryContainer
                            } else {
                                MaterialTheme.colorScheme.surface
                            }
                        ),
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(receiver.label, style = MaterialTheme.typography.titleMedium)
                                Text(
                                    "${receiver.displayAddress} · ${protocolLabel(receiver.protocol)}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            IconButton(onClick = { onToggleFavorite(receiver) }) {
                                Icon(
                                    Icons.Filled.Star,
                                    contentDescription = if (favorite) "Remove favorite" else "Favorite",
                                    tint = if (favorite) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                )
                            }
                        }
                    }
                }
            }

            Button(
                onClick = { selected?.let(onCast) },
                enabled = session == null && selected != null,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 16.dp),
            ) {
                Text(selected?.let { "Cast to ${it.label}" } ?: "Cast")
            }
        }
    }

    if (showAdd) {
        var address by remember { mutableStateOf("") }
        var name by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showAdd = false },
            title = { Text("Add receiver") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = address,
                        onValueChange = { address = it },
                        label = { Text("IP address") },
                        singleLine = true,
                    )
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text("Name (optional)") },
                        singleLine = true,
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val host = address.trim()
                        if (host.isNotEmpty()) {
                            val label = name.trim().ifBlank { host }
                            onAddReceiver(
                                Receiver(
                                    id = Receiver.idFor(label, host, null),
                                    name = label,
                                    address = host,
                                    protocol = 0,
                                    manual = true,
                                )
                            )
                            showAdd = false
                        }
                    }
                ) { Text("Add") }
            },
            dismissButton = {
                TextButton(onClick = { showAdd = false }) { Text("Cancel") }
            },
        )
    }
}

private fun protocolLabel(protocol: Int): String = when {
    protocol >= 4 -> "FCast v$protocol · live stream"
    protocol == 3 -> "FCast v3 · live stream"
    protocol > 0 -> "FCast v$protocol"
    else -> "FCast"
}
