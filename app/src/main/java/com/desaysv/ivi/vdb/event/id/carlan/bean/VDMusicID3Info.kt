package com.desaysv.ivi.vdb.event.id.carlan.bean

import android.os.Bundle
import android.os.Parcel
import android.os.Parcelable

/**
 * Same class name and parcel layout as the car's VDMusicID3Info (decompiled com.example.jaecooapp / vds.carlan):
 * CarLanService event 721397 (MUSIC_ID3_INFO), Bundle key "data".
 */
class VDMusicID3Info(
    var Origin: Int = 0,
    var SongIndex: Int = 0,
    var SongName: String? = null,
    var SongArtist: String? = null,
    var SongAlbum: String? = null,
    var SongSchools: String? = null,
    var SongAges: String? = null,
    var IsChangeAlbumPic: String? = null,
    var SongAlbumPicture: String? = null,
) : Parcelable {
    fun toPayload(): Bundle = Bundle().apply {
        classLoader = VDMusicID3Info::class.java.classLoader
        putParcelable("data", this@VDMusicID3Info)
    }

    override fun writeToParcel(p: Parcel, flags: Int) {
        p.writeInt(Origin)
        p.writeInt(SongIndex)
        p.writeString(SongName)
        p.writeString(SongArtist)
        p.writeString(SongAlbum)
        p.writeString(SongSchools)
        p.writeString(SongAges)
        p.writeString(IsChangeAlbumPic)
        p.writeString(SongAlbumPicture)
    }

    override fun describeContents() = 0

    companion object {
        @JvmField val CREATOR = object : Parcelable.Creator<VDMusicID3Info> {
            override fun createFromParcel(p: Parcel) = VDMusicID3Info(
                Origin = p.readInt(),
                SongIndex = p.readInt(),
                SongName = p.readString(),
                SongArtist = p.readString(),
                SongAlbum = p.readString(),
                SongSchools = p.readString(),
                SongAges = p.readString(),
                IsChangeAlbumPic = p.readString(),
                SongAlbumPicture = p.readString(),
            )

            override fun newArray(n: Int) = arrayOfNulls<VDMusicID3Info>(n)
        }
    }
}
