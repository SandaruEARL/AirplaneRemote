package com.earlixlabs.airplanectl.network

import com.earlixlabs.airplanectl.data.Prefs
import com.earlixlabs.airplanectl.service.ControlService

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import kotlin.concurrent.thread

/**
 * Always-on outbound link: phone keeps one streaming connection to ntfy.sh and reconnects
 * by itself whenever any network (mobile or Wi-Fi) is back. The PC never talks to the phone directly.
 */
object Relay {
    @Volatile private var started = false
    @Volatile var connected = false
    private val seen = LinkedHashSet<String>()   // shared, so two relay threads can never run one command twice
    private val worker = Executors.newSingleThreadExecutor()
    private val sender = Executors.newCachedThreadPool()   // slow replies must not block commands
    private const val BASE = "https://ntfy.sh/"

    private fun topic(svc: ControlService) = "ar" + Prefs.token(svc)

    fun start(svc: ControlService) {
        if (started) return
        started = true
        thread(isDaemon = true, name = "relay") {
            var since = "90s"
            var backoff = 1000L
            while (started) {
                try {
                    val c = URL("$BASE${topic(svc)}-c/json?since=$since").openConnection() as HttpURLConnection
                    c.connectTimeout = 10_000
                    c.readTimeout = 100_000
                    c.inputStream.bufferedReader().use { r ->
                        connected = true
                        backoff = 1000L
                        while (true) {
                            val line = r.readLine() ?: break
                            val j = try { JSONObject(line) } catch (_: Exception) { continue }
                            if (j.optString("event") != "message") continue
                            val id = j.optString("id")
                            since = id
                            if (!synchronized(seen) { seen.add(id) }) continue
                            synchronized(seen) { if (seen.size > 200) seen.remove(seen.first()) }
                            val age = System.currentTimeMillis() / 1000 - j.optLong("time")
                            if (age > 120) continue
                            val msg = j.optString("message")
                            worker.execute { run(svc, msg) }
                        }
                    }
                } catch (_: Exception) {
                }
                connected = false
                try { Thread.sleep(backoff) } catch (_: InterruptedException) {}
                backoff = (backoff * 2).coerceAtMost(8000L)
            }
        }
    }

    fun stop() { started = false }

    /** message = "reqid|/path?query" */
    private fun run(svc: ControlService, msg: String) {
        val rid = msg.substringBefore("|", "")
        val raw = msg.substringAfter("|", "")
        if (rid.isEmpty() || !raw.startsWith("/")) return
        val body = try {
            svc.dispatch(raw.substringBefore("?"), ControlService.parseQuery(raw)) { done ->
                thread(isDaemon = true) { publish(svc, "$rid|$done") }
            }.second
        } catch (e: Exception) {
            JSONObject().put("error", e.toString()).toString()
        }
        sender.execute { publish(svc, "$rid|$body") }
    }

    private fun publish(svc: ControlService, text: String) {
        var limited = 0
        repeat(80) {
            try {
                val c = URL("$BASE${topic(svc)}-r").openConnection() as HttpURLConnection
                c.requestMethod = "POST"
                c.doOutput = true
                c.connectTimeout = 8000
                c.readTimeout = 8000
                c.outputStream.use { it.write(text.toByteArray()) }
                val code = c.responseCode
                if (code in 200..299) return
                if (code == 429) {   // rate limited: back off, then give up
                    if (++limited >= 3) return
                    Thread.sleep(30_000)
                }
            } catch (_: Exception) {
            }
            Thread.sleep(3000)
        }
    }
}