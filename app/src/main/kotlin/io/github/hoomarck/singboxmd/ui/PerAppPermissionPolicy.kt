package io.github.hoomarck.singboxmd.ui

/**
 * Pure policy for the per-app proxy access flow and staged package selection.
 *
 * Keeping these decisions side-effect free makes the OEM permission fallback and
 * sanitization rules deterministic and unit-testable without Android framework
 * dependencies.
 */
object PerAppPermissionPolicy {
    /** Runtime permission declared by Xiaomi/HyperOS ROMs; unknown to AOSP. */
    const val INSTALLED_APPS_PERMISSION: String = "com.android.permission.GET_INSTALLED_APPS"

    /** Only auto-request once on first entry when the ROM declares the permission. */
    fun shouldAutoRequest(supported: Boolean, granted: Boolean, alreadyRequested: Boolean): Boolean =
        supported && !granted && !alreadyRequested

    /**
     * Prefer re-prompting while the system allows it; once a denial was recorded
     * and shouldShowRequestPermissionRationale is false, the user must enable it
     * from the app's system settings page.
     */
    fun shouldRequestAgain(
        supported: Boolean,
        granted: Boolean,
        deniedOnce: Boolean,
        shouldShowRationale: Boolean,
    ): Boolean = supported && !granted && (!deniedOnce || shouldShowRationale)

    fun shouldOpenAppSettings(
        supported: Boolean,
        granted: Boolean,
        deniedOnce: Boolean,
        shouldShowRationale: Boolean,
    ): Boolean = !granted && !shouldRequestAgain(supported, granted, deniedOnce, shouldShowRationale)

    /**
     * Runtime-defined OEM permission is authoritative when available. On AOSP,
     * QUERY_ALL_PACKAGES is a normal manifest permission, so fall back to the
     * actual PackageManager result (and an exception/empty result means blocked).
     */
    fun isAccessDenied(
        runtimeSupported: Boolean,
        runtimeGranted: Boolean,
        loading: Boolean,
        loadFailed: Boolean,
        loadedAppCount: Int,
    ): Boolean = if (runtimeSupported) {
        !runtimeGranted
    } else {
        !loading && (loadFailed || loadedAppCount == 0)
    }

    /** Trim, drop blanks, exclude our own package and de-duplicate in draft order. */
    fun normalizePackages(packages: Iterable<String>, selfPackage: String?): Set<String> {
        val own = selfPackage?.trim().orEmpty()
        val result = LinkedHashSet<String>()
        for (raw in packages) {
            val pkg = raw.trim()
            if (pkg.isNotEmpty() && (own.isEmpty() || pkg != own)) result.add(pkg)
        }
        return result
    }
}
