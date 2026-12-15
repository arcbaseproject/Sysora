package com.sysora.app.features.system

import android.os.Build
import android.util.DisplayMetrics
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Android
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sysora.app.core.common.Format
import com.sysora.app.core.design.InfoRow
import com.sysora.app.core.design.SectionCard
import com.sysora.app.core.design.SysoraScreen
import com.sysora.app.core.design.systemViewModel

@Composable
fun DeviceScreen() {
    val sys = systemViewModel()
    val state by sys.monitor.collectAsStateWithLifecycle()
    val hw by sys.hardware.collectAsStateWithLifecycle()
    val priv by sys.privileges.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val display = context.display
    val metrics: DisplayMetrics = context.resources.displayMetrics
    SysoraScreen("Device") {
        item {
            SectionCard("Device", icon = Icons.Rounded.PhoneAndroid) {
                InfoRow("Model", "${Build.MANUFACTURER} ${Build.MODEL}")
                InfoRow("Codename", Build.DEVICE)
                InfoRow("Brand / product", "${Build.BRAND} / ${Build.PRODUCT}")
                InfoRow("Board", Build.BOARD)
                InfoRow("SoC", "${Build.SOC_MANUFACTURER} ${Build.SOC_MODEL}")
                InfoRow("Platform", hw?.cpu?.platform?.label)
                InfoRow("Display", display?.mode?.let { "${it.physicalWidth} × ${it.physicalHeight} · ${it.refreshRate.toInt()} Hz" })
                InfoRow("Density", "${metrics.densityDpi} dpi")
                InfoRow("Uptime", state?.snapshot?.let { Format.duration(it.uptimeMs) })
            }
        }
        item {
            SectionCard("Software", icon = Icons.Rounded.Android) {
                InfoRow("Android", "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
                InfoRow("Security patch", Build.VERSION.SECURITY_PATCH)
                InfoRow("Build", Build.DISPLAY, mono = true)
                InfoRow("Fingerprint", Build.FINGERPRINT, mono = true)
                InfoRow("Bootloader", Build.BOOTLOADER)
                InfoRow("Baseband", Build.getRadioVersion())
                InfoRow("Kernel", hw?.kernel?.release, mono = true)
                InfoRow("Java VM", System.getProperty("java.vm.version")?.let { "ART $it" })
            }
        }
        item {
            SectionCard("Access", icon = Icons.Rounded.Shield) {
                InfoRow("Mode", priv.modeLabel)
                InfoRow("Shizuku", priv.shizuku.label + if (priv.shizukuUid >= 0) " (uid ${priv.shizukuUid})" else "")
                InfoRow("Root", priv.root.label)
            }
        }
    }
}
