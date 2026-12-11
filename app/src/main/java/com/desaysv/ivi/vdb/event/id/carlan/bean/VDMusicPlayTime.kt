package com.desaysv.ivi.vdb.event.id.carlan.bean

import android.os.Bundle
import android.os.Parcel
import android.os.Parcelable

/**
 * Same class name and parcel layout as the car's VDMusicPlayTime (decompiled com.example.jaecooapp / vds.carlan):
 * CarLanService event 721403 (MUSIC_PLAY_TIME), Bundle key "data", times in milliseconds.
 */
class VDMusicPlayTime(
    var CurrentPlayingTime: Int = 0,
    var TotalPlayTime: Int = 0,
) : Parcelable {
    fun toPayload(): Bundle = Bundle().apply {
        classLoader = VDMusicPlayTime::class.java.classLoader
        putParcelable("data", this@VDMusicPlayTime)
    }

    override fun writeToParcel(p: Parcel, flags: Int) {
        p.writeInt(CurrentPlayingTime)
        p.writeInt(TotalPlayTime)
    }

    override fun describeContents() = 0

    companion object {
        @JvmField val CREATOR = object : Parcelable.Creator<VDMusicPlayTime> {
            override fun createFromParcel(p: Parcel) = VDMusicPlayTime(p.readInt(), p.readInt())
            override fun newArray(n: Int) = arrayOfNulls<VDMusicPlayTime>(n)
        }
    }
}
