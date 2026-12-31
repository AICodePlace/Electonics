package com.aicodeplace.darkcoin

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CreditCard
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.ShoppingBag
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

val Mono = FontFamily.Monospace

@Composable
fun Panel(modifier: Modifier = Modifier, padding: Boolean = true, content: @Composable ColumnScope.() -> Unit) {
    Surface(modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
        Column(if (padding) Modifier.padding(18.dp) else Modifier, content = content)
    }
}

@Composable
fun Overline(text: String, modifier: Modifier = Modifier) =
    Text(text.uppercase(), modifier, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        letterSpacing = 1.sp, fontWeight = FontWeight.SemiBold)

enum class Tone { OK, WARN, BAD, INFO }

@Composable
fun Banner(tone: Tone, title: String, text: String = "", modifier: Modifier = Modifier) {
    val sig = LocalSignals.current
    val (fg, bg, icon) = when (tone) {
        Tone.OK -> Triple(sig.ok, sig.okSoft, Icons.Filled.CheckCircle)
        Tone.WARN -> Triple(sig.warn, sig.warnSoft, Icons.Filled.Warning)
        Tone.BAD -> Triple(sig.bad, sig.badSoft, Icons.Filled.Warning)
        Tone.INFO -> Triple(MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.primaryContainer, Icons.Filled.Info)
    }
    Row(modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(bg).border(1.dp, fg.copy(alpha = .25f), RoundedCornerShape(12.dp))
        .padding(14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(icon, null, tint = fg, modifier = Modifier.size(20.dp))
        Column {
            Text(title, fontWeight = FontWeight.SemiBold, color = fg)
            if (text.isNotBlank()) Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
        }
    }
}

@Composable
fun KeyValue(key: String, value: String, mono: Boolean = false, last: Boolean = false) {
    Row(Modifier.fillMaxWidth().padding(vertical = 11.dp), verticalAlignment = Alignment.Top) {
        Text(key, Modifier.width(130.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        Text(value.ifBlank { "—" }, Modifier.weight(1f), fontWeight = FontWeight.Medium, fontFamily = if (mono) Mono else null,
            style = MaterialTheme.typography.bodyMedium)
    }
    if (!last) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
}

@Composable
fun Initial(name: String, modifier: Modifier = Modifier, size: Int = 40) {
    Box(modifier.size(size.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer), contentAlignment = Alignment.Center) {
        Text(name.trim().take(1).uppercase().ifBlank { "?" }, color = MaterialTheme.colorScheme.onPrimaryContainer, fontWeight = FontWeight.Bold)
    }
}

fun kindIcon(l: Line): ImageVector = when (l.kind) {
    "topup" -> Icons.Filled.CreditCard
    "payment" -> Icons.Filled.ShoppingBag
    "refund" -> Icons.AutoMirrored.Filled.Undo
    else -> if (l.incoming) Icons.Filled.ArrowDownward else Icons.Filled.ArrowUpward
}

@Composable
fun KindBadge(l: Line, size: Int = 40) {
    val sig = LocalSignals.current
    val (fg, bg) = if (l.incoming) sig.ok to sig.okSoft else MaterialTheme.colorScheme.primary to MaterialTheme.colorScheme.primaryContainer
    Box(Modifier.size(size.dp).clip(RoundedCornerShape(12.dp)).background(bg), contentAlignment = Alignment.Center) {
        Icon(kindIcon(l), null, tint = fg, modifier = Modifier.size((size / 2).dp))
    }
}

@Composable
fun amountColor(incoming: Boolean): Color = if (incoming) LocalSignals.current.ok else MaterialTheme.colorScheme.onSurface

@Composable
fun TxRow(l: Line, symbol: String, showBalance: Boolean = false, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        KindBadge(l)
        Column(Modifier.weight(1f)) {
            Text(l.counterparty, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(listOf(l.kindLabel, l.details).filter { it.isNotBlank() }.joinToString(" · "), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Column(horizontalAlignment = Alignment.End) {
            Text("${Money.signed(l.amount)} $symbol", color = amountColor(l.incoming), fontWeight = FontWeight.SemiBold, style = Figures)
            Text(if (showBalance) Money.fmt(l.balanceAfter) else Money.clock(l.createdAt), style = MaterialTheme.typography.bodySmall.merge(Figures),
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BackBar(title: String, onBack: () -> Unit, actions: @Composable () -> Unit = {}) {
    TopAppBar(title = { Text(title) }, navigationIcon = {
        IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
    }, actions = { actions() }, colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background))
}

@Composable
fun Gap(h: Int = 16) = Spacer(Modifier.padding(top = h.dp))
