package com.gvigniter.app

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.gvigniter.app.core.IgnitionViewModel
import com.gvigniter.app.core.XrayEngine
import com.gvigniter.app.model.RegionCode
import com.gvigniter.app.ui.IgniterAppScreen
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private val viewModel: IgnitionViewModel by viewModels()
    private var pendingDirectRegion: RegionCode? = null

    private val vpnPrepareLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val region = pendingDirectRegion
        pendingDirectRegion = null
        if (result.resultCode == Activity.RESULT_OK && region != null) {
            viewModel.onDirectVpnPermissionGranted(region)
        }
    }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ -> }

    override fun onCreate(savedInstanceState: Bundle?) {
        // Mandatory Pitfall #1: Init Xray core env FIRST before any measureOutboundDelay or ViewModel init
        XrayEngine.ensureInitialized(applicationContext)

        super.onCreate(savedInstanceState)

        // Mandatory Android 15 / 16 / 17 / 18 Edge-to-Edge (zero deprecated statusBarColor APIs)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
        )

        requestPostNotificationsIfNeeded()

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.vpnPermissionRequest.collect { (intent, region) ->
                    pendingDirectRegion = region
                    vpnPrepareLauncher.launch(intent)
                }
            }
        }

        setContent {
            IgniterAppScreen(viewModel = viewModel)
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.shizukuController.refreshStatus()
        viewModel.syncLiveVpnState()
    }

    private fun requestPostNotificationsIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }
}
