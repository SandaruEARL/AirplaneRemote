package com.earlixlabs.airplanectl.ui

import com.earlixlabs.airplanectl.control.Control
import com.earlixlabs.airplanectl.data.DeviceRepository
import com.earlixlabs.airplanectl.data.LockType
import com.earlixlabs.airplanectl.data.SettingsRepository

import android.app.Application
import android.os.Handler
import android.os.Looper
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData

enum class Link { STOPPED, ONLINE, WAITING }

data class UiState(
    val link: Link, val port: Int, val radios: Map<Control.Kind, Boolean>,
    val accessibility: Boolean, val root: Boolean, val addresses: String,
    val theme: Int, val pairSecondsLeft: Int, val justPaired: Boolean, val job: String
)

class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val settings = SettingsRepository(app)
    private val device = DeviceRepository(app)
    private val _state = MutableLiveData<UiState>()
    val state: LiveData<UiState> = _state

    val token get() = settings.token
    val port get() = settings.port
    val lockType get() = settings.lockType
    val lockSecret get() = settings.lockSecret
    fun saveLock(type: LockType, secret: String) = settings.saveLock(type, secret)
    val theme get() = settings.theme

    private val handler = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() { refresh(); handler.postDelayed(this, 1000) }
    }

    fun startUpdates() { handler.removeCallbacks(tick); handler.post(tick) }
    fun stopUpdates() = handler.removeCallbacks(tick)
    override fun onCleared() = stopUpdates()

    /** Returns false if the port text is invalid. */
    fun toggleServer(portText: String): Boolean {
        if (device.running) device.stopServer() else if (!start(portText)) return false
        refresh()
        return true
    }

    fun pair(portText: String): Boolean {
        if (!device.running && !start(portText)) return false
        device.openPairing()
        refresh()
        return true
    }

    fun cycleTheme() { settings.theme = (settings.theme + 1) % 3; refresh() }

    private fun start(portText: String): Boolean {
        val p = portText.toIntOrNull()
        if (p == null || p !in 1024..65535) return false
        settings.port = p
        device.startServer()
        return true
    }

    private fun refresh() {
        val now = System.currentTimeMillis()
        _state.value = UiState(
            link = when {
                !device.running -> Link.STOPPED
                device.relayConnected -> Link.ONLINE
                else -> Link.WAITING
            },
            port = settings.port, radios = device.radios(),
            accessibility = device.accessibilityOn(), root = device.hasRoot,
            addresses = device.addresses(), theme = settings.theme,
            pairSecondsLeft = ((device.pairUntil - now) / 1000).toInt(),
            justPaired = now - device.pairedAt < 8000, job = device.job
        )
    }
}
