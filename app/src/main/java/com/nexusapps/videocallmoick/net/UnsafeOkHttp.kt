package com.nexusapps.videocallmoick.net

import com.nexusapps.videocallmoick.config.ServerConfig
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

/**
 * Shared OkHttp client used by Retrofit, Socket.IO and the raw Notification WebSocket.
 *
 * TODO: replace with certificate pinning
 */
object UnsafeOkHttp {

    @Volatile
    private var client: OkHttpClient? = null

    fun get(): OkHttpClient {
        client?.let { return it }
        return synchronized(this) {
            client ?: buildClient().also { client = it }
        }
    }

    /** Create a fresh client after config change or after shutting down a dispatcher. */
    fun recreate(): OkHttpClient {
        synchronized(this) {
            client = null
            return get()
        }
    }

    private fun buildClient(): OkHttpClient {
        val builder = OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .callTimeout(60, TimeUnit.SECONDS)
            .pingInterval(20, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)

        val logging = HttpLoggingInterceptor().apply {
            level = HttpLoggingInterceptor.Level.BASIC
        }
        builder.addInterceptor(logging)

        if (ServerConfig.TRUST_ALL_CERTS) {
            // TODO: replace with certificate pinning
            val trustAll = object : X509TrustManager {
                override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) = Unit
                override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) = Unit
                override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
            }
            val sslContext = SSLContext.getInstance("TLS")
            sslContext.init(null, arrayOf<TrustManager>(trustAll), SecureRandom())
            builder.sslSocketFactory(sslContext.socketFactory, trustAll)
            builder.hostnameVerifier { _, _ -> true }
        }

        return builder.build()
    }
}
