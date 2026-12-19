package org.hddq.softkeystore

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import org.hddq.softkeystore.ui.MainScreen
import org.hddq.softkeystore.ui.MainViewModel
import org.hddq.softkeystore.ui.theme.SoftkeystoreTheme

class MainActivity : ComponentActivity() {
    private val viewModel: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            SoftkeystoreTheme {
                MainScreen(viewModel)
            }
        }
    }
}
