package com.aicodeplace.weatherstation

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Frost and rain alerts, using only the ESP8266's own data (`/api/forecast`).
 *
 * - Frost: the station's temperature is below the threshold (default 3 °C). Fires once when it
 *   crosses below; re-arms after it has been 1 °C above the threshold.
 * - Rain: the station's 12 h outlook turns to showers/rain/storm, or pressure falls fast
 *   (>= 2 hPa in 3 h) while humidity is >= 85 %. Fires once when the signal appears; re-arms when
 *   it goes away, and never more often than every 3 hours.
 *
 * Checked by [AlertWorker] every 15 minutes (Android's minimum for background work) and by the
 * app on every refresh while it is open.
 */
object Alerts {
    private const val PREFS = "alerts"
    private const val WORK = "station-alerts"
    private const val CH_FROST = "frost"
    private const val CH_RAIN = "rain"
    private const val RAIN_GAP_MS = 3 * 3600 * 1000L
    private const val RAIN_DROP_HPA = -2.0
    private const val RAIN_HUMIDITY = 85.0
    private val RAIN_CONDITIONS = setOf("showers", "rain", "storm")

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Settings from the page: {esp, frost, frostBelow, rain}. */
    fun saveConfig(ctx: Context, json: String) {
        val j = JSONObject(json)
        prefs(ctx).edit()
            .putString("esp", j.optString("esp", "http://weather-esp.local"))
            .putBoolean("frost", j.optBoolean("frost", true))
            .putFloat("frostBelow", j.optDouble("frostBelow", 3.0).toFloat())
            .putBoolean("rain", j.optBoolean("rain", true))
            .apply()
        schedule(ctx)
    }

    fun schedule(ctx: Context) {
        val p = prefs(ctx)
        val wm = WorkManager.getInstance(ctx)
        if (!p.getBoolean("frost", true) && !p.getBoolean("rain", true)) {
            wm.cancelUniqueWork(WORK)
            return
        }
        val req = PeriodicWorkRequestBuilder<AlertWorker>(15, TimeUnit.MINUTES)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        wm.enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP, req)
    }

    fun espUrl(ctx: Context): String = prefs(ctx).getString("esp", "http://weather-esp.local")!!.trimEnd('/')

    fun allowed(ctx: Context): Boolean {
        if (Build.VERSION.SDK_INT >= 33 &&
            ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return false
        return ctx.getSystemService(NotificationManager::class.java).areNotificationsEnabled()
    }

    /** Looks at one /api/forecast answer from the station and posts any alert that is due. */
    @Synchronized
    fun evaluate(ctx: Context, data: JSONObject) {
        val p = prefs(ctx)
        val cur = data.optJSONObject("current") ?: JSONObject()
        val now = data.optJSONObject("now") ?: JSONObject()
        val t = cur.optDouble("temperature", Double.NaN)
        val rh = cur.optDouble("humidity", Double.NaN)
        val trend = now.optDouble("trend_3h", Double.NaN)
        val edit = p.edit()

        // ---- frost
        val below = p.getFloat("frostBelow", 3f).toDouble()
        if (p.getBoolean("frost", true) && !t.isNaN()) {
            val active = p.getBoolean("frostActive", false)
            if (t < below && !active) {
                post(ctx, 1, CH_FROST,
                    "Frost warning: ${fmt(t)} °C",
                    "The station’s temperature dropped below ${fmt(below)} °C." +
                        if (!rh.isNaN()) " Humidity ${rh.toInt()}%." else "")
                edit.putBoolean("frostActive", true)
            } else if (active && t >= below + 1.0) {
                edit.putBoolean("frostActive", false)
            }
        }

        // ---- rain
        if (p.getBoolean("rain", true)) {
            val cond = now.optString("condition", "")
            val outlookWet = cond in RAIN_CONDITIONS
            val fastDrop = !trend.isNaN() && trend <= RAIN_DROP_HPA && !rh.isNaN() && rh >= RAIN_HUMIDITY
            val signal = outlookWet || fastDrop
            val active = p.getBoolean("rainActive", false)
            val last = p.getLong("rainLast", 0L)
            if (signal && !active && System.currentTimeMillis() - last > RAIN_GAP_MS) {
                val parts = ArrayList<String>()
                now.optString("text", "").takeIf { it.isNotEmpty() && outlookWet }?.let { parts.add("$it.") }
                if (!trend.isNaN() && trend < -0.5) parts.add("Pressure falling ${fmt(-trend)} hPa in 3 h.")
                if (!rh.isNaN()) parts.add("Humidity ${rh.toInt()}%.")
                post(ctx, 2, CH_RAIN, if (cond == "storm") "Storm likely soon" else "Rain likely soon",
                    parts.joinToString(" ").ifEmpty { "The station’s readings point to rain." })
                edit.putLong("rainLast", System.currentTimeMillis())
            }
            edit.putBoolean("rainActive", signal)
        }
        edit.apply()
    }

    fun test(ctx: Context) = post(ctx, 3, CH_RAIN, "Test notification", "Frost and rain alerts from your station will look like this.")

    private fun fmt(v: Double) = String.format(Locale.getDefault(), "%.1f", v)

    private fun post(ctx: Context, id: Int, channel: String, title: String, text: String) {
        if (!allowed(ctx)) return
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH_FROST, "Frost alerts", NotificationManager.IMPORTANCE_HIGH)
            .apply { description = "The station’s temperature dropped below your threshold" })
        nm.createNotificationChannel(NotificationChannel(CH_RAIN, "Rain alerts", NotificationManager.IMPORTANCE_HIGH)
            .apply { description = "The station’s readings show rain is about to start" })
        val open = PendingIntent.getActivity(ctx, 0,
            Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = android.app.Notification.Builder(ctx, channel)
            .setSmallIcon(R.drawable.ic_stat_weather)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(android.app.Notification.BigTextStyle().bigText(text))
            .setColor(if (channel == CH_FROST) 0xFF4FB3FF.toInt() else 0xFF5AB4FF.toInt())
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        nm.notify(id, n)
    }
}

/** Background check: fetch the station's data and evaluate the alerts. Fails quietly away from home. */
class AlertWorker(ctx: Context, params: WorkerParameters) : Worker(ctx, params) {
    override fun doWork(): Result {
        try {
            val r = Http.get(applicationContext, Alerts.espUrl(applicationContext) + "/api/forecast", 10000)
            if (r.status in 200..299) Alerts.evaluate(applicationContext, JSONObject(r.body))
        } catch (e: Exception) {
            // station not reachable (not on the home Wi-Fi): try again at the next run
        }
        return Result.success()
    }
}
