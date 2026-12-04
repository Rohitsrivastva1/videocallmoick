package com.nexusapps.videocallmoick.socket

import android.os.Handler
import android.os.Looper
import android.util.Log
import com.nexusapps.videocallmoick.config.ServerConfig
import io.socket.client.Socket
import org.json.JSONArray
import org.json.JSONObject

data class OnlineUser(
    val userId: String,
    val displayName: String,
    val mobileNumber: String,
    val socketId: String
)

data class MeetingInvite(
    val meetingId: String,
    val fromName: String,
    val fromUserId: String,
    val joinUrl: String
)

class PresenceSocketClient {

    interface Listener {
        fun onOnlineUsers(users: List<OnlineUser>)
        fun onInviteReceived(invite: MeetingInvite)
        fun onInviteFailed(message: String)
    }

    private val main = Handler(Looper.getMainLooper())
    private var socket: Socket? = null
    private var listener: Listener? = null

    fun connect(userId: String, displayName: String, mobileNumber: String, listener: Listener) {
        this.listener = listener
        disconnect()
        val s = SocketFactory.create(ServerConfig.PRESENCE_SOCKET_URL, ServerConfig.PRESENCE_PATH)
        socket = s
        s.off()

        s.on(Socket.EVENT_CONNECT) {
            Log.d(TAG, "connect")
            val payload = JSONObject()
                .put("userId", userId)
                .put("displayName", displayName)
                .put("mobileNumber", mobileNumber)
            s.emit("presence-register", payload)
        }

        s.on("presence-registered") {
            Log.d(TAG, "presence-registered")
            s.emit("meeting-get-online-users")
        }

        s.on("meeting-online-users") { args ->
            Log.d(TAG, "meeting-online-users")
            val arr = args.firstOrNull() as? JSONArray ?: return@on
            val users = mutableListOf<OnlineUser>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                users += OnlineUser(
                    userId = o.optString("userId"),
                    displayName = o.optString("displayName"),
                    mobileNumber = o.optString("mobileNumber"),
                    socketId = o.optString("socketId")
                )
            }
            main.post { listener.onOnlineUsers(users) }
        }

        s.on("meeting-invite-received") { args ->
            Log.d(TAG, "meeting-invite-received")
            val o = args.firstOrNull() as? JSONObject ?: return@on
            val invite = MeetingInvite(
                meetingId = o.optString("meetingId"),
                fromName = o.optString("fromName"),
                fromUserId = o.optString("fromUserId"),
                joinUrl = o.optString("joinUrl")
            )
            main.post { listener.onInviteReceived(invite) }
        }

        s.on("meeting-invite-sent") {
            Log.d(TAG, "meeting-invite-sent")
        }

        s.on("meeting-invite-failed") { args ->
            val o = args.firstOrNull() as? JSONObject
            val msg = o?.optString("message") ?: "Invite failed"
            Log.e(TAG, "meeting-invite-failed: $msg")
            main.post { listener.onInviteFailed(msg) }
        }

        s.on(Socket.EVENT_CONNECT_ERROR) { args ->
            Log.e(TAG, "connect_error: ${args.firstOrNull()}")
        }

        s.connect()
    }

    fun refreshOnlineUsers() {
        socket?.emit("meeting-get-online-users")
    }

    fun disconnect() {
        try {
            socket?.off()
            socket?.disconnect()
        } catch (e: Exception) {
            Log.w(TAG, "disconnect error", e)
        }
        socket = null
    }

    companion object {
        private const val TAG = "Presence"
    }
}
