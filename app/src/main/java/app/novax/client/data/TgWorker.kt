package app.novax.client.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** Creates the user's own Telegram-proxy Worker on their Cloudflare account, using their API token. */
object TgWorker {
    private const val NAME = "novax-tg"
    private const val API = "https://api.cloudflare.com/client/v4/accounts/"

    private const val CODE = """export default {
  async fetch(request) {
    const u = new URL(request.url);
    const c = u.searchParams.get("c") || "";
    if (!/^[A-Za-z][A-Za-z0-9_]{3,31}${'$'}/.test(c)) return new Response("bad channel", { status: 400 });
    const before = u.searchParams.get("before");
    let target = "https://t.me/s/" + c;
    if (before && /^\d+${'$'}/.test(before)) target += "?before=" + before;
    const r = await fetch(target, { headers: { "User-Agent": "Mozilla/5.0" } });
    return new Response(await r.text(), { status: r.status, headers: { "content-type": "text/html; charset=utf-8" } });
  },
};"""

    private fun call(method: String, url: String, token: String, contentType: String?, body: ByteArray?): JSONObject {
        val c = URL(url).openConnection() as HttpURLConnection
        c.requestMethod = method; c.connectTimeout = 15_000; c.readTimeout = 25_000
        c.setRequestProperty("Authorization", "Bearer $token")
        if (body != null) { c.doOutput = true; c.setRequestProperty("Content-Type", contentType ?: "application/json"); c.outputStream.use { it.write(body) } }
        val text = (if (c.responseCode in 200..299) c.inputStream else c.errorStream).bufferedReader().readText()
        val j = runCatching { JSONObject(text) }.getOrDefault(JSONObject())
        if (!j.optBoolean("success", false)) error(j.optJSONArray("errors")?.optJSONObject(0)?.optString("message") ?: "HTTP ${c.responseCode}")
        return j
    }

    /** Returns the Worker URL. Token needs "Workers Scripts: Edit". Nothing is stored except the resulting URL. */
    suspend fun deploy(token: String, account: String): String = withContext(Dispatchers.IO) {
        val t = token.trim(); val a = account.trim()
        require(t.isNotEmpty() && a.isNotEmpty()) { "توکن و Account ID را وارد کن" }
        val b = "----novax" + System.currentTimeMillis()
        val body = ("--$b\r\nContent-Disposition: form-data; name=\"metadata\"\r\nContent-Type: application/json\r\n\r\n" +
            "{\"main_module\":\"worker.js\",\"compatibility_date\":\"2024-11-01\"}\r\n" +
            "--$b\r\nContent-Disposition: form-data; name=\"worker.js\"; filename=\"worker.js\"\r\nContent-Type: application/javascript+module\r\n\r\n" +
            CODE + "\r\n--$b--\r\n").toByteArray()
        call("PUT", "$API$a/workers/scripts/$NAME", t, "multipart/form-data; boundary=$b", body)
        runCatching { call("POST", "$API$a/workers/scripts/$NAME/subdomain", t, "application/json", "{\"enabled\":true}".toByteArray()) }
        val sub = call("GET", "$API$a/workers/subdomain", t, null, null).optJSONObject("result")?.optString("subdomain").orEmpty()
        if (sub.isBlank()) error("در حساب کلودفلر ساب‌دامینِ Workers فعال نیست؛ یک‌بار از داشبورد Workers را باز کن")
        "https://$NAME.$sub.workers.dev"
    }
}
