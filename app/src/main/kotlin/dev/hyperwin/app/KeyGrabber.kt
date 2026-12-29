package dev.hyperwin.app

import android.util.Log
import android.content.pm.PackageManager
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStream
import java.util.concurrent.TimeUnit
import rikka.shizuku.Shizuku

/**
 * Optional full keyboard capture. A small helper starts through Shizuku's shell
 * (or as root when Shizuku is unavailable), takes EVIOCGRAB on keyboard evdev
 * nodes, and streams raw key codes to this process.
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
    private var permissionRequested = false
    private var permissionListener: Shizuku.OnRequestPermissionResultListener? = null

    fun start(host: MainActivity) {
        if (owner === host && process?.isAlive == true) return
        val shizukuBinder = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
        val shizukuGranted = runCatching {
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)
        if (shizukuBinder && !shizukuGranted) {
            if (!permissionRequested) {
                permissionRequested = true
                val listener = object : Shizuku.OnRequestPermissionResultListener {
                    override fun onRequestPermissionResult(requestCode: Int, grantResult: Int) {
                        Shizuku.removeRequestPermissionResultListener(this)
                        permissionListener = null
                        permissionRequested = false
                        if (grantResult == PackageManager.PERMISSION_GRANTED) {
                            host.runOnUiThread { host.retryKeyGrab() }
                        } else {
                            host.onKeyGrabFailed("Shizuku permission denied")
                        }
                    }
                }
                permissionListener = listener
                runCatching {
                    Shizuku.addRequestPermissionResultListener(listener)
                    Shizuku.requestPermission(2)
                }.onFailure {
                    permissionRequested = false
                    permissionListener = null
                    host.onKeyGrabFailed(it.message ?: "Shizuku permission request failed")
                }
            }
            return
        }
        stop()
        val helper = File(host.applicationInfo.nativeLibraryDir, "libhwkeygrab.so")
        if (!helper.isFile) {
            Log.w(TAG, "root key grab helper missing: $helper")
            host.onKeyGrabFailed("helper missing")
            return
        }
        try {
            val p = launch(helper)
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

    private fun launch(helper: File): Process {
        val viaShizuku = runCatching {
            Shizuku.pingBinder() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)
        if (viaShizuku) {
            // Android's shell user (uid 2000, group input) may read and grab evdev keyboards;
            // Shizuku already runs as that user, so this path needs no root.
            val p = runCatching { VmAccess.shizukuProcess(arrayOf(helper.absolutePath)) }.getOrNull()
            if (p != null) {
                Log.i(TAG, "starting full keyboard grab via Shizuku shell (no root)")
                return p
            }
            val rooted = runCatching {
                VmAccess.shizukuProcess(arrayOf("/system/bin/su", "-c", helper.absolutePath))
            }.getOrNull()
            if (rooted != null) {
                Log.i(TAG, "starting full keyboard grab via Shizuku shell + su")
                return rooted
            }
        }
        Log.i(TAG, "starting full keyboard grab via direct su")
        return ProcessBuilder("su", "-c", helper.absolutePath)
            .redirectErrorStream(true)
            .start()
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
