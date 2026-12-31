package aeeL.kibox.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ComponentAccountsTest {

    private fun manifest(vararg packages: String) = ComponentManifest(
        id = ComponentAccounts.GMS_ID,
        name = "microG",
        versionCode = 1,
        versionName = "1.0",
        minKiboxVersion = 1000,
        apks = packages.map { ComponentApk(it, "apks/$it.apk", "00") },
        files = emptyMap(),
    )

    @Test
    fun gmsManifestExposesGoogleAccountHost() {
        assertEquals(
            ComponentAccounts.GMS_PACKAGE,
            ComponentAccounts.packageName(ComponentAccounts.GMS_ID, manifest(ComponentAccounts.GMS_PACKAGE)),
        )
    }

    @Test
    fun otherComponentsHaveNoAccountEntryPoints() {
        assertNull(ComponentAccounts.packageName("other", manifest(ComponentAccounts.GMS_PACKAGE)))
        assertNull(ComponentAccounts.packageName(ComponentAccounts.GMS_ID, null))
    }

    @Test
    fun manifestWithoutGmsApkHasNoAccountEntryPoints() {
        assertNull(ComponentAccounts.packageName(ComponentAccounts.GMS_ID, manifest("com.example.other")))
    }
}
