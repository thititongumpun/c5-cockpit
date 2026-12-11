package com.desaysv.ivi.vdb.event.id.carlan.bean

import android.os.Bundle
import android.os.Parcel
import android.os.Parcelable

/** CarLanService event 721699. Keep the vendor's class name and parcel order (decompiled launcher bean). */
class VDNaviDisplayCluster(
    private val frontDesk: String?,
    private val displayCluster: String?,
    private val perspective: Int,
    private val perspectiveResult: String?,
    private val requestArea: String?,
) : Parcelable {
    fun toPayload(): Bundle = Bundle().apply {
        classLoader = VDNaviDisplayCluster::class.java.classLoader
        putParcelable("data", this@VDNaviDisplayCluster)
    }

    override fun writeToParcel(parcel: Parcel, flags: Int) {
        parcel.writeString(frontDesk)
        parcel.writeString(displayCluster)
        parcel.writeInt(perspective)
        parcel.writeString(perspectiveResult)
        parcel.writeString(requestArea)
    }

    override fun describeContents() = 0

    companion object {
        @JvmField val CREATOR = object : Parcelable.Creator<VDNaviDisplayCluster> {
            override fun createFromParcel(parcel: Parcel) = VDNaviDisplayCluster(
                parcel.readString(), parcel.readString(), parcel.readInt(), parcel.readString(), parcel.readString())
            override fun newArray(size: Int) = arrayOfNulls<VDNaviDisplayCluster>(size)
        }
    }
}
