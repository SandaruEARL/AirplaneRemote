package com.earlixlabs.airplanectl.control

import com.earlixlabs.airplanectl.ToggleAccessibility

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.PowerManager
import android.provider.Settings
import android.telephony.TelephonyManager
import java.net.Inet4Address
import java.net.NetworkInterface
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

object Control {
    enum class Kind { AIRPLANE, DATA, HOTSPOT, WIFI, BLUETOOTH }

    private val lock = Any()

    @Volatile var lastJob: String = "idle"
    @Volatile var rotating = false

    fun startJob() { lastJob = "" }

    fun log(s: String) {
        val t = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        android.util.Log.i("AR", s)
        lastJob = "$t  $s\n" + lastJob.take(3000)
    }

    // ---------- root ----------
    @Volatile private var rootChecked = false
    @Volatile private var rootOk = false

    val hasRoot: Boolean
        get() {
            if (!rootChecked) synchronized(this) {
                if (!rootChecked) {
                    rootOk = sh("id").orEmpty().contains("uid=0")
                    rootChecked = true
                }
            }
            return rootOk
        }

    private fun sh(cmd: String): String? = try {
        val p = ProcessBuilder("su", "-c", cmd).redirectErrorStream(true).start()
        if (p.waitFor(10, TimeUnit.SECONDS)) {
            p.inputStream.bufferedReader().use { it.readText() }
        } else {
            p.destroy()
            null
        }
    } catch (_: Exception) {
        null
    }

    // ---------- state reads ----------
    fun airplane(c: Context): Boolean =
        Settings.Global.getInt(c.contentResolver, Settings.Global.AIRPLANE_MODE_ON, 0) == 1

    @SuppressLint("MissingPermission")
    fun data(c: Context): Boolean = try {
        if (c.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED)
            c.getSystemService(TelephonyManager::class.java).isDataEnabled
        else
            Settings.Global.getInt(c.contentResolver, "mobile_data", 0) == 1
    } catch (_: Throwable) {
        Settings.Global.getInt(c.contentResolver, "mobile_data", 0) == 1
    }

    fun hotspot(c: Context): Boolean {
        val api = try {
            val wm = c.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            WifiManager::class.java.getMethod("isWifiApEnabled").invoke(wm) as? Boolean
        } catch (_: Throwable) { null }
        if (api == true) return true
        return try {
            NetworkInterface.getNetworkInterfaces().toList().any { n ->
                val name = n.name.lowercase()
                n.isUp && (name.startsWith("ap") || name.contains("softap") || name.contains("swlan") ||
                        name == "wlan1" || name == "wlan2") &&
                        n.inetAddresses.toList().any { !it.isLoopbackAddress && it is Inet4Address }
            }
        } catch (_: Exception) { false }
    }

    fun wifi(c: Context): Boolean = try {
        (c.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager).isWifiEnabled
    } catch (_: Exception) { false }

    fun bluetooth(c: Context): Boolean = try {
        (c.applicationContext.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter?.isEnabled == true
    } catch (_: Throwable) { false }

    fun state(c: Context, k: Kind): Boolean = when (k) {
        Kind.AIRPLANE -> airplane(c)
        Kind.DATA -> data(c)
        Kind.HOTSPOT -> hotspot(c)
        Kind.WIFI -> wifi(c)
        Kind.BLUETOOTH -> bluetooth(c)
    }

    // ---------- setters ----------
    fun set(c: Context, k: Kind, on: Boolean): Boolean {
        synchronized(lock) {
            if (state(c, k) == on) return true
            val ok = when (k) {
                Kind.AIRPLANE -> setAirplane(c, on)
                Kind.DATA -> setData(on)
                Kind.HOTSPOT -> setHotspot(on)
                Kind.WIFI -> setWifi(on)
                Kind.BLUETOOTH -> setBluetooth(on)
            }
            repeat(if (k == Kind.HOTSPOT) 25 else 12) {
                if (state(c, k) == on) return true
                Thread.sleep(400)
            }
            log("set ${k.name.lowercase()}=$on -> ${if (ok) "requested" else "failed"}")
            return false
        }
    }

    private fun setAirplane(c: Context, on: Boolean): Boolean {
        if (hasRoot) {
            val cmd = if (on) "cmd connectivity airplane-mode enable" else "cmd connectivity airplane-mode disable"
            if (sh(cmd) != null) {
                repeat(4) { if (airplane(c) == on) return true; Thread.sleep(300) }
            }
            sh("settings put global airplane_mode_on ${if (on) 1 else 0}")
            sh("am broadcast -a android.intent.action.AIRPLANE_MODE --ez state $on")
            repeat(4) { if (airplane(c) == on) return true; Thread.sleep(300) }
        }
        return ToggleAccessibility.instance?.setTile(ToggleAccessibility.AIRPLANE, on, Kind.AIRPLANE)?.ok ?: false
    }

    private fun setData(on: Boolean): Boolean {
        if (hasRoot) {
            sh(if (on) "svc data enable" else "svc data disable")
            Thread.sleep(700)
            return true
        }
        return ToggleAccessibility.instance?.setTile(ToggleAccessibility.DATA, on, Kind.DATA)?.ok ?: false
    }

    private fun setBluetooth(on: Boolean): Boolean {
        if (hasRoot) {
            sh(if (on) "svc bluetooth enable" else "svc bluetooth disable")
            Thread.sleep(700)
            return true
        }
        return ToggleAccessibility.instance?.setTile(listOf("bluetooth"), on, Kind.BLUETOOTH)?.ok ?: false
    }

    private fun setWifi(on: Boolean): Boolean {
        if (hasRoot) {
            sh(if (on) "svc wifi enable" else "svc wifi disable")
            Thread.sleep(700)
            return true
        }
        return ToggleAccessibility.instance?.setTile(listOf("wi-fi", "wifi"), on, Kind.WIFI)?.ok ?: false
    }

    // startTethering/stopTethering are hidden APIs: root first, else tap the Quick Settings tile
    private fun setHotspot(on: Boolean): Boolean {
        if (hasRoot && sh(if (on) "cmd wifi start-softap" else "cmd wifi stop-softap") != null) return true
        return ToggleAccessibility.instance?.setTile(listOf("mobile hotspot", "hotspot"), on, Kind.HOTSPOT)?.ok ?: false
    }

    // ---------- rotate ----------
    /** Data-only rotation: no airplane mode, hotspot/Wi-Fi/Bluetooth untouched. */
    fun rotateData(c: Context, delaySec: Int) {
        try { rotateDataInner(c, delaySec) } finally { rotating = false }
    }

    private fun rotateDataInner(c: Context, delaySec: Int) {
        log("data rotate start")
        set(c, Kind.DATA, false)
        log("data off, holding ${delaySec}s")
        Thread.sleep(delaySec * 1000L)
        set(c, Kind.DATA, true)
        log("data on, rotate done")
    }

    fun rotate(c: Context, delaySec: Int) {
        try { rotateInner(c, delaySec) } finally { rotating = false }
    }

    private fun mobileUp(c: Context): Boolean = try {
        val cm = c.getSystemService(ConnectivityManager::class.java)
        cm.allNetworks.any { n ->
            val caps = cm.getNetworkCapabilities(n)
            caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) &&
                    caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        }
    } catch (_: Exception) { false }

    /** Poll a real state, never tap while waiting. */
    private fun waitFor(c: Context, k: Kind, on: Boolean, secs: Int): Boolean {
        repeat(secs * 2) {
            if (state(c, k) == on) return true
            Thread.sleep(500)
        }
        return state(c, k) == on
    }

    /** Re-checks the REAL state before every attempt, so it can never toggle the wrong way. */
    private fun ensureAirplane(c: Context, on: Boolean, tries: Int): Boolean {
        val w = if (on) "ON" else "OFF"
        repeat(tries) { i ->
            if (airplane(c) == on) return true
            log("airplane $w: attempt ${i + 1}/$tries")
            setAirplane(c, on)
            if (waitFor(c, Kind.AIRPLANE, on, 12)) return true
            Thread.sleep(2000)
        }
        return airplane(c) == on
    }

    /**
     * ONE command, runs fully on the phone:
     * airplane ON -> hold -> airplane OFF (must succeed) -> wait for data -> hotspot ON
     */
    private fun rotateInner(c: Context, delaySec: Int) {
        startJob()
        log("1/5 airplane ON")
        if (!ensureAirplane(c, true, 3)) { log("airplane never turned ON - stopped"); return }
        val t0 = System.currentTimeMillis()

        log("2/5 holding ${delaySec}s")
        Thread.sleep(delaySec * 1000L)

        // second (and last) shade session: airplane OFF and hotspot ON share one open panel
        val acc = ToggleAccessibility.instance
        wake(c, 120_000)
        acc?.holdOpen = true
        try {
            log("3/5 airplane OFF")
            if (!ensureAirplane(c, false, 5)) { log("STUCK IN AIRPLANE MODE - turn it off by hand"); return }
            log("airplane was ON for ${(System.currentTimeMillis() - t0) / 1000}s")

            log("4/5 waiting for mobile data (system turns it on)")
            var w = 0
            while (!mobileUp(c) && w++ < 60) Thread.sleep(1000)
            log(if (mobileUp(c)) "mobile data is back" else "mobile data NOT back after 60s")
            Thread.sleep(3000)

            log("5/5 hotspot ON")
            var tries = 0
            while (!hotspot(c) && tries < 3) {
                tries++
                log("hotspot attempt $tries/3")
                setHotspot(true)
                waitFor(c, Kind.HOTSPOT, true, 20)
            }
            log(if (hotspot(c)) "done - hotspot is ON" else "done - hotspot did NOT come on")
        } finally {
            acc?.holdOpen = false
            acc?.closePanel()
        }
    }

    fun wake(c: Context, ms: Long = 20_000) {
        @Suppress("DEPRECATION")
        (c.getSystemService(Context.POWER_SERVICE) as PowerManager).newWakeLock(
            PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP, "ar:wake"
        ).acquire(ms)
    }
}