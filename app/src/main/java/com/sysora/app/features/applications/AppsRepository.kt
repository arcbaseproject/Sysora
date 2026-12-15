package com.sysora.app.features.applications

import android.app.AppOpsManager
import android.app.usage.StorageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.PermissionInfo
import android.os.Build
import android.os.Process
import android.os.storage.StorageManager
import android.provider.Settings
import android.provider.Telephony
import android.telecom.TelecomManager
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.drawable.toBitmap
import com.sysora.app.core.common.ShellText
import com.sysora.app.core.privileges.Capability
import com.sysora.app.core.privileges.PrivilegeManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class AppInfo(
    val pkg: String,
    val label: String,
    val versionName: String?,
    val versionCode: Long,
    val system: Boolean,
    val enabled: Boolean,
    /** False for system apps removed for this user; they can be restored. */
    val installed: Boolean,
    val uid: Int,
    val targetSdk: Int,
    val firstInstall: Long,
    val lastUpdate: Long,
    val apkBytes: Long,
)

data class PermissionState(val name: String, val label: String, val runtime: Boolean, val granted: Boolean)

data class AppStorage(val appBytes: Long, val dataBytes: Long, val cacheBytes: Long)

enum class Risk(val label: String) { SAFE("Generally safe to disable"), CAUTION("Disable with care"), PROTECTED("Protected") }

data class PackageAdvice(val description: String, val consequence: String, val risk: Risk)

class AppsRepository(private val context: Context, private val privileges: PrivilegeManager) {
    private companion object {
        val LIST_FLAGS = (PackageManager.MATCH_DISABLED_COMPONENTS or PackageManager.MATCH_UNINSTALLED_PACKAGES).toLong()
    }
    private val pm: PackageManager get() = context.packageManager
    private val icons = LruCache<String, ImageBitmap>(256)

    suspend fun list(): List<AppInfo> = withContext(Dispatchers.IO) {
        pm.getInstalledPackages(PackageManager.PackageInfoFlags.of(LIST_FLAGS))
            .mapNotNull { it.toAppInfo() }
            .filter { it.installed || it.system } // removed user apps are gone for good; removed system apps can be restored
            .sortedBy { it.label.lowercase() }
    }

    suspend fun get(pkg: String): AppInfo? = withContext(Dispatchers.IO) {
        runCatching { pm.getPackageInfo(pkg, PackageManager.PackageInfoFlags.of(LIST_FLAGS)).toAppInfo() }.getOrNull()
    }

    private fun PackageInfo.toAppInfo(): AppInfo? {
        val ai = applicationInfo ?: return null
        return AppInfo(
            pkg = packageName,
            label = ai.loadLabel(pm).toString(),
            versionName = versionName,
            versionCode = longVersionCode,
            system = ai.flags and ApplicationInfo.FLAG_SYSTEM != 0,
            enabled = ai.enabled,
            installed = ai.flags and ApplicationInfo.FLAG_INSTALLED != 0,
            uid = ai.uid,
            targetSdk = ai.targetSdkVersion,
            firstInstall = firstInstallTime,
            lastUpdate = lastUpdateTime,
            apkBytes = runCatching { java.io.File(ai.sourceDir).length() }.getOrDefault(0),
        )
    }

    suspend fun icon(pkg: String): ImageBitmap? {
        icons.get(pkg)?.let { return it }
        return withContext(Dispatchers.IO) {
            runCatching { pm.getApplicationIcon(pkg).toBitmap(96, 96).asImageBitmap() }.getOrNull()?.also { icons.put(pkg, it) }
        }
    }

    fun hasUsageAccess(): Boolean {
        val ops = context.getSystemService(AppOpsManager::class.java)
        return ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName) == AppOpsManager.MODE_ALLOWED
    }

    fun usageAccessIntent() = Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)

    /** Grants Sysora usage access through Shizuku/root so storage sizes become readable. */
    suspend fun grantUsageAccess(): Boolean {
        val b = privileges.backend(Capability.SHELL) ?: return false
        return b.exec("appops set ${context.packageName} GET_USAGE_STATS allow").ok
    }

    suspend fun storage(pkg: String, uid: Int): AppStorage? = withContext(Dispatchers.IO) {
        if (!hasUsageAccess()) return@withContext null
        runCatching {
            val s = context.getSystemService(StorageStatsManager::class.java)
                .queryStatsForPackage(StorageManager.UUID_DEFAULT, pkg, android.os.UserHandle.getUserHandleForUid(uid))
            AppStorage(s.appBytes, s.dataBytes, s.cacheBytes)
        }.getOrNull()
    }

    suspend fun permissions(pkg: String): List<PermissionState> = withContext(Dispatchers.IO) {
        val info = runCatching { pm.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS) }.getOrNull() ?: return@withContext emptyList()
        val names = info.requestedPermissions.orEmpty()
        val flags = info.requestedPermissionsFlags
        names.mapIndexed { i, name ->
            val pi = runCatching { pm.getPermissionInfo(name, 0) }.getOrNull()
            val runtime = pi != null && pi.protection == PermissionInfo.PROTECTION_DANGEROUS
            PermissionState(
                name = name,
                label = pi?.loadLabel(pm)?.toString()?.takeIf { it != name }?.replaceFirstChar { it.uppercase() } ?: name.substringAfterLast('.'),
                runtime = runtime,
                granted = flags != null && i < flags.size && flags[i] and PackageInfo.REQUESTED_PERMISSION_GRANTED != 0,
            )
        }.sortedWith(compareByDescending<PermissionState> { it.runtime }.thenBy { it.label })
    }

    /** ART compilation filter of the primary APK, or null if it cannot be read on this Android version or privilege level. */
    suspend fun compileStatus(pkg: String): String? {
        if (!ShellText.isPackageName(pkg)) return null
        val b = privileges.backend(Capability.SHELL) ?: return null
        val out = if (Build.VERSION.SDK_INT >= 34) {
            b.exec("pm art dump ${ShellText.quote(pkg)}").takeIf { it.ok }?.out
        } else {
            b.exec("dumpsys package dexopt", 20_000).out.lines().let { lines ->
                val i = lines.indexOfFirst { it.trim() == "[$pkg]" }
                if (i < 0) null else lines.drop(i + 1).take(12).joinToString("\n")
            }
        }
        return out?.let { Regex("status=([\\w-]+)").find(it)?.groupValues?.get(1) }
    }

    fun protectedPackages(): Set<String> {
        // Every home app, not only the default: with no default set the resolver returns "android" and the real launcher went unprotected.
        val homes = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0).map { it.activityInfo.packageName }
        val ime = Settings.Secure.getString(context.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)?.substringBefore('/')
        // Removing the default dialer or SMS app leaves the phone unable to place calls or receive texts.
        val dialer = runCatching { context.getSystemService(TelecomManager::class.java)?.defaultDialerPackage }.getOrNull()
        val sms = runCatching { Telephony.Sms.getDefaultSmsPackage(context) }.getOrNull()
        return PackageKnowledge.protectedPackages + homes + setOfNotNull(ime, dialer, sms, context.packageName, PrivilegeManager.SHIZUKU_PACKAGE)
    }

    /** Engine-level guard: non-null when Sysora must never change this package. */
    fun protectionReason(pkg: String): String? {
        val info = runCatching { pm.getApplicationInfo(pkg, PackageManager.MATCH_DISABLED_COMPONENTS) }.getOrNull() ?: return null
        val core = info.uid < Process.FIRST_APPLICATION_UID || info.flags and ApplicationInfo.FLAG_PERSISTENT != 0
        return if (core || pkg in protectedPackages()) "Protected system package: changing it can break the device." else null
    }

    /** Advice shown before any change. Packages running as core system UIDs or marked persistent are always protected. */
    fun advice(app: AppInfo, protected: Set<String>): PackageAdvice {
        val persistent = runCatching { pm.getApplicationInfo(app.pkg, 0).flags and ApplicationInfo.FLAG_PERSISTENT != 0 }.getOrDefault(false)
        if (app.pkg in protected || app.uid < Process.FIRST_APPLICATION_UID || persistent) {
            val known = PackageKnowledge.known[app.pkg]
            return PackageAdvice(known?.description ?: "Core system component.", "Disabling it can break the system or cause a boot loop. Sysora will not change it.", Risk.PROTECTED)
        }
        PackageKnowledge.known[app.pkg]?.let { return it }
        return if (app.system) PackageAdvice(
            "Preinstalled system app.",
            "Other system features may depend on it. Disabling is reversible: re-enable it here, from Restore original settings, or with `pm enable` over ADB.",
            Risk.CAUTION,
        ) else PackageAdvice("User-installed app.", "The app stops running and disappears from the launcher until re-enabled. Its data is kept.", Risk.SAFE)
    }
}

/** Curated descriptions for common preinstalled packages. Anything not listed falls back to generic, conservative advice. */
object PackageKnowledge {
    val protectedPackages = setOf(
        "android", "com.android.systemui", "com.android.phone", "com.android.settings", "com.android.shell",
        "com.android.permissioncontroller", "com.google.android.permissioncontroller",
        "com.android.packageinstaller", "com.google.android.packageinstaller",
        "com.android.providers.settings", "com.android.providers.media", "com.google.android.providers.media.module",
        "com.android.providers.telephony", "com.android.providers.contacts", "com.android.providers.downloads",
        "com.android.networkstack", "com.google.android.networkstack", "com.android.networkstack.tethering",
        "com.android.bluetooth", "com.google.android.bluetooth", "com.android.nfc", "com.android.se",
        "com.android.server.telecom", "com.android.webview", "com.google.android.webview", "com.google.android.trichromelibrary",
        "com.google.android.gms", "com.google.android.gsf", "com.android.vending", "com.google.android.ext.services",
        "com.android.inputdevices", "com.android.location.fused", "com.android.externalstorage", "com.android.keychain",
        "com.android.wifi.resources", "com.google.android.wifi.resources", "com.android.connectivity.resources",
        "com.google.android.apps.nexuslauncher", "com.android.launcher3", "com.google.android.setupwizard",
        "com.android.emergency", "com.google.android.apps.safetyhub", "com.android.cellbroadcastreceiver",
        "com.google.android.cellbroadcastreceiver", "com.google.android.cellbroadcastservice",
        // Calls and messaging plumbing that isn't the default dialer/SMS app itself.
        "com.android.incallui", "com.android.carrierconfig", "com.android.mms.service",
        // Manufacturer packages whose removal is known to break calls or boot-loop the phone. Launchers, keyboards,
        // dialers and SMS apps are covered dynamically. shortcut: hand-picked, extend from real reports per OEM.
        "com.samsung.android.incallui", "com.samsung.android.app.telephonyui", "com.sec.phone", "com.sec.imsservice",
        "com.sec.android.app.SecSetupWizard",
        "com.miui.securitycenter", "com.miui.securitycore", "com.lbe.security.miui", "com.miui.core", "com.miui.system",
        "com.coloros.safecenter",
    )

    val known: Map<String, PackageAdvice> = mapOf(
        "com.google.android.apps.youtube.music" to PackageAdvice("YouTube Music.", "Music playback from YouTube Music stops. No system impact.", Risk.SAFE),
        "com.google.android.youtube" to PackageAdvice("YouTube.", "YouTube links open in the browser instead. No system impact.", Risk.SAFE),
        "com.google.android.apps.tachyon" to PackageAdvice("Google Meet (Duo).", "Video calls from the dialer and Messages are unavailable.", Risk.SAFE),
        "com.google.android.videos" to PackageAdvice("Google TV.", "Purchased films are unavailable in this app. No system impact.", Risk.SAFE),
        "com.google.android.apps.magazines" to PackageAdvice("Google News.", "No system impact.", Risk.SAFE),
        "com.google.android.apps.podcasts" to PackageAdvice("Google Podcasts.", "No system impact.", Risk.SAFE),
        "com.google.android.apps.docs" to PackageAdvice("Google Drive.", "Drive files and the Drive document picker disappear.", Risk.SAFE),
        "com.google.android.apps.maps" to PackageAdvice("Google Maps.", "Map links and navigation stop working until re-enabled. Location services are unaffected.", Risk.SAFE),
        "com.google.android.apps.photos" to PackageAdvice("Google Photos.", "Backup stops and the gallery shortcut in the camera may fail.", Risk.CAUTION),
        "com.google.android.apps.wellbeing" to PackageAdvice("Digital Wellbeing.", "Screen-time dashboards, Bedtime mode and Focus mode stop.", Risk.CAUTION),
        "com.google.android.apps.turbo" to PackageAdvice("Device Health Services.", "Adaptive Battery predictions and the battery estimate in Settings stop working.", Risk.CAUTION),
        "com.google.android.as" to PackageAdvice("Android System Intelligence.", "Live Caption, Now Playing, smart text selection and some keyboard suggestions stop.", Risk.CAUTION),
        "com.google.android.as.oss" to PackageAdvice("Private Compute Services.", "Features of Android System Intelligence lose their network sync.", Risk.CAUTION),
        "com.google.android.googlequicksearchbox" to PackageAdvice("Google app.", "Assistant, the search bar and Discover feed stop; the Pixel Launcher search bar breaks.", Risk.CAUTION),
        "com.google.android.apps.messaging" to PackageAdvice("Google Messages.", "If it is your default SMS app you will not receive texts until another is set.", Risk.CAUTION),
        "com.google.android.dialer" to PackageAdvice("Phone by Google.", "If it is your default dialer you cannot place or answer calls.", Risk.CAUTION),
        "com.google.android.contacts" to PackageAdvice("Contacts.", "The dialer and Messages lose contact editing.", Risk.CAUTION),
        "com.google.android.deskclock" to PackageAdvice("Clock.", "Alarms set in this app will not ring.", Risk.CAUTION),
        "com.google.android.calendar" to PackageAdvice("Google Calendar.", "Event reminders from this app stop.", Risk.SAFE),
        "com.google.android.gm" to PackageAdvice("Gmail.", "Email notifications from Gmail stop.", Risk.SAFE),
        "com.google.android.apps.subscriptions.red" to PackageAdvice("Google One.", "Google One backup management is unavailable.", Risk.SAFE),
        "com.google.android.apps.pixel.agent" to PackageAdvice("Pixel Ambient Services.", "Some Pixel-exclusive ambient features stop.", Risk.CAUTION),
        "com.google.android.apps.pixelmigrate" to PackageAdvice("Data Restore Tool.", "Device-to-device migration is unavailable. Safe after setup.", Risk.SAFE),
        "com.google.android.feedback" to PackageAdvice("Market Feedback Agent.", "Crash reports cannot be sent to Google.", Risk.SAFE),
        "com.google.android.printservice.recommendation" to PackageAdvice("Print Service Recommendation.", "Printer plug-in suggestions stop.", Risk.SAFE),
        "com.android.bips" to PackageAdvice("Default Print Service.", "Printing to Mopria printers stops.", Risk.SAFE),
        "com.android.printspooler" to PackageAdvice("Print Spooler.", "All printing stops.", Risk.CAUTION),
        "com.android.egg" to PackageAdvice("Android Easter Egg.", "No impact.", Risk.SAFE),
        "com.android.dreams.basic" to PackageAdvice("Basic Daydreams.", "The colors screen saver is removed.", Risk.SAFE),
        "com.android.dreams.phototable" to PackageAdvice("Photo Screensavers.", "Photo screen savers are removed.", Risk.SAFE),
        "com.android.wallpaper.livepicker" to PackageAdvice("Live Wallpaper Picker.", "Live wallpapers cannot be chosen.", Risk.SAFE),
        "com.google.android.tts" to PackageAdvice("Speech Services by Google.", "Text-to-speech, TalkBack speech and voice typing may stop.", Risk.CAUTION),
        "com.google.android.marvin.talkback" to PackageAdvice("Android Accessibility Suite.", "TalkBack, Select to Speak and Switch Access stop. Keep it if you rely on accessibility.", Risk.CAUTION),
        "com.android.stk" to PackageAdvice("SIM Toolkit.", "Carrier SIM menus disappear.", Risk.CAUTION),
        "com.google.android.apps.restore" to PackageAdvice("Restore from backup.", "Restoring during setup is unavailable.", Risk.SAFE),
        "com.google.android.projection.gearhead" to PackageAdvice("Android Auto.", "Android Auto stops working.", Risk.SAFE),
        "com.google.ar.core" to PackageAdvice("Google Play Services for AR.", "AR features in apps stop.", Risk.SAFE),
        "com.google.android.apps.chromecast.app" to PackageAdvice("Google Home.", "Smart home control from this app stops.", Risk.SAFE),
        "com.android.chrome" to PackageAdvice("Chrome.", "Links open in another browser. Make sure one is installed.", Risk.CAUTION),
    )
}
