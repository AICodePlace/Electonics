package com.aicodeplace.boards

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.lifecycle.viewmodel.compose.viewModel
import com.aicodeplace.boards.ui.BoardDetailScreen
import com.aicodeplace.boards.ui.BoardEditorScreen
import com.aicodeplace.boards.ui.BoardsListScreen
import com.aicodeplace.boards.ui.BoardsTheme
import com.aicodeplace.boards.ui.SettingsScreen

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { BoardsTheme { BoardsApp() } }
    }
}

private sealed interface Screen {
    data object List : Screen
    data object Settings : Screen
    data class Detail(val id: String) : Screen
    data class Edit(val id: String?) : Screen
}

@Composable
private fun BoardsApp(vm: BoardsViewModel = viewModel()) {
    val stack = remember { mutableStateListOf<Screen>(Screen.List) }
    fun push(s: Screen) { stack.add(s) }
    fun pop() { if (stack.size > 1) stack.removeAt(stack.lastIndex) }
    BackHandler(enabled = stack.size > 1 && stack.last() !is Screen.Edit && stack.last() !is Screen.Settings) { pop() }

    when (val top = stack.last()) {
        Screen.List -> BoardsListScreen(vm, onOpen = { push(Screen.Detail(it)) }, onAdd = { push(Screen.Edit(null)) }, onSettings = { push(Screen.Settings) })
        Screen.Settings -> SettingsScreen(vm, onBack = ::pop)
        is Screen.Detail -> BoardDetailScreen(vm, top.id, onEdit = { push(Screen.Edit(top.id)) }, onBack = ::pop)
        is Screen.Edit -> BoardEditorScreen(vm, top.id, onDone = { savedId ->
            pop()
            // After adding, show the new board; after editing, the detail page underneath now shows the new id.
            if (top.id == null) push(Screen.Detail(savedId))
            else if (stack.lastOrNull() is Screen.Detail) { stack[stack.lastIndex] = Screen.Detail(savedId) }
        }, onBack = ::pop)
    }
}
