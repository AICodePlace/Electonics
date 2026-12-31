package com.aicodeplace.darkcoin

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AddCircleOutline
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(state: AppState) {
    val scope = rememberCoroutineScope()
    var refreshing by remember { mutableStateOf(false) }
    val home = state.home
    LaunchedEffect(Unit) { state.refreshHome() }

    PullToRefreshBox(refreshing, { scope.launch { refreshing = true; state.refreshHome(); refreshing = false } }, Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(16.dp),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp)) {
            item {
                Text(home?.let { "Hello, ${it.profile.name.substringBefore(' ')}" } ?: "Hello", style = MaterialTheme.typography.headlineMedium)
                Text("Here is your account today.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            item { BalanceCard(state, home) }
            if (home != null) {
                item { MonthCard(state, home) }
                if (home.payees.isNotEmpty()) item {
                    Panel {
                        Overline("Send again")
                        home.payees.take(4).forEach { p ->
                            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable {
                                state.prefill = SendPrefill(p.accountNumber, p.name); state.goTab(Tab.SEND)
                            }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                                Initial(p.name)
                                Column(Modifier.padding(start = 12.dp).weight(1f)) {
                                    Text(p.name, fontWeight = FontWeight.SemiBold)
                                    Text(p.accountNumber, fontFamily = Mono, style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Icon(Icons.AutoMirrored.Filled.Send, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
                item {
                    Panel(padding = false) {
                        Row(Modifier.fillMaxWidth().padding(start = 18.dp, end = 8.dp, top = 8.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("Recent activity", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                            TextButton({ state.goTab(Tab.STATEMENT) }) { Text("Statement") }
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        if (home.recent.isEmpty()) Text("No transactions yet. Top up to get started.", Modifier.padding(24.dp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        home.recent.forEachIndexed { i, l ->
                            TxRow(l, state.symbol) { state.push(Screen.Transaction(l)) }
                            if (i < home.recent.lastIndex) HorizontalDivider(Modifier.padding(start = 68.dp), color = MaterialTheme.colorScheme.outlineVariant)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BalanceCard(state: AppState, home: Home?) {
    val clip = LocalClipboardManager.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(LocalSignals.current.hero).padding(22.dp)) {
        Column {
            Text("Available balance", color = Color(0xFFC7D2FE), style = MaterialTheme.typography.labelLarge)
            Row(verticalAlignment = Alignment.Bottom) {
                Text(home?.let { Money.fmt(it.balance) } ?: "—", color = Color.White, fontSize = 40.sp, fontWeight = FontWeight.Bold, style = Figures)
                Text(" ${state.symbol}", color = Color(0xFFC7D2FE), fontSize = 18.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(bottom = 7.dp))
            }
            Text("= ${home?.let { Money.fmt(it.balance) } ?: "—"} € · 1 ${state.symbol} is always 1 €", color = Color(0xFFC7D2FE),
                style = MaterialTheme.typography.bodySmall)
            Gap(14)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Account number", color = Color(0xFFC7D2FE), style = MaterialTheme.typography.labelSmall)
                    Text(home?.profile?.accountNumber ?: "", color = Color.White, fontFamily = Mono, fontSize = 17.sp, letterSpacing = 1.sp)
                }
                IconButton({
                    home?.let { clip.setText(AnnotatedString(it.profile.accountNumber.replace(" ", ""))) }
                    scope.launch { state.snackbar.showSnackbar("Account number copied") }
                }) { Icon(Icons.Filled.ContentCopy, "Copy account number", tint = Color.White) }
                IconButton({
                    home?.let {
                        val text = "Send me ${state.symbol} on ${state.name}:\n${it.profile.name}\nAccount ${it.profile.accountNumber}"
                        context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), "Share account details"))
                    }
                }) { Icon(Icons.Filled.Share, "Share account details", tint = Color.White) }
            }
            Gap(14)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                HeroAction("Send", Icons.AutoMirrored.Filled.Send, true, Modifier.weight(1f)) { state.goTab(Tab.SEND) }
                HeroAction("Top up", Icons.Filled.AddCircleOutline, false, Modifier.weight(1f)) { state.push(Screen.TopUp) }
                HeroAction("Pay link", Icons.Filled.Link, false, Modifier.weight(1f)) { state.push(Screen.Pay("")) }
            }
        }
    }
}

@Composable
private fun HeroAction(label: String, icon: ImageVector, primary: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val bg = if (primary) Color.White else Color.White.copy(alpha = .14f)
    val fg = if (primary) Color(0xFF0B1533) else Color.White
    Row(modifier.clip(RoundedCornerShape(12.dp)).background(bg).clickable(onClick = onClick).padding(vertical = 11.dp),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = fg, modifier = Modifier.size(17.dp))
        Text(" $label", color = fg, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
private fun MonthCard(state: AppState, home: Home) {
    Panel {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("This month", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            Text("${home.monthCount} transactions", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Gap(10)
        Row {
            Stat("Money in", "+" + Money.fmt(home.monthIn), LocalSignals.current.ok, Modifier.weight(1f))
            Stat("Money out", "−" + Money.fmt(home.monthOut), MaterialTheme.colorScheme.onSurface, Modifier.weight(1f))
        }
    }
}

@Composable
fun Stat(label: String, value: String, color: Color, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, color = color, fontSize = 20.sp, fontWeight = FontWeight.Bold, style = Figures)
    }
}
