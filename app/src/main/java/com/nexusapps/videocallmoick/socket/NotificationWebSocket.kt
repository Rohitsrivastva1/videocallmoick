package com.nexusapps.videocallmoick.socket

import android.os.Handler
import android.os.Looper
import android.util.Log
import com.nexusapps.videocallmoick.config.ServerConfig
import com.nexusapps.videocallmoick.net.UnsafeOkHttp
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject

class NotificationWebSocket {

    interface Callback {
        fun onDeclined()
        fun onApproved(meetingId: String)
        fun onError(message: String)
    }

    private val main = Handler(Looper.getMainLooper())
    private var webSocket: WebSocket? = null
    private var handled = false
    private var callback: Callback? = null

    fun connect(userName: String, token: String, callback: Callback) {
        close()
        handled = false
        this.callback = callback

        val request = Request.Builder()
            .url(ServerConfig.NOTIFICATION_WS_URL)
            .build()

        webSocket = UnsafeOkHttp.get().newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                Log.d(TAG, "onOpen")
                // Exact frame: LOGIN$userName$notificationServerurl$token
                val frame = "LOGIN$" + userName + "$" + "notificationServerurl" + "$" + token
                webSocket.send(frame)
                Log.d(TAG, "sent LOGIN$ frame")
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                Log.d(TAG, "onMessage: $text")
                main.post { handleMessage(text) }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                Log.e(TAG, "onFailure", t)
                main.post { callback.onError(t.message ?: "Notification WS failed") }
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                Log.d(TAG, "onClosed $code $reason")
            }
        })
    }

    private fun handleMessage(text: String) {
        if (handled) return
        try {
            val json = JSONObject(text)
            val meetingId = json.optString("meetingId")
            val message = json.optString("message")
            val isDeclined = message.contains("declined", ignoreCase = true)

            when {
                isDeclined -> {
                    handled = true
                    callback?.onDeclined()
                    close()
                }
                meetingId.isNotBlank() -> {
                    handled = true
                    callback?.onApproved(meetingId)
                    close()
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "parse error", e)
        }
    }

    fun sendDeclined(userName: String, meetingId: String) {
        webSocket?.send("CALL_DECLINED$" + userName + "$" + meetingId)
    }

    fun close() {
        try {
            webSocket?.close(1000, "Client disconnected")
        } catch (e: Exception) {
            Log.w(TAG, "close error", e)
        }
        webSocket = null
    }

    companion object {
        private const val TAG = "NotifWS"
    }
}
