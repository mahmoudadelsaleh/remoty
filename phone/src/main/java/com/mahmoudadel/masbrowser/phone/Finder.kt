package com.mahmoudadel.masbrowser.phone

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.URL
import java.util.concurrent.Executors

/** Finds the TV: an mDNS browse first, then a /24 sweep on the control port as a fallback. */
object Finder {

    fun browse(context: Context, onFound: (String, Int) -> Unit) {
        val manager = context.getSystemService(NsdManager::class.java) ?: return
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) {}
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {}
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
            override fun onDiscoveryStopped(serviceType: String) {}
            override fun onServiceLost(serviceInfo: NsdServiceInfo) {}

            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                try {
                    manager.resolveService(serviceInfo, object : NsdManager.ResolveListener {
                        override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}
                        override fun onServiceResolved(resolved: NsdServiceInfo) {
                            val host = resolved.host?.hostAddress ?: return
                            onFound(host, resolved.port)
                        }
                    })
                } catch (t: Throwable) {
                }
            }
        }
        try {
            manager.discoverServices(Wire.SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
        } catch (t: Throwable) {
        }
    }

    fun sweep(onFound: (String, Int) -> Unit) {
        val prefix = localPrefix() ?: return
        val pool = Executors.newFixedThreadPool(24)
        for (i in 2..254) {
            val host = prefix + i
            pool.execute {
                if (ping(host)) onFound(host, Wire.CONTROL_PORT)
            }
        }
        pool.shutdown()
    }

    private fun ping(host: String): Boolean {
        val connection = try {
            URL("http://" + host + ":" + Wire.CONTROL_PORT + "/ping").openConnection() as HttpURLConnection
        } catch (t: Throwable) {
            return false
        }
        return try {
            connection.requestMethod = "GET"
            connection.connectTimeout = 600
            connection.readTimeout = 600
            connection.responseCode == 200
        } catch (t: Throwable) {
            false
        } finally {
            connection.disconnect()
        }
    }

    private fun localPrefix(): String? {
        try {
            val interfaces = NetworkInterface.getNetworkInterfaces()
            while (interfaces.hasMoreElements()) {
                val network = interfaces.nextElement()
                if (!network.isUp || network.isLoopback) continue
                val addresses = network.inetAddresses
                while (addresses.hasMoreElements()) {
                    val address = addresses.nextElement()
                    if (address is Inet4Address && address.isSiteLocalAddress) {
                        val parts = address.hostAddress?.split(".") ?: continue
                        if (parts.size == 4) return parts[0] + "." + parts[1] + "." + parts[2] + "."
                    }
                }
            }
        } catch (t: Throwable) {
        }
        return null
    }
}
