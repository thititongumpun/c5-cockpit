package com.desaysv.ivi.vdb.event.id.vr.bean

import android.os.Parcel
import android.os.Parcelable

/**
 * Same class name and parcel layout as the car's VDAsr (decompiled vds.vr): a Bundle carries a Parcelable by class name,
 * so the car's VR service reads this as its own. Layout: String key ("controlRecorder"), int control
 * (VDValueVR.AsrCtrl: 1 wake up, 2 exit, 3 seize, 4 release).
 */
class VDAsr(private val control: Int) : Parcelable {
    override fun writeToParcel(p: Parcel, flags: Int) { p.writeString("controlRecorder"); p.writeInt(control) }
    override fun describeContents() = 0
    companion object {
        @JvmField val CREATOR = object : Parcelable.Creator<VDAsr> {
            override fun createFromParcel(p: Parcel): VDAsr { p.readString(); return VDAsr(p.readInt()) }
            override fun newArray(n: Int) = arrayOfNulls<VDAsr>(n)
        }
    }
}
