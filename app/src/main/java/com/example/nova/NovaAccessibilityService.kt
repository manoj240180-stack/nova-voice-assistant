package com.example.nova

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Path
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Toast

class NovaAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile var instance: NovaAccessibilityService? = null
    }

    private val ui = Handler(Looper.getMainLooper())

    private fun toast(msg: String) {
        ui.post { Toast.makeText(applicationContext, msg, Toast.LENGTH_SHORT).show() }
    }

    override fun onServiceConnected() {
        instance = this
        android.util.Log.i("NovaAccess", "connected")
        toast("Nova phone control connected")
    }

    override fun onUnbind(intent: Intent?): Boolean {
        instance = null
        android.util.Log.w("NovaAccess", "disconnected")
        toast("Nova phone control disconnected")
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        instance = null
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    // ---------- System buttons ----------

    fun lockScreen(): Boolean =
        if (Build.VERSION.SDK_INT >= 28) performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN) else false

    fun goHome(): Boolean = performGlobalAction(GLOBAL_ACTION_HOME)
    fun goBack(): Boolean = performGlobalAction(GLOBAL_ACTION_BACK)
    fun recents(): Boolean = performGlobalAction(GLOBAL_ACTION_RECENTS)
    fun notifications(): Boolean = performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
    fun quickSettings(): Boolean = performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS)

    // ---------- Tapping things on screen ----------

    // Tap something on screen by the text (or description) it shows
    fun clickText(text: String): Boolean {
        val root = rootInActiveWindow ?: return false
        for (node in root.findAccessibilityNodeInfosByText(text)) {
            var cur: AccessibilityNodeInfo? = node
            while (cur != null) {
                if (cur.isClickable) return cur.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                cur = cur.parent
            }
        }
        return false
    }

    // Tries several names, for example "WLAN" or "Wi-Fi"
    fun clickAnyText(labels: List<String>): Boolean {
        for (label in labels) if (clickText(label)) return true
        return false
    }

    // Taps a button whose text is exactly one of the labels (safer for dialogs)
    fun clickExact(labels: List<String>): Boolean {
        val root = rootInActiveWindow ?: return false
        for (label in labels) {
            for (node in root.findAccessibilityNodeInfosByText(label)) {
                val txt = node.text?.toString() ?: node.contentDescription?.toString() ?: continue
                if (!txt.trim().equals(label, ignoreCase = true)) continue
                var cur: AccessibilityNodeInfo? = node
                while (cur != null) {
                    if (cur.isClickable) return cur.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                    cur = cur.parent
                }
            }
        }
        return false
    }

    fun clickSend(): Boolean = clickText("Send")

    // YouTube: tap the first video in the search results
    fun clickFirstVideo(): Boolean {
        val root = rootInActiveWindow ?: return false
        val node = findByDescription(root, "play video") ?: return false
        var cur: AccessibilityNodeInfo? = node
        while (cur != null) {
            if (cur.isClickable) return cur.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            cur = cur.parent
        }
        return false
    }

    private fun findByDescription(node: AccessibilityNodeInfo, part: String): AccessibilityNodeInfo? {
        val d = node.contentDescription?.toString()?.lowercase()
        if (d != null && d.contains(part)) return node
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            findByDescription(child, part)?.let { return it }
        }
        return null
    }

    // Tap a spot on the screen. fx and fy are fractions: 0.5, 0.3 means middle, 30% down
    fun tapScreen(fx: Float, fy: Float): Boolean {
        val m = resources.displayMetrics
        val path = Path().apply { moveTo(m.widthPixels * fx, m.heightPixels * fy) }
        val stroke = GestureDescription.StrokeDescription(path, 0, 80)
        return dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
    }

    // ---------- Swipe gestures (work in any app) ----------

    fun swipe(fx1: Float, fy1: Float, fx2: Float, fy2: Float, ms: Long = 400): Boolean {
        val m = resources.displayMetrics
        val path = Path().apply {
            moveTo(m.widthPixels * fx1, m.heightPixels * fy1)
            lineTo(m.widthPixels * fx2, m.heightPixels * fy2)
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, ms))
            .build()
        val callback = object : GestureResultCallback() {
            override fun onCancelled(gestureDescription: GestureDescription?) {
                android.util.Log.w("NovaAccess", "swipe cancelled")
                toast("The phone cancelled the swipe")
            }
        }
        val ok = dispatchGesture(gesture, callback, null)
        if (!ok) android.util.Log.w("NovaAccess", "dispatchGesture returned false")
        return ok
    }

    fun swipeUp(): Boolean = swipe(0.5f, 0.72f, 0.5f, 0.28f)     // scrolls the page down
    fun swipeDown(): Boolean = swipe(0.5f, 0.28f, 0.5f, 0.72f)   // scrolls the page up
    fun swipeLeft(): Boolean = swipe(0.85f, 0.5f, 0.15f, 0.5f)
    fun swipeRight(): Boolean = swipe(0.15f, 0.5f, 0.85f, 0.5f)

    // A real swipe first; if the phone refuses gestures, scroll the first scrollable view instead
    fun scrollPage(down: Boolean): Boolean {
        val ok = if (down) swipeUp() else swipeDown()
        return if (ok) true else scroll(down)
    }

    // ---------- Reading the screen ----------

    // The app that is on screen right now
    fun currentPackage(): String? = rootInActiveWindow?.packageName?.toString()

    // The visible texts and descriptions on screen (used by "read the screen")
    fun screenTexts(max: Int = 40): List<String> {
        val root = rootInActiveWindow ?: return emptyList()
        val out = LinkedHashSet<String>()
        fun walk(n: AccessibilityNodeInfo?) {
            if (n == null || out.size >= max) return
            val t = (n.text ?: n.contentDescription)?.toString()?.trim()
            if (!t.isNullOrEmpty() && t.length < 60) out.add(t)
            for (i in 0 until n.childCount) walk(n.getChild(i))
        }
        walk(root)
        return out.toList()
    }

    // ---------- Scrolling and typing ----------

    fun scroll(forward: Boolean): Boolean {
        val root = rootInActiveWindow ?: return false
        val node = findScrollable(root) ?: return false
        val action = if (forward) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
        else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        return node.performAction(action)
    }

    private fun findScrollable(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        if (node.isScrollable) return node
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            findScrollable(child)?.let { return it }
        }
        return null
    }

    fun typeText(text: String): Boolean {
        val root = rootInActiveWindow ?: return false
        val field = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return false
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        return field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    }
}