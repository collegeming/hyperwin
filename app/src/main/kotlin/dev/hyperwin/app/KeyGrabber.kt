package dev.hyperwin.app

import android.util.Log
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStream
import java.util.concurrent.TimeUnit

/**
 * Optional root-only full keyboard capture. A small helper starts as root, takes
 * EVIOCGRAB on keyboard evdev nodes, and streams raw key codes to this process.
 * Android's input policy then never sees Win+D, Win+L, Win+E, Alt+Tab and other
 * reserved combinations, so all of them reach the Windows guest through the same
 * VsockInput path. Touch, mouse and side keys (separate devices) stay with Android.
 *
 * The helper exits and releases the grabs when its stdin closes (app stopped or
 * destroyed), so [stop] only needs to close the pipe.
 */
internal object KeyGrabber {
    private const val TAG = "HyperWinKeys"

    @Volatile private var process: Process? = null
    @Volatile private var stdin: OutputStream? = null
    @Volatile private var owner: MainActivity? = null

    fun start(host: MainActivity) {
        if (owner === host && process?.isAlive == true) return
        stop()
        val helper = File(host.applicationInfo.nativeLibraryDir, "libhwkeygrab.so")
        if (!helper.isFile) {
            Log.w(TAG, "root key grab helper missing: $helper")
            host.onKeyGrabFailed("helper missing")
            return
        }
        Log.i(TAG, "starting root key grab: ${helper.absolutePath}")
        try {
            val p = ProcessBuilder("su", "-c", helper.absolutePath)
                .redirectErrorStream(true)
                .start()
            process = p
            owner = host
            stdin = p.outputStream
            val reader = Thread({
                var ready = false
                try {
                    BufferedReader(InputStreamReader(p.inputStream)).use { br ->
                        while (true) {
                            val line = br.readLine() ?: break
                            if (line.startsWith("K ")) {
                                val parts = line.split(' ')
                                if (parts.size >= 3) {
                                    val code = parts[1].toIntOrNull() ?: continue
                                    val value = parts[2].toIntOrNull() ?: continue
                                    if (host.isKeyFilterActive()) VsockInput.evdevKey(code, value != 0)
                                }
                            } else if (line.startsWith("READY")) {
                                ready = true
                                Log.i(TAG, "root key grab $line")
                            } else {
                                Log.i(TAG, "root key grab: $line")
                            }
                        }
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "root key grab reader ended", e)
                }
                val rc = runCatching { p.waitFor() }.getOrDefault(-1)
                Log.i(TAG, "root key grab exited rc=$rc")
                if (process === p) {
                    process = null
                    stdin = null
                    owner = null
                    if (!ready) host.onKeyGrabFailed("helper exited ($rc)")
                }
            }, "hw-key-grab")
            reader.isDaemon = true
            reader.start()
        } catch (e: Exception) {
            Log.w(TAG, "could not start root key grab", e)
            process = null
            stdin = null
            owner = null
            host.onKeyGrabFailed(e.message ?: "start failed")
        }
    }

    fun stop() {
        val p = process
        process = null
        owner = null
        runCatching { stdin?.close() }
        stdin = null
        if (p != null) {
            Thread {
                try {
                    if (!p.waitFor(800, TimeUnit.MILLISECONDS)) p.destroy()
                } catch (_: Exception) {
                    runCatching { p.destroy() }
                }
            }.apply {
                isDaemon = true
                start()
            }
        }
    }
}
