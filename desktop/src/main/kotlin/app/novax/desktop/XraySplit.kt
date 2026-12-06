package app.novax.desktop

import org.yaml.snakeyaml.Yaml

/** An Xray subscription with many servers (one config with N outbounds, or a JSON array of configs) becomes N separate nodes. */
internal object XraySplit {
    private val PROTOCOLS = setOf("vless", "vmess", "trojan", "shadowsocks")

    private fun host(o: Map<*, *>): Pair<String, Int> {
        val st = o["settings"] as? Map<*, *>
        val srv = ((st?.get("vnext") ?: st?.get("servers")) as? List<*>)?.firstOrNull() as? Map<*, *> ?: st
        return (srv?.get("address")?.toString() ?: "") to (srv?.get("port")?.toString()?.toIntOrNull() ?: 0)
    }

    private fun node(name: String, cfg: Map<String, Any?>, o: Map<*, *>): DesktopNode {
        val (h, p) = host(o)
        return DesktopNode(java.util.UUID.randomUUID().toString(), name.ifBlank { "$h:$p" }, toJson(cfg), "json", h, p)
    }

    fun split(body: String): List<DesktopNode>? {
        val t = body.trim()
        if (!t.startsWith("{") && !t.startsWith("[")) return null
        val root = runCatching { Yaml().load<Any>(t) }.getOrNull() ?: return null
        val out = mutableListOf<DesktopNode>()
        fun fromConfig(cfg: Map<*, *>, remarks: String) {
            val outs = (cfg["outbounds"] as? List<*>).orEmpty().filterIsInstance<Map<*, *>>()
            val proxies = outs.filter { it["protocol"]?.toString() in PROTOCOLS }
            if (proxies.isEmpty()) return
            @Suppress("UNCHECKED_CAST")
            if (proxies.size == 1) { out += node(remarks.ifBlank { proxies[0]["tag"]?.toString().orEmpty() }, cfg as Map<String, Any?>, proxies[0]); return }
            for (o in proxies) {
                val single = linkedMapOf<String, Any?>(
                    "log" to linkedMapOf("loglevel" to "warning"),
                    "outbounds" to listOf(LinkedHashMap(o.entries.associate { it.key.toString() to it.value }).also { it["tag"] = "proxy" }, linkedMapOf("protocol" to "freedom", "tag" to "direct")),
                )
                out += node(o["tag"]?.toString().orEmpty(), single, o)
            }
        }
        when (root) {
            is List<*> -> root.filterIsInstance<Map<*, *>>().forEach { fromConfig(it, it["remarks"]?.toString().orEmpty()) }
            is Map<*, *> -> fromConfig(root, root["remarks"]?.toString().orEmpty())
        }
        return if (out.size > 1) out else null
    }
}
