package app.novax.client.data

import android.os.Build
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

internal object UpdateChecker {
    data class Info(val version: String, val url: String)

    private const val RELEASE_API = "https://api.github.com/repos/NovaxTunnel/NovaX/releases/latest"

    private fun versionParts(value: String): List<Int> =
        Regex("\\d+").findAll(value.substringBefore('-')).mapNotNull { it.value.toIntOrNull() }.toList()

    private fun isNewer(latest: String, current: String): Boolean {
        val a = versionParts(latest)
        val b = versionParts(current)
        if (a.isEmpty() || b.isEmpty()) return false
        for (i in 0 until maxOf(a.size, b.size)) {
            val left = a.getOrElse(i) { 0 }
            val right = b.getOrElse(i) { 0 }
            if (left != right) return left > right
        }
        return false
    }

    fun latest(currentVersion: String): Info? = runCatching {
        val connection = URL(RELEASE_API).openConnection() as HttpURLConnection
        connection.connectTimeout = 8_000
        connection.readTimeout = 10_000
        connection.setRequestProperty("Accept", "application/vnd.github+json")
        connection.setRequestProperty("User-Agent", "NovaX-Android")
        try {
            if (connection.responseCode !in 200..299) return null
            val release = JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
            val tag = release.optString("tag_name")
            if (!isNewer(tag, currentVersion)) return null

            val assets = release.optJSONArray("assets") ?: return null
            val byName = buildMap {
                for (i in 0 until assets.length()) {
                    val asset = assets.optJSONObject(i) ?: continue
                    put(asset.optString("name"), asset.optString("browser_download_url"))
                }
            }
            val abiAsset = Build.SUPPORTED_ABIS.firstNotNullOfOrNull { abi ->
                val name = when (abi) {
                    "arm64-v8a" -> "NovaX-Android-arm64-v8a.apk"
                    "armeabi-v7a" -> "NovaX-Android-armeabi-v7a-32bit.apk"
                    "x86_64" -> "NovaX-Android-x86_64.apk"
                    else -> null
                }
                name?.let { byName[it]?.takeIf(String::isNotBlank) }
            }
            val download = abiAsset ?: byName["NovaX-Android-universal.apk"]?.takeIf(String::isNotBlank)
                ?: return null
            Info(tag, download)
        } finally {
            connection.disconnect()
        }
    }.getOrNull()
}
