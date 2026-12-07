package com.jarvis.assistant.accessibility

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.KeyguardManager
import android.content.Context
import android.graphics.Path
import android.graphics.Rect
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.suspendCancellableCoroutine
import org.json.JSONArray
import org.json.JSONObject
import kotlin.coroutines.resume

/**
 * Native Android AccessibilityService giving JARVIS real screen-reading,
 * tapping, scrolling, typing, and navigation abilities.
 * Enforces lock-screen and password-field safety guards.
 */
class JarvisAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Events are queried on demand to save battery & RAM on 4 GB devices
    }

    override fun onInterrupt() {
        // Required override
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    private fun isDeviceLocked(): Boolean {
        val km = getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager ?: return false
        return km.isKeyguardLocked
    }

    fun getUiHierarchySummary(maxNodes: Int = 80): Result<String> {
        if (isDeviceLocked()) {
            return Result.failure(SecurityException("Screen is locked. JARVIS never bypasses lock screens."))
        }
        val root = rootInActiveWindow
            ?: return Result.failure(IllegalStateException("No active window accessible right now."))

        val elements = JSONArray()
        val seen = HashSet<String>()

        fun walk(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || depth > 14 || elements.length() >= maxNodes) return
            val isPwd = node.isPassword
            val text = if (isPwd) "[PROTECTED_PASSWORD]" else node.text?.toString()?.trim().orEmpty()
            val desc = if (isPwd) "" else node.contentDescription?.toString()?.trim().orEmpty()
            val hint = if (isPwd) "" else node.hintText?.toString()?.trim().orEmpty()

            val meaningful = text.isNotEmpty() || desc.isNotEmpty() || node.isClickable || node.isEditable || node.isScrollable
            if (meaningful && node.isVisibleToUser) {
                val rect = Rect()
                node.getBoundsInScreen(rect)
                if (rect.width() > 0 && rect.height() > 0) {
                    val key = "${rect.centerX()},${rect.centerY()}:$text:$desc"
                    if (seen.add(key)) {
                        elements.put(JSONObject().apply {
                            put("text", text)
                            if (desc.isNotEmpty()) put("desc", desc)
                            if (hint.isNotEmpty()) put("hint", hint)
                            put("cls", node.className?.toString()?.substringAfterLast('.') ?: "")
                            put("clickable", node.isClickable)
                            put("editable", node.isEditable)
                            put("scrollable", node.isScrollable)
                            put("cx", rect.centerX())
                            put("cy", rect.centerY())
                        })
                    }
                }
            }

            for (i in 0 until node.childCount) {
                if (elements.length() >= maxNodes) break
                val child = node.getChild(i)
                walk(child, depth + 1)
                @Suppress("DEPRECATION")
                child?.recycle()
            }
        }

        val pkg = root.packageName?.toString() ?: "unknown"
        walk(root, 0)
        @Suppress("DEPRECATION")
        root.recycle()

        val dm = resources.displayMetrics
        val result = JSONObject().apply {
            put("package", pkg)
            put("screenWidth", dm.widthPixels)
            put("screenHeight", dm.heightPixels)
            put("elements", elements)
        }
        return Result.success(result.toString())
    }

    suspend fun tapAt(x: Float, y: Float, durationMs: Long = 80L): Result<String> {
        if (isDeviceLocked()) {
            return Result.failure(SecurityException("Blocked: device is locked."))
        }
        val path = Path().apply { moveTo(x, y) }
        val stroke = GestureDescription.StrokeDescription(path, 0, durationMs)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        return dispatchGestureSuspend(gesture, "Tapped at (${x.toInt()}, ${y.toInt()})")
    }

    suspend fun tapByText(query: String): Result<String> {
        if (isDeviceLocked()) {
            return Result.failure(SecurityException("Blocked: device is locked."))
        }
        val root = rootInActiveWindow
            ?: return Result.failure(IllegalStateException("No active window"))
        val q = query.trim().lowercase()
        var targetNode: AccessibilityNodeInfo? = null
        val targetRect = Rect()

        fun find(node: AccessibilityNodeInfo?) {
            if (node == null || targetNode != null) return
            if (node.isVisibleToUser && !node.isPassword) {
                val text = node.text?.toString()?.lowercase().orEmpty()
                val desc = node.contentDescription?.toString()?.lowercase().orEmpty()
                if (text.contains(q) || desc.contains(q)) {
                    node.getBoundsInScreen(targetRect)
                    if (targetRect.width() > 0 && targetRect.height() > 0) {
                        targetNode = node
                        return
                    }
                }
            }
            for (i in 0 until node.childCount) {
                val c = node.getChild(i)
                find(c)
                if (targetNode !== c) {
                    @Suppress("DEPRECATION")
                    c?.recycle()
                }
            }
        }

        find(root)
        val matched = targetNode
        if (matched == null) {
            @Suppress("DEPRECATION")
            root.recycle()
            return Result.failure(NoSuchElementException("Could not find visible UI element matching '$query'"))
        }

        // Try native ACTION_CLICK on clickable node or parent first, else gesture tap bounds
        var clickable: AccessibilityNodeInfo? = matched
        var clickedNative = false
        var hops = 0
        while (clickable != null && hops < 4) {
            if (clickable.isClickable) {
                clickedNative = clickable.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                if (clickedNative) break
            }
            clickable = clickable.parent
            hops++
        }

        @Suppress("DEPRECATION")
        root.recycle()

        return if (clickedNative) {
            Result.success("Clicked '$query' via accessibility action")
        } else {
            tapAt(targetRect.centerX().toFloat(), targetRect.centerY().toFloat())
        }
    }

    suspend fun typeText(text: String, targetQuery: String? = null): Result<String> {
        if (isDeviceLocked()) {
            return Result.failure(SecurityException("Blocked: device is locked."))
        }
        val root = rootInActiveWindow
            ?: return Result.failure(IllegalStateException("No active window"))

        var editNode: AccessibilityNodeInfo? = null
        val q = targetQuery?.trim()?.lowercase().orEmpty()

        fun findEditable(node: AccessibilityNodeInfo?) {
            if (node == null || editNode != null) return
            if (node.isVisibleToUser && node.isEditable) {
                if (node.isPassword) return // Never auto-fill password fields
                if (q.isEmpty()) {
                    if (node.isFocused || editNode == null) {
                        editNode = node
                        if (node.isFocused) return
                    }
                } else {
                    val combined = listOfNotNull(
                        node.text?.toString(),
                        node.hintText?.toString(),
                        node.contentDescription?.toString()
                    ).joinToString(" ").lowercase()
                    if (combined.contains(q)) {
                        editNode = node
                        return
                    }
                }
            }
            for (i in 0 until node.childCount) {
                val c = node.getChild(i)
                findEditable(c)
                if (editNode !== c) {
                    @Suppress("DEPRECATION")
                    c?.recycle()
                }
            }
        }

        findEditable(root)
        val node = editNode
        if (node == null) {
            @Suppress("DEPRECATION")
            root.recycle()
            return Result.failure(NoSuchElementException("No editable non-password text field found"))
        }

        node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        val ok = node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        @Suppress("DEPRECATION")
        root.recycle()

        return if (ok) {
            Result.success("Typed text into field")
        } else {
            Result.failure(IllegalStateException("App rejected ACTION_SET_TEXT on this field"))
        }
    }

    suspend fun scroll(direction: String): Result<String> {
        if (isDeviceLocked()) {
            return Result.failure(SecurityException("Blocked: device is locked."))
        }
        val dm = resources.displayMetrics
        val cx = dm.widthPixels * 0.5f
        val cy = dm.heightPixels * 0.5f
        val dy = dm.heightPixels * 0.28f
        val dx = dm.widthPixels * 0.32f

        val (x1, y1, x2, y2) = when (direction.lowercase()) {
            "down" -> listOf(cx, cy + dy, cx, cy - dy)
            "up" -> listOf(cx, cy - dy, cx, cy + dy)
            "right" -> listOf(cx + dx, cy, cx - dx, cy)
            "left" -> listOf(cx - dx, cy, cx + dx, cy)
            else -> return Result.failure(IllegalArgumentException("Invalid scroll direction: $direction"))
        }

        val path = Path().apply {
            moveTo(x1, y1)
            lineTo(x2, y2)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0, 320L)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        return dispatchGestureSuspend(gesture, "Scrolled $direction")
    }

    suspend fun swipe(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long = 300L): Result<String> {
        if (isDeviceLocked()) {
            return Result.failure(SecurityException("Blocked: device is locked."))
        }
        val path = Path().apply {
            moveTo(x1, y1)
            lineTo(x2, y2)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0, durationMs.coerceIn(60L, 1500L))
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        return dispatchGestureSuspend(gesture, "Swiped from (${x1.toInt()},${y1.toInt()}) to (${x2.toInt()},${y2.toInt()})")
    }

    fun performGlobal(actionName: String): Result<String> {
        val code = when (actionName.lowercase()) {
            "back" -> GLOBAL_ACTION_BACK
            "home" -> GLOBAL_ACTION_HOME
            "recents" -> GLOBAL_ACTION_RECENTS
            "notifications" -> GLOBAL_ACTION_NOTIFICATIONS
            "quick_settings" -> GLOBAL_ACTION_QUICK_SETTINGS
            "power_dialog" -> GLOBAL_ACTION_POWER_DIALOG
            "take_screenshot" -> if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
                GLOBAL_ACTION_TAKE_SCREENSHOT
            } else {
                return Result.failure(UnsupportedOperationException("System screenshot requires Android 9+"))
            }
            else -> return Result.failure(IllegalArgumentException("Unknown global action: $actionName"))
        }
        val ok = performGlobalAction(code)
        return if (ok) Result.success("Performed global action: $actionName")
        else Result.failure(IllegalStateException("System rejected global action: $actionName"))
    }

    private suspend fun dispatchGestureSuspend(
        gesture: GestureDescription,
        successMsg: String
    ): Result<String> = suspendCancellableCoroutine { cont ->
        val dispatched = dispatchGesture(gesture, object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                if (cont.isActive) cont.resume(Result.success(successMsg))
            }

            override fun onCancelled(gestureDescription: GestureDescription?) {
                if (cont.isActive) cont.resume(Result.failure(IllegalStateException("Gesture cancelled by system")))
            }
        }, null)
        if (!dispatched && cont.isActive) {
            cont.resume(Result.failure(IllegalStateException("Failed to dispatch gesture")))
        }
    }

    companion object {
        @Volatile
        var instance: JarvisAccessibilityService? = null
            private set

        fun isEnabled(): Boolean = instance != null
    }
}
