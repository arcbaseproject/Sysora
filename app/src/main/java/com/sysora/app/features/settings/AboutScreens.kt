package com.sysora.app.features.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.sysora.app.BuildConfig
import com.sysora.app.core.design.InfoRow
import com.sysora.app.core.design.SectionCard
import com.sysora.app.core.design.SysoraLogo
import com.sysora.app.core.design.SysoraScreen

private data class Library(val name: String, val license: String)

private val libraries = listOf(
    Library("Kotlin standard library, kotlinx.coroutines", "Apache License 2.0"),
    Library("AndroidX: Core, Activity, Lifecycle, Navigation, DataStore, Room", "Apache License 2.0"),
    Library("Jetpack Compose and Material 3", "Apache License 2.0"),
    Library("Material Symbols (icons)", "Apache License 2.0"),
    Library("Shizuku API (RikkaApps)", "MIT License"),
    Library("libsu (topjohnwu)", "Apache License 2.0"),
)

@Composable
fun LicensesScreen() {
    SysoraScreen("Open-source licenses") {
        item { Text("Sysora is free software under the GNU General Public License v3.0. It is built on these libraries:", style = MaterialTheme.typography.bodyMedium) }
        items(libraries, key = { it.name }) { l -> InfoRow(l.name, l.license) }
        item { Text("Full license texts: https://www.apache.org/licenses/LICENSE-2.0, https://opensource.org/license/mit, https://www.gnu.org/licenses/gpl-3.0.html", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

@Composable
fun AboutScreen() {
    SysoraScreen("About") {
        item {
            Column(Modifier.fillMaxWidth().padding(vertical = 16.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SysoraLogo(size = 96.dp)
                Text("Sysora", style = MaterialTheme.typography.displaySmall)
                Text("Advanced Android System Control", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        item {
            SectionCard("Version") {
                InfoRow("Version", "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
                InfoRow("Build type", BuildConfig.BUILD_TYPE)
                InfoRow("License", "GPL-3.0")
            }
        }
        item {
            SectionCard("Principles") {
                listOf(
                    "Every number comes from the device. Missing data is shown as unavailable, never estimated silently.",
                    "Every change is previewed, confirmed, verified and recorded, and can be rolled back.",
                    "Only parameters this device exposes and Sysora can validate are writable. Security, verified boot, SELinux, thermal and charging safeguards are never touched.",
                    "Nothing is applied automatically or at boot. A reboot returns kernel values to the device defaults.",
                    "No telemetry, no ads, no network access.",
                ).forEach { Text("• $it", style = MaterialTheme.typography.bodyMedium) }
            }
        }
    }
}
