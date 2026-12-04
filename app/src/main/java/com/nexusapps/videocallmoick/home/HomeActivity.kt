package com.nexusapps.videocallmoick.home

import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.content.Intent
import android.media.MediaPlayer
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.animation.AccelerateDecelerateInterpolator
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.nexusapps.videocallmoick.R
import com.nexusapps.videocallmoick.auth.LoginActivity
import com.nexusapps.videocallmoick.auth.SessionStore
import com.nexusapps.videocallmoick.call.CallActivity
import com.nexusapps.videocallmoick.databinding.ActivityHomeBinding
import com.nexusapps.videocallmoick.databinding.BottomSheetSupervisorsBinding
import com.nexusapps.videocallmoick.databinding.DialogRingingBinding
import com.nexusapps.videocallmoick.net.ApiService
import com.nexusapps.videocallmoick.net.models.AuthBody
import com.nexusapps.videocallmoick.net.models.LogoutRequest
import com.nexusapps.videocallmoick.net.models.SupervisorItem
import com.nexusapps.videocallmoick.net.models.SupportCancelBody
import com.nexusapps.videocallmoick.net.models.SupportRequestBody
import com.nexusapps.videocallmoick.socket.MeetingInvite
import com.nexusapps.videocallmoick.socket.NotificationWebSocket
import com.nexusapps.videocallmoick.socket.OnlineUser
import com.nexusapps.videocallmoick.socket.PresenceSocketClient
import com.nexusapps.videocallmoick.util.LocationHelper
import kotlinx.coroutines.launch
import java.net.SocketTimeoutException
import java.net.UnknownHostException

class HomeActivity : AppCompatActivity(), PresenceSocketClient.Listener {

    private lateinit var binding: ActivityHomeBinding
    private lateinit var session: SessionStore
    private val api = ApiService.get()
    private val presence = PresenceSocketClient()
    private val locationHelper by lazy { LocationHelper(this) }
    private val mainHandler = Handler(Looper.getMainLooper())

    private var onlineUsers: List<OnlineUser> = emptyList()
    private var supervisors: List<SupervisorItem> = emptyList()
    private var sheet: BottomSheetDialog? = null
    private var ringingDialog: AlertDialog? = null
    private var mediaPlayer: MediaPlayer? = null
    private var rippleAnimator: ObjectAnimator? = null
    private var notificationWs: NotificationWebSocket? = null
    private var currentRequestId: String? = null
    private var ringTimeout: Runnable? = null
    private var approvalHandled = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        session = SessionStore.get(this)
        if (!session.hasSession) {
            goLogin()
            return
        }

        binding = ActivityHomeBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.tvWelcome.text = "Hello, ${session.user}"
        binding.btnLogout.setOnClickListener { logout() }
        binding.btnRequestSupport.setOnClickListener { loadSupervisors(showSheet = true) }

        connectPresence()
    }

    private fun connectPresence() {
        binding.tvStatus.text = getString(R.string.presence_connecting)
        presence.connect(
            userId = session.user.orEmpty(),
            displayName = session.user.orEmpty(),
            mobileNumber = session.mobileNumber.orEmpty(),
            listener = this
        )
    }

    override fun onOnlineUsers(users: List<OnlineUser>) {
        onlineUsers = users
        binding.tvStatus.text = getString(R.string.presence_connected) + " · ${users.size} online"
        sheet?.let { if (it.isShowing) refreshSheetList() }
    }

    override fun onInviteReceived(invite: MeetingInvite) {
        AlertDialog.Builder(this)
            .setTitle(R.string.video_invite_title)
            .setMessage("${invite.fromName} invited you to join a video call.")
            .setPositiveButton(R.string.join) { _, _ ->
                startActivity(
                    Intent(this, CallActivity::class.java)
                        .putExtra(CallActivity.EXTRA_MEETING_ID, invite.meetingId)
                        .putExtra(CallActivity.EXTRA_USERNAME, session.user)
                        .putExtra(CallActivity.EXTRA_IS_INVITED, true)
                )
            }
            .setNegativeButton(R.string.decline, null)
            .show()
    }

    override fun onInviteFailed(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    private fun loadSupervisors(showSheet: Boolean) {
        lifecycleScope.launch {
            try {
                val response = api.supervisors(
                    AuthBody(session.user.orEmpty(), session.password.orEmpty())
                )
                when (response.code()) {
                    401, 403, 498 -> {
                        Toast.makeText(this@HomeActivity, "Session expired. Please log in again.", Toast.LENGTH_LONG).show()
                        forceLogoutLocal()
                        return@launch
                    }
                    in 500..599 -> {
                        Toast.makeText(this@HomeActivity, "Server is not responding", Toast.LENGTH_SHORT).show()
                        return@launch
                    }
                }
                if (!response.isSuccessful) {
                    Toast.makeText(this@HomeActivity, "Failed (${response.code()})", Toast.LENGTH_SHORT).show()
                    return@launch
                }
                val body = response.body()
                if (body?.error == true) {
                    Toast.makeText(this@HomeActivity, body.message ?: "Error", Toast.LENGTH_SHORT).show()
                    return@launch
                }
                supervisors = body?.data.orEmpty()
                if (supervisors.isEmpty()) {
                    Toast.makeText(this@HomeActivity, getString(R.string.no_supervisor), Toast.LENGTH_SHORT).show()
                    return@launch
                }
                if (showSheet) showSupervisorSheet()
            } catch (e: SocketTimeoutException) {
                Toast.makeText(this@HomeActivity, "Server connection timed out", Toast.LENGTH_SHORT).show()
            } catch (e: UnknownHostException) {
                Toast.makeText(this@HomeActivity, "Server connection timed out", Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Toast.makeText(this@HomeActivity, e.message ?: "Error", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun showSupervisorSheet() {
        if (sheet?.isShowing == true) {
            refreshSheetList()
            return
        }
        sheet?.dismiss()
        val dialog = BottomSheetDialog(this)
        val sheetBinding = BottomSheetSupervisorsBinding.inflate(LayoutInflater.from(this))
        dialog.setContentView(sheetBinding.root)
        dialog.setCancelable(false)
        dialog.setCanceledOnTouchOutside(false)

        val adapter = SupervisorAdapter { item ->
            dialog.dismiss()
            sheet = null
            startSupportRequest(item)
        }
        sheetBinding.rvSupervisors.layoutManager = LinearLayoutManager(this)
        sheetBinding.rvSupervisors.adapter = adapter
        adapter.submit(supervisors, onlineUsers)
        sheetBinding.tvEmpty.visibility =
            if (supervisors.isEmpty()) android.view.View.VISIBLE else android.view.View.GONE

        sheetBinding.btnRefresh.setOnClickListener {
            dialog.dismiss()
            sheet = null
            loadSupervisors(showSheet = true)
        }

        // Allow dismiss via back by making cancelable after show for UX — spec says non-cancelable.
        // Keep non-cancelable; user picks a supervisor or refreshes. Add a close via refresh-only.
        // Provide back: allow cancelable false but add nothing — user taps outside blocked.
        // Spec: non-cancelable. OK.

        sheet = dialog
        dialog.show()
    }

    private fun refreshSheetList() {
        val rv = sheet?.findViewById<androidx.recyclerview.widget.RecyclerView>(R.id.rvSupervisors)
        (rv?.adapter as? SupervisorAdapter)?.submit(supervisors, onlineUsers)
    }

    private fun startSupportRequest(supervisor: SupervisorItem) {
        lifecycleScope.launch {
            try {
                val (lat, lng) = locationHelper.latLngOrNull()
                val response = api.supportRequest(
                    SupportRequestBody(
                        jUsername = session.user.orEmpty(),
                        jPassword = session.password.orEmpty(),
                        recipient = supervisor.name.orEmpty(),
                        jobId = null,
                        latitude = lat,
                        longitude = lng,
                        siteId = null
                    )
                )
                if (isSessionExpired(response.code())) return@launch
                val body = response.body()
                if (!response.isSuccessful || body?.error == true) {
                    Toast.makeText(
                        this@HomeActivity,
                        body?.message ?: "Request failed",
                        Toast.LENGTH_SHORT
                    ).show()
                    return@launch
                }
                currentRequestId = body?.data?.requestId
                if (currentRequestId.isNullOrBlank()) {
                    Toast.makeText(this@HomeActivity, "Missing requestId", Toast.LENGTH_SHORT).show()
                    return@launch
                }
                showRinging(supervisor)
            } catch (e: Exception) {
                Toast.makeText(this@HomeActivity, e.message ?: "Error", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun showRinging(supervisor: SupervisorItem) {
        approvalHandled = false
        val dialogBinding = DialogRingingBinding.inflate(LayoutInflater.from(this))
        val name = supervisor.name.orEmpty()
        dialogBinding.tvName.text = name
        dialogBinding.tvAvatar.text = name.firstOrNull()?.uppercaseChar()?.toString() ?: "?"

        rippleAnimator = ObjectAnimator.ofPropertyValuesHolder(
            dialogBinding.ripple,
            PropertyValuesHolder.ofFloat("scaleX", 1f, 1.35f),
            PropertyValuesHolder.ofFloat("scaleY", 1f, 1.35f),
            PropertyValuesHolder.ofFloat("alpha", 0.7f, 0.15f)
        ).apply {
            duration = 1200
            repeatCount = ObjectAnimator.INFINITE
            repeatMode = ObjectAnimator.RESTART
            interpolator = AccelerateDecelerateInterpolator()
            start()
        }

        mediaPlayer = MediaPlayer.create(this, R.raw.call_ringing)?.apply {
            isLooping = true
            start()
        }

        val dialog = AlertDialog.Builder(this)
            .setView(dialogBinding.root)
            .setCancelable(false)
            .create()
        dialogBinding.btnCancel.setOnClickListener { cancelRinging(userCancel = true) }
        ringingDialog = dialog
        dialog.show()

        openNotificationWs()

        ringTimeout = Runnable {
            cancelRinging(userCancel = false, missed = true)
        }
        mainHandler.postDelayed(ringTimeout!!, 60_000L)
    }

    private fun openNotificationWs() {
        notificationWs?.close()
        val ws = NotificationWebSocket()
        notificationWs = ws
        ws.connect(session.user.orEmpty(), session.password.orEmpty(), object : NotificationWebSocket.Callback {
            override fun onDeclined() {
                if (approvalHandled) return
                approvalHandled = true
                teardownRinging()
                Toast.makeText(this@HomeActivity, "Call is rejected", Toast.LENGTH_SHORT).show()
            }

            override fun onApproved(meetingId: String) {
                if (approvalHandled) return
                approvalHandled = true
                teardownRinging()
                startActivity(
                    Intent(this@HomeActivity, CallActivity::class.java)
                        .putExtra(CallActivity.EXTRA_MEETING_ID, meetingId)
                        .putExtra(CallActivity.EXTRA_USERNAME, session.user)
                        .putExtra(CallActivity.EXTRA_IS_INVITED, false)
                )
            }

            override fun onError(message: String) {
                // Keep ringing; timeout / cancel still apply
            }
        })
    }

    private fun cancelRinging(userCancel: Boolean, missed: Boolean = false) {
        if (approvalHandled) return
        approvalHandled = true
        val requestId = currentRequestId
        teardownRinging()
        if (requestId.isNullOrBlank()) return
        lifecycleScope.launch {
            try {
                val body = SupportCancelBody(
                    requestId = requestId,
                    jUsername = session.user.orEmpty(),
                    jPassword = session.password.orEmpty()
                )
                if (missed) {
                    api.missedSupportRequest(body)
                    Toast.makeText(this@HomeActivity, "SU is not picking up the call", Toast.LENGTH_SHORT).show()
                } else if (userCancel) {
                    api.cancelSupportRequest(body)
                }
            } catch (_: Exception) {
            }
        }
    }

    private fun teardownRinging() {
        ringTimeout?.let { mainHandler.removeCallbacks(it) }
        ringTimeout = null
        rippleAnimator?.cancel()
        rippleAnimator = null
        try {
            mediaPlayer?.stop()
            mediaPlayer?.release()
        } catch (_: Exception) {
        }
        mediaPlayer = null
        ringingDialog?.dismiss()
        ringingDialog = null
        notificationWs?.close()
        notificationWs = null
    }

    private fun isSessionExpired(code: Int): Boolean {
        if (code == 400 || code == 401 || code == 404 || code == 498) {
            Toast.makeText(this, "Session expired. Please log in again.", Toast.LENGTH_LONG).show()
            forceLogoutLocal()
            return true
        }
        return false
    }

    private fun logout() {
        lifecycleScope.launch {
            try {
                api.logout(LogoutRequest(session.user.orEmpty(), session.password.orEmpty()))
            } catch (_: Exception) {
            }
            forceLogoutLocal()
        }
    }

    private fun forceLogoutLocal() {
        presence.disconnect()
        teardownRinging()
        session.clear()
        goLogin()
    }

    private fun goLogin() {
        startActivity(
            Intent(this, LoginActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        )
        finish()
    }

    override fun onDestroy() {
        presence.disconnect()
        teardownRinging()
        sheet?.dismiss()
        super.onDestroy()
    }
}
