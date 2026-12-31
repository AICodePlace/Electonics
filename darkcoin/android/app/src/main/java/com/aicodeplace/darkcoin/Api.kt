package com.aicodeplace.darkcoin

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

class ApiException(val status: Int, val code: String, override val message: String, val field: String = "") : Exception(message)

data class Config(val name: String, val symbol: String, val testMode: Boolean, val topupMin: Long, val topupMax: Long)
data class Profile(val name: String, val email: String, val accountNumber: String, val memberSince: Long)
data class Line(
    val id: String, val kind: String, val kindLabel: String, val incoming: Boolean, val amount: Long, val balanceAfter: Long,
    val createdAt: Long, val counterparty: String, val details: String, val otherNumber: String, val orderRef: String,
    val payDescription: String, val ref: String,
)
data class Payee(val name: String, val accountNumber: String, val times: Int)
data class Home(
    val profile: Profile, val balance: Long, val monthIn: Long, val monthOut: Long, val monthCount: Int, val opening: Long,
    val recent: List<Line>, val payees: List<Payee>,
)
data class Statement(
    val label: String, val opening: Long, val closing: Long, val moneyIn: Long, val moneyOut: Long, val count: Int, val lines: List<Line>,
)
data class PayeeCheck(
    val ok: Boolean, val error: String, val field: String, val number: String, val check: String, val holder: String,
    val memberSince: String, val timesPaid: Int, val lastPaid: String,
)
data class Review(
    val id: String, val status: String, val amount: Long, val reference: String, val nameEntered: String, val nameCheck: String,
    val holder: String, val accountNumber: String, val memberSince: Long, val newPayee: Boolean, val balance: Long,
    val balanceAfter: Long, val expiresAt: Long, val txnId: String, val createdAt: Long,
)
data class PaymentInfo(
    val id: String, val status: String, val merchant: String, val amount: Long, val description: String, val orderRef: String,
    val balance: Long, val short: Long, val forSomeoneElse: Boolean, val returnUrl: String,
)
data class TopUpStart(val checkoutUrl: String?, val credited: Boolean)
data class Device(val id: String, val kind: String, val name: String, val createdAt: Long, val lastUsedAt: Long, val current: Boolean)
data class Devices(val devices: List<Device>, val passwordChangedAt: Long)

private fun JSONObject.s(k: String) = if (isNull(k)) "" else optString(k, "")
private fun JSONObject.l(k: String) = if (isNull(k)) 0L else optLong(k, 0)
private fun JSONArray.objects() = (0 until length()).map { getJSONObject(it) }

/** The DarkCoin server's phone-app API (/api/app/...). Every call is a suspend function run off the main thread. */
class Api(private val store: Session, private val onSignedOut: () -> Unit) {

    private suspend fun call(method: String, path: String, body: JSONObject? = null, auth: Boolean = true, base: String = store.serverUrl): String =
        withContext(Dispatchers.IO) {
            val conn = try {
                URL(base + path).openConnection() as HttpURLConnection
            } catch (e: Exception) {
                throw ApiException(0, "bad_url", "That server address is not valid.")
            }
            try {
                conn.requestMethod = method
                conn.connectTimeout = 15000
                conn.readTimeout = 30000
                conn.instanceFollowRedirects = false
                conn.setRequestProperty("Accept", "application/json")
                conn.setRequestProperty("User-Agent", "DarkCoin-Android/${BuildConfigLite.VERSION}")
                if (auth) store.token?.let { conn.setRequestProperty("Authorization", "Bearer $it") }
                if (body != null) {
                    conn.doOutput = true
                    conn.setRequestProperty("Content-Type", "application/json")
                    conn.outputStream.use { it.write(body.toString().toByteArray()) }
                }
                val code = conn.responseCode
                val text = (if (code < 400) conn.inputStream else conn.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
                if (code >= 400) {
                    val err = runCatching { JSONObject(text).getJSONObject("error") }.getOrNull()
                    val ex = ApiException(code, err?.s("code") ?: "http_$code", err?.s("message")?.ifBlank { null } ?: "The server answered $code.",
                        err?.s("field") ?: "")
                    if (code == 401 && auth) { store.token = null; onSignedOut() }
                    throw ex
                }
                if (code >= 300) throw ApiException(code, "redirect", "The server address redirects. Enter the final https:// address.")
                text
            } catch (e: IOException) {
                throw ApiException(0, "network", if (e is javax.net.ssl.SSLException) "Secure connection failed. Check the server address."
                                                 else "Can't reach the server. Check your connection and the server address.")
            } finally {
                conn.disconnect()
            }
        }

    private suspend fun json(method: String, path: String, body: JSONObject? = null) = JSONObject(call(method, path, body))
    private fun enc(v: String) = URLEncoder.encode(v, "UTF-8")

    // ---------------------------------------------------------------- sign-in

    suspend fun config(base: String): Config {
        val text = call("GET", "/api/app/config", auth = false, base = base)
        val o = runCatching { JSONObject(text) }.getOrNull()?.takeIf { it.has("symbol") }
            ?: throw ApiException(0, "not_darkcoin", "That address is not a DarkCoin server.")
        return Config(o.s("name"), o.s("symbol"), o.optBoolean("test_mode"), o.l("topup_min"), o.l("topup_max"))
    }

    suspend fun login(email: String, password: String, device: String): Profile =
        signIn(json("POST", "/api/app/login", JSONObject().put("email", email).put("password", password).put("device", device)))

    suspend fun signup(name: String, email: String, password: String, device: String): Profile =
        signIn(json("POST", "/api/app/signup", JSONObject().put("name", name).put("email", email).put("password", password).put("device", device)))

    private fun signIn(o: JSONObject): Profile {
        store.token = o.getString("token")
        return profile(o.getJSONObject("profile"))
    }

    suspend fun logout() { runCatching { call("POST", "/api/app/logout") }; store.token = null }

    // ---------------------------------------------------------------- reading

    suspend fun home(): Home {
        val o = json("GET", "/api/app/home")
        val m = o.getJSONObject("month")
        return Home(profile(o.getJSONObject("profile")), o.l("balance"), m.l("money_in"), m.l("money_out"), m.optInt("count"), m.l("opening"),
            o.getJSONArray("recent").objects().map(::line),
            o.getJSONArray("payees").objects().map { Payee(it.s("name"), it.s("account_number"), it.optInt("times")) })
    }

    suspend fun statement(period: String, direction: String, query: String): Statement {
        val o = json("GET", "/api/app/statement?period=${enc(period)}&direction=${enc(direction)}&q=${enc(query)}")
        return Statement(o.s("label"), o.l("opening"), o.l("closing"), o.l("money_in"), o.l("money_out"), o.optInt("count"),
            o.getJSONArray("lines").objects().map(::line))
    }

    suspend fun statementCsv(period: String, direction: String, query: String): String =
        call("GET", "/api/app/statement.csv?period=${enc(period)}&direction=${enc(direction)}&q=${enc(query)}")

    suspend fun transaction(id: String): Line = line(json("GET", "/api/app/transactions/${enc(id)}"))

    // ---------------------------------------------------------------- transfers

    suspend fun checkPayee(number: String, name: String): PayeeCheck {
        val o = json("POST", "/api/app/transfer/check", JSONObject().put("number", number).put("name", name))
        return PayeeCheck(o.optBoolean("ok"), o.s("error"), o.s("field"), o.s("number"), o.s("check"), o.s("holder"),
            o.s("member_since"), o.optInt("times_paid"), o.s("last_paid"))
    }

    suspend fun reviewTransfer(number: String, name: String, amount: String, reference: String): Review =
        review(json("POST", "/api/app/transfers",
            JSONObject().put("number", number).put("name", name).put("amount", amount).put("reference", reference)))

    suspend fun confirmTransfer(id: String, acceptMismatch: Boolean): Review =
        review(json("POST", "/api/app/transfers/${enc(id)}/confirm", JSONObject().put("accept_mismatch", acceptMismatch)))

    suspend fun cancelTransfer(id: String): Review = review(json("POST", "/api/app/transfers/${enc(id)}/cancel"))

    // ---------------------------------------------------------------- top-up and paying links

    suspend fun topUp(amount: String): TopUpStart {
        val o = json("POST", "/api/app/topup", JSONObject().put("amount", amount))
        return TopUpStart(o.s("checkout_url").ifBlank { null }, o.optBoolean("credited"))
    }

    // ---- account security
    /** Returns how many other browsers and phones were signed out; this phone stays signed in. */
    suspend fun changePassword(current: String, new: String): Int =
        json("POST", "/api/app/password", JSONObject().put("current", current).put("new", new).put("repeat", new)).optInt("signed_out")

    suspend fun devices(): Devices {
        val o = json("GET", "/api/app/devices")
        return Devices(o.getJSONArray("devices").objects().map {
            Device(it.s("id"), it.s("kind"), it.s("name"), it.l("created_at"), it.l("last_used_at"), it.optBoolean("current"))
        }, o.l("password_changed_at"))
    }

    suspend fun signOutDevice(id: String) { json("POST", "/api/app/devices/${enc(id)}/signout") }
    suspend fun signOutOthers(): Int = json("POST", "/api/app/devices/signout-others").optInt("signed_out")

    suspend fun payment(link: String): PaymentInfo = payment(json("GET", "/api/app/payment?link=${enc(link)}"))
    suspend fun pay(id: String): PaymentInfo = payment(json("POST", "/api/app/payments/${enc(id)}/pay"))
    suspend fun cancelPayment(id: String): PaymentInfo = payment(json("POST", "/api/app/payments/${enc(id)}/cancel"))

    // ---------------------------------------------------------------- parsing

    private fun profile(o: JSONObject) = Profile(o.s("name"), o.s("email"), o.s("account_number"), o.l("member_since"))

    private fun line(o: JSONObject) = Line(o.s("id"), o.s("kind"), o.s("kind_label"), o.s("direction") == "in", o.l("amount"),
        o.l("balance_after"), o.l("created_at"), o.s("counterparty"), o.s("details"), o.s("other_number_display"), o.s("order_ref"),
        o.s("pay_description"), o.s("ref"))

    private fun review(o: JSONObject) = Review(o.s("id"), o.s("status"), o.l("amount"), o.s("reference"), o.s("name_entered"),
        o.s("name_check"), o.s("holder"), o.s("account_number"), o.l("member_since"), o.optBoolean("new_payee"), o.l("balance"),
        o.l("balance_after"), o.l("expires_at"), o.s("txn_id"), o.l("created_at"))

    private fun payment(o: JSONObject) = PaymentInfo(o.s("id"), o.s("status"), o.s("merchant"), o.l("amount"), o.s("description"),
        o.s("order_ref"), o.l("balance"), o.l("short"), o.optBoolean("for_someone_else"), o.s("return_url"))
}

/** Avoids generating BuildConfig just for the version shown in the User-Agent. */
object BuildConfigLite { var VERSION = "1.0" }
