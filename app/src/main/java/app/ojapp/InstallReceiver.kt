package app.ojapp

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller

class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, i: Intent) {
        val st = i.getIntExtra(PackageInstaller.EXTRA_STATUS, -1)
        val pkg = i.getStringExtra(PackageInstaller.EXTRA_PACKAGE_NAME)
        ProbeLog.post(ctx, "install", mapOf("status" to st, "msg" to i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE), "pkg" to pkg, "session" to i.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1)))
        if (st == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            @Suppress("DEPRECATION") val next = i.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
            next?.let { ctx.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            return
        }
        val microgOk = MicrogCheck.isMicrogInstalled(pkg, st)
        val msg = if (microgOk) MicrogCheck.INSTALLED_TEXT else "Install status $st: ${i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)}"
        Updater.status = msg
        last = pkg to st
        val listener = onStatus
        listener?.invoke(msg)
        if (microgOk) MicrogCheck.onMicrogInstalled(ctx, pkg!!, showBar = listener == null)
    }
    companion object {
        @Volatile var onStatus: ((String) -> Unit)? = null
        /** Last final result (pkg, status): the store dialog shows the remove-first button on CONFLICT, even if it came while paused. */
        @Volatile var last: Pair<String?, Int>? = null
    }
}
