package com.earlixlabs.airplanectl

import android.os.Bundle
import com.earlixlabs.airplanectl.data.LockStore
import com.earlixlabs.airplanectl.data.LockType
import com.earlixlabs.airplanectl.control.Control

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class ToggleAccessibility : AccessibilityService() {
    data class Result(val ok: Boolean, val state: Boolean?, val matched: String, val seen: List<String>)

    companion object {
        @Volatile var instance: ToggleAccessibility? = null
        val DATA = listOf("mobile data", "cellular data")
        val AIRPLANE = listOf("flight mode", "airplane mode")
        val HOTSPOT = listOf("mobile hotspot", "hotspot")
    }

    override fun onServiceConnected() { instance = this }
    override fun onUnbind(intent: Intent?): Boolean { instance = null; return super.onUnbind(intent) }
    override fun onAccessibilityEvent(e: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    private fun allNodes(): List<AccessibilityNodeInfo> {
        val roots = windows.mapNotNull { it.root }.toMutableList()
        rootInActiveWindow?.let { roots.add(it) }
        return roots.flatMap { collect(it) }
    }

    private fun usable(n: AccessibilityNodeInfo): Boolean {
        var x: AccessibilityNodeInfo? = n
        var depth = 0
        while (x != null && depth < 3) {
            if (!x.isEnabled) return false
            x = x.parent; depth++
        }
        return true
    }

    /** While true, setTile leaves the panel open so the next step reuses it (fewer shade open/close cycles). */
    @Volatile var holdOpen = false
    @Volatile private var panelOpen = false

    @Synchronized
    fun closePanel() {
        if (!panelOpen) return
        closeShade()
        Thread.sleep(800)
        panelOpen = false
    }

    private fun openShade() = performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS)

    private fun closeShade() {
        if (Build.VERSION.SDK_INT >= 31) performGlobalAction(GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE)
        else performGlobalAction(GLOBAL_ACTION_BACK)
    }

    /**
     * Opens Quick Settings and taps the tile until the REAL state matches.
     * Rules that fix the earlier double-toggle / shade-flicker bugs:
     *  - the tile is only tapped while the real state is still wrong
     *  - after a tap it waits 9s before any other tap (Samsung needs several seconds)
     *  - taps alternate: node click first, real screen tap second
     *  - a greyed (disabled) tile is waited out for up to 20s, then tapped anyway
     */
    @Synchronized
    fun setTile(labels: List<String>, desired: Boolean, kind: Control.Kind? = null): Result {
        fun done(): Boolean = kind != null && Control.state(this, kind) == desired
        val name = labels.first()
        val want = labels.map { norm(it) }
        if (done()) return Result(true, desired, "", emptyList())

        if (!ensureUnlocked()) return Result(false, null, "", emptyList())
        Control.wake(this)
        if (!panelOpen) {
            closeShade()
            Thread.sleep(1200)           // let a closing shade finish, or the next open acts like a close
            openShade()
            panelOpen = true
            Thread.sleep(1200)
        }

        var seen: List<String> = emptyList()
        var matched = ""
        var miss = 0
        var taps = 0
        var lastTap = 0L
        var disabledSince = 0L
        var loggedHits = false
        val deadline = System.currentTimeMillis() + 70_000
        try {
            while (System.currentTimeMillis() < deadline) {
                if (done()) return Result(true, desired, matched, seen)
                val nodes = allNodes()
                val n = if (nodes.isEmpty()) null else {
                    seen = nodes.map { describe(it) }.filter { it.isNotBlank() }.take(80)
                    val hits = nodes.filter { nd -> val t = norm(describe(nd)); want.any { t.contains(it) } }
                    if (!loggedHits && hits.isNotEmpty()) {
                        loggedHits = true
                        hits.take(6).forEach { h ->
                            val b = Rect(); h.getBoundsInScreen(b)
                            Control.log("match '${describe(h)}' at $b tile=${tileBox(h) != null}")
                        }
                    }
                    hits.filter { tileBox(it) != null }.minByOrNull { describe(it).length }
                }
                if (n == null) {
                    miss++
                    if (miss == 4) dumpToLogcat("tile-not-found:$name")
                    if (miss == 6) { Control.log("no '$name' tile yet, reopening panel"); openShade() }
                    if (miss == 12) pagePanel(true)
                    if (miss == 18) pagePanel(false)
                    if (miss > 30) break
                    Thread.sleep(500)
                    continue
                }
                miss = 0
                matched = describe(n)
                val since = System.currentTimeMillis() - lastTap
                if (taps > 0 && since < 9_000) { Thread.sleep(400); continue }   // never re-tap while Samsung is busy

                if (!usable(n)) {
                    if (disabledSince == 0L) { disabledSince = System.currentTimeMillis(); Control.log("tile '$matched' greyed, waiting") }
                    if (System.currentTimeMillis() - disabledSince < 20_000) { Thread.sleep(500); continue }
                    Control.log("tile still greyed after 20s, tapping anyway")
                }
                disabledSince = 0L

                val r = tileBox(n) ?: Rect()
                val viaNode = taps % 2 == 0
                var how = if (viaNode) "node-click" else "screen-tap"
                var ok = if (viaNode) click(n) else tap(n)
                if (!ok && viaNode) { ok = tap(n); how = "node-click failed, screen-tap" }   // no 9s wait for nothing
                taps++
                lastTap = System.currentTimeMillis()
                Control.log("tap #$taps $how on '$matched' $r -> $ok")
                if (taps >= 4) break
                Thread.sleep(600)
            }
            if (done()) return Result(true, desired, matched, seen)
            if (matched.isEmpty())
                Control.log("tile '$name' NOT FOUND. panel showed: " + seen.take(25).joinToString(" ; "))
            else Control.log("tile '$matched' tapped $taps time(s), real state never changed")
            return Result(false, null, matched, seen)
        } finally {
            if (!holdOpen) {
                Thread.sleep(500)
                closeShade()
                Thread.sleep(800)
                panelOpen = false
            }
        }
    }

    fun dump(): List<String> {
        Control.wake(this)
        closeShade()
        Thread.sleep(1000)
        openShade()
        try {
            Thread.sleep(2000)
            dumpToLogcat("diagnose-button")
            return allNodes().map { describe(it) }.filter { it.isNotBlank() }.take(80)
        } finally {
            closeShade()
        }
    }

    /** Diagnostics only: device info, windows and the full node tree to logcat (tag "AR"). */
    private fun dumpToLogcat(reason: String) {
        try {
            val dm = resources.displayMetrics
            val ws = windows
            val labelled = allNodes().size
            Control.log("diag ${Build.MODEL} api${Build.VERSION.SDK_INT} ${dm.widthPixels}x${dm.heightPixels} windows=${ws.size} labelled=$labelled")
            android.util.Log.i("AR", "DUMP[$reason] ${Build.MANUFACTURER} ${Build.MODEL} sdk=${Build.VERSION.SDK_INT} " +
                    "screen=${dm.widthPixels}x${dm.heightPixels} density=${dm.density} windows=${ws.size} " +
                    "activeRoot=${rootInActiveWindow?.packageName}")
            ws.forEachIndexed { i, w ->
                val b = Rect(); w.getBoundsInScreen(b)
                android.util.Log.i("AR", "DUMP win#$i type=${w.type} layer=${w.layer} active=${w.isActive} " +
                        "focused=${w.isFocused} bounds=$b pkg=${w.root?.packageName}")
                w.root?.let { walkDump(it, 0, i, intArrayOf(0)) }
            }
            android.util.Log.i("AR", "DUMP[$reason] end")
        } catch (t: Throwable) {
            android.util.Log.w("AR", "dump failed: $t")
        }
    }

    private fun walkDump(n: AccessibilityNodeInfo, depth: Int, win: Int, count: IntArray) {
        if (count[0]++ >= 400 || depth > 25) return
        val b = Rect(); n.getBoundsInScreen(b)
        android.util.Log.i("AR", "DUMP w$win d$depth ${n.className} id=${n.viewIdResourceName} " +
                "text='${n.text}' desc='${n.contentDescription}' click=${n.isClickable} en=${n.isEnabled} $b")
        for (i in 0 until n.childCount) n.getChild(i)?.let { walkDump(it, depth + 1, win, count) }
    }

    private fun pagePanel(left: Boolean) {
        val dm = resources.displayMetrics
        val from = if (left) 0.85f else 0.15f
        val to = if (left) 0.15f else 0.85f
        val p = Path().apply {
            moveTo(dm.widthPixels * from, dm.heightPixels * 0.22f)
            lineTo(dm.widthPixels * to, dm.heightPixels * 0.22f)
        }
        dispatchGesture(GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(p, 0, 220)).build(), null, null)
    }

    /** Lowercase and collapse every run of non-letters/digits to one space, so "Flight\nmode", "Flight,mode" and "flight mode" all match. */
    private val nonWord = Regex("[^\\p{L}\\p{N}]+")
    private fun norm(s: String) = s.lowercase().replace(nonWord, " ").trim()

    private fun describe(n: AccessibilityNodeInfo) =
        listOfNotNull(n.text?.toString(), n.contentDescription?.toString()).joinToString(" | ")

    private fun collect(n: AccessibilityNodeInfo, out: MutableList<AccessibilityNodeInfo> = mutableListOf()): List<AccessibilityNodeInfo> {
        if (out.size >= 500) return out
        if (describe(n).isNotBlank()) out.add(n)
        for (i in 0 until n.childCount) n.getChild(i)?.let { collect(it, out) }
        return out
    }

    /**
     * The real tile: tile-sized and BELOW the status bar. This is what fixed "OFF never works":
     * with airplane ON, Samsung puts a "Flight mode" icon in the status bar, and the old code
     * matched and tapped that icon instead of the tile.
     */
    private fun tileBox(n: AccessibilityNodeInfo): Rect? {
        val minTop = (resources.displayMetrics.heightPixels * 0.07f).toInt()
        var x: AccessibilityNodeInfo? = n
        var depth = 0
        val r = Rect()
        while (x != null && depth < 5) {
            x.getBoundsInScreen(r)
            if (r.width() >= 140 && r.height() >= 90 && r.top >= minTop) return Rect(r)
            x = x.parent; depth++
        }
        return null
    }

    /** ACTION_CLICK on the node or a tile-sized parent (never the whole panel or status bar). */
    private fun click(n: AccessibilityNodeInfo): Boolean {
        val maxW = resources.displayMetrics.widthPixels * 0.6f
        var x: AccessibilityNodeInfo? = n
        var depth = 0
        val r = Rect()
        while (x != null && depth < 4) {
            x.getBoundsInScreen(r)
            if (r.width() > maxW) break
            if (x.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
            x = x.parent; depth++
        }
        return false
    }

    /** Real tap at the centre of the tile. */
    private fun tap(n: AccessibilityNodeInfo): Boolean {
        val r = tileBox(n) ?: return false
        return tapAt(r.exactCenterX(), r.exactCenterY())
    }

    private fun tapAt(x: Float, y: Float): Boolean {
        val p = Path().apply { moveTo(x, y) }
        val latch = CountDownLatch(1)
        var done = false
        dispatchGesture(GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(p, 0, 80)).build(),
            object : GestureResultCallback() {
                override fun onCompleted(d: GestureDescription?) { done = true; latch.countDown() }
                override fun onCancelled(d: GestureDescription?) { latch.countDown() }
            }, null)
        latch.await(3, TimeUnit.SECONDS)
        return done
    }

    // ---------- lock screen ----------
    private fun locked(): Boolean =
        (getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager).isKeyguardLocked

    private fun swipeUp() {
        val dm = resources.displayMetrics
        val p = Path().apply {
            moveTo(dm.widthPixels * 0.5f, dm.heightPixels * 0.85f)
            lineTo(dm.widthPixels * 0.5f, dm.heightPixels * 0.35f)
        }
        dispatchGesture(GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(p, 0, 250)).build(), null, null)
    }

    /** One keypad button (digits live in the lower part of the screen). */
    private fun tapKey(d: String): Boolean {
        val minTop = resources.displayMetrics.heightPixels * 0.3f
        val n = allNodes().firstOrNull { nd ->
            val r = Rect(); nd.getBoundsInScreen(r)
            r.top > minTop && (nd.text?.toString()?.trim() == d || nd.contentDescription?.toString()?.trim() == d)
        } ?: return false
        if (click(n)) return true
        val r = Rect(); n.getBoundsInScreen(r)
        return !r.isEmpty && tapAt(r.exactCenterX(), r.exactCenterY())
    }

    private fun tapEnter(): Boolean {
        val n = allNodes().firstOrNull { nd ->
            val t = nd.text?.toString()?.trim()?.lowercase()
            val c = nd.contentDescription?.toString()?.trim()?.lowercase()
            t == "enter" || t == "ok" || c == "enter" || c == "ok"
        } ?: return false
        if (click(n)) return true
        val r = Rect(); n.getBoundsInScreen(r)
        return !r.isEmpty && tapAt(r.exactCenterX(), r.exactCenterY())
    }

    private fun waitUnlocked(): Boolean {
        for (i in 0 until 8) { if (!locked()) return true; Thread.sleep(400) }
        return !locked()
    }

    /** Password or pattern. One try only, so a wrong secret cannot cause a lockout. */
    private fun unlockOnce(type: LockType, secret: String): Boolean {
        Control.log("phone locked, unlocking with ${type.name.lowercase()}")
        Control.wake(this, 30_000)
        Thread.sleep(1200)
        swipeUp()
        Thread.sleep(1200)
        val sent = if (type == LockType.PASSWORD) typePassword(secret) else drawPattern(secret)
        if (sent && waitUnlocked()) { Control.log("unlocked"); Thread.sleep(1000); return true }
        Control.log(if (sent) "could not unlock: check the saved ${type.name.lowercase()}" else "lock screen field not found")
        return false
    }

    private fun typePassword(text: String): Boolean {
        val field = allNodes().firstOrNull { it.isEditable } ?: return false
        val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) }
        if (!field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) return false
        Thread.sleep(400)
        if (Build.VERSION.SDK_INT >= 30 &&
            field.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)) return true
        return tapEnter()
    }

    private fun drawPattern(dots: String): Boolean {
        val grid = allNodes().firstOrNull { it.viewIdResourceName?.contains("lockPattern", true) == true } ?: return false
        val r = Rect(); grid.getBoundsInScreen(r)
        val p = Path()
        dots.forEachIndexed { n, ch ->
            val i = ch - '1'
            val x = r.left + r.width() * (i % 3 + 0.5f) / 3
            val y = r.top + r.height() * (i / 3 + 0.5f) / 3
            if (n == 0) p.moveTo(x, y) else p.lineTo(x, y)
        }
        return dispatchGesture(GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(p, 0, 180L * dots.length)).build(), null, null)
    }

    /** If the phone is locked: wake it, swipe up, type the saved PIN. True when unlocked. */
    @Synchronized
    fun ensureUnlocked(): Boolean {
        if (!locked()) return true
        val type = LockStore.type(this)
        val pin = LockStore.secret(this)
        if (type == LockType.NONE || pin.isBlank()) { Control.log("phone is LOCKED and no unlock method is saved in the app"); return false }
        if (type != LockType.PIN) return unlockOnce(type, pin)
        Control.log("phone locked, unlocking")
        for (attempt in 1..2) {
            Control.wake(this, 30_000)
            Thread.sleep(1200)
            swipeUp()
            Thread.sleep(1200)
            var typed = 0
            for (ch in pin) { if (tapKey(ch.toString())) typed++; Thread.sleep(300) }
            Control.log("unlock try $attempt: typed $typed/${pin.length} digits")
            if (typed != pin.length) {      // never submit a half-typed PIN (avoids wrong-PIN lockout)
                Control.log("keypad not found. screen showed: " +
                        allNodes().map { describe(it) }.filter { it.isNotBlank() }.take(30).joinToString(" ; "))
                return false
            }
            if (waitUnlocked()) { Control.log("unlocked"); Thread.sleep(1000); return true }
            tapEnter()
            if (waitUnlocked()) { Control.log("unlocked (Enter)"); Thread.sleep(1000); return true }
            Thread.sleep(1500)
        }
        Control.log("could not unlock")
        return false
    }
}