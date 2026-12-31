package top.niunaijun.blackbox.entity.pm

import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Parcel
import android.os.Parcelable
import top.niunaijun.blackbox.BlackBoxCore
import java.util.Objects

class InstalledPackage : Parcelable {
    @JvmField
    var userId = 0

    @JvmField
    var packageName: String? = null

    fun getApplication(): ApplicationInfo? =
        BlackBoxCore.getBPackageManager().getApplicationInfo(packageName, PackageManager.GET_META_DATA, userId)

    fun getPackageInfo(): PackageInfo? =
        BlackBoxCore.getBPackageManager().getPackageInfo(packageName, PackageManager.GET_META_DATA, userId)

    override fun describeContents(): Int = 0

    override fun writeToParcel(dest: Parcel, flags: Int) {
        dest.writeInt(userId)
        dest.writeString(packageName)
    }

    constructor()

    constructor(packageName: String?) {
        this.packageName = packageName
    }

    protected constructor(parcel: Parcel) {
        userId = parcel.readInt()
        packageName = parcel.readString()
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other == null || javaClass != other.javaClass) return false
        val that = other as InstalledPackage
        return Objects.equals(packageName, that.packageName)
    }

    override fun hashCode(): Int = Objects.hash(packageName)

    companion object {
        @JvmField
        val CREATOR: Parcelable.Creator<InstalledPackage> = object : Parcelable.Creator<InstalledPackage> {
            override fun createFromParcel(source: Parcel): InstalledPackage = InstalledPackage(source)
            override fun newArray(size: Int): Array<InstalledPackage?> = arrayOfNulls(size)
        }
    }
}
