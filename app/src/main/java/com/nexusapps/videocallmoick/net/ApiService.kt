package com.nexusapps.videocallmoick.net

import com.nexusapps.videocallmoick.config.ServerConfig
import com.nexusapps.videocallmoick.net.models.AuthBody
import com.nexusapps.videocallmoick.net.models.CaptchaRequest
import com.nexusapps.videocallmoick.net.models.LoginRequestModel
import com.nexusapps.videocallmoick.net.models.LoginResponse
import com.nexusapps.videocallmoick.net.models.LogoutRequest
import com.nexusapps.videocallmoick.net.models.OtpResponse
import com.nexusapps.videocallmoick.net.models.SupervisorResponse
import com.nexusapps.videocallmoick.net.models.SupportCancelBody
import com.nexusapps.videocallmoick.net.models.SupportRequestBody
import com.nexusapps.videocallmoick.net.models.SupportRequestResponse
import okhttp3.ResponseBody
import retrofit2.Response
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import retrofit2.http.Body
import retrofit2.http.POST

interface ApiService {

    @POST("FFAWebService/captcha")
    suspend fun captcha(@Body body: CaptchaRequest): Response<ResponseBody>

    @POST("FFAWebService/send/otp")
    suspend fun sendOtp(@Body body: LoginRequestModel): Response<OtpResponse>

    @POST("FFAWebService/login")
    suspend fun login(@Body body: LoginRequestModel): Response<LoginResponse>

    @POST("FFAWebService/logout")
    suspend fun logout(@Body body: LogoutRequest): Response<ResponseBody>

    @POST("FFAWebService/fe/supervisor")
    suspend fun supervisors(@Body body: AuthBody): Response<SupervisorResponse>

    @POST("FFAWebService/fe/support-request")
    suspend fun supportRequest(@Body body: SupportRequestBody): Response<SupportRequestResponse>

    @POST("FFAWebService/supervisor/support-request/cancel")
    suspend fun cancelSupportRequest(@Body body: SupportCancelBody): Response<ResponseBody>

    @POST("FFAWebService/supervisor/support-request/missed")
    suspend fun missedSupportRequest(@Body body: SupportCancelBody): Response<ResponseBody>

    companion object {
        @Volatile
        private var instance: ApiService? = null

        fun get(): ApiService {
            instance?.let { return it }
            return synchronized(this) {
                instance ?: Retrofit.Builder()
                    .baseUrl(ServerConfig.API_URL)
                    .client(UnsafeOkHttp.get())
                    .addConverterFactory(GsonConverterFactory.create())
                    .build()
                    .create(ApiService::class.java)
                    .also { instance = it }
            }
        }

        /** Call after server settings change so the next request uses the new base URL. */
        fun reset() {
            synchronized(this) {
                instance = null
            }
        }
    }
}
