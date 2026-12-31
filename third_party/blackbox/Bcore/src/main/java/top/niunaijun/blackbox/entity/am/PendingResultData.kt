package top.niunaijun.blackbox.entity.am

import android.content.BroadcastReceiver
import android.os.Bundle
import android.os.IBinder
import android.os.Parcel
import android.os.Parcelable
import black.android.content.BroadcastReceiver as BlackBroadcastReceiver
import top.niunaijun.blackbox.utils.compat.BuildCompat
import top.niunaijun.blackreflection.BlackReflection
import java.util.UUID

class PendingResultData : Parcelable {
    @JvmField
    var mType = 0

    @JvmField
    var mOrderedHint = false

    @JvmField
    var mInitialStickyHint = false

    @JvmField
    var mToken: IBinder? = null

    @JvmField
    var mSendingUser = 0

    @JvmField
    var mFlags = 0

    @JvmField
    var mResultCode = 0

    @JvmField
    var mResultData: String? = null

    @JvmField
    var mResultExtras: Bundle? = null

    @JvmField
    var mAbortBroadcast = false

    @JvmField
    var mFinished = false

    @JvmField
    var mBToken: String? = null

    constructor(pendingResult: BroadcastReceiver.PendingResult) {
        mBToken = UUID.randomUUID().toString()
        // Kotlin compiles before javac, so the BR* wrappers the annotation processor
        // generates are not visible here. create() is exactly what those wrappers call.
        if (BuildCompat.isM()) {
            val resultMContext = BlackReflection.create(
                BlackBroadcastReceiver.PendingResultM::class.java, pendingResult, false
            )
            mType = resultMContext.mType()
            mOrderedHint = resultMContext.mOrderedHint()
            mInitialStickyHint = resultMContext.mInitialStickyHint()
            mToken = resultMContext.mToken()
            mSendingUser = resultMContext.mSendingUser()
            mFlags = resultMContext.mFlags()
            mResultData = resultMContext.mResultData()
            mResultExtras = resultMContext.mResultExtras()
            mAbortBroadcast = resultMContext.mAbortBroadcast()
            mFinished = resultMContext.mFinished()
        } else {
            val resultContext = BlackReflection.create(
                BlackBroadcastReceiver.PendingResult::class.java, pendingResult, false
            )
            mType = resultContext.mType()
            mOrderedHint = resultContext.mOrderedHint()
            mInitialStickyHint = resultContext.mInitialStickyHint()
            mToken = resultContext.mToken()
            mSendingUser = resultContext.mSendingUser()
            mResultData = resultContext.mResultData()
            mResultExtras = resultContext.mResultExtras()
            mAbortBroadcast = resultContext.mAbortBroadcast()
            mFinished = resultContext.mFinished()
        }
    }

    fun build(): BroadcastReceiver.PendingResult {
        return if (BuildCompat.isM()) {
            BlackReflection.create(
                BlackBroadcastReceiver.PendingResultM::class.java, null, false
            )._new(
                mResultCode, mResultData, mResultExtras, mType, mOrderedHint,
                mInitialStickyHint, mToken, mSendingUser, mFlags
            )
        } else {
            BlackReflection.create(
                BlackBroadcastReceiver.PendingResult::class.java, null, false
            )._new(
                mResultCode, mResultData, mResultExtras, mType, mOrderedHint,
                mInitialStickyHint, mToken, mSendingUser
            )
        }
    }

    override fun describeContents(): Int = 0

    override fun writeToParcel(dest: Parcel, flags: Int) {
        dest.writeInt(mType)
        dest.writeByte(if (mOrderedHint) 1.toByte() else 0.toByte())
        dest.writeByte(if (mInitialStickyHint) 1.toByte() else 0.toByte())
        dest.writeStrongBinder(mToken)
        dest.writeInt(mSendingUser)
        dest.writeInt(mFlags)
        dest.writeInt(mResultCode)
        dest.writeString(mResultData)
        dest.writeBundle(mResultExtras)
        dest.writeByte(if (mAbortBroadcast) 1.toByte() else 0.toByte())
        dest.writeByte(if (mFinished) 1.toByte() else 0.toByte())
        dest.writeString(mBToken)
    }

    @Suppress("DEPRECATION")
    fun readFromParcel(source: Parcel) {
        mType = source.readInt()
        mOrderedHint = source.readByte() != 0.toByte()
        mInitialStickyHint = source.readByte() != 0.toByte()
        mToken = source.readStrongBinder()
        mSendingUser = source.readInt()
        mFlags = source.readInt()
        mResultCode = source.readInt()
        mResultData = source.readString()
        mResultExtras = source.readBundle()
        mAbortBroadcast = source.readByte() != 0.toByte()
        mFinished = source.readByte() != 0.toByte()
        mBToken = source.readString()
    }

    @Suppress("DEPRECATION")
    protected constructor(parcel: Parcel) {
        mType = parcel.readInt()
        mOrderedHint = parcel.readByte() != 0.toByte()
        mInitialStickyHint = parcel.readByte() != 0.toByte()
        mToken = parcel.readStrongBinder()
        mSendingUser = parcel.readInt()
        mFlags = parcel.readInt()
        mResultCode = parcel.readInt()
        mResultData = parcel.readString()
        mResultExtras = parcel.readBundle()
        mAbortBroadcast = parcel.readByte() != 0.toByte()
        mFinished = parcel.readByte() != 0.toByte()
        mBToken = parcel.readString()
    }

    companion object {
        @JvmField
        val CREATOR: Parcelable.Creator<PendingResultData> = object : Parcelable.Creator<PendingResultData> {
            override fun createFromParcel(source: Parcel): PendingResultData = PendingResultData(source)
            override fun newArray(size: Int): Array<PendingResultData?> = arrayOfNulls(size)
        }
    }

    override fun toString(): String =
        "PendingResultData{mType=$mType" +
                ", mOrderedHint=$mOrderedHint" +
                ", mInitialStickyHint=$mInitialStickyHint" +
                ", mToken=$mToken" +
                ", mSendingUser=$mSendingUser" +
                ", mFlags=$mFlags" +
                ", mResultCode=$mResultCode" +
                ", mResultData='$mResultData'" +
                ", mResultExtras=$mResultExtras" +
                ", mAbortBroadcast=$mAbortBroadcast" +
                ", mFinished=$mFinished" +
                '}'
}
