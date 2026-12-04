package com.nexusapps.videocallmoick.auth

import android.app.Application
import android.os.Build
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.viewModelScope
import com.nexusapps.videocallmoick.config.ServerConfig
import com.nexusapps.videocallmoick.net.ApiService
import com.nexusapps.videocallmoick.net.models.LoginRequestModel
import com.nexusapps.videocallmoick.util.LocationHelper
import kotlinx.coroutines.launch

sealed class OtpUiEvent {
    object Loading : OtpUiEvent()
    object Success : OtpUiEvent()
    data class Error(val message: String) : OtpUiEvent()
    data class NeedsSecuritySetup(val message: String) : OtpUiEvent()
}

class OtpViewModel(app: Application) : AndroidViewModel(app) {

    private val session by lazy { SessionStore.get(app) }
    private val api by lazy { ApiService.get() }
    private val locationHelper = LocationHelper(app)

    private val _events = MutableLiveData<OtpUiEvent>()
    val events: LiveData<OtpUiEvent> = _events

    fun loginWithOtp(
        userName: String,
        hashedPassword: String,
        deviceId: String,
        otp: String
    ) {
        viewModelScope.launch {
            _events.value = OtpUiEvent.Loading
            try {
                val (lat, lng) = locationHelper.latLngStrings()
                val body = LoginRequestModel(
                    userName = userName,
                    userPassword = hashedPassword,
                    deviceId = deviceId,
                    appVersionId = ServerConfig.APP_VERSION_ID,
                    appId = ServerConfig.APP_ID,
                    userLatitude = lat,
                    userLongitude = lng,
                    captcha = null,
                    otp = otp,
                    osVersion = "Android_${Build.VERSION.RELEASE}"
                )
                val response = api.login(body)
                if (!response.isSuccessful) {
                    _events.value = OtpUiEvent.Error(
                        when (response.code()) {
                            400 -> "Login disabled after 3 attempts"
                            401 -> "Invalid credentials"
                            403 -> "User disabled"
                            404 -> "Unauthorized user"
                            409 -> "Session already active"
                            412 -> "Invalid captcha"
                            429 -> "OTP limit reached"
                            430 -> "OTP attempts left"
                            423 -> "Password expired"
                            else -> "Login failed (${response.code()})"
                        }
                    )
                    return@launch
                }
                val login = response.body()
                if (login == null) {
                    _events.value = OtpUiEvent.Error("Empty login response")
                    return@launch
                }
                val needsSec = (login.secQuesList != null && !login.secQuesList.isJsonNull) ||
                    !login.question1.isNullOrBlank()
                if (needsSec) {
                    _events.value = OtpUiEvent.NeedsSecuritySetup(
                        "Please complete setup in the main IntelliField app"
                    )
                    return@launch
                }
                session.user = login.username ?: userName
                session.password = login.token
                session.role = login.role
                session.deviceId = deviceId
                if (!login.mobileNumber.isNullOrBlank()) {
                    session.mobileNumber = login.mobileNumber
                }
                _events.value = OtpUiEvent.Success
            } catch (e: Exception) {
                _events.value = OtpUiEvent.Error(LoginViewModel.genericNetworkMessage(e))
            }
        }
    }
}
