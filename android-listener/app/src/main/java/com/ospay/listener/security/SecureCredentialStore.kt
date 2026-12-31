package com.ospay.listener.security

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.ospay.listener.BuildConfig

data class DeviceCredentials(
    val deviceUid: String,
    val signingMaterial: String,
    val serverBaseUrl: String,
) {
    override fun toString(): String =
        "DeviceCredentials(deviceUid='$deviceUid', signingMaterial=[REDACTED], serverBaseUrl='$serverBaseUrl')"
}

/**
 * Hardware-backed Android Keystore + EncryptedSharedPreferences credential store.
 * Plaintext SharedPreferences and secret logging are strictly forbidden.
 */
class SecureCredentialStore(context: Context) {

    private val encryptedPrefs: SharedPreferences

    init {
        val appContext = context.applicationContext
        val masterKey = MasterKey.Builder(appContext)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        encryptedPrefs = EncryptedSharedPreferences.create(
            appContext,
            PREFS_FILE_NAME,
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
    }

    fun saveCredentials(
        deviceUid: String,
        signingMaterial: String,
        serverBaseUrl: String,
    ) {
        val cleanUid = deviceUid.trim()
        val cleanKey = signingMaterial.trim()
        val cleanUrl = normalizeAndValidateBaseUrl(serverBaseUrl)
        require(cleanUid.isNotEmpty()) { "deviceUid must not be empty" }
        require(cleanKey.toByteArray(Charsets.UTF_8).size >= 16) {
            "signingMaterial must be at least 16 bytes"
        }

        val ok = encryptedPrefs.edit()
            .putString(KEY_DEVICE_UID, cleanUid)
            .putString(KEY_SIGNING_MATERIAL, cleanKey)
            .putString(KEY_SERVER_BASE_URL, cleanUrl)
            .commit()
        check(ok) { "Failed to persist encrypted device credentials" }
    }

    fun loadCredentials(): DeviceCredentials? {
        val uid = encryptedPrefs.getString(KEY_DEVICE_UID, null)?.trim().orEmpty()
        val key = encryptedPrefs.getString(KEY_SIGNING_MATERIAL, null)?.trim().orEmpty()
        val storedUrl = encryptedPrefs.getString(KEY_SERVER_BASE_URL, null)?.trim().orEmpty()
        val resolvedUrl = storedUrl.ifEmpty { BuildConfig.DEFAULT_BASE_URL.trim() }.trimEnd('/')
        if (uid.isEmpty() || key.isEmpty() || resolvedUrl.isEmpty()) {
            return null
        }
        return DeviceCredentials(
            deviceUid = uid,
            signingMaterial = key,
            serverBaseUrl = resolvedUrl,
        )
    }

    fun isPaired(): Boolean = loadCredentials() != null

    fun saveServerBaseUrl(rawUrl: String) {
        val cleanUrl = normalizeAndValidateBaseUrl(rawUrl)
        val ok = encryptedPrefs.edit()
            .putString(KEY_SERVER_BASE_URL, cleanUrl)
            .commit()
        check(ok) { "Failed to persist server base URL" }
    }

    fun getServerBaseUrl(): String {
        val stored = encryptedPrefs.getString(KEY_SERVER_BASE_URL, null)?.trim().orEmpty()
        return stored.ifEmpty { BuildConfig.DEFAULT_BASE_URL.trim() }.trimEnd('/')
    }

    fun saveAllowedPackages(packages: Set<String>) {
        val normalized = packages
            .map { it.trim().lowercase() }
            .filter { PACKAGE_NAME_REGEX.matches(it) }
            .toSortedSet()
            .joinToString(",")
        encryptedPrefs.edit()
            .putString(KEY_ALLOWED_PACKAGES_CSV, normalized)
            .apply()
    }

    fun loadAllowedPackages(): Set<String> {
        val raw = encryptedPrefs.getString(KEY_ALLOWED_PACKAGES_CSV, null).orEmpty()
        if (raw.isBlank()) {
            return emptySet()
        }
        return raw.split(",")
            .map { it.trim().lowercase() }
            .filter { PACKAGE_NAME_REGEX.matches(it) }
            .toSet()
    }

    fun saveLastHeartbeatMeta(isoUtc: String, status: String) {
        encryptedPrefs.edit()
            .putString(KEY_LAST_HEARTBEAT_UTC, isoUtc.trim())
            .putString(KEY_LAST_HEARTBEAT_STATUS, status.trim().uppercase())
            .apply()
    }

    fun getLastHeartbeatAtUtc(): String? =
        encryptedPrefs.getString(KEY_LAST_HEARTBEAT_UTC, null)?.trim()?.ifEmpty { null }

    fun getLastHeartbeatStatus(): String? =
        encryptedPrefs.getString(KEY_LAST_HEARTBEAT_STATUS, null)?.trim()?.ifEmpty { null }

    fun clearCredentials() {
        encryptedPrefs.edit()
            .remove(KEY_DEVICE_UID)
            .remove(KEY_SIGNING_MATERIAL)
            .apply()
    }

    companion object {
        private const val PREFS_FILE_NAME = "listener_keystore_vault"
        private const val KEY_DEVICE_UID = "device_uid"
        private const val KEY_SIGNING_MATERIAL = "device_hmac_key_v1"
        private const val KEY_SERVER_BASE_URL = "server_base_url"
        private const val KEY_ALLOWED_PACKAGES_CSV = "allowed_packages_csv"
        private const val KEY_LAST_HEARTBEAT_UTC = "last_heartbeat_at_utc"
        private const val KEY_LAST_HEARTBEAT_STATUS = "last_heartbeat_status"
        private val PACKAGE_NAME_REGEX = Regex("^[a-z][a-z0-9_]*(\\.[a-z0-9_]+)+$")
        private val IPV4_REGEX = Regex("^\\d{1,3}(\\.\\d{1,3}){3}$")

        fun normalizeAndValidateHttpsOnlyUrl(rawUrl: String): String {
            val cleaned = rawUrl.trim().trimEnd('/')
            require(cleaned.isNotEmpty()) { "Server base URL must not be empty" }
            require(cleaned.none { it.isWhitespace() || it.code < 32 || it.code == 127 }) {
                "Server base URL contains invalid characters"
            }
            require(cleaned.startsWith("https://", ignoreCase = true)) {
                "HTTPS_REQUIRED"
            }
            require(!cleaned.contains("?") && !cleaned.contains("#") && !cleaned.contains("@")) {
                "Server base URL must not include query, fragment, or userinfo"
            }
            val parsed = java.net.URI(cleaned)
            require(parsed.scheme?.equals("https", ignoreCase = true) == true) {
                "HTTPS_REQUIRED"
            }
            val host = parsed.host?.trim()?.lowercase().orEmpty()
            require(host.isNotEmpty() && host != "localhost" && !host.endsWith(".localhost")) {
                "INVALID_SERVER_HOST"
            }
            require(!isDisallowedIpLiteral(host)) {
                "INVALID_SERVER_HOST"
            }
            val authority = parsed.rawAuthority?.trim().orEmpty()
            require(authority.isNotEmpty()) { "INVALID_SERVER_HOST" }
            val path = parsed.rawPath.orEmpty().trimEnd('/')
            return "https://$authority$path"
        }

        private fun isDisallowedIpLiteral(host: String): Boolean {
            val bare = host.removePrefix("[").removeSuffix("]")
            if (IPV4_REGEX.matches(bare)) {
                val parts = bare.split(".").map { it.toIntOrNull() ?: return true }
                if (parts.any { it !in 0..255 }) return true
                val (a, b) = parts[0] to parts[1]
                return a == 0 ||
                    a == 10 ||
                    a == 127 ||
                    (a == 100 && b in 64..127) ||
                    (a == 169 && b == 254) ||
                    (a == 172 && b in 16..31) ||
                    (a == 192 && b == 168) ||
                    a >= 224
            }
            if (bare.contains(":")) {
                val lower = bare.lowercase()
                return lower == "::1" ||
                    lower == "::" ||
                    lower.startsWith("fc") ||
                    lower.startsWith("fd") ||
                    lower.startsWith("fe80") ||
                    lower.startsWith("ff")
            }
            return false
        }

        fun normalizeAndValidateBaseUrl(rawUrl: String): String {
            val cleaned = rawUrl.trim().trimEnd('/')
            require(cleaned.isNotEmpty()) { "Server base URL must not be empty" }
            val allowCleartext = BuildConfig.DEBUG &&
                (cleaned.startsWith("http://10.0.2.2") || cleaned.startsWith("http://127.0.0.1"))
            require(cleaned.startsWith("https://") || allowCleartext) {
                "Server base URL must use HTTPS"
            }
            require(!cleaned.contains("?") && !cleaned.contains("#")) {
                "Server base URL must not include query or fragment"
            }
            return cleaned
        }
    }
}
