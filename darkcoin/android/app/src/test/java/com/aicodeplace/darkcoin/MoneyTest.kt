package com.aicodeplace.darkcoin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MoneyTest {
    @Test fun formatsCents() {
        assertEquals("0.05", Money.fmt(5))
        assertEquals("1,234.50", Money.fmt(123450))
        assertEquals("−3.00", Money.fmt(-300))
        assertEquals("+12.50", Money.signed(1250))
    }

    @Test fun parsesAmounts() {
        assertEquals(1250L, Money.parse("12.5"))
        assertEquals(1250L, Money.parse("12,50"))
        assertEquals(300L, Money.parse(" 3 "))
        assertNull(Money.parse("0"))
        assertNull(Money.parse("1.234"))
        assertNull(Money.parse("abc"))
        assertNull(Money.parse("-5"))
    }

    @Test fun accountNumbers() {
        // DC5812345678 is valid for the server too (see the server's test of the same check).
        assertTrue(Money.numberValid("DC58 1234 5678"))
        assertTrue(Money.numberValid("dc58-1234-5678"))
        assertFalse(Money.numberValid("DC58 1234 5679"))   // one wrong digit
        assertFalse(Money.numberValid("DC58 2134 5678"))   // two swapped
        assertFalse(Money.numberValid("DC58 1234"))
        assertEquals("DC58 1234 5678", Money.group("dc5812345678"))
        assertEquals("DC58 12", Money.group("dc5812"))
    }

    @Test fun serverAddress() {
        assertEquals("https://dc.example.com", cleanServer("dc.example.com/"))
        assertEquals("http://10.0.2.2:8000", cleanServer("http://10.0.2.2:8000"))
        assertNull(cleanServer("http://dc.example.com"))
        assertNull(cleanServer(""))
    }
}
