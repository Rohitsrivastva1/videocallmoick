package com.nexusapps.videocallmoick.util

import android.content.Context
import android.os.Build
import android.provider.Settings
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object DeviceIdFactory {

    fun getOrCreate(context: Context, userName: String, existing: String?): String {
        if (!existing.isNullOrBlank()) return existing
        return build(context, userName)
    }

    fun build(context: Context, userName: String): String {
        val date = SimpleDateFormat("ddMMMyyyy", Locale.US).format(Date())
        val deviceName = Settings.Global.getString(context.contentResolver, Settings.Global.DEVICE_NAME)
        val model = Build.MODEL
        val ver = Build.VERSION.RELEASE

        return when {
            deviceName.isNullOrBlank() ->
                "${userName}_${date}_${model}_Android_${ver}"
            deviceName.equals(model, ignoreCase = true) ->
                "${userName}_${date}_${deviceName}_Android_${ver}"
            else ->
                "${userName}_${date}_${deviceName}_${model}_Android_${ver}"
        }
    }
}
