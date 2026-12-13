package com.perchat.app

import android.accessibilityservice.AccessibilityService
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Lets the AI look at the screen and press buttons, after the user has switched this service on in
 * Android's accessibility settings. It never runs actions by itself; only PerChat calls into it.
 */
class PerChatAccessibility : AccessibilityService() {
    companion object { @Volatile var instance: PerChatAccessibility? = null }

    override fun onServiceConnected() { instance = this }
    override fun onUnbind(intent: android.content.Intent?): Boolean { instance = null; return super.onUnbind(intent) }
    override fun onDestroy() { instance = null; super.onDestroy() }
    override fun onAccessibilityEvent(e: AccessibilityEvent?) {}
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
        fun walk(n: AccessibilityNodeInfo?) {
            if (n == null || sb.length > 4500) return
            if (n.isVisibleToUser) {
                val t = if (n.isPassword) "(password field)" else (n.text ?: n.contentDescription)?.toString()
                val flags = buildString {
                    if (n.isClickable) append("[tap]")
                    if (n.isEditable) append("[input]")
                    if (n.isScrollable) append("[scroll]")
                    if (n.isChecked) append("[on]")
                }
                if (!t.isNullOrBlank() || n.isEditable) sb.append("- ").append(t?.take(160) ?: "").append(' ').append(flags).append('\n')
            }
            for (i in 0 until n.childCount) walk(n.getChild(i))
        }
        walk(root)
        return sb.toString().trim()
    }

    private fun clickableParent(n: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        var c = n
        var depth = 0
        while (c != null && depth < 8) { if (c.isClickable && c.isEnabled) return c; c = c.parent; depth++ }
        return null
    }

    fun clickText(text: String): Boolean {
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
        return clickableParent(node)?.performAction(AccessibilityNodeInfo.ACTION_CLICK) ?: false
    }

    fun typeText(text: String): Boolean {
        val root = rootInActiveWindow ?: return false
        var target = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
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
