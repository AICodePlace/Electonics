package com.aicodeplace.threatmap

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.test.core.app.ApplicationProvider
import com.aicodeplace.threatmap.ui.Tab
import com.aicodeplace.threatmap.ui.ThreatMapApp
import com.aicodeplace.threatmap.ui.ThreatMapTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Connects the real ViewModel to a running ThreatMap server and saves a screenshot of each tab:
 *   THREATMAP_TEST_SERVER=127.0.0.1:8080 ./gradlew :app:testDebugUnitTest
 * Screenshots go to app/build/screenshots/. Skipped when THREATMAP_TEST_SERVER is not set.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class ScreenshotTest {

    @Test fun liveServerScreens() {
        val server = System.getenv("THREATMAP_TEST_SERVER")
        assumeTrue("THREATMAP_TEST_SERVER not set", !server.isNullOrBlank())
        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = ThreatViewModel(app)
        vm.update(vm.settings.copy(serverUrl = server!!, token = System.getenv("THREATMAP_TEST_TOKEN") ?: ""))
        vm.start()

        // Let the WebSocket deliver hello, stats and event batches (network runs in real time).
        val deadline = System.currentTimeMillis() + 20_000
        while (System.currentTimeMillis() < deadline && (vm.conn != ConnState.Connected || vm.counter.total < 30 || vm.world.isEmpty())) {
            Thread.sleep(50)
            ShadowLooper.idleMainLooper()
        }
        assertEquals(ConnState.Connected, vm.conn)
        assertTrue("events received", vm.counter.total >= 30)
        assertTrue("feeds known", vm.feeds.size >= 30)
        assertTrue("stats received", vm.stats != null)

        shot(vm, Tab.Map, "1-map", ms = 2500)
        shot(vm, Tab.Live, "2-live")
        shot(vm, Tab.Stats, "3-stats")
        vm.refreshFeeds()
        shot(vm, Tab.Feeds, "4-feeds", ms = 1500)
        shot(vm, Tab.Settings, "5-settings")
        vm.stop()
    }

    /** Shows [tab], runs [ms] of frames while real events keep arriving, then saves a PNG. */
    private fun shot(vm: ThreatViewModel, tab: Tab, name: String, ms: Int = 400) {
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        activity.setContent { ThreatMapTheme { ThreatMapApp(vm, startTab = tab) } }
        repeat(ms / 16) {
            Thread.sleep(16)
            ShadowLooper.idleMainLooper(16, TimeUnit.MILLISECONDS)
        }
        val view = activity.window.decorView
        val bmp = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bmp))
        val dir = File("build/screenshots").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
