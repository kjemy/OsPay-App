package com.ospay.listener

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.ospay.listener.ui.QrPairScreen
import com.ospay.listener.ui.StatusDashboardScreen

/**
 * Main host activity switching between `StatusDashboardScreen` and `QrPairScreen`.
 * All brand strings and colors come strictly from `BuildConfig`.
 */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    var showQrPair by remember { mutableStateOf(false) }
                    if (showQrPair) {
                        QrPairScreen(
                            onPaired = { showQrPair = false },
                            onBack = { showQrPair = false },
                        )
                    } else {
                        StatusDashboardScreen(
                            onOpenQrPair = { showQrPair = true },
                        )
                    }
                }
            }
        }
    }
}
