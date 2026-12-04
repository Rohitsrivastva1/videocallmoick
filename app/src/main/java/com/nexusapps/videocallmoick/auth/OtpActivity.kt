package com.nexusapps.videocallmoick.auth

import android.content.Intent
import android.os.Bundle
import android.os.CountDownTimer
import android.view.View
import android.widget.Toast
import androidx.activity.viewModels
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.nexusapps.videocallmoick.databinding.ActivityOtpBinding
import com.nexusapps.videocallmoick.home.HomeActivity

class OtpActivity : AppCompatActivity() {

    private lateinit var binding: ActivityOtpBinding
    private val viewModel: OtpViewModel by viewModels()
    private var timer: CountDownTimer? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityOtpBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val user = intent.getStringExtra(EXTRA_USER).orEmpty()
        val hashed = intent.getStringExtra(EXTRA_HASHED).orEmpty()
        val deviceId = intent.getStringExtra(EXTRA_DEVICE_ID).orEmpty()
        val message = intent.getStringExtra(EXTRA_MESSAGE)
        val seconds = intent.getIntExtra(EXTRA_TIMER, 60)

        binding.tvMessage.text = message.orEmpty()
        startTimer(seconds)

        binding.btnVerify.setOnClickListener {
            val otp = binding.etOtp.text?.toString()?.trim().orEmpty()
            if (otp.isBlank()) {
                Toast.makeText(this, "Enter OTP", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            viewModel.loginWithOtp(user, hashed, deviceId, otp)
        }

        viewModel.events.observe(this) { event ->
            when (event) {
                OtpUiEvent.Loading -> {
                    binding.progress.visibility = View.VISIBLE
                    binding.btnVerify.isEnabled = false
                }
                OtpUiEvent.Success -> {
                    binding.progress.visibility = View.GONE
                    startActivity(
                        Intent(this, HomeActivity::class.java)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                    )
                    finish()
                }
                is OtpUiEvent.Error -> {
                    binding.progress.visibility = View.GONE
                    binding.btnVerify.isEnabled = true
                    AlertDialog.Builder(this)
                        .setMessage(event.message)
                        .setPositiveButton(android.R.string.ok, null)
                        .show()
                }
                is OtpUiEvent.NeedsSecuritySetup -> {
                    binding.progress.visibility = View.GONE
                    binding.btnVerify.isEnabled = true
                    AlertDialog.Builder(this)
                        .setMessage(event.message)
                        .setPositiveButton(android.R.string.ok) { _, _ -> finish() }
                        .setCancelable(false)
                        .show()
                }
            }
        }
    }

    private fun startTimer(seconds: Int) {
        timer?.cancel()
        timer = object : CountDownTimer(seconds * 1000L, 1000L) {
            override fun onTick(millisUntilFinished: Long) {
                binding.tvTimer.text = "Resend available in ${millisUntilFinished / 1000}s"
            }

            override fun onFinish() {
                binding.tvTimer.text = "You can go back and resend OTP"
            }
        }.start()
    }

    override fun onDestroy() {
        timer?.cancel()
        super.onDestroy()
    }

    companion object {
        const val EXTRA_USER = "user"
        const val EXTRA_HASHED = "hashed"
        const val EXTRA_DEVICE_ID = "deviceId"
        const val EXTRA_MESSAGE = "message"
        const val EXTRA_TIMER = "timer"
    }
}
