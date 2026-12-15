package com.sysora.app

import android.app.Application
import com.sysora.app.core.common.SettingsRepository
import com.sysora.app.core.database.SysoraDatabase
import com.sysora.app.core.hardware.HardwareDetector
import com.sysora.app.core.hardware.HardwareProfile
import com.sysora.app.core.monitoring.SystemMonitor
import com.sysora.app.core.optimization.BackupManager
import com.sysora.app.core.optimization.KernelRepository
import com.sysora.app.core.optimization.OptimizationEngine
import com.sysora.app.core.optimization.ProfileManager
import com.sysora.app.core.optimization.SystemTargetAccess
import com.sysora.app.core.optimization.Target
import com.sysora.app.core.optimization.Tunable
import com.sysora.app.core.optimization.TunableCatalog
import com.sysora.app.core.privileges.Capability
import com.sysora.app.core.privileges.PrivilegeManager
import com.sysora.app.core.privileges.SystemFileSource
import com.sysora.app.features.applications.AppsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn

/** Manual dependency graph. One instance per process, owned by [SysoraApplication]. */
@OptIn(ExperimentalCoroutinesApi::class)
class AppContainer(app: Application) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val settings = SettingsRepository(app)
    val db = SysoraDatabase.create(app)
    val privileges = PrivilegeManager(app, settings, scope)
    val fs = SystemFileSource(privileges)

    /** Static hardware info, cached. Re-detected only when privileged reads become available or go away. */
    val hardware: StateFlow<HardwareProfile?> = privileges.state
        .map { it.has(Capability.PROTECTED_READ) }
        .distinctUntilChanged()
        .mapLatest { HardwareDetector(fs).detect() }
        .stateIn(scope, SharingStarted.Eagerly, null)

    val tunables: StateFlow<List<Tunable>> = hardware.filterNotNull()
        .mapLatest { TunableCatalog.build(it, fs) }
        .stateIn(scope, SharingStarted.Eagerly, emptyList())

    val monitor = SystemMonitor(app, fs, hardware, settings, db.battery(), scope)
    val access = SystemTargetAccess(app, privileges, fs)
    val backups = BackupManager(db.originals())
    val apps = AppsRepository(app, privileges)
    val engine = OptimizationEngine(access, privileges::backend, backups, db.operations(), protection = { t ->
        when (t) {
            is Target.PackageEnabled -> apps.protectionReason(t.pkg)
            is Target.Permission -> apps.protectionReason(t.pkg)
            is Target.BackgroundOp -> apps.protectionReason(t.pkg)
            is Target.PackageInstalled -> apps.protectionReason(t.pkg)
            else -> null
        }
    })
    val profiles = ProfileManager(db.profiles())
    val kernel = KernelRepository(fs, privileges)
}
