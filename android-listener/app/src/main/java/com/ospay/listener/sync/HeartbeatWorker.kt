package com.ospay.listener.sync

import android.content.Context
import androidx.work.BackoffPolicy as WorkBackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.ospay.listener.BuildConfig
import com.ospay.listener.security.EventSigner
import com.ospay.listener.security.SecureCredentialStore
import com.ospay.listener.security.SignedServerRedirect
import com.ospay.listener.watchdog.BatteryWatchdog
import java.io.IOException
import java.util.concurrent.TimeUnit
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

/**
 * Periodic signed heartbeat worker (`WorkManager`, `NetworkType.CONNECTED`).
 * - Sends battery %, charging state, SIM readiness, app version, and current base URL.
 * - Signs every request with `EventSigner` (fresh `Nonce` + UTC `Timestamp` + HMAC-SHA256).
 * - Accepts remote `server_base_url` redirect ONLY after constant-time HMAC + expiry + HTTPS verification.
 * - Never prints credentials, tokens, or signatures.
 */
class HeartbeatWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    override suspend fun doWork(): Result {
        val store = runCatching { SecureCredentialStore(applicationContext) }.getOrNull()
            ?: return Result.retry()
        val credentials = store.loadCredentials() ?: return Result.success()

        val battery = BatteryWatchdog.readBatteryStatus(applicationContext)
        val simInfo = BatteryWatchdog.readSimInfoSummary(applicationContext)
        val ignoringOpt = BatteryWatchdog.isIgnoringBatteryOptimizations(applicationContext)

        val payloadJson = JSONObject()
            .put("app_version", BuildConfig.VERSION_NAME)
            .put("current_server_base_url", credentials.serverBaseUrl)
            .put("ignoring_battery_optimizations", ignoringOpt)
            .put("sim_info", simInfo)
        battery.batteryPct?.let { payloadJson.put("battery_pct", it) }
        battery.isCharging?.let { payloadJson.put("is_charging", it) }

        val wireBytes = payloadJson.toString().toByteArray(Charsets.UTF_8)
        val signedHeaders = EventSigner.signEvent(
            signingKeyUtf8 = credentials.signingMaterial,
            rawBodyUtf8 = wireBytes,
            deviceUid = credentials.deviceUid,
        )

        val requestBuilder = Request.Builder()
            .url("${credentials.serverBaseUrl.trimEnd('/')}$HEARTBEAT_ENDPOINT_PATH")
            .post(wireBytes.toRequestBody(JSON_MEDIA_TYPE))
        signedHeaders.toHeaderMap().forEach { (name, value) ->
            requestBuilder.header(name, value)
        }

        return try {
            httpClient.newCall(requestBuilder.build()).execute().use { response ->
                when (response.code) {
                    in 200..299 -> {
                        val bodyText = response.body?.string().orEmpty()
                        handleHeartbeatResponse(store, credentials.deviceUid, credentials.signingMaterial, bodyText)
                        Result.success()
                    }
                    403 -> {
                        store.saveLastHeartbeatMeta(EventSigner.currentTimestampUtc(), "REVOKED")
                        Result.failure()
                    }
                    else -> Result.retry()
                }
            }
        } catch (_: IOException) {
            Result.retry()
        }
    }

    private fun handleHeartbeatResponse(
        store: SecureCredentialStore,
        expectedDeviceUid: String,
        signingKeyUtf8: String,
        bodyText: String,
    ) {
        val obj = runCatching { JSONObject(bodyText) }.getOrNull()
        val hbUtc = obj?.optString("last_heartbeat_at_utc", "")?.trim()
            .takeUnless { it.isNullOrEmpty() } ?: EventSigner.currentTimestampUtc()
        store.saveLastHeartbeatMeta(hbUtc, "ACTIVE")

        val redirectObj = obj?.optJSONObject("server_redirect") ?: return
        val redirect = SignedServerRedirect(
            deviceUid = redirectObj.optString("device_uid", ""),
            newServerBaseUrl = redirectObj.optString("new_server_base_url", ""),
            issuedAtUtc = redirectObj.optString("issued_at_utc", ""),
            expiresAtUtc = redirectObj.optString("expires_at_utc", ""),
            nonce = redirectObj.optString("nonce", ""),
            signatureHex = redirectObj.optString("signature_hex", ""),
        )
        val verified = EventSigner.verifyServerRedirect(
            signingKeyUtf8 = signingKeyUtf8,
            expectedDeviceUid = expectedDeviceUid,
            redirect = redirect,
        )
        if (verified) {
            runCatching {
                store.saveServerBaseUrl(redirect.newServerBaseUrl)
            }
        }
    }

    companion object {
        const val HEARTBEAT_ENDPOINT_PATH = "/api/v1/devices/heartbeat"
        private const val UNIQUE_IMMEDIATE_WORK = "listener_heartbeat_now"
        private const val UNIQUE_PERIODIC_WORK = "listener_heartbeat_periodic"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        private fun networkConstraints(): Constraints =
            Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()

        fun enqueueNow(context: Context) {
            val request = OneTimeWorkRequestBuilder<HeartbeatWorker>()
                .setConstraints(networkConstraints())
                .setBackoffCriteria(WorkBackoffPolicy.EXPONENTIAL, 30L, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(context.applicationContext)
                .enqueueUniqueWork(UNIQUE_IMMEDIATE_WORK, ExistingWorkPolicy.REPLACE, request)
        }

        fun schedulePeriodic(context: Context) {
            val request = PeriodicWorkRequestBuilder<HeartbeatWorker>(15L, TimeUnit.MINUTES)
                .setConstraints(networkConstraints())
                .setBackoffCriteria(WorkBackoffPolicy.EXPONENTIAL, 60L, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(context.applicationContext)
                .enqueueUniquePeriodicWork(UNIQUE_PERIODIC_WORK, ExistingPeriodicWorkPolicy.KEEP, request)
        }
    }
}
