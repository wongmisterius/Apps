package com.linternabeat.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FlashlightOn
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.padding
import com.linternabeat.app.ui.FlashlightScreen
import com.linternabeat.app.ui.LinternaTheme
import com.linternabeat.app.ui.MapEditorScreen
import com.linternabeat.app.ui.MusicScreen
import com.linternabeat.app.ui.ScreenLight

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { LinternaTheme { AppRoot() } }
    }
}

@Composable
private fun AppRoot() {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var screenLight by remember { mutableStateOf<Color?>(null) }
    var editor by rememberSaveable { mutableStateOf(false) }

    if (editor) {
        MapEditorScreen(onClose = { editor = false })
        return
    }

    screenLight?.let { color ->
        ScreenLight(color, onColor = { screenLight = it }, onClose = { screenLight = null })
        return
    }

    Scaffold(
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = tab == 0, onClick = { tab = 0 },
                    icon = { Icon(Icons.Filled.FlashlightOn, null) }, label = { Text("Linterna") },
                )
                NavigationBarItem(
                    selected = tab == 1, onClick = { tab = 1 },
                    icon = { Icon(Icons.Filled.GraphicEq, null) }, label = { Text("Música") },
                )
            }
        },
    ) { pad ->
        when (tab) {
            0 -> FlashlightScreen(Modifier.padding(pad), onScreenLight = { screenLight = it })
            else -> MusicScreen(Modifier.padding(pad), onOpenEditor = { editor = true })
        }
    }
}
