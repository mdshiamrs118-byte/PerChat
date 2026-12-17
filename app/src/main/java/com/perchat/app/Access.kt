package com.perchat.app

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Path
import android.graphics.Rect
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Lets the AI look at the screen and press buttons, after the user has switched this service on in
 * Android's accessibility settings. It never runs actions by itself; only PerChat calls into it.
 */
class PerChatAccessibility : AccessibilityService() {
    companion object {
        @Volatile var instance: PerChatAccessibility? = null
        /** Called with the pixel position of every touch the AI makes, so PerChat can draw a marker there. */
        @Volatile var onTouch: ((Float, Float, Boolean) -> Unit)? = null
    }

    override fun onServiceConnected() { instance = this }
    override fun onUnbind(intent: android.content.Intent?): Boolean { instance = null; return super.onUnbind(intent) }
    override fun onDestroy() { instance = null; super.onDestroy() }
    /** The elements listed by the latest screenText(), so the AI can say "#12" instead of guessing by text or position. */
    @Volatile private var snapshot: List<AccessibilityNodeInfo> = emptyList()
    private val idxRe = Regex("""^\s*#(\d+)""")
    private fun isIdx(arg: String) = idxRe.containsMatchIn(arg)
    private fun nodeAt(arg: String): AccessibilityNodeInfo? {
        val i = idxRe.find(arg)?.groupValues?.get(1)?.toIntOrNull() ?: return null
        val n = snapshot.getOrNull(i - 1) ?: return null
        return if (n.refresh()) n else null   // false = the screen changed and this element is gone
    }

    /** Screenshot (Android 11+) as a small JPEG data URL, for apps whose screen has no readable text. */
    fun shot(cb: (String?) -> Unit) {
        if (android.os.Build.VERSION.SDK_INT < 30) { cb(null); return }
        try {
            takeScreenshot(android.view.Display.DEFAULT_DISPLAY, mainExecutor, object : TakeScreenshotCallback {
                override fun onSuccess(r: ScreenshotResult) {
                    try {
                        val hw = android.graphics.Bitmap.wrapHardwareBuffer(r.hardwareBuffer, r.colorSpace)
                        val soft = hw?.copy(android.graphics.Bitmap.Config.ARGB_8888, false)
                        r.hardwareBuffer.close()
                        if (soft == null) { cb(null); return }
                        val k = 1080f / maxOf(soft.width, soft.height)
                        val b = if (k < 1f) android.graphics.Bitmap.createScaledBitmap(soft, (soft.width * k).toInt(), (soft.height * k).toInt(), true) else soft
                        val bos = java.io.ByteArrayOutputStream()
                        b.compress(android.graphics.Bitmap.CompressFormat.JPEG, 70, bos)
                        cb("data:image/jpeg;base64," + android.util.Base64.encodeToString(bos.toByteArray(), android.util.Base64.NO_WRAP))
                    } catch (_: Exception) { cb(null) }
                }
                override fun onFailure(code: Int) { cb(null) }
            })
        } catch (_: Exception) { cb(null) }
    }

    /** Time of the last window/content change: lets PerChat wait until the screen has settled instead of sleeping a fixed time. */
    @Volatile private var lastChange = 0L
    /** 0 = no gesture / pending, 1 = finished, 2 = cancelled by the system or the app. */
    @Volatile var gestureState = 0
    private val h = android.os.Handler(android.os.Looper.getMainLooper())

    override fun onAccessibilityEvent(e: AccessibilityEvent?) {
        when (e?.eventType) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED, AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED,
            AccessibilityEvent.TYPE_WINDOWS_CHANGED -> lastChange = android.os.SystemClock.uptimeMillis()
        }
    }

    /** Calls [done] once the screen has been quiet for [quietMs] (but not before [minMs]), or at [maxMs] at the latest. */
    fun afterSettled(minMs: Long, maxMs: Long, quietMs: Long = 350, done: () -> Unit) {
        val start = android.os.SystemClock.uptimeMillis()
        val tick = object : Runnable {
            override fun run() {
                val now = android.os.SystemClock.uptimeMillis()
                val gestureBusy = gestureState == 0 && gestureStarted
                if ((now - start >= minMs && now - lastChange >= quietMs && !gestureBusy) || now - start >= maxMs) done()
                else h.postDelayed(this, 80)
            }
        }
        h.postDelayed(tick, minOf(minMs, 120L))
    }
    override fun onInterrupt() {}

    fun global(action: String): Boolean = when (action.lowercase().replace(" ", "").replace("_", "")) {
        "home" -> performGlobalAction(GLOBAL_ACTION_HOME)
        "back" -> performGlobalAction(GLOBAL_ACTION_BACK)
        "recents", "recent", "apps" -> performGlobalAction(GLOBAL_ACTION_RECENTS)
        "notifications", "notificationshade" -> performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
        "quicksettings", "settings" -> performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS)
        "lock", "lockscreen" -> performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN)
        "screenshot" -> performGlobalAction(GLOBAL_ACTION_TAKE_SCREENSHOT)
        "power", "powermenu" -> performGlobalAction(GLOBAL_ACTION_POWER_DIALOG)
        else -> false
    }

    /** Visible text on screen, with [tap] / [input] / [scroll] hints. Password fields are never read. */
    fun screenText(): String {
        val root = rootInActiveWindow ?: return "(the screen can't be read right now)"
        val sb = StringBuilder("App: ${root.packageName}\n")
        val dm = resources.displayMetrics
        val r = Rect()
        val seen = HashSet<String>()
        val snap = ArrayList<AccessibilityNodeInfo>()
        fun walk(n: AccessibilityNodeInfo?) {
            if (n == null || sb.length > 4500) return
            if (n.isVisibleToUser) {
                val t = if (n.isPassword) "(password field)" else (n.text ?: n.contentDescription)?.toString()
                val flags = buildString {
                    if (n.isClickable) append("[tap]")
                    if (n.isEditable) append("[input]")
                    if (n.isScrollable) append("[scroll]")
                    if (n.isLongClickable) append("[hold]")
                    if (n.isChecked) append("[on]")
                }
                n.getBoundsInScreen(r)
                val pos = if (r.isEmpty) "" else " @${(r.exactCenterX() * 100f / dm.widthPixels).toInt()}%,${(r.exactCenterY() * 100f / dm.heightPixels).toInt()}%"
                if ((!t.isNullOrBlank() || n.isEditable) && seen.add("$t$flags$pos")) {
                    snap.add(n)
                    sb.append('#').append(snap.size).append(' ').append(t?.take(160) ?: "").append(' ').append(flags).append(pos).append('\n')
                }
            }
            for (i in 0 until n.childCount) walk(n.getChild(i))
        }
        walk(root)
        if (sb.length > 4500) sb.append("(more below — scroll to see it)")
        snapshot = snap
        return sb.toString().trim()
    }

    private fun clickableParent(n: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        var c = n
        var depth = 0
        while (c != null && depth < 8) { if (c.isClickable && c.isEnabled) return c; c = c.parent; depth++ }
        return null
    }

    fun clickText(text: String): Boolean {
        if (isIdx(text)) {
            val n = nodeAt(text) ?: return false
            if (clickableParent(n)?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true) return true
            val r0 = Rect(); n.getBoundsInScreen(r0)
            return !r0.isEmpty && tap(r0.exactCenterX(), r0.exactCenterY())
        }
        val root = rootInActiveWindow ?: return false
        val want = text.trim().lowercase()
        var node = root.findAccessibilityNodeInfosByText(text.trim()).firstOrNull { it.isVisibleToUser }
        if (node == null) {   // fall back to content descriptions
            fun find(n: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
                if (n == null) return null
                if (n.isVisibleToUser && (n.contentDescription?.toString()?.lowercase()?.contains(want) == true)) return n
                for (i in 0 until n.childCount) find(n.getChild(i))?.let { return it }
                return null
            }
            node = find(root)
        }
        if (clickableParent(node)?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true) return true
        // the app ignored the click: press the middle of the element with a real touch instead
        val r = Rect()
        node?.getBoundsInScreen(r)
        return if (node != null && !r.isEmpty) tap(r.exactCenterX(), r.exactCenterY()) else false
    }

    /** Long-press the element with this text: uses the app's own long-click when it has one, else holds a finger on it. */
    fun longClickText(text: String): Boolean {
        if (isIdx(text)) {
            val n = nodeAt(text) ?: return false
            val r0 = Rect(); n.getBoundsInScreen(r0)
            if (!r0.isEmpty && tap(r0.exactCenterX(), r0.exactCenterY(), true)) return true
            return n.performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK)
        }
        val root = rootInActiveWindow ?: return false
        val want = text.trim().lowercase()
        var node = root.findAccessibilityNodeInfosByText(text.trim()).firstOrNull { it.isVisibleToUser }
        if (node == null) {
            fun find(n: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
                if (n == null) return null
                if (n.isVisibleToUser && (n.contentDescription?.toString()?.lowercase()?.contains(want) == true)) return n
                for (i in 0 until n.childCount) find(n.getChild(i))?.let { return it }
                return null
            }
            node = find(root)
        }
        if (node == null) return false
        val r = Rect(); node.getBoundsInScreen(r)
        // a real finger hold works in every app (menus, selection, drag handles); the node action is the backup
        if (!r.isEmpty && tap(r.exactCenterX(), r.exactCenterY(), true)) return true
        var c: AccessibilityNodeInfo? = node; var depth = 0
        while (c != null && depth < 8) { if (c.isLongClickable && c.isEnabled) return c.performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK); c = c.parent; depth++ }
        return false
    }

    /** Finger swipe. [dir] is the direction the finger moves: "up" scrolls a page further down. */
    fun swipe(dir: String): Boolean {
        val dm = resources.displayMetrics
        val w = dm.widthPixels.toFloat(); val h = dm.heightPixels.toFloat()
        val p = Path()
        when (dir.lowercase().trim()) {
            "up" -> { p.moveTo(w * 0.5f, h * 0.74f); p.lineTo(w * 0.5f, h * 0.26f) }
            "down" -> { p.moveTo(w * 0.5f, h * 0.26f); p.lineTo(w * 0.5f, h * 0.74f) }
            "left" -> { p.moveTo(w * 0.85f, h * 0.5f); p.lineTo(w * 0.15f, h * 0.5f) }
            "right" -> { p.moveTo(w * 0.15f, h * 0.5f); p.lineTo(w * 0.85f, h * 0.5f) }
            else -> return false
        }
        return gesture(p, 380)
    }

    fun tap(x: Float, y: Float, long: Boolean = false): Boolean {
        val dm = resources.displayMetrics
        val px = x.coerceIn(1f, dm.widthPixels - 1f); val py = y.coerceIn(1f, dm.heightPixels - 1f)
        // a long press must not move at all (even 1px can turn it into a drag), and must outlast the
        // system's long-press delay (500ms on most phones, longer on some ROMs)
        val p = Path(); p.moveTo(px, py)
        if (!long) p.lineTo(px + 1f, py + 1f)
        onTouch?.invoke(px, py, long)
        return gesture(p, if (long) 1100 else 60)
    }

    /** "x%,y%" or "x,y" in pixels */
    fun tapAt(arg: String, long: Boolean = false): Boolean {
        val m = Regex("""(\d+(?:\.\d+)?)\s*(%?)\s*[, ]\s*(\d+(?:\.\d+)?)\s*(%?)""").find(arg) ?: return false
        val dm = resources.displayMetrics
        val x = m.groupValues[1].toFloat().let { if (m.groupValues[2] == "%") it / 100f * dm.widthPixels else it }
        val y = m.groupValues[3].toFloat().let { if (m.groupValues[4] == "%") it / 100f * dm.heightPixels else it }
        return tap(x, y, long)
    }

    @Volatile private var gestureStarted = false
    /** Call before each new AI action so an old gesture result is not mistaken for this one. */
    fun resetGesture() { gestureState = 0; gestureStarted = false }
    private fun gesture(p: Path, ms: Long): Boolean = try {
        gestureState = 0; gestureStarted = true
        val ok = dispatchGesture(GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(p, 0, ms)).build(),
            object : GestureResultCallback() {
                override fun onCompleted(g: GestureDescription?) { gestureState = 1 }
                override fun onCancelled(g: GestureDescription?) { gestureState = 2 }
            }, h)
        if (!ok) gestureStarted = false
        ok
    } catch (_: Exception) { gestureStarted = false; false }

    fun foregroundPackage(): String? = rootInActiveWindow?.packageName?.toString()

    fun launch(i: Intent) { i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED); startActivity(i) }

    fun typeText(text0: String): Boolean {
        var text = text0
        var target: AccessibilityNodeInfo? = null
        Regex("""^\s*(#\d+)\s*\|\s*(.*)$""", RegexOption.DOT_MATCHES_ALL).find(text0)?.let { m ->
            target = nodeAt(m.groupValues[1]) ?: return false
            text = m.groupValues[2]
            target!!.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        }
        val root = rootInActiveWindow ?: return false
        if (target == null) target = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        if (target == null) {
            fun firstEdit(n: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
                if (n == null) return null
                if (n.isEditable && n.isVisibleToUser) return n
                for (i in 0 until n.childCount) firstEdit(n.getChild(i))?.let { return it }
                return null
            }
            target = firstEdit(root)
        }
        val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) }
        return target?.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args) ?: false
    }

    fun scroll(dir: String): Boolean {
        val root = rootInActiveWindow ?: return false
        fun firstScrollable(n: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
            if (n == null) return null
            if (n.isScrollable && n.isVisibleToUser) return n
            for (i in 0 until n.childCount) firstScrollable(n.getChild(i))?.let { return it }
            return null
        }
        val n = firstScrollable(root) ?: return false
        val up = dir.lowercase().startsWith("up") || dir.lowercase().startsWith("back")
        return n.performAction(if (up) AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD else AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
    }
}
