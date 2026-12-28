package app.ojapp

import android.view.View

internal fun MainActivity.carView() = screen {
        column("ปุ่มและท่าปัด", 0,
            button(false, { "ท่าปัด" }, { gestureSummary() }) { pickGestures() },
            owner(OwnerRow.VOICE_KEY) { switchRow("ปุ่มเสียงพวงมาลัย → Gemini", { Prefs.voiceKey(context) }) { VoiceKey.setEnabled(context, !Prefs.voiceKey(context)) } },
            owner(OwnerRow.LOW_BATT_VOICE) { switchRow("เตือนแบตไม่พอ (ผู้ช่วยพูดเอง)", { Prefs.lowBattVoice(context) }) { Prefs.setLowBattVoice(context, !Prefs.lowBattVoice(context)) } },
            switchRow("ปุ่ม Favorite → กล้อง 360", { Prefs.favKeyCam(context) }) { FavKey.setEnabled(context, !Prefs.favKeyCam(context)) },
            switchRow("ปิด 2 นิ้วค้าง = วอลเปเปอร์", { Prefs.noHoldWallpaper(context) }) { Prefs.setNoHoldWallpaper(context, !Prefs.noHoldWallpaper(context)) },
            // #52: needs the bubble (the way back); the banner says why it refuses
            // plan 103: our own dock replaces the car's (hides it once ours is on screen); off = the car dock is back
            switchRow("แถบล่างของ C5 App (แทนแถบของรถ)", { Prefs.ownDock(context) }) {
                Prefs.setOwnDock(context, !Prefs.ownDock(context))
                if (!OwnDock.sync(context)) setStatus("เปิดแถบล่างไม่ได้: ต้องอนุญาตการวาดทับแอปอื่น")
            },
            switchRow("ซ่อนแถบล่าง", { Prefs.dockHidden(context) }) { setStatus(Dock.on(context, if (Prefs.dockHidden(context)) Dock.Event.USER_OFF else Dock.Event.USER_ON, "switch", say = false)) },
        )
        column("ตอนสตาร์ท / หน้าปัด", 40,
            line {
                val pick = button(false, { "เปิดแอปตอนสตาร์ท" }, {
                    val n = Prefs.autoLaunchApps(context).size
                    if (n == 0) "ยังไม่เลือก" else "$n แอป"
                }) { pickAutoLaunchApps() }
                addView(pick, lp(0, -1, 1f))
                addView(switch("เปิดแอปตอนสตาร์ท", true, { Prefs.autoLaunch(context) }) { on -> Prefs.setAutoLaunch(context, on) }, lp(220, -1, left = 8))
            },
            owner(OwnerRow.AUTOLAUNCH_TEST) { button(false, { "ทดลอง" }, { "เปิดแอปตอนสตาร์ท (${Prefs.autoLaunchApps(context).size})" }) { setStatus(AutoLaunch.test(context)) } },
            switchRow("เพลงบนหน้าปัด", { Prefs.clusterMusic(context) }) { ClusterMusic.setEnabled(context, !Prefs.clusterMusic(context)) },
            button(false, { "อุณหภูมิ" }, { Telemetry.tempLine() ?: "—" }) {},
            button(false, { "แบต 12V" }, { Telemetry.v12?.let { "$it V" } ?: "—" }) {},
            owner(OwnerRow.TPMS) { button(false, { "ลมยาง 4 ล้อ" }, { OwnerTpms.summary(context) }) { showTpmsPanel() } },
        )
        addView(View(context), lp(0, -1, 1f, left = 40))
}
