package com.nexusapps.videocallmoick.socket

import android.os.Handler
import android.os.Looper
import android.util.Log
import com.nexusapps.videocallmoick.config.ServerConfig
import io.socket.client.Socket
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

class MeetingSocketClient {

    interface Listener {
        fun onJoined(
            roomId: String,
            selfId: String,
            routerRtpCapabilities: String,
            existingProducers: JSONArray,
            participants: JSONArray
        )
        fun onCheckRoomResult(roomId: String, exists: Boolean, message: String)
        fun onTransportCreated(direction: String, options: JSONObject)
        fun onTransportConnected(transportId: String)
        fun onNewProducer(
            producerId: String,
            participantId: String,
            participantName: String,
            kind: String,
            appData: JSONObject?
        )
        fun onConsumed(
            consumerId: String,
            producerId: String,
            kind: String,
            rtpParameters: String
        )
        fun onConsumerResumed()
        fun onParticipantLeft(peerId: String, participantName: String)
        fun onParticipantJoined(peerId: String, participantName: String)
        fun onCameraStatus(participantId: String, participantName: String, cameraOn: Boolean)
        fun onMicStatus(participantId: String, participantName: String, micOn: Boolean)
        fun onProducerClosed(producerId: String)
        fun onScreenShareStarted()
        fun onHostMutedYou()
        fun onRemovedByHost(reason: String)
        fun onMeetingEnded()
        fun onMeetingError(message: String)
        fun onDisconnected(reason: String?)
    }

    private val main = Handler(Looper.getMainLooper())
    private var socket: Socket? = null
    private var listener: Listener? = null
    private var intentionalLeave = false

    fun connect(listener: Listener) {
        this.listener = listener
        intentionalLeave = false
        disconnect(keepListener = true)
        val s = SocketFactory.create(ServerConfig.MEETING_SOCKET_URL, ServerConfig.MEETING_PATH)
        socket = s
        s.off()
        registerListeners(s)
        s.connect()
    }

    private fun registerListeners(s: Socket) {
        s.on(Socket.EVENT_CONNECT) {
            Log.d(TAG, "connect")
        }

        s.on("meeting-check-room-result") { args ->
            Log.d(TAG, "meeting-check-room-result")
            val o = args.firstOrNull() as? JSONObject ?: return@on
            main.post {
                listener?.onCheckRoomResult(
                    o.optString("roomId"),
                    o.optBoolean("exists"),
                    o.optString("message")
                )
            }
        }

        s.on("meeting-joined") { args ->
            Log.d(TAG, "meeting-joined")
            val o = args.firstOrNull() as? JSONObject ?: return@on
            val caps = o.opt("routerRtpCapabilities")
            val capsStr = when (caps) {
                is JSONObject -> caps.toString()
                is String -> caps
                else -> "{}"
            }
            main.post {
                listener?.onJoined(
                    roomId = o.optString("roomId"),
                    selfId = o.optString("selfId"),
                    routerRtpCapabilities = capsStr,
                    existingProducers = o.optJSONArray("existingProducers") ?: JSONArray(),
                    participants = o.optJSONArray("participants") ?: JSONArray()
                )
            }
        }

        s.on("meeting-webrtc-transport-created") { args ->
            Log.d(TAG, "meeting-webrtc-transport-created")
            val o = args.firstOrNull() as? JSONObject ?: return@on
            val direction = o.optString("direction")
            val options = o.optJSONObject("transportOptions") ?: return@on
            // Hop off socket thread for mediasoup work
            main.post { listener?.onTransportCreated(direction, options) }
        }

        s.on("meeting-transport-connected") { args ->
            Log.d(TAG, "meeting-transport-connected")
            val o = args.firstOrNull() as? JSONObject ?: return@on
            main.post { listener?.onTransportConnected(o.optString("transportId")) }
        }

        s.on("meeting-new-producer") { args ->
            Log.d(TAG, "meeting-new-producer")
            val o = args.firstOrNull() as? JSONObject ?: return@on
            main.post {
                listener?.onNewProducer(
                    producerId = o.optString("producerId"),
                    participantId = o.optString("participantId"),
                    participantName = o.optString("participantName"),
                    kind = o.optString("kind"),
                    appData = o.optJSONObject("appData")
                )
            }
        }

        s.on("meeting-consumed") { args ->
            Log.d(TAG, "meeting-consumed")
            val o = args.firstOrNull() as? JSONObject ?: return@on
            val rtp = o.opt("rtpParameters")
            val rtpStr = when (rtp) {
                is JSONObject -> rtp.toString()
                is String -> rtp
                else -> "{}"
            }
            main.post {
                listener?.onConsumed(
                    consumerId = o.optString("consumerId"),
                    producerId = o.optString("producerId"),
                    kind = o.optString("kind"),
                    rtpParameters = rtpStr
                )
            }
        }

        s.on("meeting-consumer-resumed") { args ->
            Log.d(TAG, "meeting-consumer-resumed")
            main.post { listener?.onConsumerResumed() }
        }

        s.on("meeting-participant-joined") { args ->
            Log.d(TAG, "meeting-participant-joined")
            val o = args.firstOrNull() as? JSONObject ?: return@on
            main.post {
                listener?.onParticipantJoined(o.optString("peerId"), o.optString("participantName"))
            }
        }

        s.on("meeting-participant-left") { args ->
            Log.d(TAG, "meeting-participant-left")
            val o = args.firstOrNull() as? JSONObject ?: return@on
            main.post {
                listener?.onParticipantLeft(o.optString("peerId"), o.optString("participantName"))
            }
        }

        s.on("participant-camera-status") { args ->
            Log.d(TAG, "participant-camera-status")
            val o = args.firstOrNull() as? JSONObject ?: return@on
            main.post {
                listener?.onCameraStatus(
                    o.optString("participantId"),
                    o.optString("participantName"),
                    o.optBoolean("cameraOn")
                )
            }
        }

        s.on("participant-mic-status") { args ->
            Log.d(TAG, "participant-mic-status")
            val o = args.firstOrNull() as? JSONObject ?: return@on
            main.post {
                listener?.onMicStatus(
                    o.optString("participantId"),
                    o.optString("participantName"),
                    o.optBoolean("micOn")
                )
            }
        }

        s.on("meeting-producer-closed") { args ->
            Log.d(TAG, "meeting-producer-closed")
            val o = args.firstOrNull() as? JSONObject ?: return@on
            main.post { listener?.onProducerClosed(o.optString("producerId")) }
        }

        s.on("screen-share-started") {
            Log.d(TAG, "screen-share-started")
            main.post { listener?.onScreenShareStarted() }
        }

        s.on("host-muted-you") {
            Log.d(TAG, "host-muted-you")
            main.post { listener?.onHostMutedYou() }
        }

        s.on("removed-by-host") { args ->
            Log.d(TAG, "removed-by-host")
            val o = args.firstOrNull() as? JSONObject
            val reason = o?.optString("reason") ?: "Removed by host"
            main.post { listener?.onRemovedByHost(reason) }
        }

        s.on("meeting-ended") {
            Log.d(TAG, "meeting-ended")
            main.post { listener?.onMeetingEnded() }
        }

        s.on("meeting-error") { args ->
            val o = args.firstOrNull() as? JSONObject
            val msg = o?.optString("message") ?: "Meeting error"
            Log.e(TAG, "meeting-error: $msg")
            main.post { listener?.onMeetingError(msg) }
        }

        s.on("notify") { args -> Log.d(TAG, "notify: ${args.firstOrNull()}") }
        s.on("debug") { args -> Log.d(TAG, "debug: ${args.firstOrNull()}") }

        s.on(Socket.EVENT_DISCONNECT) { args ->
            val reason = args.firstOrNull()?.toString()
            Log.w(TAG, "disconnect: $reason intentional=$intentionalLeave")
            if (intentionalLeave) return@on
            main.post { listener?.onDisconnected(reason) }
        }

        s.on(Socket.EVENT_CONNECT_ERROR) { args ->
            Log.e(TAG, "connect_error: ${args.firstOrNull()}")
        }
    }

    fun emitCheckRoom(roomId: String) {
        socket?.emit("meeting-check-room", JSONObject().put("roomId", roomId))
    }

    fun emitJoin(roomId: String, user: String) {
        val payload = JSONObject()
            .put("roomId", roomId)
            .put("displayName", user)
            .put("hostIntent", false)
            .put("mode", "video")
            .put("userId", user)
        socket?.emit("meeting-join", payload)
    }

    fun emitCreateTransport(roomId: String, direction: String) {
        socket?.emit(
            "meeting-create-webrtc-transport",
            JSONObject().put("roomId", roomId).put("direction", direction)
        )
    }

    fun emitConnectTransport(transportId: String, dtlsParameters: String) {
        val dtls = try {
            JSONObject(dtlsParameters)
        } catch (_: Exception) {
            dtlsParameters
        }
        socket?.emit(
            "meeting-connect-transport",
            JSONObject().put("transportId", transportId).put("dtlsParameters", dtls)
        )
    }

    /**
     * Blocking produce handshake — must NOT run on the socket thread.
     * Registers a one-shot meeting-produced listener, emits, waits up to 10s.
     */
    fun produceBlocking(
        transportId: String,
        kind: String,
        rtpParameters: String,
        appData: String,
        roomId: String
    ): String? {
        val s = socket ?: return null
        val latch = CountDownLatch(1)
        val result = AtomicReference<String?>(null)

        val producedListener = io.socket.emitter.Emitter.Listener { args ->
            try {
                val o = args.firstOrNull() as? JSONObject ?: return@Listener
                val respKind = o.optString("kind")
                val producerId = o.optString("producerId")
                Log.d(TAG, "meeting-produced kind=$respKind producerId=$producerId (waiting for $kind)")
                if (respKind == kind && producerId.isNotBlank()) {
                    result.set(producerId)
                    latch.countDown()
                }
            } catch (e: Exception) {
                Log.e(TAG, "meeting-produced parse", e)
            }
        }

        try {
            s.on("meeting-produced", producedListener)
            val rtp = try {
                JSONObject(rtpParameters)
            } catch (_: Exception) {
                rtpParameters
            }
            val app = try {
                JSONObject(appData)
            } catch (_: Exception) {
                appData
            }
            val payload = JSONObject()
                .put("transportId", transportId)
                .put("kind", kind)
                .put("rtpParameters", rtp)
                .put("appData", app)
                .put("roomId", roomId)
            Log.i(TAG, "emit meeting-produce kind=$kind transportId=$transportId roomId=$roomId")
            s.emit("meeting-produce", payload)
            val ok = latch.await(10, TimeUnit.SECONDS)
            if (!ok) {
                Log.e(TAG, "meeting-produce TIMEOUT kind=$kind transportId=$transportId")
            }
        } finally {
            s.off("meeting-produced", producedListener)
        }
        return result.get()
    }

    fun emitConsume(transportId: String, producerId: String, rtpCapabilities: String) {
        val caps = try {
            JSONObject(rtpCapabilities)
        } catch (_: Exception) {
            rtpCapabilities
        }
        socket?.emit(
            "meeting-consume",
            JSONObject()
                .put("transportId", transportId)
                .put("producerId", producerId)
                .put("rtpCapabilities", caps)
        )
    }

    fun emitResumeConsumer(consumerId: String) {
        socket?.emit("meeting-resume-consumer", JSONObject().put("consumerId", consumerId))
    }

    fun emitCameraStatus(roomId: String, cameraOn: Boolean) {
        socket?.emit(
            "participant-camera-status",
            JSONObject().put("roomId", roomId).put("cameraOn", cameraOn)
        )
    }

    fun emitMicStatus(roomId: String, micOn: Boolean) {
        socket?.emit(
            "participant-mic-status",
            JSONObject().put("roomId", roomId).put("micOn", micOn)
        )
    }

    fun emitLocationUpdate(
        roomId: String,
        participantId: String,
        participantName: String,
        latitude: Double,
        longitude: Double,
        accuracy: Float
    ) {
        socket?.emit(
            "participant-location-update",
            JSONObject()
                .put("roomId", roomId)
                .put("participantId", participantId)
                .put("participantName", participantName)
                .put("latitude", latitude)
                .put("longitude", longitude)
                .put("accuracy", accuracy.toDouble())
                .put("updatedAt", System.currentTimeMillis())
        )
    }

    fun emitLeave(roomId: String, participantId: String) {
        intentionalLeave = true
        socket?.emit(
            "meeting-leave",
            JSONObject().put("roomId", roomId).put("participantId", participantId)
        )
    }

    fun disconnect(keepListener: Boolean = false) {
        intentionalLeave = true
        try {
            socket?.off()
            socket?.disconnect()
        } catch (e: Exception) {
            Log.w(TAG, "disconnect error", e)
        }
        socket = null
        if (!keepListener) listener = null
    }

    companion object {
        private const val TAG = "Mediasoup"
    }
}
