package com.nexusapps.videocallmoick.socket

import com.nexusapps.videocallmoick.net.UnsafeOkHttp
import io.socket.client.IO
import io.socket.client.Socket
import java.net.URI

object SocketFactory {

    fun create(url: String, path: String): Socket {
        val options = IO.Options().apply {
            transports = arrayOf("websocket")
            reconnection = true
            reconnectionAttempts = Int.MAX_VALUE
            reconnectionDelay = 2000
            reconnectionDelayMax = 10000
            timeout = 30000
            forceNew = false
            this.path = path
            val client = UnsafeOkHttp.get()
            callFactory = client
            webSocketFactory = client
        }
        return IO.socket(URI.create(url), options)
    }
}
