package com.nexusapps.videocallmoick.auth

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.nexusapps.videocallmoick.config.ServerConfig
import com.nexusapps.videocallmoick.config.ServerSetupActivity
import com.nexusapps.videocallmoick.databinding.ActivityLoginBinding
import com.nexusapps.videocallmoick.home.HomeActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class LoginActivity : AppCompatActivity() {

    private lateinit var binding: ActivityLoginBinding
    private val viewModel: LoginViewModel by viewModels()
    private var uiReady = false

    private val locationPermission = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { /* location optional for login */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ServerConfig.init(this)

        // Draw login UI immediately — EncryptedSharedPreferences keygen stays off the UI thread.
        binding = ActivityLoginBinding.inflate(layoutInflater)
        setContentView(binding.root)
        uiReady = true
        binding.progress.visibility = View.VISIBLE
        binding.btnSendOtp.isEnabled = false

        requestLocationIfNeeded()
        refreshServerSummary()
        bindClicks()

        lifecycleScope.launch {
            val hasSession = withContext(Dispatchers.IO) {
                SessionStore.get(this@LoginActivity).hasSession
            }
            if (!isFinishing && hasSession) {
                startActivity(Intent(this@LoginActivity, HomeActivity::class.java))
                finish()
                return@launch
            }
            if (::binding.isInitialized) {
                observeEvents()
                binding.progress.visibility = View.GONE
                binding.btnSendOtp.isEnabled = true
                if (ServerConfig.isConfigured) {
                    viewModel.fetchCaptcha(binding.etUsername.text?.toString().orEmpty())
                }
            }
        }
    }

    private fun bindClicks() {
        binding.btnConfigureServer.setOnClickListener {
            startActivity(Intent(this, ServerSetupActivity::class.java))
        }

        binding.btnRefreshCaptcha.setOnClickListener {
            if (!ensureConfigured()) return@setOnClickListener
            binding.etCaptcha.setText("")
            viewModel.fetchCaptcha(binding.etUsername.text?.toString().orEmpty())
        }

        binding.btnSendOtp.setOnClickListener {
            if (!ensureConfigured()) return@setOnClickListener
            val user = binding.etUsername.text?.toString()?.trim().orEmpty()
            val pass = binding.etPassword.text?.toString().orEmpty()
            val captcha = binding.etCaptcha.text?.toString()?.trim().orEmpty()
            if (user.isBlank() || pass.isBlank() || captcha.isBlank()) {
                Toast.makeText(this, "Enter username, password and captcha", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            viewModel.sendOtp(user, pass, captcha)
        }
    }

    private fun observeEvents() {
        viewModel.events.observe(this) { event ->
            when (event) {
                is LoginUiEvent.CaptchaBitmap -> {
                    binding.etCaptcha.setText("")
                    binding.ivCaptcha.setImageBitmap(event.bitmap)
                }
                is LoginUiEvent.ErrorDialog -> {
                    binding.progress.visibility = View.GONE
                    binding.btnSendOtp.isEnabled = true
                    AlertDialog.Builder(this)
                        .setMessage(event.message)
                        .setPositiveButton(android.R.string.ok, null)
                        .show()
                    if (event.message.contains("captcha", ignoreCase = true)) {
                        binding.etCaptcha.setText("")
                    }
                }
                is LoginUiEvent.OldVersionDialog -> {
                    binding.progress.visibility = View.GONE
                    binding.btnSendOtp.isEnabled = true
                    AlertDialog.Builder(this)
                        .setTitle("Old app version")
                        .setMessage(event.message)
                        .setPositiveButton(android.R.string.ok, null)
                        .show()
                }
                is LoginUiEvent.OtpReady -> {
                    binding.progress.visibility = View.GONE
                    binding.btnSendOtp.isEnabled = true
                    startActivity(
                        Intent(this, OtpActivity::class.java)
                            .putExtra(OtpActivity.EXTRA_USER, event.userName)
                            .putExtra(OtpActivity.EXTRA_HASHED, event.hashedPassword)
                            .putExtra(OtpActivity.EXTRA_DEVICE_ID, event.deviceId)
                            .putExtra(OtpActivity.EXTRA_MESSAGE, event.message)
                            .putExtra(OtpActivity.EXTRA_TIMER, event.timerSeconds)
                    )
                }
                is LoginUiEvent.Toast -> Toast.makeText(this, event.message, Toast.LENGTH_SHORT).show()
                LoginUiEvent.Loading -> {
                    binding.progress.visibility = View.VISIBLE
                    binding.btnSendOtp.isEnabled = false
                }
                LoginUiEvent.Idle -> {
                    binding.progress.visibility = View.GONE
                    binding.btnSendOtp.isEnabled = true
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (uiReady) refreshServerSummary()
    }

    private fun refreshServerSummary() {
        if (!ServerConfig.isConfigured) {
            binding.tvServerSummary.text = "Server not configured — tap Configure Server first"
            return
        }
        binding.tvServerSummary.text =
            "Using ${ServerConfig.HOST} · v${ServerConfig.APP_VERSION_ID}" +
                if (ServerConfig.TRUST_ALL_CERTS) " · trust-all TLS" else ""
    }

    private fun ensureConfigured(): Boolean {
        if (ServerConfig.isConfigured) return true
        Toast.makeText(this, "Configure and save server settings first", Toast.LENGTH_SHORT).show()
        startActivity(Intent(this, ServerSetupActivity::class.java))
        return false
    }

    private fun requestLocationIfNeeded() {
        val needed = arrayOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION
        ).filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (needed.isNotEmpty()) {
            locationPermission.launch(needed.toTypedArray())
        }
    }
}
