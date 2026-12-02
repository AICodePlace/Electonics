package com.aicodeplace.smartlist.data

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.aicodeplace.smartlist.MainActivity
import com.aicodeplace.smartlist.core.ListItem
import com.aicodeplace.smartlist.core.Predictor
import com.aicodeplace.smartlist.core.State
import com.aicodeplace.smartlist.core.Suggestion
import com.aicodeplace.smartlist.core.keyOf
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONObject
import java.io.File
import java.time.LocalDate
import java.util.concurrent.TimeUnit

/**
 * The app's data (current list, past trips, snoozes, learned aisles) in one JSON file, shared by the
 * screens and the daily background check. One instance per process.
 */
class Repo private constructor(private val context: Context) {
    private val file = File(context.filesDir, "smartlist.json")
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    private val _state = MutableStateFlow(load())
    val state: StateFlow<State> = _state

    var autoAdd: Boolean
        get() = prefs.getBoolean("autoAdd", true)
        set(v) = prefs.edit().putBoolean("autoAdd", v).apply()
    var notify: Boolean
        get() = prefs.getBoolean("notify", true)
        set(v) = prefs.edit().putBoolean("notify", v).apply()
    /** Days before an item is due that it's suggested / added. */
    var leadDays: Int
        get() = prefs.getInt("leadDays", 2)
        set(v) = prefs.edit().putInt("leadDays", v).apply()

    private fun load(): State = if (file.exists()) runCatching { State.fromJson(JSONObject(file.readText())) }.getOrDefault(State()) else State()

    @Synchronized
    fun update(f: (State) -> State) {
        val next = f(_state.value)
        val tmp = File(file.path + ".tmp")
        tmp.writeText(next.toJson().toString())
        tmp.renameTo(file) // atomic replace
        _state.value = next
    }

    fun onList(s: State = _state.value) = s.list.map { keyOf(it.name) }.toSet()

    fun due(today: LocalDate = LocalDate.now()): List<Suggestion> {
        val s = _state.value
        return Predictor.due(s.trips, today, leadDays, onList(s), s.snoozed)
    }

    /** Puts due items on the list (marked "auto"); returns what was added. */
    fun autoAddDue(today: LocalDate = LocalDate.now()): List<Suggestion> {
        if (!autoAdd) return emptyList()
        val due = due(today)
        if (due.isNotEmpty()) update { s ->
            s.copy(list = s.list + due.map { ListItem(name = it.rhythm.name, quantity = it.rhythm.usualQuantity, aisle = it.rhythm.aisle, auto = true) })
        }
        return due
    }

    companion object {
        @Volatile private var instance: Repo? = null
        fun get(context: Context): Repo = instance ?: synchronized(this) { instance ?: Repo(context.applicationContext).also { instance = it } }
    }
}

/**
 * Runs about once a day: adds due items to the list (if auto-add is on) and shows a
 * "running out soon" notification for anything still to buy that's due.
 */
class DueWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val repo = Repo.get(applicationContext)
        repo.autoAddDue()
        if (repo.notify) {
            val today = LocalDate.now()
            val st = repo.state.value
            // Everything due by your rhythm (ignoring what's already on the list) …
            val dueKeys = Predictor.due(st.trips, today, repo.leadDays, emptySet(), st.snoozed).map { it.rhythm.key }.toSet()
            // … that is still to buy: on the list and not ticked, or (auto-add off) not on the list yet.
            val names = st.list.filter { !it.done && keyOf(it.name) in dueKeys }.map { it.name } + repo.due(today).map { it.rhythm.name }
            if (names.isNotEmpty()) notify(applicationContext, names.distinct(), onList = repo.autoAdd)
        }
        return Result.success()
    }

    companion object {
        private const val CHANNEL = "running_out"

        fun schedule(context: Context) {
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                "due-check", ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<DueWorker>(1, TimeUnit.DAYS).build(),
            )
        }

        fun notify(context: Context, names: List<String>, onList: Boolean) {
            if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
            val nm = context.getSystemService(NotificationManager::class.java)
            if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(NotificationChannel(CHANNEL, "Running out soon", NotificationManager.IMPORTANCE_DEFAULT))
            val text = names.take(6).joinToString(", ") + if (names.size > 6) " and ${names.size - 6} more" else ""
            val open = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            nm.notify(1, NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_menu_agenda)
                .setContentTitle("Running out soon")
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText("Based on how often you buy them: $text." + if (onList) " They're on your list." else " Open SmartList to add them."))
                .setContentIntent(open).setAutoCancel(true).build())
        }
    }
}
