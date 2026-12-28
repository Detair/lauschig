package io.wolftown.lauschig.connection

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class PermissionsManifestTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val requested = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS).requestedPermissions.orEmpty()

    @Test fun theAppMayAskForTheLocalNetwork_andForBothLocations() {
        assertTrue(Manifest.permission.ACCESS_LOCAL_NETWORK in requested)
        assertTrue(Manifest.permission.ACCESS_FINE_LOCATION in requested)
        assertTrue(Manifest.permission.ACCESS_COARSE_LOCATION in requested)
    }

    @Test fun nearbyWifiDevices_isNotAskedFor() {
        assertFalse(Manifest.permission.NEARBY_WIFI_DEVICES in requested)
    }

    @Test fun beforeAndroid17_nothingIsMissing() {
        assertFalse(AndroidLocalNetworkPermission(context).missing())
    }
}
