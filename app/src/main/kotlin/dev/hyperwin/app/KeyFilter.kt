package dev.hyperwin.app

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Context
import android.view.KeyEvent
import android.view.accessibility.AccessibilityManager

/**
 * Lets hardware shortcuts such as Win+E and Alt+Tab go to the guest instead of Android.
 * Android's input policy handles those combinations before an activity's dispatchKeyEvent
 * sees them. A user-enabled accessibility service can filter keys earlier; while the Windows
 * screen has focus, [KeyFilterService] hands them to the same VsockInput path as other keys.
 */
internal object KeyFilter {
    /** Set by MainActivity only while the Windows screen is focused and a VM is running. */
    @Volatile var active: Boolean = false

    /** True for a key this filter may consume and for which HyperWin can send to Windows. */
    fun consume(event: KeyEvent): Boolean {
        if (!active) return false
        if (event.keyCode in MainActivity.HOST_KEYS) return false
        if (event.action != KeyEvent.ACTION_DOWN && event.action != KeyEvent.ACTION_UP) return false
        if (GamepadInput.onKey(event)) return true
        return AvfLaunch.key(event)
    }

    fun isEnabled(ctx: Context): Boolean {
        val am = ctx.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager ?: return false
        return am.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK).any {
            val info = it.resolveInfo.serviceInfo
            info.packageName == ctx.packageName && info.name == KeyFilterService::class.java.name
        }
    }
}
