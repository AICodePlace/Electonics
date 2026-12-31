package com.aicodeplace.darkcoin

import android.graphics.Bitmap
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import android.graphics.Canvas
import androidx.test.core.app.ApplicationProvider
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Renders the real screens with sample data to PNG files, light and dark. Runs only with -Pscreenshots=<dir>. */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
class ScreenshotTest(private val dark: Boolean) {
    companion object {
        @JvmStatic @ParameterizedRobolectricTestRunner.Parameters(name = "dark={0}")
        fun params() = listOf(arrayOf<Any>(false), arrayOf<Any>(true))
    }

    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val dir = System.getProperty("screenshots")

    private val now = System.currentTimeMillis() / 1000
    private val profile = Profile("Thomas Dimakopoulos", "t@example.com", "DC08 2896 3163", now - 86400 * 40)
    private val lines = listOf(
        Line("txn_a", "transfer", "Transfer", true, 1000, 21250, now - 600, "Μαρία Παπαδοπούλου", "Coffee", "DC72 2341 5454", "", "", "trf_1"),
        Line("txn_b", "payment", "Payment", false, -1250, 20250, now - 4000, "Dark Shop", "Dark T-shirt · order ord_1001", "", "ord_1001", "Dark T-shirt", "pay_1"),
        Line("txn_c", "transfer", "Transfer", false, -4250, 21500, now - 9000, "Μαρία Παπαδοπούλου", "Rent share, December", "DC72 2341 5454", "", "", "trf_2"),
        Line("txn_d", "topup", "Card top-up", true, 25000, 25750, now - 90000, "Card payment (Stripe)", "", "", "", "", "top_1"),
    )
    private val home = Home(profile, 21250, 26000, 5500, 4, 750, lines, listOf(Payee("Μαρία Παπαδοπούλου", "DC72 2341 5454", 2)))

    private fun state(dark: Boolean) = AppState(Store(ApplicationProvider.getApplicationContext())).apply {
        this.home = this@ScreenshotTest.home
        config = Config("DarkCoin", "DC", true, 100, 100000)
        theme = if (dark) ThemeMode.DARK else ThemeMode.LIGHT
    }

    private fun shoot(name: String, content: @Composable (AppState) -> Unit) {
        assumeTrue(dir != null)
        val st = state(dark)
        rule.setContent {
            DarkCoinTheme(st.theme) { Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { content(st) } }
        }
        rule.waitForIdle()
        val view = rule.activity.window.decorView.rootView
        val bmp = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bmp))
        File(dir!!).mkdirs()
        File(dir, "$name-${if (dark) "dark" else "light"}.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun home() = shoot("home") { HomeScreen(it) }
    @Test fun send() = shoot("send") { it.prefill = SendPrefill("DC72 2341 5454", "Maria Papadopoulou"); SendScreen(it) }
    @Test fun review() = shoot("review") {
        ReviewScreen(it, Review("trf_9", "review", 4250, "Rent share, December", "Maria Papadopoulou", "match", "Μαρία Παπαδοπούλου",
            "DC72 2341 5454", now - 86400 * 300, true, 21250, 17000, now + 600, "", now))
    }
    @Test fun mismatch() = shoot("mismatch") {
        ReviewScreen(it, Review("trf_8", "review", 500, "test", "John Smith", "none", "M•••• Π•••••••••••",
            "DC72 2341 5454", now - 86400 * 300, false, 21250, 20750, now + 600, "", now))
    }
    @Test fun sent() = shoot("sent") {
        SentScreen(it, Review("trf_9", "sent", 4250, "Rent share, December", "Maria Papadopoulou", "match", "Μαρία Παπαδοπούλου",
            "DC72 2341 5454", now - 86400 * 300, true, 17000, 17000, now + 600, "txn_3a7duFJ8FFLj9vjOoKiU", now))
    }
    @Test fun receipt() = shoot("receipt") { TransactionScreen(it, lines[1]) }
    @Test fun topup() = shoot("topup") { TopUpScreen(it) }
    @Test fun settings() = shoot("settings") { SettingsScreen(it) {} }
    @Test fun login() = shoot("login") { LoginScreen(it) }
    @Test fun password() = shoot("password") { PasswordScreen(it) }
}
