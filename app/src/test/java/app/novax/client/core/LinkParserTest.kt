package app.novax.client.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LinkParserTest {
    @Test
    fun yamlNodesBecomeSeparateServers() {
        val yaml = """
            proxies:
              - name: "node-vless"
                type: vless
                server: 192.0.2.10
                port: 443
                uuid: 11111111-2222-3333-4444-555555555555
                network: ws
                tls: true
                servername: example.invalid
                ws-opts:
                  path: /ws
              - name: "node-trojan"
                type: trojan
                server: example.invalid
                port: 443
                password: pw
                sni: example.invalid
        """.trimIndent()

        val profiles = LinkParser.parseAny(yaml)

        assertEquals(listOf("node-vless", "node-trojan", "Clash / Mihomo · کامل"), profiles.map { it.name })
        assertEquals(listOf("vless", "trojan", "clash"), profiles.map { it.type })
        assertEquals(yaml, profiles.last().link)
    }

    @Test
    fun unsupportedNodesAlsoKeepTheFullMihomoProfile() {
        val yaml = """
            proxies:
              - name: "node-vless"
                type: vless
                server: 192.0.2.10
                port: 443
                uuid: 11111111-2222-3333-4444-555555555555
                network: ws
                tls: true
                servername: example.invalid
                ws-opts:
                  path: /ws
              - name: "modern-hysteria"
                type: hysteria2
                server: 192.0.2.20
                port: 8443
                password: test-password
        """.trimIndent()

        val profiles = LinkParser.parseAny(yaml)

        assertEquals(listOf("vless", "clash"), profiles.map { it.type })
        assertEquals("node-vless", profiles.first().name)
        assertEquals(yaml, profiles.last().link)
    }

    @Test
    fun providerBasedYamlIsPreservedAsNativeMihomoProfile() {
        val yaml = """
            proxy-providers:
              remote:
                type: http
                url: https://example.invalid/subscription
                path: ./providers/remote.yaml
                interval: 3600
            proxy-groups:
              - name: PROXY
                type: select
                use:
                  - remote
            rules:
              - MATCH,PROXY
        """.trimIndent()

        val profiles = LinkParser.parseAny(yaml)

        assertEquals(1, profiles.size)
        assertEquals("clash", profiles.single().type)
        assertEquals(yaml, profiles.single().link)
        assertTrue(profiles.single().name.isNotBlank())
    }

    @Test
    fun routingOnlyYamlIsPreservedAsNativeMihomoProfile() {
        val yaml = """
            proxy-groups:
              - name: PROXY
                type: select
                proxies:
                  - DIRECT
            rules:
              - MATCH,PROXY
        """.trimIndent()

        val profiles = LinkParser.parseAny(yaml)

        assertEquals(1, profiles.size)
        assertEquals("clash", profiles.single().type)
        assertEquals(yaml, profiles.single().link)
    }

    @Test
    fun wireGuardConfBecomesOneServer() {
        val conf = """
            [Interface]
            PrivateKey = AAAA+BBBB/CCCCDDDDEEEEFFFFGGGGHHHHIIIIJJJJKKK=
            Address = 172.16.0.2/32, 2606:4700:110:8a36::2/128
            MTU = 1280

            [Peer]
            PublicKey = bmXOC+F1FxEMF9dyiK2H5/1SUtzH0JuVo51h2wPfgyo=
            AllowedIPs = 0.0.0.0/0, ::/0
            Endpoint = engage.example.invalid:2408
        """.trimIndent()

        val profiles = LinkParser.parseAny(conf)

        assertEquals(1, profiles.size)
        val p = profiles.single()
        assertEquals("wireguard", p.type)
        assertEquals("engage.example.invalid", p.address)
        assertEquals(2408, p.port)
        val spec = LinkParser.toSpec(p.link)!!
        assertEquals("AAAA+BBBB/CCCCDDDDEEEEFFFFGGGGHHHHIIIIJJJJKKK=", spec.id)
        assertEquals("bmXOC+F1FxEMF9dyiK2H5/1SUtzH0JuVo51h2wPfgyo=", spec.wgPublicKey)
        assertEquals("1280", spec.wgMtu)
        assertTrue(spec.wgAddress.contains("172.16.0.2/32"))
    }

    @Test
    fun wireGuardLinkIsParsed() {
        val link = "wireguard://PRIV%2Bkey%3D@192.0.2.1:51820" +
            "?address=10.0.0.2%2F32&publickey=PUB%2FKEY%3D&reserved=1%2C2%2C3#My+WG"

        val profiles = LinkParser.parseAny(link)

        assertEquals(1, profiles.size)
        val p = profiles.single()
        assertEquals("wireguard", p.type)
        assertEquals("My WG", p.name)
        assertEquals("192.0.2.1", p.address)
        assertEquals(51820, p.port)
        val spec = LinkParser.toSpec(p.link)!!
        assertEquals("PRIV+key=", spec.id)
        assertEquals("PUB/KEY=", spec.wgPublicKey)
        assertEquals("1,2,3", spec.wgReserved)
    }
}
