package dev.hyperwin.app

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.util.Log
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent

/**
 * Optional accessibility service (flagRequestFilterKeyEvents). It is inert unless MainActivity
 * marks the Windows screen as focused. See [KeyFilter].
 */
class KeyFilterService : AccessibilityService() {
    override fun onServiceConnected() {
        super.onServiceConnected()
        serviceInfo = serviceInfo.apply { flags = flags or AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    override fun onKeyEvent(event: KeyEvent): Boolean {
        Log.i("HyperWinKeys", "a11y key=${event.keyCode} scan=${event.scanCode} dev=${event.deviceId} action=${event.action} meta=${event.metaState} active=${KeyFilter.host?.isKeyFilterActive()} state=${KeyFilter.host?.keyFilterDebug()}")
        return KeyFilter.consume(event)
    }
}
