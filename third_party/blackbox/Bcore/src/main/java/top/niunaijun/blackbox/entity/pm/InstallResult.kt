package top.niunaijun.blackbox.entity.pm

import android.os.Parcel
import android.os.Parcelable
import top.niunaijun.blackbox.utils.Slog

class InstallResult : Parcelable {
    @JvmField
    var success = true

    @JvmField
    var packageName: String? = null

    @JvmField
    var msg: String? = null

    constructor()

    protected constructor(parcel: Parcel) {
        success = parcel.readByte() != 0.toByte()
        packageName = parcel.readString()
        msg = parcel.readString()
    }

    override fun describeContents(): Int = 0

    override fun writeToParcel(dest: Parcel, flags: Int) {
        dest.writeByte(if (success) 1.toByte() else 0.toByte())
        dest.writeString(packageName)
        dest.writeString(msg)
    }

    fun installError(packageName: String?, msg: String?): InstallResult {
        this.msg = msg
        success = false
        this.packageName = packageName
        Slog.d(TAG, msg)
        return this
    }

    fun installError(msg: String?): InstallResult {
        this.msg = msg
        success = false
        Slog.d(TAG, msg)
        return this
    }

    companion object {
        const val TAG = "InstallResult"

        @JvmField
        val CREATOR: Parcelable.Creator<InstallResult> = object : Parcelable.Creator<InstallResult> {
            override fun createFromParcel(source: Parcel): InstallResult = InstallResult(source)
            override fun newArray(size: Int): Array<InstallResult?> = arrayOfNulls(size)
        }
    }
}
