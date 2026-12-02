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
import com.aicodeplace.smartlist.core.Incoming
import com.aicodeplace.smartlist.core.State
import com.aicodeplace.smartlist.core.Suggestion
import com.aicodeplace.smartlist.core.keyOf
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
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
        widgetScope.launch { runCatching { com.aicodeplace.smartlist.widget.ListWidget.refresh(context) } }
    }

    private val widgetScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default)

    fun onList(s: State = _state.value) = s.onAnyList()

    /** False until the first-start setup has been completed or skipped. */
    var setupDone: Boolean
        get() = prefs.getBoolean("setupDone", false)
        set(v) = prefs.edit().putBoolean("setupDone", v).apply()

    /**
     * The AIChef link, from SmartList's side: when on, bought items go to AIChef's pantry and items
     * AIChef sends are accepted; when off, SmartList ignores AIChef completely.
     */
    var sendToAichef: Boolean
        get() = prefs.getBoolean("sendToAichef", true)
        set(v) = prefs.edit().putBoolean("sendToAichef", v).apply()

    fun due(today: LocalDate = LocalDate.now()): List<Suggestion> {
        val s = _state.value
        return Predictor.due(s.trips, today, leadDays, onList(s), s.snoozed)
    }

    /** Puts due items on the list (marked "auto"); returns what was added. */
    fun autoAddDue(today: LocalDate = LocalDate.now()): List<Suggestion> {
        if (!autoAdd) return emptyList()
        val due = due(today)
        if (due.isNotEmpty()) update { s ->
            // Each item goes on the list you usually buy it from.
            due.fold(s) { acc, d ->
                val target = acc.listFor(d.rhythm)
                acc.mapList(target.id) { it.copy(items = it.items + ListItem(name = d.rhythm.name, quantity = d.rhythm.usualQuantity, aisle = acc.aisles[d.rhythm.key] ?: d.rhythm.aisle, auto = true)) }
            }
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
            val names = st.lists.flatMap { it.items }.filter { !it.done && keyOf(it.name) in dueKeys }.map { it.name } + repo.due(today).map { it.rhythm.name }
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

/**
 * Lets AIChef put items on the shopping list ("running low", "missing for this recipe").
 * Another app is the sender, so the names are cleaned and limited before use.
 */
class AddItemsReceiver : android.content.BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION) return
        if (!Repo.get(context).sendToAichef) return // link switched off in SmartList
        val names = Incoming.clean(intent.getStringArrayListExtra(EXTRA_NAMES))
        if (names.isEmpty()) return
        val source = intent.getStringExtra(EXTRA_SOURCE)?.take(30) ?: "another app"
        val repo = Repo.get(context)
        repo.update { s ->
            val have = s.onAnyList().toMutableSet()
            val add = names.filter { have.add(keyOf(it)) }
                .map { ListItem(name = it, aisle = com.aicodeplace.smartlist.core.Aisles.guess(it, s.aisles), note = "from $source") }
            s.mapList(s.active.id) { it.copy(items = it.items + add) }
        }
    }

    companion object {
        const val ACTION = "com.aicodeplace.smartlist.ADD_ITEMS"
        const val EXTRA_NAMES = "names"
        const val EXTRA_SOURCE = "source"
    }
}

/** Sends bought items to AIChef's pantry. Returns false if AIChef isn't installed. */
object AichefBridge {
    private const val PACKAGE = "com.aicodeplace.aichef"
    private const val RECEIVER = "com.aicodeplace.pantry.data.AddPantryReceiver"

    fun installed(context: Context) = runCatching { context.packageManager.getPackageInfo(PACKAGE, 0) }.isSuccess

    fun sendBought(context: Context, items: List<ListItem>): Boolean {
        if (items.isEmpty() || !installed(context)) return false
        context.sendBroadcast(
            Intent("com.aicodeplace.aichef.ADD_PANTRY").setComponent(android.content.ComponentName(PACKAGE, RECEIVER))
                .putStringArrayListExtra("names", ArrayList(items.map { it.name }))
                .putStringArrayListExtra("quantities", ArrayList(items.map { it.quantity }))
                .putExtra("source", "SmartList"),
        )
        return true
    }
}
