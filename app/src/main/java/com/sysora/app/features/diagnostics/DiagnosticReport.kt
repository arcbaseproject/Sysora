package com.sysora.app.features.diagnostics

import android.os.Build
import com.sysora.app.AppContainer
import com.sysora.app.BuildConfig
import kotlinx.coroutines.flow.first
import org.json.JSONArray
import org.json.JSONObject

/** Plain JSON report of device, hardware, live readings, changes and benchmarks. Contains no personal data. */
object DiagnosticReport {
    suspend fun build(c: AppContainer): String {
        val hw = c.hardware.value
        val s = c.monitor.state.value?.snapshot
        val o = JSONObject()
            .put("generator", "Sysora ${BuildConfig.VERSION_NAME}")
            .put("generatedAt", System.currentTimeMillis())
            .put("device", JSONObject().put("manufacturer", Build.MANUFACTURER).put("model", Build.MODEL).put("device", Build.DEVICE)
                .put("android", Build.VERSION.RELEASE).put("sdk", Build.VERSION.SDK_INT).put("securityPatch", Build.VERSION.SECURITY_PATCH)
                .put("soc", "${Build.SOC_MANUFACTURER} ${Build.SOC_MODEL}"))
            .put("privileges", c.privileges.state.value.modeLabel)
        hw?.let { h ->
            o.put("kernel", JSONObject().put("release", h.kernel.release).put("version", h.kernel.version).put("machine", h.kernel.machine))
            o.put("cpu", JSONObject().put("platform", h.cpu.platform.label).put("cores", h.cpu.coreCount).put("clusters", JSONArray(h.cpu.policies.map {
                JSONObject().put("policy", it.name).put("cpus", JSONArray(it.cpus)).put("core", it.coreName).put("minKHz", it.hwMinKHz).put("maxKHz", it.hwMaxKHz).put("governors", JSONArray(it.governors))
            })))
            o.put("gpu", h.gpu?.let { JSONObject().put("name", it.name).put("family", it.family.label).put("adapter", it.adapter) } ?: JSONObject.NULL)
            o.put("thermalZones", JSONArray(h.thermalZones.map { it.type }))
            o.put("blockDevices", JSONArray(h.blockDevices.map { it.name }))
        }
        s?.let {
            o.put("snapshot", JSONObject().put("cpuUsage", it.cpuUsage).put("gpuUtil", it.gpuUtil).put("memTotal", it.memory?.total).put("memAvailable", it.memory?.available)
                .put("swapUsed", it.memory?.swapUsed).put("batteryLevel", it.battery?.level).put("batteryTempC", it.battery?.temperatureC)
                .put("cpuTempC", it.cpuTempC).put("thermalStatus", it.thermalStatus).put("uptimeMs", it.uptimeMs))
        }
        o.put("activeChanges", JSONArray(c.backups.all().map { JSONObject().put("key", it.key).put("original", it.value) }))
        o.put("operations", JSONArray(c.db.operations().observe().first().take(100).map {
            JSONObject().put("time", it.timestamp).put("kind", it.kind).put("key", it.key).put("old", it.oldValue).put("new", it.newValue).put("success", it.success).put("message", it.message)
        }))
        o.put("benchmarks", JSONArray(c.db.benchmarks().observe().first().take(10).map {
            JSONObject().put("time", it.timestamp).put("cpuSingle", it.cpuSingle).put("cpuMulti", it.cpuMulti).put("memoryGbps", it.memoryGbps)
                .put("latencyAvgMs", it.latencyAvgMs).put("latencyP95Ms", it.latencyP95Ms).put("frameP95Ms", it.frameP95Ms).put("jankPercent", it.jankPercent)
                .put("activeChanges", it.appliedChanges)
        }))
        return o.toString(2)
    }
}
