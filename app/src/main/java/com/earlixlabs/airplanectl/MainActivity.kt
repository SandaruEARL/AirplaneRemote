package com.earlixlabs.airplanectl

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.net.Inet4Address
import java.net.NetworkInterface

class MainActivity : Activity() {
    private val BG = Color.parseColor("#0F172A")
    private val CARD = Color.parseColor("#1E293B")
    private val TEXT = Color.parseColor("#E2E8F0")
    private val MUTED = Color.parseColor("#94A3B8")
    private val ACC = Color.parseColor("#38BDF8")
    private val GREEN = Color.parseColor("#22C55E")
    private val RED = Color.parseColor("#EF4444")
    private val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
    private val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var accStatus: TextView
    private lateinit var srvStatus: TextView
    private lateinit var relayStatus: TextView
    private lateinit var backend: TextView
    private lateinit var addrs: TextView
    private lateinit var toggle: Button
    private val rows = mutableMapOf<Control.Kind, TextView>()
    private val tick = object : Runnable {
        override fun run() { refresh(); handler.postDelayed(this, 1000) }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun rounded(c: Int, r: Int) = GradientDrawable().apply { setColor(c); cornerRadius = dp(r).toFloat() }
    private fun label(t: String, s: Float, c: Int, b: Boolean = false) = TextView(this).apply {
        text = t; textSize = s; setTextColor(c); if (b) setTypeface(typeface, Typeface.BOLD)
    }
    private fun card(vararg v: View) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = rounded(CARD, 16)
        setPadding(dp(16), dp(14), dp(16), dp(14))
        layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(12) }
        v.forEach { addView(it) }
    }
    private fun btn(t: String, fill: Int, fg: Int, onClick: () -> Unit) = Button(this).apply {
        text = t; isAllCaps = false; textSize = 15f; setTextColor(fg)
        background = rounded(fill, 14); stateListAnimator = null
        layoutParams = LinearLayout.LayoutParams(MATCH, dp(48)).apply { bottomMargin = dp(8) }
        setOnClickListener { onClick(); refresh() }
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        window.statusBarColor = BG
        window.navigationBarColor = BG

        val need = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= 33) need += Manifest.permission.POST_NOTIFICATIONS
        if (checkSelfPermission(Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED)
            need += Manifest.permission.READ_PHONE_STATE
        if (need.isNotEmpty()) requestPermissions(need.toTypedArray(), 1)

        accStatus = label("", 15f, TEXT, true)
        srvStatus = label("", 15f, TEXT, true)
        relayStatus = label("", 15f, TEXT, true)
        backend = label("", 13f, MUTED)
        addrs = label("", 13f, TEXT).apply { typeface = Typeface.MONOSPACE }

        val token = Prefs.token(this)
        val tokenView = label(token, 19f, ACC, true).apply {
            typeface = Typeface.MONOSPACE
            setOnClickListener {
                (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
                    .setPrimaryClip(ClipData.newPlainText("token", token))
                Toast.makeText(this@MainActivity, "Pairing key copied", Toast.LENGTH_SHORT).show()
            }
        }

        val portView = EditText(this).apply {
            setText(Prefs.port(this@MainActivity).toString())
            inputType = InputType.TYPE_CLASS_NUMBER
            setTextColor(TEXT); textSize = 15f
            background = rounded(BG, 8); setPadding(dp(10), dp(8), dp(10), dp(8))
            layoutParams = LinearLayout.LayoutParams(MATCH, WRAP)
        }

        val pinView = EditText(this).apply {
            setText(Prefs.pin(this@MainActivity))
            hint = "leave empty to disable"
            setHintTextColor(MUTED)
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            setTextColor(TEXT); textSize = 15f
            background = rounded(BG, 8); setPadding(dp(10), dp(8), dp(10), dp(8))
            layoutParams = LinearLayout.LayoutParams(MATCH, WRAP)
            addTextChangedListener(object : TextWatcher {
                override fun afterTextChanged(s: Editable?) { Prefs.setPin(this@MainActivity, s?.toString().orEmpty()) }
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            })
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(16), dp(18), dp(18))
        }
        root.addView(label("Airplane Remote", 25f, TEXT, true))
        root.addView(label("Controls radios from your computer through an always-on relay", 12f, MUTED).apply {
            setPadding(0, dp(4), 0, dp(16))
        })

        root.addView(card(label("BACKEND", 11f, MUTED), backend))
        root.addView(card(label("ACCESSIBILITY", 11f, MUTED), accStatus))
        root.addView(card(label("SERVER", 11f, MUTED), srvStatus))
        root.addView(card(label("RELAY (PC link)", 11f, MUTED), relayStatus))
        root.addView(card(label("PAIRING KEY  (tap to copy)", 11f, MUTED), tokenView))
        root.addView(card(label("PORT", 11f, MUTED), portView))
        root.addView(card(label("AUTO-UNLOCK PIN (stored only on this phone)", 11f, MUTED), pinView))
        root.addView(card(label("ADDRESSES", 11f, MUTED), addrs))

        for ((kind, pair) in listOf(
            Control.Kind.AIRPLANE to ("Airplane mode" to "airplane"),
            Control.Kind.WIFI to ("Wi-Fi" to "wifi"),
            Control.Kind.BLUETOOTH to ("Bluetooth" to "bluetooth"),
            Control.Kind.DATA to ("Mobile data" to "data"),
            Control.Kind.HOTSPOT to ("Hotspot" to "hotspot")
        )) {
            val state = label("", 14f, TEXT, true)
            rows[kind] = state
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            row.addView(LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, WRAP, 1f)
                addView(label(pair.first, 13f, MUTED))
                addView(state)
            })
            row.addView(Button(this).apply {
                text = "ON"; isAllCaps = false; setTextColor(BG); background = rounded(GREEN, 10)
                setOnClickListener { act(kind, true) }
            })
            row.addView(Button(this).apply {
                text = "OFF"; isAllCaps = false; setTextColor(BG); background = rounded(RED, 10)
                setOnClickListener { act(kind, false) }
            })
            root.addView(card(row))
        }

        root.addView(btn("Enable accessibility", ACC, BG) {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        })
        toggle = btn("Start", GREEN, BG) {
            if (ControlService.running) {
                stopService(Intent(this, ControlService::class.java))
            } else {
                Prefs.setPort(this, portView.text.toString().toIntOrNull() ?: 8765)
                startForegroundService(Intent(this, ControlService::class.java))
            }
        }
        root.addView(toggle)

        val scroll = ScrollView(this).apply { setBackgroundColor(BG); addView(root) }
        // Android 15 draws edge to edge: keep content clear of status bar, nav bar, cutout and keyboard
        scroll.setOnApplyWindowInsetsListener { v, insets ->
            if (Build.VERSION.SDK_INT >= 30) {
                val i = insets.getInsets(
                    WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime()
                )
                v.setPadding(i.left, i.top, i.right, i.bottom)
            } else {
                @Suppress("DEPRECATION")
                v.setPadding(insets.systemWindowInsetLeft, insets.systemWindowInsetTop,
                    insets.systemWindowInsetRight, insets.systemWindowInsetBottom)
            }
            insets
        }
        setContentView(scroll)
    }

    private fun act(kind: Control.Kind, on: Boolean) {
        Thread {
            val ok = Control.set(this, kind, on)
            handler.post {
                Toast.makeText(this, "${kind.name.lowercase()} -> $on: ${if (ok) "ok" else "failed"}", Toast.LENGTH_SHORT).show()
                refresh()
            }
        }.start()
    }

    override fun onResume() { super.onResume(); handler.post(tick) }
    override fun onPause() { super.onPause(); handler.removeCallbacks(tick) }

    private fun ips(): String = try {
        NetworkInterface.getNetworkInterfaces().toList()
            .flatMap { n -> n.inetAddresses.toList().filter { !it.isLoopbackAddress && it is Inet4Address }
                .map { "${n.name}  ${it.hostAddress}" } }
            .joinToString("\n").ifEmpty { "none" }
    } catch (_: Exception) { "none" }

    private fun a11yOn(): Boolean =
        (Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: "")
            .contains(packageName)

    private fun refresh() {
        val acc = a11yOn()
        accStatus.text = if (acc) "●  Enabled" else "●  Not enabled"
        accStatus.setTextColor(if (acc) GREEN else RED)
        backend.text = if (Control.hasRoot) "root (svc / cmd connectivity)" else "accessibility only"
        backend.setTextColor(if (Control.hasRoot) GREEN else MUTED)
        srvStatus.text = if (ControlService.running) "●  Running on ${Prefs.port(this)}" else "●  Stopped"
        srvStatus.setTextColor(if (ControlService.running) GREEN else RED)
        relayStatus.text = if (!ControlService.running) "●  Stopped" else if (Relay.connected) "●  Connected to relay" else "●  Reconnecting…"
        relayStatus.setTextColor(if (ControlService.running && Relay.connected) GREEN else if (ControlService.running) Color.parseColor("#F59E0B") else RED)
        addrs.text = ips()
        val label = if (ControlService.running) "Stop" else "Start"
        if (toggle.text.toString() != label) {
            toggle.text = label
            toggle.background = rounded(if (ControlService.running) RED else GREEN, 14)
        }
        for ((kind, view) in rows) {
            val on = Control.state(this, kind)
            view.text = if (on) "●  ON" else "●  OFF"
            view.setTextColor(if (on) GREEN else MUTED)
        }
    }
}