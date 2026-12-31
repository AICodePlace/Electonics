package com.aicodeplace.darkcoin

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * The app's real network code (Api.kt) against a running DarkCoin server in test mode (DC_DEV=1).
 * Runs only with -PliveServer=http://127.0.0.1:8765; skipped otherwise.
 */
class ApiLiveTest {
    private val server = System.getProperty("liveServer")

    private class Mem(override var serverUrl: String) : Session { override var token: String? = null }

    @Test fun walletFlow() = runBlocking {
        assumeTrue(server != null)
        val tag = System.nanoTime().toString().takeLast(8)
        var signedOut = false
        val ann = Mem(server!!); val bob = Mem(server)
        val a = Api(ann) { signedOut = true }; val b = Api(bob) {}

        val cfg = a.config(server)
        assertTrue(cfg.testMode)
        val annP = a.signup("Ann Tester", "ann$tag@example.com", "correct horse 1", "test")
        val bobP = b.signup("Bob Builder", "bob$tag@example.com", "correct horse 2", "test")
        assertTrue(Money.numberValid(bobP.accountNumber))
        assertTrue(ann.token!!.startsWith("dc_mt_"))

        // Sign in again on "another phone".
        val ann2 = Mem(server); Api(ann2) {}.login("ann$tag@example.com", "correct horse 1", "test2")
        assertTrue(ann2.token != null && ann2.token != ann.token)
        try { Api(Mem(server)) {}.login("ann$tag@example.com", "wrong password", "x"); fail() } catch (e: ApiException) { assertTrue(e.status in 400..401 && e.message.isNotBlank()) }

        assertTrue(a.topUp("50").credited)
        assertEquals(5000L, a.home().balance)

        // Live payee check: match, close, none (the real name is masked when it does not match).
        assertEquals("match", a.checkPayee(bobP.accountNumber, "bob builder").check)
        assertEquals("close", a.checkPayee(bobP.accountNumber, "Bob").check)
        val none = a.checkPayee(bobP.accountNumber, "John Smith")
        assertEquals("none", none.check); assertFalse(none.holder.contains("Builder"))
        assertFalse(a.checkPayee("DC00 1234 5678", "x").ok)

        // Field errors come back on the right field.
        try { a.reviewTransfer(bobP.accountNumber, "Bob Builder", "500", ""); fail() } catch (e: ApiException) { assertEquals("amount", e.field) }
        try { a.reviewTransfer(annP.accountNumber, "Ann Tester", "1", ""); fail() } catch (e: ApiException) { assertEquals("number", e.field) }

        // Two steps: the review sends nothing; confirm sends once.
        val r = a.reviewTransfer(bobP.accountNumber, "Bob Builder", "12.50", "Lunch")
        assertEquals("review", r.status); assertEquals("match", r.nameCheck); assertEquals(3750L, r.balanceAfter); assertTrue(r.newPayee)
        assertEquals(5000L, a.home().balance)
        val sent = a.confirmTransfer(r.id, false)
        assertEquals("sent", sent.status); assertEquals(3750L, sent.balance)
        // Confirming again (a retry after a dropped connection) answers "sent" and moves nothing.
        assertEquals("sent", a.confirmTransfer(r.id, false).status)
        assertEquals(1250L, b.home().balance)
        assertEquals(3750L, a.home().balance)

        // A name that does not match needs the extra tick.
        val m = a.reviewTransfer(bobP.accountNumber, "John Smith", "1", "")
        assertEquals("none", m.nameCheck)
        try { a.confirmTransfer(m.id, false); fail() } catch (e: ApiException) { }
        assertEquals("sent", a.confirmTransfer(m.id, true).status)

        // Cancel sends nothing.
        val c = a.reviewTransfer(bobP.accountNumber, "Bob Builder", "2", "")
        assertEquals("canceled", a.cancelTransfer(c.id).status)

        val home = a.home()
        assertEquals(3650L, home.balance)
        assertEquals("Bob Builder", home.payees.first().name)
        val st = a.statement("month", "out", "")
        assertEquals(2, st.count); assertEquals(1350L, st.moneyOut)
        assertTrue(st.lines.any { it.details == "Lunch" && it.counterparty == "Bob Builder" && it.amount == -1250L })
        assertEquals(-1250L, a.transaction(st.lines.last().id).amount)
        assertTrue(a.statementCsv("month", "", "Lunch").contains("Lunch"))
        val bobSt = b.statement("all", "in", "")
        assertTrue(bobSt.lines.all { it.incoming && it.counterparty == "Ann Tester" })

        // A bad pay link is refused cleanly.
        try { a.payment("https://example.com/pay/pay_doesnotexist"); fail() } catch (e: ApiException) { assertEquals(404, e.status) }

        // Signed-in devices: this phone first; sign the second phone out remotely.
        val devs = a.devices()
        assertTrue(devs.devices.first().current)
        assertEquals(2, devs.devices.size)
        val other = devs.devices.first { !it.current }
        assertEquals("test2", other.name)
        a.signOutDevice(other.id)
        try { Api(ann2) {}.home(); fail() } catch (e: ApiException) { assertEquals("signed_out", e.code) }

        // Change the password: wrong current refused on the right field; then other devices are signed out, this one stays.
        val ann3 = Mem(server); Api(ann3) {}.login("ann$tag@example.com", "correct horse 1", "test3")
        try { a.changePassword("not it at all", "a new long password"); fail() } catch (e: ApiException) { assertEquals("current", e.field) }
        assertEquals(1, a.changePassword("correct horse 1", "a new long password"))
        try { Api(ann3) {}.home(); fail() } catch (e: ApiException) { assertEquals("signed_out", e.code) }
        assertEquals(3650L, a.home().balance)
        assertTrue(a.devices().passwordChangedAt > 0)
        Api(Mem(server)) {}.login("ann$tag@example.com", "a new long password", "test4")
        assertEquals(1, a.signOutOthers())

        // Signing out ends the token; the next call reports "signed out".
        a.logout()
        assertNull(ann.token)
        ann.token = "dc_mt_notvalid"
        try { a.home(); fail() } catch (e: ApiException) { assertEquals("signed_out", e.code) }
        assertTrue(signedOut); assertNull(ann.token)
    }
}
