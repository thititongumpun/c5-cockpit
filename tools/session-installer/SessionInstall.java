package app.ojapp.setup;

import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageInstaller.SessionParams;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.OutputStream;

/** Run as the adb shell user: CLASSPATH=x.dex app_process /system/bin app.ojapp.setup.SessionInstall /data/local/tmp/app.apk */
public class SessionInstall {
    static final String ACTION = "app.ojapp.setup.RESULT";

    public static void main(String[] a) {
        try {
            run(new File(a[0]));
        } catch (Throwable t) {
            System.out.println("ERROR " + t);
            t.printStackTrace(System.out);
            System.exit(1);
        }
    }

    static void run(File apk) throws Exception {
        Looper.prepareMainLooper();
        Object at = Class.forName("android.app.ActivityThread").getMethod("systemMain").invoke(null);
        Context sys = (Context) at.getClass().getMethod("getSystemContext").invoke(at);
        // Shell package context: the installer session is then owned by (and allowed for) the shell uid.
        final Context ctx = sys.createPackageContext("com.android.shell", Context.CONTEXT_IGNORE_SECURITY);

        PackageInstaller pi = ctx.getPackageManager().getPackageInstaller();
        SessionParams p = new SessionParams(SessionParams.MODE_FULL_INSTALL);
        p.setSize(apk.length());
        try {
            java.lang.reflect.Field f = SessionParams.class.getDeclaredField("installFlags");
            f.setAccessible(true);
            f.setInt(p, f.getInt(p) | 0x2); // INSTALL_REPLACE_EXISTING
        } catch (Throwable t) {
            System.out.println("WARN installFlags: " + t);
        }

        PackageInstaller.Session s = pi.openSession(pi.createSession(p));
        try (InputStream in = new FileInputStream(apk); OutputStream out = s.openWrite("base.apk", 0, apk.length())) {
            byte[] buf = new byte[64 * 1024];
            for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
            s.fsync(out);
        }

        boolean listening = true;
        try {
        ctx.registerReceiver(new BroadcastReceiver() {
            @Override public void onReceive(Context c, Intent i) {
                int st = i.getIntExtra(PackageInstaller.EXTRA_STATUS, -999);
                System.out.println("STATUS=" + st + " MSG=" + i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE));
                if (st == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                    Intent confirm = i.getParcelableExtra(Intent.EXTRA_INTENT);
                    if (confirm != null) ctx.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                    return; // keep waiting for the final status
                }
                System.exit(st == PackageInstaller.STATUS_SUCCESS ? 0 : 1);
            }
        }, new IntentFilter(ACTION));
        } catch (SecurityException e) {
            // car ROM: app_process has no app record, so no receiver; the result is then read from dumpsys package
            System.out.println("WARN no receiver: " + e.getMessage());
            listening = false;
        }

        int flags = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 31 ? 0x02000000 : 0); // FLAG_MUTABLE
        PendingIntent pend = PendingIntent.getBroadcast(ctx, 0, new Intent(ACTION).setPackage("com.android.shell"), flags);
        s.commit(pend.getIntentSender());
        if (!listening) {
            Thread.sleep(45_000);
            System.out.println("STATUS=COMMITTED (check dumpsys package lastUpdateTime)");
            System.exit(0);
        }

        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            System.out.println("STATUS=TIMEOUT");
            System.exit(2);
        }, 120_000);
        Looper.loop();
    }
}
