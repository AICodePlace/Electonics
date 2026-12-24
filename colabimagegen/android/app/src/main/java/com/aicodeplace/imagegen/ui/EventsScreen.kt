package com.aicodeplace.imagegen.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.aicodeplace.imagegen.AppViewModel
import com.aicodeplace.imagegen.core.AppEvent
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
private val dayFormat = SimpleDateFormat("d MMM HH:mm:ss", Locale.getDefault())

fun levelColor(level: String): Color = when (level) {
    "error" -> Color(0xFFEF4444)
    "warn" -> Busy
    else -> Off
}

@Composable
fun EventsScreen(vm: AppViewModel) {
    val filter = vm.eventsFilter
    val onlyProblems = filter == "problems"
    LaunchedEffect(Unit) { vm.eventsSeen() }
    LaunchedEffect(vm.events.size) { vm.eventsSeen() }
    val shown = vm.events.asReversed().filter { when (filter) { "problems" -> it.isProblem; "gpu" -> it.gpu; else -> true } }

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FilterChip(selected = filter == "all", onClick = { vm.eventsFilter = "all" }, label = { Text("All") })
            FilterChip(selected = filter == "gpu", onClick = { vm.eventsFilter = "gpu" }, label = { Text("GPU") })
            FilterChip(selected = onlyProblems, onClick = { vm.eventsFilter = "problems" },
                label = { Text("Problems (${vm.events.count { it.isProblem }})") })
            Spacer(Modifier.weight(1f))
            vm.state?.colabCalls?.firstOrNull()?.let {
                Text("colab ${it.cmd} · ${it.seconds.toInt()} s", style = MaterialTheme.typography.labelMedium,
                    color = if (vm.state?.stuck == true) Busy else MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (shown.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
                Text(if (onlyProblems) "No problems." else if (filter == "gpu") "No GPU activity yet: starts, stops and model loads appear here." else "No events yet. They appear here as the server works.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            return@Column
        }
        LazyColumn(Modifier.fillMaxSize()) {
            items(shown, key = { it.id }) { e ->
                EventRow(e)
                HorizontalDivider()
            }
        }
    }
}

@Composable
private fun EventRow(e: AppEvent) {
    val millis = (e.time * 1000).toLong()
    val today = System.currentTimeMillis() - millis < 20 * 3600 * 1000
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.Top) {
        Box(Modifier.padding(top = 6.dp).size(10.dp).clip(CircleShape).background(levelColor(e.level)))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(e.text, style = MaterialTheme.typography.bodyMedium,
                color = if (e.level == "error") levelColor("error") else MaterialTheme.colorScheme.onSurface)
            Text("${(if (today) timeFormat else dayFormat).format(Date(millis))} · ${e.kind}",
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
