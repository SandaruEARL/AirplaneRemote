package com.earlixlabs.airplanectl.ui

import com.earlixlabs.airplanectl.R
import com.earlixlabs.airplanectl.control.Control
import com.earlixlabs.airplanectl.data.SettingsRepository

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.text.InputType
import android.widget.RadioGroup
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.earlixlabs.airplanectl.data.LockType
import android.view.View
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.ViewModelProvider
import com.google.android.material.button.MaterialButton
import com.google.android.material.color.MaterialColors
import com.google.android.material.snackbar.Snackbar
import com.google.android.material.tabs.TabLayout
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout

class MainActivity : AppCompatActivity() {

    private class Chip(val dot: View, val text: TextView)

    private lateinit var root: View
    private lateinit var heroTitle: TextView
    private lateinit var heroSub: TextView
    private lateinit var pillDot: View
    private lateinit var pillText: TextView
    private lateinit var backend: TextView
    private lateinit var accStatus: TextView
    private lateinit var accButton: MaterialButton
    private lateinit var addrs: TextView
    private lateinit var activity: TextView
    private lateinit var toggle: MaterialButton
    private lateinit var themeBtn: MaterialButton
    private lateinit var pairBtn: MaterialButton
    private lateinit var pairStatus: TextView
    private lateinit var portLayout: TextInputLayout
    private lateinit var portView: TextInputEditText
    private val chips = mutableMapOf<Control.Kind, Chip>()

    private val chipIds = mapOf(
        Control.Kind.AIRPLANE to (R.id.dot_airplane to R.id.st_airplane),
        Control.Kind.WIFI to (R.id.dot_wifi to R.id.st_wifi),
        Control.Kind.BLUETOOTH to (R.id.dot_bluetooth to R.id.st_bluetooth),
        Control.Kind.DATA to (R.id.dot_data to R.id.st_data),
        Control.Kind.HOTSPOT to (R.id.dot_hotspot to R.id.st_hotspot)
    )

    private lateinit var vm: MainViewModel
    private lateinit var tabs: TabLayout

    override fun onCreate(b: Bundle?) {
        applyTheme()
        super.onCreate(b)
        vm = ViewModelProvider(this)[MainViewModel::class.java]
        WindowCompat.setDecorFitsSystemWindows(window, false)
        setContentView(R.layout.activity_main)

        val night = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = !night
            isAppearanceLightNavigationBars = !night
        }

        val need = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= 33) need += Manifest.permission.POST_NOTIFICATIONS
        if (checkSelfPermission(Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED)
            need += Manifest.permission.READ_PHONE_STATE
        if (need.isNotEmpty()) requestPermissions(need.toTypedArray(), 1)

        root = findViewById(R.id.root)
        heroTitle = findViewById(R.id.hero_title)
        heroSub = findViewById(R.id.hero_sub)
        pillDot = findViewById(R.id.pill_dot)
        pillText = findViewById(R.id.pill_text)
        backend = findViewById(R.id.backend)
        accStatus = findViewById(R.id.acc_status)
        accButton = findViewById(R.id.btn_accessibility)
        addrs = findViewById(R.id.addrs)
        activity = findViewById(R.id.activity)
        toggle = findViewById(R.id.btn_toggle)
        portLayout = findViewById(R.id.port_layout)
        portView = findViewById(R.id.port_view)
        themeBtn = findViewById(R.id.btn_theme)
        pairBtn = findViewById(R.id.btn_pair)
        pairStatus = findViewById(R.id.pair_status)

        for ((kind, ids) in chipIds) chips[kind] = Chip(findViewById(ids.first), findViewById(ids.second))

        // edge-to-edge: content scrolls under the bars, padded by their insets
        ViewCompat.setOnApplyWindowInsetsListener(findViewById<View>(R.id.screen)) { v, insets ->
            val i = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout() or
                    WindowInsetsCompat.Type.ime()
            )
            v.setPadding(i.left, i.top, i.right, i.bottom)
            insets
        }

        // top tabs: show one page at a time
        tabs = findViewById(R.id.tabs)
        val pages = listOf(R.id.tab_status, R.id.tab_setup, R.id.tab_activity).map { findViewById<View>(it) }
        tabs.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab) {
                pages.forEachIndexed { i, page -> page.visibility = if (i == tab.position) View.VISIBLE else View.GONE }
                findViewById<View>(R.id.scroll).scrollTo(0, 0)
            }
            override fun onTabUnselected(tab: TabLayout.Tab) {}
            override fun onTabReselected(tab: TabLayout.Tab) {}
        })
        tabs.getTabAt(b?.getInt("tab") ?: 0)?.select()

        // pairing key: tap the field or the end icon to copy
        val token = vm.token
        val keyLayout = findViewById<TextInputLayout>(R.id.key_layout)
        val keyView = findViewById<TextInputEditText>(R.id.key_view)
        keyView.setText(token)
        val copy = View.OnClickListener {
            (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
                .setPrimaryClip(ClipData.newPlainText("token", token))
            Snackbar.make(root, R.string.key_copied, Snackbar.LENGTH_SHORT).show()
        }
        keyView.setOnClickListener(copy)
        keyLayout.setEndIconOnClickListener(copy)

        portView.setText(vm.port.toString())

        setupLock()

        accButton.setOnClickListener { askAccessibility() }
        findViewById<View>(R.id.btn_warning).setOnClickListener { askAccessibility() }
        toggle.setOnClickListener { showPortError(!vm.toggleServer(portView.text.toString())) }
        pairBtn.setOnClickListener { showPortError(!vm.pair(portView.text.toString())) }
        themeBtn.setOnClickListener {
            vm.cycleTheme()
            applyTheme()
        }
        vm.state.observe(this) { render(it) }
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        out.putInt("tab", tabs.selectedTabPosition)
    }

    /** Explain the permission before sending the user to Settings. */
    private fun askAccessibility() {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.acc_dialog_title)
            .setMessage(R.string.acc_dialog_body)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.acc_dialog_ok) { _, _ ->
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }.show()
    }

    private fun setupLock() {
        val group = findViewById<RadioGroup>(R.id.lock_group)
        val layout = findViewById<TextInputLayout>(R.id.pin_layout)
        val field = findViewById<TextInputEditText>(R.id.pin_view)
        val pattern = findViewById<PatternView>(R.id.pattern_view)
        val status = findViewById<TextView>(R.id.lock_status)
        val ids = listOf(R.id.lock_none, R.id.lock_pin, R.id.lock_password, R.id.lock_pattern)
        var type = vm.lockType

        fun show() {
            layout.visibility = if (type == LockType.PIN || type == LockType.PASSWORD) View.VISIBLE else View.GONE
            pattern.visibility = if (type == LockType.PATTERN) View.VISIBLE else View.GONE
            field.inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            if (type == LockType.PASSWORD)
                field.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            status.setText(if (vm.lockType == type && vm.lockSecret.isNotEmpty()) R.string.lock_saved else R.string.lock_unsaved)
        }
        group.check(ids[type.ordinal])
        if (type == LockType.PIN || type == LockType.PASSWORD) field.setText(vm.lockSecret)
        show()

        group.setOnCheckedChangeListener { _, id ->
            val next = LockType.values()[ids.indexOf(id)]
            if (next == type) return@setOnCheckedChangeListener
            type = next
            vm.saveLock(type, "")
            field.setText("")
            show()
        }
        field.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(e: Editable?) {
                if (type == LockType.PIN || type == LockType.PASSWORD) { vm.saveLock(type, e?.toString().orEmpty()); show0() }
            }
            fun show0() = status.setText(if (field.length() > 0) R.string.lock_saved else R.string.lock_unsaved)
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        })
        pattern.onPattern = { dots ->
            if (dots.length >= 4) { vm.saveLock(type, dots); status.setText(R.string.lock_saved) }
            else status.setText(R.string.pattern_short)
        }
    }

    private fun showPortError(bad: Boolean) {
        if (bad) tabs.getTabAt(1)?.select()   // the port field is on Setup
        portLayout.error = if (bad) getString(R.string.port_error) else null
    }

    private fun applyTheme() {
        AppCompatDelegate.setDefaultNightMode(
            when (SettingsRepository(this).theme) {
                1 -> AppCompatDelegate.MODE_NIGHT_NO
                2 -> AppCompatDelegate.MODE_NIGHT_YES
                else -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
            }
        )
    }

    override fun onResume() { super.onResume(); vm.startUpdates() }
    override fun onPause() { super.onPause(); vm.stopUpdates() }

    private fun muted() = MaterialColors.getColor(root, com.google.android.material.R.attr.colorOnSurfaceVariant)
    private fun onSurface() = MaterialColors.getColor(root, com.google.android.material.R.attr.colorOnSurface)

    private fun show(view: TextView, text: String, colorRes: Int?) {
        view.text = text
        view.setTextColor(if (colorRes != null) ContextCompat.getColor(this, colorRes) else muted())
    }

    private fun tint(dot: View, color: Int) { dot.backgroundTintList = ColorStateList.valueOf(color) }

    private fun render(s: UiState) {
        val running = s.link != Link.STOPPED
        val port = s.port
        val ok = ContextCompat.getColor(this, R.color.status_ok)
        val warn = ContextCompat.getColor(this, R.color.status_warn)
        val bad = ContextCompat.getColor(this, R.color.status_bad)

        // hero + header pill
        heroTitle.text = getString(if (running) R.string.hero_running else R.string.hero_stopped)
        heroSub.text = when {
            !running -> getString(R.string.hero_sub_stopped)
            s.link == Link.ONLINE -> getString(R.string.hero_sub_connected, port)
            else -> getString(R.string.hero_sub_reconnecting, port)
        }
        when {
            !running -> { tint(pillDot, bad); pillText.setText(R.string.pill_stopped) }
            s.link == Link.ONLINE -> { tint(pillDot, ok); pillText.setText(R.string.pill_online) }
            else -> { tint(pillDot, warn); pillText.setText(R.string.pill_waiting) }
        }

        val label = getString(if (running) R.string.action_stop else R.string.action_start)
        if (toggle.text.toString() != label) {
            toggle.text = label
            val bg = if (running) com.google.android.material.R.attr.colorError
                     else com.google.android.material.R.attr.colorPrimary
            val fg = if (running) com.google.android.material.R.attr.colorOnError
                     else com.google.android.material.R.attr.colorOnPrimary
            toggle.backgroundTintList = ColorStateList.valueOf(MaterialColors.getColor(toggle, bg))
            toggle.setTextColor(MaterialColors.getColor(toggle, fg))
        }

        // read-only radio state (controlled from the PC only)
        for ((kind, chip) in chips) {
            val on = s.radios[kind] == true
            tint(chip.dot, if (on) ok else muted())
            chip.text.setText(if (on) R.string.state_on else R.string.state_off)
            chip.text.setTextColor(if (on) ok else onSurface())
        }

        // setup
        val a11y = s.accessibility
        show(accStatus, getString(if (a11y) R.string.acc_on else R.string.acc_off),
            if (a11y) R.color.status_ok else R.color.status_bad)
        accButton.visibility = if (a11y) View.GONE else View.VISIBLE
        findViewById<View>(R.id.warning).visibility = if (a11y) View.GONE else View.VISIBLE
        show(backend, getString(if (s.root) R.string.backend_root else R.string.backend_a11y),
            if (s.root) R.color.status_ok else null)

        addrs.text = s.addresses.ifEmpty { getString(R.string.addresses_none) }

        themeBtn.setText(when (s.theme) {
            1 -> R.string.theme_light
            2 -> R.string.theme_dark
            else -> R.string.theme_auto
        })
        pairStatus.text = when {
            s.pairSecondsLeft > 0 -> getString(R.string.pair_open, s.pairSecondsLeft)
            s.justPaired -> getString(R.string.pair_done)
            else -> getString(R.string.pair_idle)
        }
        val job = s.job
        activity.text = if (job.isEmpty() || job == "idle") getString(R.string.activity_none) else job
    }
}
