package app.novax.desktop

import app.novax.client.core.AppSettings
import app.novax.client.core.ConfigBuilder
import app.novax.client.core.LinkParser
import app.novax.client.core.Profile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** Links + subscriptions on Windows, using the same parser/config builder as the Android app. */
internal object LinkStore {
    class Sub(val name: String, val url: String)

    private val home get() = File(System.getProperty("user.home"), ".novax").apply { mkdirs() }
    private val linksFile get() = File(home, "links.txt")   // "<group>\t<link>"   group = "" (manual), "free" or sub url
    private val subsFile get() = File(home, "subs.txt")      // "<name>\t<url>"

    fun subs(): List<Sub> = runCatching { subsFile.readLines().mapNotNull { l -> l.split('\t').takeIf { it.size == 2 }?.let { Sub(it[0], it[1]) } } }.getOrDefault(emptyList())
    private fun saveSubs(l: List<Sub>) = subsFile.writeText(l.joinToString("\n") { it.name + "\t" + it.url })

    /** group -> profiles */
    fun load(): List<Pair<String, Profile>> = runCatching {
        linksFile.readLines().mapNotNull { l ->
            val i = l.indexOf('\t'); if (i < 0) return@mapNotNull null
            LinkParser.parseLine(l.substring(i + 1))?.let { l.substring(0, i) to it }
        }
    }.getOrDefault(emptyList())

    private fun save(l: List<Pair<String, Profile>>) = linksFile.writeText(l.joinToString("\n") { it.first + "\t" + it.second.link.replace("\n", " ") })

    /** Adds links from pasted text / a subscription body; returns how many were new. */
    fun importText(text: String, group: String): Int {
        val parsed = LinkParser.parseAny(text)
        val cur = load().toMutableList()
        val fresh = parsed.filter { p -> cur.none { it.first == group && it.second.link == p.link } }
        cur += fresh.map { group to it }
        save(cur)
        return fresh.size
    }

    fun addSubscription(name: String, url: String): Int {
        val body = fetch(url)
        val all = subs().filter { it.url != url } + Sub(name.ifBlank { url.substringAfter("//").substringBefore('/') }, url)
        saveSubs(all)
        // a refresh replaces that subscription's old servers
        save(load().filter { it.first != url })
        return importText(body, url)
    }

    fun refreshAll(): Int = subs().sumOf { runCatching { addSubscription(it.name, it.url) }.getOrDefault(0) }

    fun removeSub(url: String) { saveSubs(subs().filter { it.url != url }); save(load().filter { it.first != url }) }
    fun remove(group: String, link: String) { save(load().filterNot { it.first == group && it.second.link == link }) }

    private fun fetch(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15_000; c.readTimeout = 25_000
        c.setRequestProperty("User-Agent", "NovaX/1.0")
        return c.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
    }

    /**
     * Turns a profile into a file the desktop engines can run. Links become an Xray config with a local
     * HTTP (port) + SOCKS (port+1) proxy; Xray JSON / Mihomo / sing-box profiles are written as-is.
     */
    fun runnableFile(p: Profile, port: Int): File {
        return when (p.type) {
            "clash" -> File(home, "run-profile.yaml").also { it.writeText(p.link) }
            "singbox" -> File(home, "run-profile-singbox.json").also { it.writeText(p.link) }
            "json" -> File(home, "run-profile.json").also { it.writeText(p.link) }
            else -> {
                val root = JSONObject(ConfigBuilder.build(p, AppSettings(), File(home, "assets"), forTest = true))
                fun inbound(tag: String, proto: String, port: Int) = JSONObject().put("tag", tag).put("listen", "127.0.0.1").put("port", port).put("protocol", proto)
                    .put("settings", if (proto == "http") JSONObject() else JSONObject().put("udp", true))
                root.put("inbounds", JSONArray().put(inbound("http-in", "http", port)).put(inbound("socks-in", "socks", port + 1)))
                File(home, "run-profile.json").also { it.writeText(root.toString()) }
            }
        }
    }
}
