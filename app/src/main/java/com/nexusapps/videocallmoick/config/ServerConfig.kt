package com.nexusapps.videocallmoick.config

import android.content.Context
import android.net.Uri
import com.nexusapps.videocallmoick.BuildConfig

object ServerConfig {

    @Volatile
    private var store: RuntimeConfigStore? = null

    fun init(context: Context) {
        store = RuntimeConfigStore.get(context)
    }

    val APP_ID: String = BuildConfig.APP_ID

    val API_URL: String
        get() = store?.apiUrl ?: BuildConfig.API_URL

    val APP_VERSION_ID: String
        get() = store?.appVersionId ?: BuildConfig.APP_VERSION_ID

    val PASSWORD_SALT: String
        get() = store?.passwordSalt ?: BuildConfig.PASSWORD_SALT

    val TRUST_ALL_CERTS: Boolean
        get() = store?.trustAllCerts ?: BuildConfig.TRUST_ALL_CERTS

    val isConfigured: Boolean
        get() = store?.isConfigured == true

    val HOST: String
        get() = Uri.parse(API_URL).host
            ?: error("API_URL must include a host: $API_URL")

    val PRESENCE_SOCKET_URL: String
        get() = "http://$HOST:3002"

    const val PRESENCE_PATH: String = "/presence"

    val MEETING_SOCKET_URL: String
        get() = "wss://$HOST"

    const val MEETING_PATH: String = "/socket.io"

    val NOTIFICATION_WS_URL: String
        get() = "wss://$HOST/NotificationServer/NotificationEndpoint"

    /** Apply after saving new settings so Retrofit/OkHttp pick them up. */
    fun applySaved(context: Context) {
        init(context)
    }
}
