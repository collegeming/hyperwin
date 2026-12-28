package dev.hyperwin.app

import android.accessibilityservice.AccessibilityService
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent

/**
 * Optional accessibility service (flagRequestFilterKeyEvents). It is inert unless MainActivity
 * marks the Windows screen as focused. See [KeyFilter].
 */
class KeyFilterService : AccessibilityService() {
    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    override fun onKeyEvent(event: KeyEvent): Boolean = KeyFilter.consume(event)
}
