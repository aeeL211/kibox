package top.niunaijun.blackbox.entity.location

import android.os.Parcel
import android.os.Parcelable

class BCell : Parcelable {
    @JvmField
    var MCC = 0

    @JvmField
    var MNC = 0

    @JvmField
    var LAC = 0

    @JvmField
    var CID = 0

    @JvmField
    var TYPE = 0

    constructor()

    constructor(MCC: Int, MNC: Int, LAC: Int, CID: Int) {
        TYPE = PHONE_TYPE_GSM
        this.MCC = MCC
        this.CID = CID
        this.MNC = MNC
        this.LAC = LAC
    }

    constructor(parcel: Parcel) {
        MCC = parcel.readInt()
        MNC = parcel.readInt()
        LAC = parcel.readInt()
        CID = parcel.readInt()
        TYPE = parcel.readInt()
    }

    override fun describeContents(): Int = 0

    override fun writeToParcel(dest: Parcel, flags: Int) {
        dest.writeInt(MCC)
        dest.writeInt(MNC)
        dest.writeInt(LAC)
        dest.writeInt(CID)
        dest.writeInt(TYPE)
    }

    companion object {
        const val NETWORK_TYPE_UNKNOWN = 0

        const val NETWORK_TYPE_GPRS = 1

        const val NETWORK_TYPE_EDGE = 2

        const val NETWORK_TYPE_UMTS = 3

        const val NETWORK_TYPE_CDMA = 4

        const val NETWORK_TYPE_EVDO_0 = 5

        const val NETWORK_TYPE_EVDO_A = 6

        const val NETWORK_TYPE_1xRTT = 7

        const val PHONE_TYPE_NONE = 0

        const val PHONE_TYPE_GSM = 1

        const val PHONE_TYPE_CDMA = 2

        @JvmField
        val CREATOR: Parcelable.Creator<BCell> = object : Parcelable.Creator<BCell> {
            override fun createFromParcel(source: Parcel): BCell = BCell(source)
            override fun newArray(size: Int): Array<BCell?> = arrayOfNulls(size)
        }
    }
}
