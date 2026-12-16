package com.earlixlabs.airplanectl.data

import com.earlixlabs.airplanectl.control.Control
import com.earlixlabs.airplanectl.network.Relay
import com.earlixlabs.airplanectl.service.ControlService

import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.util.Log
import java.net.Inet4Address
import java.net.NetworkInterface

/** Saved settings. Prefs stays the storage, so existing values survive the update. */
class SettingsRepository(private val app: Context) {
    val token: String get() = Prefs.token(app)
    val lockType get() = LockStore.type(app)
    val lockSecret get() = LockStore.secret(app)
    fun saveLock(type: LockType, secret: String) = LockStore.save(app, type, secret)
    var port: Int
        get() = Prefs.port(app)
        set(v) { Prefs.setPort(app, v) }
    var theme: Int
        get() = Prefs.theme(app)
        set(v) { Prefs.setTheme(app, v) }
}

/** Everything about the phone and the running service that the screen needs. */
class DeviceRepository(private val app: Context) {
    val running get() = ControlService.running
    val relayConnected get() = Relay.connected
    val hasRoot get() = Control.hasRoot
    val job get() = Control.lastJob.trim()
    val pairUntil get() = ControlService.pairUntil
    val pairedAt get() = ControlService.pairedAt

    fun radios(): Map<Control.Kind, Boolean> = Control.Kind.values().associateWith { Control.state(app, it) }

    fun accessibilityOn(): Boolean =
        (Settings.Secure.getString(app.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: "")
            .contains(app.packageName)

    fun addresses(): String = try {
        NetworkInterface.getNetworkInterfaces().toList()
            .flatMap { n -> n.inetAddresses.toList().filter { !it.isLoopbackAddress && it is Inet4Address }
                .map { "${n.name}  ${it.hostAddress}" } }
            .joinToString("\n")
    } catch (e: Exception) { Log.w("DeviceRepository", "addresses", e); "" }

    fun startServer() {
        Log.i("DeviceRepository", "start server")
        app.startForegroundService(Intent(app, ControlService::class.java))
    }

    fun stopServer() {
        Log.i("DeviceRepository", "stop server")
        app.stopService(Intent(app, ControlService::class.java))
    }

    fun openPairing() {
        Log.i("DeviceRepository", "pairing open for 120 s")
        ControlService.pairUntil = System.currentTimeMillis() + 120_000
    }
}
