package dev.hyperwin.app

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Context
import android.view.KeyEvent
import android.view.accessibility.AccessibilityManager
import java.util.Collections

/**
 * Lets hardware shortcuts such as Win+E and Alt+Tab go to the guest instead of Android.
 * Android's input policy handles those combinations before an activity's dispatchKeyEvent
 * sees them. A user-enabled accessibility service can filter keys earlier; while the Windows
 * screen has focus, [KeyFilterService] hands them to the same VsockInput path as other keys.
 */
internal object KeyFilter {
    /** The activity currently showing HyperWin; cleared from onDestroy. */
    @Volatile var host: MainActivity? = null

    private data class KeyId(val deviceId: Int, val keyCode: Int, val scanCode: Int)
    private val pressed = Collections.synchronizedSet(HashSet<KeyId>())

    /** True for a key this filter may consume and for which HyperWin can send to Windows. */
    fun consume(event: KeyEvent): Boolean {
        if (event.action != KeyEvent.ACTION_DOWN && event.action != KeyEvent.ACTION_UP) return false
        val id = KeyId(event.deviceId, event.keyCode, event.scanCode)
        val release = event.action == KeyEvent.ACTION_UP && pressed.remove(id)
        if (!release && host?.isKeyFilterActive() != true) return false
        // Some tablet keyboard layouts expose the physical Esc key as Android Back (scan code 1).
        // Forward that key to Windows as Escape so it closes Windows dialogs; other Back events
        // stay with Android as the way out of the Windows screen.
        val physicalEsc = event.keyCode == KeyEvent.KEYCODE_BACK && event.scanCode == 1
        if (!physicalEsc && event.keyCode in MainActivity.HOST_KEYS) return false
        val handled = if (physicalEsc) {
            AvfLaunch.key(event) // VsockInput uses scanCode 1, which is Escape
        } else {
            GamepadInput.onKey(event) || AvfLaunch.key(event)
        }
        if (handled && event.action == KeyEvent.ACTION_DOWN) pressed.add(id)
        return handled
    }

    fun isEnabled(ctx: Context): Boolean {
        val am = ctx.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager ?: return false
        return am.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK).any {
            val info = it.resolveInfo.serviceInfo
            info.packageName == ctx.packageName && info.name == KeyFilterService::class.java.name
        }
    }
}
