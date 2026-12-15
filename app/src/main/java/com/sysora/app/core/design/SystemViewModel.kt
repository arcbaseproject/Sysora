package com.sysora.app.core.design

import androidx.compose.runtime.Composable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.sysora.app.AppContainer
import com.sysora.app.core.common.AppSettings
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn

/** Read-only live system state shared by the monitoring screens. Collecting [monitor] is what starts sampling. */
class SystemViewModel(c: AppContainer) : ViewModel() {
    val monitor = c.monitor.state
    val hardware = c.hardware
    val privileges = c.privileges.state
    val settings = c.settings.settings.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AppSettings())
    val activeChanges = c.backups.originals
}

@Composable
fun systemViewModel() = containerViewModel { SystemViewModel(it) }
