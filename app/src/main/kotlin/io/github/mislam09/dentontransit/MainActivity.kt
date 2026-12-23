package io.github.mislam09.dentontransit

import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import io.github.mislam09.dentontransit.data.networkAvailable
import io.github.mislam09.dentontransit.ui.TransitApp
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // The tab bar already gives the system buttons a background.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) window.isNavigationBarContrastEnforced = false
        val container = (application as DentonTransitApplication).container
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                container.updater.updateIfDue()
                // A check that failed offline is still due, so it runs again once there is a connection.
                networkAvailable().collect { container.updater.updateIfDue() }
            }
        }
        setContent { TransitApp(container) }
    }
}
