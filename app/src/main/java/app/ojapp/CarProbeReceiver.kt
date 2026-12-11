package app.ojapp

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Plan 084: `adb shell am broadcast -a app.ojapp.CAR_PROBE -n app.ojapp/.CarProbeReceiver`. The manifest requires DUMP from the sender. */
class CarProbeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == "app.ojapp.CAR_PROBE") CarValueProbe.run(context)
    }
}
