package app.novax.client.core

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import app.novax.client.data.CheckProxy

object ConfigBuilder {

    private fun arr(vararg s: String) = JSONArray(s.toList())
    private fun arrOf(l: List<String>) = JSONArray(l)
    private fun isIp(h: String) = h.contains(':') || Regex("^\\d{1,3}(\\.\\d{1,3}){3}$").matches(h)

    private fun rule(outbound: String, block: JSONObject.() -> Unit = {}): JSONObject =
        JSONObject().put("type", "field").put("outboundTag", outbound).apply(block)

    private fun balRule(balancer: String, block: JSONObject.() -> Unit = {}): JSONObject =
        JSONObject().put("type", "field").put("balancerTag", balancer).apply(block)

    /** Domain list entries: plain "example.com" become "domain:example.com", prefixed ones are kept. */
    private fun domains(raw: String): List<String> = splitList(raw).map {
        if (it.contains(':')) it else "domain:$it"
    }

    /**
     * Outbound(s) for one profile, re-tagged as [tag]. Returns the list and the hostname that must be
     * resolved by the system resolver (never through the tunnel itself).
     */
    private fun outboundsFor(link: String, type: String, address: String, tag: String, s: AppSettings, cf: Boolean): Pair<List<JSONObject>, String?> {
        if (type == "json") {
            val src = JSONObject(link)
            val ob = src.optJSONArray("outbounds") ?: throw IllegalArgumentException("Config has no outbounds")
            val first = JSONObject(ob.getJSONObject(0).toString()).put("tag", tag)
            return listOf(first) to address.ifBlank { null }
        }
        val spec = LinkParser.toSpec(link) ?: throw IllegalArgumentException("Unsupported link")
        if (spec.type == "wireguard") return listOf(wireGuardOutbound(spec, tag)) to spec.address.ifBlank { null }
        val useClean = cf && s.cleanIp.isNotBlank()
        val frag = cf && s.fragment && spec.security == "tls"
        val list = mutableListOf(proxyOutbound(spec, s, tag, useClean, frag))
        val host = if (useClean) s.cleanIp.trim() else spec.address
        return list to host
    }

    /**
     * @param forTest build a config without the TUN inbound (used for real-delay tests).
     */
    fun build(p: Profile, s: AppSettings, assetsDir: File, forTest: Boolean = false): String {
        val hasGeoIp = File(assetsDir, "geoip.dat").exists()
        val hasGeoSite = File(assetsDir, "geosite.dat").exists()

        val outbounds = JSONArray()
        val proxyTag = "proxy"

        val (mainObs, mainHost) = outboundsFor(p.link, p.type, p.address, proxyTag, s, cf = true)
        mainObs.forEach { outbounds.put(it) }

        // ---- Bridge (good non-Cloudflare config) ----
        val bridgeSpec = if (s.bridgeOn && !forTest && s.bridgeLink.isNotBlank() && s.bridgeLink.trim() != p.link)
            LinkParser.parseAny(s.bridgeLink.trim()).firstOrNull() else null
        val bridge = bridgeSpec != null
        var bridgeHost: String? = null
        if (bridgeSpec != null) {
            val (bObs, bHost) = outboundsFor(bridgeSpec.link, bridgeSpec.type, bridgeSpec.address, "bridge", s, cf = false)
            bObs.forEach { outbounds.put(it) }
            bridgeHost = bHost
            if (s.bridgeMode == 1 && outbounds.getJSONObject(0).optString("protocol") != "wireguard") {
                // Chain: the Cloudflare outbound is dialed *through* the bridge.
                val main = outbounds.getJSONObject(0)
                val ss = main.optJSONObject("streamSettings") ?: JSONObject().also { main.put("streamSettings", it) }
                val so = ss.optJSONObject("sockopt") ?: JSONObject().also { ss.put("sockopt", it) }
                so.put("dialerProxy", "bridge")
            }
        }
        if (s.fragment && (0 until outbounds.length()).any {
                outbounds.getJSONObject(it).optJSONObject("streamSettings")?.optJSONObject("sockopt")?.optString("dialerProxy") == "fragment"
            }) outbounds.put(fragmentOutbound(s))

        val tags = (0 until outbounds.length()).map { outbounds.getJSONObject(it).optString("tag") }.toSet()
        if ("direct" !in tags) outbounds.put(JSONObject().put("tag", "direct").put("protocol", "freedom").put("settings", JSONObject()))
        if ("block" !in tags) outbounds.put(JSONObject().put("tag", "block").put("protocol", "blackhole").put("settings", JSONObject()))
        if ("dns-out" !in tags) outbounds.put(JSONObject().put("tag", "dns-out").put("protocol", "dns"))

        // ---- DNS ----
        val dnsServers = JSONArray()
        val localHosts = listOfNotNull(mainHost, bridgeHost).filter { !isIp(it) }.distinct()
        if (localHosts.isNotEmpty()) {
            dnsServers.put(JSONObject().put("address", "localhost").put("domains", arrOf(localHosts.map { "full:$it" })))
        }
        if (s.bypassIran) {
            val d = JSONArray().put("regexp:.*\\.ir$")
            if (hasGeoSite) d.put("geosite:category-ir")
            dnsServers.put(JSONObject().put("address", s.domesticDns.ifBlank { "178.22.122.100" }).put("domains", d).put("skipFallback", true))
        }
        dnsServers.put(s.remoteDns.ifBlank { "https://1.1.1.1/dns-query" })
        dnsServers.put("1.1.1.1")
        val dns = JSONObject().put("servers", dnsServers)
            .put("queryStrategy", if (s.ipv6) "UseIP" else "UseIPv4")
            .put("tag", "dns-internal")

        // In split mode with fallback, normal traffic goes through a balancer: Cloudflare first,
        // the bridge only if Cloudflare stops answering.
        val useBalancer = bridge && ((s.bridgeMode == 0 && s.bridgeFallback) || s.bridgeMode == 2)
        fun JSONArray.toMain(block: JSONObject.() -> Unit) {
            put(if (useBalancer) balRule("main", block) else rule(proxyTag, block))
        }

        // ---- Routing ----
        val rules = JSONArray()
        if (!forTest) rules.put(rule("dns-out") { put("inboundTag", arr("tun-in")); put("port", "53") })
        if (bridge && s.bridgeMode == 0 && s.bridgeDns) rules.put(rule("bridge") { put("inboundTag", arr("dns-internal")) })
        if (s.bypassLan) {
            rules.put(rule("direct") {
                put("ip", arr("10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16", "169.254.0.0/16", "127.0.0.0/8", "fc00::/7", "fe80::/10"))
            })
        }
        domains(s.blockDomains).takeIf { it.isNotEmpty() }?.let { d -> rules.put(rule("block") { put("domain", arrOf(d)) }) }
        if (s.blockAds && hasGeoSite) rules.put(rule("block") { put("domain", arr("geosite:category-ads-all")) })
        domains(s.directDomains).takeIf { it.isNotEmpty() }?.let { d -> rules.put(rule("direct") { put("domain", arrOf(d)) }) }
        if (s.bypassIran) {
            val d = JSONArray().put("regexp:.*\\.ir$")
            if (hasGeoSite) d.put("geosite:category-ir")
            rules.put(rule("direct") { put("domain", d) })
            if (hasGeoIp) rules.put(rule("direct") { put("ip", arr("geoip:ir")) })
        }
        if (s.blockQuic) rules.put(rule("block") { put("network", "udp"); put("port", "443") })
        if (bridge && s.bridgeMode == 0) {
            domains(s.bridgeDomains).takeIf { it.isNotEmpty() }?.let { d -> rules.put(rule("bridge") { put("domain", arrOf(d)) }) }
            if (s.bridgeUdp) rules.put(rule("bridge") { put("network", "udp") })
        }
        rules.toMain { put("network", "tcp,udp") }

        val routing = JSONObject()
            .put("domainStrategy", if (s.bypassIran) "IPIfNonMatch" else "AsIs")
            .put("rules", rules)
        if (useBalancer) {
            routing.put("balancers", JSONArray().put(JSONObject()
                .put("tag", "main")
                .put("selector", if (s.bridgeMode == 2) arr(proxyTag, "bridge") else arr(proxyTag))
                .apply { if (s.bridgeMode == 0) put("fallbackTag", "bridge") }
                .put("strategy", JSONObject().put("type", "leastPing"))))
        }

        val root = JSONObject()
            .put("log", JSONObject().put("loglevel", s.logLevel.ifBlank { "warning" }))
            .put("stats", JSONObject())
            .put("dns", dns)
            .put("outbounds", outbounds)
            .put("routing", routing)

        if (useBalancer) {
            root.put("observatory", JSONObject()
                .put("subjectSelector", if (s.bridgeMode == 2) arr(proxyTag, "bridge") else arr(proxyTag))
                .put("probeUrl", s.pingUrl.ifBlank { "https://www.gstatic.com/generate_204" })
                .put("probeInterval", "20s")
                .put("enableConcurrency", true))
        }

        if (forTest) {
            root.put("inbounds", JSONArray())
        } else {
            val tun = JSONObject()
                .put("tag", "tun-in")
                .put("protocol", "tun")
                .put("settings", JSONObject().put("name", "xray0").put("MTU", s.mtu).put("userLevel", 8))
            if (s.sniffing) tun.put("sniffing", JSONObject().put("enabled", true)
                .put("destOverride", arr("http", "tls", "quic")).put("routeOnly", true))
            val inbounds = JSONArray().put(tun)
            val checkPort = CheckProxy.allocate()
            if (checkPort > 0) inbounds.put(JSONObject().put("tag", "ip-check").put("listen", "127.0.0.1").put("port", checkPort)
                .put("protocol", "socks").put("settings", JSONObject().put("auth", "noauth").put("udp", false)))
            root.put("inbounds", inbounds)
        }
        val policy = JSONObject()
            .put("levels", JSONObject().put("8", JSONObject()
                .put("handshake", 4).put("connIdle", 300).put("uplinkOnly", 1).put("downlinkOnly", 1)))
            .put("system", JSONObject()
                .put("statsOutboundUplink", true)
                .put("statsOutboundDownlink", true))
        root.put("policy", policy)
        return root.toString()
    }

    /**
     * Xray config for a Mihomo (Clash YAML) profile: the TUN inbound hands every connection to
     * Mihomo's local SOCKS port and Mihomo applies the YAML's own groups and rules.
     * Sniffing rewrites the destination back to the domain so domain rules still match.
     */
    fun buildForMihomo(socksPort: Int, s: AppSettings): String {
        val outbounds = JSONArray()
            .put(JSONObject().put("tag", "proxy").put("protocol", "socks")
                .put("settings", JSONObject().put("servers", JSONArray().put(JSONObject()
                    .put("address", "127.0.0.1").put("port", socksPort).put("level", 8)))))
            .put(JSONObject().put("tag", "direct").put("protocol", "freedom").put("settings", JSONObject()))
            .put(JSONObject().put("tag", "block").put("protocol", "blackhole").put("settings", JSONObject()))
        val rules = JSONArray()
        if (s.blockQuic) rules.put(rule("block") { put("network", "udp"); put("port", "443") })
        rules.put(rule("proxy") { put("network", "tcp,udp") })
        val tun = JSONObject()
            .put("tag", "tun-in")
            .put("protocol", "tun")
            .put("settings", JSONObject().put("name", "xray0").put("MTU", s.mtu).put("userLevel", 8))
            .put("sniffing", JSONObject().put("enabled", true)
                .put("destOverride", arr("http", "tls", "quic")).put("routeOnly", false))
        return JSONObject()
            .put("log", JSONObject().put("loglevel", s.logLevel.ifBlank { "warning" }))
            .put("dns", JSONObject().put("servers", JSONArray().put("1.1.1.1")).put("tag", "dns-internal"))
            .put("inbounds", JSONArray().put(tun))
            .put("outbounds", outbounds)
            .put("routing", JSONObject().put("domainStrategy", "AsIs").put("rules", rules))
            .put("policy", JSONObject().put("levels", JSONObject().put("8", JSONObject()
                .put("handshake", 4).put("connIdle", 300).put("uplinkOnly", 1).put("downlinkOnly", 1))))
            .toString()
    }

    /** Xray's built-in WireGuard outbound (supports Cloudflare WARP's `reserved` bytes). */
    private fun wireGuardOutbound(sp: Spec, tag: String): JSONObject {
        val host = if (sp.address.contains(':') && !sp.address.startsWith("[")) "[${sp.address}]" else sp.address
        val allowed = splitList(sp.wgAllowed).ifEmpty { listOf("0.0.0.0/0", "::/0") }
        val peer = JSONObject()
            .put("publicKey", sp.wgPublicKey)
            .put("endpoint", "$host:${sp.port}")
            .put("allowedIPs", arrOf(allowed))
        if (sp.wgPsk.isNotBlank()) peer.put("preSharedKey", sp.wgPsk)
        sp.wgKeepAlive.trim().toIntOrNull()?.takeIf { it > 0 }?.let { peer.put("keepAlive", it) }
        val settings = JSONObject()
            .put("secretKey", sp.id)
            .put("address", arrOf(splitList(sp.wgAddress)))
            .put("peers", JSONArray().put(peer))
            .put("mtu", sp.wgMtu.trim().toIntOrNull() ?: 1280)
            .put("domainStrategy", "ForceIP")
        val reserved = splitList(sp.wgReserved).mapNotNull { it.toIntOrNull() }
        if (reserved.size == 3) settings.put("reserved", JSONArray(reserved))
        return JSONObject().put("tag", tag).put("protocol", "wireguard").put("settings", settings)
    }

    private fun fragmentOutbound(s: AppSettings) = JSONObject()
        .put("tag", "fragment").put("protocol", "freedom")
        .put("settings", JSONObject().put("fragment", JSONObject()
            .put("packets", s.fragPackets.ifBlank { "tlshello" })
            .put("length", s.fragLength.ifBlank { "10-20" })
            .put("interval", s.fragInterval.ifBlank { "10-20" })))

    private fun proxyOutbound(sp: Spec, s: AppSettings, tag: String, useClean: Boolean, frag: Boolean): JSONObject {
        val addr = if (useClean) s.cleanIp.trim() else sp.address
        val settings = JSONObject()
        when (sp.type) {
            "vless" -> settings.put("vnext", JSONArray().put(JSONObject()
                .put("address", addr).put("port", sp.port)
                .put("users", JSONArray().put(JSONObject()
                    .put("id", sp.id).put("encryption", sp.enc.ifBlank { "none" }).put("level", 8)
                    .apply { if (sp.flow.isNotBlank()) put("flow", sp.flow) }))))
            "vmess" -> settings.put("vnext", JSONArray().put(JSONObject()
                .put("address", addr).put("port", sp.port)
                .put("users", JSONArray().put(JSONObject()
                    .put("id", sp.id).put("alterId", sp.alterId).put("security", sp.vmessSecurity).put("level", 8)))))
            "trojan" -> settings.put("servers", JSONArray().put(JSONObject()
                .put("address", addr).put("port", sp.port).put("password", sp.id).put("level", 8)))
            "ss" -> settings.put("servers", JSONArray().put(JSONObject()
                .put("address", addr).put("port", sp.port).put("method", sp.method).put("password", sp.id).put("level", 8)))
        }
        val ob = JSONObject()
            .put("tag", tag)
            .put("protocol", if (sp.type == "ss") "shadowsocks" else sp.type)
            .put("settings", settings)
        if (sp.type != "ss") ob.put("streamSettings", stream(sp, s, frag, cf = tag == "proxy"))
        if (s.mux && sp.flow.isBlank() && sp.type != "ss" && sp.network in listOf("tcp", "ws", "httpupgrade")) {
            ob.put("mux", JSONObject().put("enabled", true).put("concurrency", s.muxConcurrency.coerceIn(1, 128)))
        }
        return ob
    }

    private fun stream(sp: Spec, s: AppSettings, frag: Boolean, cf: Boolean): JSONObject {
        val st = JSONObject().put("network", sp.network)
        val host = sp.host.ifBlank { sp.address }
        val path = sp.path.ifBlank { "/" }
        when (sp.network) {
            "ws" -> st.put("wsSettings", JSONObject().put("path", path).put("headers", JSONObject().put("Host", host)))
            "grpc" -> st.put("grpcSettings", JSONObject().put("serviceName", sp.path).put("multiMode", sp.mode == "multi"))
            "httpupgrade" -> st.put("httpupgradeSettings", JSONObject().put("path", path).put("host", host))
            "xhttp" -> st.put("xhttpSettings", JSONObject().put("path", path).put("host", host).put("mode", sp.mode.ifBlank { "auto" }))
        }
        val sniOverride = if (cf) s.sniOverride else ""
        val sni = sniOverride.ifBlank { sp.sni.ifBlank { sp.host.ifBlank { sp.address } } }
        val fp = sp.fp.ifBlank { s.fingerprint.ifBlank { "chrome" } }
        when (sp.security) {
            "tls" -> {
                val tls = JSONObject().put("serverName", sni).put("fingerprint", fp)
                    .put("allowInsecure", sp.allowInsecure || s.allowInsecure)
                if (sp.alpn.isNotBlank()) tls.put("alpn", JSONArray(sp.alpn.split(",").map { it.trim() }))
                st.put("security", "tls").put("tlsSettings", tls)
                if (frag) st.put("sockopt", JSONObject().put("dialerProxy", "fragment"))
            }
            "reality" -> st.put("security", "reality").put("realitySettings", JSONObject()
                .put("serverName", sni).put("fingerprint", fp)
                .put("publicKey", sp.pbk).put("shortId", sp.sid).put("spiderX", sp.spx))
            else -> st.put("security", "none")
        }
        return st
    }
}
