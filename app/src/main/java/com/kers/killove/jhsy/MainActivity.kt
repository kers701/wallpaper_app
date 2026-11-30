package com.kers.killove.jhsy

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.fragment.app.FragmentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import com.kers.killove.jhsy.ui.WallpapercAppRoot
import com.kers.killove.jhsy.util.AppProcess
import com.kers.killove.jhsy.util.ProcessEventStore
import com.kers.killove.jhsy.ui.theme.WallpapercTheme

class MainActivity : FragmentActivity() {

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* 用户选择后无需强制 */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        requestNotificationPermissionIfNeeded()
        setContent {
            WallpapercTheme {
                WallpapercAppRoot()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        runCatching {
            ProcessEventStore.recordTrigger(this, AppProcess.name(), "打开 App / 回到前台")
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val granted = ContextCompat.checkSelfPermission(
            this, Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
        if (!granted) {
            permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
}
