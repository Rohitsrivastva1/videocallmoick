package com.nexusapps.videocallmoick.auth

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKeys
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class SessionStore private constructor(context: Context) {

    private val prefs: SharedPreferences

    init {
        // First launch logs "keyset not found, will generate a new one" — expected, not a crash.
        val masterKeyAlias = MasterKeys.getOrCreate(MasterKeys.AES256_GCM_SPEC)
        prefs = EncryptedSharedPreferences.create(
            "fe_video_session",
            masterKeyAlias,
            context,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    }

    var user: String?
        get() = prefs.getString(KEY_USER, null)
        set(value) = prefs.edit().putString(KEY_USER, value).apply()

    /** Session token — original IntelliField stores it under the key "password". */
    var password: String?
        get() = prefs.getString(KEY_PASSWORD, null)
        set(value) = prefs.edit().putString(KEY_PASSWORD, value).apply()

    var role: String?
        get() = prefs.getString(KEY_ROLE, null)
        set(value) = prefs.edit().putString(KEY_ROLE, value).apply()

    var deviceId: String?
        get() = prefs.getString(KEY_DEVICE_ID, null)
        set(value) = prefs.edit().putString(KEY_DEVICE_ID, value).apply()

    var mobileNumber: String?
        get() = prefs.getString(KEY_MOBILE, null)
        set(value) = prefs.edit().putString(KEY_MOBILE, value).apply()

    val hasSession: Boolean
        get() = !user.isNullOrBlank() && !password.isNullOrBlank()

    fun clear() {
        prefs.edit().clear().apply()
    }

    companion object {
        private const val TAG = "SessionStore"
        private const val KEY_USER = "user"
        private const val KEY_PASSWORD = "password"
        private const val KEY_ROLE = "role"
        private const val KEY_DEVICE_ID = "deviceId"
        private const val KEY_MOBILE = "mobileNumber"

        private val initExecutor = Executors.newSingleThreadExecutor { r ->
            Thread(r, "session-store-init").apply { isDaemon = true }
        }

        @Volatile
        private var instance: SessionStore? = null

        private val ready = CountDownLatch(1)
        private val prewarmStarted = AtomicBoolean(false)

        /** Call from Application.onCreate — builds Tink keysets off the UI thread. */
        fun prewarm(context: Context) {
            if (!prewarmStarted.compareAndSet(false, true)) return
            val app = context.applicationContext
            initExecutor.execute {
                try {
                    getBlocking(app)
                } catch (e: Exception) {
                    Log.e(TAG, "prewarm failed", e)
                } finally {
                    ready.countDown()
                }
            }
        }

        fun get(context: Context): SessionStore {
            instance?.let { return it }
            // Prefer waiting for prewarm so we don't rebuild on the main thread.
            if (prewarmStarted.get()) {
                ready.await(8, TimeUnit.SECONDS)
                instance?.let { return it }
            }
            return getBlocking(context)
        }

        private fun getBlocking(context: Context): SessionStore {
            instance?.let { return it }
            return synchronized(this) {
                instance ?: SessionStore(context.applicationContext).also {
                    instance = it
                    // If prewarm wasn't used, mark ready anyway.
                    while (ready.count > 0) ready.countDown()
                }
            }
        }
    }
}
