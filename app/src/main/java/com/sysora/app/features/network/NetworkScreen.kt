package com.sysora.app.features.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Lan
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.sysora.app.AppContainer
import com.sysora.app.core.common.Format
import com.sysora.app.core.design.InfoRow
import com.sysora.app.core.design.LineGraph
import com.sysora.app.core.design.Metric
import com.sysora.app.core.design.PlanHost
import com.sysora.app.core.design.SectionCard
import com.sysora.app.core.design.SysoraScreen
import com.sysora.app.core.design.UnavailableNote
import com.sysora.app.core.design.containerViewModel
import com.sysora.app.core.design.systemViewModel
import com.sysora.app.core.design.tunableItems
import com.sysora.app.core.design.tunablesViewModel
import com.sysora.app.core.optimization.Category
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import java.net.NetworkInterface

data class ActiveNetwork(
    val transport: String, val iface: String?, val addresses: List<String>, val dns: List<String>, val privateDns: String?,
    val domains: String?, val metered: Boolean, val validated: Boolean, val downKbps: Int?, val upKbps: Int?, val mtu: Int?,
)

data class Iface(val name: String, val up: Boolean, val addresses: List<String>, val mtu: Int?, val rx: Long?, val tx: Long?)

data class NetworkUi(val active: ActiveNetwork?, val interfaces: List<Iface>, val tcpCurrent: String?, val tcpAvailable: List<String>)

class NetworkViewModel(c: AppContainer, context: Context) : ViewModel() {
    private val cm = context.getSystemService(ConnectivityManager::class.java)

    /** Polls connection details only while this screen is visible. */
    val ui = flow {
        while (true) {
            val hw = c.hardware.value
            val ifaces = runCatching { NetworkInterface.getNetworkInterfaces()?.toList().orEmpty() }.getOrDefault(emptyList())
            val stats = c.fs.read(ifaces.flatMap { listOf("/sys/class/net/${it.name}/statistics/rx_bytes", "/sys/class/net/${it.name}/statistics/tx_bytes") } + TCP_CC)
            emit(NetworkUi(
                active = active(),
                interfaces = ifaces.map { i ->
                    Iface(i.name, runCatching { i.isUp }.getOrDefault(false), i.interfaceAddresses.mapNotNull { a -> a.address?.hostAddress?.substringBefore('%')?.let { "$it/${a.networkPrefixLength}" } },
                        runCatching { i.mtu }.getOrNull(), stats["/sys/class/net/${i.name}/statistics/rx_bytes"]?.toLongOrNull(), stats["/sys/class/net/${i.name}/statistics/tx_bytes"]?.toLongOrNull())
                }.sortedWith(compareByDescending<Iface> { it.up }.thenBy { it.name }),
                tcpCurrent = stats[TCP_CC],
                tcpAvailable = hw?.tcpCongestionAvailable.orEmpty(),
            ))
            delay(3_000)
        }
    }.flowOn(Dispatchers.IO).stateIn(viewModelScope, SharingStarted.WhileSubscribed(3_000), null)

    private fun active(): ActiveNetwork? {
        val n = cm.activeNetwork ?: return null
        val caps = cm.getNetworkCapabilities(n)
        val lp = cm.getLinkProperties(n)
        val transport = when {
            caps == null -> "Unknown"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Mobile data"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "VPN"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_BLUETOOTH) -> "Bluetooth"
            else -> "Other"
        }
        return ActiveNetwork(
            transport = transport,
            iface = lp?.interfaceName,
            addresses = lp?.linkAddresses?.map { it.toString() }.orEmpty(),
            dns = lp?.dnsServers?.mapNotNull { it.hostAddress }.orEmpty(),
            privateDns = if (lp?.isPrivateDnsActive == true) lp.privateDnsServerName ?: "Automatic" else null,
            domains = lp?.domains,
            metered = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) == false,
            validated = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true,
            downKbps = caps?.linkDownstreamBandwidthKbps?.takeIf { it > 0 },
            upKbps = caps?.linkUpstreamBandwidthKbps?.takeIf { it > 0 },
            mtu = lp?.mtu?.takeIf { it > 0 },
        )
    }

    companion object { const val TCP_CC = "/proc/sys/net/ipv4/tcp_congestion_control" }
}

@Composable
fun NetworkScreen() {
    val sys = systemViewModel()
    val tvm = tunablesViewModel(Category.NETWORK)
    val context = LocalContext.current
    val vm = containerViewModel { NetworkViewModel(it, context.applicationContext) }
    val state by sys.monitor.collectAsStateWithLifecycle()
    val settings by sys.settings.collectAsStateWithLifecycle()
    val ui by vm.ui.collectAsStateWithLifecycle()
    val tunables by tvm.items.collectAsStateWithLifecycle()
    val s = state?.snapshot
    PlanHost(tvm.runner)

    SysoraScreen("Network") {
        item {
            SectionCard("Throughput", icon = Icons.Rounded.SwapVert) {
                Row {
                    Metric("Download", Format.rate(s?.netRxBps), Modifier.weight(1f), emphasis = true)
                    Metric("Upload", Format.rate(s?.netTxBps), Modifier.weight(1f), emphasis = true)
                }
                LineGraph(state?.history?.get("rx").orEmpty(), secondary = state?.history?.get("tx").orEmpty(), height = androidx.compose.ui.unit.Dp(96f), description = "Download and upload history")
                InfoRow("Received since boot", s?.netRxTotal?.let { Format.bytes(it) })
                InfoRow("Sent since boot", s?.netTxTotal?.let { Format.bytes(it) })
            }
        }
        item {
            SectionCard("Connection", icon = Icons.Rounded.Dns) {
                val a = ui?.active
                if (a == null) { UnavailableNote("No active network."); return@SectionCard }
                InfoRow("Type", a.transport)
                InfoRow("Interface", a.iface)
                InfoRow("Internet validated", if (a.validated) "Yes" else "No")
                InfoRow("Metered", if (a.metered) "Yes" else "No")
                InfoRow("Addresses", a.addresses.joinToString("\n").ifBlank { null }, mono = true)
                InfoRow("DNS servers", a.dns.joinToString("\n").ifBlank { null }, mono = true)
                InfoRow("Private DNS", a.privateDns ?: "Off")
                InfoRow("Search domains", a.domains)
                InfoRow("MTU", a.mtu?.toString())
                InfoRow("Link bandwidth (estimated by Android)", if (a.downKbps != null) "↓ ${a.downKbps / 1000} Mbps · ↑ ${(a.upKbps ?: 0) / 1000} Mbps" else null)
                InfoRow("TCP congestion control", ui?.tcpCurrent)
                InfoRow("Available algorithms", ui?.tcpAvailable?.joinToString()?.ifBlank { null })
            }
        }
        item { SectionCard("Interfaces", icon = Icons.Rounded.Lan, expandable = true, initiallyExpanded = false) {
            ui?.interfaces?.forEach { i ->
                InfoRow(i.name + if (i.up) "" else " (down)",
                    listOfNotNull(i.addresses.joinToString("\n").ifBlank { null }, i.mtu?.let { "MTU $it" },
                        if (i.rx != null) "↓ ${Format.bytes(i.rx)} ↑ ${Format.bytes(i.tx)}" else null).joinToString("\n").ifBlank { "No address" }, mono = true)
            }
        } }
        tunableItems(tunables, tvm, settings.advancedMode, "No TCP parameters are readable at this privilege level.")
    }
}
