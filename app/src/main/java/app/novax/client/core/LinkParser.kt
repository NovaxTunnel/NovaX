package app.novax.client.core

import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import org.yaml.snakeyaml.LoaderOptions
import org.yaml.snakeyaml.Yaml
import org.yaml.snakeyaml.constructor.SafeConstructor
import java.net.URLEncoder
import java.net.URLDecoder
import java.util.UUID

object LinkParser {

    fun b64(s: String): String {
        var t = s.trim().filter { !it.isWhitespace() }.replace('-', '+').replace('_', '/')
        while (t.length % 4 != 0) t += "="
        return String(Base64.decode(t, Base64.DEFAULT), Charsets.UTF_8)
    }

    private fun dec(s: String): String = try { URLDecoder.decode(s, "UTF-8") } catch (e: Exception) { s }
    private fun truthy(s: String?) = s == "1" || s.equals("true", true)

    /** Accepts: share links (one per line), base64 subscription body, Xray JSON (object or array). */
    fun parseAny(text: String): List<Profile> {
        fun parseBody(candidate: String): List<Profile> {
            val value = candidate.removePrefix("\uFEFF").trim()
            if (value.isEmpty()) return emptyList()
            if (value.startsWith("{") || value.startsWith("[")) {
                parseJson(value).takeIf { it.isNotEmpty() }?.let { return it }
            }
            parseWireGuardConf(value)?.let { return listOf(it) }
            parseClashDocument(value)?.let { return it }
            return value.lineSequence().mapNotNull { parseLine(it) }.toList()
        }

        val raw = text.removePrefix("\uFEFF").trim()
        if (raw.isEmpty()) return emptyList()
        parseBody(raw).takeIf { it.isNotEmpty() }?.let { return it }

        // Providers commonly wrap YAML, JSON, or share links in standard or URL-safe Base64.
        val decoded = runCatching { b64(raw) }.getOrNull()
            ?.removePrefix("\uFEFF")?.trim()
            ?.takeIf { it.isNotEmpty() && it != raw }
            ?: return emptyList()
        return parseBody(decoded)
    }

    /**
     * A Clash/Mihomo YAML becomes one server per node, so each can be seen, pinged and picked, and
     * runs on the Xray core directly (no second hop). The whole YAML is only kept as a native
     * Mihomo profile when that is the only way to keep something: provider-based documents, or
     * nodes of a protocol Xray cannot run (Hysteria2, TUIC, WireGuard, plugins, chained dialers).
     */
    private fun parseClashDocument(text: String): List<Profile>? {
        val full = parseClashProfile(text, allowProxyListOnly = true) ?: return null
        val root = runCatching { Yaml(SafeConstructor(LoaderOptions())).load<Any>(text) as? Map<*, *> }
            .getOrNull() ?: return null
        val total = (root["proxies"] as? List<*>)?.size ?: 0
        val hasProviders = !(root["proxy-providers"] as? Map<*, *>).isNullOrEmpty()
        val nodes = parseClashYaml(text)
        if (nodes.isEmpty()) return listOf(full)
        // Keep the original Mihomo document even when every node can be flattened.
        // Flattening can silently drop protocol options, DNS, rules, providers and proxy groups.
        return nodes + full.copy(name = "Clash / Mihomo · کامل")
    }

    /** Preserve complete Clash documents so groups, rules, providers and DNS reach Mihomo unchanged. */
    private fun parseClashProfile(text: String, allowProxyListOnly: Boolean = false): Profile? = runCatching {
        val yaml = Yaml(SafeConstructor(LoaderOptions()))
        val root = yaml.load<Any>(text) as? Map<*, *> ?: return null
        val proxies = root["proxies"] as? List<*>
        val groups = root["proxy-groups"] as? List<*>
        val providers = root["proxy-providers"] as? Map<*, *>
        val ruleProviders = root["rule-providers"] as? Map<*, *>
        val hasInlineNodes = !proxies.isNullOrEmpty()
        val hasProviders = !providers.isNullOrEmpty()
        val hasRuleProviders = !ruleProviders.isNullOrEmpty()
        val hasGroups = !groups.isNullOrEmpty()
        val hasRules = (root["rules"] as? List<*>)?.isNotEmpty() == true
        val hasRouting = hasGroups || hasRules || hasProviders || hasRuleProviders
        // Preserve routing-only documents too: some subscriptions reference remote
        // providers or groups without an inline proxies list.
        if (!(hasInlineNodes || hasProviders || hasRuleProviders || hasGroups || hasRules) ||
            (!hasRouting && !allowProxyListOnly)) return null
        Profile(
            id = UUID.randomUUID().toString(),
            name = root["name"]?.toString()?.takeIf { it.isNotBlank() } ?: "Clash / Mihomo",
            link = text,
            type = "clash",
            address = "Mihomo",
            port = 0,
        )
    }.getOrNull()

    /**
     * Imports Clash/Mihomo YAML proxy lists. Nodes are converted to share links so the
     * existing Xray core remains the single runtime. Only protocols/transports that can
     * be represented by this app's current Xray core are accepted.
     */
    private fun parseClashYaml(text: String): List<Profile> = runCatching {
        val yaml = Yaml(SafeConstructor(LoaderOptions()))
        val root = yaml.load<Any>(text) as? Map<*, *> ?: return emptyList()
        val nodes = root["proxies"] as? List<*> ?: return emptyList()
        nodes.mapNotNull { raw ->
            val node = raw as? Map<*, *> ?: return@mapNotNull null
            val name = node["name"]?.toString()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val link = clashNodeToLink(node, name) ?: return@mapNotNull null
            parseLine(link)?.copy(name = name)
        }
    }.getOrDefault(emptyList())

    private fun clashNodeToLink(n: Map<*, *>, name: String): String? {
        fun value(key: String) = n[key]?.toString().orEmpty()
        fun nested(key: String): Map<*, *> = n[key] as? Map<*, *> ?: emptyMap<Any, Any>()
        fun enc(v: String) = URLEncoder.encode(v, "UTF-8").replace("+", "%20")
        val type = value("type").lowercase()
        val server = value("server")
        val port = value("port").toIntOrNull() ?: return null
        if (server.isBlank() || port !in 1..65535) return null
        val fragment = enc(name)
        val uriHost = if (server.contains(':') && !server.startsWith("[")) "[$server]" else server
        // A node dialed through another proxy cannot be flattened without changing its meaning.
        if (n["dialer-proxy"] != null) return null
        val ws = nested("ws-opts")
        val xh = nested("xhttp-opts")
        val rawNetwork = value("network").ifBlank { "tcp" }.lowercase()
        val network = if (rawNetwork == "ws" && ws["v2ray-http-upgrade"]?.toString() == "true") "httpupgrade" else rawNetwork
        if (network !in setOf("tcp", "ws", "grpc", "httpupgrade", "xhttp")) return null
        val wsHeaders = ws["headers"] as? Map<*, *> ?: emptyMap<Any, Any>()
        val grpc = nested("grpc-opts")
        val reality = nested("reality-opts")
        val tls = n["tls"]?.toString()?.toBooleanStrictOrNull() == true || type == "trojan"
        val security = if (reality.isNotEmpty()) "reality" else if (tls) "tls" else "none"
        val sni = value("servername").ifBlank { value("sni") }
        val host = wsHeaders["Host"]?.toString()
            ?: wsHeaders["host"]?.toString()
            ?: xh["host"]?.toString()
            ?: value("ws-headers")
        val path = when (network) {
            "grpc" -> grpc["grpc-service-name"]?.toString().orEmpty()
            "xhttp" -> xh["path"]?.toString().orEmpty()
            else -> ws["path"]?.toString().orEmpty()
        }
        val common = mutableListOf<String>()
        common += "type=$network"
        common += "security=$security"
        if (host.isNotBlank()) common += "host=${enc(host)}"
        if (path.isNotBlank()) common += (if (network == "grpc") "serviceName" else "path") + "=${enc(path)}"
        if (sni.isNotBlank()) common += "sni=${enc(sni)}"
        val fp = value("client-fingerprint")
        if (fp.isNotBlank()) common += "fp=${enc(fp)}"
        val alpn = (n["alpn"] as? List<*>)?.joinToString(",") ?: value("alpn")
        if (alpn.isNotBlank()) common += "alpn=${enc(alpn)}"
        if (n["skip-cert-verify"]?.toString()?.toBooleanStrictOrNull() == true) common += "allowInsecure=1"
        if (reality.isNotEmpty()) {
            reality["public-key"]?.toString()?.let { common += "pbk=${enc(it)}" }
            reality["short-id"]?.toString()?.let { common += "sid=${enc(it)}" }
        }

        return when (type) {
            "ss" -> {
                // SIP002 share URI. Plugin-based SS variants are deliberately rejected.
                if (value("plugin").isNotBlank()) return null
                val method = value("cipher")
                val password = value("password")
                if (method.isBlank() || password.isBlank()) return null
                val credentials = android.util.Base64.encodeToString(
                    "$method:$password".toByteArray(Charsets.UTF_8),
                    android.util.Base64.NO_WRAP or android.util.Base64.URL_SAFE
                ).trimEnd('=')
                "ss://$credentials@$uriHost:$port#$fragment"
            }
            "vmess" -> {
                val uuid = value("uuid")
                if (uuid.isBlank()) return null
                val j = JSONObject()
                    .put("v", "2").put("ps", name).put("add", server).put("port", port)
                    .put("id", uuid).put("aid", value("alterId").ifBlank { "0" })
                    .put("scy", value("cipher").ifBlank { "auto" })
                    .put("net", network).put("tls", if (tls) "tls" else "")
                    .put("host", host).put("path", path).put("sni", sni).put("fp", fp)
                    .put("alpn", alpn)
                    .put("allowInsecure", if (n["skip-cert-verify"]?.toString() == "true") "1" else "")
                val encoded = android.util.Base64.encodeToString(j.toString().toByteArray(), android.util.Base64.NO_WRAP)
                "vmess://$encoded"
            }
            "vless", "trojan" -> {
                val credential = if (type == "vless") value("uuid") else value("password")
                if (credential.isBlank()) return null
                if (type == "vless" && value("flow").isNotBlank()) common += "flow=${enc(value("flow"))}"
                val query = common.joinToString("&")
                "$type://${enc(credential)}@$uriHost:$port?$query#$fragment"
            }
            else -> null
        }
    }

    private fun parseJson(t: String): List<Profile> {
        val configs = mutableListOf<JSONObject>()
        try {
            if (t.startsWith("[")) {
                val a = JSONArray(t)
                for (i in 0 until a.length()) a.optJSONObject(i)?.let { configs.add(it) }
            } else configs.add(JSONObject(t))
        } catch (e: Exception) { return emptyList() }
        return configs.flatMap { c ->
            when {
                isSingBox(c) -> parseSingBox(c)
                c.optJSONArray("outbounds") != null -> listOf(xrayProfile(c))
                else -> emptyList()
            }
        }
    }

    private fun xrayProfile(c: JSONObject): Profile {
        val outs = c.getJSONArray("outbounds")
        var addr = ""; var port = 0
        for (i in 0 until outs.length()) {
            val s = outs.getJSONObject(i).optJSONObject("settings") ?: continue
            val node = s.optJSONArray("vnext")?.optJSONObject(0) ?: s.optJSONArray("servers")?.optJSONObject(0)
            if (node != null) { addr = node.optString("address"); port = node.optInt("port"); break }
        }
        val name = c.optString("remarks").ifBlank { outs.optJSONObject(0)?.optString("tag").orEmpty() }.ifBlank { "JSON config" }
        return Profile(UUID.randomUUID().toString(), name, c.toString(), "json", addr, port)
    }

    /** sing-box outbounds are typed with "type"; Xray's use "protocol". */
    private fun isSingBox(c: JSONObject): Boolean {
        val outs = c.optJSONArray("outbounds") ?: return c.optJSONArray("endpoints") != null
        var typed = false
        for (i in 0 until outs.length()) {
            val o = outs.optJSONObject(i) ?: continue
            if (o.has("protocol")) return false
            if (o.has("type")) typed = true
        }
        return typed
    }

    private val sbNonNodeTypes = setOf("direct", "block", "dns", "selector", "urltest")

    /**
     * A sing-box config becomes one server per proxy outbound (each runs as its own minimal config).
     * The full original config is kept as an extra profile only when something could not be split
     * out (outbounds chained through `detour`, WireGuard endpoints) or there was nothing to split.
     */
    private fun parseSingBox(c: JSONObject): List<Profile> {
        val outs = c.optJSONArray("outbounds") ?: JSONArray()
        val result = mutableListOf<Profile>()
        var candidates = 0
        for (i in 0 until outs.length()) {
            val o = outs.optJSONObject(i) ?: continue
            val type = o.optString("type")
            if (type in sbNonNodeTypes) continue
            candidates++
            val server = o.optString("server")
            val port = o.optInt("server_port", 0)
            if (server.isBlank() || port <= 0 || o.has("detour")) continue
            val node = JSONObject(o.toString()).put("tag", "proxy")
            node.remove("domain_resolver")
            val cfg = JSONObject()
                .put("outbounds", JSONArray().put(node).put(JSONObject().put("type", "direct").put("tag", "direct")))
                .put("route", JSONObject().put("final", "proxy"))
            val name = o.optString("tag").ifBlank { "$type · $server:$port" }
            result += Profile(UUID.randomUUID().toString(), name, cfg.toString(), "singbox", server, port)
        }
        if (result.isEmpty() || result.size < candidates || c.optJSONArray("endpoints") != null) {
            val base = c.optString("remarks").ifBlank { "sing-box" }
            val name = if (result.isEmpty()) base else "$base · کامل"
            result += Profile(UUID.randomUUID().toString(), name, c.toString(), "singbox", "sing-box", 0)
        }
        return result
    }

    private fun wgEnc(v: String): String = URLEncoder.encode(v, "UTF-8")

    /**
     * Parses a standard WireGuard .conf (first [Peer] only) into one server. It is stored as a single-line
     * wireguard:// link so it can be copied, exported, used as a bridge and refreshed from subscriptions.
     */
    fun parseWireGuardConf(text: String, nameHint: String = ""): Profile? = runCatching {
        if (!text.contains("[Interface]", true) || !text.contains("[Peer]", true)) return null
        var section = ""
        val iface = HashMap<String, String>()
        val peers = ArrayList<HashMap<String, String>>()
        for (raw in text.lines()) {
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#") || line.startsWith(";")) continue
            if (line.startsWith("[")) {
                section = line.trim('[', ']').trim().lowercase()
                if (section == "peer") peers.add(HashMap())
                continue
            }
            val eq = line.indexOf('=')
            if (eq <= 0) continue
            val key = line.substring(0, eq).trim().lowercase()
            val value = line.substring(eq + 1).trim()
            when (section) {
                "interface" -> iface[key] = value
                "peer" -> peers.lastOrNull()?.put(key, value)
            }
        }
        val peer = peers.firstOrNull() ?: return null
        val priv = iface["privatekey"].orEmpty()
        val pub = peer["publickey"].orEmpty()
        val endpoint = peer["endpoint"].orEmpty()
        if (priv.isBlank() || pub.isBlank() || endpoint.isBlank()) return null
        val (host, port) = splitHostPort(endpoint)
        if (host.isBlank()) return null

        val q = mutableListOf<String>()
        iface["address"]?.takeIf { it.isNotBlank() }?.let { q += "address=" + wgEnc(it) }
        q += "publickey=" + wgEnc(pub)
        peer["presharedkey"]?.takeIf { it.isNotBlank() }?.let { q += "presharedkey=" + wgEnc(it) }
        iface["mtu"]?.takeIf { it.isNotBlank() }?.let { q += "mtu=" + wgEnc(it) }
        (iface["reserved"] ?: peer["reserved"])?.takeIf { it.isNotBlank() }?.let { q += "reserved=" + wgEnc(it) }
        peer["persistentkeepalive"]?.takeIf { it.isNotBlank() }?.let { q += "keepalive=" + wgEnc(it) }
        peer["allowedips"]?.takeIf { it.isNotBlank() }?.let { q += "allowedips=" + wgEnc(it) }

        val name = nameHint.ifBlank { "WireGuard · $host" }
        val hostPart = if (host.contains(':')) "[$host]" else host
        val link = "wireguard://${wgEnc(priv)}@$hostPart:$port?${q.joinToString("&")}#${wgEnc(name)}"
        Profile(UUID.randomUUID().toString(), name, link, "wireguard", host, port)
    }.getOrNull()

    fun parseLine(raw: String): Profile? {
        val line = raw.trim()
        if (line.isEmpty()) return null
        if (line.startsWith("hysteria2://", true) || line.startsWith("hy2://", true) || line.startsWith("tuic://", true)) {
            return parseSingBoxShare(line)
        }
        val spec = try { toSpec(line) } catch (e: Exception) { null } ?: return null
        if (spec.address.isBlank()) return null
        return Profile(
            UUID.randomUUID().toString(),
            spec.name.ifBlank { "${spec.address}:${spec.port}" },
            line, spec.type, spec.address, spec.port,
        )
    }

    private fun parseSingBoxShare(link: String): Profile? = runCatching {
        val scheme = link.substringBefore("://").lowercase()
        val u = parseUri(link)
        require(u.host.isNotBlank() && u.port in 1..65535)
        val tls = JSONObject().put("enabled", true)
        u.q["sni"]?.takeIf { it.isNotBlank() }?.let { tls.put("server_name", it) }
        if (truthy(u.q["allowInsecure"]) || truthy(u.q["insecure"])) tls.put("insecure", true)
        u.q["alpn"]?.takeIf { it.isNotBlank() }?.let { tls.put("alpn", JSONArray(it.split(",").map(String::trim).filter(String::isNotBlank))) }
        val type = if (scheme == "tuic") "tuic" else "hysteria2"
        val outbound = JSONObject().put("type", type).put("tag", "proxy")
            .put("server", u.host).put("server_port", u.port).put("tls", tls)
        if (type == "hysteria2") {
            outbound.put("password", u.user)
            u.q["obfs"]?.takeIf { it.isNotBlank() }?.let { obfs ->
                outbound.put("obfs", JSONObject().put("type", obfs).put("password", u.q["obfs-password"].orEmpty()))
            }
        } else {
            outbound.put("uuid", u.user.substringBefore(':'))
            outbound.put("password", u.user.substringAfter(':', ""))
            outbound.put("congestion_control", u.q["congestion_control"] ?: "bbr")
            outbound.put("udp_relay_mode", u.q["udp_relay_mode"] ?: "native")
            if (truthy(u.q["zero_rtt_handshake"])) outbound.put("zero_rtt_handshake", true)
        }
        val config = JSONObject()
            .put("outbounds", JSONArray().put(outbound).put(JSONObject().put("type", "direct").put("tag", "direct")))
            .put("route", JSONObject().put("final", "proxy"))
        val name = u.name.ifBlank { "$type · ${u.host}:${u.port}" }
        Profile(UUID.randomUUID().toString(), name, config.toString(), "singbox", u.host, u.port)
    }.getOrNull()

    fun toSpec(link: String): Spec? {
        val l = link.trim()
        return when {
            l.startsWith("vmess://", true) -> vmess(l)
            l.startsWith("vless://", true) -> vlessLike(l, "vless")
            l.startsWith("trojan://", true) -> vlessLike(l, "trojan")
            l.startsWith("ss://", true) -> shadowsocks(l)
            l.startsWith("wireguard://", true) || l.startsWith("wg://", true) -> wireguard(l)
            else -> null
        }
    }

    private fun normNet(n: String): String = when (n.lowercase()) {
        "ws" -> "ws"
        "grpc", "gun" -> "grpc"
        "httpupgrade" -> "httpupgrade"
        "xhttp", "splithttp" -> "xhttp"
        else -> "tcp"
    }

    private fun vmess(link: String): Spec {
        val j = JSONObject(b64(link.substring(8).substringBefore('#')))
        return Spec(
            type = "vmess",
            name = j.optString("ps"),
            address = j.optString("add"),
            port = j.optString("port").toIntOrNull() ?: 443,
            id = j.optString("id"),
            alterId = j.optString("aid", "0").toIntOrNull() ?: 0,
            vmessSecurity = j.optString("scy").ifBlank { "auto" },
            network = normNet(j.optString("net", "tcp")),
            security = if (j.optString("tls") == "tls") "tls" else "none",
            host = j.optString("host"),
            path = j.optString("path"),
            sni = j.optString("sni"),
            fp = j.optString("fp"),
            alpn = j.optString("alpn"),
            mode = j.optString("type"),
            allowInsecure = truthy(j.optString("allowInsecure")),
        )
    }

    private class U(val user: String, val host: String, val port: Int, val q: Map<String, String>, val name: String)

    private fun splitHostPort(hp: String): Pair<String, Int> {
        return if (hp.startsWith("[")) {
            hp.substring(1, hp.indexOf(']')) to (hp.substringAfter("]:", "443").toIntOrNull() ?: 443)
        } else if (hp.contains(':')) {
            hp.substringBeforeLast(':') to (hp.substringAfterLast(':').toIntOrNull() ?: 443)
        } else hp to 443
    }

    private fun parseUri(link: String): U {
        var rest = link.substringAfter("://")
        val name = if ('#' in rest) dec(rest.substringAfter('#')) else ""
        rest = rest.substringBefore('#')
        val query = if ('?' in rest) rest.substringAfter('?') else ""
        rest = rest.substringBefore('?').trimEnd('/')
        val user = if ('@' in rest) dec(rest.substringBeforeLast('@')) else ""
        val (host, port) = splitHostPort(rest.substringAfterLast('@'))
        val q = HashMap<String, String>()
        query.split('&').filter { it.isNotEmpty() }.forEach {
            q[it.substringBefore('=')] = dec(it.substringAfter('=', ""))
        }
        return U(user, host, port, q, name)
    }

    private fun vlessLike(link: String, type: String): Spec {
        val u = parseUri(link)
        val net = normNet(u.q["type"] ?: "tcp")
        return Spec(
            type = type, name = u.name, address = u.host, port = u.port, id = u.user,
            flow = u.q["flow"].orEmpty(),
            enc = u.q["encryption"] ?: "none",
            network = net,
            security = u.q["security"] ?: if (type == "trojan") "tls" else "none",
            host = u.q["host"].orEmpty(),
            path = if (net == "grpc") u.q["serviceName"].orEmpty() else u.q["path"].orEmpty(),
            sni = u.q["sni"] ?: u.q["peer"] ?: "",
            fp = u.q["fp"].orEmpty(),
            alpn = u.q["alpn"].orEmpty(),
            mode = u.q["mode"].orEmpty(),
            pbk = u.q["pbk"].orEmpty(), sid = u.q["sid"].orEmpty(), spx = u.q["spx"].orEmpty(),
            allowInsecure = truthy(u.q["allowInsecure"]) || truthy(u.q["insecure"]),
        )
    }

    /** wireguard://PRIVATEKEY@host:port?address=..&publickey=..[&presharedkey=..&mtu=..&reserved=1,2,3]#name */
    private fun wireguard(link: String): Spec {
        val u = parseUri(link)
        // '+' in a base64 key may have been decoded as a space.
        fun key(v: String?) = v.orEmpty().trim().replace(' ', '+')
        return Spec(
            type = "wireguard", name = u.name, address = u.host, port = u.port,
            id = key(u.user),
            wgAddress = (u.q["address"] ?: u.q["ip"]).orEmpty(),
            wgPublicKey = key(u.q["publickey"] ?: u.q["public_key"] ?: u.q["peer_public_key"]),
            wgPsk = key(u.q["presharedkey"] ?: u.q["psk"] ?: u.q["pre_shared_key"]),
            wgMtu = u.q["mtu"].orEmpty(),
            wgReserved = u.q["reserved"].orEmpty(),
            wgKeepAlive = (u.q["keepalive"] ?: u.q["persistentkeepalive"]).orEmpty(),
            wgAllowed = (u.q["allowedips"] ?: u.q["allowed_ips"]).orEmpty(),
        )
    }

    private fun shadowsocks(link: String): Spec {
        var body = link.substring(5)
        val name = if ('#' in body) dec(body.substringAfter('#')) else ""
        body = body.substringBefore('#').substringBefore('?').trimEnd('/')
        val method: String; val pass: String; val host: String; val port: Int
        if ('@' in body) {
            val ui = body.substringBeforeLast('@')
            val cred = if (':' in ui) dec(ui) else b64(ui)
            method = cred.substringBefore(':'); pass = cred.substringAfter(':')
            val hp = splitHostPort(body.substringAfterLast('@')); host = hp.first; port = hp.second
        } else {
            val d = b64(body)
            val cred = d.substringBeforeLast('@')
            method = cred.substringBefore(':'); pass = cred.substringAfter(':')
            val hp = splitHostPort(d.substringAfterLast('@')); host = hp.first; port = hp.second
        }
        return Spec(type = "ss", name = name, address = host, port = port, id = pass, method = method)
    }
}
