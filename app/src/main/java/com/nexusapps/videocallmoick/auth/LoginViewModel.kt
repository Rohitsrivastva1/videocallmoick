package com.nexusapps.videocallmoick.auth

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.viewModelScope
import com.nexusapps.videocallmoick.config.ServerConfig
import com.nexusapps.videocallmoick.net.ApiService
import com.nexusapps.videocallmoick.net.models.CaptchaRequest
import com.nexusapps.videocallmoick.net.models.LoginRequestModel
import com.nexusapps.videocallmoick.util.DeviceIdFactory
import com.nexusapps.videocallmoick.util.LocationHelper
import com.nexusapps.videocallmoick.util.PasswordHasher
import kotlinx.coroutines.launch
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

sealed class LoginUiEvent {
    data class CaptchaBitmap(val bitmap: Bitmap?) : LoginUiEvent()
    data class ErrorDialog(val message: String) : LoginUiEvent()
    data class OldVersionDialog(val message: String, val downloadUrl: String?) : LoginUiEvent()
    data class OtpReady(
        val userName: String,
        val hashedPassword: String,
        val deviceId: String,
        val message: String?,
        val timerSeconds: Int
    ) : LoginUiEvent()
    data class Toast(val message: String) : LoginUiEvent()
    object Loading : LoginUiEvent()
    object Idle : LoginUiEvent()
}

class LoginViewModel(app: Application) : AndroidViewModel(app) {

    private val session by lazy { SessionStore.get(app) }
    private val api by lazy { ApiService.get() }
    private val locationHelper = LocationHelper(app)

    private val _events = MutableLiveData<LoginUiEvent>()
    val events: LiveData<LoginUiEvent> = _events

    private var currentDeviceId: String? = null

    fun ensureDeviceId(userName: String): String {
        if (currentDeviceId == null) currentDeviceId = session.deviceId
        val id = DeviceIdFactory.getOrCreate(getApplication(), userName, currentDeviceId)
        currentDeviceId = id
        session.deviceId = id
        return id
    }

    fun fetchCaptcha(userName: String) {
        viewModelScope.launch {
            try {
                val deviceId = ensureDeviceId(userName.ifBlank { "unknown" })
                val response = api.captcha(CaptchaRequest(deviceId))
                if (response.isSuccessful) {
                    val bytes = response.body()?.bytes()
                    val bitmap = bytes?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
                    _events.value = LoginUiEvent.CaptchaBitmap(bitmap)
                } else {
                    _events.value = LoginUiEvent.ErrorDialog("Failed to load captcha (${response.code()})")
                }
            } catch (e: Exception) {
                _events.value = LoginUiEvent.ErrorDialog(genericNetworkMessage(e))
            }
        }
    }

    fun sendOtp(userName: String, plainPassword: String, captcha: String) {
        viewModelScope.launch {
            _events.value = LoginUiEvent.Loading
            try {
                val deviceId = ensureDeviceId(userName)
                val hashed = PasswordHasher.hash(userName, plainPassword)
                val (lat, lng) = locationHelper.latLngStrings()
                val body = LoginRequestModel(
                    userName = userName,
                    userPassword = hashed,
                    deviceId = deviceId,
                    appVersionId = ServerConfig.APP_VERSION_ID,
                    appId = ServerConfig.APP_ID,
                    userLatitude = lat,
                    userLongitude = lng,
                    captcha = captcha
                )
                val response = api.sendOtp(body)
                when (response.code()) {
                    in 200..299 -> {
                        val otp = response.body()
                        if (otp?.status == true) {
                            _events.value = LoginUiEvent.OtpReady(
                                userName = userName,
                                hashedPassword = hashed,
                                deviceId = deviceId,
                                message = otp.message ?: otp.warningMsg,
                                timerSeconds = otp.timer ?: 60
                            )
                        } else if (!otp?.downloadUrl.isNullOrBlank()) {
                            _events.value = LoginUiEvent.OldVersionDialog(
                                otp?.message ?: "Please update the app",
                                otp?.downloadUrl
                            )
                        } else {
                            _events.value = LoginUiEvent.ErrorDialog(otp?.message ?: "OTP send failed")
                        }
                    }
                    400 -> _events.value = LoginUiEvent.ErrorDialog("Login disabled after 3 attempts")
                    401 -> _events.value = LoginUiEvent.ErrorDialog("Invalid credentials")
                    403 -> _events.value = LoginUiEvent.ErrorDialog("User disabled")
                    404 -> _events.value = LoginUiEvent.ErrorDialog("Unauthorized user")
                    409 -> _events.value = LoginUiEvent.ErrorDialog("Session already active")
                    412 -> {
                        _events.value = LoginUiEvent.ErrorDialog("Invalid captcha")
                        fetchCaptcha(userName)
                    }
                    429 -> _events.value = LoginUiEvent.ErrorDialog("OTP limit reached")
                    430 -> _events.value = LoginUiEvent.ErrorDialog("OTP attempts left")
                    423 -> _events.value = LoginUiEvent.ErrorDialog("Password expired")
                    else -> _events.value = LoginUiEvent.ErrorDialog(
                        response.body()?.message ?: "Error ${response.code()}"
                    )
                }
            } catch (e: Exception) {
                _events.value = LoginUiEvent.ErrorDialog(genericNetworkMessage(e))
            } finally {
                // Idle is optional; UI clears loading on next event
            }
        }
    }

    companion object {
        fun genericNetworkMessage(e: Exception): String = when (e) {
            is SocketTimeoutException -> "Server connection timed out"
            is UnknownHostException -> "Server connection timed out"
            is IOException -> "Unable to reach server. Please check your network."
            else -> e.message ?: "Something went wrong"
        }
    }
}
