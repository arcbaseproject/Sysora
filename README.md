# Sysora: Advanced Android System Control

Sysora is a system monitor, kernel manager, app manager and performance-tuning tool for Android enthusiasts and developers, written in Kotlin with Jetpack Compose and Material 3 Expressive.

Every number on screen is read from the device. When Android or the kernel doesn't expose a value at your privilege level, Sysora says so instead of guessing. Every change is previewed, confirmed, written, verified, recorded, and can be rolled back.

| Dashboard | Dark | CPU tuning | Profiles | Diagnostics | Bounded (~7 s), cancellable benchmark (CPU single/multi, memory bandwidth, main-thread latency, frame pacing). It warms up the JIT before measuring, aborts on severe thermal status, flags disturbed runs and compares each result with the last undisturbed one. Thermal zones and headroom, PSI, JSON report export. |
|---|---|---|---|---|---|
| ![](docs/screenshots/dashboard-light.png) | ![](docs/screenshots/dashboard-amoled.png) | ![](docs/screenshots/cpu-tuning.png) | ![](docs/screenshots/profiles.png) | ![](docs/screenshots/diagnostics.png) | ![](docs/screenshots/app-detail.png) |

*Screenshots come from the Android 16 x86_64 emulator in Shizuku mode. The emulator has no root, real CPU clock control or readable GPU, so those parts show as locked or unavailable.*

## Features

| Area | What you get |
|---|---|
| Dashboard | Live CPU load and per-core clocks, GPU load/clock, RAM, swap, ZRAM, battery, storage, disk I/O, network throughput, uptime, Android/kernel/device, root and Shizuku status. Animated graphs. |
| CPU | Architecture, SoC and platform (Tensor, Snapdragon, MediaTek, Exynos), core names from MIDR, cpufreq clusters, capacities, hardware ranges, per-cluster frequency history, temperature, governor tunables and `kernel.sched_*`. Governor, min and max frequency controls. |
| GPU | Adapters for Adreno (KGSL), Mali and Immortalis (kbase, including Tensor's platform node), PowerVR (devfreq), `/sys/kernel/gpu` and generic devfreq. Load, clock, ranges, governors, history. Governor and min/max controls. |
| Memory | `/proc/meminfo` breakdown, swap, ZRAM size/ratio/algorithm, PSI pressure, read-only lmkd diagnostics. Swappiness and validated `vm.*` controls. No "RAM boost". |
| Storage | Capacity, `/data` filesystem, usage breakdown (apps, images, video, audio), disk read/write rates, block devices. I/O scheduler and read-ahead controls. |
| Network | Active network, addresses, DNS, private DNS, MTU, interfaces with counters, throughput history, TCP congestion control. Validated TCP controls with no speed claims. |
| Battery | Level, temperature, voltage, instantaneous current, computed power, charge counter, cycle count, fuel-gauge capacity vs. design, 48-hour history. Measured, reported and estimated values are labeled separately. |
| Kernel | Release/build, feature detection (GKI, PSI, ZRAM, cgroup v2, MGLRU, THP, BBR, F2FS, EROFS, io_uring, BPF JIT, page size), searchable explorer of every readable sysctl plus supported sysfs nodes, with descriptions, original values and per-parameter restore. |
| Apps | All, user, system, disabled and removed apps; search; sort; icons; versions; APK, app, data and cache sizes; permissions with runtime grant/revoke; reversible disable/enable and background restriction; uninstall one app or a long-press multi-selection (user apps through Android's own dialog, system apps removed for the current user in one verified batch, restorable); ART compilation status and recompile/reset. Every change shows a description and its consequences first. |
| Profiles | Balanced, Performance, Battery Saver and Gaming generated from this device's actual options, plus custom profiles. Preview, compare, edit, export and import (JSON), save current values as a backup, restore originals, undo any batch from history. |
| Diagnostics | Bounded (~7 s), cancellable benchmark (CPU single/multi, memory bandwidth, main-thread latency, frame pacing) that aborts on severe thermal status, with before/after comparison. Thermal zones and headroom, PSI, JSON report export. |
| Settings | Light/dark/system theme, dynamic color, AMOLED black, reduced motion, refresh interval, °C/°F, Shizuku and root management, Advanced mode, restore, history, diagnostics export, licenses, about. |

## Privilege modes

| Mode | How | Unlocks |
|---|---|---|
| Standard | Nothing | Everything Android's public APIs and the app SELinux domain allow: device info, memory, battery, storage, network, apps, per-core clocks where readable, profiles (preview only), benchmarks. |
| Shizuku | [Shizuku](https://shizuku.rikka.app/), started with wireless debugging or root | Shell-uid (2000) operations: disable/enable and uninstall/restore apps, runtime permissions, background restriction, ART compilation, Android settings (animation scales, Battery Saver), usage access for storage sizes, and protected reads such as `/proc/stat` (CPU load), many sysctls and fuel-gauge capacity. |
| Root | Magisk, KernelSU or APatch via [libsu](https://github.com/topjohnwu/libsu) | Everything above, plus writes to the validated kernel parameters (cpufreq, GPU devfreq, `vm.*`, TCP, I/O scheduler) and reads such as ZRAM `mm_stat` and PSI. |

`PrivilegeManager` owns all of this. It detects Shizuku (installed, running, version, permission, disconnects) and root, requests authorization only when you tap a button, and picks a backend per capability through the pure `BackendSelector`. If Shizuku itself runs as root, it can also write kernel parameters. Sysora never asks for root on first launch. After you grant it once, the app re-acquires it silently on later launches until you choose "Stop using root".

## Safety model

* **Allowlist only.** `TunableCatalog` builds the writable parameters from detected hardware: a node appears only if it exists and its valid values are known (for example, frequencies come from `scaling_available_frequencies`). Everything else is read-only.
* **Hard denylist.** `OperationValidator` refuses SELinux, verified boot/AVB, thermal, power-supply/charging, `kptr_restrict`, `randomize_va_space`, panic, sysrq, `core_pattern`, watchdog, BPF, firmware and similar paths whatever the catalog says. Values must match a strict character set and are shell-quoted.
* **Engine workflow.** `OptimizationEngine` checks privileges, availability, the current value, validation and paired min/max constraints, then backs up the original. You confirm the plan, the engine writes, reads back to verify and records the result. If any step fails, the whole batch is rolled back. A half-applied batch finishes or rolls back even if the screen closes.
* **No arbitrary commands.** The UI has no shell. Backends are reachable only from the engine and repositories.
* **Protected packages.** Core-UID, persistent, every launcher, the keyboard, default dialer and SMS app, Play services, WebView, SystemUI, telephony, permission controller and similar packages cannot be disabled or uninstalled. The engine enforces this, not only the UI. System apps are only ever removed for the current user (`pm uninstall -k --user`), keeping their data, and come back with Restore (`cmd package install-existing`), from History, or after a factory reset.
* **Nothing automatic.** Profiles are never applied without confirmation and nothing is applied at boot. A reboot returns kernel values to stock, so a bad value cannot brick the device.
* **No telemetry, ads or network.** Sysora has no `INTERNET` permission.

## Architecture

A single Gradle module. Packages mirror the planned `core/` and `features/` layout; see *Decisions* below.

```
app/src/main/java/com/sysora/app/
├── AppContainer.kt          manual DI graph (no framework)
├── core/
│   ├── common/              formatting, shell quoting, DataStore settings
│   ├── privileges/          PrivilegeManager, BackendSelector, ExecutionBackend,
│   │                        RootBackend (libsu), ShizukuBackend + ShellService (AIDL UserService),
│   │                        FileSource (direct read with privileged fallback, batched)
│   ├── hardware/            HardwareDetector, GPU adapters, sysfs/procfs parsing
│   ├── monitoring/          SystemMonitor (subscription-driven), parsers, snapshot + history
│   ├── optimization/        Target, Tunable, TunableCatalog, OperationValidator,
│   │                        OptimizationEngine, BackupManager, ProfileManager, KernelRepository
│   ├── database/            Room: originals, operations, profiles, benchmarks, battery samples
│   └── design/              theme, components, graphs, logo, plan dialog, tunable controls
└── features/                dashboard, performance, system, cpu, gpu, memory, storage, network,
                             battery, kernel, applications, profiles, diagnostics, settings
```

The UI uses one ViewModel per screen and observes `StateFlow`s with `collectAsStateWithLifecycle`. Data lives in repositories and the monitor, and privileged work stays behind `ExecutionBackend`.

### Resource use

* `SystemMonitor` samples only while a screen collects it (`WhileSubscribed(3 s)`), so nothing polls in the background.
* All file reads of one tick go out as a single batch. Over Shizuku that is one binder call that reads files in the shell process, without spawning a shell. Root uses libsu's persistent shell.
* Static hardware info is detected once and re-detected only when privileged reads appear or disappear.
* The refresh interval is configurable (1, 2 or 5 s). Release APK: about 3.4 MB.

## Building on Linux

Requirements: JDK 17+ (tested with 21), Android SDK with platform `android-37.2` and build-tools 37.

```sh
export JAVA_HOME=/path/to/jdk-21
echo "sdk.dir=$HOME/Android/Sdk" > local.properties
./gradlew assembleDebug            # app/build/outputs/apk/debug/app-debug.apk
./gradlew testDebugUnitTest        # unit, engine, validator, detection and Compose UI tests (Robolectric)
./gradlew assembleRelease          # R8-minified; signed only if a release key is configured (below)
adb install app/build/outputs/apk/debug/app-debug.apk
```

### Signing a release

The release build signs itself when it finds a properties file at `~/.config/sysora/keystore.properties`, or at the path in `SYSORA_KEYSTORE_PROPERTIES`. Without one, the APK is left unsigned. The file looks like this:

```properties
storeFile=/home/you/.config/sysora/release.jks
storePassword=...
keyAlias=sysora
keyPassword=...
```

Create a key once with `keytool -genkeypair -keystore release.jks -alias sysora -keyalg RSA -keysize 4096 -validity 10000`. Keep it out of the repo and back it up: every future update must be signed with the same key, or installed copies can't update. Official releases are signed locally, not in CI.

To publish: bump `versionCode` and `versionName` in `app/build.gradle.kts`, run `./gradlew testDebugUnitTest assembleRelease`, tag `vX.Y.Z`, and attach `app-release.apk` with its SHA-256 to a GitHub release.

### Trying Shizuku mode on an emulator

Google Play emulator images can't be rooted, but Shizuku runs fine over ADB:

```sh
adb install shizuku.apk   # from https://github.com/RikkaApps/Shizuku/releases
adb shell "$(adb shell pm path moe.shizuku.privileged.api | sed 's/package://;s#/base.apk##')/lib/x86_64/libshizuku.so"
```

Then open Sysora, go to Settings › Privileges and tap Authorize Shizuku. The Shizuku server stops when the emulator restarts; run the second command again. On a phone, start Shizuku from its app with wireless debugging instead.

Toolchain: AGP 9.5.3 (built-in Kotlin), Kotlin 2.5.0, KSP 2.3.15, Gradle 9.9.3, Compose BOM 2026.12.00 (Material 3 1.5.0), Room 2.8.5, Shizuku API 13.1.5, libsu 6.0.0. minSdk 31, targetSdk 37.

## Permissions

| Permission | Why |
|---|---|
| `QUERY_ALL_PACKAGES` | List installed apps in the app manager. |
| `PACKAGE_USAGE_STATS` | Per-app and per-category storage sizes. You grant it in Settings, or Sysora grants it through Shizuku when you ask. |
| `ACCESS_NETWORK_STATE` | Active network, DNS and link details. |
| `REQUEST_DELETE_PACKAGES` | Opens Android's own uninstall confirmation for user apps. |
| Shizuku provider | Standard Shizuku binder handshake. |

## Hardware compatibility

Detection is dynamic: cpufreq policies, `related_cpus`, available frequencies and governors, `cpu_capacity`, MIDR core names, thermal-zone names, block devices, ZRAM, PSI and TCP algorithms are all discovered at runtime. Nothing is keyed to a device model.

* **Google Tensor (Pixel 9 Pro XL):** 4+3+1 policies, Mali-G715 via `/sys/devices/platform/*.mali` (kHz units detected automatically), `BIG/MID/LITTLE/G3D` thermal zones, UFS `sd*` block devices. The detection test suite includes a Tensor G4 layout.
* **Snapdragon:** Adreno via KGSL devfreq; Oryon and Kryo core names.
* **MediaTek / Exynos:** Mali or Immortalis via kbase/devfreq, PowerVR via devfreq, `/sys/kernel/gpu`.
* **Custom AOSP ROMs and other kernels:** anything missing is hidden or marked unavailable.

Tested on the Android 16 x86_64 emulator in Standard and Shizuku mode, including disabling, background restriction, and uninstalling and restoring a system app through Shizuku. Root paths are covered by unit tests with mock backends; they have not yet been run on physical rooted hardware.

## Known limits

| Feature | Status and reason |
|---|---|
| CPU load in Standard mode | Unavailable: SELinux blocks `/proc/stat` for apps since Android 8. Shizuku or root restores it. |
| ZRAM `mm_stat`, PSI | Need root on most builds; the shell user is denied too. |
| Compilation status on Android 12–13 | Parsed from `dumpsys package dexopt`, which some OEM builds format differently. Android 14+ uses `pm art dump`. |
| Benchmark on emulators | Emulator scores swing with host load (5% between runs is normal). Run two or three times before and after a change. |
| Frame timing of other apps | Not accessible to apps. The benchmark measures Sysora's own frame pacing and says so. |
| Battery history | Recorded only while Sysora is open (no background service by design), so it has gaps. |
| Power HAL interference | Vendor power HALs (Pixel included) may rewrite cpufreq min/max at runtime. Sysora verifies immediately after writing but cannot pin values. |
| Apply at boot | Not implemented, on purpose: a reboot is the safety net. |
| Writes on SELinux-strict kernels | Some nodes are read-only even for root. The engine reports the verification failure and rolls back. |

## Decisions

* **One module, not 19.** The planned `core/*` and `features/*` trees are packages in `:app`. Separate Gradle modules would add build time and wiring without adding isolation this app needs. Split them if a second app ever shares `core`.
* **Manual DI** (`AppContainer`) instead of Hilt: one graph, around 40 lines.
* **No `CapabilityManager` class:** `PrivilegeState.has(capability)` plus `HardwareProfile` already answer "is this supported here?"
* **org.json** for profile export instead of kotlinx.serialization: it's built into Android.

## Contributing

1. Keep every displayed value real. If it can't be read, render it as unavailable.
2. New writable parameters go through `TunableCatalog` with a known value set and a test, never as free-form input.
3. Run `./gradlew testDebugUnitTest` before sending a change. Mock backends live only in `app/src/test`.
4. Kotlin style follows the existing code: small files, no speculative abstractions.

## License

Sysora is free software under the [GNU General Public License v3.0](LICENSE). Third-party libraries: AndroidX, Jetpack Compose and Kotlin (Apache 2.0), Shizuku API (MIT), libsu (Apache 2.0).
