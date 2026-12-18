package org.fscreen.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import org.fscreen.R
import org.fscreen.cast.CastState
import org.fscreen.data.AppSettings
import org.fscreen.data.AudioSource
import org.fscreen.data.CaptureMode
import org.fscreen.data.Receiver
import org.fscreen.data.StreamFrameRate
import org.fscreen.data.StreamQuality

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
    onRename: (Receiver, String?) -> Unit,
    onCast: (Receiver) -> Unit,
    onStop: () -> Unit,
    onCaptureModeChange: (CaptureMode) -> Unit,
    onAudioSourceChange: (AudioSource) -> Unit,
    onQualityChange: (StreamQuality) -> Unit,
    onFrameRateChange: (StreamFrameRate) -> Unit,
    onCatchUpChange: (Boolean) -> Unit,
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
    var showAbout by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<Receiver?>(null) }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = { Text("FScreen") },
                actions = {
                    IconButton(onClick = { showAbout = true }) {
                        Icon(Icons.Filled.Info, contentDescription = "About")
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (!localNetworkGranted) {
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    shape = MaterialTheme.shapes.medium,
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            "Local network access is off",
                            style = MaterialTheme.typography.titleSmall,
                        )
                        Text(
                            "FScreen needs it to find and reach FCast receivers on your Wi-Fi.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = onRequestLocalNetwork) { Text("Turn on") }
                            TextButton(onClick = onOpenSettings) { Text("Settings") }
                        }
                    }
                }
            }

            if (session != null) {
                ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(session.receiver.label, style = MaterialTheme.typography.titleMedium)
                            Text(
                                "Casting${if (session.audio) " · audio + video" else " · video only"}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        FilledTonalButton(onClick = onStop) { Text("Stop") }
                    }
                }
            }

            Text(
                "Share as",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                SegmentedButton(
                    selected = settings.captureMode == CaptureMode.ENTIRE_SCREEN,
                    onClick = { onCaptureModeChange(CaptureMode.ENTIRE_SCREEN) },
                    shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
                    label = { Text("Entire screen") },
                )
                SegmentedButton(
                    selected = settings.captureMode == CaptureMode.SINGLE_APP,
                    onClick = { onCaptureModeChange(CaptureMode.SINGLE_APP) },
                    shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
                    label = { Text("Single app") },
                )
            }

            Text(
                "Audio",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                SegmentedButton(
                    selected = settings.audioSource == AudioSource.APP_AUDIO,
                    onClick = { onAudioSourceChange(AudioSource.APP_AUDIO) },
                    shape = SegmentedButtonDefaults.itemShape(index = 0, count = 3),
                    label = { Text("App") },
                )
                SegmentedButton(
                    selected = settings.audioSource == AudioSource.MICROPHONE,
                    onClick = { onAudioSourceChange(AudioSource.MICROPHONE) },
                    shape = SegmentedButtonDefaults.itemShape(index = 1, count = 3),
                    label = { Text("Mic") },
                )
                SegmentedButton(
                    selected = settings.audioSource == AudioSource.OFF,
                    onClick = { onAudioSourceChange(AudioSource.OFF) },
                    shape = SegmentedButtonDefaults.itemShape(index = 2, count = 3),
                    label = { Text("Off") },
                )
            }

            Text(
                "Stream",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SettingDropdown(
                    label = "Quality",
                    options = StreamQuality.entries,
                    selected = settings.quality,
                    display = { it.label },
                    onSelect = onQualityChange,
                    modifier = Modifier.weight(1f),
                )
                SettingDropdown(
                    label = "Frame rate",
                    options = StreamFrameRate.entries,
                    selected = settings.frameRate,
                    display = { it.label },
                    onSelect = onFrameRateChange,
                    modifier = Modifier.weight(1f),
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Catch up", style = MaterialTheme.typography.titleSmall)
                    Text(
                        "Drops frames to catch up. Can cause brief glitches on some receivers - turn on only if you prefer lower latency.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(checked = settings.catchUp, onCheckedChange = onCatchUpChange)
            }

            HorizontalDivider()

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "Receivers",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onScan, enabled = !scanning) {
                    Text(if (scanning) "Scanning…" else "Scan")
                }
                TextButton(onClick = { showAdd = true }) { Text("Add") }
            }

            if (scanning) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            } else if (scanMessage != null) {
                Text(
                    scanMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(bottom = 8.dp),
            ) {
                if (rows.isEmpty()) {
                    item {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 32.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_cast),
                                contentDescription = null,
                                modifier = Modifier.size(48.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text("No receivers yet", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "Start the FCast add-on in Kodi, then tap Scan. You can also add an address by hand.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                }
                items(rows, key = { it.first.id }) { (receiver, favorite) ->
                    val isSelected = receiver.id == selected?.id
                    ElevatedCard(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { selectedId = receiver.id },
                        colors = CardDefaults.elevatedCardColors(
                            containerColor = if (isSelected) {
                                MaterialTheme.colorScheme.secondaryContainer
                            } else {
                                MaterialTheme.colorScheme.surfaceContainerHigh
                            }
                        ),
                    ) {
                        ListItem(
                            headlineContent = { Text(receiver.label) },
                            supportingContent = {
                                Text("${receiver.displayAddress} · ${protocolLabel(receiver.protocol)}")
                            },
                            leadingContent = {
                                Icon(
                                    painter = painterResource(R.drawable.ic_cast),
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                )
                            },
                            trailingContent = {
                                Row {
                                    IconButton(onClick = { onToggleFavorite(receiver) }) {
                                        Icon(
                                            Icons.Filled.Favorite,
                                            contentDescription = if (favorite) "Remove favorite" else "Favorite",
                                            tint = if (favorite) {
                                                MaterialTheme.colorScheme.primary
                                            } else {
                                                MaterialTheme.colorScheme.onSurfaceVariant
                                            },
                                        )
                                    }
                                    if (favorite) {
                                        IconButton(onClick = { renameTarget = receiver }) {
                                            Icon(Icons.Filled.Edit, contentDescription = "Rename favorite")
                                        }
                                    }
                                }
                            },
                            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        )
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
                Icon(
                    painter = painterResource(R.drawable.ic_cast),
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(8.dp))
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

    renameTarget?.let { target ->
        var name by remember(target.id, target.customName) {
            mutableStateOf(target.customName ?: "")
        }
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text("Rename favorite") },
            text = {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Name") },
                    placeholder = { Text(target.name) },
                    singleLine = true,
                    supportingText = { Text("Leave empty to use the receiver's name") },
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    onRename(target, name.trim().ifEmpty { null })
                    renameTarget = null
                }) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { renameTarget = null }) { Text("Cancel") }
            },
        )
    }

    if (showAbout) {
        AlertDialog(
            onDismissRequest = { showAbout = false },
            title = { Text("About FScreen") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "An independent community implementation of the FCast protocol. " +
                            "It is not affiliated with FUTO. FCast is a registered trademark of FUTO.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(
                        "Casting is a live video stream, so expect several seconds of latency " +
                            "between the phone and the receiver.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { showAbout = false }) { Text("Close") }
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun <T> SettingDropdown(
    label: String,
    options: List<T>,
    selected: T,
    display: (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
) {
    var expanded by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(
        expanded = expanded,
        onExpandedChange = { expanded = it },
        modifier = modifier,
    ) {
        OutlinedTextField(
            value = display(selected),
            onValueChange = {},
            readOnly = true,
            label = { Text(label) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            modifier = Modifier
                .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable)
                .fillMaxWidth(),
        )
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
        ) {
            options.forEach { option ->
                DropdownMenuItem(
                    text = { Text(display(option)) },
                    onClick = {
                        onSelect(option)
                        expanded = false
                    },
                )
            }
        }
    }
}
