package app.ojapp

import android.content.Intent

internal fun MainActivity.windowsView() = screen {
        column("วงทางลัด", 0,
            switchRow("วงทางลัด", { Prefs.bubble(context) }) {
                val on = !Prefs.bubble(context); Prefs.setBubble(context, on)
                if (on && !overlayOk()) setStatus("วงทางลัด: blocked, no Overlay permission (แท็บ ระบบ)")
                Bubble.sync(context)
            },
            button(false, { "แอปในวง" }, { "${Prefs.bubbleApps(context).size}/${Bubble.MAX_APPS}" }) { pickBubbleApps() },
            button(false, { "วงเปิดแอปแบบ" }, { if (Prefs.bubbleFull(context)) "เต็มจอ" else "หน้าต่างลอย" }) { Prefs.setBubbleFull(context, !Prefs.bubbleFull(context)) },
        )
        column("หน้าต่างลอย / แบ่งจอ", 40,
            button(false, { "แบ่งจอ" }, { Prefs.splitApps(context).let { if (it.size == 2) "${appLabel(it[0])} | ${appLabel(it[1])}" else "เลือก 2 แอป" } }) { editSplit() },
            button(false, { "ขนาดหน้าต่าง" }, { Freeform.rect(context).let { "${it[2] - it[0]}×${it[3] - it[1]}" } }) { editFreeformSize() },
            button(false, { "ปิดแอป" }) { closeApps() },
        )
}
