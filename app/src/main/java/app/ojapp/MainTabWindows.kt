package app.ojapp

import android.content.Intent

internal fun MainActivity.windowsView() = screen {
        column(tr("Shortcut bubble", "วงทางลัด"), 0,
            switchRow(tr("Shortcut bubble", "วงทางลัด"), { Prefs.bubble(context) }) {
                val on = !Prefs.bubble(context); Prefs.setBubble(context, on)
                if (on && !overlayOk()) setStatus(tr("Shortcut bubble: blocked, no Overlay permission (System tab)", "วงทางลัด: blocked, no Overlay permission (แท็บ ระบบ)"))
                Bubble.sync(context)
            },
            button(false, { tr("Bubble apps", "แอปในวง") }, { "${Prefs.bubbleApps(context).size}/${Bubble.MAX_APPS}" }) { pickBubbleApps() },
            button(false, { tr("Bubble opens apps", "วงเปิดแอปแบบ") }, { if (Prefs.bubbleFull(context)) tr("Full screen", "เต็มจอ") else tr("Floating window", "หน้าต่างลอย") }) { Prefs.setBubbleFull(context, !Prefs.bubbleFull(context)) },
        )
        column(tr("Floating / split screen", "หน้าต่างลอย / แบ่งจอ"), 40,
            button(false, { tr("Split screen", "แบ่งจอ") }, { Prefs.splitApps(context).let { if (it.size == 2) "${appLabel(it[0])} | ${appLabel(it[1])}" else tr("Pick 2 apps", "เลือก 2 แอป") } }) { editSplit() },
            button(false, { tr("Window size", "ขนาดหน้าต่าง") }, { Freeform.rect(context).let { "${it[2] - it[0]}×${it[3] - it[1]}" } }) { editFreeformSize() },
            button(false, { tr("Close apps", "ปิดแอป") }) { closeApps() },
        )
}
