package com.earlixlabs.airplanectl.service

import com.earlixlabs.airplanectl.ToggleAccessibility
import com.earlixlabs.airplanectl.control.Control
import com.earlixlabs.airplanectl.data.Prefs
import com.earlixlabs.airplanectl.network.Relay

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import org.json.JSONArray
import org.json.JSONObject
import java.io.OutputStream
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

class ControlService : Service() {
    companion object {
        @Volatile var running = false

        /** While now < pairUntil, GET /pair hands the pairing key to the first caller (one shot). */
        @Volatile var pairUntil = 0L
        @Volatile var pairedAt = 0L

        fun parseQuery(raw: String): Map<String, String> =
            raw.substringAfter("?", "").split("&")
                .filter { it.contains("=") }
                .associate { it.substringBefore("=") to URLDecoder.decode(it.substringAfter("="), "UTF-8") }
    }

    private var server: ServerSocket? = null
    private var wake: PowerManager.WakeLock? = null
    private val pool = Executors.newFixedThreadPool(4)

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("ctl", "Remote control", NotificationManager.IMPORTANCE_LOW))
        val stop = PendingIntent.getService(
            this, 2, Intent(this, ControlService::class.java).setAction("stop"),
            PendingIntent.FLAG_IMMUTABLE
        )
        val port = Prefs.port(this)
        val n = Notification.Builder(this, "ctl")
            .setContentTitle("Airplane Remote")
            .setContentText("Listening on $port · ${if (Control.hasRoot) "root" else "accessibility"}")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "Stop", stop).build())
            .build()
        if (Build.VERSION.SDK_INT >= 34)
            startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(1, n)

        if (intent?.action == "stop") { stopSelf(); return START_NOT_STICKY }

        @Suppress("DEPRECATION")
        wake = (getSystemService(POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ar:srv").apply { acquire() }

        Relay.start(this)

        if (server == null) thread(isDaemon = true) {
            try {
                val ss = ServerSocket(port).also { server = it }
                running = true
                while (!ss.isClosed) {
                    val s = ss.accept()
                    pool.execute { try { handle(s) } catch (_: Exception) {} }
                }
            } catch (_: Exception) {
            } finally { running = false }
        }
        return START_STICKY
    }

    private fun handle(s: Socket) {
        s.use {
            it.soTimeout = 10_000
            val r = it.getInputStream().bufferedReader()
            val line = r.readLine() ?: return
            val raw = line.split(" ").getOrNull(1) ?: return
            var token = ""
            while (true) {
                val h = r.readLine() ?: break
                if (h.isEmpty()) break
                if (h.startsWith("X-Token:", true)) token = h.substringAfter(":").trim()
            }
            val path = raw.substringBefore("?")
            val q = parseQuery(raw)
            if (token.isEmpty()) token = q["t"].orEmpty()

            val out = it.getOutputStream()
            if (path == "/pair" && System.currentTimeMillis() < pairUntil) {
                pairUntil = 0
                pairedAt = System.currentTimeMillis()
                return respond(out, 200,
                    JSONObject().put("token", Prefs.token(this)).put("port", Prefs.port(this)).toString())
            }
            if (!MessageDigest.isEqual(token.toByteArray(), Prefs.token(this).toByteArray())) {
                return respond(out, 401, """{"error":"unauthorized"}""")
            }

            val (code, body) = dispatch(path, q)
            respond(out, code, body)
        }
    }

    fun dispatch(path: String, q: Map<String, String>, onDone: ((String) -> Unit)? = null): Pair<Int, String> {
        val kind = when (q["what"].orEmpty()) {
            "airplane" -> Control.Kind.AIRPLANE
            "data" -> Control.Kind.DATA
            "hotspot" -> Control.Kind.HOTSPOT
            "wifi" -> Control.Kind.WIFI
            "bluetooth" -> Control.Kind.BLUETOOTH
            else -> null
        }
        return when {
            path == "/ping" -> 200 to """{"ok":true}"""
            path == "/state" -> 200 to stateJson()
            path == "/set" && kind != null -> {
                val on = q["on"] == "1" || q["on"] == "true"
                var ok = Control.set(this, kind, on)
                // airplane ON kills the link unless Wi-Fi is turned back on
                if (kind == Control.Kind.AIRPLANE && on && q["wifi"] == "1") Control.set(this, Control.Kind.WIFI, true)
                ok = ok && Control.state(this, kind) == on
                200 to JSONObject().put("ok", ok).put("state", JSONObject(stateJson())).toString()
            }
            path == "/rotate" -> {
                val d = (q["delay"]?.toIntOrNull() ?: 5).coerceIn(1, 120)
                val start = synchronized(Control) { if (Control.rotating) false else { Control.rotating = true; true } }
                if (!start) {
                    200 to """{"ok":true,"started":false,"busy":true}"""
                } else {
                    thread {
                        try {
                            if (q["mode"] == "data") Control.rotateData(this, d) else Control.rotate(this, d)
                        } finally {
                            onDone?.invoke(JSONObject().put("done", true).put("job", Control.lastJob.take(1800)).toString())
                        }
                    }
                    200 to """{"ok":true,"started":true}"""
                }
            }
            path == "/job" -> 200 to JSONObject().put("job", Control.lastJob.take(1500)).toString()
            path == "/ip" -> 200 to JSONObject().put("ip", phoneIp()).toString()
            path == "/dump" -> {
                val a = ToggleAccessibility.instance
                if (a == null) 503 to """{"error":"accessibility off"}"""
                else 200 to JSONObject().put("seen", JSONArray(a.dump().take(40).map { it.take(40) })).toString()
            }
            else -> 404 to """{"error":"not found"}"""
        }
    }

    /** Public IP over the MOBILE network only, even while Wi-Fi is on. null = no mobile internet. */
    private fun phoneIp(): String? {
        val cm = getSystemService(ConnectivityManager::class.java)
        val req = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()
        val latch = CountDownLatch(1)
        var net: Network? = null
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(n: Network) { net = n; latch.countDown() }
        }
        return try {
            cm.requestNetwork(req, cb)
            if (!latch.await(8, TimeUnit.SECONDS)) null
            else {
                val c = net!!.openConnection(java.net.URL("https://api.ipify.org")) as java.net.HttpURLConnection
                c.connectTimeout = 6000; c.readTimeout = 6000
                c.inputStream.bufferedReader().use { it.readText().trim() }
            }
        } catch (_: Exception) {
            null
        } finally {
            try { cm.unregisterNetworkCallback(cb) } catch (_: Exception) {}
        }
    }

    private fun stateJson(): String {
        val a = ToggleAccessibility.instance
        return JSONObject()
            .put("airplane", Control.airplane(this))
            .put("data", Control.data(this))
            .put("hotspot", Control.hotspot(this))
            .put("wifi", Control.wifi(this))
            .put("bluetooth", Control.bluetooth(this))
            .put("relay", Relay.connected)
            .put("rotating", Control.rotating)
            .put("job", Control.lastJob.take(700))
            .put("root", Control.hasRoot)
            .put("accessibility", a != null)
            .put("running", running)
            .toString()
    }

    private fun respond(o: OutputStream, code: Int, body: String) {
        val reason = when (code) {
            200 -> "OK"; 401 -> "Unauthorized"; 404 -> "Not Found"
            503 -> "Service Unavailable"; else -> "Error"
        }
        val b = body.toByteArray()
        o.write("HTTP/1.1 $code $reason\r\nContent-Type: application/json; charset=utf-8\r\nContent-Length: ${b.size}\r\nConnection: close\r\nCache-Control: no-store\r\n\r\n".toByteArray())
        o.write(b)
        o.flush()
    }

    override fun onDestroy() {
        Relay.stop(); server?.close(); server = null; running = false
        pool.shutdownNow()
        if (wake?.isHeld == true) wake?.release()
        super.onDestroy()
    }
}