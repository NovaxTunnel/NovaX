package app.novax.client.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.res.stringResource
import app.novax.client.R

@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    borderBrush: Brush? = null,
    backgroundColor: Color? = null,
    borderWidth: androidx.compose.ui.unit.Dp = 1.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(24.dp)
    val base = modifier
        .clip(shape)
        .background(backgroundColor ?: Color.White.copy(alpha = 0.06f))
        .border(borderWidth, borderBrush ?: SolidColor(Color.White.copy(alpha = 0.10f)), shape)
    val m = if (onClick != null) base.clickable(onClick = onClick) else base
    Column(m.padding(16.dp), content = content)
}

@Composable
fun SectionCard(title: Int, icon: ImageVector, content: @Composable ColumnScope.() -> Unit) {
    GlassCard(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(32.dp).clip(RoundedCornerShape(10.dp)).background(Accent),
                contentAlignment = Alignment.Center,
            ) { Icon(icon, null, tint = Color.White, modifier = Modifier.size(18.dp)) }
            Spacer(Modifier.width(10.dp))
            Text(stringResource(title), color = TextHi, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        }
        Spacer(Modifier.height(12.dp))
        Column(verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
    }
}

@Composable
fun SwitchRow(title: String, desc: String? = null, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { onChange(!checked) }.padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = TextHi, fontSize = 15.sp)
            if (desc != null) Text(desc, color = TextLo, fontSize = 12.sp)
        }
        Switch(
            checked = checked, onCheckedChange = onChange,
            colors = SwitchDefaults.colors(
                checkedTrackColor = Violet, checkedThumbColor = Color.White,
                uncheckedTrackColor = Color.White.copy(alpha = 0.10f), uncheckedThumbColor = TextLo,
                uncheckedBorderColor = Color.Transparent,
            ),
        )
    }
}

@Composable
fun NovaField(
    value: String,
    onChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier.fillMaxWidth(),
    hint: String? = null,
    number: Boolean = false,
) {
    OutlinedTextField(
        value = value, onValueChange = onChange,
        label = { Text(label) }, singleLine = true, modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        supportingText = if (hint != null) { { Text(hint) } } else null,
        keyboardOptions = KeyboardOptions(keyboardType = if (number) KeyboardType.Number else KeyboardType.Text),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = Violet, unfocusedBorderColor = Color.White.copy(alpha = 0.14f),
            focusedLabelColor = Violet, unfocusedLabelColor = TextLo, cursorColor = Violet,
            focusedTextColor = TextHi, unfocusedTextColor = TextHi,
            focusedSupportingTextColor = TextLo, unfocusedSupportingTextColor = TextLo,
        ),
    )
}

@Composable
fun NovaChip(text: String, selected: Boolean, customColor: Color? = null, onClick: () -> Unit) {
    Text(
        text,
        color = if (selected) Color.White else TextLo,
        fontSize = 13.sp, fontWeight = FontWeight.Medium,
        modifier = Modifier
            .clip(RoundedCornerShape(14.dp))
            .then(if (selected) Modifier.background(customColor ?: Color.Transparent).let { if (customColor == null) Modifier.background(Accent) else it } else Modifier.background((customColor ?: Violet).copy(alpha = 0.16f)).border(1.dp, (customColor ?: Violet).copy(alpha = 0.40f), RoundedCornerShape(14.dp)))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
    )
}

@Composable
fun ChipRow(options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEachIndexed { i, o -> NovaChip(o, i == selected) { onSelect(i) } }
    }
}

@Composable
fun PingChip(ms: Long?) {
    if (ms == null) return
    val c = when { ms < 0 -> Rose; ms < 300 -> Mint; ms < 800 -> Amber; else -> Rose }
    val txt = if (ms < 0) "×" else "$ms ms"
    Text(
        txt, color = c, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
        modifier = Modifier.clip(RoundedCornerShape(10.dp)).background(c.copy(alpha = 0.14f)).padding(horizontal = 9.dp, vertical = 4.dp),
    )
}

fun protoLabel(type: String): String = when (type) {
    "wireguard" -> "WG"; "singbox" -> "SB"; "clash" -> "CL"; else -> type.take(2).uppercase()
}

/** Profiles that run a whole config file (Mihomo YAML, sing-box JSON) have no single server address. */
fun profileSubtitle(p: app.novax.client.core.Profile): String = when {
    p.type == "clash" -> "Clash / Mihomo · YAML"
    p.type == "singbox" && p.port == 0 -> "sing-box · JSON"
    else -> "${p.type} · ${p.address}:${p.port}"
}

fun protoColor(type: String): Color = when (type) {
    "vless" -> Violet; "vmess" -> Cyan; "trojan" -> Rose; "ss" -> Amber; else -> Mint
}

@Composable
fun BottomBar(selected: Int, onSelect: (Int) -> Unit) {
    val items = listOf(
        Icons.Rounded.Home to R.string.nav_home,
        Icons.Rounded.Dns to R.string.nav_servers,
        Icons.Rounded.CardGiftcard to R.string.nav_free,
        Icons.Rounded.Settings to R.string.nav_settings,
    )
    val shape = RoundedCornerShape(28.dp)
    Row(
        Modifier
            .navigationBarsPadding()
            .padding(horizontal = 20.dp, vertical = 12.dp)
            .fillMaxWidth()
            .clip(shape)
            .background(Color.White.copy(alpha = 0.07f))
            .border(1.dp, Color.White.copy(alpha = 0.10f), shape)
            .padding(6.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
    ) {
        items.forEachIndexed { i, (icon, label) ->
            val sel = i == selected
            val itemColor = animateColorAsState(
                targetValue = if (sel) MaterialTheme.colorScheme.primary else Color.Transparent,
                animationSpec = tween(220),
                label = "navigation-item-color",
            ).value
            Row(
                Modifier
                    .weight(1f)
                    .animateContentSize(tween(220))
                    .clip(RoundedCornerShape(22.dp))
                    .background(itemColor)
                    .clickable { onSelect(i) }
                    .padding(vertical = 11.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(icon, null, tint = if (sel) Color.White else TextLo, modifier = Modifier.size(22.dp))
                if (sel) {
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(label), color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}
