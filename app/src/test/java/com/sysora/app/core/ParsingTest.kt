package com.sysora.app.core

import com.sysora.app.core.hardware.GpuUtil
import com.sysora.app.core.hardware.Parsing
import com.sysora.app.core.hardware.Platform
import com.sysora.app.core.hardware.UtilFormat
import com.sysora.app.core.monitoring.CpuTimes
import com.sysora.app.core.monitoring.History
import com.sysora.app.core.monitoring.ProcParsers
import com.sysora.app.core.privileges.RootBackend
import com.sysora.app.core.optimization.SystemTargetAccess as StubSystemTargetAccess
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ParsingTest {
    @Test fun cpuList() {
        assertEquals(listOf(0, 1, 2, 3, 6), Parsing.cpuList("0-3,6"))
        assertEquals(listOf(4, 5, 6), Parsing.cpuList("4 5 6"))
        assertEquals(emptyList<Int>(), Parsing.cpuList(null))
    }

    @Test fun bracketedSelection() {
        assertEquals("mq-deadline", Parsing.selected("[mq-deadline] kyber none"))
        assertEquals(listOf("mq-deadline", "kyber", "none"), Parsing.options("[mq-deadline] kyber none"))
        assertEquals("schedutil", Parsing.selected(" schedutil\n"))
    }

    @Test fun thermalUnits() {
        assertEquals(41.5f, Parsing.thermalCelsius("41500")!!, 0.01f)
        assertEquals(41.5f, Parsing.thermalCelsius("415")!!, 0.01f)
        assertEquals(41f, Parsing.thermalCelsius("41")!!, 0.01f)
        assertNull(Parsing.thermalCelsius("-273000"))
        assertNull(Parsing.thermalCelsius("garbage"))
    }

    @Test fun gpuUnits() {
        assertEquals(1L, Parsing.gpuUnitHz(940_000_000))
        assertEquals(1000L, Parsing.gpuUnitHz(940_000))
        assertEquals(1_000_000L, Parsing.gpuUnitHz(940))
    }

    @Test fun gpuUtilFormats() {
        assertEquals(35f, GpuUtil.parse("35 %", UtilFormat.PERCENT))
        assertEquals(50f, GpuUtil.parse("500 1000", UtilFormat.BUSY_TOTAL))
        assertEquals(42f, GpuUtil.parse("42@585000000Hz", UtilFormat.LOAD_AT))
        assertNull(GpuUtil.parse(null, UtilFormat.PERCENT))
    }

    @Test fun platformDetection() {
        assertEquals(Platform.TENSOR, Parsing.platform("Google", "Tensor G4", "zumapro"))
        assertEquals(Platform.SNAPDRAGON, Parsing.platform("QTI", "SM8650", "qcom"))
        assertEquals(Platform.MEDIATEK, Parsing.platform("Mediatek", "MT6989", "mt6989"))
        assertEquals(Platform.EXYNOS, Parsing.platform("Samsung", "s5e9945", "s5e9945"))
        assertEquals(Platform.OTHER, Parsing.platform("", "", "ranchu"))
    }

    @Test fun coreNames() {
        assertEquals("Cortex-X4", Parsing.coreName("0x41", "0xd82"))
        assertEquals("Qualcomm Oryon", Parsing.coreName("0x51", "0x001"))
        assertNull(Parsing.coreName("0x41", null))
    }

    @Test fun procStatUsage() {
        val a = ProcParsers.procStat("cpu  100 0 100 800 0 0 0 0 0 0\ncpu0 50 0 50 400 0 0 0 0 0 0")
        val b = ProcParsers.procStat("cpu  150 0 150 900 0 0 0 0 0 0\ncpu0 50 0 50 500 0 0 0 0 0 0")
        assertEquals(50f, ProcParsers.usage(a["cpu"], b["cpu"])!!, 0.01f)
        assertEquals(0f, ProcParsers.usage(a["cpu0"], b["cpu0"])!!, 0.01f)
        assertNull(ProcParsers.usage(null, b["cpu"]))
        assertNull(ProcParsers.usage(CpuTimes(10, 5), CpuTimes(10, 5)))
    }

    @Test fun memInfo() {
        val m = ProcParsers.memInfo("MemTotal:       12000000 kB\nMemAvailable:    6000000 kB\nHugePages_Total:       0")
        assertEquals(12000000L * 1024, m["MemTotal"])
        assertEquals(0L, m["HugePages_Total"])
    }

    @Test fun zramAndPsi() {
        assertEquals(Triple(400L, 100L, 120L), ProcParsers.zramMmStat("400 100 120 0 130 5 0 0"))
        val psi = ProcParsers.psi("some avg10=1.50 avg60=0.20 avg300=0.10 total=123\nfull avg10=0.25 avg60=0.00 avg300=0.00 total=4")
        assertEquals(1.5f, psi!!.first!!, 0.001f)
        assertEquals(0.25f, psi.second!!, 0.001f)
        assertEquals(10L to 20L, ProcParsers.blockStat("1 2 10 4 5 6 20 8 9 10 11"))
    }

    @Test fun rootBatchParsing() {
        val m = RootBackend.MARK_BEGIN; val e = RootBackend.MARK_END
        val out = "${m}/a\nhello\n\n${e}0\n${m}/b\n\n${e}1\n${m}/c\nline1\nline2\n${e}0"
        val r = RootBackend.parseBatch(out)
        assertEquals("hello", r["/a"])
        assertNull(r["/b"])
        assertEquals("line1\nline2", r["/c"])
    }

    @Test fun appOpParsing() {
        assertEquals("ignore", StubSystemTargetAccess.parseAppOp("RUN_ANY_IN_BACKGROUND: ignore; time=+1d2h"))
        assertEquals("allow", StubSystemTargetAccess.parseAppOp("Uid mode: x\nRUN_ANY_IN_BACKGROUND: allow"))
        assertEquals("default", StubSystemTargetAccess.parseAppOp("No operations."))
    }

    @Test fun historyIsCapped() {
        var h = History()
        repeat(100) { h = h.plus(mapOf("cpu" to it.toFloat(), "gpu" to null)) }
        assertEquals(60, h["cpu"].size)
        assertEquals(99f, h["cpu"].last())
        assertEquals(0, h["gpu"].size)
    }
}
