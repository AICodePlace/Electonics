package com.aicodeplace.smartlist.widget

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionParametersOf
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.lazy.LazyColumn
import androidx.glance.appwidget.lazy.items
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.padding
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import com.aicodeplace.smartlist.MainActivity
import com.aicodeplace.smartlist.core.AISLES
import com.aicodeplace.smartlist.core.State
import com.aicodeplace.smartlist.core.aisleIcon
import com.aicodeplace.smartlist.data.Repo

/**
 * Home-screen widget: the open list's items in aisle order. Tap an item to tick it off (it moves
 * to the basket in the app); tap the title or + to open SmartList.
 */
class ListWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val repo = Repo.get(context)
        provideContent {
            val state by repo.state.collectAsState()
            GlanceTheme { Content(state) }
        }
    }

    @Composable
    private fun Content(state: State) {
        val list = state.active
        val order = list.order()
        val todo = list.items.filter { !it.done }.sortedBy { order.indexOf(it.aisle).let { i -> if (i < 0) AISLES.size else i } }
        val done = list.items.count { it.done }
        Column(GlanceModifier.fillMaxSize().background(GlanceTheme.colors.widgetBackground).cornerRadius(20.dp).padding(12.dp)) {
            Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(GlanceModifier.defaultWeight().clickable(actionStartActivity<MainActivity>())) {
                    Text(list.name, style = TextStyle(color = GlanceTheme.colors.onSurface, fontSize = 16.sp, fontWeight = FontWeight.Bold), maxLines = 1)
                    Text(if (todo.isEmpty()) "All done ✓" else "${todo.size} to buy" + if (done > 0) " · $done in basket" else "",
                        style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant, fontSize = 12.sp))
                }
                Text("+", modifier = GlanceModifier.padding(horizontal = 12.dp, vertical = 4.dp).clickable(actionStartActivity<MainActivity>()),
                    style = TextStyle(color = GlanceTheme.colors.primary, fontSize = 22.sp, fontWeight = FontWeight.Bold))
            }
            Spacer(GlanceModifier.padding(top = 6.dp))
            LazyColumn(GlanceModifier.fillMaxSize()) {
                items(todo, itemId = { it.id.hashCode().toLong() }) { item ->
                    Row(
                        GlanceModifier.fillMaxWidth().padding(vertical = 5.dp)
                            .clickable(actionRunCallback<TickAction>(actionParametersOf(TickAction.ITEM to item.id))),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("○  ", style = TextStyle(color = GlanceTheme.colors.primary, fontSize = 15.sp))
                        Text("${aisleIcon(item.aisle)} ${item.name}" + if (item.quantity.isNotBlank()) "  ×${item.quantity}" else "",
                            style = TextStyle(color = GlanceTheme.colors.onSurface, fontSize = 14.sp), maxLines = 1)
                    }
                }
            }
        }
    }

    companion object {
        /** Redraws all SmartList widgets (called after every change to the data). */
        suspend fun refresh(context: Context) = ListWidget().updateAll(context)
    }
}

/** Ticks an item straight from the widget. */
class TickAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val id = parameters[ITEM] ?: return
        Repo.get(context).update { s ->
            val l = s.lists.firstOrNull { it.items.any { i -> i.id == id } } ?: return@update s
            s.mapList(l.id) { it.copy(items = it.items.map { i -> if (i.id == id) i.copy(done = true) else i }) }
        }
    }

    companion object { val ITEM = ActionParameters.Key<String>("item") }
}

class ListWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = ListWidget()
}
