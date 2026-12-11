package com.desaysv.ivi.vdb.event.id.carlan.bean

import android.os.Bundle
import android.os.Parcel
import android.os.Parcelable

/**
 * Same class name and parcel layout as the car's VDMusicPlayStatus (decompiled com.example.jaecooapp / vds.carlan):
 * CarLanService event 721398 (MUSIC_PLAY_STATUS), Bundle key "data", value "Play" or "Pause".
 */
class VDMusicPlayStatus(var MusicPlayStatus: String? = null) : Parcelable {
    fun toPayload(): Bundle = Bundle().apply {
        classLoader = VDMusicPlayStatus::class.java.classLoader
        putParcelable("data", this@VDMusicPlayStatus)
    }

    override fun writeToParcel(p: Parcel, flags: Int) {
        p.writeString(MusicPlayStatus)
    }

    override fun describeContents() = 0

    companion object {
        @JvmField val CREATOR = object : Parcelable.Creator<VDMusicPlayStatus> {
            override fun createFromParcel(p: Parcel) = VDMusicPlayStatus(p.readString())
            override fun newArray(n: Int) = arrayOfNulls<VDMusicPlayStatus>(n)
        }
    }
}
