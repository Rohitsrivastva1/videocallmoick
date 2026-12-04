package com.nexusapps.videocallmoick.net.models

import com.google.gson.JsonElement
import com.google.gson.annotations.SerializedName

data class CaptchaRequest(
    @SerializedName("deviceId") val deviceId: String
)

data class LoginRequestModel(
    @SerializedName("userName") val userName: String,
    @SerializedName("userPassword") val userPassword: String,
    @SerializedName("deviceId") val deviceId: String,
    @SerializedName("appVersionId") val appVersionId: String,
    @SerializedName("appId") val appId: String,
    @SerializedName("userLatitude") val userLatitude: String,
    @SerializedName("userLongitude") val userLongitude: String,
    @SerializedName("captcha") val captcha: String? = null,
    @SerializedName("otp") val otp: String? = null,
    @SerializedName("osVersion") val osVersion: String? = null
)

data class OtpResponse(
    @SerializedName("status") val status: Boolean? = null,
    @SerializedName("message") val message: String? = null,
    @SerializedName("warning_msg") val warningMsg: String? = null,
    @SerializedName("timer") val timer: Int? = null,
    @SerializedName("downloadUrl") val downloadUrl: String? = null
)

data class LoginResponse(
    @SerializedName("username") val username: String? = null,
    @SerializedName("token") val token: String? = null,
    @SerializedName("role") val role: String? = null,
    @SerializedName("msg") val msg: String? = null,
    @SerializedName("mobileNumber") val mobileNumber: String? = null,
    @SerializedName("secQuesList") val secQuesList: JsonElement? = null,
    @SerializedName("question1") val question1: String? = null
)

data class LogoutRequest(
    @SerializedName("userName") val userName: String,
    @SerializedName("token") val token: String
)

data class AuthBody(
    @SerializedName("j_username") val jUsername: String,
    @SerializedName("j_password") val jPassword: String
)

data class SupervisorItem(
    @SerializedName("name") val name: String? = null,
    @SerializedName("role") val role: String? = null
)

data class SupervisorResponse(
    @SerializedName("error") val error: Boolean? = null,
    @SerializedName("message") val message: String? = null,
    @SerializedName("data") val data: List<SupervisorItem>? = null
)

data class SupportRequestBody(
    @SerializedName("j_username") val jUsername: String,
    @SerializedName("j_password") val jPassword: String,
    @SerializedName("recipient") val recipient: String,
    @SerializedName("jobId") val jobId: String? = null,
    @SerializedName("latitude") val latitude: Double? = null,
    @SerializedName("longitude") val longitude: Double? = null,
    @SerializedName("siteId") val siteId: String? = null
)

data class SupportRequestData(
    @SerializedName("requestId") val requestId: String? = null,
    @SerializedName("status") val status: String? = null
)

data class SupportRequestResponse(
    @SerializedName("error") val error: Boolean? = null,
    @SerializedName("message") val message: String? = null,
    @SerializedName("data") val data: SupportRequestData? = null
)

data class SupportCancelBody(
    @SerializedName("requestId") val requestId: String,
    @SerializedName("j_username") val jUsername: String,
    @SerializedName("j_password") val jPassword: String
)
