package io.github.hoomarck.singboxmd.ipc

import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.Build
import io.nekohasekai.libbox.Libbox
import io.nekohasekai.libbox.SetupOptions

/**
 * Per-process libbox setup. Android creates a separate Application object in
 * :bg, so the background service calls this independently; no Compose or
 * Activity initialization is involved.
 */
object NativeCoreRuntime {
    @Volatile
    private var initialized = false

    @JvmStatic
    @Synchronized
    fun ensureSetup(context: Context) {
        if (initialized) return
        val app = context.applicationContext
        val packageInfo = app.packageManager.getPackageInfo(app.packageName, 0)
        val versionName = packageInfo.versionName ?: "1.0.0"
        val debuggable = (app.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        val options = SetupOptions().apply {
            basePath = app.filesDir.absolutePath
            workingPath = app.filesDir.absolutePath
            tempPath = app.cacheDir.absolutePath
            fixAndroidStack = false
            // Port 0 keeps command transport on libbox's native Unix-socket IPC.
            commandServerListenPort = 0
            commandServerSecret = ""
            logMaxLines = 3000
            debug = debuggable
            crashReportSource = "SingboxMD"
            appVersion = versionName
            appMarketingVersion = versionName
            platformMetadata = "android-${Build.VERSION.SDK_INT}-${Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown"}"
        }
        Libbox.touch()
        Libbox.setup(options)
        initialized = true
    }

    @JvmStatic
    fun version(context: Context): String {
        ensureSetup(context)
        return Libbox.version() ?: "unknown"
    }
}
