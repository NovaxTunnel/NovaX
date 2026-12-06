package app.novax.desktop

import org.yaml.snakeyaml.Yaml
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URL

internal object IpLookup {
    /** proxyPort = local HTTP proxy of the running core (exit IP); null = direct (real IP). Returns ip to country code. */
    fun query(proxyPort: Int?): Pair<String, String>? {
        for (u in listOf("https://api.myip.com", "https://ipwho.is/", "https://ipapi.co/json/")) {
            try {
                val url = URL(u)
                val c = (if (proxyPort != null) url.openConnection(Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", proxyPort))) else url.openConnection()) as HttpURLConnection
                c.connectTimeout = 6_000; c.readTimeout = 8_000
                @Suppress("UNCHECKED_CAST")
                val j = Yaml().load<Any>(c.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }) as? Map<String, Any?> ?: continue
                val ip = j["ip"]?.toString().orEmpty()
                if (ip.isNotBlank()) return ip to (j["cc"]?.toString() ?: j["country_code"]?.toString() ?: "")
            } catch (_: Exception) { }
        }
        return null
    }
}
