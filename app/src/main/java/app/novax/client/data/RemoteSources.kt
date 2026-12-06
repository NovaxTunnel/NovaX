package app.novax.client.data

import android.content.Context
import app.novax.client.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Free-source lists that can change WITHOUT an app update:
 *  - remote: free-sources.json in the project's GitHub repo (cached on the device)
 *  - local: channels the user added by hand in the Free tab
 *  - built-in: the defaults compiled into the app
 */
object RemoteSources {
    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences("novax_remote", Context.MODE_PRIVATE)

    val hasRemote: Boolean get() = BuildConfig.REMOTE_SOURCES_URL.isNotBlank()
    private val CHANNELS_URL get() = BuildConfig.REMOTE_CHANNELS_URL

    suspend fun refresh(c: Context): Boolean = withContext(Dispatchers.IO) {
        if (!hasRemote) return@withContext false
        runCatching {
            val con = URL(BuildConfig.REMOTE_SOURCES_URL).openConnection() as HttpURLConnection
            con.connectTimeout = 10_000; con.readTimeout = 15_000
            val body = con.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
            JSONObject(body) // validate
            prefs(c).edit().putString("json", body).apply()
            true
        }.getOrDefault(false).also { ok ->
            runCatching {
                val con = URL(BuildConfig.REMOTE_CHANNELS_URL).openConnection() as HttpURLConnection
                con.connectTimeout = 10_000; con.readTimeout = 15_000
                prefs(c).edit().putString("channels_txt", con.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }).apply()
            }
        }
    }

    private fun json(c: Context): JSONObject? =
        runCatching { JSONObject(prefs(c).getString("json", "")!!) }.getOrNull()

    private fun strings(a: JSONArray?): List<String> =
        if (a == null) emptyList() else (0 until a.length()).mapNotNull { a.optString(it).takeIf { s -> s.isNotBlank() } }

    /** Accepts @name, t.me/name, https://t.me/s/name ... and returns just "name" (or null if invalid). */
    fun normalizeChannel(raw: String): String? {
        var s = raw.trim()
        s = s.removePrefix("https://").removePrefix("http://").removePrefix("www.")
        s = s.removePrefix("t.me/").removePrefix("telegram.me/").removePrefix("s/").removePrefix("@")
        s = s.substringBefore('/').substringBefore('?')
        return s.takeIf { Regex("[A-Za-z][A-Za-z0-9_]{3,31}").matches(it) }
    }

    fun localChannels(c: Context): List<String> =
        prefs(c).getStringSet("local_channels", emptySet())!!.sorted()

    fun addLocalChannel(c: Context, raw: String): Boolean {
        val n = normalizeChannel(raw) ?: return false
        prefs(c).edit().putStringSet("local_channels", prefs(c).getStringSet("local_channels", emptySet())!! + n).apply()
        return true
    }

    fun removeLocalChannel(c: Context, name: String) {
        prefs(c).edit().putStringSet("local_channels", prefs(c).getStringSet("local_channels", emptySet())!! - name).apply()
    }

    /** Channels from telegram-channels.txt in the repo (one per line, # = comment). Empty if none. */
    fun remoteChannels(c: Context): List<String> =
        (prefs(c).getString("channels_txt", "") ?: "").lineSequence()
            .map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }
            .filter { it.lowercase().replace(Regex("[\\s_-]+"), "") != "alltest" }
            .mapNotNull { normalizeChannel(it) }.distinct().toList()

    /** True when the file has a line "All test" (any case/spacing): then the built-in channels are added too. */
    fun wantsAll(c: Context): Boolean =
        (prefs(c).getString("channels_txt", "") ?: "").lineSequence()
            .any { it.trim().lowercase().replace(Regex("[\\s_-]+"), "") == "alltest" }

    /**
     * File has channels -> only those. File empty -> built-in defaults.
     * File has the line "All test" -> its channels AND the built-in list. User's own channels are always added.
     */
    /** "mine" = only the user's own channels; "all" = own + GitHub list. */
    fun channelMode(c: Context): String = prefs(c).getString("tg_mode", "all")!!
    fun setChannelMode(c: Context, m: String) { prefs(c).edit().putString("tg_mode", m).apply() }

    fun telegramChannels(c: Context): List<String> {
        if (channelMode(c) == "mine" && localChannels(c).isNotEmpty()) return localChannels(c)
        val file = remoteChannels(c)
        val base = if (file.isEmpty() || wantsAll(c)) file + FreeConfigs.TELEGRAM_CHANNELS else file
        return (base + localChannels(c)).distinct()
    }

    fun telegramUrls(c: Context): List<String> = telegramChannels(c).map { "https://t.me/s/$it" }

    fun listSources(c: Context): List<String> =
        (FreeConfigs.SOURCES + strings(json(c)?.optJSONArray("sources"))).distinct()

    fun subscriptions(c: Context): List<Pair<String, String>> {
        val extra = json(c)?.optJSONArray("subscriptions")?.let { a ->
            (0 until a.length()).mapNotNull { i ->
                val o = a.optJSONObject(i) ?: return@mapNotNull null
                val url = o.optString("url").takeIf { it.startsWith("http") } ?: return@mapNotNull null
                o.optString("name", url) to url
            }
        }.orEmpty()
        return (FreeConfigs.FREE_SUBS + extra).distinctBy { it.second }
    }

    fun telegramProxy(c: Context): String =
        prefs(c).getString("tg_proxy", "")!!.ifBlank { json(c)?.optString("telegram_proxy").orEmpty() }

    fun setTelegramProxy(c: Context, url: String) { prefs(c).edit().putString("tg_proxy", url.trim()).apply() }

    fun warpEndpoints(c: Context): List<String> =
        (WARP_DEFAULT_ENDPOINTS + strings(json(c)?.optJSONArray("warp_endpoints"))).distinct()

    val WARP_DEFAULT_ENDPOINTS = listOf(
        "162.159.192.1:2408", "162.159.195.1:2408", "188.114.97.1:2408", "188.114.99.1:2408",
        "162.159.192.1:500", "188.114.97.1:500", "162.159.192.1:4500", "188.114.97.1:4500",
    )
}
