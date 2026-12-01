package com.aicodeplace.photowise

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.lifecycle.viewmodel.compose.viewModel
import com.aicodeplace.photowise.ui.HomeScreen
import com.aicodeplace.photowise.ui.PhotoWiseTheme
import com.aicodeplace.photowise.ui.ResultScreen
import com.aicodeplace.photowise.ui.SettingsScreen

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { PhotoWiseTheme { PhotoWiseApp() } }
    }
}

private sealed interface Screen {
    data object Home : Screen
    data object Settings : Screen
    data class Result(val id: String) : Screen
}

@Composable
private fun PhotoWiseApp(vm: PhotoViewModel = viewModel()) {
    val stack = remember { mutableStateListOf<Screen>(Screen.Home) }
    fun pop() { if (stack.size > 1) stack.removeAt(stack.lastIndex) }
    when (val top = stack.last()) {
        Screen.Home -> HomeScreen(vm, onResult = { stack.add(Screen.Result(it)) }, onSettings = { stack.add(Screen.Settings) })
        Screen.Settings -> SettingsScreen(vm, onBack = ::pop)
        is Screen.Result -> ResultScreen(vm, top.id, onBack = ::pop)
    }
}
