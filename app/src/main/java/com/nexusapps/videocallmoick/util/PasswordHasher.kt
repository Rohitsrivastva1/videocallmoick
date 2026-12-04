package com.nexusapps.videocallmoick.util

import com.nexusapps.videocallmoick.config.ServerConfig
import java.security.MessageDigest

object PasswordHasher {
    fun hash(userName: String, plainPassword: String): String {
        val salt = ServerConfig.PASSWORD_SALT
        val raw = (salt + userName + plainPassword + salt).toByteArray(Charsets.UTF_8)
        val digest = MessageDigest.getInstance("SHA-512").digest(raw)
        return digest.joinToString("") { "%02x".format(it) }
    }
}
