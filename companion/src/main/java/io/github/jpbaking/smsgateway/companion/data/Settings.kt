package io.github.jpbaking.smsgateway.companion.data

import android.content.Context
import io.github.jpbaking.smsgateway.companion.api.GatewayConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Where the gateway is and how to talk to it. Secrets are stored encrypted. */
class Settings(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    private val _config = MutableStateFlow(read())

    /** Null until a URL and API key are saved. */
    val config: StateFlow<GatewayConfig?> = _config.asStateFlow()

    private fun read(): GatewayConfig? {
        val url = prefs.getString(KEY_URL, null) ?: return null
        val key = prefs.getString(KEY_API_KEY, null)
            ?.let { runCatching { SecretBox.decrypt(it) }.getOrNull() }
            ?: return null
        val accessClientId = prefs.getString(KEY_ACCESS_CLIENT_ID, null)
            ?.let { runCatching { SecretBox.decrypt(it) }.getOrNull() }
            ?.takeIf { it.isNotBlank() }
        val accessClientSecret = prefs.getString(KEY_ACCESS_CLIENT_SECRET, null)
            ?.let { runCatching { SecretBox.decrypt(it) }.getOrNull() }
            ?.takeIf { it.isNotBlank() }
        return GatewayConfig(
            baseUrl = url,
            apiKey = key,
            pinnedSha256 = prefs.getString(KEY_PIN, null),
            accessClientId = accessClientId,
            accessClientSecret = accessClientSecret,
        )
    }

    fun save(config: GatewayConfig) {
        val accessId = config.accessClientId?.trim()?.takeIf { it.isNotEmpty() }
        val accessSecret = config.accessClientSecret?.trim()?.takeIf { it.isNotEmpty() }
        prefs.edit()
            .putString(KEY_URL, config.baseUrl)
            .putString(KEY_API_KEY, SecretBox.encrypt(config.apiKey))
            .putString(KEY_PIN, config.pinnedSha256)
            .apply {
                if (accessId != null && accessSecret != null) {
                    putString(KEY_ACCESS_CLIENT_ID, SecretBox.encrypt(accessId))
                    putString(KEY_ACCESS_CLIENT_SECRET, SecretBox.encrypt(accessSecret))
                } else {
                    remove(KEY_ACCESS_CLIENT_ID)
                    remove(KEY_ACCESS_CLIENT_SECRET)
                }
            }
            .apply()
        _config.value = config.copy(
            accessClientId = if (accessId != null && accessSecret != null) accessId else null,
            accessClientSecret = if (accessId != null && accessSecret != null) accessSecret else null,
        )
    }

    fun clear() {
        prefs.edit().clear().apply()
        _config.value = null
    }

    private companion object {
        const val KEY_URL = "gateway_url"
        const val KEY_API_KEY = "api_key"
        const val KEY_PIN = "pinned_cert_sha256"
        const val KEY_ACCESS_CLIENT_ID = "access_client_id"
        const val KEY_ACCESS_CLIENT_SECRET = "access_client_secret"
    }
}
