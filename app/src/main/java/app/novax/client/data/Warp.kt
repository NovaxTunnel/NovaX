package app.novax.client.data

import org.json.JSONObject
import java.math.BigInteger
import java.net.HttpURLConnection
import java.net.URL
import java.security.SecureRandom
import java.util.Base64

/** Free Cloudflare WARP: registers a device and returns a standard WireGuard .conf text. */
object Warp {
    private val P = BigInteger.ONE.shiftLeft(255).subtract(BigInteger.valueOf(19))
    private val A24 = BigInteger.valueOf(121665)

    private fun decode(b: ByteArray): BigInteger {
        val r = b.reversedArray(); r[0] = (r[0].toInt() and 0x7F).toByte()
        return BigInteger(1, r)
    }

    private fun encode(n: BigInteger): ByteArray {
        val raw = n.toByteArray().filterIndexed { i, v -> !(i == 0 && v.toInt() == 0) }.toByteArray()
        val out = ByteArray(32)
        for (i in raw.indices) if (raw.size - 1 - i < 32) out[raw.size - 1 - i] = raw[i]
        return out
    }

    /** RFC 7748 X25519. */
    fun x25519(k: ByteArray, u: ByteArray): ByteArray {
        val kk = k.copyOf()
        kk[0] = (kk[0].toInt() and 248).toByte()
        kk[31] = ((kk[31].toInt() and 127) or 64).toByte()
        val x1 = decode(u)
        var x2 = BigInteger.ONE; var z2 = BigInteger.ZERO
        var x3 = x1; var z3 = BigInteger.ONE
        var swap = 0
        for (t in 254 downTo 0) {
            val kt = (kk[t / 8].toInt() shr (t % 8)) and 1
            if (swap xor kt == 1) { val a = x2; x2 = x3; x3 = a; val b = z2; z2 = z3; z3 = b }
            swap = kt
            val a = (x2 + z2).mod(P); val aa = (a * a).mod(P)
            val b = (x2 - z2).mod(P); val bb = (b * b).mod(P)
            val e = (aa - bb).mod(P)
            val c = (x3 + z3).mod(P); val d = (x3 - z3).mod(P)
            val da = (d * a).mod(P); val cb = (c * b).mod(P)
            x3 = (da + cb).mod(P).let { (it * it).mod(P) }
            z3 = (x1 * (da - cb).mod(P).let { (it * it).mod(P) }).mod(P)
            x2 = (aa * bb).mod(P)
            z2 = (e * (aa + A24 * e).mod(P)).mod(P)
        }
        if (swap == 1) { val a = x2; x2 = x3; x3 = a; val b = z2; z2 = z3; z3 = b }
        return encode((x2 * z2.modPow(P - BigInteger.valueOf(2), P)).mod(P))
    }

    /**
     * @param endpoint "host:port" used in the generated config. Cloudflare's own
     * engage.cloudflareclient.com is often blocked in Iran; a raw IP usually works.
     */
    fun generate(endpoint: String = "162.159.192.1:2408"): String {
        val priv = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val base = ByteArray(32).also { it[0] = 9 }
        val pub = x25519(priv, base)
        val b64 = Base64.getEncoder()
        val pubB64 = b64.encodeToString(pub)

        val body = JSONObject()
            .put("key", pubB64).put("install_id", "").put("fcm_token", "")
            .put("tos", "2023-01-01T00:00:00.000Z").put("model", "PC")
            .put("serial_number", "").put("locale", "en_US")
        val c = URL("https://api.cloudflareclient.com/v0a2158/reg").openConnection() as HttpURLConnection
        c.requestMethod = "POST"; c.connectTimeout = 15_000; c.readTimeout = 20_000
        c.doOutput = true
        c.setRequestProperty("Content-Type", "application/json")
        c.setRequestProperty("User-Agent", "okhttp/3.12.1")
        c.setRequestProperty("CF-Client-Version", "a-6.3-2158")
        c.outputStream.use { it.write(body.toString().toByteArray()) }
        val text = (if (c.responseCode in 200..299) c.inputStream else c.errorStream).bufferedReader().readText()
        if (c.responseCode !in 200..299) error("HTTP ${c.responseCode}")
        val cfg = JSONObject(text).getJSONObject("config")
        val peer = cfg.getJSONArray("peers").getJSONObject(0)
        val addrs = cfg.getJSONObject("interface").getJSONObject("addresses")
        val clientId = cfg.optString("client_id")
        val reserved = runCatching { Base64.getDecoder().decode(clientId).joinToString(",") { (it.toInt() and 0xFF).toString() } }.getOrDefault("")
        return buildString {
            appendLine("[Interface]")
            appendLine("PrivateKey = ${b64.encodeToString(priv)}")
            appendLine("Address = ${addrs.getString("v4")}/32, ${addrs.getString("v6")}/128")
            appendLine("MTU = 1280")
            if (reserved.isNotEmpty()) appendLine("Reserved = $reserved")
            appendLine("[Peer]")
            appendLine("PublicKey = ${peer.getString("public_key")}")
            appendLine("Endpoint = $endpoint")
            appendLine("AllowedIPs = 0.0.0.0/0, ::/0")
        }
    }
}
