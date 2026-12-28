package dev.hyperwin.app

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/** Explicit opt-in only. The Windows service stays demand-start, even when the preference is on. */
object ExperimentalCpuPerformance {
    const val KEY = "experimentalCpuPerformance"
    private const val TAG = "HyperWinCpu"
    private val work = Executors.newSingleThreadExecutor { r -> Thread(r, "hw-cpu-setting").apply { isDaemon = true } }
    private val revision = AtomicLong()
    private val main = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArraySet<(String) -> Unit>()
    @Volatile private var appCtx: Context? = null
    @Volatile private var statusRes = R.string.shell_cpu_status_off
    val status: String get() = appCtx?.getString(statusRes) ?: ""
    @Volatile private var wanted = false

    fun enabled(ctx: Context): Boolean {
        appCtx = ctx.applicationContext
        return ctx.getSharedPreferences("hyperwin", Context.MODE_PRIVATE).getBoolean(KEY, false)
    }
    fun listen(listener: (String) -> Unit) { listeners.add(listener); listener(status) }
    fun unlisten(listener: (String) -> Unit) { listeners.remove(listener) }
    private fun publish(textRes: Int) {
        statusRes = textRes
        main.post { listeners.forEach { it(status) } }
    }
    fun setEnabled(ctx: Context, on: Boolean) {
        appCtx = ctx.applicationContext
        ctx.getSharedPreferences("hyperwin", Context.MODE_PRIVATE).edit().putBoolean(KEY, on).apply()
        sync(ctx)
    }
    fun disconnected() {
        revision.incrementAndGet()
        publish(if (wanted) R.string.shell_cpu_status_waiting else R.string.shell_cpu_status_off)
    }
    fun sync(context: Context) {
        val ctx = context.applicationContext
        appCtx = ctx
        wanted = enabled(ctx)
        val on = wanted
        val ticket = revision.incrementAndGet()
        if (!GuestAgent.connected) { publish(if (on) R.string.shell_cpu_status_will_apply else R.string.shell_cpu_status_off); return }
        publish(if (on) R.string.shell_cpu_status_enabling else R.string.shell_cpu_status_turning_off)
        work.execute {
            fun current() = ticket == revision.get() && GuestAgent.connected
            if (!current()) return@execute
            try {
                val script = ctx.assets.open("machine/guest/gpu/cpu-performance/toggle.ps1").bufferedReader().use { it.readText() }
                if (on) {
                    check(GuestAgent.push(ctx.assets.open("machine/guest/gpu/cpu-performance/hwcpufreq.sys"), "C:\\HyperWin\\hwcpufreq.next.sys"))
                    if (!current()) return@execute
                }
                if (!current()) return@execute
                val command = "& {\n$script\n}${if (on) " -Enable" else ""}"
                val encoded = android.util.Base64.encodeToString(command.toByteArray(Charsets.UTF_16LE), android.util.Base64.NO_WRAP)
                val done = CountDownLatch(1)
                var result = -1
                val id = GuestAgent.exec("powershell -NoProfile -ExecutionPolicy Bypass -EncodedCommand $encoded",
                    onExit = { result = it; done.countDown() })
                val finished = done.await(45, TimeUnit.SECONDS)
                if (!finished) GuestAgent.forgetCompletion(id)
                if (!current()) return@execute
                if (finished && result == 0) publish(if (on) R.string.shell_cpu_status_active else R.string.shell_cpu_status_off)
                else publish(if (on) R.string.shell_cpu_status_unavailable else R.string.shell_cpu_status_stop_unconfirmed)
                Log.i(TAG, "CPU performance requested=$on exit=$result completed=$finished")
            } catch (e: Exception) {
                Log.w(TAG, "Could not apply CPU performance setting", e)
                if (current()) publish(R.string.shell_cpu_status_apply_failed)
            }
        }
    }
}
