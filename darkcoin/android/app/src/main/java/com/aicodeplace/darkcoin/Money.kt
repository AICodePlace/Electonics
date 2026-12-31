package com.aicodeplace.darkcoin

import java.math.BigDecimal
import java.math.BigInteger
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Amounts are whole cents of DC (1 DC = 1 €), always Long, never floating point. */
object Money {
    fun fmt(cents: Long): String {
        val sign = if (cents < 0) "−" else ""
        val a = kotlin.math.abs(cents)
        return sign + String.format(Locale.US, "%,d.%02d", a / 100, a % 100)
    }

    /** "+12.50" or "−3.00". */
    fun signed(cents: Long): String = (if (cents > 0) "+" else "") + fmt(cents)

    /** "12,5" or "12.50" -> 1250; null when it is not a positive amount with at most 2 decimals. */
    fun parse(text: String): Long? {
        val t = text.trim().replace(',', '.')
        if (!Regex("""\d{1,9}(\.\d{0,2})?""").matches(t)) return null
        val cents = BigDecimal(t).movePointRight(2).toLong()
        return if (cents > 0) cents else null
    }

    fun compact(number: String) = number.replace(Regex("""[\s-]"""), "").uppercase(Locale.ROOT)

    /** "dc4712345678" -> "DC47 1234 5678" (as far as typed). */
    fun group(number: String): String = compact(number).take(12).chunked(4).joinToString(" ")

    /** IBAN-style check (ISO 7064 mod 97-10), the same as the server's: catches one wrong or two swapped digits. */
    fun numberValid(number: String): Boolean {
        val c = compact(number)
        if (!Regex("""DC\d{10}""").matches(c)) return false
        return BigInteger(c.substring(4) + "1312" + c.substring(2, 4)).mod(BigInteger.valueOf(97)) == BigInteger.ONE
    }

    private val dateTime = DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm")
    private val day = DateTimeFormatter.ofPattern("EEEE d MMMM yyyy")
    private val month = DateTimeFormatter.ofPattern("MMMM yyyy")
    private val clock = DateTimeFormatter.ofPattern("HH:mm")
    private fun at(seconds: Long) = Instant.ofEpochSecond(seconds).atZone(ZoneId.systemDefault())
    fun dateTime(seconds: Long): String = dateTime.format(at(seconds))
    fun day(seconds: Long): String = day.format(at(seconds))
    fun month(seconds: Long): String = month.format(at(seconds))
    fun clock(seconds: Long): String = clock.format(at(seconds))
}
