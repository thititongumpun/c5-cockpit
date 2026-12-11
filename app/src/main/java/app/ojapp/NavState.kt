package app.ojapp

import android.graphics.drawable.Icon
import java.util.concurrent.CopyOnWriteArrayList

/** Latest Google Maps navigation notification, shared in-process with the overlay. */
object NavState {
    /** One immutable snapshot so the main thread never sees a half-updated state; Icon (not Drawable) is safe to pass across threads. */
    data class Snap(val key: String? = null, val title: String? = null, val text: String? = null, val sub: String? = null, val arrow: Icon? = null, val iconHash: String? = null, val reroutedAt: Long = 0) {
        val active get() = key != null
        val rerouting get() = listOf(title, text, sub).any { it?.startsWith(TurnText.REROUTING) == true }
    }

    @Volatile var current = Snap()
        private set
    val listeners = CopyOnWriteArrayList<() -> Unit>()

    /** Stamps [Snap.reroutedAt] here: a rerouting frame can last under a second, between two GPS fixes that sample [current]. */
    @Synchronized fun set(s: Snap) {
        val prev = if (s.key != null && s.key == current.key) current.reroutedAt else 0
        current = s.copy(reroutedAt = if (s.rerouting) System.currentTimeMillis() else prev)
        listeners.forEach { it() }
    }

    /** #107: Maps' "แล้ว" chip, read from its screen while it is in front; kept for the maneuver it was read with
     *  (same arrow icon + text), so it stays after YouTube covers Maps and goes when the turn is passed. */
    private data class Then(val kind: String, val iconHash: String?, val text: String?)
    @Volatile private var then: Then? = null
    fun setThen(kind: String?) { val c = current; then = kind?.let { Then(it, c.iconHash, c.text) } }
    fun thenKind(s: Snap = current): String? = then?.takeIf { s.active && it.iconHash == s.iconHash && it.text == s.text }?.kind

    /** #107: the current maneuver's lane row ({"d":[…],"f":[…]}) from our Maps' navinfo, kept for that maneuver like [setThen]. */
    @Volatile private var lanes: Then? = null
    fun setLanes(js: String?) { val c = current; lanes = js?.let { Then(it, c.iconHash, c.text) } }
    fun lanesJs(s: Snap = current): String? = lanes?.takeIf { s.active && it.iconHash == s.iconHash && it.text == s.text }?.kind

    /** Plan 107: Google's current maneuver from navinfo. Bound to the notification it was read with (like [setLanes], which can repeat on
     *  consecutive junctions) AND only while fresh: navinfo arrives every ~3 s, so a silent Maps must not keep a picture alive. */
    private class Man(val g: RouteLine.Google, val iconHash: String?, val text: String?, val at: Long)
    @Volatile private var man: Man? = null
    const val GOOGLE_MAX_AGE_MS = 8_000L
    fun setGoogle(g: RouteLine.Google?, now: Long = System.currentTimeMillis()) { val c = current; man = g?.let { Man(it, c.iconHash, c.text, now) } }
    fun google(s: Snap = current, now: Long = System.currentTimeMillis()): RouteLine.Google? =
        man?.takeIf { s.active && it.iconHash == s.iconHash && it.text == s.text && now - it.at in 0..GOOGLE_MAX_AGE_MS }?.g

    /** Clears only if [key] is the notification currently shown. */
    @Synchronized fun clear(key: String) {
        if (current.key != key) return
        current = Snap(); listeners.forEach { it() }
    }
}
