package dev.hyperwin.app

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.widget.Toast
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import rikka.shizuku.Shizuku

/**
 * Android only lets a shell grant the two permissions that start a virtual machine (both are
 * signature|development). Shizuku is a small app that holds that shell once started from Wireless
 * debugging, so this asks it to run `pm grant` once. The adb command is the fallback.
 */
object VmAccess {
    private const val SHIZUKU = "moe.shizuku.privileged.api"
    private const val SHIZUKU_PAGE = "https://shizuku.rikka.app/download/"
    private val PERMS = listOf(
        "android.permission.MANAGE_VIRTUAL_MACHINE",
        "android.permission.USE_CUSTOM_VIRTUAL_MACHINE",
    )

    fun granted(a: Activity) = PERMS.all { a.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    private fun adbCommand(a: Activity) = PERMS.joinToString(" && ") { "adb shell pm grant ${a.packageName} $it" }
    private fun installed(a: Activity) = runCatching { a.packageManager.getPackageInfo(SHIZUKU, 0) }.isSuccess
    private fun running() = runCatching { Shizuku.pingBinder() }.getOrDefault(false)

    /** Runs [then] at once when the app may start virtual machines, else walks the user through the grant. */
    fun ensure(a: Activity, then: () -> Unit) {
        if (granted(a)) then() else ask(a)
    }

    private fun ask(a: Activity) {
        val state = when { !installed(a) -> 0; !running() -> 1; else -> 2 }
        val steps = "Windows runs in a virtual machine, and Android only lets a computer or a helper app switch that on for an app. This is a one-time step.\n\n" + when (state) {
            0 -> "The easy way is Shizuku. Install it, start it from Wireless debugging, then come back here."
            1 -> "Shizuku is installed but not running. Open it, start it, then come back here."
            else -> "Shizuku is ready. Tap Allow to switch it on."
        } + "\n\nNo Shizuku? Copy the adb command and run it from a computer once."
        MaterialAlertDialogBuilder(a)
            .setTitle("Allow virtual machines")
            .setMessage(steps)
            .setPositiveButton(when (state) { 0 -> "Get Shizuku"; 1 -> "Open Shizuku"; else -> "Allow" }) { _, _ ->
                when (state) {
                    0 -> a.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(SHIZUKU_PAGE)))
                    1 -> a.packageManager.getLaunchIntentForPackage(SHIZUKU)?.let { a.startActivity(it) }
                    else -> grant(a)
                }
            }
            .setNeutralButton("Copy adb command") { _, _ ->
                (a.getSystemService(ClipboardManager::class.java)).setPrimaryClip(ClipData.newPlainText("adb", adbCommand(a)))
                Toast.makeText(a, "Copied. Run it once, then start Windows again.", Toast.LENGTH_LONG).show()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun grant(a: Activity) = withPermission({
        Toast.makeText(a, "Shizuku was not allowed to help.", Toast.LENGTH_LONG).show()
    }) { runGrants(a) }

    /** Runs [then] on the main thread with Shizuku's permission, asking for it first if needed. Shizuku must be running. */
    private fun withPermission(refused: () -> Unit, then: () -> Unit) {
        if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) return then()
        Shizuku.addRequestPermissionResultListener(object : Shizuku.OnRequestPermissionResultListener {
            override fun onRequestPermissionResult(requestCode: Int, grantResult: Int) {
                Shizuku.removeRequestPermissionResultListener(this)
                Handler(Looper.getMainLooper()).post {
                    if (grantResult == PackageManager.PERMISSION_GRANTED) then() else refused()
                }
            }
        })
        Shizuku.requestPermission(1)
    }

    private fun runGrants(a: Activity) {
        Thread {
            val failure = runCatching { PERMS.forEach { shell("pm", "grant", a.packageName, it) } }.exceptionOrNull()?.message
            a.runOnUiThread {
                if (failure != null) {
                    MaterialAlertDialogBuilder(a).setTitle("It did not work")
                        .setMessage("This phone may not support virtual machines.\n\n$failure").setPositiveButton("OK", null).show()
                } else {
                    // The group id that opens the VM service only reaches a new process.
                    Toast.makeText(a, "Done. Restarting the app.", Toast.LENGTH_SHORT).show()
                    a.startActivity(a.packageManager.getLaunchIntentForPackage(a.packageName)!!
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
                    android.os.Process.killProcess(android.os.Process.myPid())
                }
            }
        }.start()
    }

    // Android 17 closes an app that goes over its memory limit, and Windows' RAM counts toward HyperWin's.
    // https://github.com/nanofuxion/hyperwin/issues/5
    const val PREF_MEMORY_LIMIT = "liftMemoryLimit"

    /** Why the last try to lift or restore the limit failed, for the settings row. */
    @Volatile var memoryLimitProblem: String? = null
        private set

    /** The settings switch. [done] runs on the main thread with whether the change took effect. */
    fun setMemoryLimitLifted(a: Activity, lift: Boolean, done: (Boolean) -> Unit) {
        fun fail(reason: String) {
            val why = if (lift) reason else "$reason The limit comes back when the phone restarts."
            memoryLimitProblem = why
            MaterialAlertDialogBuilder(a).setTitle("It did not work").setMessage(why).setPositiveButton("OK", null).show()
            done(false)
        }
        if (!installed(a)) return fail("This needs the Shizuku app. Install it, start it, then try again.")
        if (!running()) return fail("Shizuku is not running. Open it, start it, then try again.")
        withPermission({ fail("Shizuku was not allowed to help. Allow HyperWin in the Shizuku app, then try again.") }) {
            Thread {
                val why = applyMemoryLimit(lift)
                a.runOnUiThread { if (why == null) done(true) else fail(why) }
            }.start()
        }
    }

    /** Before Windows starts, off the main thread: the phone forgets the exemption at each restart. */
    fun reapplyMemoryLimit(ctx: Context) {
        if (Build.VERSION.SDK_INT < 37 ||
            !ctx.getSharedPreferences("hyperwin", Context.MODE_PRIVATE).getBoolean(PREF_MEMORY_LIMIT, false)) return
        var why: String? = "Shizuku did not answer."
        val worker = Thread {
            // Shizuku hands a new process its connection a moment after it starts.
            var tries = 0
            while (!running() && tries++ < 20) Thread.sleep(100)
            why = if (!running()) "Shizuku is not running." else applyMemoryLimit(true)
        }
        worker.start()
        worker.join(5000)   // Windows starts either way.
        memoryLimitProblem = why
        if (why == null) return
        Log.w("HyperWin", "memory limit not lifted: $why")
        Handler(Looper.getMainLooper()).post {
            Toast.makeText(ctx, "Android's memory limit is still on. $why", Toast.LENGTH_LONG).show()
        }
    }

    /**
     * Null when it worked, else what went wrong. Android keeps one exempt app at a time, and `ignore none`
     * clears it whoever it is, so it only runs while the exemption is still HyperWin's.
     */
    private fun applyMemoryLimit(lift: Boolean): String? = runCatching {
        val uid = android.os.Process.myUid().toString()
        // Null when `status` is missing or reads differently: then the exit code of `ignore` decides.
        fun exempt() = runCatching { shell("am", "memory-limiter", "status") }.getOrNull()
            ?.let { Regex("""ignored=(\S+)""").find(it)?.groupValues?.get(1) }
        val before = exempt()
        if (lift && before != uid && before != "all") {
            shell("am", "memory-limiter", "ignore", uid)
            Thread.sleep(200)   // The limiter takes the change on its own thread.
            check((exempt() ?: uid) == uid) { "Android did not accept the change." }
        } else if (!lift) {
            check(before != null) { "Android did not say which app has the limit lifted." }
            if (before == uid) shell("am", "memory-limiter", "ignore", "none")
        }
        memoryLimitProblem = null
    }.exceptionOrNull()?.let { it.message ?: it.toString() }

    /** Runs a fixed command as Shizuku's shell and returns what it printed. Throws what went wrong. */
    private fun shell(vararg cmd: String): String {
        // Shizuku keeps newProcess private since version 13, but the call still works.
        val m = Shizuku::class.java.getDeclaredMethod("newProcess", Array<String>::class.java, Array<String>::class.java, String::class.java)
            .apply { isAccessible = true }
        val p = m.invoke(null, cmd, null, null) as Process
        val out = p.inputStream.bufferedReader().readText()
        val err = p.errorStream.bufferedReader().readText().trim()
        check(p.waitFor() == 0) { err.ifEmpty { out.trim() }.ifEmpty { "exit ${p.exitValue()}" } }
        return out
    }
}
