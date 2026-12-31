package top.niunaijun.blackbox.entity.am

import android.app.ActivityManager
import android.os.Parcel
import android.os.Parcelable
import java.util.ArrayList

class RunningServiceInfo : Parcelable {
    @JvmField
    var mRunningServiceInfoList: MutableList<ActivityManager.RunningServiceInfo>? = null

    constructor() {
        mRunningServiceInfoList = ArrayList()
    }

    protected constructor(parcel: Parcel) {
        mRunningServiceInfoList = parcel.createTypedArrayList(ActivityManager.RunningServiceInfo.CREATOR)
    }

    override fun describeContents(): Int = 0

    override fun writeToParcel(dest: Parcel, flags: Int) {
        dest.writeTypedList(mRunningServiceInfoList)
    }

    fun readFromParcel(source: Parcel) {
        mRunningServiceInfoList = source.createTypedArrayList(ActivityManager.RunningServiceInfo.CREATOR)
    }

    companion object {
        @JvmField
        val CREATOR: Parcelable.Creator<RunningServiceInfo> = object : Parcelable.Creator<RunningServiceInfo> {
            override fun createFromParcel(source: Parcel): RunningServiceInfo = RunningServiceInfo(source)
            override fun newArray(size: Int): Array<RunningServiceInfo?> = arrayOfNulls(size)
        }
    }
}
