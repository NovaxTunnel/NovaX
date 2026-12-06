package app.novax.desktop

import org.yaml.snakeyaml.Yaml
import java.net.HttpURLConnection
import java.net.URL

internal object Update {
    class Info(val tag: String, val url: String, val current: String)

    private fun res(name: String) = Update::class.java.getResourceAsStream("/$name")?.readBytes()?.toString(Charsets.UTF_8)?.trim().orEmpty()
    private fun nums(v: String) = Regex("\\d+").findAll(v.substringBefore('-')).mapNotNull { it.value.toIntOrNull() }.toList()

    private fun isNewer(latest: String, current: String): Boolean {
        val a = nums(latest)
        val b = nums(current)
        if (a.isEmpty() || b.isEmpty()) return false
        for (i in 0 until maxOf(a.size, b.size)) {
            val left = a.getOrElse(i) { 0 }
            val right = b.getOrElse(i) { 0 }
            if (left != right) return left > right
        }
        return false
    }

    val currentVersion: String get() = res("version.txt").ifBlank { "dev" }

    /** Returns the newer public release and its Windows x64 installer. */
    fun latest(): Info? = runCatching {
        val repo = Regex("raw.githubusercontent.com/([^/]+/[^/]+)/").find(res("remote.txt"))?.groupValues?.get(1) ?: return null
        val connection = URL("https://api.github.com/repos/$repo/releases/latest").openConnection() as HttpURLConnection
        connection.connectTimeout = 8_000
        connection.readTimeout = 10_000
        connection.setRequestProperty("Accept", "application/vnd.github+json")
        connection.setRequestProperty("User-Agent", "NovaX-Windows")
        try {
            @Suppress("UNCHECKED_CAST")
            val release = Yaml().load<Any>(connection.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }) as? Map<String, Any?>
                ?: return null
            val tag = release["tag_name"]?.toString().orEmpty()
            if (!isNewer(tag, currentVersion)) return null
            val assets = release["assets"] as? List<*> ?: return null
            val installer = assets.filterIsInstance<Map<*, *>>()
                .firstOrNull { it["name"]?.toString() == "NovaX-Windows-10-11-x64.exe" }
                ?.get("browser_download_url")?.toString().orEmpty()
            if (installer.isBlank()) return null
            Info(tag, installer, currentVersion)
        } finally {
            connection.disconnect()
        }
    }.getOrNull()
}
