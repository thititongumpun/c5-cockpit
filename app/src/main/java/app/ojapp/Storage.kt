package app.ojapp

import android.content.Context
import android.content.pm.PackageManager
import java.util.Locale

/** #48: per-app storage usage (StorageStatsManager), logged and formatted. */
object Storage {
    const val TOP_LIMIT = 15

    data class PkgUsage(
        val name: String,
        val app: Long,
        val data: Long,
        val cache: Long,
        val total: Long = app + data + cache,
    )

    data class Report(
        val freeBytes: Long? = null,
        val totalBytes: Long? = null,
        val packages: List<PkgUsage> = emptyList(),
        val note: String? = null, // why per-app sizes are missing
    ) {
        val isEmpty: Boolean
            get() = freeBytes == null && totalBytes == null && packages.isEmpty()
    }

    sealed class ReadResult {
        data class Ok(val report: Report) : ReadResult()
        data class Error(val message: String) : ReadResult()
    }

    private const val G = 1024.0 * 1024.0 * 1024.0 // "GB" label means GiB

    fun formatGb(bytes: Long): String = "%.1f GB".format(Locale.US, bytes / G)

    fun formatSize(bytes: Long): String =
        if (bytes >= G.toLong()) "%.1f GB".format(Locale.US, bytes / G)
        else "%.1f MB".format(Locale.US, bytes / (1024.0 * 1024.0))

    fun logFields(report: Report): Map<String, Any?> = linkedMapOf(
        "free" to report.freeBytes,
        "total" to report.totalBytes,
        "pkg_count" to report.packages.size,
        "top" to report.packages.take(TOP_LIMIT).map { pkg ->
            linkedMapOf(
                "pkg" to pkg.name,
                "total" to pkg.total,
                "app" to pkg.app,
                "data" to pkg.data,
                "cache" to pkg.cache,
            )
        },
    )

    private fun appendLog(c: Context, fields: Map<String, Any?>) {
        try {
            ProbeLog.append(c, ProbeJson.row(System.currentTimeMillis(), "storage", fields))
        } catch (_: Throwable) {}
    }

    /** StatFs free/total plus per-app sizes, biggest first. Pure. */
    fun fromPackages(free: Long?, total: Long?, pkgs: List<PkgUsage>, note: String? = null) =
        Report(freeBytes = free, totalBytes = total, note = note, packages = pkgs.sortedWith(compareByDescending<PkgUsage> { it.total }.thenBy { it.name }))

    /**
     * Per-app sizes from StorageStatsManager (needs PACKAGE_USAGE_STATS; `dumpsys diskstats` is not reachable from the app
     * process on this car: "Can't find service: diskstats", 2026-11-25). Call from a background thread; logs one `storage` row.
     */
    fun read(ctx: Context): ReadResult {
        val c = ctx.applicationContext
        val fs = try { android.os.StatFs(android.os.Environment.getDataDirectory().path) } catch (_: Throwable) { null }
        val ssm = c.getSystemService(android.app.usage.StorageStatsManager::class.java)
        val pkgs = ArrayList<PkgUsage>()
        var denied: String? = null
        try {
            for (ai in c.packageManager.getInstalledApplications(0)) {
                try {
                    val st = ssm.queryStatsForPackage(android.os.storage.StorageManager.UUID_DEFAULT, ai.packageName, android.os.Process.myUserHandle())
                    pkgs.add(PkgUsage(ai.packageName, st.appBytes, st.dataBytes, st.cacheBytes))
                } catch (e: SecurityException) { denied = e.message ?: "SecurityException"; break } // no PACKAGE_USAGE_STATS: every app fails the same way
                catch (_: Throwable) {} // one app without stats (not installed for this user) is skipped
            }
        } catch (t: Throwable) { denied = t.toString() }
        val report = fromPackages(fs?.availableBytes, fs?.totalBytes, pkgs, denied)
        appendLog(c, logFields(report) + if (denied != null) mapOf("error" to denied) else emptyMap())
        return if (report.isEmpty) ReadResult.Error(tr("Storage: no data ($denied)", "พื้นที่เก็บ: ไม่มีข้อมูล ($denied)")) else ReadResult.Ok(report)
    }
}
