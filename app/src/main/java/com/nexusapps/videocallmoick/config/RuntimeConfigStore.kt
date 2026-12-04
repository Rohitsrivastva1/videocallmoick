package com.nexusapps.videocallmoick.config

import android.content.Context
import android.content.SharedPreferences
import com.nexusapps.videocallmoick.BuildConfig

/**
 * Runtime overrides for server settings, editable on the Configure screen before login.
 * Falls back to BuildConfig / local.properties defaults when nothing is saved yet.
 */
class RuntimeConfigStore(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    var apiUrl: String
        get() = prefs.getString(KEY_API_URL, null)?.takeIf { it.isNotBlank() }
            ?: BuildConfig.API_URL
        set(value) = prefs.edit().putString(KEY_API_URL, normalizeApiUrl(value)).apply()

    var appVersionId: String
        get() = prefs.getString(KEY_APP_VERSION_ID, null)?.takeIf { it.isNotBlank() }
            ?: BuildConfig.APP_VERSION_ID
        set(value) = prefs.edit().putString(KEY_APP_VERSION_ID, value.trim()).apply()

    var passwordSalt: String
        get() = prefs.getString(KEY_PASSWORD_SALT, null)?.takeIf { it.isNotBlank() }
            ?: BuildConfig.PASSWORD_SALT
        set(value) = prefs.edit().putString(KEY_PASSWORD_SALT, value).apply()

    var trustAllCerts: Boolean
        get() = if (prefs.contains(KEY_TRUST_ALL)) {
            prefs.getBoolean(KEY_TRUST_ALL, BuildConfig.TRUST_ALL_CERTS)
        } else {
            BuildConfig.TRUST_ALL_CERTS
        }
        set(value) = prefs.edit().putBoolean(KEY_TRUST_ALL, value).apply()

    val isConfigured: Boolean
        get() = prefs.getBoolean(KEY_CONFIGURED, false)

    fun save(
        apiUrl: String,
        appVersionId: String,
        passwordSalt: String,
        trustAllCerts: Boolean
    ) {
        prefs.edit()
            .putString(KEY_API_URL, normalizeApiUrl(apiUrl))
            .putString(KEY_APP_VERSION_ID, appVersionId.trim())
            .putString(KEY_PASSWORD_SALT, passwordSalt)
            .putBoolean(KEY_TRUST_ALL, trustAllCerts)
            .putBoolean(KEY_CONFIGURED, true)
            .apply()
    }

    companion object {
        private const val PREFS = "fe_runtime_config"
        private const val KEY_API_URL = "api_url"
        private const val KEY_APP_VERSION_ID = "app_version_id"
        private const val KEY_PASSWORD_SALT = "password_salt"
        private const val KEY_TRUST_ALL = "trust_all_certs"
        private const val KEY_CONFIGURED = "configured"

        @Volatile
        private var instance: RuntimeConfigStore? = null

        fun get(context: Context): RuntimeConfigStore {
            instance?.let { return it }
            return synchronized(this) {
                instance ?: RuntimeConfigStore(context.applicationContext).also { instance = it }
            }
        }

        fun normalizeApiUrl(raw: String): String {
            var url = raw.trim()
            if (url.isEmpty()) return url
            if (!url.startsWith("http://") && !url.startsWith("https://")) {
                url = "https://$url"
            }
            if (!url.endsWith("/")) url += "/"
            return url
        }
    }
}
