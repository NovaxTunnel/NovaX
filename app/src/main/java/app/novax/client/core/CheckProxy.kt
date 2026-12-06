package app.novax.client.core

import java.net.ServerSocket

/** Loopback SOCKS port shared by Android IP lookup and the generated core configuration. */
object CheckProxy {
    @Volatile var port: Int = 0

    fun allocate(): Int {
        port = runCatching { ServerSocket(0).use { it.localPort } }.getOrDefault(0)
        return port
    }
}
