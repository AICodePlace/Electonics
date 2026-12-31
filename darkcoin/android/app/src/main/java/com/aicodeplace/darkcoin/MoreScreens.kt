package com.aicodeplace.darkcoin

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.CreditCard
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.fragment.app.FragmentActivity
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File

fun openInBrowser(context: Context, url: String) {
    runCatching { CustomTabsIntent.Builder().setShowTitle(true).build().launchUrl(context, Uri.parse(url)) }
        .onFailure { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
}

// ---------------------------------------------------------------- top up

@Composable
fun TopUpScreen(state: AppState) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var amount by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val cfg = state.config
    val test = cfg?.testMode ?: false

    fun go() {
        busy = true; error = null
        scope.launch {
            try {
                val r = state.api.topUp(amount)
                if (r.credited) {
                    state.refreshHome(); state.pop()
                    state.snackbar.showSnackbar("Test top-up: ${amount} ${state.symbol} added")
                } else {
                    openInBrowser(context, r.checkoutUrl!!)   // Stripe's card page; the balance refreshes when you come back
                    state.pop()
                }
            } catch (e: ApiException) { error = e.message } finally { busy = false }
        }
    }

    Column(Modifier.fillMaxSize()) {
        BackBar("Top up", state::pop)
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).imePadding().padding(horizontal = 16.dp)) {
            Text("Add ${state.symbol} to your account. You get exactly one ${state.symbol} for every euro.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            Gap(16)
            Panel {
                OutlinedTextField(amount, { amount = it.filter { c -> c.isDigit() || c == '.' || c == ',' }.take(10) }, Modifier.fillMaxWidth(),
                    label = { Text("Amount") }, suffix = { Text("EUR", fontWeight = FontWeight.SemiBold) }, singleLine = true,
                    textStyle = MaterialTheme.typography.headlineSmall.merge(Figures), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    supportingText = { cfg?.let { Text("Between ${Money.fmt(it.topupMin)} € and ${Money.fmt(it.topupMax)} €") } })
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("10", "20", "50", "100", "250").forEach { v -> FilterChip(amount == v, { amount = v }, { Text("$v €") }) }
                }
            }
            error?.let { Gap(12); Banner(Tone.BAD, it) }
            Gap(16)
            Button(::go, Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(12.dp), enabled = !busy && Money.parse(amount) != null) {
                if (busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                else { Icon(Icons.Filled.CreditCard, null, Modifier.size(18.dp)); Text(if (test) "  Add test coins" else "  Continue to card payment") }
            }
            Gap(16)
            if (test) Banner(Tone.WARN, "Test mode", "Card payments are not set up on this server, so coins are added without paying.")
            else Banner(Tone.INFO, "Secure card payment by Stripe", "The card page opens in your browser. ${state.name} never sees your card number.")
        }
    }
}

// ---------------------------------------------------------------- statement

private val PERIODS = listOf("month" to "This month", "last_month" to "Last month", "3m" to "3 months", "year" to "This year", "all" to "All time")

@Composable
fun StatementScreen(state: AppState) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var period by remember { mutableStateOf("month") }
    var direction by remember { mutableStateOf("") }
    var query by remember { mutableStateOf("") }
    var st by remember { mutableStateOf<Statement?>(null) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(period, direction, query) {
        if (query.isNotEmpty()) delay(350)
        loading = true
        try { st = state.api.statement(period, direction, query); error = null } catch (e: ApiException) { error = e.message }
        loading = false
    }

    fun export() {
        scope.launch {
            try {
                val csv = state.api.statementCsv(period, direction, query)
                val dir = File(context.cacheDir, "exports").apply { mkdirs() }
                val f = File(dir, "darkcoin-statement-${period}.csv").apply { writeText(csv) }
                val uri = FileProvider.getUriForFile(context, context.packageName + ".files", f)
                context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/csv").putExtra(Intent.EXTRA_STREAM, uri)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Export statement"))
            } catch (e: ApiException) { state.snackbar.showSnackbar(e.message) }
        }
    }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item {
            Row(Modifier.padding(start = 16.dp, end = 4.dp, top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Statement", style = MaterialTheme.typography.headlineMedium)
                    Text(st?.label ?: "", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                IconButton(::export) { Icon(Icons.Filled.FileDownload, "Export CSV") }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PERIODS.forEach { (k, v) -> FilterChip(period == k, { period = k }, { Text(v) }) }
            }
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                listOf("" to "All", "in" to "Money in", "out" to "Money out").forEachIndexed { i, (k, v) ->
                    SegmentedButton(direction == k, { direction = k }, SegmentedButtonDefaults.itemShape(i, 3)) { Text(v) }
                }
            }
            OutlinedTextField(query, { query = it.take(80) }, Modifier.fillMaxWidth().padding(16.dp, 8.dp), singleLine = true,
                leadingIcon = { Icon(Icons.Filled.Search, null) }, placeholder = { Text("Name, reference, account, ID") })
            st?.let { s ->
                Panel(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                    Row {
                        Stat("Opening", Money.fmt(s.opening), MaterialTheme.colorScheme.onSurface, Modifier.weight(1f))
                        Stat("Closing", Money.fmt(s.closing), MaterialTheme.colorScheme.onSurface, Modifier.weight(1f))
                    }
                    Gap(10)
                    Row {
                        Stat("Money in", "+" + Money.fmt(s.moneyIn), LocalSignals.current.ok, Modifier.weight(1f))
                        Stat("Money out", "−" + Money.fmt(s.moneyOut), MaterialTheme.colorScheme.onSurface, Modifier.weight(1f))
                    }
                }
            }
            error?.let { Banner(Tone.BAD, it, modifier = Modifier.padding(16.dp)) }
            if (loading && st == null) Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        }
        val lines = st?.lines.orEmpty()
        if (st != null && lines.isEmpty()) item {
            Text("No transactions match.", Modifier.fillMaxWidth().padding(32.dp), textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        var lastDay = ""
        lines.forEach { l ->
            val d = Money.day(l.createdAt)
            if (d != lastDay) {
                lastDay = d
                item(key = "h$d") {
                    Text(d, Modifier.fillMaxWidth().padding(start = 16.dp, top = 16.dp, bottom = 4.dp), style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            item(key = l.id) { TxRow(l, state.symbol, showBalance = true) { state.push(Screen.Transaction(l)) } }
        }
        if (lines.isNotEmpty()) item {
            Text("${st?.count} transactions · the small figure is the balance after each one", Modifier.fillMaxWidth().padding(16.dp),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        }
    }
}

@Composable
fun TransactionScreen(state: AppState, l: Line) {
    val context = LocalContext.current
    val me = state.home?.profile
    Column(Modifier.fillMaxSize()) {
        BackBar("Receipt", state::pop) {
            IconButton({
                val text = "${state.name} receipt\n${l.kindLabel}: ${Money.signed(l.amount)} ${state.symbol}\n" +
                    "${if (l.incoming) "From" else "To"}: ${l.counterparty}${if (l.otherNumber.isNotBlank()) " (${l.otherNumber})" else ""}\n" +
                    (if (l.details.isNotBlank()) "${l.details}\n" else "") + "${Money.dateTime(l.createdAt)}\nTransaction ${l.id}"
                context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), "Share receipt"))
            }) { Icon(Icons.Filled.Share, "Share receipt") }
        }
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            KindBadge(l, size = 56)
            Gap(8)
            Text("${l.kindLabel} · ${if (l.incoming) "received" else "sent"}", color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("${Money.signed(l.amount)} ${state.symbol}", fontSize = 36.sp, fontWeight = FontWeight.Bold, color = amountColor(l.incoming), style = Figures)
            Text("Completed", color = LocalSignals.current.ok, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.clip(RoundedCornerShape(20.dp)).background(LocalSignals.current.okSoft).padding(horizontal = 12.dp, vertical = 3.dp))
            Gap(16)
            Panel {
                KeyValue(if (l.incoming) "From" else "To", l.counterparty)
                if (l.otherNumber.isNotBlank()) KeyValue("Their account", l.otherNumber, mono = true)
                me?.let { KeyValue(if (l.incoming) "To" else "From", "${it.name} · ${it.accountNumber}") }
                when (l.kind) {
                    "payment", "refund" -> {
                        KeyValue("Description", l.payDescription)
                        if (l.orderRef.isNotBlank()) KeyValue("Order", l.orderRef, mono = true)
                    }
                    "transfer" -> KeyValue("Reference", l.details)
                    "topup" -> KeyValue("Method", "Card payment (Stripe) · ${Money.fmt(kotlin.math.abs(l.amount))} €")
                }
                KeyValue("Date and time", Money.dateTime(l.createdAt))
                KeyValue("Balance after", "${Money.fmt(l.balanceAfter)} ${state.symbol}")
                KeyValue("Transaction ID", l.id, mono = true, last = true)
            }
            if (l.kind == "transfer" && !l.incoming && l.otherNumber.isNotBlank()) {
                Gap(16)
                OutlinedButton({ state.prefill = SendPrefill(l.otherNumber, l.counterparty); state.goTab(Tab.SEND) },
                    Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(12.dp)) {
                    Icon(Icons.AutoMirrored.Filled.Send, null, Modifier.size(18.dp)); Text("  Send again")
                }
            }
            Gap(24)
        }
    }
}

// ---------------------------------------------------------------- pay a shop's link

@Composable
fun PayScreen(state: AppState, startLink: String) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val activity = context as? FragmentActivity
    var link by remember { mutableStateOf(startLink) }
    var p by remember { mutableStateOf<PaymentInfo?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    fun load() {
        busy = true; error = null
        scope.launch {
            try { p = state.api.payment(link) } catch (e: ApiException) { error = e.message } finally { busy = false }
        }
    }
    LaunchedEffect(startLink) { if (startLink.isNotBlank()) load() }

    fun pay(info: PaymentInfo) {
        if (activity == null) return
        Lock.ask(activity, "Confirm payment", "Pay ${Money.fmt(info.amount)} ${state.symbol} to ${info.merchant}", {
            busy = true; error = null
            scope.launch {
                try { p = state.api.pay(info.id); state.refreshHome() } catch (e: ApiException) { error = e.message } finally { busy = false }
            }
        })
    }

    Column(Modifier.fillMaxSize()) {
        BackBar("Pay", state::pop)
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).imePadding().padding(horizontal = 16.dp)) {
            val info = p
            if (info == null) {
                Text("Paste a payment link from a shop that takes ${state.symbol}, or share the link into this app.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(link, { link = it }, Modifier.fillMaxWidth().padding(top = 12.dp), label = { Text("Payment link") },
                    placeholder = { Text("https://…/pay/pay_…") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
                error?.let { Gap(8); Banner(Tone.BAD, it) }
                Gap(12)
                Button(::load, Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(12.dp), enabled = !busy && link.contains("pay_")) {
                    if (busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp) else Text("Open payment")
                }
                return@Column
            }
            Panel {
                Text("Pay to", color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(info.merchant, style = MaterialTheme.typography.headlineSmall)
                Text("${Money.fmt(info.amount)} ${state.symbol}", fontSize = 38.sp, fontWeight = FontWeight.Bold, style = Figures)
                Text(info.description + if (info.orderRef.isNotBlank()) " · order ${info.orderRef}" else "", color = MaterialTheme.colorScheme.onSurfaceVariant)
                Gap(8)
                Text("Your balance: ${Money.fmt(info.balance)} ${state.symbol}", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Gap(12)
            error?.let { Banner(Tone.BAD, it); Gap(12) }
            when {
                info.status == "succeeded" || info.status == "refunded" -> {
                    Banner(Tone.OK, "Paid", "${info.merchant} has been told. Your receipt is in your statement.")
                    Gap(12)
                    Button({ openInBrowser(context, info.returnUrl) }, Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(12.dp)) {
                        Text("Back to ${info.merchant}")
                    }
                }
                info.status != "pending" -> Banner(Tone.WARN, "This payment is ${info.status}", "Ask ${info.merchant} for a new payment link.")
                info.forSomeoneElse -> Banner(Tone.BAD, "This payment is for another ${state.name} account", "Sign in as that account to pay it.")
                info.short > 0 -> {
                    Banner(Tone.WARN, "You need ${Money.fmt(info.short)} ${state.symbol} more")
                    Gap(12)
                    Button({ state.push(Screen.TopUp) }, Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(12.dp)) { Text("Top up") }
                    TextButton(::load, Modifier.fillMaxWidth()) { Text("I've topped up, check again") }
                }
                else -> {
                    Button({ pay(info) }, Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(12.dp), enabled = !busy) {
                        if (busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp) else Text("Pay ${Money.fmt(info.amount)} ${state.symbol}")
                    }
                    Gap(8)
                    OutlinedButton({
                        scope.launch {
                            runCatching { state.api.cancelPayment(info.id) }.onSuccess { p = it; openInBrowser(context, it.returnUrl); state.pop() }
                        }
                    }, Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(12.dp)) { Text("Cancel and go back") }
                }
            }
        }
    }
}

// ---------------------------------------------------------------- settings

@Composable
fun SettingsScreen(state: AppState, onSecureChanged: () -> Unit) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var lock by remember { mutableStateOf(state.store.appLock) }
    var secure by remember { mutableStateOf(state.store.hideContent) }
    var confirmOut by remember { mutableStateOf(false) }
    val prof = state.home?.profile
    val canLock = Lock.available(context)

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        Text("Settings", style = MaterialTheme.typography.headlineMedium)
        Gap(16)
        Panel {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Initial(prof?.name ?: "?", size = 48)
                Column(Modifier.padding(start = 14.dp)) {
                    Text(prof?.name ?: "", style = MaterialTheme.typography.titleMedium)
                    Text(prof?.email ?: "", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                    Text(prof?.accountNumber ?: "", fontFamily = Mono, style = MaterialTheme.typography.bodyMedium)
                }
            }
            prof?.let { Text("Member since ${Money.month(it.memberSince)}", Modifier.padding(top = 10.dp), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        Gap(16)
        Overline("Appearance")
        Gap(8)
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            listOf(ThemeMode.LIGHT to "Light", ThemeMode.DARK to "Dark", ThemeMode.SYSTEM to "Phone setting").forEachIndexed { i, (m, label) ->
                SegmentedButton(state.theme == m, { state.theme = m; state.store.theme = m }, SegmentedButtonDefaults.itemShape(i, 3)) { Text(label) }
            }
        }
        Gap(20)
        Overline("Security")
        Gap(4)
        Panel(padding = false) {
            ListItem(headlineContent = { Text("Fingerprint or screen lock") },
                supportingContent = { Text(if (canLock) "Asked when you open the app and before money leaves your account" else "Set a screen lock on your phone to use this") },
                trailingContent = { Switch(lock && canLock, { lock = it; state.store.appLock = it }, enabled = canLock) },
                colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            ListItem(headlineContent = { Text("Hide in recent apps") },
                supportingContent = { Text("Blurs the app in the app switcher and blocks screenshots") },
                trailingContent = { Switch(secure, { secure = it; state.store.hideContent = it; onSecureChanged() }) },
                colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            ListItem(headlineContent = { Text("Change password") },
                supportingContent = { Text("Also signs out your other phones and browsers") },
                leadingContent = { Icon(Icons.Filled.Key, null) },
                modifier = Modifier.clickable { state.push(Screen.Password) },
                colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            ListItem(headlineContent = { Text("Signed-in devices") },
                supportingContent = { Text("See where you are signed in, and sign out a lost phone") },
                leadingContent = { Icon(Icons.Filled.Devices, null) },
                modifier = Modifier.clickable { state.push(Screen.Devices) },
                colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow))
        }
        Gap(20)
        Overline("Server")
        Gap(4)
        Panel {
            Text(state.store.serverUrl, fontFamily = Mono, style = MaterialTheme.typography.bodyMedium)
            if (state.config?.testMode == true) Text("Test mode: top-ups add coins without a card", Modifier.padding(top = 6.dp),
                color = LocalSignals.current.warn, style = MaterialTheme.typography.bodySmall)
            TextButton({ openInBrowser(context, state.store.serverUrl + "/wallet") }, contentPadding = PaddingValues(0.dp)) { Text("Open the website") }
        }
        Gap(20)
        OutlinedButton({ confirmOut = true }, Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(12.dp)) { Text("Sign out") }
        Text("${state.name} for Android · version ${BuildConfigLite.VERSION}", Modifier.fillMaxWidth().padding(top = 16.dp),
            textAlign = TextAlign.Center, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (confirmOut) AlertDialog(onDismissRequest = { confirmOut = false }, title = { Text("Sign out?") },
        text = { Text("You will need your email and password to sign in again on this phone.") },
        confirmButton = { TextButton({ confirmOut = false; scope.launch { state.signOut() } }) { Text("Sign out") } },
        dismissButton = { TextButton({ confirmOut = false }) { Text("Cancel") } })
}
