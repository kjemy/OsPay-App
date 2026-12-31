package com.ospay.listener.pairing

import android.content.Context
import com.ospay.listener.BuildConfig
import com.ospay.listener.security.SecureCredentialStore
import java.io.IOException
import java.util.concurrent.TimeUnit
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

sealed class PairingResult {
    data class Success(
        val deviceUid: String,
        val serverBaseUrl: String,
    ) : PairingResult()

    data class Error(val code: String) : PairingResult()
}

/**
 * Exchanges a single-use QR pairing token over strict HTTPS (`followRedirects(false)`)
 * and stores the one-time device signing credential inside `SecureCredentialStore` only.
 */
object PairingClient {
    const val PAIR_ENDPOINT_PATH = "/api/v1/devices/pair"
    private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    fun pair(
        context: Context,
        payload: QrPairingPayload,
        appVersion: String = BuildConfig.VERSION_NAME,
    ): PairingResult {
        val safeBaseUrl = runCatching {
            SecureCredentialStore.normalizeAndValidateHttpsOnlyUrl(payload.serverBaseUrl)
        }.getOrElse {
            return PairingResult.Error("HTTPS_REQUIRED")
        }

        val bodyJson = JSONObject()
            .put("device_uid", payload.deviceUid)
            .put("pairing_token", payload.pairingToken)
            .put("app_version", appVersion)
            .toString()

        val request = Request.Builder()
            .url("$safeBaseUrl$PAIR_ENDPOINT_PATH")
            .post(bodyJson.toRequestBody(JSON_MEDIA_TYPE))
            .build()

        return try {
            httpClient.newCall(request).execute().use { response ->
                val code = response.code
                val respText = response.body?.string().orEmpty()
                when (code) {
                    in 200..299 -> handleSuccess(context, safeBaseUrl, payload.deviceUid, respText)
                    401 -> PairingResult.Error("PAIRING_TOKEN_INVALID_OR_EXPIRED")
                    403 -> PairingResult.Error("DEVICE_REVOKED")
                    409 -> PairingResult.Error("PAIRING_TOKEN_ALREADY_USED")
                    else -> PairingResult.Error("PAIRING_HTTP_$code")
                }
            }
        } catch (_: IOException) {
            PairingResult.Error("NETWORK_IO_ERROR")
        } catch (_: Exception) {
            PairingResult.Error("PAIRING_FAILED")
        }
    }

    private fun handleSuccess(
        context: Context,
        fallbackBaseUrl: String,
        expectedDeviceUid: String,
        responseJson: String,
    ): PairingResult {
        val obj = runCatching { JSONObject(responseJson) }.getOrNull()
            ?: return PairingResult.Error("INVALID_SERVER_RESPONSE")
        val returnedUid = obj.optString("device_uid", "").trim()
        val returnedMaterial = obj.optString("hmac_secret", "").trim()
        val returnedUrl = obj.optString("server_base_url", "").trim()

        if (returnedUid.isEmpty() || returnedUid != expectedDeviceUid) {
            return PairingResult.Error("PAIRING_DEVICE_MISMATCH")
        }
        if (returnedMaterial.toByteArray(Charsets.UTF_8).size < 16) {
            return PairingResult.Error("INVALID_DEVICE_CREDENTIAL")
        }
        val validatedUrl = runCatching {
            if (returnedUrl.isNotEmpty()) {
                SecureCredentialStore.normalizeAndValidateHttpsOnlyUrl(returnedUrl)
            } else {
                fallbackBaseUrl
            }
        }.getOrDefault(fallbackBaseUrl)

        return try {
            SecureCredentialStore(context).saveCredentials(
                deviceUid = returnedUid,
                signingMaterial = returnedMaterial,
                serverBaseUrl = validatedUrl,
            )
            PairingResult.Success(deviceUid = returnedUid, serverBaseUrl = validatedUrl)
        } catch (_: Exception) {
            PairingResult.Error("KEYSTORE_SAVE_FAILED")
        }
    }
}
