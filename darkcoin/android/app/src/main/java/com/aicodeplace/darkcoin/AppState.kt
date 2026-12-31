package com.aicodeplace.darkcoin

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

enum class Tab { HOME, SEND, STATEMENT, SETTINGS }

/** Screens opened on top of the tabs. */
sealed interface Screen {
    data class ReviewTransfer(val review: Review) : Screen
    data class Sent(val review: Review) : Screen
    data object TopUp : Screen
    data class Transaction(val line: Line) : Screen
    data class Pay(val link: String) : Screen
    data object Password : Screen
    data object Devices : Screen
}

/** Prefill for the Send tab (from "Send again" or a recent recipient). */
data class SendPrefill(val number: String, val name: String, val nonce: Long = System.nanoTime())

class AppState(val store: Store) {
    val api = Api(store) { signedIn = false }
    val snackbar = SnackbarHostState()

    var signedIn by mutableStateOf(store.token != null)
    var theme by mutableStateOf(store.theme)
    var config by mutableStateOf<Config?>(null)
    var home by mutableStateOf<Home?>(null)
    var tab by mutableStateOf(Tab.HOME)
    var prefill by mutableStateOf<SendPrefill?>(null)
    var locked by mutableStateOf(false)
    val stack = mutableStateListOf<Screen>()

    fun push(s: Screen) { stack.add(s) }
    fun pop() { if (stack.isNotEmpty()) stack.removeAt(stack.lastIndex) }
    fun replaceTop(s: Screen) { pop(); push(s) }
    fun goTab(t: Tab) { stack.clear(); tab = t }

    suspend fun refreshHome() {
        if (store.serverUrl.isBlank()) return
        runCatching { api.home() }.onSuccess { home = it }.onFailure { if (it is ApiException && it.status != 401) snackbar.showSnackbar(it.message) }
    }

    suspend fun loadConfig() {
        if (config == null && store.serverUrl.isNotBlank()) config = runCatching { api.config(store.serverUrl) }.getOrNull()
    }

    suspend fun signOut() {
        api.logout()
        home = null; stack.clear(); tab = Tab.HOME; signedIn = false
    }

    val symbol get() = config?.symbol ?: "DC"
    val name get() = config?.name ?: "DarkCoin"
}
