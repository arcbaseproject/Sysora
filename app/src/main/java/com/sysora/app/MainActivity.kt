package com.sysora.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sysora.app.core.common.AppSettings
import com.sysora.app.core.design.LocalContainer
import com.sysora.app.core.design.SysoraTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val container = (application as SysoraApplication).container
        setContent {
            val settings by container.settings.settings.collectAsStateWithLifecycle(AppSettings())
            CompositionLocalProvider(LocalContainer provides container) {
                SysoraTheme(settings) { SysoraNavHost() }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        (application as SysoraApplication).container.privileges.refreshShizuku()
    }
}
