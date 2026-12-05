package app.novax.client.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Text
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.*
import androidx.compose.ui.text.style.TextOverflow
import app.novax.client.core.LinkParser
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.novax.client.BuildConfig
import app.novax.client.R
import app.novax.client.core.AppSettings
import app.novax.client.core.CoreBridge
import app.novax.client.data.Store

private val FINGERPRINTS = listOf("chrome", "firefox", "safari", "ios", "android", "edge", "random", "randomized")
private val FRAG_PRESETS = listOf(
    "Soft" to Triple("tlshello", "10-20", "10-20"),
    "Medium" to Triple("tlshello", "50-100", "10-30"),
    "Strong" to Triple("1-3", "1-5", "1-5"),
)
private val LOG_LEVELS = listOf("none", "error", "warning", "info", "debug")

@Composable
fun SettingsScreen(onPickApps: () -> Unit) {
    val st by Store.settings.collectAsStateWithLifecycle()
    fun upd(f: (AppSettings) -> AppSettings) = Store.updateSettings(f)

    Column(
        Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text(stringResource(R.string.settings), color = TextHi, fontSize = 24.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 4.dp))

        SectionCard(R.string.sec_appearance, Icons.Rounded.Palette) {
            Text("رنگ برنامه", color = TextLo, fontSize = 12.sp)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                NOVA_PALETTES.forEachIndexed { i, p ->
                    val on = st.theme == i
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.clickable { upd { it.copy(theme = i) } }) {
                        Box(
                            Modifier.size(46.dp).clip(CircleShape)
                                .background(Brush.linearGradient(listOf(p.primary, p.secondary)))
                                .border(if (on) 3.dp else 1.dp, if (on) Color.White else Color.White.copy(alpha = 0.2f), CircleShape),
                            contentAlignment = Alignment.Center,
                        ) { if (on) Icon(Icons.Rounded.Check, null, tint = Color.White) }
                        Spacer(Modifier.height(4.dp))
                        Text(p.name, color = if (on) TextHi else TextLo, fontSize = 11.sp)
                    }
                }
            }
            Text("سبک ترکیب رنگ", color = TextLo, fontSize = 12.sp)
            ChipRow(listOf("تک‌رنگ", "دورنگ", "سه‌رنگ"), st.paletteStyle - 1) { i ->
                upd { it.copy(paletteStyle = i + 1) }
            }
            val buttonSwatches = listOf(
                "پیش‌فرض" to 0L,
                "بنفش" to 0xFF7C5CFF.toLong(),
                "آبی" to 0xFF3B82F6.toLong(),
                "فیروزه‌ای" to 0xFF14B8A6.toLong(),
                "سبز" to 0xFF22C55E.toLong(),
                "نارنجی" to 0xFFFB923C.toLong(),
                "صورتی" to 0xFFEC4899.toLong(),
                "قرمز" to 0xFFEF4444.toLong(),
                "سفید" to 0xFFF1F5FF.toLong(),
            )
            listOf(
                "connect" to "اتصال",
                "scan_free" to "اسکن کانفیگ رایگان",
                "free_sub_add" to "افزودن اشتراک رایگان",
                "refresh_sources" to "به‌روزرسانی منابع",
            ).forEach { (key, label) ->
                Text("رنگ دکمه: $label", color = TextLo, fontSize = 12.sp)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    buttonSwatches.forEach { (name, value) ->
                        val selected = (st.buttonColors[key] ?: 0L) == value
                        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.clickable {
                            upd { current -> current.copy(buttonColors = if (value == 0L) current.buttonColors - key else current.buttonColors + (key to value)) }
                        }) {
                            Box(Modifier.size(32.dp).clip(CircleShape)
                                .background(if (value == 0L) Brush.linearGradient(listOf(Violet, Cyan)) else Brush.linearGradient(listOf(Color(value.toULong()), Color(value.toULong()))))
                                .border(if (selected) 3.dp else 1.dp, if (selected) Color.White else Color.White.copy(alpha = 0.25f), CircleShape))
                            Text(name, color = if (selected) TextHi else TextLo, fontSize = 10.sp)
                        }
                    }
                }
            }
            SwitchRow("درخشش پس‌زمینه", "نورهای رنگی پشت صفحه", st.glow) { v -> upd { it.copy(glow = v) } }
        }

        BridgeSection(st, ::upd)

        SectionCard(R.string.sec_cf, Icons.Rounded.Cloud) {
            SwitchRow(stringResource(R.string.fragment), stringResource(R.string.fragment_desc), st.fragment) { v -> upd { it.copy(fragment = v) } }
            AnimatedVisibility(st.fragment) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ChipRow(FRAG_PRESETS.map { it.first }, FRAG_PRESETS.indexOfFirst {
                    it.second == Triple(st.fragPackets, st.fragLength, st.fragInterval)
                }) { i -> val t = FRAG_PRESETS[i].second; upd { it.copy(fragPackets = t.first, fragLength = t.second, fragInterval = t.third) } }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NovaField(st.fragPackets, { v -> upd { it.copy(fragPackets = v) } }, stringResource(R.string.frag_packets), Modifier.weight(1.2f))
                    NovaField(st.fragLength, { v -> upd { it.copy(fragLength = v) } }, stringResource(R.string.frag_length), Modifier.weight(1f))
                    NovaField(st.fragInterval, { v -> upd { it.copy(fragInterval = v) } }, stringResource(R.string.frag_interval), Modifier.weight(1f))
                }
                }
            }
            NovaField(st.cleanIp, { v -> upd { it.copy(cleanIp = v) } }, stringResource(R.string.clean_ip), hint = stringResource(R.string.clean_ip_hint))
            NovaField(st.sniOverride, { v -> upd { it.copy(sniOverride = v) } }, stringResource(R.string.sni_override))
            Text(stringResource(R.string.fingerprint), color = TextLo, fontSize = 12.sp)
            ChipRow(FINGERPRINTS, FINGERPRINTS.indexOf(st.fingerprint)) { i -> upd { it.copy(fingerprint = FINGERPRINTS[i]) } }
            SwitchRow(stringResource(R.string.allow_insecure), null, st.allowInsecure) { v -> upd { it.copy(allowInsecure = v) } }
        }

        SectionCard(R.string.sec_tunnel, Icons.Rounded.Lan) {
            NovaField(st.mtu.toString(), { v -> v.toIntOrNull()?.let { m -> upd { it.copy(mtu = m.coerceIn(576, 9000)) } } },
                stringResource(R.string.mtu), number = true)
            SwitchRow(stringResource(R.string.ipv6), null, st.ipv6) { v -> upd { it.copy(ipv6 = v) } }
            SwitchRow(stringResource(R.string.mux), null, st.mux) { v -> upd { it.copy(mux = v) } }
            AnimatedVisibility(st.mux) {
                NovaField(st.muxConcurrency.toString(), { v -> v.toIntOrNull()?.let { m -> upd { it.copy(muxConcurrency = m.coerceIn(1, 128)) } } },
                    stringResource(R.string.mux_concurrency), number = true)
            }
            SwitchRow(stringResource(R.string.sniffing), stringResource(R.string.sniffing_desc), st.sniffing) { v -> upd { it.copy(sniffing = v) } }
            Text(stringResource(R.string.remote_dns), color = TextLo, fontSize = 12.sp)
            NovaField(st.remoteDns, { v -> upd { it.copy(remoteDns = v.trim()) } }, "DoH URL")
        }

        SectionCard(R.string.sec_routing, Icons.Rounded.AltRoute) {
            SwitchRow(stringResource(R.string.bypass_lan), null, st.bypassLan) { v -> upd { it.copy(bypassLan = v) } }
            SwitchRow(stringResource(R.string.bypass_iran), stringResource(R.string.bypass_iran_desc), st.bypassIran) { v -> upd { it.copy(bypassIran = v) } }
            Text(stringResource(R.string.per_app), color = TextLo, fontSize = 12.sp)
            val modes = listOf(R.string.per_app_off, R.string.per_app_only, R.string.per_app_bypass).map { stringResource(it) }
            ChipRow(modes, st.perAppMode) { i -> upd { it.copy(perAppMode = i) } }
            AnimatedVisibility(st.perAppMode != 0) {
                NovaChip(stringResource(R.string.choose_apps, st.apps.size), true, onClick = onPickApps)
            }
        }

        SectionCard(R.string.sec_connection, Icons.Rounded.Tune) {
            SwitchRow(stringResource(R.string.auto_reconnect), stringResource(R.string.auto_reconnect_desc), st.autoReconnect) { v -> upd { it.copy(autoReconnect = v) } }
            SwitchRow(stringResource(R.string.auto_best), stringResource(R.string.auto_best_desc), st.autoBest) { v -> upd { it.copy(autoBest = v) } }
            SwitchRow(stringResource(R.string.sort_ping), null, st.sortByPing) { v -> upd { it.copy(sortByPing = v) } }
            SwitchRow(stringResource(R.string.real_ping), stringResource(R.string.real_ping_desc), st.realPing) { v -> upd { it.copy(realPing = v) } }
            NovaField(st.pingUrl, { v -> upd { it.copy(pingUrl = v) } }, stringResource(R.string.ping_url))
            SwitchRow(stringResource(R.string.notif_speed), null, st.notifSpeed) { v -> upd { it.copy(notifSpeed = v) } }
            Text(stringResource(R.string.log_level), color = TextLo, fontSize = 12.sp)
            ChipRow(LOG_LEVELS, LOG_LEVELS.indexOf(st.logLevel)) { i -> upd { it.copy(logLevel = LOG_LEVELS[i]) } }
        }

        SectionCard(R.string.sec_filter, Icons.Rounded.Block) {
            SwitchRow(stringResource(R.string.block_quic), stringResource(R.string.block_quic_desc), st.blockQuic) { v -> upd { it.copy(blockQuic = v) } }
            SwitchRow(stringResource(R.string.block_ads), stringResource(R.string.block_ads_desc), st.blockAds) { v -> upd { it.copy(blockAds = v) } }
            NovaField(st.directDomains, { v -> upd { it.copy(directDomains = v) } }, stringResource(R.string.direct_domains), hint = stringResource(R.string.domains_hint))
            NovaField(st.blockDomains, { v -> upd { it.copy(blockDomains = v) } }, stringResource(R.string.block_domains), hint = stringResource(R.string.domains_hint))
            NovaField(st.domesticDns, { v -> upd { it.copy(domesticDns = v.trim()) } }, stringResource(R.string.domestic_dns))
        }

        SectionCard(R.string.sec_about, Icons.Rounded.Info) {
            val core = remember { CoreBridge.version() }
            Text("NovaX ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})", color = TextHi)
            Text("${stringResource(R.string.core_version)}: $core", color = TextLo, fontSize = 13.sp)
            var confirm by remember { mutableStateOf(false) }
            NovaChip(stringResource(if (confirm) R.string.reset_confirm else R.string.reset_settings), confirm) {
                if (confirm) { Store.resetSettings(); confirm = false } else confirm = true
            }
        }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun BridgeSection(st: AppSettings, upd: ((AppSettings) -> AppSettings) -> Unit) {
    val profiles by Store.profiles.collectAsStateWithLifecycle()
    var pick by remember { mutableStateOf(false) }
    SectionCard(R.string.sec_bridge, Icons.Rounded.Hub) {
        Text(stringResource(R.string.bridge_desc), color = TextLo, fontSize = 12.sp)
        SwitchRow(stringResource(R.string.bridge_on), null, st.bridgeOn) { v -> upd { it.copy(bridgeOn = v) } }
        AnimatedVisibility(st.bridgeOn) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                NovaChip(stringResource(R.string.bridge_light_preset), st.bridgeMode == 0 && !st.bridgeUdp && !st.bridgeFallback) {
                    upd { it.copy(bridgeMode = 0, bridgeDns = true, bridgeUdp = false, bridgeFallback = false) }
                }
                val current = profiles.firstOrNull { it.link == st.bridgeLink.trim() }?.name
                    ?: LinkParser.parseAny(st.bridgeLink).firstOrNull()?.name
                Text(
                    stringResource(R.string.bridge_current, current ?: stringResource(R.string.bridge_none)),
                    color = if (current != null) Mint else Amber, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                NovaField(st.bridgeLink, { v -> upd { it.copy(bridgeLink = v.trim()) } }, stringResource(R.string.bridge_link),
                    hint = stringResource(R.string.bridge_link_hint))
                Box {
                    NovaChip(stringResource(R.string.bridge_pick), true) { pick = true }
                    DropdownMenu(expanded = pick, onDismissRequest = { pick = false }) {
                        profiles.forEach { p ->
                            DropdownMenuItem(text = { Text(p.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                onClick = { pick = false; upd { it.copy(bridgeLink = p.link) } })
                        }
                    }
                }
                Text(stringResource(R.string.bridge_mode), color = TextLo, fontSize = 12.sp)
                ChipRow(listOf(stringResource(R.string.bridge_split), stringResource(R.string.bridge_balanced), stringResource(R.string.bridge_chain)), st.bridgeMode) { i ->
                    upd { it.copy(bridgeMode = i) }
                }
                Text(
                    stringResource(when (st.bridgeMode) { 0 -> R.string.bridge_split_desc; 2 -> R.string.bridge_balanced_desc; else -> R.string.bridge_chain_desc }),
                    color = TextLo, fontSize = 12.sp,
                )
                AnimatedVisibility(st.bridgeMode == 0) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        SwitchRow(stringResource(R.string.bridge_fallback), stringResource(R.string.bridge_fallback_desc), st.bridgeFallback) { v -> upd { it.copy(bridgeFallback = v) } }
                        SwitchRow(stringResource(R.string.bridge_dns), null, st.bridgeDns) { v -> upd { it.copy(bridgeDns = v) } }
                        SwitchRow(stringResource(R.string.bridge_udp), stringResource(R.string.bridge_udp_desc), st.bridgeUdp) { v -> upd { it.copy(bridgeUdp = v) } }
                        NovaField(st.bridgeDomains, { v -> upd { it.copy(bridgeDomains = v) } }, stringResource(R.string.bridge_domains),
                            hint = stringResource(R.string.domains_hint))
                    }
                }
            }
        }
    }
}
