package dev.shulhi.rex

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.RouteInfo
import android.os.Build
import androidx.annotation.RequiresApi
import kotlinx.coroutines.flow.MutableStateFlow
import java.net.Inet4Address
import java.net.InetAddress
import java.net.URI
import java.net.UnknownHostException

internal typealias LocalNetworkRequest = (onGranted: ()->Unit,onDenied: ()->Unit)->Unit

internal object LocalNetworkPermission {
    const val NAME=Manifest.permission.ACCESS_LOCAL_NETWORK
    val granted=MutableStateFlow(false)

    fun available(context: Context): Boolean = Build.VERSION.SDK_INT<37 ||
        context.checkSelfPermission(NAME)==PackageManager.PERMISSION_GRANTED

    fun refresh(context: Context) {granted.value=available(context)}
}

@RequiresApi(37)
internal fun isLocalNetworkServer(context: Context,endpoint: String): Boolean {
    val host=URI(endpoint).host?.removeSuffix(".") ?: return false
    if(host.endsWith(".local",ignoreCase=true)) return true

    val manager=context.getSystemService(ConnectivityManager::class.java)
    val network=manager.activeNetwork ?: return false
    val capabilities=manager.getNetworkCapabilities(network) ?: return false
    val vpn=capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
    val defaultRoutes=manager.getLinkProperties(network)?.routes.orEmpty()
    val lanRoutes=if(vpn) {
        // A split VPN may leave some destinations on Wi-Fi or Ethernet.
        @Suppress("DEPRECATION")
        manager.allNetworks.filter {manager.getNetworkCapabilities(it)?.usesLan()==true}
            .flatMap {manager.getLinkProperties(it)?.routes.orEmpty()}
    } else {
        if(!capabilities.usesLan()) return false
        defaultRoutes
    }
    if(lanRoutes.isEmpty()) return false

    val addresses=try {InetAddress.getAllByName(host)} catch(_: UnknownHostException) {return false}
    return addresses.isNotEmpty() && addresses.all {address->
        val vpnRoute=if(vpn) defaultRoutes.filter {it.destination.contains(address)}
            .maxByOrNull {it.destination.prefixLength} else null
        vpnRoute?.type!=RouteInfo.RTN_UNICAST && isLocalNetworkAddress(address,lanRoutes)
    }
}

private fun NetworkCapabilities.usesLan() = !hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
    (hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))

@RequiresApi(29)
private fun isLocalNetworkAddress(address: InetAddress,lanRoutes: List<RouteInfo>): Boolean {
    if(address.isLoopbackAddress || address.isAnyLocalAddress) return false
    if(address.isLinkLocalAddress || address.isSiteLocalAddress || address.isMulticastAddress) return true
    val bytes=address.address
    if(address is Inet4Address) {
        val second=bytes[1].toInt() and 0xff
        return (bytes[0].toInt()==100 && second in 64..127) || bytes.all {it.toInt()==-1}
    }
    return (bytes[0].toInt() and 0xfe)==0xfc || lanRoutes.any {route->
        !route.hasGateway() && route.destination.prefixLength>0 && route.destination.contains(address)
    }
}
