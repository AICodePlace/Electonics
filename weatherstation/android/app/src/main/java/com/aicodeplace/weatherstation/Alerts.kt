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
import android.net.Uri
import org.json.JSONArray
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
 * app on every refresh while it is open. Away from home the readings come from the server's copy
 * of the station's uploads (see [fetchStation]), so the alerts keep working on mobile data.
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
    private const val STALE_S = 90 * 60L

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Settings from the page: {esp, frost, frostBelow, rain}. */
    fun saveConfig(ctx: Context, json: String) {
        val j = JSONObject(json)
        prefs(ctx).edit()
            .putString("esp", j.optString("esp", "http://weather-esp.local"))
            .putString("servers", (j.optJSONArray("servers") ?: JSONArray()).toString())
            .putString("device", j.optString("device", ""))
            .putBoolean("useServer", j.optBoolean("useServer", true))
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

    /**
     * The station's data: straight from the ESP8266 on the home Wi-Fi, otherwise (if allowed) the
     * copy on the server, rebuilt in the same shape as the ESP's /api/forecast answer.
     */
    fun fetchStation(ctx: Context): JSONObject? {
        val p = prefs(ctx)
        val useServer = p.getBoolean("useServer", true)
        val servers = runCatching { JSONArray(p.getString("servers", "[]")) }.getOrDefault(JSONArray())
        val fallback = useServer && servers.length() > 0
        try {
            val r = Http.get(ctx, espUrl(ctx) + "/api/forecast", if (fallback) 6000 else 10000)
            if (r.status in 200..299) return JSONObject(r.body)
        } catch (e: Exception) { /* not on the home Wi-Fi */ }
        if (!fallback) return null
        for (i in 0 until servers.length()) {
            val base = servers.optString(i).trimEnd('/')
            if (base.isEmpty()) continue
            try { return fromServer(ctx, base, p.getString("device", "") ?: "") } catch (e: Exception) { /* next */ }
        }
        return null
    }

    private fun fromServer(ctx: Context, base: String, want: String): JSONObject {
        val list = JSONArray(Http.get(ctx, "$base/api/devices", 12000).also { require(it.status in 200..299) }.body)
        var dev: JSONObject? = null
        for (i in 0 until list.length()) {
            val d = list.getJSONObject(i)
            if (dev == null || d.optString("id") == want) dev = d
            if (d.optString("id") == want) break
        }
        if (dev == null) throw IllegalStateException("no station on the server")
        val id = Uri.encode(dev.optString("id"))
        val fc = JSONObject(Http.get(ctx, "$base/api/devices/$id/forecast", 15000).also { require(it.status in 200..299) }.body)
        val latest = dev.optJSONObject("latest") ?: JSONObject()
        val dfc = fc.optJSONObject("device")
        val now = dfc?.optJSONObject("now") ?: fc.optJSONObject("server")?.optJSONObject("now") ?: JSONObject()
        return JSONObject()
            .put("device_id", dev.optString("id"))
            .put("via_server", true)
            .put("measured_at", latest.optLong("ts", dev.optLong("last_seen")))
            .put("current", JSONObject()
                .put("temperature", latest.opt("temperature"))
                .put("humidity", latest.opt("humidity"))
                .put("pressure_sea", latest.opt("pressure_sea")))
            .put("now", now)
    }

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
        // A copy from the server that is old means the station stopped uploading: don't alert on it.
        if (data.optBoolean("via_server") && System.currentTimeMillis() / 1000 - data.optLong("measured_at", 0) > STALE_S) return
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
            Alerts.fetchStation(applicationContext)?.let { Alerts.evaluate(applicationContext, it) }
        } catch (e: Exception) {
            // neither the station nor the server answered: try again at the next run
        }
        return Result.success()
    }
}
