package com.zipper.phoneagent

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.os.Bundle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

class AgentAccessibilityService : AccessibilityService() {
    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        refreshTree()
        AgentSession.status("Screen control is connected. Start a screen-share session to begin.")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        refreshTree()
    }

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    private fun refreshTree() {
        val root = rootInActiveWindow ?: return
        val lines = ArrayList<String>(96)
        collect(root, lines, 0)
        latestTree = lines.joinToString("\n").take(MAX_TREE_CHARS)
    }

    private fun collect(node: AccessibilityNodeInfo, lines: MutableList<String>, depth: Int) {
        if (lines.size >= MAX_NODES || depth > MAX_DEPTH) return
        val text = node.text?.toString()?.trim().orEmpty()
        val desc = node.contentDescription?.toString()?.trim().orEmpty()
        val label = (if (text.isNotEmpty()) text else desc).replace('\n', ' ').take(100)
        if (label.isNotEmpty() || node.isClickable || node.isEditable || node.isScrollable) {
            val bounds = android.graphics.Rect().also(node::getBoundsInScreen)
            val id = node.viewIdResourceName?.substringAfterLast('/')?.take(60).orEmpty()
            lines += "${"  ".repeat(depth)}${node.className?.toString()?.substringAfterLast('.')}" +
                " label=\"$label\" id=\"$id\" bounds=${bounds.flattenToString()}" +
                " click=${node.isClickable} edit=${node.isEditable} scroll=${node.isScrollable}"
        }
        for (index in 0 until node.childCount) {
            if (lines.size >= MAX_NODES) break
            val child = node.getChild(index) ?: continue
            collect(child, lines, depth + 1)
            child.recycle()
        }
    }

    private fun findNode(root: AccessibilityNodeInfo, needle: String): AccessibilityNodeInfo? {
        if (needle.isBlank()) return null
        val text = root.text?.toString().orEmpty()
        val desc = root.contentDescription?.toString().orEmpty()
        if (text.contains(needle, ignoreCase = true) || desc.contains(needle, ignoreCase = true)) {
            return root
        }
        for (index in 0 until root.childCount) {
            val child = root.getChild(index) ?: continue
            val found = findNode(child, needle)
            if (found != null) {
                if (found !== child) child.recycle()
                return found
            }
            child.recycle()
        }
        return null
    }

    suspend fun tap(target: String, x: Int?, y: Int?): Boolean = onMain {
        val root = rootInActiveWindow
        if (root != null && target.isNotBlank()) {
            var node = findNode(root, target)
            var depth = 0
            while (depth < 6) {
                val candidate = node ?: break
                if (candidate.isClickable && candidate.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                    if (candidate !== root) candidate.recycle()
                    return@onMain true
                }
                if (candidate === root) {
                    node = null
                } else {
                    val parent = candidate.parent
                    candidate.recycle()
                    node = parent
                }
                depth++
            }
            node?.takeIf { it !== root }?.recycle()
        }
        if (x == null || y == null) return@onMain false
        dispatchTap(x.toFloat(), y.toFloat())
    }

    suspend fun type(target: String, text: String): Boolean = onMain {
        val root = rootInActiveWindow ?: return@onMain false
        var node = if (target.isBlank()) root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) else findNode(root, target)
        if (node != null && !node.isEditable) {
            if (node !== root) node.recycle()
            node = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        }
        if (node == null) return@onMain false
        val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) }
        val ok = node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        if (node !== root) node.recycle()
        ok
    }

    suspend fun scroll(direction: String, target: String): Boolean = onMain {
        val root = rootInActiveWindow ?: return@onMain false
        val node = if (target.isBlank()) root else findNode(root, target) ?: root
        val action = if (direction.equals("up", true) || direction.equals("backward", true)) {
            AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        } else AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
        val ok = node.performAction(action)
        if (node !== root) node.recycle()
        ok
    }

    suspend fun back(): Boolean = onMain { performGlobalAction(GLOBAL_ACTION_BACK) }

    private suspend fun dispatchTap(x: Float, y: Float): Boolean = suspendCancellableCoroutine { continuation ->
        val path = Path().apply { moveTo(x, y) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 70))
            .build()
        val accepted = dispatchGesture(gesture, object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                if (continuation.isActive) continuation.resume(true)
            }
            override fun onCancelled(gestureDescription: GestureDescription?) {
                if (continuation.isActive) continuation.resume(false)
            }
        }, null)
        if (!accepted && continuation.isActive) continuation.resume(false)
    }

    private suspend fun <T> onMain(block: suspend AgentAccessibilityService.() -> T): T =
        withContext(Dispatchers.Main.immediate) { block(this@AgentAccessibilityService) }

    companion object {
        private const val MAX_NODES = 180
        private const val MAX_DEPTH = 14
        private const val MAX_TREE_CHARS = 9000
        @Volatile private var instance: AgentAccessibilityService? = null
        @Volatile private var latestTree: String = ""

        fun isEnabled(): Boolean = instance != null
        fun tree(): String = latestTree
        fun current(): AgentAccessibilityService? = instance
    }
}
