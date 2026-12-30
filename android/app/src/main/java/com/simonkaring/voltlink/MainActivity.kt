package com.simonkaring.voltlink

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Insights
import androidx.compose.material.icons.filled.Route
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.simonkaring.voltlink.core.shortcuts.AppCommand
import com.simonkaring.voltlink.core.shortcuts.AppShortcuts
import com.simonkaring.voltlink.services.DtcScannerService
import com.simonkaring.voltlink.services.VehicleDataManager
import com.simonkaring.voltlink.ui.UnitPrefs
import com.simonkaring.voltlink.ui.dashboard.DashboardScreen
import com.simonkaring.voltlink.ui.dashboard.DemoControlsSheet
import com.simonkaring.voltlink.ui.dashboard.HudScreen
import com.simonkaring.voltlink.ui.diagnostics.DiagnosticsScreen
import com.simonkaring.voltlink.ui.settings.SettingsScreen
import com.simonkaring.voltlink.ui.theme.Theme
import com.simonkaring.voltlink.ui.theme.VoltLinkTheme

class MainActivity : ComponentActivity() {
    /** Shortcut/assistant action waiting for the composition to start handling it. */
    private var pendingCommand by mutableStateOf<AppCommand?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null && intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0) {
            pendingCommand = commandFor(intent)
        }
        val app = application as VoltLinkApplication
        setContent {
            VoltLinkTheme {
                VoltLinkRoot(
                    vehicleData = app.vehicleData,
                    scanner = app.dtcScanner,
                    tripTracker = app.tripTracker,
                    chargingTracker = app.chargingTracker,
                    historyStore = app.historyStore,
                    serviceReminder = app.serviceReminder,
                    command = pendingCommand,
                    onCommandHandled = { pendingCommand = null },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        pendingCommand = commandFor(intent)
    }

    private fun commandFor(intent: Intent?): AppCommand? = when (intent?.action) {
        AppShortcuts.ACTION_START_TRIP -> AppCommand.START_TRIP
        AppShortcuts.ACTION_STOP_TRIP -> AppCommand.STOP_TRIP
        AppShortcuts.ACTION_SCAN_DTCS -> AppCommand.SCAN_DTCS
        AppShortcuts.ACTION_OPEN_CHARGING -> AppCommand.OPEN_CHARGING
        else -> null
    }
}

private enum class Tab(@StringRes val label: Int, val icon: ImageVector) {
    TELEMETRY(R.string.tab_telemetry, Icons.Filled.Insights),
    LOG(R.string.tab_log, Icons.Filled.Route),
    CHARGING(R.string.tab_charging, Icons.Filled.Bolt),
    DIAGNOSTICS(R.string.tab_diagnostics, Icons.Filled.Build),
    SETTINGS(R.string.tab_settings, Icons.Filled.Settings),
}

@Composable
private fun VoltLinkRoot(
    vehicleData: VehicleDataManager,
    scanner: DtcScannerService,
    tripTracker: com.simonkaring.voltlink.services.TripTracker,
    chargingTracker: com.simonkaring.voltlink.services.ChargingTracker,
    historyStore: com.simonkaring.voltlink.data.HistoryStore,
    serviceReminder: com.simonkaring.voltlink.core.vehicles.ServiceReminderMonitor,
    command: AppCommand?,
    onCommandHandled: () -> Unit,
) {
    var tab by remember { mutableStateOf(Tab.TELEMETRY) }
    var showDemoSheet by remember { mutableStateOf(false) }
    var showHud by remember { mutableStateOf(false) }
    val settings = vehicleData.settings
    val distance by settings.distanceUnit.collectAsStateWithLifecycle()
    val temperature by settings.temperatureUnit.collectAsStateWithLifecycle()
    val power by settings.powerUnit.collectAsStateWithLifecycle()
    val units = UnitPrefs(distance, temperature, power)

    BluetoothPermissionGate()

    // Launcher shortcuts and assistant intents arrive as commands, never as deep links.
    LaunchedEffect(command) {
        if (command == AppCommand.OPEN_CHARGING) {
            tab = Tab.CHARGING
            onCommandHandled()
        }
    }

    command?.takeUnless { it == AppCommand.OPEN_CHARGING }?.let { requested ->
        val title = when (requested) {
            AppCommand.START_TRIP -> R.string.external_start_trip_title
            AppCommand.STOP_TRIP -> R.string.external_stop_trip_title
            else -> R.string.external_scan_title
        }
        AlertDialog(
            onDismissRequest = onCommandHandled,
            title = { Text(stringResource(title)) },
            text = { Text(stringResource(R.string.external_action_message)) },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = {
                    when (requested) {
                        AppCommand.START_TRIP -> if (!tripTracker.state.value.isRecording) {
                            tripTracker.start(vehicleData.telemetry.value.stateOfChargePct, vehicleData.vehicleDisplayName)
                        }
                        AppCommand.STOP_TRIP -> if (tripTracker.state.value.isRecording) {
                            tripTracker.stop(vehicleData.telemetry.value.stateOfChargePct)
                        }
                        AppCommand.SCAN_DTCS -> scanner.scan()
                        else -> Unit
                    }
                    tab = if (requested == AppCommand.SCAN_DTCS) Tab.DIAGNOSTICS else Tab.LOG
                    onCommandHandled()
                }) { Text(stringResource(R.string.confirm_external_action)) }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = onCommandHandled) { Text(stringResource(R.string.charging_cancel)) }
            },
        )
    }

    if (showHud) {
        HudScreen(manager = vehicleData, units = units) { showHud = false }
        return
    }

    Scaffold(
        containerColor = Theme.backgroundDark,
        bottomBar = {
            NavigationBar(containerColor = Theme.cardBackground) {
                Tab.entries.forEach { entry ->
                    NavigationBarItem(
                        selected = tab == entry,
                        onClick = { tab = entry },
                        icon = { Icon(entry.icon, contentDescription = stringResource(entry.label)) },
                        // One line, never wrapped: at a raised system font scale (1.15 on many
                        // phones) "Diagnostics" would otherwise break as "Diagnostic / s" and
                        // grow the bar.
                        label = {
                            Text(
                                stringResource(entry.label),
                                fontSize = 10.sp,
                                fontWeight = if (tab == entry) FontWeight.SemiBold else FontWeight.Normal,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        // Unselected labels stay close to the background so the accent pill,
                        // not five bright labels, is what marks the current tab.
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = Theme.onAccent,
                            selectedTextColor = Theme.electricCyan,
                            indicatorColor = Theme.electricCyan,
                            unselectedIconColor = Theme.textSecondary.copy(alpha = 0.55f),
                            unselectedTextColor = Theme.textSecondary.copy(alpha = 0.55f),
                        ),
                    )
                }
            }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            when (tab) {
                Tab.TELEMETRY -> DashboardScreen(
                    manager = vehicleData,
                    units = units,
                    onOpenDemoControls = { showDemoSheet = true },
                    onOpenHud = { showHud = true },
                )
                Tab.LOG -> com.simonkaring.voltlink.ui.trips.TripsScreen(
                    manager = vehicleData,
                    tracker = tripTracker,
                    units = units,
                )
                Tab.CHARGING -> com.simonkaring.voltlink.ui.charging.ChargingScreen(
                    manager = vehicleData,
                    tracker = chargingTracker,
                    store = historyStore,
                    units = units,
                )
                Tab.DIAGNOSTICS -> DiagnosticsScreen(manager = vehicleData, scanner = scanner)
                Tab.SETTINGS -> SettingsScreen(
                    manager = vehicleData,
                    serviceReminder = serviceReminder,
                    historyStore = historyStore,
                )
            }
        }
    }

    if (showDemoSheet) {
        DemoControlsSheet(manager = vehicleData) { showDemoSheet = false }
    }
}

/** Requests the BLE permissions needed to scan for an adapter on first launch. */
@Composable
private fun BluetoothPermissionGate() {
    val context = LocalContext.current
    val permissions = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
    } else {
        arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { }
    LaunchedEffect(Unit) {
        val missing = permissions.filter {
            context.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) launcher.launch(missing.toTypedArray())
    }
}
