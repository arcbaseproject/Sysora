package com.sysora.app.core

import com.sysora.app.core.hardware.GpuFamily
import com.sysora.app.core.hardware.HardwareDetector
import com.sysora.app.core.hardware.Platform
import com.sysora.app.core.hardware.SystemProps
import com.sysora.app.core.optimization.Category
import com.sysora.app.core.optimization.Role
import com.sysora.app.core.optimization.TunableCatalog
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HardwareDetectorTest {
    private val tensorProps = SystemProps("Google", "Tensor G4", "zumapro", listOf("arm64-v8a"), "6.1.99-android14-11-g0", "#1 SMP PREEMPT", "aarch64")
    private val cpu = "/sys/devices/system/cpu"

    /** A Tensor-like 4+3+1 layout with a Mali GPU on the platform bus. */
    private fun tensorFiles(): FakeFileSource {
        val f = mutableMapOf(
            "$cpu/possible" to "0-7",
            "/proc/cpuinfo" to (0..7).joinToString("\n\n") { i ->
                val part = when (i) { in 0..3 -> "0xd80"; in 4..6 -> "0xd81"; else -> "0xd82" }
                "processor\t: $i\nCPU implementer\t: 0x41\nCPU part\t: $part"
            },
            "/proc/sys/vm/swappiness" to "100",
            "/proc/sys/vm/page-cluster" to "0",
            "/proc/pressure/memory" to "some avg10=0.00 avg60=0.00 avg300=0.00 total=0",
            "/proc/sys/net/ipv4/tcp_available_congestion_control" to "reno cubic bbr",
            "/proc/sys/net/ipv4/tcp_congestion_control" to "cubic",
            "/sys/devices/platform/1f000000.mali/gpuinfo" to "Mali-G715 7 cores r0p1 0x0",
            "/sys/devices/platform/1f000000.mali/cur_freq" to "150000",
            "/sys/devices/platform/1f000000.mali/available_frequencies" to "150000 302000 470000 940000",
            "/sys/devices/platform/1f000000.mali/scaling_max_freq" to "940000",
            "/sys/devices/platform/1f000000.mali/scaling_min_freq" to "150000",
            "/sys/class/thermal/thermal_zone0/type" to "BIG",
            "/sys/class/thermal/thermal_zone1/type" to "G3D",
            "/sys/block/sda/queue/scheduler" to "[mq-deadline] kyber none",
            "/sys/block/sda/queue/read_ahead_kb" to "128",
            "/sys/block/sda/size" to "2000000",
        )
        listOf(
            Triple("policy0", "0 1 2 3", "324000 610000 820000 1950000"),
            Triple("policy4", "4 5 6", "402000 1000000 2600000"),
            Triple("policy7", "7", "500000 3100000"),
        ).forEach { (p, cpus, freqs) ->
            val v = cpus to freqs
            f["$cpu/cpufreq/$p/related_cpus"] = cpus
            f["$cpu/cpufreq/$p/scaling_available_frequencies"] = v.second
            f["$cpu/cpufreq/$p/scaling_available_governors"] = "sched_pixel schedutil performance"
            f["$cpu/cpufreq/$p/cpuinfo_min_freq"] = v.second.split(' ').first()
            f["$cpu/cpufreq/$p/cpuinfo_max_freq"] = v.second.split(' ').last()
        }
        val dirs = mapOf(
            "$cpu/cpufreq" to listOf("policy0", "policy4", "policy7", "ondemand"),
            "/sys/devices/platform" to listOf("1f000000.mali", "foo.uart"),
            "/sys/class/thermal" to listOf("thermal_zone0", "thermal_zone1", "cooling_device0"),
            "/sys/block" to listOf("sda", "loop0", "zram0", "dm-5"),
        )
        return FakeFileSource(f, dirs)
    }

    @Test fun detectsTensorTopologyDynamically() = runTest {
        val hw = HardwareDetector(tensorFiles()) { tensorProps }.detect()
        assertEquals(Platform.TENSOR, hw.cpu.platform)
        assertEquals(8, hw.cpu.coreCount)
        assertEquals(listOf(listOf(0, 1, 2, 3), listOf(4, 5, 6), listOf(7)), hw.cpu.policies.map { it.cpus })
        assertEquals(listOf("Cortex-A520", "Cortex-A720", "Cortex-X4"), hw.cpu.policies.map { it.coreName })
        assertEquals(3_100_000L, hw.cpu.policies.last().hwMaxKHz)
        assertEquals(GpuFamily.MALI, hw.gpu!!.family)
        assertEquals("Mali-G715", hw.gpu!!.name)
        assertEquals(1000L, hw.gpu!!.unitHz)
        assertEquals("BIG", hw.cpuThermal!!.type)
        assertEquals("G3D", hw.gpuThermal!!.type)
        assertEquals(listOf("sda"), hw.blockDevices.map { it.name })
        assertEquals(listOf("zram0"), hw.zramDevices)
        assertEquals(200, hw.swappinessMax)
        assertTrue(hw.hasPsi)
    }

    @Test fun catalogOnlyContainsPresentParameters() = runTest {
        val fs = tensorFiles()
        val hw = HardwareDetector(fs) { tensorProps }.detect()
        val t = TunableCatalog.build(hw, fs)
        assertEquals(3, t.count { it.role == Role.CPU_MAX })
        assertEquals(1, t.count { it.role == Role.GPU_MAX })
        assertTrue(t.any { it.key == "file:/proc/sys/vm/swappiness" })
        assertTrue(t.none { it.key == "file:/proc/sys/vm/dirty_ratio" }) // not present in the fake
        assertTrue(t.single { it.key.endsWith("tcp_congestion_control") }.category == Category.NETWORK)
    }

    @Test fun unsupportedDeviceDegradesToEmpty() = runTest {
        val props = tensorProps.copy(socManufacturer = "", socModel = "", hardware = "ranchu", unameRelease = "5.4.0")
        val hw = HardwareDetector(FakeFileSource(emptyMap())) { props }.detect()
        assertTrue(hw.cpu.policies.isEmpty())
        assertNull(hw.gpu)
        assertNull(hw.cpuThermal)
        assertTrue(hw.blockDevices.isEmpty())
        assertEquals(100, hw.swappinessMax)
        assertTrue(hw.cpu.coreCount > 0) // falls back to the runtime's processor count
        val t = TunableCatalog.build(hw, FakeFileSource(emptyMap()))
        assertTrue(t.none { it.key.startsWith("file:") })
    }

    @Test fun detectsAdreno() = runTest {
        val base = "/sys/class/kgsl/kgsl-3d0"
        val fs = FakeFileSource(mapOf(
            "$base/gpu_model" to "Adreno750v2", "$base/gpu_busy_percentage" to "12 %",
            "$base/devfreq/cur_freq" to "231000000", "$base/devfreq/available_frequencies" to "903000000 231000000 500000000",
            "$base/devfreq/governor" to "msm-adreno-tz", "$base/devfreq/available_governors" to "msm-adreno-tz performance powersave",
            "$base/devfreq/min_freq" to "231000000", "$base/devfreq/max_freq" to "903000000",
        ))
        val gpu = HardwareDetector(fs) { tensorProps }.detect().gpu!!
        assertEquals(GpuFamily.ADRENO, gpu.family)
        assertEquals(listOf(231000000L, 500000000L, 903000000L), gpu.availableFreqs)
        assertEquals(1L, gpu.unitHz)
        assertEquals(3, gpu.availableGovernors.size)
    }
}
