package app.novax.client.data

import app.novax.client.core.CheckProxy

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URL

data class IpDetails(
    val ip: String,
    val country: String,
    val countryCode: String,
) {
    val flag: String
        get() = countryCode.uppercase().takeIf { it.length == 2 && it.all { c -> c in 'A'..'Z' } }
            ?.map { String(Character.toChars(0x1F1E6 + it.code - 'A'.code)) }?.joinToString("")
            .orEmpty()
}

object IpLookup {
    private val providers = listOf(
        "https://ipwho.is/" to Triple("country", "country_code", "success"),
        "https://ipapi.co/json/" to Triple("country_name", "country_code", ""),
        "https://ipinfo.io/json" to Triple("country", "country", ""),
    )

    /** Called after VPN connection; try independent geo-IP providers instead of trusting one API. */
    fun fetch(): IpDetails? {
        // The app UID is intentionally excluded from Android's VPN to prevent core socket loops.
        // Query through the core's loopback SOCKS inbound so this reports tunnel egress, never ISP IP.
        val proxy = Proxy(Proxy.Type.SOCKS, InetSocketAddress("127.0.0.1", CheckProxy.port))
        for ((endpoint, fields) in providers) {
            val result = runCatching {
                val connection = (URL(endpoint).openConnection(proxy) as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 4500
                    readTimeout = 4500
                    setRequestProperty("Accept", "application/json")
                    setRequestProperty("User-Agent", "NovaX/1.0")
                }
                try {
                    if (connection.responseCode !in 200..299) return@runCatching null
                    val json = JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
                    if (fields.third == "success" && !json.optBoolean("success", false)) return@runCatching null
                    val ip = json.optString("ip").trim()
                    if (ip.isBlank()) return@runCatching null
                    val country = json.optString(fields.first).trim().takeIf { it.isNotBlank() && it != "null" }.orEmpty()
                    val code = json.optString(fields.second).trim().uppercase()
                    IpDetails(ip, country, code)
                } finally {
                    connection.disconnect()
                }
            }.getOrNull()
            if (result != null) return result
        }
        return null
    }
}
