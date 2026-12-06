package app.novax.client.data

import app.novax.client.BuildConfig
import app.novax.client.core.CheckProxy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URL

/** Loopback SOCKS port the running core exposes only so the app can ask "what is my exit IP?" through the tunnel. */
object CheckProxy {
    @Volatile var port: Int = 0
    fun allocate(): Int { port = runCatching { ServerSocket(0).use { it.localPort } }.getOrDefault(0); return port }
}

class IpData(val ip: String, val cc: String)

object IpInfo {
    val real = MutableStateFlow<IpData?>(null)
    val current = MutableStateFlow<IpData?>(null)

    private val APIS = listOf("https://api.myip.com", "https://ipwho.is/", "https://ipapi.co/json/")

    private fun query(proxy: Proxy?): IpData? {
        for (u in APIS) {
            try {
                val c = (if (proxy != null) URL(u).openConnection(proxy) else URL(u).openConnection()) as HttpURLConnection
                c.connectTimeout = 6_000; c.readTimeout = 8_000
                c.setRequestProperty("User-Agent", "NovaX/1.0")
                val j = JSONObject(c.inputStream.use { it.readBytes().toString(Charsets.UTF_8) })
                val ip = j.optString("ip")
                if (ip.isNotBlank()) return IpData(ip, j.optString("cc").ifBlank { j.optString("country_code") })
            } catch (_: Exception) { }
        }
        return null
    }

    /** connected=false: direct lookup = the user's real IP. connected=true: lookup through the tunnel. */
    suspend fun refresh(connected: Boolean) = withContext(Dispatchers.IO) {
        if (!connected) {
            query(null)?.let { real.value = it; current.value = it }
            return@withContext
        }
        current.value = null
        val port = CheckProxy.port
        if (port > 0) current.value = query(Proxy(Proxy.Type.SOCKS, InetSocketAddress("127.0.0.1", port)))
    }
}

/** Checks the project's GitHub "latest release" so users always know when a new build exists. */
object UpdateCheck {
    class Update(val tag: String, val url: String)

    private fun nums(v: String) = Regex("\\d+").findAll(v.substringBefore('-')).map { it.value.toInt() }.toList()

    suspend fun latest(): Update? = withContext(Dispatchers.IO) {
        runCatching {
            val m = Regex("raw.githubusercontent.com/([^/]+/[^/]+)/").find(BuildConfig.REMOTE_SOURCES_URL) ?: return@runCatching null
            val c = URL("https://api.github.com/repos/${m.groupValues[1]}/releases/latest").openConnection() as HttpURLConnection
            c.connectTimeout = 8_000; c.readTimeout = 10_000
            val j = JSONObject(c.inputStream.use { it.readBytes().toString(Charsets.UTF_8) })
            val tag = j.optString("tag_name")
            val a = nums(tag); val b = nums(BuildConfig.VERSION_NAME)
            val newer = a.zip(b).firstOrNull { it.first != it.second }?.let { it.first > it.second } ?: (a.size > b.size)
            if (newer) Update(tag, j.optString("html_url")) else null
        }.getOrNull()
    }
}
