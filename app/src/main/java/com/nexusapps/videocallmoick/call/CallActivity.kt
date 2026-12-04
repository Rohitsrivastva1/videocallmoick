package com.nexusapps.videocallmoick.call

import android.Manifest
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.nexusapps.videocallmoick.databinding.ActivityCallBinding
import com.nexusapps.videocallmoick.socket.MeetingSocketClient
import com.nexusapps.videocallmoick.util.LocationHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

class CallActivity : AppCompatActivity(), MeetingSocketClient.Listener {

    private lateinit var binding: ActivityCallBinding
    private lateinit var meetingId: String
    private lateinit var username: String
    private var isInvited = false

    private val meetingSocket = MeetingSocketClient()
    private var webRtcManager: WebRtcManager? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val locationHelper by lazy { LocationHelper(this) }

    private var roomId: String = ""
    private var selfId: String = ""
    private var isLeaving = false
    private var reconnectTries = 0
    private var socketConnectedOnce = false

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        val granted = result[Manifest.permission.CAMERA] == true &&
            result[Manifest.permission.RECORD_AUDIO] == true
        if (granted) {
            startCallPipeline()
        } else {
            Toast.makeText(this, "Camera and microphone are required", Toast.LENGTH_LONG).show()
            finish()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).let {
            it.hide(WindowInsetsCompat.Type.systemBars())
            it.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }

        binding = ActivityCallBinding.inflate(layoutInflater)
        setContentView(binding.root)

        meetingId = intent.getStringExtra(EXTRA_MEETING_ID).orEmpty()
        username = intent.getStringExtra(EXTRA_USERNAME).orEmpty()
        isInvited = intent.getBooleanExtra(EXTRA_IS_INVITED, false)
        roomId = meetingId

        if (meetingId.isBlank() || username.isBlank()) {
            Toast.makeText(this, "Missing meeting info", Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        binding.btnMic.setOnClickListener {
            val on = webRtcManager?.toggleMic() ?: return@setOnClickListener
            binding.btnMic.alpha = if (on) 1f else 0.4f
        }
        binding.btnCamera.setOnClickListener {
            val on = webRtcManager?.toggleCamera() ?: return@setOnClickListener
            binding.btnCamera.alpha = if (on) 1f else 0.4f
        }
        binding.btnSwitchCamera.setOnClickListener { webRtcManager?.switchCamera() }
        binding.btnSpeaker.setOnClickListener {
            val on = webRtcManager?.toggleSpeaker() ?: return@setOnClickListener
            binding.btnSpeaker.alpha = if (on) 1f else 0.4f
        }
        binding.btnEnd.setOnClickListener { leaveCall() }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                leaveCall()
            }
        })

        ensurePermissions()
    }

    private fun ensurePermissions() {
        val needed = listOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
            .filter {
                ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
            }
        if (needed.isEmpty()) {
            startCallPipeline()
        } else {
            permissionLauncher.launch(needed.toTypedArray())
        }
    }

    private fun startCallPipeline() {
        try {
            initializeWebRTC()
            mainHandler.postDelayed({ createOrJoinMeeting() }, 1000L)
        } catch (t: Throwable) {
            android.util.Log.e("CallActivity", "Failed to start call", t)
            Toast.makeText(this, "Failed to start call: ${t.message}", Toast.LENGTH_LONG).show()
            finish()
        }
    }

    private fun initializeWebRTC() {
        webRtcManager = WebRtcManager(
            appContext = applicationContext,
            localRenderer = binding.localRenderer,
            remoteRenderer = binding.remoteRenderer,
            screenShareRenderer = binding.screenShareRenderer,
            callbacks = object : WebRtcManager.Callbacks {
                override fun emitConnectTransport(transportId: String, dtlsParameters: String) {
                    meetingSocket.emitConnectTransport(transportId, dtlsParameters)
                }

                override fun produceBlocking(
                    transportId: String,
                    kind: String,
                    rtpParameters: String,
                    appData: String,
                    roomId: String
                ): String? = meetingSocket.produceBlocking(
                    transportId, kind, rtpParameters, appData, roomId
                )

                override fun emitCreateTransport(direction: String) {
                    meetingSocket.emitCreateTransport(roomId, direction)
                }

                override fun emitConsume(transportId: String, producerId: String, rtpCapabilities: String) {
                    meetingSocket.emitConsume(transportId, producerId, rtpCapabilities)
                }

                override fun emitResumeConsumer(consumerId: String) {
                    meetingSocket.emitResumeConsumer(consumerId)
                }

                override fun emitCameraStatus(cameraOn: Boolean) {
                    meetingSocket.emitCameraStatus(roomId, cameraOn)
                }

                override fun emitMicStatus(micOn: Boolean) {
                    meetingSocket.emitMicStatus(roomId, micOn)
                }

                override fun onScreenShareMode(enabled: Boolean) {
                    runOnUiThread {
                        if (enabled) {
                            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                            binding.screenShareRenderer.visibility = View.VISIBLE
                            binding.remoteRenderer.visibility = View.GONE
                        } else {
                            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                            binding.screenShareRenderer.visibility = View.GONE
                            binding.remoteRenderer.visibility = View.VISIBLE
                        }
                    }
                }

                override fun onRemoteCameraOff(name: String) {
                    runOnUiThread {
                        binding.remoteRenderer.visibility = View.INVISIBLE
                        binding.tvRemotePlaceholder.visibility = View.VISIBLE
                        binding.tvRemotePlaceholder.text =
                            name.firstOrNull()?.uppercaseChar()?.toString() ?: "?"
                    }
                }

                override fun onRemoteCameraOn() {
                    runOnUiThread {
                        binding.tvRemotePlaceholder.visibility = View.GONE
                        binding.remoteRenderer.visibility = View.VISIBLE
                    }
                }
            }
        )
        webRtcManager?.initialize()
    }

    private fun createOrJoinMeeting() {
        meetingSocket.connect(this)
        socketConnectedOnce = true
        // Small delay so socket can connect before emit
        mainHandler.postDelayed({
            if (isInvited) {
                meetingSocket.emitJoin(meetingId, username)
            } else {
                meetingSocket.emitCheckRoom(meetingId)
            }
        }, 500L)
    }

    override fun onCheckRoomResult(roomId: String, exists: Boolean, message: String) {
        if (exists) {
            meetingSocket.emitJoin(roomId, username)
        } else {
            Toast.makeText(this, message.ifBlank { "Room not found" }, Toast.LENGTH_LONG).show()
            leaveCall()
        }
    }

    override fun onJoined(
        roomId: String,
        selfId: String,
        routerRtpCapabilities: String,
        existingProducers: JSONArray,
        participants: JSONArray
    ) {
        this.roomId = roomId
        this.selfId = selfId
        reconnectTries = 0
        webRtcManager?.onJoined(roomId, selfId, routerRtpCapabilities)

        scope.launch {
            val loc = locationHelper.currentOrNull() ?: locationHelper.lastKnownOrNull()
            if (loc != null) {
                meetingSocket.emitLocationUpdate(
                    roomId = roomId,
                    participantId = selfId,
                    participantName = username,
                    latitude = loc.latitude,
                    longitude = loc.longitude,
                    accuracy = loc.accuracy
                )
            }
        }

        for (i in 0 until existingProducers.length()) {
            val o = existingProducers.optJSONObject(i) ?: continue
            onNewProducer(
                producerId = o.optString("producerId"),
                participantId = o.optString("participantId"),
                participantName = o.optString("participantName"),
                kind = o.optString("kind"),
                appData = o.optJSONObject("appData")
            )
        }
    }

    override fun onTransportCreated(direction: String, options: JSONObject) {
        // Mediasoup work off the socket thread — already on main via MeetingSocketClient
        webRtcManager?.onTransportCreated(direction, options)
    }

    override fun onTransportConnected(transportId: String) {
        // no-op
    }

    override fun onNewProducer(
        producerId: String,
        participantId: String,
        participantName: String,
        kind: String,
        appData: JSONObject?
    ) {
        webRtcManager?.onNewProducer(producerId, participantId, kind, appData)
    }

    override fun onConsumed(
        consumerId: String,
        producerId: String,
        kind: String,
        rtpParameters: String
    ) {
        webRtcManager?.onConsumed(consumerId, producerId, kind, rtpParameters)
    }

    override fun onConsumerResumed() {
        webRtcManager?.onConsumerResumed()
    }

    override fun onParticipantLeft(peerId: String, participantName: String) {
        Toast.makeText(this, "Meeting has been ended by the supervisor.", Toast.LENGTH_LONG).show()
        leaveCall()
    }

    override fun onParticipantJoined(peerId: String, participantName: String) {
        // no-op
    }

    override fun onCameraStatus(participantId: String, participantName: String, cameraOn: Boolean) {
        webRtcManager?.onRemoteCameraStatus(participantId, participantName, cameraOn)
    }

    override fun onMicStatus(participantId: String, participantName: String, micOn: Boolean) {
        if (participantId == selfId) return
        binding.ivRemoteMic.visibility = View.VISIBLE
        binding.ivRemoteMic.alpha = if (micOn) 1f else 0.35f
    }

    override fun onProducerClosed(producerId: String) {
        webRtcManager?.onProducerClosed(producerId)
    }

    override fun onScreenShareStarted() {
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
        binding.screenShareRenderer.visibility = View.VISIBLE
        binding.remoteRenderer.visibility = View.GONE
    }

    override fun onHostMutedYou() {
        webRtcManager?.forceMuteMic()
        binding.btnMic.alpha = 0.4f
        Toast.makeText(this, "You have been muted by the host", Toast.LENGTH_SHORT).show()
    }

    override fun onRemovedByHost(reason: String) {
        Toast.makeText(this, reason.ifBlank { "Removed by host" }, Toast.LENGTH_LONG).show()
        leaveCall()
    }

    override fun onMeetingEnded() {
        Toast.makeText(this, "Supervisor has ended the call.", Toast.LENGTH_LONG).show()
        leaveCall()
    }

    override fun onMeetingError(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    override fun onDisconnected(reason: String?) {
        if (isLeaving) return
        val r = reason.orEmpty().lowercase()
        val recoverable = r.contains("transport") || r.contains("timeout") || r.contains("network")
        if (recoverable && reconnectTries < 3) {
            reconnectTries++
            mainHandler.postDelayed({
                if (isLeaving) return@postDelayed
                meetingSocket.connect(this)
                mainHandler.postDelayed({
                    meetingSocket.emitJoin(meetingId, username)
                }, 500L)
            }, 3000L)
        } else {
            Toast.makeText(this, "Call ended", Toast.LENGTH_SHORT).show()
            leaveCall()
        }
    }

    private fun leaveCall() {
        if (isLeaving) return
        isLeaving = true
        try {
            meetingSocket.emitLeave(roomId.ifBlank { meetingId }, selfId)
        } catch (_: Exception) {
        }
        mainHandler.postDelayed({
            try {
                meetingSocket.disconnect()
            } catch (_: Exception) {
            }
            try {
                webRtcManager?.dispose()
            } catch (_: Exception) {
            }
            webRtcManager = null
            finish()
        }, 300L)
    }

    override fun onDestroy() {
        scope.cancel()
        mainHandler.removeCallbacksAndMessages(null)
        if (!isLeaving) {
            isLeaving = true
            meetingSocket.disconnect()
            webRtcManager?.dispose()
        }
        super.onDestroy()
    }

    companion object {
        const val EXTRA_MEETING_ID = "MEETING_ID"
        const val EXTRA_USERNAME = "username"
        const val EXTRA_IS_INVITED = "IS_INVITED"
    }
}
