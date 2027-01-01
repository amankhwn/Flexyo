package com.musheer360.swiftslate.flexyo

import android.accessibilityservice.AccessibilityService
import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo
import com.musheer360.swiftslate.service.AssistantService

object ScreenController {

    fun isReady(): Boolean = AssistantService.activeInstance != null

    fun back(): Boolean = performGlobal(AccessibilityService.GLOBAL_ACTION_BACK)
    fun home(): Boolean = performGlobal(AccessibilityService.GLOBAL_ACTION_HOME)
    fun recents(): Boolean = performGlobal(AccessibilityService.GLOBAL_ACTION_RECENTS)
    fun notifications(): Boolean = performGlobal(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS)
    fun quickSettings(): Boolean = performGlobal(AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS)

    private fun performGlobal(action: Int): Boolean {
        val svc = AssistantService.activeInstance ?: return false
        return try { svc.performGlobalAction(action) } catch (_: Exception) { false }
    }

    fun scrollDown(): Boolean = scroll(forward = true)
    fun scrollUp(): Boolean = scroll(forward = false)

    private fun scroll(forward: Boolean): Boolean {
        val svc = AssistantService.activeInstance ?: return false
        val root = try { svc.rootInActiveWindow } catch (_: Exception) { null } ?: return false
        return try {
            val node = findScrollable(root) ?: return false
            val action = if (forward) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
            val ok = node.performAction(action)
            try { @Suppress("DEPRECATION") node.recycle() } catch (_: Exception) {}
            ok
        } catch (_: Exception) { false } finally {
            try { @Suppress("DEPRECATION") root.recycle() } catch (_: Exception) {}
        }
    }

    fun tapText(target: String): Boolean {
        val svc = AssistantService.activeInstance ?: return false
        val root = try { svc.rootInActiveWindow } catch (_: Exception) { null } ?: return false
        val needle = target.trim().lowercase()
        if (needle.isBlank()) return false
        return try {
            val node = findByText(root, needle) ?: return false
            val ok = performClick(node)
            try { @Suppress("DEPRECATION") node.recycle() } catch (_: Exception) {}
            ok
        } catch (_: Exception) { false } finally {
            try { @Suppress("DEPRECATION") root.recycle() } catch (_: Exception) {}
        }
    }

    fun typeIntoFocused(text: String): Boolean {
        val svc = AssistantService.activeInstance ?: return false
        val root = try { svc.rootInActiveWindow } catch (_: Exception) { null } ?: return false
        return try {
            val focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: findEditable(root) ?: return false
            val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) }
            val ok = focused.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
            try { @Suppress("DEPRECATION") focused.recycle() } catch (_: Exception) {}
            ok
        } catch (_: Exception) { false } finally {
            try { @Suppress("DEPRECATION") root.recycle() } catch (_: Exception) {}
        }
    }

    private fun performClick(node: AccessibilityNodeInfo): Boolean {
        var cur: AccessibilityNodeInfo? = node
        var depth = 0
        while (cur != null && depth < 6) {
            if (cur.isClickable) return cur.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            val parent = cur.parent ?: return false
            if (cur !== node) try { @Suppress("DEPRECATION") cur.recycle() } catch (_: Exception) {}
            cur = parent
            depth++
        }
        return node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
    }

    private fun findByText(node: AccessibilityNodeInfo?, needle: String, depth: Int = 0): AccessibilityNodeInfo? {
        if (node == null || depth > 24) return null
        try {
            val t = (node.text?.toString() ?: "").lowercase()
            val d = (node.contentDescription?.toString() ?: "").lowercase()
            if (t.contains(needle) || d.contains(needle)) return AccessibilityNodeInfo.obtain(node)
            for (i in 0 until node.childCount) {
                val child = try { node.getChild(i) } catch (_: Exception) { null } ?: continue
                val found = findByText(child, needle, depth + 1)
                try { @Suppress("DEPRECATION") child.recycle() } catch (_: Exception) {}
                if (found != null) return found
            }
        } catch (_: Exception) {}
        return null
    }

    private fun findScrollable(node: AccessibilityNodeInfo?, depth: Int = 0): AccessibilityNodeInfo? {
        if (node == null || depth > 24) return null
        try {
            if (node.isScrollable) return AccessibilityNodeInfo.obtain(node)
            for (i in 0 until node.childCount) {
                val child = try { node.getChild(i) } catch (_: Exception) { null } ?: continue
                val found = findScrollable(child, depth + 1)
                try { @Suppress("DEPRECATION") child.recycle() } catch (_: Exception) {}
                if (found != null) return found
            }
        } catch (_: Exception) {}
        return null
    }

    private fun findEditable(node: AccessibilityNodeInfo?, depth: Int = 0): AccessibilityNodeInfo? {
        if (node == null || depth > 24) return null
        try {
            if (node.isEditable) return AccessibilityNodeInfo.obtain(node)
            for (i in 0 until node.childCount) {
                val child = try { node.getChild(i) } catch (_: Exception) { null } ?: continue
                val found = findEditable(child, depth + 1)
                try { @Suppress("DEPRECATION") child.recycle() } catch (_: Exception) {}
                if (found != null) return found
            }
        } catch (_: Exception) {}
        return null
    }
}
