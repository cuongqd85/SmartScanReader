package com.smartscan.reader

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.smartscan.reader.ui.navigation.AppNavGraph
import com.smartscan.reader.ui.theme.SmartScanReaderTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val appContainer = (application as SmartScanApp).container
        setContent {
            SmartScanReaderTheme {
                AppNavGraph(container = appContainer)
            }
        }
    }
}
