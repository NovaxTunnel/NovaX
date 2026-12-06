package app.novax.desktop

import android.util.Base64
import app.novax.client.core.Profile
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.net.URLDecoder

/** Share link -> sing-box config (like v2rayN does when TUN is on). The desktop adds the tun/mixed inbounds. */
internal object SingBoxLink {
    private fun query(raw: String?): Map<String, String> = raw.orEmpty().split('&').filter { it.contains('=') }
        .associate { it.substringBefore('=') to URLDecoder.decode(it.substringAfter('='), "UTF-8") }

    private fun tls(q: Map<String, String>, host: String, force: Boolean = false): JSONObject? {
        val sec = q["security"].orEmpty()
        if (sec != "tls" && sec != "reality" && !force) return null
        val t = JSONObject().put("enabled", true).put("server_name", q["sni"]?.ifBlank { null } ?: q["host"]?.ifBlank { null } ?: host)
        q["alpn"]?.takeIf { it.isNotBlank() }?.let { t.put("alpn", JSONArray(it.split(','))) }
        q["fp"]?.takeIf { it.isNotBlank() }?.let { t.put("utls", JSONObject().put("enabled", true).put("fingerprint", it)) }
        if (q["allowInsecure"] == "1" || q["insecure"] == "1") t.put("insecure", true)
        if (sec == "reality") t.put("reality", JSONObject().put("enabled", true).put("public_key", q["pbk"].orEmpty()).put("short_id", q["sid"].orEmpty()))
        return t
    }

    private fun transport(q: Map<String, String>): JSONObject? {
        val host = q["host"]?.takeIf { it.isNotBlank() }
        return when (q["type"] ?: q["net"]) {
            "ws" -> JSONObject().put("type", "ws").put("path", q["path"] ?: "/").also { j -> host?.let { j.put("headers", JSONObject().put("Host", it)) } }
            "httpupgrade" -> JSONObject().put("type", "httpupgrade").put("path", q["path"] ?: "/").also { j -> host?.let { j.put("host", it) } }
            "grpc" -> JSONObject().put("type", "grpc").put("service_name", q["serviceName"] ?: q["path"] ?: "")
            else -> null
        }
    }

    private fun outbound(p: Profile): JSONObject {
        val link = p.link.trim()
        val out = JSONObject().put("tag", "proxy")
        val noFrag = link.substringBefore('#')
        when {
            link.startsWith("vless://") -> {
                val u = URI(noFrag); val q = query(u.rawQuery)
                out.put("type", "vless").put("server", u.host).put("server_port", u.port).put("uuid", u.userInfo)
                q["flow"]?.takeIf { it.isNotBlank() }?.let { out.put("flow", it) }
                tls(q, u.host)?.let { out.put("tls", it) }; transport(q)?.let { out.put("transport", it) }
            }
            link.startsWith("trojan://") -> {
                val u = URI(noFrag); val q = query(u.rawQuery)
                out.put("type", "trojan").put("server", u.host).put("server_port", u.port).put("password", URLDecoder.decode(u.userInfo, "UTF-8"))
                tls(q, u.host, force = q["security"] != "none")?.let { out.put("tls", it) }; transport(q)?.let { out.put("transport", it) }
            }
            link.startsWith("vmess://") -> {
                val j = JSONObject(String(Base64.decode(noFrag.removePrefix("vmess://"), 0), Charsets.UTF_8))
                val host = j.optString("add")
                val q = mapOf("type" to j.optString("net"), "host" to j.optString("host"), "path" to j.optString("path"),
                    "security" to (if (j.optString("tls") == "tls") "tls" else ""), "sni" to j.optString("sni"), "alpn" to j.optString("alpn"), "fp" to j.optString("fp"))
                out.put("type", "vmess").put("server", host).put("server_port", j.optString("port").toInt()).put("uuid", j.optString("id"))
                    .put("security", j.optString("scy").ifBlank { "auto" }).put("alter_id", j.optString("aid").toIntOrNull() ?: 0)
                tls(q, host)?.let { out.put("tls", it) }; transport(q)?.let { out.put("transport", it) }
            }
            link.startsWith("ss://") -> {
                val s = noFrag.removePrefix("ss://")
                val (creds, hostPort) = if (s.contains('@')) {
                    val ui = s.substringBefore('@')
                    (if (ui.contains(':')) URLDecoder.decode(ui, "UTF-8") else String(Base64.decode(ui, 0), Charsets.UTF_8)) to s.substringAfter('@').substringBefore('?').trimEnd('/')
                } else String(Base64.decode(s, 0), Charsets.UTF_8).let { it.substringBeforeLast('@') to it.substringAfterLast('@') }
                out.put("type", "shadowsocks").put("server", hostPort.substringBeforeLast(':')).put("server_port", hostPort.substringAfterLast(':').toInt())
                    .put("method", creds.substringBefore(':')).put("password", creds.substringAfter(':'))
            }
            else -> error("این نوع کانفیگ هنوز برای حالت TUN پشتیبانی نمی‌شود؛ TUN را خاموش کن.")
        }
        return out
    }

    fun build(p: Profile): String = JSONObject()
        .put("log", JSONObject().put("level", "warn"))
        .put("dns", JSONObject()
            .put("servers", JSONArray()
                .put(JSONObject().put("tag", "remote").put("address", "https://1.1.1.1/dns-query").put("detour", "proxy"))
                .put(JSONObject().put("tag", "local").put("address", "local").put("detour", "direct")))
            .put("rules", JSONArray().put(JSONObject().put("outbound", "any").put("server", "local")))
            .put("final", "remote"))
        .put("outbounds", JSONArray().put(outbound(p)).put(JSONObject().put("type", "direct").put("tag", "direct")))
        .put("route", JSONObject()
            .put("rules", JSONArray()
                .put(JSONObject().put("action", "sniff"))
                .put(JSONObject().put("protocol", "dns").put("action", "hijack-dns"))
                .put(JSONObject().put("ip_is_private", true).put("outbound", "direct")))
            .put("final", "proxy").put("auto_detect_interface", true))
        .toString()
}
