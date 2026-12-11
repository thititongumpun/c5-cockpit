package com.desaysv.ivi.vdb.event.id.carlan.bean

import android.os.Bundle
import android.os.Parcel
import android.os.Parcelable

/** CarLanService event 721702. Keep the vendor's class name and parcel order. */
class VDNaviDisplayArea(
    private val area: Int,
    private val result: String?,
) : Parcelable {
    fun toPayload(): Bundle = Bundle().apply {
        classLoader = VDNaviDisplayArea::class.java.classLoader
        putParcelable("data", this@VDNaviDisplayArea)
    }

    override fun writeToParcel(parcel: Parcel, flags: Int) {
        parcel.writeInt(area)
        parcel.writeString(result)
    }

    override fun describeContents() = 0

    companion object {
        @JvmField val CREATOR = object : Parcelable.Creator<VDNaviDisplayArea> {
            override fun createFromParcel(parcel: Parcel) = VDNaviDisplayArea(parcel.readInt(), parcel.readString())
            override fun newArray(size: Int) = arrayOfNulls<VDNaviDisplayArea>(size)
        }
    }
}
