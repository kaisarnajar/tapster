package com.kaisarnajar.tapster

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import com.kaisarnajar.tapster.ui.navigation.TapsterNavHost
import com.kaisarnajar.tapster.ui.theme.TapsterTheme
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            TapsterTheme {
                Surface(Modifier.fillMaxSize()) { TapsterNavHost() }
            }
        }
    }
}
