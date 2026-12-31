package top.niunaijun.blackbox.entity.location

import android.location.Location
import android.location.LocationManager
import android.os.Bundle
import android.os.Parcel
import android.os.Parcelable

class BLocation : Parcelable {
    private var mLatitude = 0.0
    private var mLongitude = 0.0
    private var mAltitude = 0.0
    private var mSpeed = 0.0f
    private var mBearing = 0.0f
    private var mAccuracy = 0.0f

    constructor()

    constructor(latitude: Double, longitude: Double) {
        mLatitude = latitude
        mLongitude = longitude
    }

    constructor(parcel: Parcel) {
        mLatitude = parcel.readDouble()
        mLongitude = parcel.readDouble()
        mAltitude = parcel.readDouble()
        mAccuracy = parcel.readFloat()
        mSpeed = parcel.readFloat()
        mBearing = parcel.readFloat()
    }

    override fun describeContents(): Int = 0

    override fun writeToParcel(dest: Parcel, flags: Int) {
        dest.writeDouble(mLatitude)
        dest.writeDouble(mLongitude)
        dest.writeDouble(mAltitude)
        dest.writeFloat(mSpeed)
        dest.writeFloat(mBearing)
        dest.writeFloat(mAccuracy)
    }

    fun getLatitude(): Double = mLatitude

    fun getLongitude(): Double = mLongitude

    fun isEmpty(): Boolean = mLatitude == 0.0 && mLongitude == 0.0

    fun convert2SystemLocation(): Location {
        val location = Location(LocationManager.GPS_PROVIDER)
        location.latitude = mLatitude
        location.longitude = mLongitude
        location.speed = mSpeed
        location.bearing = mBearing
        location.accuracy = 40f
        location.time = System.currentTimeMillis()
        val extraBundle = Bundle()
        val satelliteCount = 10
        extraBundle.putInt("satellites", satelliteCount)
        extraBundle.putInt("satellitesvalue", satelliteCount)
        location.extras = extraBundle
        return location
    }

    override fun toString(): String =
        "BLocation{latitude: $mLatitude, longitude: $mLongitude, altitude: $mAltitude, " +
                "speed: $mSpeed, bearing: $mBearing, accuracy: $mAccuracy}"

    companion object {
        @JvmField
        val CREATOR: Parcelable.Creator<BLocation> = object : Parcelable.Creator<BLocation> {
            override fun createFromParcel(source: Parcel): BLocation = BLocation(source)
            override fun newArray(size: Int): Array<BLocation?> = arrayOfNulls(size)
        }
    }
}
