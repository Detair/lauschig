package io.wolftown.lauschig.auto

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/** Installs [name] with [flags] on the test device. */
internal fun Context.install(name: String, flags: Int = 0) = shadowOf(packageManager).installPackage(
    PackageInfo().apply { packageName = name; applicationInfo = ApplicationInfo().apply { packageName = name; this.flags = flags } },
)

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CallerCheckTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private var signedWith: String? = null
    private val check = CallerCheck(context.packageManager) { _, sha256 -> sha256.joinToString("") { "%02x".format(it) } == signedWith }

    @Test fun systemApps_areGenuine_alsoAfterAnUpdate() {
        context.install("com.android.car.media", ApplicationInfo.FLAG_SYSTEM)
        context.install("com.google.android.projection.gearhead", ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)
        assertTrue(check.isGenuine("com.android.car.media"))
        assertTrue(check.isGenuine("com.google.android.projection.gearhead"))
    }

    @Test fun installedByHand_withoutTheKnownKey_orNotInstalled_isNot() {
        context.install("com.android.car.media")
        context.install("com.google.android.projection.gearhead")
        assertFalse(check.isGenuine("com.android.car.media"))
        assertFalse(check.isGenuine("com.google.android.projection.gearhead"))
        assertFalse(check.isGenuine("com.google.android.carassistant"))
    }

    /** A phone without Google's apps in its system image: Android Auto comes from a store, signed by Google. */
    @Test fun installedByHand_withTheKnownKey_isGenuine() {
        context.install("com.google.android.projection.gearhead")
        signedWith = "fdb00c43dbde8b51cb312aa81d3b5fa17713adb94b28f598d77f8eb89daceedf"
        assertTrue(check.isGenuine("com.google.android.projection.gearhead"))
        context.install("com.android.car.media")
        assertFalse("no key is known for it", check.isGenuine("com.android.car.media"))
    }

    @Test fun certificates_areSha256_ofListedPackages() {
        assertTrue(CarAccess.FULL_ACCESS.containsAll(CallerCheck.SIGNING_CERTIFICATES.keys))
        CallerCheck.SIGNING_CERTIFICATES.values.flatten().forEach { assertTrue(it, Regex("[0-9a-f]{64}").matches(it)) }
    }

    /** Android 11 and later hide every package that is not declared: a genuine car host would look like none. */
    @Test fun everyListedPackage_isDeclaredInTheManifest() {
        val manifest = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File("src/main/AndroidManifest.xml"))
        val queries = manifest.getElementsByTagName("queries").item(0) as Element
        val nodes = queries.getElementsByTagName("package")
        val declared = (0 until nodes.length).mapTo(HashSet()) { (nodes.item(it) as Element).getAttribute("android:name") }
        assertEquals(CarAccess.COVER_READERS, declared)
    }
}
