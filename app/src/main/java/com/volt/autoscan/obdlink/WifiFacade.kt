package com.volt.autoscan.obdlink

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Network
import com.volt.autoscan.obd.AdapterTarget
import com.volt.autoscan.obd.ConnectionStage
import com.volt.autoscan.obd.ObdError
import com.volt.autoscan.obd.ObdErrorType
import com.volt.autoscan.obd.ObdException
import com.volt.autoscan.obd.ObdTransport
import com.volt.autoscan.obd.TcpObdTransport
import com.volt.autoscan.obd.WifiEndpoint
import java.io.IOException
import java.net.Socket

/**
 * Wi-Fi TCP adapter transport factory. Sockets are bound per-socket to the available Wi-Fi
 * network when the system default network is not already Wi-Fi, so a Wi-Fi ELM327 adapter with no
 * internet access still works. No process-wide routing is modified and nothing needs restoring.
 * UDP is not implemented.
 */
class WifiFacade(context: Context) {
    private val appContext = context.applicationContext
    private val connectivityManager = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager

    fun transportFor(target: AdapterTarget.WifiTcp): ObdTransport {
        if (!WifiEndpoint.isAllowedLocalHost(target.host)) {
            throw ObdException(
                ObdError(
                    ObdErrorType.UNSUPPORTED_ADAPTER,
                    "Refusing non-local Wi-Fi address '${target.host}': only private/loopback/link-local numeric IPs are allowed",
                    stage = ConnectionStage.TRANSPORT_CONNECTING,
                    recovery = "Use the adapter's local Wi-Fi IP address such as 192.168.0.10; public hosts and hostnames are not contacted.",
                )
            )
        }
        if (target.port !in 1..65535) {
            throw ObdException(
                ObdError(
                    ObdErrorType.CONNECTION_FAILED,
                    "Invalid Wi-Fi adapter port ${target.port}",
                    stage = ConnectionStage.TRANSPORT_CONNECTING,
                    recovery = "Use the port shown by the adapter documentation (commonly 35000).",
                )
            )
        }
        if (target.connectTimeoutMs !in WifiEndpoint.MIN_TIMEOUT_MS..WifiEndpoint.MAX_TIMEOUT_MS) {
            throw ObdException(
                ObdError(
                    ObdErrorType.CONNECTION_FAILED,
                    "Invalid Wi-Fi connect timeout ${target.connectTimeoutMs} ms",
                    stage = ConnectionStage.TRANSPORT_CONNECTING,
                    recovery = "Use a connect timeout between ${WifiEndpoint.MIN_TIMEOUT_MS} and ${WifiEndpoint.MAX_TIMEOUT_MS} ms.",
                )
            )
        }
        val timeout = target.connectTimeoutMs
        return TcpObdTransport(
            host = target.host,
            port = target.port,
            connectTimeoutMs = timeout,
            configureSocket = { socket -> bindSocketToWifi(socket) },
        )
    }

    /**
     * Binds only this socket to the Wi-Fi network when Wi-Fi is not already the default route.
     * If binding is unnecessary or no Wi-Fi network is reported, the default route is used.
     */
    private fun bindSocketToWifi(socket: Socket) {
        val cm = connectivityManager ?: return
        val active: Network? = runCatching { cm.activeNetwork }.getOrNull()
        if (active != null && hasWifiTransport(cm, active)) return
        // Only bind when exactly one Wi-Fi transport network is present. If several candidate
        // networks exist, guessing could send adapter traffic to the wrong network; fall back to
        // the default route instead of picking arbitrarily.
        val matches = runCatching {
            cm.allNetworks.filter { it != null && it != active && hasWifiTransport(cm, it) }
        }.getOrNull().orEmpty()
        val wifiNetwork = matches.singleOrNull() ?: return
        try {
            wifiNetwork.bindSocket(socket)
        } catch (e: IOException) {
            throw IOException(
                "Could not bind the socket to the Wi-Fi network (${e.message ?: "error"}). " +
                    "Connect this device to the adapter's Wi-Fi network and retry.",
                e,
            )
        } catch (e: SecurityException) {
            throw IOException("Network permission denied while binding the socket to Wi-Fi", e)
        }
    }

    private fun hasWifiTransport(cm: ConnectivityManager, network: Network): Boolean = runCatching {
        val caps = cm.getNetworkCapabilities(network) ?: return@runCatching false
        caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
            !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
    }.getOrDefault(false)
}
