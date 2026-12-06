package app.novax.desktop

import org.yaml.snakeyaml.Yaml
import java.net.URI
import java.net.URLDecoder
import java.util.Base64

/** Share link -> sing-box config, so TUN works for every link (same idea as v2rayN). The runner adds the tun/mixed inbounds. */
internal object SingBoxLink {
    private fun dec(s: String) = runCatching { URLDecoder.decode(s, "UTF-8") }.getOrDefault(s)
    private fun query(raw: String?): Map<String, String> = raw.orEmpty().split('&').filter { it.contains('=') }.associate { it.substringBefore('=') to dec(it.substringAfter('=')) }
    private fun b64(s: String) = String(Base64.getMimeDecoder().decode(s.filterNot(Char::isWhitespace).replace('-', '+').replace('_', '/')), Charsets.UTF_8)

    private fun tls(q: Map<String, String>, host: String, force: Boolean = false): Map<String, Any?>? {
        val sec = q["security"].orEmpty()
        if (sec != "tls" && sec != "reality" && !force) return null
        val t = linkedMapOf<String, Any?>("enabled" to true, "server_name" to (q["sni"]?.ifBlank { null } ?: q["host"]?.ifBlank { null } ?: host))
        q["alpn"]?.takeIf { it.isNotBlank() }?.let { t["alpn"] = it.split(',') }
        q["fp"]?.takeIf { it.isNotBlank() }?.let { t["utls"] = linkedMapOf("enabled" to true, "fingerprint" to it) }
        if (q["allowInsecure"] == "1" || q["insecure"] == "1") t["insecure"] = true
        if (sec == "reality") t["reality"] = linkedMapOf("enabled" to true, "public_key" to q["pbk"].orEmpty(), "short_id" to q["sid"].orEmpty())
        return t
    }

    private fun transport(q: Map<String, String>): Map<String, Any?>? {
        val host = q["host"]?.takeIf { it.isNotBlank() }
        return when (q["type"] ?: q["net"]) {
            "ws" -> linkedMapOf<String, Any?>("type" to "ws", "path" to (q["path"]?.ifBlank { "/" } ?: "/")).also { m -> host?.let { m["headers"] = linkedMapOf("Host" to it) } }
            "httpupgrade" -> linkedMapOf<String, Any?>("type" to "httpupgrade", "path" to (q["path"]?.ifBlank { "/" } ?: "/")).also { m -> host?.let { m["host"] = it } }
            "grpc" -> linkedMapOf<String, Any?>("type" to "grpc", "service_name" to (q["serviceName"] ?: q["path"] ?: ""))
            else -> null
        }
    }

    private fun outbound(link: String): Map<String, Any?> {
        val noFrag = link.trim().substringBefore('#')
        val out = linkedMapOf<String, Any?>("tag" to "proxy")
        when (noFrag.substringBefore("://").lowercase()) {
            "vless" -> {
                val u = URI(noFrag); val q = query(u.rawQuery)
                out["type"] = "vless"; out["server"] = u.host; out["server_port"] = u.port; out["uuid"] = u.userInfo
                q["flow"]?.takeIf { it.isNotBlank() }?.let { out["flow"] = it }
                tls(q, u.host)?.let { out["tls"] = it }; transport(q)?.let { out["transport"] = it }
            }
            "trojan" -> {
                val u = URI(noFrag); val q = query(u.rawQuery)
                out["type"] = "trojan"; out["server"] = u.host; out["server_port"] = u.port; out["password"] = dec(u.userInfo)
                tls(q, u.host, force = q["security"] != "none")?.let { out["tls"] = it }; transport(q)?.let { out["transport"] = it }
            }
            "vmess" -> {
                @Suppress("UNCHECKED_CAST")
                val j = Yaml().load<Any>(b64(noFrag.substringAfter("://"))) as Map<String, Any?>
                val host = j["add"].toString()
                val q = mapOf("type" to j["net"]?.toString().orEmpty(), "host" to j["host"]?.toString().orEmpty(), "path" to j["path"]?.toString().orEmpty(),
                    "security" to (if (j["tls"]?.toString() == "tls") "tls" else ""), "sni" to j["sni"]?.toString().orEmpty(), "alpn" to j["alpn"]?.toString().orEmpty(), "fp" to j["fp"]?.toString().orEmpty())
                out["type"] = "vmess"; out["server"] = host; out["server_port"] = j["port"].toString().toInt(); out["uuid"] = j["id"].toString()
                out["security"] = j["scy"]?.toString()?.ifBlank { "auto" } ?: "auto"; out["alter_id"] = j["aid"]?.toString()?.toIntOrNull() ?: 0
                tls(q, host)?.let { out["tls"] = it }; transport(q)?.let { out["transport"] = it }
            }
            "ss" -> {
                val s = noFrag.substringAfter("://")
                val (creds, hp) = if (s.contains('@')) {
                    val ui = s.substringBefore('@')
                    (if (ui.contains(':')) dec(ui) else b64(ui)) to s.substringAfter('@').substringBefore('?').trimEnd('/')
                } else b64(s).let { it.substringBeforeLast('@') to it.substringAfterLast('@') }
                out["type"] = "shadowsocks"; out["server"] = hp.substringBeforeLast(':'); out["server_port"] = hp.substringAfterLast(':').toInt()
                out["method"] = creds.substringBefore(':'); out["password"] = creds.substringAfter(':')
            }
            "hysteria2", "hy2" -> {
                val u = URI(noFrag); val q = query(u.rawQuery)
                out["type"] = "hysteria2"; out["server"] = u.host; out["server_port"] = u.port; out["password"] = dec(u.userInfo)
                out["tls"] = tls(q + ("security" to "tls"), u.host)
                q["obfs"]?.takeIf { it.isNotBlank() }?.let { out["obfs"] = linkedMapOf("type" to it, "password" to q["obfs-password"].orEmpty()) }
            }
            "tuic" -> {
                val u = URI(noFrag); val q = query(u.rawQuery); val ui = dec(u.userInfo)
                out["type"] = "tuic"; out["server"] = u.host; out["server_port"] = u.port
                out["uuid"] = ui.substringBefore(':'); out["password"] = ui.substringAfter(':', "")
                q["congestion_control"]?.takeIf { it.isNotBlank() }?.let { out["congestion_control"] = it }
                out["tls"] = tls(q + ("security" to "tls"), u.host)
            }
            else -> error("این نوع کانفیگ هنوز برای حالت TUN پشتیبانی نمی‌شود؛ حالت TUN را خاموش کن.")
        }
        return out
    }

    fun build(link: String): String = buildFrom(outbound(link))
    fun fromXray(text: String): String = buildFrom(xrayOutbound(text))

    /** Converts the first usable proxy outbound of an Xray JSON config, so Xray files can also run in TUN mode. */
    private fun xrayOutbound(text: String): Map<String, Any?> {
        @Suppress("UNCHECKED_CAST")
        val root = Yaml().load<Any>(text) as Map<String, Any?>
        fun m(v: Any?): Map<*, *>? = v as? Map<*, *>
        fun str(x: Map<*, *>?, k: String) = x?.get(k)?.toString().orEmpty()
        val supported = setOf("vless", "vmess", "trojan", "shadowsocks")
        val outs = (root["outbounds"] as? List<*>).orEmpty().mapNotNull { m(it) }
        val o = outs.firstOrNull { str(it, "tag") == "proxy" && str(it, "protocol") in supported }
            ?: outs.firstOrNull { str(it, "protocol") in supported } ?: error("کانفیگ Xray خروجی پشتیبانی‌شده‌ای برای TUN ندارد")
        val st = m(o["streamSettings"]); val sec = str(st, "security")
        val sec2 = m(st?.get("realitySettings")) ?: m(st?.get("tlsSettings"))
        val q = linkedMapOf("security" to sec, "type" to str(st, "network"))
        sec2?.let {
            q["sni"] = str(it, "serverName"); q["fp"] = str(it, "fingerprint"); q["pbk"] = str(it, "publicKey"); q["sid"] = str(it, "shortId")
            q["alpn"] = (it["alpn"] as? List<*>)?.joinToString(",").orEmpty(); if (it["allowInsecure"] == true) q["allowInsecure"] = "1"
        }
        m(st?.get("wsSettings"))?.let { q["path"] = str(it, "path"); q["host"] = str(it, "host").ifBlank { str(m(it["headers"]), "Host") } }
        m(st?.get("grpcSettings"))?.let { q["serviceName"] = str(it, "serviceName") }
        m(st?.get("httpupgradeSettings"))?.let { q["path"] = str(it, "path"); q["host"] = str(it, "host") }
        val settings = m(o["settings"])
        val srv = m((settings?.get("vnext") as? List<*>)?.firstOrNull()) ?: m((settings?.get("servers") as? List<*>)?.firstOrNull()) ?: settings
        val host = str(srv, "address"); val port = str(srv, "port").toInt()
        val user = m((srv?.get("users") as? List<*>)?.firstOrNull()) ?: srv
        val out = linkedMapOf<String, Any?>("tag" to "proxy", "server" to host, "server_port" to port)
        when (str(o, "protocol")) {
            "vless" -> { out["type"] = "vless"; out["uuid"] = str(user, "id"); str(user, "flow").takeIf { it.isNotBlank() }?.let { out["flow"] = it } }
            "vmess" -> { out["type"] = "vmess"; out["uuid"] = str(user, "id"); out["security"] = str(user, "security").ifBlank { "auto" }; out["alter_id"] = str(user, "alterId").toIntOrNull() ?: 0 }
            "trojan" -> { out["type"] = "trojan"; out["password"] = str(srv, "password") }
            else -> { out["type"] = "shadowsocks"; out["method"] = str(srv, "method"); out["password"] = str(srv, "password") }
        }
        tls(q, host, force = out["type"] == "trojan" && sec != "none")?.let { out["tls"] = it }
        transport(q)?.let { out["transport"] = it }
        return out
    }

    private fun buildFrom(out: Map<String, Any?>): String = toJson(linkedMapOf(
        "log" to linkedMapOf("level" to "warn"),
        "dns" to linkedMapOf(
            "servers" to listOf(
                linkedMapOf("type" to "https", "tag" to "remote", "server" to "1.1.1.1", "detour" to "proxy"),
                linkedMapOf("type" to "local", "tag" to "local"),
            ),
            "final" to "remote",
        ),
        "outbounds" to listOf(out, linkedMapOf("type" to "direct", "tag" to "direct")),
        "route" to linkedMapOf(
            "rules" to listOf(
                linkedMapOf("action" to "sniff"),
                linkedMapOf("protocol" to "dns", "action" to "hijack-dns"),
                linkedMapOf("ip_is_private" to true, "outbound" to "direct"),
            ),
            "final" to "proxy", "auto_detect_interface" to true, "default_domain_resolver" to "local",
        ),
    ))
}
