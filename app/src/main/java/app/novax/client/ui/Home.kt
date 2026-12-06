package app.novax.client.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import app.novax.client.data.IpInfo
import app.novax.client.data.UpdateCheck
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.novax.client.R
import app.novax.client.core.VpnState
import app.novax.client.core.fmtBytes
import app.novax.client.core.fmtDuration
import app.novax.client.data.Store
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun HomeScreen(onToggle: () -> Unit, onOpenServers: () -> Unit) {
    val state by Store.vpn.collectAsStateWithLifecycle()
    val profiles by Store.profiles.collectAsStateWithLifecycle()
    val selectedId by Store.selectedId.collectAsStateWithLifecycle()
    val pings by Store.pings.collectAsStateWithLifecycle()
    val total by Store.total.collectAsStateWithLifecycle()
    val outboundTraffic by Store.outboundTraffic.collectAsStateWithLifecycle()
    val st by Store.settings.collectAsStateWithLifecycle()
    val since by Store.connectedSince.collectAsStateWithLifecycle()
    val selected = profiles.firstOrNull { it.id == selectedId } ?: profiles.firstOrNull()
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { now = System.currentTimeMillis(); delay(1000) } }

    val s = state
    val statusText: String
    val statusColor: Color
    when (s) {
        is VpnState.Connected -> { statusText = stringResource(R.string.connected); statusColor = Mint }
        is VpnState.Connecting -> { statusText = stringResource(R.string.connecting); statusColor = Amber }
        is VpnState.Error -> { statusText = s.message; statusColor = Rose }
        else -> { statusText = stringResource(R.string.tap_to_connect); statusColor = TextLo }
    }

    Column(
        Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(16.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(34.dp).clip(RoundedCornerShape(11.dp)).background(Accent), contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.Bolt, null, tint = Color.White, modifier = Modifier.size(20.dp))
            }
            Spacer(Modifier.width(10.dp))
            Text(stringResource(R.string.app_name), fontSize = 22.sp, fontWeight = FontWeight.Bold, color = TextHi)
        }

        Spacer(Modifier.height(20.dp))
        ConnectButton(s, onToggle)
        Spacer(Modifier.height(8.dp))

        Text(statusText, color = statusColor, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, maxLines = 8, overflow = TextOverflow.Ellipsis)
        if (s is VpnState.Connected) {
            Spacer(Modifier.height(2.dp))
            Text(fmtDuration(now - since), color = TextLo, fontSize = 15.sp)
        }

        Spacer(Modifier.height(14.dp))
        IpCard(s is VpnState.Connected)
        UpdateBanner()
        Spacer(Modifier.height(14.dp))
        GlassCard(Modifier.fillMaxWidth(), onClick = onOpenServers) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(46.dp).clip(RoundedCornerShape(15.dp))
                        .background(protoColor(selected?.type ?: "").copy(alpha = 0.18f)),
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.Rounded.Cloud, null, tint = protoColor(selected?.type ?: ""), modifier = Modifier.size(24.dp)) }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.selected_server), color = TextLo, fontSize = 12.sp)
                    Text(
                        selected?.name ?: stringResource(R.string.no_server),
                        color = TextHi, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    if (selected != null) Text(
                        profileSubtitle(selected),
                        color = TextLo, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
                PingChip(selected?.let { pings[it.id] })
                Icon(Icons.Rounded.ChevronRight, null, tint = TextLo)
            }
        }


        if (st.bridgeOn && st.bridgeLink.isNotBlank()) {
            Spacer(Modifier.height(14.dp))
            GlassCard(Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Hub, null, tint = Mint, modifier = Modifier.size(22.dp))
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.bridge_active), color = TextHi, fontWeight = FontWeight.SemiBold)
                        Text(
                            stringResource(if (st.bridgeMode == 0) R.string.bridge_mode_split else R.string.bridge_mode_chain),
                            color = TextLo, fontSize = 12.sp,
                        )
                    }
                }
                run {
                    val cloudflare = outboundTraffic["proxy"] ?: (0L to 0L)
                    val auxiliary = outboundTraffic["bridge"] ?: (0L to 0L)
                    Spacer(Modifier.height(12.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(R.string.cloudflare_outbound), color = Cyan, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            Text("↓ ${fmtBytes(cloudflare.second)}", color = TextHi, fontSize = 13.sp)
                            Text("↑ ${fmtBytes(cloudflare.first)}", color = TextHi, fontSize = 13.sp)
                        }
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(R.string.bridge_outbound), color = Mint, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            Text("↓ ${fmtBytes(auxiliary.second)}", color = TextHi, fontSize = 13.sp)
                            Text("↑ ${fmtBytes(auxiliary.first)}", color = TextHi, fontSize = 13.sp)
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(14.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            StatCard(Modifier.weight(1f), Icons.Rounded.ArrowDownward, R.string.download, fmtBytes(total.second), Cyan)
            StatCard(Modifier.weight(1f), Icons.Rounded.ArrowUpward, R.string.upload, fmtBytes(total.first), Violet)
        }
        Spacer(Modifier.height(6.dp))
        Text(stringResource(R.string.total_since_connect, fmtBytes(total.first + total.second)), color = TextLo, fontSize = 12.sp)
        Text(stringResource(R.string.traffic_stats_note), color = TextLo, fontSize = 10.sp, textAlign = TextAlign.Center)
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun StatCard(modifier: Modifier, icon: androidx.compose.ui.graphics.vector.ImageVector, label: Int, value: String, tint: Color) {
    GlassCard(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, tint = tint, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(stringResource(label), color = TextLo, fontSize = 12.sp)
        }
        Spacer(Modifier.height(6.dp))
        Text(value, color = TextHi, fontSize = 18.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun ConnectButton(state: VpnState, onClick: () -> Unit) {
    val on = state is VpnState.Connected
    val busy = state is VpnState.Connecting
    val inf = rememberInfiniteTransition(label = "pulse")
    val pulse by inf.animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(2400, easing = LinearEasing), RepeatMode.Restart),
        label = "p",
    )
    val color by animateColorAsState(if (on) Mint else if (busy) Amber else Violet, label = "c")
    val grad = when {
        on -> listOf(Mint, Cyan)
        busy -> listOf(Amber, Rose)
        else -> listOf(Violet, Cyan)
    }
    Box(Modifier.size(270.dp), contentAlignment = Alignment.Center) {
        if (on || busy) {
            repeat(3) { i ->
                val p = (pulse + i / 3f) % 1f
                Box(Modifier.size((170 + 100 * p).dp).border(2.dp, color.copy(alpha = (1f - p) * 0.5f), CircleShape))
            }
        }
        Box(Modifier.size(210.dp).clip(CircleShape).background(Brush.radialGradient(listOf(color.copy(alpha = 0.35f), Color.Transparent))))
        Box(
            Modifier
                .size(150.dp)
                .shadow(28.dp, CircleShape, ambientColor = color, spotColor = color)
                .clip(CircleShape)
                .background(Brush.linearGradient(grad))
                .clickable(onClick = onClick),
            contentAlignment = Alignment.Center,
        ) { Icon(Icons.Rounded.PowerSettingsNew, null, tint = Color.White, modifier = Modifier.size(64.dp)) }
    }
}

@Composable
private fun IpCard(connected: Boolean) {
    val real by IpInfo.real.collectAsStateWithLifecycle()
    val cur by IpInfo.current.collectAsStateWithLifecycle()
    LaunchedEffect(connected) {
        if (connected) {
            repeat(5) { attempt ->
                delay(if (attempt == 0) 2500 else 1800)
                IpInfo.refresh(true)
                if (IpInfo.current.value != null) return@LaunchedEffect
            }
        } else {
            repeat(3) { attempt ->
                IpInfo.refresh(false)
                if (IpInfo.current.value != null) return@LaunchedEffect
                if (attempt < 2) delay(1800)
            }
        }
    }
    val c = cur
    val r = real
    val (color, label) = when {
        c == null -> Color.White to "مشخص نشد"
        !connected -> Color.White to "قبل از اتصال"
        r != null && c.ip == r.ip -> Amber to "مخفی نشده"
        c.cc.equals("IR", true) -> Rose to "خروجی ایران؛ بد"
        else -> Mint to "عالی؛ مخفی شد"
    }
    GlassCard(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(12.dp).clip(RoundedCornerShape(6.dp)).background(color))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text("IP شما", color = TextLo, fontSize = 12.sp)
                Text(c?.ip ?: "—", color = TextHi, fontWeight = FontWeight.SemiBold)
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(label, color = color, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                if (c != null && c.cc.isNotBlank()) Text(c.cc, color = TextLo, fontSize = 11.sp)
            }
        }
    }
}

@Composable
private fun UpdateBanner() {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var up by remember { mutableStateOf<UpdateCheck.Update?>(null) }
    LaunchedEffect(Unit) { up = UpdateCheck.latest() }
    up?.let { u ->
        Spacer(Modifier.height(10.dp))
        GlassCard(Modifier.fillMaxWidth(), onClick = {
            runCatching { ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(u.url)).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }
        }) {
            Text("نسخهٔ جدید ${u.tag} آماده است؛ برای دانلود لمس کن", color = Cyan, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}
