package top.niunaijun.blackbox.entity.location

import android.os.Parcel
import android.os.Parcelable

class BLocationConfig : Parcelable {
    @JvmField
    var pattern = 0

    @JvmField
    var cell: BCell? = null

    @JvmField
    var allCell: MutableList<BCell>? = null

    @JvmField
    var neighboringCellInfo: MutableList<BCell>? = null

    @JvmField
    var location: BLocation? = null

    constructor()

    constructor(parcel: Parcel) {
        refresh(parcel)
    }

    @Suppress("DEPRECATION")
    fun refresh(parcel: Parcel) {
        pattern = parcel.readInt()
        cell = parcel.readParcelable(BCell::class.java.classLoader)
        allCell = parcel.createTypedArrayList(BCell.CREATOR)
        neighboringCellInfo = parcel.createTypedArrayList(BCell.CREATOR)
        location = parcel.readParcelable(BLocation::class.java.classLoader)
    }

    override fun describeContents(): Int = 0

    override fun writeToParcel(dest: Parcel, flags: Int) {
        dest.writeInt(pattern)
        dest.writeParcelable(cell, flags)
        dest.writeTypedList(allCell)
        dest.writeTypedList(neighboringCellInfo)
        dest.writeParcelable(location, flags)
    }

    companion object {
        @JvmField
        val CREATOR: Parcelable.Creator<BLocationConfig> = object : Parcelable.Creator<BLocationConfig> {
            override fun createFromParcel(source: Parcel): BLocationConfig = BLocationConfig(source)
            override fun newArray(size: Int): Array<BLocationConfig?> = arrayOfNulls(size)
        }
    }
}
