package com.aicodeplace.darkcoin

import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.background
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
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
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.fragment.app.FragmentActivity
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun SendScreen(state: AppState) {
    val scope = rememberCoroutineScope()
    var number by remember { mutableStateOf(TextFieldValue("")) }
    var name by remember { mutableStateOf("") }
    var amount by remember { mutableStateOf("") }
    var reference by remember { mutableStateOf("") }
    var check by remember { mutableStateOf<PayeeCheck?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<Pair<String, String>?>(null) }
    val balance = state.home?.balance ?: 0L

    LaunchedEffect(state.prefill) {
        state.prefill?.let { number = TextFieldValue(Money.group(it.number), TextRange(Money.group(it.number).length)); name = it.name; state.prefill = null }
    }
    LaunchedEffect(Unit) { if (state.home == null) state.refreshHome() }
    // The live payee check, a moment after typing stops (the server limits how many checks one person can make).
    LaunchedEffect(number.text, name) {
        check = null
        if (Money.compact(number.text).length < 12) return@LaunchedEffect
        if (!Money.numberValid(number.text)) {
            check = PayeeCheck(false, "This is not a valid account number. Check the digits.", "number", "", "", "", "", 0, ""); return@LaunchedEffect
        }
        delay(450)
        check = runCatching { state.api.checkPayee(number.text, name) }.getOrNull()
    }

    fun review() {
        busy = true; error = null
        scope.launch {
            try {
                val r = state.api.reviewTransfer(number.text, name, amount, reference)
                state.push(Screen.ReviewTransfer(r))
            } catch (e: ApiException) { error = e.message to e.field } finally { busy = false }
        }
    }

    val cents = Money.parse(amount)
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).imePadding().padding(16.dp)) {
        Text("Send money", style = MaterialTheme.typography.headlineMedium)
        Text("To another ${state.name} account, by account number.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        Gap(16)
        Panel {
            Overline("1 · Who are you paying?")
            OutlinedTextField(number, { v ->
                val g = Money.group(v.text)
                number = TextFieldValue(g, TextRange(g.length))
            }, Modifier.fillMaxWidth().padding(top = 8.dp), label = { Text("Account number") }, placeholder = { Text("DC00 0000 0000") },
                singleLine = true, isError = error?.second == "number" || check?.field == "number",
                textStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = Mono, letterSpacing = 1.sp),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, keyboardType = KeyboardType.Ascii))
            OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth().padding(top = 4.dp), label = { Text("Account holder's name") },
                singleLine = true, isError = error?.second == "name", keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
                supportingText = { Text("We check the name against the account before you send.") })
            check?.let { PayeeCard(it) }
        }
        Gap(12)
        Panel {
            Overline("2 · How much?")
            OutlinedTextField(amount, { amount = it.filter { c -> c.isDigit() || c == '.' || c == ',' }.take(12) },
                Modifier.fillMaxWidth().padding(top = 8.dp), label = { Text("Amount") }, singleLine = true,
                suffix = { Text(state.symbol, fontWeight = FontWeight.SemiBold) }, isError = error?.second == "amount" || (cents ?: 0) > balance,
                textStyle = MaterialTheme.typography.titleLarge.merge(Figures), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                supportingText = {
                    Text(when {
                        cents == null -> "Available: ${Money.fmt(balance)} ${state.symbol}"
                        cents > balance -> "That is more than your balance (${Money.fmt(balance)})."
                        else -> "Balance after: ${Money.fmt(balance - cents)} ${state.symbol}"
                    })
                })
            OutlinedTextField(reference, { reference = it.take(140) }, Modifier.fillMaxWidth(), label = { Text("Reference (optional)") },
                singleLine = true, isError = error?.second == "reference", supportingText = { Text("The recipient sees it") })
        }
        error?.let { Gap(12); Banner(Tone.BAD, it.first) }
        Gap(16)
        Button(::review, Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(12.dp),
            enabled = !busy && Money.numberValid(number.text) && name.isNotBlank() && cents != null && cents <= balance) {
            if (busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp) else Text("Review transfer")
        }
        Text("Nothing is sent yet: you confirm on the next screen.", Modifier.fillMaxWidth().padding(top = 8.dp), textAlign = TextAlign.Center,
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        val payees = state.home?.payees.orEmpty()
        if (payees.isNotEmpty()) {
            Gap(16)
            Panel {
                Overline("Recent recipients")
                payees.forEach { p ->
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable {
                        number = TextFieldValue(p.accountNumber, TextRange(p.accountNumber.length)); name = p.name
                    }.padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                        Initial(p.name, size = 36)
                        Column(Modifier.padding(start = 12.dp).weight(1f)) {
                            Text(p.name, fontWeight = FontWeight.SemiBold)
                            Text(p.accountNumber, fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Text("${p.times}×", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        Gap(12)
        Banner(Tone.INFO, "Stay safe", "Transfers arrive instantly and cannot be reversed. ${state.name} never asks you to move money to a \"safe account\".")
        Gap(24)
    }
}

@Composable
private fun PayeeCard(c: PayeeCheck) {
    Gap(8)
    val paid = if (c.timesPaid > 0) "You have paid this account ${c.timesPaid}× (last ${c.lastPaid})." else "You have not paid this account before."
    when {
        !c.ok && c.field == "name" -> Banner(Tone.INFO, "Account found: ${c.number}", "Now enter the account holder's name so we can check it.")
        !c.ok -> Banner(Tone.BAD, c.error)
        c.check == "match" -> Banner(Tone.OK, "${c.holder} · name matches", "Member since ${c.memberSince}. $paid")
        c.check == "close" -> Banner(Tone.WARN, "Close match: held by ${c.holder}", "Check this is who you mean to pay. Member since ${c.memberSince}. $paid")
        else -> Banner(Tone.BAD, "Name does not match (${c.holder})", "Check the name and number with the person you are paying. $paid")
    }
}

@Composable
fun ReviewScreen(state: AppState, review: Review) {
    val scope = rememberCoroutineScope()
    val activity = LocalContext.current as? FragmentActivity
    var accept by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val mismatch = review.nameCheck == "none"
    val sig = LocalSignals.current

    fun cancel() {
        scope.launch { runCatching { state.api.cancelTransfer(review.id) }; state.pop(); state.snackbar.showSnackbar("Transfer cancelled. Nothing was sent.") }
    }
    fun confirm() {
        val go = {
            busy = true; error = null
            scope.launch {
                try {
                    val sent = state.api.confirmTransfer(review.id, accept)
                    state.replaceTop(Screen.Sent(sent))
                    state.refreshHome()
                } catch (e: ApiException) { error = e.message } finally { busy = false }
            }
            Unit
        }
        if (state.store.appLock && activity != null) Lock.ask(activity, "Confirm transfer", "Send ${Money.fmt(review.amount)} ${state.symbol} to ${review.holder}", go)
        else go()
    }

    Column(Modifier.fillMaxSize()) {
        BackBar("Confirm transfer", ::cancel)
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            Overline("Please check before you send")
            Text("Are you sure?", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.padding(top = 4.dp))
            Text("You are about to send", color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("${Money.fmt(review.amount)} ${state.symbol}", fontSize = 38.sp, fontWeight = FontWeight.Bold, style = Figures)
            Gap(12)
            if (review.status == "expired") Banner(Tone.BAD, "This review expired", "For your safety a transfer must be confirmed within 10 minutes. Start again.")
            when (review.nameCheck) {
                "match" -> Banner(Tone.OK, "Name matches", "This account belongs to ${review.holder}.")
                "close" -> Banner(Tone.WARN, "Close match", "You entered “${review.nameEntered}”, the account is held by ${review.holder}. Make sure this is who you mean to pay.")
                else -> Banner(Tone.BAD, "The name does not match", "You entered “${review.nameEntered}”, but the holder's name is different (${review.holder}). If you send anyway, the money may go to the wrong person.")
            }
            if (review.newPayee) { Gap(8); Banner(Tone.WARN, "New recipient", "You have never paid this account before. If someone asked you to pay by message or phone, check with them in person first.") }
            Gap(12)
            Panel {
                KeyValue("To", review.holder)
                KeyValue("Account number", review.accountNumber, mono = true)
                KeyValue("Member since", Money.month(review.memberSince))
                KeyValue("Reference", review.reference)
                KeyValue("Arrives", "Instantly")
                KeyValue("Fee", "None")
                KeyValue("Balance after", "${Money.fmt(review.balanceAfter)} ${state.symbol}", last = true)
            }
            if (mismatch) Row(Modifier.fillMaxWidth().padding(top = 8.dp).clickable { accept = !accept }, verticalAlignment = Alignment.CenterVertically) {
                Checkbox(accept, { accept = it })
                Text("I understand the name does not match and I still want to send this money.", style = MaterialTheme.typography.bodyMedium)
            }
            error?.let { Gap(8); Banner(Tone.BAD, it) }
            Gap(16)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(::cancel, Modifier.weight(1f).height(52.dp), shape = RoundedCornerShape(12.dp)) { Text("Cancel") }
                Button(::confirm, Modifier.weight(1.4f).height(52.dp), shape = RoundedCornerShape(12.dp),
                    enabled = !busy && review.status == "review" && (!mismatch || accept),
                    colors = if (mismatch) ButtonDefaults.buttonColors(containerColor = sig.bad, contentColor = MaterialTheme.colorScheme.onError) else ButtonDefaults.buttonColors()) {
                    if (busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp) else Text("Yes, send ${Money.fmt(review.amount)}")
                }
            }
            if (state.store.appLock && Lock.available(LocalContext.current)) Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Shield, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(" You will confirm with your fingerprint or screen lock", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Gap(24)
        }
    }
}

@Composable
fun SentScreen(state: AppState, r: Review) {
    val context = LocalContext.current
    val sig = LocalSignals.current
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Gap(32)
        Box(Modifier.size(72.dp).clip(CircleShape).background(sig.okSoft), contentAlignment = Alignment.Center) {
            Icon(Icons.Filled.Check, null, tint = sig.ok, modifier = Modifier.size(40.dp))
        }
        Gap(12)
        Text("Money sent", style = MaterialTheme.typography.headlineMedium)
        Text("${Money.fmt(r.amount)} ${state.symbol}", fontSize = 36.sp, fontWeight = FontWeight.Bold, style = Figures)
        Text("to ${r.holder}", color = MaterialTheme.colorScheme.onSurfaceVariant)
        Gap(20)
        Panel {
            KeyValue("Recipient", r.holder)
            KeyValue("Account number", r.accountNumber, mono = true)
            KeyValue("Reference", r.reference)
            KeyValue("Date", Money.dateTime(r.createdAt))
            KeyValue("Transaction ID", r.txnId, mono = true)
            KeyValue("Your balance", "${Money.fmt(r.balance)} ${state.symbol}", last = true)
        }
        Gap(16)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton({
                val text = "${state.name} transfer receipt\n${Money.fmt(r.amount)} ${state.symbol} to ${r.holder} (${r.accountNumber})\n" +
                    (if (r.reference.isNotBlank()) "Reference: ${r.reference}\n" else "") + "${Money.dateTime(r.createdAt)}\nTransaction ${r.txnId}"
                context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), "Share receipt"))
            }, Modifier.weight(1f).height(50.dp), shape = RoundedCornerShape(12.dp)) { Text("Share receipt") }
            Button({ state.goTab(Tab.HOME) }, Modifier.weight(1f).height(50.dp), shape = RoundedCornerShape(12.dp)) { Text("Done") }
        }
    }
}

@Composable
fun PersonIcon() = Icon(Icons.Filled.Person, null)
