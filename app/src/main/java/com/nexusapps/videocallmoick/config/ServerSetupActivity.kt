package com.nexusapps.videocallmoick.config

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.widget.doAfterTextChanged
import com.nexusapps.videocallmoick.auth.LoginActivity
import com.nexusapps.videocallmoick.databinding.ActivityServerSetupBinding
import com.nexusapps.videocallmoick.net.ApiService
import com.nexusapps.videocallmoick.net.UnsafeOkHttp

class ServerSetupActivity : AppCompatActivity() {

    private lateinit var binding: ActivityServerSetupBinding
    private lateinit var store: RuntimeConfigStore

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = RuntimeConfigStore.get(this)
        ServerConfig.init(this)

        binding = ActivityServerSetupBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.etApiUrl.setText(store.apiUrl)
        binding.etAppVersionId.setText(store.appVersionId)
        binding.etPasswordSalt.setText(store.passwordSalt)
        binding.switchTrustAll.isChecked = store.trustAllCerts
        updateDerived()

        binding.etApiUrl.doAfterTextChanged { updateDerived() }

        binding.btnSave.setOnClickListener { saveAndContinue() }
    }

    private fun updateDerived() {
        val raw = binding.etApiUrl.text?.toString().orEmpty()
        val normalized = RuntimeConfigStore.normalizeApiUrl(raw)
        val host = runCatching { Uri.parse(normalized).host }.getOrNull()
        binding.tvDerived.text = if (host.isNullOrBlank()) {
            "Enter a valid API URL (e.g. https://server.example/)"
        } else {
            """
            Host: $host
            Presence: http://$host:3002/presence
            Meeting: wss://$host/socket.io
            Notify: wss://$host/NotificationServer/NotificationEndpoint
            """.trimIndent()
        }
    }

    private fun saveAndContinue() {
        val apiUrl = binding.etApiUrl.text?.toString()?.trim().orEmpty()
        val versionId = binding.etAppVersionId.text?.toString()?.trim().orEmpty()
        val salt = binding.etPasswordSalt.text?.toString().orEmpty()
        val trustAll = binding.switchTrustAll.isChecked

        if (apiUrl.isBlank()) {
            Toast.makeText(this, "API URL is required", Toast.LENGTH_SHORT).show()
            return
        }
        val normalized = RuntimeConfigStore.normalizeApiUrl(apiUrl)
        val host = Uri.parse(normalized).host
        if (host.isNullOrBlank()) {
            Toast.makeText(this, "API URL must include a host", Toast.LENGTH_SHORT).show()
            return
        }
        if (versionId.isBlank()) {
            Toast.makeText(this, "APP_VERSION_ID is required", Toast.LENGTH_SHORT).show()
            return
        }
        if (salt.isBlank()) {
            Toast.makeText(this, "PASSWORD_SALT is required", Toast.LENGTH_SHORT).show()
            return
        }

        store.save(
            apiUrl = normalized,
            appVersionId = versionId,
            passwordSalt = salt,
            trustAllCerts = trustAll
        )
        ServerConfig.applySaved(this)
        // Rebuild HTTP stack so new base URL / TLS settings apply
        UnsafeOkHttp.recreate()
        ApiService.reset()

        Toast.makeText(this, "Server settings saved", Toast.LENGTH_SHORT).show()
        startActivity(
            Intent(this, LoginActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        )
        finish()
    }
}
