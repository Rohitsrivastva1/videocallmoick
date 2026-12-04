package com.nexusapps.videocallmoick

import android.app.Application
import com.nexusapps.videocallmoick.auth.SessionStore
import com.nexusapps.videocallmoick.config.ServerConfig

class FeVideoApp : Application() {
    override fun onCreate() {
        super.onCreate()
        ServerConfig.init(this)
        // EncryptedSharedPreferences first-time keygen is slow — keep it off the UI thread.
        SessionStore.prewarm(this)
    }
}
