package aeeL.kibox.components

/** Account entry points inside an optional component, when it exposes Google sign-in. */
object ComponentAccounts {
    const val GMS_ID = "gms"
    const val GMS_PACKAGE = "com.google.android.gms"
    const val LOGIN_ACTIVITY = "org.microg.gms.auth.login.LoginActivity"
    const val ACCOUNTS_ACTIVITY = "org.microg.gms.ui.MainSettingsActivity"
    const val ACCOUNTS_URI = "x-gms-settings://accounts"

    /** Package that hosts the account screens in [manifest], or null if there are none. */
    fun packageName(componentId: String, manifest: ComponentManifest?): String? {
        if (componentId != GMS_ID || manifest == null) return null
        return manifest.apks.firstOrNull { it.packageName == GMS_PACKAGE }?.packageName
    }
}
