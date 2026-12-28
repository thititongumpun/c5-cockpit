package app.ojapp

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.lang.reflect.Proxy

class TripRecorderLearnedTest {
    /** Preferences kept in a map; only strings are stored here. */
    private fun prefs(): SharedPreferences {
        val m = HashMap<String, Any?>()
        lateinit var ed: SharedPreferences.Editor
        ed = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(SharedPreferences.Editor::class.java)) { _, f, a ->
            when (f.name) { "putString" -> { m[a[0] as String] = a[1]; ed }; "remove" -> { m.remove(a[0]); ed }; "commit" -> true; "apply" -> null; else -> ed }
        } as SharedPreferences.Editor
        return Proxy.newProxyInstance(javaClass.classLoader, arrayOf(SharedPreferences::class.java)) { _, f, a ->
            when (f.name) { "edit" -> ed; "contains" -> a[0] in m; "getAll" -> m; else -> m[a[0]] ?: a[1] }
        } as SharedPreferences
    }

    @Test fun storedTripsAnswerWithoutChangingTheArrivalAverage_andADeletedTripIsForgotten() {
        val dir = java.nio.file.Files.createTempDirectory("trips").toFile()
        val all = HashMap<String, SharedPreferences>()
        val c = object : ContextWrapper(null) {
            override fun getApplicationContext(): Context = this
            override fun getSharedPreferences(name: String, mode: Int) = all.getOrPut(name) { prefs() }
            override fun getFilesDir() = dir
            override fun getExternalFilesDir(type: String?) = dir
        }
        val trip = Trip(1, 1, 40.0, null, 0.0, 80, true, 80.0, 80.0 - 15.0 * 40 / TripStore.PACK_KWH)
        c.getSharedPreferences("trip_store", 0).edit().putString("history", TripStore.encode(listOf(trip))).apply()
        assertEquals(15.0, TripRecorder.learnedAvg(c)!!.first, 0.01)
        assertNull(TripRecorder.learnedAvg) // planAvg's own input stays empty until a trip runs
        TripRecorder.delete(c, 1)
        assertNull(TripRecorder.learnedAvg(c))
    }
}
