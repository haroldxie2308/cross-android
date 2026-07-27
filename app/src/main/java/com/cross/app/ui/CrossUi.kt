package com.cross.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.HealthAndSafety
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.windowsizeclass.WindowSizeClass
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cross.app.CrossViewModel
import com.cross.app.ble.CrossBleServer
import com.cross.app.health.HealthSnapshot
import com.cross.app.media.MediaState
import com.cross.app.notifications.InstalledNotificationApp
import com.cross.app.notifications.InstalledNotificationAppDiscovery
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Material 3 theme tuned for quiet, high-contrast companion controls. */
@Composable
fun CrossTheme(content: @Composable () -> Unit) {
    val darkTheme = isSystemInDarkTheme()
    val colors = if (darkTheme) {
        androidx.compose.material3.darkColorScheme(
            primary = Color(0xFF9BD0B6),
            secondary = Color(0xFFA8D9C0),
            surface = Color(0xFF101411),
            background = Color(0xFF101411),
        )
    } else {
        androidx.compose.material3.lightColorScheme(
            primary = Color(0xFF356859),
            secondary = Color(0xFF5A8A75),
            surface = Color(0xFFF7F9F7),
        )
    }
    MaterialTheme(colorScheme = colors, content = content)
}

/** Responsive overview: adaptive cards flow into columns on normal and foldable widths. */
@Composable
fun HomeScreen(windowSize: WindowSizeClass, connection: CrossBleServer.Connection, media: MediaState, health: HealthSnapshot, viewModel: CrossViewModel, requestPermissions: () -> Unit, openNotificationRules: () -> Unit, openSettings: () -> Unit) {
    val expanded = windowSize.widthSizeClass == WindowWidthSizeClass.Expanded
    val cards: @Composable () -> Unit = {
        LazyVerticalGrid(columns = GridCells.Adaptive(minSize = 300.dp), contentPadding = PaddingValues(20.dp), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp), modifier = Modifier.fillMaxSize()) {
            item { ConnectionCard(connection, viewModel, requestPermissions) }
            item { NotificationCard(openNotificationRules) }
            item { NowPlayingCard(media) }
            item { HealthCard(health) }
            item { FindDeviceCard(viewModel) }
        }
    }
    if (expanded) {
        Row(Modifier.fillMaxSize()) {
            NavigationRail { NavigationRailItem(selected = true, onClick = {}, icon = { Icon(Icons.Default.Bluetooth, null) }, label = { Text("Overview") }); NavigationRailItem(selected = false, onClick = openSettings, icon = { Icon(Icons.Default.Settings, null) }, label = { Text("Settings") }) }
            Column(Modifier.fillMaxSize()) { TopBar("Cross"); cards() }
        }
    } else {
        Scaffold(topBar = { TopBar("Cross") }, bottomBar = { NavigationBar(windowInsets = WindowInsets.navigationBars) { NavigationBarItem(selected = true, onClick = {}, icon = { Icon(Icons.Default.Bluetooth, null) }, label = { Text("Overview") }); NavigationBarItem(selected = false, onClick = openSettings, icon = { Icon(Icons.Default.Settings, null) }, label = { Text("Settings") }) } }) { padding ->
            Column(Modifier.fillMaxSize().padding(padding)) { cards() }
        }
    }
}

@Composable
@OptIn(ExperimentalMaterial3Api::class)
private fun TopBar(title: String) { TopAppBar(title = { Text(title, fontWeight = FontWeight.SemiBold) }) }

@Composable
private fun ConnectionCard(connection: CrossBleServer.Connection, viewModel: CrossViewModel, requestPermissions: () -> Unit) {
    val active = connection.status == CrossBleServer.Status.CONNECTED
    Card(colors = CardDefaults.cardColors(containerColor = if (active) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant)) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(Icons.Default.Bluetooth, "Bluetooth", tint = MaterialTheme.colorScheme.primary)
            Text("Apple Watch connection", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(connectionLabel(connection))
            connection.address?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (connection.status == CrossBleServer.Status.STOPPED || connection.status == CrossBleServer.Status.ERROR) Button(onClick = requestPermissions) { Text("Start BLE") } else OutlinedButton(onClick = viewModel::stopBle) { Text("Stop") }
                if (connection.status == CrossBleServer.Status.ADVERTISING) Text("Advertising Cross service", style = MaterialTheme.typography.labelMedium, modifier = Modifier.align(Alignment.CenterVertically))
            }
        }
    }
}

private fun connectionLabel(value: CrossBleServer.Connection): String = when (value.status) {
    CrossBleServer.Status.CONNECTED -> "Connected to ${value.deviceName ?: "Apple Watch"}"
    CrossBleServer.Status.ADVERTISING -> value.detail ?: "Ready for a watch"
    CrossBleServer.Status.STARTING -> "Starting Bluetooth transport…"
    CrossBleServer.Status.ERROR -> value.detail ?: "Bluetooth needs attention"
    CrossBleServer.Status.STOPPED -> "Transport is off"
}

@Composable
private fun NotificationCard(openNotificationRules: () -> Unit) {
    Card { Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) { Icon(Icons.Default.Notifications, "Notifications", tint = MaterialTheme.colorScheme.primary); Text("Notification rules", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold); Text("Choose which installed apps can forward notifications and actions to your watch."); Button(onClick = openNotificationRules) { Text("Manage notification rules") } } }
}

@Composable
private fun NowPlayingCard(media: MediaState) {
    Card {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Default.MusicNote, "Now playing", tint = MaterialTheme.colorScheme.primary)
            Text("Phone media status", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(media.title, fontWeight = FontWeight.SemiBold)
            Text(media.artist.ifBlank { media.packageName ?: "No active media session" }, style = MaterialTheme.typography.bodySmall)
            Text(if (media.isPlaying) "Playing on phone" else "Paused on phone", style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
private fun HealthCard(snapshot: HealthSnapshot) {
    Card {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Default.HealthAndSafety, "Health", tint = MaterialTheme.colorScheme.primary)
            Text("Health summary", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text("${snapshot.steps} steps  •  ${snapshot.heartRate?.let { "$it bpm" } ?: "No heart rate"}")
            Text("Sleep ${snapshot.sleepMinutes / 60}h ${snapshot.sleepMinutes % 60}m  •  ${snapshot.activeEnergyKcal?.let { "%.0f kcal".format(it) } ?: "No energy"}", style = MaterialTheme.typography.bodySmall)
            healthMetricLine(snapshot)?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            sleepStageLine(snapshot)?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            snapshot.exerciseMinutes?.let { Text("Exercise $it min", style = MaterialTheme.typography.bodySmall) }
            Text(snapshot.measuredAtMs?.let { "Last synced from ${snapshot.source} • ${formatHealthTimestamp(it)}" } ?: "Waiting for Apple Watch health sync", style = MaterialTheme.typography.labelSmall)
        }
    }
}

private fun healthMetricLine(snapshot: HealthSnapshot): String? = buildList {
    snapshot.restingHeartRateBpm?.let { add("Resting $it bpm") }
    snapshot.heartRateVariabilityMs?.let { add("HRV ${formatCompact(it)} ms") }
    snapshot.respiratoryRateBpm?.let { add("Resp ${formatCompact(it)}/min") }
    snapshot.oxygenSaturationPercent?.let { add("O₂ ${formatCompact(it)}%") }
    snapshot.distanceMeters?.let { add("Distance ${formatDistance(it)}") }
    snapshot.flightsClimbed?.let { add("Flights ${formatCompact(it)}") }
}.takeIf { it.isNotEmpty() }?.joinToString("  •  ")

private fun sleepStageLine(snapshot: HealthSnapshot): String? = buildList {
    snapshot.sleepAwakeMinutes?.let { add("Awake ${it}m") }
    snapshot.sleepCoreMinutes?.let { add("Core ${it}m") }
    snapshot.sleepDeepMinutes?.let { add("Deep ${it}m") }
    snapshot.sleepRemMinutes?.let { add("REM ${it}m") }
}.takeIf { it.isNotEmpty() }?.joinToString("  •  ")

private fun formatCompact(value: Double): String = if (value % 1.0 == 0.0) "%.0f".format(value) else "%.1f".format(value)

private fun formatDistance(meters: Double): String = if (meters >= 1_000.0) "%.1f km".format(meters / 1_000.0) else "${formatCompact(meters)} m"

private fun formatHealthTimestamp(measuredAtMs: Long): String = runCatching {
    DateTimeFormatter.ofPattern("MMM d, h:mm a", Locale.getDefault()).format(
        Instant.ofEpochMilli(measuredAtMs).atZone(ZoneId.systemDefault()),
    )
}.getOrDefault("just now")

@Composable
private fun FindDeviceCard(viewModel: CrossViewModel) {
    Card { Column(Modifier.padding(18.dp)) { Button(onClick = viewModel::sendFindDevice) { Text("Find watch") } } }
}

/** Settings route for platform permissions and special access only. */
@Composable
@OptIn(ExperimentalMaterial3Api::class)
fun SettingsScreen(windowSize: WindowSizeClass, viewModel: CrossViewModel, requestPermissions: () -> Unit, requestHealthConnectPermissions: () -> Unit, openOverview: () -> Unit) {
    val expanded = windowSize.widthSizeClass == WindowWidthSizeClass.Expanded
    val settingsContent: @Composable (PaddingValues) -> Unit = { padding ->
        LazyColumn(contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp), modifier = Modifier.fillMaxSize().padding(padding)) {
            item { Text("Permissions", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold) }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = requestPermissions) { Text("Request Bluetooth") }
                    OutlinedButton(onClick = { viewModel.openNotificationAccess(viewModel.runtime.appContext) }) { Text("Notification access") }
                    OutlinedButton(onClick = requestHealthConnectPermissions) { Text("Health data access") }
                }
            }
        }
    }
    if (expanded) {
        Row(Modifier.fillMaxSize()) {
            NavigationRail {
                NavigationRailItem(selected = false, onClick = openOverview, icon = { Icon(Icons.Default.Bluetooth, null) }, label = { Text("Overview") })
                NavigationRailItem(selected = true, onClick = {}, icon = { Icon(Icons.Default.Settings, null) }, label = { Text("Settings") })
            }
            Column(Modifier.fillMaxSize()) {
                TopBar("Settings")
                settingsContent(PaddingValues())
            }
        }
    } else {
        Scaffold(topBar = { TopBar("Settings") }, bottomBar = {
            NavigationBar(windowInsets = WindowInsets.navigationBars) {
                NavigationBarItem(selected = false, onClick = openOverview, icon = { Icon(Icons.Default.Bluetooth, null) }, label = { Text("Overview") })
                NavigationBarItem(selected = true, onClick = {}, icon = { Icon(Icons.Default.Settings, null) }, label = { Text("Settings") })
            }
        }) { padding -> settingsContent(padding) }
    }
}

/** Overview-owned destination for per-package notification forwarding rules. */
@Composable
@OptIn(ExperimentalMaterial3Api::class)
fun NotificationRulesScreen(viewModel: CrossViewModel, onBack: () -> Unit) {
    val rules by viewModel.runtime.rules.rules.collectAsStateWithLifecycle()
    val installedApps = remember(viewModel.runtime.appContext) {
        InstalledNotificationAppDiscovery.discover(viewModel.runtime.appContext)
    }
    val savedPackages = rules.map { it.packageName }.toSet()
    val discoveredPackages = installedApps.map { it.packageName }.toSet()
    val savedOnly = rules.filter { it.packageName !in discoveredPackages }
    Scaffold(topBar = { TopAppBar(title = { Text("Notification rules") }, navigationIcon = { IconButton(onClick = onBack) { Text("‹") } }) }) { padding ->
        LazyColumn(contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp), modifier = Modifier.fillMaxSize().padding(padding)) {
            item { Text("Installed apps", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold) }
            item { Text("${installedApps.size} apps discovered. New apps are allowed by default until you block them.", style = MaterialTheme.typography.bodySmall) }
            items(installedApps, key = { it.packageName }) { app ->
                NotificationRuleRow(app.label, app.packageName, rules.firstOrNull { it.packageName == app.packageName }?.allowed ?: true, viewModel)
            }
            if (savedOnly.isNotEmpty()) {
                item { HorizontalDivider() }
                item { Text("Saved rules for unavailable apps", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold) }
                items(savedOnly, key = { it.packageName }) { rule ->
                    NotificationRuleRow(rule.packageName, rule.packageName, rule.allowed, viewModel)
                }
            }
            if (installedApps.isEmpty() && savedPackages.isEmpty()) {
                item { Text("No launchable installed apps were found.", style = MaterialTheme.typography.bodySmall) }
            }
        }
    }
}

@Composable
private fun NotificationRuleRow(label: String, packageName: String, allowed: Boolean, viewModel: CrossViewModel) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label)
            Text(packageName, style = MaterialTheme.typography.bodySmall)
        }
        Switch(checked = allowed, onCheckedChange = { viewModel.runtime.rules.setAllowed(packageName, it) })
    }
}
