package com.sysora.app.core.privileges

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import com.sysora.app.BuildConfig
import com.sysora.app.core.common.SettingsRepository
import com.topjohnwu.superuser.Shell
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku

enum class ShizukuStatus(val label: String) {
    NOT_INSTALLED("Not installed"),
    NOT_RUNNING("Not running"),
    UNSUPPORTED("Version too old"),
    PERMISSION_REQUIRED("Permission required"),
    PERMISSION_DENIED("Permission denied"),
    DISCONNECTED("Authorized, disconnected"),
    CONNECTING("Connecting"),
    READY("Connected"),
}

enum class RootStatus(val label: String) {
    NOT_REQUESTED("Not requested"),
    REQUESTING("Requesting"),
    GRANTED("Granted"),
    DENIED("Unavailable or denied"),
}

data class PrivilegeState(
    val shizuku: ShizukuStatus = ShizukuStatus.NOT_RUNNING,
    val shizukuUid: Int = -1,
    val root: RootStatus = RootStatus.NOT_REQUESTED,
) {
    fun has(capability: Capability) = BackendSelector.select(capability, this) != null
    val modeLabel: String
        get() = when {
            root == RootStatus.GRANTED -> "Root"
            shizuku == ShizukuStatus.READY -> if (shizukuUid == 0) "Shizuku (root)" else "Shizuku"
            else -> "Standard"
        }
}

/** Pure backend selection policy, kept separate from Android plumbing so it is unit-testable. */
object BackendSelector {
    fun select(capability: Capability, s: PrivilegeState): BackendKind? {
        val shizuku = s.shizuku == ShizukuStatus.READY
        val root = s.root == RootStatus.GRANTED
        return when (capability) {
            // Shizuku reads files over binder without spawning a shell, so prefer it for monitoring.
            Capability.PROTECTED_READ, Capability.SHELL -> when {
                shizuku -> BackendKind.SHIZUKU
                root -> BackendKind.ROOT
                else -> null
            }
            Capability.KERNEL_WRITE -> when {
                root -> BackendKind.ROOT
                shizuku && s.shizukuUid == 0 -> BackendKind.SHIZUKU
                else -> null
            }
        }
    }

    fun missingMessage(capability: Capability) = when (capability) {
        Capability.KERNEL_WRITE -> "Root access is required to ${capability.description}."
        else -> "Shizuku or root access is required to ${capability.description}."
    }
}

/**
 * Single owner of privileged access. Detects Shizuku and root, requests authorization only when the user asks,
 * reacts to disconnections, and hands out the right [ExecutionBackend] per [Capability].
 */
class PrivilegeManager(
    private val context: Context,
    private val settings: SettingsRepository,
    private val scope: CoroutineScope,
) {
    private val _state = MutableStateFlow(PrivilegeState())
    val state: StateFlow<PrivilegeState> = _state.asStateFlow()

    @Volatile private var shizukuBackend: ShizukuBackend? = null
    @Volatile private var userDisconnected = false
    private val rootBackend = RootBackend()

    private val userServiceArgs = Shizuku.UserServiceArgs(ComponentName(context.packageName, ShellService::class.java.name))
        .daemon(false)
        .processNameSuffix("shell")
        .debuggable(BuildConfig.DEBUG)
        .version(BuildConfig.VERSION_CODE)

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            if (binder == null || !binder.pingBinder()) {
                _state.update { it.copy(shizuku = ShizukuStatus.NOT_RUNNING) }
                return
            }
            val uid = runCatching { Shizuku.getUid() }.getOrDefault(2000)
            shizukuBackend = ShizukuBackend(IShellService.Stub.asInterface(binder), uid, ::onShizukuLost)
            _state.update { it.copy(shizuku = ShizukuStatus.READY, shizukuUid = uid) }
        }

        override fun onServiceDisconnected(name: ComponentName?) = onShizukuLost()
    }

    private val binderReceived = Shizuku.OnBinderReceivedListener { refreshShizuku() }
    private val binderDead = Shizuku.OnBinderDeadListener { onShizukuLost() }
    private val permissionResult = Shizuku.OnRequestPermissionResultListener { _, _ -> refreshShizuku() }

    fun start() {
        Shizuku.addBinderReceivedListenerSticky(binderReceived)
        Shizuku.addBinderDeadListener(binderDead)
        Shizuku.addRequestPermissionResultListener(permissionResult)
        refreshShizuku()
        scope.launch {
            // Re-acquire root silently only if the user authorized it before.
            if (settings.settings.first().rootEnabled) requestRoot()
        }
    }

    fun backend(capability: Capability): ExecutionBackend? =
        when (BackendSelector.select(capability, _state.value)) {
            BackendKind.ROOT -> rootBackend
            BackendKind.SHIZUKU -> shizukuBackend
            null -> null
        }

    fun require(capability: Capability): ExecutionBackend =
        backend(capability) ?: throw PrivilegeException(BackendSelector.missingMessage(capability))

    fun refreshShizuku() {
        val status = when {
            !Shizuku.pingBinder() -> if (isShizukuInstalled()) ShizukuStatus.NOT_RUNNING else ShizukuStatus.NOT_INSTALLED
            Shizuku.isPreV11() -> ShizukuStatus.UNSUPPORTED
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED -> when {
                shizukuBackend != null -> ShizukuStatus.READY
                userDisconnected -> ShizukuStatus.DISCONNECTED
                else -> ShizukuStatus.CONNECTING
            }
            Shizuku.shouldShowRequestPermissionRationale() -> ShizukuStatus.PERMISSION_DENIED
            else -> ShizukuStatus.PERMISSION_REQUIRED
        }
        _state.update { it.copy(shizuku = status) }
        if (status == ShizukuStatus.CONNECTING) {
            runCatching { Shizuku.bindUserService(userServiceArgs, connection) }
                .onFailure { _state.update { s -> s.copy(shizuku = ShizukuStatus.NOT_RUNNING) } }
        }
    }

    /** Shows Shizuku's own authorization dialog. Only called from an explicit user action. */
    fun requestShizukuPermission() {
        userDisconnected = false
        if (!Shizuku.pingBinder() || Shizuku.isPreV11()) { refreshShizuku(); return }
        if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) refreshShizuku()
        else Shizuku.requestPermission(SHIZUKU_REQUEST_CODE)
    }

    fun disconnectShizuku() {
        userDisconnected = true
        runCatching { Shizuku.unbindUserService(userServiceArgs, connection, true) }
        shizukuBackend = null
        _state.update { it.copy(shizuku = ShizukuStatus.DISCONNECTED, shizukuUid = -1) }
    }

    /** Asks the su manager for root. Only called from an explicit user action or a previous explicit grant. */
    suspend fun requestRoot(): Boolean {
        _state.update { it.copy(root = RootStatus.REQUESTING) }
        val granted = withContext(Dispatchers.IO) { runCatching { Shell.getShell().isRoot }.getOrDefault(false) }
        _state.update { it.copy(root = if (granted) RootStatus.GRANTED else RootStatus.DENIED) }
        settings.setRootEnabled(granted)
        return granted
    }

    suspend fun releaseRoot() {
        withContext(Dispatchers.IO) { runCatching { Shell.getCachedShell()?.close() } }
        _state.update { it.copy(root = RootStatus.NOT_REQUESTED) }
        settings.setRootEnabled(false)
    }

    private fun onShizukuLost() {
        shizukuBackend = null
        _state.update { it.copy(shizuku = ShizukuStatus.NOT_RUNNING, shizukuUid = -1) }
    }

    private fun isShizukuInstalled() = runCatching {
        context.packageManager.getPackageInfo(SHIZUKU_PACKAGE, 0); true
    }.getOrDefault(false)

    companion object {
        const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
        private const val SHIZUKU_REQUEST_CODE = 4021
    }
}
