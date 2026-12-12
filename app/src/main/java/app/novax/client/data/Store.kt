package app.novax.client.data

import android.content.Context
import android.content.SharedPreferences
import app.novax.client.core.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import java.util.UUID

object Store {
    private lateinit var sp: SharedPreferences
    private lateinit var appCtx: Context

    val profiles = MutableStateFlow<List<Profile>>(emptyList())
    val subs = MutableStateFlow<List<Subscription>>(emptyList())
    val subscriptionInfo = MutableStateFlow<Map<String, SubscriptionInfo>>(emptyMap())
    val freeStatus = MutableStateFlow("")
    val freeFound = MutableStateFlow<List<Pair<Profile, Long>>>(emptyList())
    val expandedSubs = MutableStateFlow<Map<String, Boolean>>(emptyMap())
    val selectedSubId = MutableStateFlow<String?>(null)
    val selectedId = MutableStateFlow<String?>(null)
    val settings = MutableStateFlow(AppSettings())
    val pings = MutableStateFlow<Map<String, Long>>(emptyMap())
    val pingQuality = MutableStateFlow<Map<String, PingQuality>>(emptyMap())

    val vpn = MutableStateFlow<VpnState>(VpnState.Disconnected)
    val speed = MutableStateFlow(0L to 0L)
    val connectedSince = MutableStateFlow(0L)
    val total = MutableStateFlow(0L to 0L)
    val outboundTraffic = MutableStateFlow<Map<String, Pair<Long, Long>>>(emptyMap())

    private fun pingKey(ms: Long?): Long = when { ms == null -> Long.MAX_VALUE - 1; ms < 0 -> Long.MAX_VALUE; else -> ms }

    fun sortedProfiles(list: List<Profile>, p: Map<String, Long>, byPing: Boolean): List<Profile> =
        if (!byPing || p.isEmpty()) list else list.sortedBy { pingKey(p[it.id]) }

    fun bestProfile(): Profile? = profiles.value
        .filter { (pingQuality.value[it.id]?.latencyMs ?: pings.value[it.id] ?: -1) > 0 }
        .minByOrNull { pingQuality.value[it.id]?.score ?: (pings.value[it.id] ?: Long.MAX_VALUE).toDouble() }

    fun radarRanking(limit: Int = 3): List<Pair<Profile, PingQuality>> =
        profiles.value.mapNotNull { profile ->
            pingQuality.value[profile.id]?.takeIf { it.latencyMs > 0 }?.let { profile to it }
        }.sortedBy { it.second.score }.take(limit)

    fun findProfile(id: String?): Profile? = profiles.value.firstOrNull { it.id == id }

    fun renameProfile(id: String, name: String) {
        profiles.value = profiles.value.map { if (it.id == id) it.copy(name = name) else it }
        saveProfiles()
    }

    fun duplicateProfile(id: String) {
        val p = findProfile(id) ?: return
        profiles.value = profiles.value + p.copy(id = UUID.randomUUID().toString(), name = p.name + " (2)", subId = null)
        saveProfiles()
    }

    fun deleteFailed(): Int {
        val bad = profiles.value.filter { (pings.value[it.id] ?: 0) < 0 }.map { it.id }.toSet()
        if (bad.isEmpty()) return 0
        profiles.value = profiles.value.filter { it.id !in bad }
        if (profiles.value.none { it.id == selectedId.value }) select(profiles.value.firstOrNull()?.id ?: "")
        saveProfiles()
        return bad.size
    }

    fun exportAll(): String = profiles.value.filter { it.type !in setOf("json", "clash", "singbox") }.joinToString("\n") { it.link }

    fun init(ctx: Context) {
        appCtx = ctx.applicationContext
        sp = ctx.getSharedPreferences("novax", Context.MODE_PRIVATE)
        profiles.value = loadProfiles()
        subs.value = loadSubs()
        subscriptionInfo.value = loadSubscriptionInfo()
        expandedSubs.value = loadExpandedSubs()
        selectedSubId.value = sp.getString("selected_subscription", null)?.takeIf { id -> id == "__local__" || subs.value.any { it.id == id } }
            ?: subs.value.firstOrNull()?.id ?: "__local__"
        selectedId.value = sp.getString("selected", null)
        migrateFragmentDefault()
        settings.value = loadSettings()
    }

    private fun migrateFragmentDefault() {
        val migrationKey = "migration_fragment_default_off_v1"
        if (sp.getBoolean(migrationKey, false)) return
        val json = try { JSONObject(sp.getString("settings", "{}") ?: "{}") } catch (_: Exception) { JSONObject() }
        json.put("fragment", false)
        sp.edit().putString("settings", json.toString()).putBoolean(migrationKey, true).apply()
    }

    fun selectedProfile(): Profile? =
        profiles.value.firstOrNull { it.id == selectedId.value } ?: profiles.value.firstOrNull()

    fun select(id: String) { selectedId.value = id; sp.edit().putString("selected", id).apply() }

    fun addProfiles(list: List<Profile>): Int {
        val fresh = list.filter { candidate ->
            profiles.value.none { it.link == candidate.link && it.subId == candidate.subId }
        }
        if (fresh.isNotEmpty()) {
            profiles.value = profiles.value + fresh
            if (selectedId.value == null) select(fresh.first().id)
            saveProfiles()
        }
        return fresh.size
    }

    fun importText(text: String, subId: String? = null): Int =
        addProfiles(LinkParser.parseAny(text).map { it.copy(subId = subId) })

    fun deleteProfile(id: String) {
        profiles.value = profiles.value.filter { it.id != id }
        if (selectedId.value == id) selectedId.value = profiles.value.firstOrNull()?.id
        sp.edit().putString("selected", selectedId.value).apply()
        saveProfiles()
    }

    fun addSub(name: String, url: String): Subscription {
        val u = url.trim()
        val s = Subscription(UUID.randomUUID().toString(), name.ifBlank { runCatching { URL(u).host }.getOrDefault(u) }, u)
        subs.value = subs.value + s
        saveSubs()
        return s
    }

    fun selectSubscription(id: String) {
        selectedSubId.value = id
        sp.edit().putString("selected_subscription", id).apply()
    }

    fun moveSubscription(id: String, direction: Int) {
        if (direction == 0) return
        val list = subs.value.toMutableList()
        val from = list.indexOfFirst { it.id == id }
        if (from < 0) return
        val to = (from + direction.coerceIn(-1, 1)).coerceIn(0, list.lastIndex)
        if (from == to) return
        val item = list.removeAt(from)
        list.add(to, item)
        subs.value = list
        saveSubs()
    }

    fun setSubscriptionExpanded(id: String, expanded: Boolean) {
        expandedSubs.value = expandedSubs.value + (id to expanded)
        saveExpandedSubs()
    }

    fun deleteSub(id: String) {
        subs.value = subs.value.filter { it.id != id }
        expandedSubs.value = expandedSubs.value - id
        subscriptionInfo.value = subscriptionInfo.value - id
        saveSubscriptionInfo()
        saveExpandedSubs()
        profiles.value = profiles.value.filter { it.subId != id }
        if (profiles.value.none { it.id == selectedId.value }) selectedId.value = profiles.value.firstOrNull()?.id
        saveSubs(); saveProfiles()
    }

    private fun freeSub(): Subscription =
        subs.value.firstOrNull { it.url == FreeConfigs.SUB_URL }
            ?: Subscription(UUID.randomUUID().toString(), FreeConfigs.SUB_NAME, FreeConfigs.SUB_URL)
                .also { subs.value = subs.value + it; saveSubs() }

    /** Discover into a temporary batch. Nothing is written to the user's server list yet. */
    suspend fun discoverFree(sources: List<String> = emptyList()): List<Pair<Profile, Long>> = withContext(Dispatchers.IO) {
        freeFound.value = emptyList()
        try {
            FreeConfigs.fetchAndTest(
                ctx = appCtx,
                st = settings.value,
                sources = sources.ifEmpty { RemoteSources.listSources(appCtx) },
                onProgress = { freeStatus.value = it },
                onWorking = { profile, ms ->
                    freeFound.update { current ->
                        if (current.any { it.first.link == profile.link }) current
                        else current + (profile to ms)
                    }
                },
            )
        } finally {
            freeStatus.value = ""
        }
    }

    /** Commit only healthy configs from the current discovery batch; existing servers are preserved. */
    fun addFreeBatch(): Int {
        val sub = freeSub()
        val fresh = freeFound.value.map { (profile, ms) -> profile.copy(subId = sub.id) to ms }
            .filter { (candidate, _) ->
                profiles.value.none { it.link == candidate.link && it.subId == sub.id }
            }
        if (fresh.isNotEmpty()) {
            profiles.value = profiles.value + fresh.map { it.first }
            pings.update { current -> current + fresh.associate { it.first.id to it.second } }
            if (selectedId.value == null) select(fresh.first().first.id)
            saveProfiles()
        }
        freeFound.value = emptyList()
        return fresh.size
    }

    /** Adds a one-tap free subscription once; returns the existing one if the URL is already there. */
    fun addFreeSubscription(name: String, url: String): Pair<Subscription, Boolean> {
        subs.value.firstOrNull { it.url == url }?.let { return it to false }
        return addSub(name, url) to true
    }

    fun discardFreeBatch() {
        freeFound.value = emptyList()
        freeStatus.value = ""
    }

    suspend fun refreshFree(): Int {
        discoverFree()
        return addFreeBatch()
    }

    /** Keeps the free public subscriptions fresh: refreshed in the background at most every 3 hours. */
    suspend fun autoRefreshFreeSubs() {
        val urls = RemoteSources.subscriptions(appCtx).map { it.second }.toSet()
        val now = System.currentTimeMillis()
        for (sub in subs.value.filter { it.url in urls }) {
            val key = "auto_refresh_" + sub.id
            if (now - sp.getLong(key, 0L) < 3 * 3600_000L) continue
            runCatching { refreshSub(sub) }.onSuccess { sp.edit().putLong(key, now).apply() }
        }
    }

    suspend fun refreshSub(sub: Subscription): Int = withContext(Dispatchers.IO) {
        if (sub.url == FreeConfigs.SUB_URL) return@withContext refreshFree()
        val (body, info) = fetch(sub.url)
        val parsedRaw = LinkParser.parseAny(body).distinctBy { it.link }
        require(parsedRaw.isNotEmpty()) {
            "پاسخ اشتراک دریافت شد، اما هیچ کانفیگ YAML، JSON یا لینک پشتیبانی‌شده‌ای در آن پیدا نشد"
        }

        // Reuse IDs for unchanged links and keep the selected server stable across refreshes.
        val previous = profiles.value.filter { it.subId == sub.id }.associateBy { it.link }
        val parsed = parsedRaw.map { fresh ->
            (previous[fresh.link]?.let { fresh.copy(id = it.id) } ?: fresh).copy(subId = sub.id)
        }
        val oldSelected = selectedProfile()
        val merged = profiles.value.filterNot { it.subId == sub.id } + parsed
        profiles.value = merged
        subscriptionInfo.value = if (info == null) subscriptionInfo.value - sub.id else subscriptionInfo.value + (sub.id to info)
        saveSubscriptionInfo()
        val keep = oldSelected?.let { selected -> merged.firstOrNull { it.link == selected.link } }
            ?: merged.firstOrNull { it.id == selectedId.value }
            ?: merged.firstOrNull()
        selectedId.value = keep?.id
        saveProfiles()
        parsed.size
    }

    private fun fetch(url: String): Pair<String, SubscriptionInfo?> {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15000
        c.readTimeout = 25000
        c.instanceFollowRedirects = true
        c.requestMethod = "GET"
        c.setRequestProperty("User-Agent", "NovaX/1.1.343")
        c.setRequestProperty("Accept", "application/yaml, text/yaml, application/x-yaml, text/plain, application/json, */*")
        c.setRequestProperty("Cache-Control", "no-cache")
        try {
            val code = c.responseCode
            val stream = if (code in 200..299) c.inputStream else c.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            require(code in 200..299) { "دریافت اشتراک ناموفق بود (HTTP $code)" }
            require(body.isNotBlank()) { "سرور اشتراک پاسخ خالی برگرداند" }
            require(body.length <= 8_000_000) { "حجم پاسخ اشتراک بیش از حد مجاز است" }
            val lower = body.trimStart().lowercase()
            require(!lower.startsWith("<!doctype html") && !lower.startsWith("<html")) {
                "سرور به‌جای محتوای اشتراک، صفحهٔ HTML برگرداند"
            }
            val userInfoHeader = c.getHeaderField("subscription-userinfo")
                ?: c.getHeaderField("Subscription-Userinfo")
            val fields = userInfoHeader
                ?.split(';')
                ?.mapNotNull { part ->
                    val key = part.substringBefore('=').trim().lowercase()
                    val value = part.substringAfter('=', "").trim().toLongOrNull()
                    if (key.isNotEmpty() && value != null) key to value else null
                }?.toMap().orEmpty()
            val info = userInfoHeader?.let {
                SubscriptionInfo(
                    uploadBytes = fields["upload"] ?: 0L,
                    downloadBytes = fields["download"] ?: 0L,
                    totalBytes = fields["total"]?.takeIf { value -> value > 0L },
                    expireAtEpochSeconds = fields["expire"]?.takeIf { value -> value > 0L },
                )
            }
            return body.removePrefix("\uFEFF") to info
        } finally {
            c.disconnect()
        }
    }

    /** Test the requested set concurrently with bounded parallelism. */
    suspend fun pingProfiles(ids: Collection<String>? = null) = pingBatch(ids)

    private suspend fun pingBatch(ids: Collection<String>?) = coroutineScope {
        val targets = if (ids == null) profiles.value else profiles.value.filter { it.id in ids }
        if (targets.isEmpty()) return@coroutineScope
        if (ids == null) {
            pings.value = emptyMap()
            pingQuality.value = emptyMap()
        } else {
            pings.update { it - ids }
            pingQuality.update { it - ids }
        }
        val st = settings.value
        val coreReal = runCatching { CoreBridge.init(appCtx); CoreBridge.hasRealDelay() }.getOrDefault(false)
        val real = coreReal
        val sem = Semaphore(if (real) 24 else 32)
        val externalSem = Semaphore(8)
        val pingUrl = st.pingUrl.ifBlank { "https://www.gstatic.com/generate_204" }
        val dir = CoreBridge.assetsDir(appCtx)
        targets.map { p ->
            async(Dispatchers.IO) {
                sem.withPermit {
                    if (p.type == "wireguard" && !coreReal) {
                        pings.update { it + (p.id to -1L) }
                        return@withPermit
                    }
                    val latency = when {
                        p.type == "clash" -> externalSem.withPermit { MihomoBridge.probe(appCtx, p.link, dir, pingUrl) }
                        p.type == "singbox" -> externalSem.withPermit { SingBoxBridge.probe(appCtx, p.link, pingUrl) }
                        real || p.type == "wireguard" -> withTimeoutOrNull(5_000) {
                            runCatching {
                                CoreBridge.measureDelay(ConfigBuilder.build(p, st, dir, forTest = true), pingUrl)
                            }.getOrDefault(-1L)
                        } ?: -1L
                        else -> tcpPing(p.address, p.port)
                    }
                    val successful = latency > 0
                    val quality = PingQuality(
                        latencyMs = latency,
                        jitterMs = -1L,
                        packetLossPercent = if (successful) 0 else 100,
                        successfulSamples = if (successful) 1 else 0,
                    )
                    pings.update { it + (p.id to latency) }
                    pingQuality.update { it + (p.id to quality) }
                }
            }
        }.awaitAll()
    }

    suspend fun pingAll() = pingProfiles(null)

    suspend fun pingSub(subId: String) {
        val ids = profiles.value.filter { it.subId == subId }.map { it.id }
        pingProfiles(ids)
    }

    suspend fun pingOne(profileId: String) = pingProfiles(listOf(profileId))

    private fun tcpPing(host: String, port: Int): Long {
        if (host.isBlank() || port <= 0) return -1
        return try {
            val t0 = System.nanoTime()
            Socket().use { it.connect(InetSocketAddress(host, port), 1400) }
            (System.nanoTime() - t0) / 1_000_000
        } catch (e: Exception) { -1 }
    }

    fun updateSettings(f: (AppSettings) -> AppSettings) {
        settings.value = f(settings.value)
        sp.edit().putString("settings", settings.value.toJson().toString()).apply()
    }

    fun resetSettings() {
        val keep = settings.value
        settings.value = AppSettings(apps = keep.apps, perAppMode = keep.perAppMode, bridgeLink = keep.bridgeLink, theme = keep.theme, glow = keep.glow)
        sp.edit().putString("settings", settings.value.toJson().toString()).apply()
    }

    private fun saveProfiles() {
        val a = JSONArray()
        profiles.value.forEach {
            a.put(JSONObject().put("id", it.id).put("name", it.name).put("link", it.link).put("type", it.type)
                .put("address", it.address).put("port", it.port).put("subId", it.subId ?: JSONObject.NULL))
        }
        sp.edit().putString("profiles", a.toString()).apply()
    }

    private fun loadProfiles(): List<Profile> = try {
        val a = JSONArray(sp.getString("profiles", "[]"))
        (0 until a.length()).map {
            val o = a.getJSONObject(it)
            Profile(o.getString("id"), o.getString("name"), o.getString("link"), o.getString("type"),
                o.optString("address"), o.optInt("port"), if (o.isNull("subId")) null else o.optString("subId"))
        }
    } catch (e: Exception) { emptyList() }

    private fun saveSubs() {
        val a = JSONArray()
        subs.value.forEach { a.put(JSONObject().put("id", it.id).put("name", it.name).put("url", it.url)) }
        sp.edit().putString("subs", a.toString()).apply()
    }

    private fun loadSubs(): List<Subscription> = try {
        val a = JSONArray(sp.getString("subs", "[]"))
        (0 until a.length()).map { val o = a.getJSONObject(it); Subscription(o.getString("id"), o.getString("name"), o.getString("url")) }
    } catch (e: Exception) { emptyList() }

    private fun saveSubscriptionInfo() {
        val json = JSONObject()
        subscriptionInfo.value.forEach { (id, info) ->
            json.put(id, JSONObject()
                .put("upload", info.uploadBytes)
                .put("download", info.downloadBytes)
                .put("total", info.totalBytes ?: -1L)
                .put("expire", info.expireAtEpochSeconds ?: -1L))
        }
        sp.edit().putString("subscription_info", json.toString()).apply()
    }

    private fun loadSubscriptionInfo(): Map<String, SubscriptionInfo> = try {
        val json = JSONObject(sp.getString("subscription_info", "{}") ?: "{}")
        buildMap {
            val keys = json.keys()
            while (keys.hasNext()) {
                val id = keys.next()
                val item = json.optJSONObject(id) ?: continue
                put(id, SubscriptionInfo(
                    uploadBytes = item.optLong("upload", 0L),
                    downloadBytes = item.optLong("download", 0L),
                    totalBytes = item.optLong("total", -1L).takeIf { it > 0L },
                    expireAtEpochSeconds = item.optLong("expire", -1L).takeIf { it > 0L },
                ))
            }
        }
    } catch (_: Exception) { emptyMap() }

    private fun saveExpandedSubs() {
        val json = JSONObject()
        expandedSubs.value.forEach { (id, expanded) -> json.put(id, expanded) }
        sp.edit().putString("expanded_subscriptions", json.toString()).apply()
    }

    private fun loadExpandedSubs(): Map<String, Boolean> = try {
        val json = JSONObject(sp.getString("expanded_subscriptions", "{}") ?: "{}")
        buildMap {
            val keys = json.keys()
            while (keys.hasNext()) {
                val id = keys.next()
                put(id, json.optBoolean(id, true))
            }
        }
    } catch (_: Exception) { emptyMap() }

    private fun AppSettings.toJson() = JSONObject()
        .put("fragment", fragment).put("fragPackets", fragPackets).put("fragLength", fragLength).put("fragInterval", fragInterval)
        .put("cleanIp", cleanIp).put("sniOverride", sniOverride).put("fingerprint", fingerprint).put("allowInsecure", allowInsecure)
        .put("mtu", mtu).put("ipv6", ipv6).put("mux", mux).put("remoteDns", remoteDns)
        .put("bypassLan", bypassLan).put("bypassIran", bypassIran).put("perAppMode", perAppMode)
        .put("apps", JSONArray(apps.toList()))
        .put("bridgeOn", bridgeOn).put("bridgeLink", bridgeLink).put("bridgeMode", bridgeMode).put("bridgeDns", bridgeDns)
        .put("bridgeUdp", bridgeUdp).put("bridgeFallback", bridgeFallback).put("bridgeDomains", bridgeDomains)
        .put("blockQuic", blockQuic).put("blockAds", blockAds).put("sniffing", sniffing).put("muxConcurrency", muxConcurrency)
        .put("logLevel", logLevel).put("sortByPing", sortByPing).put("autoBest", autoBest).put("realPing", realPing)
        .put("pingUrl", pingUrl).put("autoReconnect", autoReconnect).put("notifSpeed", notifSpeed).put("domesticDns", domesticDns)
        .put("directDomains", directDomains).put("blockDomains", blockDomains).put("theme", theme).put("glow", glow)
        .put("paletteStyle", paletteStyle).put("buttonColors", JSONObject().apply { buttonColors.forEach { (k, v) -> put(k, v) } })

    private fun loadSettings(): AppSettings {
        val j = try { JSONObject(sp.getString("settings", "{}")!!) } catch (e: Exception) { JSONObject() }
        val d = AppSettings()
        return AppSettings(
            fragment = j.optBoolean("fragment", d.fragment),
            fragPackets = j.optString("fragPackets", d.fragPackets),
            fragLength = j.optString("fragLength", d.fragLength),
            fragInterval = j.optString("fragInterval", d.fragInterval),
            cleanIp = j.optString("cleanIp", d.cleanIp),
            sniOverride = j.optString("sniOverride", d.sniOverride),
            fingerprint = j.optString("fingerprint", d.fingerprint),
            allowInsecure = j.optBoolean("allowInsecure", d.allowInsecure),
            mtu = j.optInt("mtu", d.mtu),
            ipv6 = j.optBoolean("ipv6", d.ipv6),
            mux = j.optBoolean("mux", d.mux),
            remoteDns = j.optString("remoteDns", d.remoteDns),
            bypassLan = j.optBoolean("bypassLan", d.bypassLan),
            bypassIran = j.optBoolean("bypassIran", d.bypassIran),
            perAppMode = j.optInt("perAppMode", d.perAppMode),
            apps = j.optJSONArray("apps")?.let { a -> (0 until a.length()).map { a.getString(it) }.toSet() } ?: emptySet(),
            bridgeOn = j.optBoolean("bridgeOn", d.bridgeOn),
            bridgeLink = j.optString("bridgeLink", d.bridgeLink),
            bridgeMode = j.optInt("bridgeMode", d.bridgeMode),
            bridgeDns = j.optBoolean("bridgeDns", d.bridgeDns),
            bridgeUdp = j.optBoolean("bridgeUdp", d.bridgeUdp),
            bridgeFallback = j.optBoolean("bridgeFallback", d.bridgeFallback),
            bridgeDomains = j.optString("bridgeDomains", d.bridgeDomains),
            blockQuic = j.optBoolean("blockQuic", d.blockQuic),
            blockAds = j.optBoolean("blockAds", d.blockAds),
            sniffing = j.optBoolean("sniffing", d.sniffing),
            muxConcurrency = j.optInt("muxConcurrency", d.muxConcurrency),
            logLevel = j.optString("logLevel", d.logLevel),
            sortByPing = j.optBoolean("sortByPing", d.sortByPing),
            autoBest = j.optBoolean("autoBest", d.autoBest),
            realPing = j.optBoolean("realPing", d.realPing),
            pingUrl = j.optString("pingUrl", d.pingUrl),
            autoReconnect = j.optBoolean("autoReconnect", d.autoReconnect),
            notifSpeed = j.optBoolean("notifSpeed", d.notifSpeed),
            domesticDns = j.optString("domesticDns", d.domesticDns),
            directDomains = j.optString("directDomains", d.directDomains),
            blockDomains = j.optString("blockDomains", d.blockDomains),
            theme = j.optInt("theme", d.theme),
            glow = j.optBoolean("glow", d.glow),
            paletteStyle = j.optInt("paletteStyle", d.paletteStyle).coerceIn(1, 3),
            buttonColors = j.optJSONObject("buttonColors")?.let { obj -> buildMap { val keys = obj.keys(); while (keys.hasNext()) { val key = keys.next(); put(key, obj.optLong(key)) } } } ?: emptyMap(),
        )
    }
}
