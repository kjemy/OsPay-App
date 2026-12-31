package com.ospay.listener.watchdog

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.BatteryManager
import android.os.PowerManager
import android.provider.Settings
import android.telephony.TelephonyManager
import org.json.JSONArray
import org.json.JSONObject

data class BatteryStatus(
    val batteryPct: Int?,
    val isCharging: Boolean?,
)

data class WatchdogSnapshot(
    val batteryPct: Int?,
    val isCharging: Boolean?,
    val isIgnoringBatteryOptimizations: Boolean,
    val isPowerSaveMode: Boolean,
    val simCount: Int,
    val needsAttention: Boolean,
)

/**
 * Monitors Android Doze / Battery Optimization, battery level, and SIM readiness
 * without requesting extra privileged permissions.
 */
object BatteryWatchdog {
    const val LOW_BATTERY_THRESHOLD_PCT = 20

    /**
     * Pure JVM-testable rule determining whether the user should be prompted to adjust battery settings.
     */
    fun needsUserAttention(
        ignoringOptimizations: Boolean,
        isPowerSaveMode: Boolean,
        batteryPct: Int?,
    ): Boolean {
        if (!ignoringOptimizations) return true
        if (isPowerSaveMode) return true
        if (batteryPct != null && batteryPct <= LOW_BATTERY_THRESHOLD_PCT) return true
        return false
    }

    fun isIgnoringBatteryOptimizations(context: Context): Boolean {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return false
        return pm.isIgnoringBatteryOptimizations(context.packageName)
    }

    fun isPowerSaveMode(context: Context): Boolean {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return false
        return pm.isPowerSaveMode
    }

    fun readBatteryStatus(context: Context): BatteryStatus {
        val intent = context.applicationContext.registerReceiver(
            null,
            IntentFilter(Intent.ACTION_BATTERY_CHANGED),
        ) ?: return BatteryStatus(batteryPct = null, isCharging = null)

        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        val pct = if (level >= 0 && scale > 0) {
            ((level * 100) / scale).coerceIn(0, 100)
        } else {
            null
        }
        val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        val isCharging = when (status) {
            BatteryManager.BATTERY_STATUS_CHARGING,
            BatteryManager.BATTERY_STATUS_FULL,
            -> true
            BatteryManager.BATTERY_STATUS_DISCHARGING,
            BatteryManager.BATTERY_STATUS_NOT_CHARGING,
            -> false
            else -> null
        }
        return BatteryStatus(batteryPct = pct, isCharging = isCharging)
    }

    fun readSimInfoSummary(context: Context): JSONArray {
        val arr = JSONArray()
        val tm = context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager ?: return arr
        try {
            val slotCount = runCatching { tm.activeModemCount }.getOrDefault(1).coerceIn(0, 4)
            for (slot in 0 until slotCount) {
                val simState = runCatching { tm.getSimState(slot) }.getOrDefault(TelephonyManager.SIM_STATE_UNKNOWN)
                val ready = simState == TelephonyManager.SIM_STATE_READY
                val carrier = if (slot == 0) {
                    runCatching { tm.networkOperatorName.orEmpty().take(48) }.getOrDefault("")
                } else {
                    ""
                }
                if (ready || slot == 0) {
                    arr.put(
                        JSONObject()
                            .put("slot", slot)
                            .put("ready", ready)
                            .put("carrier", carrier),
                    )
                }
            }
        } catch (_: SecurityException) {
            // Do not crash or request extra phone-state permissions.
        }
        return arr
    }

    fun inspect(context: Context): WatchdogSnapshot {
        val battery = readBatteryStatus(context)
        val ignoring = isIgnoringBatteryOptimizations(context)
        val powerSave = isPowerSaveMode(context)
        val sims = readSimInfoSummary(context)
        var readyCount = 0
        for (i in 0 until sims.length()) {
            if (sims.optJSONObject(i)?.optBoolean("ready", false) == true) {
                readyCount += 1
            }
        }
        return WatchdogSnapshot(
            batteryPct = battery.batteryPct,
            isCharging = battery.isCharging,
            isIgnoringBatteryOptimizations = ignoring,
            isPowerSaveMode = powerSave,
            simCount = readyCount,
            needsAttention = needsUserAttention(ignoring, powerSave, battery.batteryPct),
        )
    }

    fun buildIgnoreBatteryOptimizationsIntent(context: Context): Intent {
        val direct = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
            data = Uri.parse("package:${context.packageName}")
        }
        return if (direct.resolveActivity(context.packageManager) != null) {
            direct
        } else {
            Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
        }
    }
}
