package com.ospay.listener.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color as AndroidColor
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.ospay.listener.BuildConfig
import com.ospay.listener.data.EventSyncStatus
import com.ospay.listener.data.ListenerDatabase
import com.ospay.listener.security.SecureCredentialStore
import com.ospay.listener.sync.EventSyncWorker
import com.ospay.listener.sync.HeartbeatWorker
import com.ospay.listener.watchdog.BatteryWatchdog
import com.ospay.listener.watchdog.WatchdogSnapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Live diagnostics dashboard styled exclusively via `BuildConfig` tokens (`BRAND_TOKENS.json`).
 * Displays pairing state, battery/Doze watchdog, SIMs, SMS & Notification permissions,
 * Room queue counters (`QUEUED`/`SYNCING`/`SYNCED`/`FAILED`), last Heartbeat, and instant sync.
 */
@Composable
fun StatusDashboardScreen(
    onOpenQrPair: () -> Unit,
) {
    val context = LocalContext.current
    val primaryColor = remember { Color(AndroidColor.parseColor(BuildConfig.PRIMARY_COLOR_HEX)) }
    val successColor = remember { Color(AndroidColor.parseColor(BuildConfig.SUCCESS_COLOR_HEX)) }
    val warningColor = remember { Color(AndroidColor.parseColor(BuildConfig.WARNING_COLOR_HEX)) }
    val dangerColor = remember { Color(AndroidColor.parseColor(BuildConfig.DANGER_COLOR_HEX)) }
    val surfaceColor = remember { Color(AndroidColor.parseColor(BuildConfig.SURFACE_COLOR_HEX)) }
    val bgCanvasColor = remember { Color(AndroidColor.parseColor(BuildConfig.BG_CANVAS_HEX)) }

    var refreshTick by remember { mutableIntStateOf(0) }
    var isPaired by remember { mutableStateOf(false) }
    var deviceUid by remember { mutableStateOf("-") }
    var serverBaseUrl by remember { mutableStateOf("-") }
    var lastHeartbeatUtc by remember { mutableStateOf("Never") }
    var lastHeartbeatStatus by remember { mutableStateOf("PENDING") }
    var queuedCount by remember { mutableIntStateOf(0) }
    var syncingCount by remember { mutableIntStateOf(0) }
    var syncedCount by remember { mutableIntStateOf(0) }
    var failedCount by remember { mutableIntStateOf(0) }
    var smsGranted by remember { mutableStateOf(false) }
    var notifAccessGranted by remember { mutableStateOf(false) }
    var watchdog by remember {
        mutableStateOf(
            WatchdogSnapshot(
                batteryPct = null,
                isCharging = null,
                isIgnoringBatteryOptimizations = false,
                isPowerSaveMode = false,
                simCount = 0,
                needsAttention = true,
            ),
        )
    }

    val smsPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        smsGranted = granted
    }

    LaunchedEffect(refreshTick) {
        withContext(Dispatchers.IO) {
            val store = runCatching { SecureCredentialStore(context) }.getOrNull()
            val creds = store?.loadCredentials()
            isPaired = creds != null
            deviceUid = creds?.deviceUid ?: "-"
            serverBaseUrl = creds?.serverBaseUrl ?: BuildConfig.DEFAULT_BASE_URL.ifBlank { "-" }
            lastHeartbeatUtc = store?.getLastHeartbeatAtUtc() ?: "Never"
            lastHeartbeatStatus = store?.getLastHeartbeatStatus() ?: if (isPaired) "ACTIVE" else "PENDING"

            val dao = ListenerDatabase.getInstance(context).pendingEventDao()
            queuedCount = dao.countByStatus(EventSyncStatus.QUEUED.name)
            syncingCount = dao.countByStatus(EventSyncStatus.SYNCING.name)
            syncedCount = dao.countByStatus(EventSyncStatus.SYNCED.name)
            failedCount = dao.countByStatus(EventSyncStatus.FAILED.name)

            smsGranted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.RECEIVE_SMS,
            ) == PackageManager.PERMISSION_GRANTED
            notifAccessGranted = isNotificationListenerEnabled(context)
            watchdog = BatteryWatchdog.inspect(context)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(bgCanvasColor)
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text(
            text = BuildConfig.APP_NAME,
            style = MaterialTheme.typography.headlineMedium,
        )
        Text(
            text = "v${BuildConfig.VERSION_NAME}",
            style = MaterialTheme.typography.bodySmall,
        )

        // Pairing & Server Status
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = surfaceColor),
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = if (isPaired) "Pairing: $lastHeartbeatStatus" else "Pairing: PENDING",
                    color = when {
                        lastHeartbeatStatus == "REVOKED" -> dangerColor
                        isPaired -> successColor
                        else -> warningColor
                    },
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(text = "Device UID: $deviceUid")
                Text(text = "Server: $serverBaseUrl")
                Text(text = "Last Heartbeat: $lastHeartbeatUtc")
                Button(
                    onClick = onOpenQrPair,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = primaryColor),
                ) {
                    Text(text = if (isPaired) "Re-Pair via QR" else "Pair Device via QR")
                }
            }
        }

        // Battery, Doze & SIM Health
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = surfaceColor),
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(text = "Device Health", style = MaterialTheme.typography.titleMedium)
                val batteryText = watchdog.batteryPct?.let { "$it%" } ?: "Unknown"
                val chargingText = when (watchdog.isCharging) {
                    true -> "Charging"
                    false -> "Discharging"
                    null -> "Unknown"
                }
                Text(text = "Battery: $batteryText ($chargingText)")
                Text(text = "Ready SIMs: ${watchdog.simCount}")
                Text(
                    text = if (watchdog.isIgnoringBatteryOptimizations) {
                        "Doze Exemption: ENABLED"
                    } else {
                        "Doze Exemption: RESTRICTED"
                    },
                    color = if (watchdog.isIgnoringBatteryOptimizations) successColor else warningColor,
                )
                if (watchdog.needsAttention) {
                    OutlinedButton(
                        onClick = {
                            runCatching {
                                context.startActivity(BatteryWatchdog.buildIgnoreBatteryOptimizationsIntent(context))
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(text = "Optimize Battery Settings")
                    }
                }
            }
        }

        // Permissions Card
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = surfaceColor),
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(text = "Capture Permissions", style = MaterialTheme.typography.titleMedium)
                Text(
                    text = if (smsGranted) "SMS Permission: GRANTED" else "SMS Permission: MISSING",
                    color = if (smsGranted) successColor else dangerColor,
                )
                if (!smsGranted) {
                    OutlinedButton(
                        onClick = { smsPermissionLauncher.launch(Manifest.permission.RECEIVE_SMS) },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(text = "Grant SMS Permission")
                    }
                }
                Text(
                    text = if (notifAccessGranted) "Notification Access: ENABLED" else "Notification Access: DISABLED",
                    color = if (notifAccessGranted) successColor else warningColor,
                )
                if (!notifAccessGranted) {
                    OutlinedButton(
                        onClick = {
                            runCatching {
                                context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(text = "Open Notification Listener Settings")
                    }
                }
            }
        }

        // Room Offline Queue Counters
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = surfaceColor),
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(text = "Offline Queue (Room)", style = MaterialTheme.typography.titleMedium)
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(text = "QUEUED: $queuedCount", color = primaryColor)
                    Text(text = "SYNCING: $syncingCount", color = warningColor)
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(text = "SYNCED: $syncedCount", color = successColor)
                    Text(text = "FAILED: $failedCount", color = if (failedCount > 0) dangerColor else successColor)
                }
            }
        }

        Button(
            onClick = {
                EventSyncWorker.enqueueNow(context)
                HeartbeatWorker.enqueueNow(context)
                refreshTick += 1
            },
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(containerColor = primaryColor),
        ) {
            Text(text = "Sync Now & Send Heartbeat")
        }

        OutlinedButton(
            onClick = { refreshTick += 1 },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(text = "Refresh Diagnostics")
        }
    }
}

private fun isNotificationListenerEnabled(context: Context): Boolean =
    NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)
